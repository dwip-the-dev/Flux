package com.dwip.flux.data

import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Sandboxed QuickJS runtime for Nuvio local JavaScript provider scrapers (`getStreams(tmdbId, type, s, e)`).
 * Exposes Web `fetch()`, native Jsoup-backed `require("cheerio-without-node-native")`, URL/Base64/Buffer polyfills.
 */
object NuvioPluginEngine {

    private const val MAX_SCRIPT_CHARS = 4_000_000
    private const val MAX_RESULT_CHARS = 4_000_000
    private const val MAX_HTML_CHARS = 2_000_000
    private const val MAX_ELEMENTS = 8_192
    private const val MAX_TOTAL_HTML_BYTES = 16_000_000
    private const val MAX_FETCHES_PER_EXECUTION = 24
    private const val MAX_CONCURRENT_FETCHES = 16
    private const val MAX_CONCURRENT_EXECUTIONS = 4
    private const val FETCH_TIMEOUT_MS = 8_000L
    private const val EVAL_TIMEOUT_MS = 12_000L
    private const val TOTAL_TIMEOUT_MS = 14_000L
    private const val MAX_JS_MEMORY_BYTES = 64L * 1024 * 1024

    // quickjs-kt's evaluationTimeoutMillis only counts time spent executing
    // JavaScript, not time awaiting async bindings (verified in the v1.0.15
    // KDoc/source). Fetches therefore run on this detached scope and are
    // awaited with an explicit budget, so a trickling/absent server cannot
    // pin a JS evaluation past the total timeout. The global fetch semaphore
    // also bounds the OkHttp threads left blocked when a fetch is abandoned
    // (cancellation cannot interrupt a blocking execute(); its slot frees
    // only when the call eventually returns, capped by OkHttp's timeout).
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetchSemaphore = Semaphore(MAX_CONCURRENT_FETCHES)
    private val executionSemaphore = Semaphore(MAX_CONCURRENT_EXECUTIONS)

    suspend fun executeGetStreams(
        script: String,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
    ): String {
        if (script.length > MAX_SCRIPT_CHARS) return "[]"
        return try {
            withTimeout(TOTAL_TIMEOUT_MS) {
                executionSemaphore.withPermit {
                    runQuickJs(script, tmdbId, mediaType, season, episode)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Script syntax/runtime errors and QuickJsInterruptedException
            // (evaluation timeout) degrade to "no streams" for this plugin
            // instead of escaping to (and potentially crashing) callers.
            "[]"
        }
    }

    private suspend fun runQuickJs(
        script: String,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
    ): String {
        val startedNanos = System.nanoTime()
        val fetchCount = AtomicInteger(0)
        return quickJs(Dispatchers.IO) {
                evaluationTimeoutMillis = EVAL_TIMEOUT_MS
                memoryLimit = MAX_JS_MEMORY_BYTES

                val nextId = AtomicInteger(1)
                val elements = ConcurrentHashMap<Int, Element>()
                val parsedHtmlBytes = AtomicLong(0)
                val capturedResult = AtomicReference("[]")

                fun registerElement(el: Element): Int {
                    if (elements.size >= MAX_ELEMENTS) return -1
                    val id = nextId.getAndIncrement()
                    elements[id] = el
                    return id
                }

                function("__fluxDeliver") { args ->
                    val delivered = args.firstOrNull()?.toString() ?: "[]"
                    capturedResult.set(if (delivered.length <= MAX_RESULT_CHARS) delivered else "[]")
                }

                function("__fluxLog") { args ->
                    val msg = args.firstOrNull()?.toString().orEmpty().take(4096)
                    if (msg.isNotBlank()) System.err.println("[NuvioJS] $msg")
                }

                function("__fluxB64Encode") { args ->
                    val input = args.firstOrNull()?.toString().orEmpty()
                    Base64.getEncoder().encodeToString(input.toByteArray(StandardCharsets.UTF_8))
                }

                function("__fluxB64Decode") { args ->
                    val input = args.firstOrNull()?.toString().orEmpty().trim()
                    runCatching {
                        String(Base64.getDecoder().decode(input), StandardCharsets.UTF_8)
                    }.getOrDefault("")
                }

                function("__fluxHtmlParse") { args ->
                    if (elements.size >= MAX_ELEMENTS) return@function -1
                    val html = args.firstOrNull()?.toString().orEmpty()
                    // Budget TOTAL parsed bytes per execution: the element
                    // cap alone allowed 8192 × 2 MB Jsoup documents on the
                    // Java heap (outside the QuickJS memory limit) -> OOM.
                    if (parsedHtmlBytes.addAndGet(html.length.toLong()) > MAX_TOTAL_HTML_BYTES) {
                        return@function -1
                    }
                    val doc = Jsoup.parse(html.take(MAX_HTML_CHARS))
                    registerElement(doc)
                }

                function("__fluxHtmlSelect") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function "[]"
                    val selector = args.getOrNull(1)?.toString()?.trim().orEmpty()
                    val root = elements[ctxId] ?: return@function "[]"
                    if (selector.isBlank()) return@function "[]"
                    val list = if (selector.startsWith("<") && selector.contains(">")) {
                        Jsoup.parseBodyFragment(selector).body().children()
                    } else {
                        runCatching { root.select(selector) }.getOrNull() ?: return@function "[]"
                    }
                    val arr = JSONArray()
                    for (el in list) {
                        val id = registerElement(el)
                        if (id < 0) break
                        arr.put(id)
                    }
                    arr.toString()
                }

                function("__fluxHtmlChildren") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function "[]"
                    val filterSel = args.getOrNull(1)?.toString()?.trim().orEmpty()
                    val el = elements[ctxId] ?: return@function "[]"
                    // Same tolerance as the other selector sites: a jQuery-only
                    // or malformed filter selector must yield no children, not
                    // throw a SelectorParseException out of the JS host call.
                    val kids = if (filterSel.isBlank()) el.children()
                        else runCatching { el.children().select(filterSel) }.getOrNull() ?: return@function "[]"
                    val arr = JSONArray()
                    for (k in kids) {
                        val id = registerElement(k)
                        if (id < 0) break
                        arr.put(id)
                    }
                    arr.toString()
                }

                function("__fluxHtmlParent") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function -1
                    val parent = elements[ctxId]?.parent() ?: return@function -1
                    registerElement(parent)
                }

                function("__fluxHtmlClosest") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function -1
                    val sel = args.getOrNull(1)?.toString()?.trim().orEmpty()
                    val hit = if (sel.isNotBlank()) runCatching { elements[ctxId]?.closest(sel) }.getOrNull() else null
                    if (hit == null) -1 else registerElement(hit)
                }

                function("__fluxHtmlNext") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function -1
                    val sib = elements[ctxId]?.nextElementSibling() ?: return@function -1
                    registerElement(sib)
                }

                function("__fluxHtmlPrev") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function -1
                    val sib = elements[ctxId]?.previousElementSibling() ?: return@function -1
                    registerElement(sib)
                }

                function("__fluxHtmlText") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function ""
                    elements[ctxId]?.text().orEmpty()
                }

                function("__fluxHtmlHtml") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function ""
                    elements[ctxId]?.html().orEmpty()
                }

                function("__fluxHtmlAttr") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function null
                    val attr = args.getOrNull(1)?.toString().orEmpty()
                    val el = elements[ctxId] ?: return@function null
                    if (el.hasAttr(attr)) el.attr(attr) else null
                }

                function("__fluxHtmlHasClass") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function false
                    val cls = args.getOrNull(1)?.toString().orEmpty()
                    elements[ctxId]?.hasClass(cls) == true
                }

                function("__fluxHtmlIs") { args ->
                    val ctxId = (args.getOrNull(0) as? Number)?.toInt() ?: return@function false
                    val sel = args.getOrNull(1)?.toString().orEmpty()
                    runCatching { elements[ctxId]?.`is`(sel) == true }.getOrDefault(false)
                }

                asyncFunction("__fluxFetch") { args ->
                    val url = args.getOrNull(0)?.toString().orEmpty()
                    val method = args.getOrNull(1)?.toString().orEmpty().ifBlank { "GET" }
                    val headersRaw = args.getOrNull(2)?.toString().orEmpty()
                    val body = args.getOrNull(3)?.toString()
                    val headers = mutableMapOf<String, String>()
                    var contentType = "application/x-www-form-urlencoded"
                    if (headersRaw.isNotBlank()) {
                        runCatching {
                            val obj = JSONObject(headersRaw)
                            obj.keys().forEachRemaining { k ->
                                val v = obj.optString(k)
                                headers[k] = v
                                if (k.equals("content-type", true) && v.isNotBlank()) {
                                    contentType = v
                                }
                            }
                        }
                    }
                    val res = runBoundedFetch(url, method, headers, body, contentType, startedNanos, fetchCount)
                    JSONObject().apply {
                        put("ok", res.code in 200..299)
                        put("status", res.code)
                        put("url", res.url)
                        put("body", res.body)
                        put("headers", JSONObject(res.headers as Map<*, *>))
                    }.toString()
                }

                val tmdbJs = JSONObject.quote(tmdbId)
                val typeJs = JSONObject.quote(mediaType)
                val seasonJs = season?.toString() ?: "undefined"
                val episodeJs = episode?.toString() ?: "undefined"

                val wrapped = buildString {
                    append(BOOTSTRAP_JS)
                    append("\n;\n(function(module, exports, require) {\n")
                    append(script)
                    append(
                        """
                        ;
                        if (typeof getStreams === "function" && !module.exports.getStreams) {
                          module.exports.getStreams = getStreams;
                        }
                        })(module, module.exports, require);
                        (async function() {
                          try {
                            const fn = (typeof module !== "undefined" && module.exports && (module.exports.getStreams || (module.exports.default && module.exports.default.getStreams)))
                              || (typeof exports !== "undefined" && exports.getStreams)
                              || globalThis.getStreams;
                            if (typeof fn !== "function") {
                              __fluxDeliver("[]");
                              return "[]";
                            }
                            const result = await fn($tmdbJs, $typeJs, $seasonJs, $episodeJs, {});
                            const json = JSON.stringify(Array.isArray(result) ? result : []);
                            __fluxDeliver(json);
                            return json;
                          } catch (err) {
                            __fluxLog("Error in getStreams: " + (err && err.stack ? err.stack : String(err)));
                            __fluxDeliver("[]");
                            return "[]";
                          }
                        })();
                        """.trimIndent(),
                    )
                }

                evaluate<Any?>(wrapped)
                capturedResult.get()
            }
    }

    // Literal-host SSRF guard for plugin (JS-supplied) fetches: no DNS, so a
    // public hostname that merely resolves to a private address is out of
    // scope, but loopback / RFC1918 / link-local (incl. the cloud metadata
    // address) / ULA / "localhost" literals — plus host-less or unparseable
    // URLs, which Http.request would reject anyway — are refused before any
    // network call. Http.isNonPublicHost also folds inet_aton short forms
    // (127.1, 2130706433, 0x7f000001); Http.request additionally blocks
    // public-to-non-public redirects. Public https hosts are unaffected.
    private fun isBlockedPluginFetchUrl(url: String): Boolean {
        val host = hostOfAddonUrl(url.trim())?.substringBefore('%') ?: return true
        return Http.isNonPublicHost(host) || isLocalOrPrivateAddonHost(host)
    }

    private suspend fun runBoundedFetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        contentType: String,
        startedNanos: Long,
        fetchCount: AtomicInteger,
    ): Http.ApiResponse {
        val fetchNo = fetchCount.incrementAndGet()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
        val remainingMs = EVAL_TIMEOUT_MS - elapsedMs
        if (fetchNo > MAX_FETCHES_PER_EXECUTION || remainingMs <= 0L) {
            return Http.ApiResponse(0, url, "")
        }
        if (isBlockedPluginFetchUrl(url)) {
            return Http.ApiResponse(0, url, "")
        }
        if (!fetchSemaphore.tryAcquire()) {
            return Http.ApiResponse(0, url, "")
        }
        val deferred = fetchScope.async {
            try {
                Http.request(url, method, headers, body, contentType)
            } catch (e: Exception) {
                Http.ApiResponse(0, url, e.message.orEmpty())
            } finally {
                fetchSemaphore.release()
            }
        }
        return withTimeoutOrNull(minOf(FETCH_TIMEOUT_MS, remainingMs)) { deferred.await() }
            ?: Http.ApiResponse(0, url, "fetch timeout")
    }

    private val BOOTSTRAP_JS = """
        var global = globalThis;
        var window = globalThis;
        var self = globalThis;
        var module = { exports: {} };
        var exports = module.exports;

        var console = {
          log: (...a) => __fluxLog(a.join(" ")),
          info: (...a) => __fluxLog(a.join(" ")),
          warn: (...a) => __fluxLog(a.join(" ")),
          error: (...a) => __fluxLog(a.join(" ")),
        };

        function btoa(s) { return __fluxB64Encode(String(s)); }
        function atob(s) { return __fluxB64Decode(String(s)); }

        var setTimeout = (fn, _ms, ...args) => {
          Promise.resolve().then(() => { try { fn(...args); } catch (_) {} });
          return 1;
        };
        var clearTimeout = () => {};

        var Buffer = {
          from(input, enc) {
            const str = String(input);
            return {
              toString(target) {
                if ((enc === "base64") && (!target || target === "utf8" || target === "utf-8")) return atob(str);
                if (target === "base64") return btoa(str);
                return str;
              },
            };
          },
        };

        var TextEncoder = class TextEncoder {
          encode(s) { return String(s); }
        };
        var TextDecoder = class TextDecoder {
          decode(s) { return String(s || ""); }
        };

        var URLSearchParams = class URLSearchParams {
          constructor(init) {
            this._map = [];
            if (typeof init === "string") {
              init.replace(/^\?/, "").split("&").filter(Boolean).forEach(pair => {
                const idx = pair.indexOf("=");
                const k = idx >= 0 ? decodeURIComponent(pair.slice(0, idx).replace(/\+/g, " ")) : decodeURIComponent(pair);
                const v = idx >= 0 ? decodeURIComponent(pair.slice(idx + 1).replace(/\+/g, " ")) : "";
                this._map.push([k, v]);
              });
            } else if (init && typeof init === "object") {
              Object.keys(init).forEach(k => this._map.push([k, String(init[k])]));
            }
          }
          get(k) { const f = this._map.find(e => e[0] === k); return f ? f[1] : null; }
          set(k, v) { this._map = this._map.filter(e => e[0] !== k); this._map.push([k, String(v)]); }
          append(k, v) { this._map.push([k, String(v)]); }
          toString() { return this._map.map(e => encodeURIComponent(e[0]) + "=" + encodeURIComponent(e[1])).join("&"); }
        };

        var URL = class URL {
          constructor(raw, base) {
            let full = String(raw);
            if (base && !/^https?:\/\//i.test(full)) {
              const b = String(base);
              const m = b.match(/^(https?:\/\/[^\/]+)/i);
              if (full.startsWith("//")) full = (m ? m[1].split(":")[0] : "https") + ":" + full;
              else if (full.startsWith("/")) full = (m ? m[1] : "") + full;
              else full = b.replace(/\/[^\/]*$/, "/") + full;
            }
            this.href = full;
            const match = full.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^\/?#]+)([^?#]*)(\?[^#]*)?(#.*)?$/);
            this.protocol = match ? match[1] : "https:";
            this.host = match ? match[2] : "";
            this.hostname = this.host.split(":")[0];
            this.origin = this.protocol + "//" + this.host;
            this.pathname = match && match[3] ? match[3] : "/";
            this.search = match && match[4] ? match[4] : "";
            this.searchParams = new URLSearchParams(this.search);
          }
          toString() { return this.href; }
        }

        async function fetch(url, init) {
          const opts = init || {};
          const method = opts.method || "GET";
          const hdrs = opts.headers ? JSON.stringify(opts.headers) : "{}";
          const body = opts.body != null ? String(opts.body) : null;
          const raw = await __fluxFetch(String(url), String(method), hdrs, body);
          const parsed = JSON.parse(raw);
          const hObj = parsed.headers || {};
          return {
            ok: Boolean(parsed.ok),
            status: Number(parsed.status || 0),
            url: String(parsed.url || url),
            headers: {
              get(name) {
                const low = String(name).toLowerCase();
                return hObj[low] != null ? hObj[low] : (hObj[name] != null ? hObj[name] : null);
              },
            },
            text: async () => String(parsed.body || ""),
            json: async () => JSON.parse(String(parsed.body || "{}")),
          };
        }

        function _wrapCheerio(ids) {
          const obj = {};
          const arr = Array.isArray(ids) ? ids.filter(id => typeof id === "number" && id > 0) : [];
          for (let i = 0; i < arr.length; i++) obj[i] = arr[i];
          obj.length = arr.length;
          obj._ids = arr;
          obj.toArray = () => arr.slice();
          obj.get = (i) => (i == null ? arr.slice() : arr[i]);
          obj.eq = (i) => _wrapCheerio(i >= 0 && i < arr.length ? [arr[i]] : []);
          obj.first = () => _wrapCheerio(arr.length ? [arr[0]] : []);
          obj.last = () => _wrapCheerio(arr.length ? [arr[arr.length - 1]] : []);
          obj.text = () => arr.map(id => __fluxHtmlText(id)).join("");
          obj.html = () => (arr.length ? __fluxHtmlHtml(arr[0]) : "");
          obj.attr = (name) => (arr.length ? __fluxHtmlAttr(arr[0], String(name)) : undefined);
          obj.prop = (name) => obj.attr(name);
          obj.data = (name) => obj.attr("data-" + String(name));
          obj.hasClass = (c) => (arr.length ? Boolean(__fluxHtmlHasClass(arr[0], String(c))) : false);
          obj.is = (sel) => (arr.length ? Boolean(__fluxHtmlIs(arr[0], String(sel))) : false);
          obj.find = (sel) => {
            const out = [];
            for (const id of arr) out.push(...JSON.parse(__fluxHtmlSelect(id, String(sel))));
            return _wrapCheerio(out);
          };
          obj.children = (sel) => {
            const out = [];
            for (const id of arr) out.push(...JSON.parse(__fluxHtmlChildren(id, sel ? String(sel) : "")));
            return _wrapCheerio(out);
          };
          obj.parent = () => _wrapCheerio(arr.map(id => __fluxHtmlParent(id)).filter(x => x > 0));
          obj.closest = (sel) => _wrapCheerio(arr.map(id => __fluxHtmlClosest(id, String(sel))).filter(x => x > 0));
          obj.next = () => _wrapCheerio(arr.map(id => __fluxHtmlNext(id)).filter(x => x > 0));
          obj.prev = () => _wrapCheerio(arr.map(id => __fluxHtmlPrev(id)).filter(x => x > 0));
          obj.each = (fn) => {
            for (let i = 0; i < arr.length; i++) {
              if (fn.call(arr[i], i, arr[i]) === false) break;
            }
            return obj;
          };
          obj.map = (fn) => {
            const mapped = [];
            for (let i = 0; i < arr.length; i++) mapped.push(fn.call(arr[i], i, arr[i]));
            return { get: () => mapped, toArray: () => mapped, length: mapped.length };
          };
          obj.filter = (pred) => {
            if (typeof pred === "string") {
              return _wrapCheerio(arr.filter(id => __fluxHtmlIs(id, pred)));
            }
            const kept = [];
            for (let i = 0; i < arr.length; i++) {
              if (pred.call(arr[i], i, arr[i])) kept.push(arr[i]);
            }
            return _wrapCheerio(kept);
          };
          return obj;
        }

        var _cheerio = {
          load(html) {
            const docId = __fluxHtmlParse(String(html || ""));
            const dollar = (sel, ctx) => {
              if (sel == null) return _wrapCheerio([]);
              if (typeof sel === "number") return _wrapCheerio([sel]);
              if (typeof sel === "object" && Array.isArray(sel._ids)) return sel;
              const rootId = typeof ctx === "number"
                ? ctx
                : (ctx && Array.isArray(ctx._ids) && ctx._ids.length ? ctx._ids[0] : docId);
              return _wrapCheerio(JSON.parse(__fluxHtmlSelect(rootId, String(sel))));
            };
            dollar.html = () => __fluxHtmlHtml(docId);
            dollar.text = () => __fluxHtmlText(docId);
            return dollar;
          },
        };

        var CryptoJSStub = {
          enc: {
            Utf8: { parse: s => ({ _v: String(s) }), stringify: w => String(w._v || "") },
            Base64: { parse: s => ({ _v: atob(String(s)) }), stringify: w => btoa(String(w._v || "")) },
          },
        };

        function require(mod) {
          const m = String(mod || "").toLowerCase();
          if (m.includes("cheerio")) return _cheerio;
          if (m.includes("crypto-js")) return CryptoJSStub;
          return {};
        }
    """.trimIndent()
}
