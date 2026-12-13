package com.dwip.flux.data

import com.ead.lib.moongetter.client.MoonClient
import com.ead.lib.moongetter.client.models.Configuration
import com.ead.lib.moongetter.client.request.HttpMethod
import com.ead.lib.moongetter.client.request.Request
import com.ead.lib.moongetter.client.response.Response
import com.ead.lib.moongetter.client.response.body.ResponseBody
import com.ead.lib.moongetter.client.response.url.Url
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as OkHttpResponse
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * MoonGetter [MoonClient] backed by Flux's OkHttp stack instead of Ktor.
 *
 * MoonGetter's own OkHttp adapter (`moongetter-client-okhttp`) is not
 * published for 2.0.0-beta02, and the Ktor adapter would drag
 * `ktor-client-okhttp` (OkHttp 5) into the app on top of Flux's OkHttp 4.12,
 * so Flux supplies this adapter over the same [Http.playerClient] the rest
 * of the app uses: shared cookie jar (Flux's bounded in-memory jar, so
 * extractor session cookies behave like the browser flow), shared redirect
 * policy, and Flux's header-injection filtering via [Http.cleanRequestHeaders].
 *
 * Semantics mirror MoonGetter's Ktor client: query params are set (replace,
 * Ktor `parameters[key] = value`), a bodyless GET is a HEAD request when the
 * caller does not need the body, POST bodies are JSON or form-encoded from
 * the caller's serializer, and timeouts come from [Configuration.Data].
 *
 * One deliberate deviation: `disableSSLValidation` is **ignored**. It
 * defaults to true upstream and would mutate process-wide TLS state; Flux
 * never downgrades certificate validation for any feature.
 */
class FluxMoonClient(
    private val baseClient: OkHttpClient = Http.playerClient,
) : MoonClient {

    @Volatile
    private var httpClient: OkHttpClient = baseClient

    override fun initConfigurationData(configData: Configuration.Data) {
        // NOTE: configData.disableSSLValidation is intentionally not honored
        // (see class KDoc). Timeouts only.
        val timeoutMs = configData.timeout.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        httpClient = baseClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
    }

    override suspend fun <T> request(request: Request<T>): Response {
        val url = appendQueryParams(request.url, request.queryParams)
        val builder = okhttp3.Request.Builder().url(url)
        Http.cleanRequestHeaders(request.headers).forEach { (name, value) ->
            builder.addHeader(name, value)
        }
        when (request.method) {
            HttpMethod.GET -> if (request.isResponseBodyNeeded) builder.get() else builder.head()
            HttpMethod.POST -> builder.post(buildRequestBody(request))
        }
        val call = httpClient.newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: OkHttpResponse) {
                    try {
                        val mapped = response.use { readMoonResponse(it, request.isResponseBodyNeeded) }
                        if (continuation.isActive) continuation.resumeWith(Result.success(mapped))
                    } catch (t: Throwable) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(t))
                    }
                }
            })
            continuation.invokeOnCancellation { runCatching { call.cancel() } }
        }
    }

    private fun <T> buildRequestBody(request: Request<T>): RequestBody {
        val body = request.body ?: return ByteArray(0).toRequestBody()
        val serializer = request.serializer
            ?: error("Missing serializer for MoonGetter request body")
        val json = MoonJson.encodeToString(serializer, body)
        return if (request.asFormUrlEncoded) {
            FormBody.Builder().apply {
                jsonToFormFields(json).forEach { (key, value) -> add(key, value) }
            }.build()
        } else {
            json.toRequestBody(JSON_MEDIA_TYPE)
        }
    }

    private fun readMoonResponse(response: OkHttpResponse, bodyNeeded: Boolean): Response {
        val finalUrl = response.request.url
        val bodyText = if (bodyNeeded) {
            response.body?.let { readCapped(it.source(), MAX_BODY_BYTES) }?.toString(Charsets.UTF_8)
                ?: ""
        } else {
            ""
        }
        // OkHttp 4: Headers.toMap() is Map<String, List<String>>; MoonGetter
        // wants single-valued headers, so join repeated values like HTTP does.
        val headers = response.headers.names().associateWith { name ->
            response.headers.values(name).joinToString(", ")
        }
        return object : Response {
            override val statusCode: Int = response.code
            override val headers: Map<String, String> = headers
            override val body: ResponseBody = object : ResponseBody {
                override fun asString(): String = bodyText
            }
            override val url: Url = object : Url {
                override val toString: String = finalUrl.toString()
                override val host: String = finalUrl.host
            }
        }
    }

    companion object {
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
        private const val MAX_BODY_BYTES = 8L * 1024 * 1024

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

        // Mirrors the Ktor adapter's serializer settings (encodeDefaults so
        // server payloads keep fields the server actually branches on).
        internal val MoonJson = Json { encodeDefaults = true }

        /**
         * [params] applied to [url] with replace semantics (Ktor
         * `parameters[key] = value`). Unparseable URLs and empty params pass
         * through untouched instead of throwing into an extractor.
         */
        internal fun appendQueryParams(url: String, params: Map<String, String>): String {
            if (params.isEmpty()) return url
            val parsed = url.toHttpUrlOrNull() ?: return url
            val builder = parsed.newBuilder()
            params.forEach { (key, value) -> builder.setQueryParameter(key, value) }
            return builder.build().toString()
        }

        /**
         * Flat JSON object -> form fields. String/number/boolean primitives
         * stringify; nested objects/arrays/nulls are skipped (a form field
         * cannot carry them, and stringifying would corrupt the payload).
         * Malformed or non-object input yields an empty map.
         */
        internal fun jsonToFormFields(json: String): Map<String, String> {
            val root = runCatching { MoonJson.parseToJsonElement(json) }.getOrNull() as? JsonObject
                ?: return emptyMap()
            return root.entries.mapNotNull { (key, value) ->
                val primitive = value as? JsonPrimitive ?: return@mapNotNull null
                if (primitive.isString || primitive.content != "null") {
                    key to primitive.content
                } else {
                    null
                }
            }.toMap()
        }

        /** Reads at most [maxBytes] from [source]; extra bytes are dropped, not buffered. */
        private fun readCapped(source: okio.BufferedSource, maxBytes: Long): ByteArray {
            val sink = Buffer()
            var remaining = maxBytes.coerceAtLeast(0L)
            while (remaining > 0) {
                val read = source.read(sink, minOf(8192L, remaining))
                if (read == -1L) break
                remaining -= read
            }
            return sink.readByteArray()
        }
    }
}
