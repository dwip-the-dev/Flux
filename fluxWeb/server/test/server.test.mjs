import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildAddonEndpoint,
  corsOriginAllowed,
  createFluxServer,
  filterLiveHttpAddonStreams,
  isLegacyTvUserAgent,
  rewriteM3u8Playlist,
} from '../app.mjs';
import {
  checkEmbedFrameHeaders,
  extractDirectMediaUrlsFromHtml,
  extractInnerIframeUrl,
  looksLikeBrokenEmbedHtml,
} from '../directSources.mjs';
import { normalizeInfoHash, buildMagnetUri } from '../debrid.mjs';
import { TransferStore } from '../transferStore.mjs';
import {
  isMetadataOrLinkLocal,
  isPrivateOrReservedIp,
  sanitizeForwardHeaders,
  validateHttpUrl,
  validateHttpUrlForFetch,
} from '../urlSafety.mjs';

test('CORS only allows same-host browser origins', () => {
  assert.equal(corsOriginAllowed('http://192.168.1.5:5173', '192.168.1.5:3200'), true);
  assert.equal(corsOriginAllowed('http://localhost:5173', 'localhost:3200'), true);
  assert.equal(corsOriginAllowed('http://localhost:5173', '127.0.0.1:3200'), true);
  assert.equal(corsOriginAllowed('https://evil.example', '192.168.1.5:3200'), false);
  assert.equal(corsOriginAllowed('http://192.168.1.5.evil.example', '192.168.1.5:3200'), false);
  assert.equal(corsOriginAllowed('javascript:alert(1)', 'localhost:3200'), false);
});

test('TransferStore enforces one-time, one-way delivery and TTL', () => {
  let fakeNow = 1000;
  const store = new TransferStore({ ttlMs: 5000, now: () => fakeNow });
  const { id } = store.createSession();

  assert.equal(store.poll(id).status, 'waiting');
  assert.equal(store.submit(id, { v: 1, addons: [{ name: 'Torrentio' }] }).ok, true);

  // Second submit to same session must fail (one-time)
  const secondSubmit = store.submit(id, { v: 1 });
  assert.equal(secondSubmit.ok, false);
  assert.equal(secondSubmit.status, 409);

  // First read delivers payload and deletes session immediately
  const firstRead = store.poll(id);
  assert.equal(firstRead.status, 'ready');
  assert.deepEqual(firstRead.payload, { v: 1, addons: [{ name: 'Torrentio' }] });

  // Second read sees session gone
  const secondRead = store.poll(id);
  assert.equal(secondRead.status, 'expired');
  assert.equal(secondRead.httpStatus, 404);

  // Expired session rejected on submit
  const { id: expId } = store.createSession();
  fakeNow += 6000;
  assert.equal(store.submit(expId, { v: 1 }).status, 404);
});

test('urlSafety blocks private/metadata hosts by default and sanitizes headers', () => {
  assert.equal(isPrivateOrReservedIp('127.0.0.1'), true);
  assert.equal(isPrivateOrReservedIp('169.254.169.254'), true);
  assert.equal(isPrivateOrReservedIp('192.168.1.45'), true);
  assert.equal(isPrivateOrReservedIp('::1'), true);
  assert.equal(isPrivateOrReservedIp('8.8.8.8'), false);

  assert.equal(validateHttpUrl('http://127.0.0.1:8090/manifest.json'), null);
  assert.equal(validateHttpUrl('file:///etc/passwd'), null);
  assert.equal(
    validateHttpUrl('http://192.168.1.20:8090/', { allowPrivate: true }),
    'http://192.168.1.20:8090/'
  );
  assert.equal(
    validateHttpUrl('https://v3-cinemeta.strem.io/manifest.json'),
    'https://v3-cinemeta.strem.io/manifest.json'
  );

  const safe = sanitizeForwardHeaders({
    Referer: 'https://example.com',
    Cookie: 'secret=1',
    Authorization: 'Bearer abc',
    'X-Test': 'ok\r\nInjected: bad',
  });
  assert.deepEqual(safe, { Referer: 'https://example.com' });
});

test('urlSafety blocks IPv6-mapped IPv4 loopback and metadata targets', async () => {
  assert.equal(isPrivateOrReservedIp('::ffff:7f00:1'), true);
  assert.equal(isPrivateOrReservedIp('::ffff:a9fe:a9fe'), true);
  assert.equal(isPrivateOrReservedIp('[::ffff:192.168.1.1]'), true);
  assert.equal(isPrivateOrReservedIp('64:ff9b::7f00:1'), true);
  assert.equal(isPrivateOrReservedIp('::ffff:8.8.8.8'), false);
  assert.equal(isMetadataOrLinkLocal('::ffff:a9fe:a9fe'), true);
  assert.equal(validateHttpUrl('http://[::ffff:7f00:1]/'), null);
  assert.equal(validateHttpUrl('http://[::ffff:a9fe:a9fe]/', { allowPrivate: true }), null);
  assert.equal(await validateHttpUrlForFetch('http://[::ffff:a9fe:a9fe]/', { allowPrivate: true }), null);
  assert.equal(await validateHttpUrlForFetch('http://[::1]/', { allowPrivate: true }), null);
});

test('buildAddonEndpoint preserves addon config path and query params', () => {
  assert.equal(
    buildAddonEndpoint('https://torrentio.strem.fun/qualityfilter=480p/manifest.json?key=1', '/stream/movie/tt123.json'),
    'https://torrentio.strem.fun/qualityfilter=480p/stream/movie/tt123.json?key=1'
  );
  assert.equal(
    buildAddonEndpoint('https://v3-cinemeta.strem.io', '/catalog/movie/top.json'),
    'https://v3-cinemeta.strem.io/catalog/movie/top.json'
  );
});

test('rewriteM3u8Playlist rewrites segments and key URIs through /api/stream', () => {
  const m3u8 = [
    '#EXTM3U',
    '#EXT-X-KEY:METHOD=AES-128,URI="keys/k.key"',
    '#EXTINF:4.0,',
    'seg1.ts',
  ].join('\n');
  const out = rewriteM3u8Playlist(m3u8, 'https://cdn.example.com/hls/master.m3u8', { Referer: 'https://cdn.example.com' });
  assert.match(out, /URI="\/api\/stream\?url=https%3A%2F%2Fcdn\.example\.com%2Fhls%2Fkeys%2Fk\.key&headers=/);
  assert.match(out, /\/api\/stream\?url=https%3A%2F%2Fcdn\.example\.com%2Fhls%2Fseg1\.ts&headers=/);
});

test('normalizeInfoHash and buildMagnetUri handle hex and base32 hashes', () => {
  const hex = 'ABCDEF1234567890ABCDEF1234567890ABCDEF12';
  assert.equal(normalizeInfoHash(hex), hex.toLowerCase());
  assert.equal(
    normalizeInfoHash(null, `magnet:?xt=urn:btih:${hex}`),
    hex.toLowerCase()
  );
  const mag = buildMagnetUri(hex.toLowerCase(), 'Test Movie', ['udp://tracker.opentrackr.org:1337']);
  assert.match(mag, /^magnet:\?xt=urn:btih:abcdef/);
  assert.match(mag, /dn=Test%20Movie/);
});

test('HTTP integration: transfer init -> submit -> poll -> consumed', async () => {
  const server = createFluxServer({
    hlsManager: {
      isAvailable: () => false,
      stopAll: () => {},
    },
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  try {
    const { port } = server.address();
    const base = `http://127.0.0.1:${port}`;

    const infoRes = await fetch(`${base}/api/server-info`);
    assert.equal(infoRes.status, 200);
    const info = await infoRes.json();
    assert.equal(info.port, port);
    assert.equal(info.ffmpegAvailable, false);

    const initRes = await fetch(`${base}/api/transfer/init`, { method: 'POST' });
    assert.equal(initRes.status, 201);
    const { id } = await initRes.json();

    const waitRes = await fetch(`${base}/api/transfer/${id}`);
    assert.equal((await waitRes.json()).status, 'waiting');

    const submitRes = await fetch(`${base}/api/transfer/${id}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ v: 1, settings: { autoplay: true } }),
    });
    assert.equal(submitRes.status, 200);

    const readyRes = await fetch(`${base}/api/transfer/${id}`);
    const readyJson = await readyRes.json();
    assert.equal(readyJson.status, 'ready');
    assert.equal(readyJson.payload.settings.autoplay, true);

    const afterRes = await fetch(`${base}/api/transfer/${id}`);
    assert.equal(afterRes.status, 404);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test('embed inspection helpers reject XFO DENY, broken pages, and extract valid media/iframes', () => {
  assert.equal(checkEmbedFrameHeaders({ 'x-frame-options': 'DENY' }).allowed, false);
  assert.equal(checkEmbedFrameHeaders({ 'x-frame-options': 'SAMEORIGIN' }).allowed, false);
  assert.equal(checkEmbedFrameHeaders({ 'x-frame-options': 'ALLOWALL' }).allowed, true);
  assert.equal(
    checkEmbedFrameHeaders({ 'content-security-policy': "default-src *; frame-ancestors 'self'" }).allowed,
    false
  );
  assert.equal(
    checkEmbedFrameHeaders({ 'content-security-policy': 'frame-ancestors *' }).allowed,
    true
  );

  assert.equal(looksLikeBrokenEmbedHtml('<html><title>404 Not Found</title></html>'), true);
  assert.equal(looksLikeBrokenEmbedHtml('<title>Just a moment...</title>'), true);
  assert.equal(
    looksLikeBrokenEmbedHtml(`<html><body><div id="app"></div>${'<script></script>'.repeat(12)}</body></html>`),
    false
  );

  assert.equal(
    extractInnerIframeUrl(
      '<iframe src="https://ads.doubleclick.net/ad"></iframe><iframe src="//player.example.com/e/1"></iframe>',
      'https://wrap.example.com/movie/1'
    ),
    'https://player.example.com/e/1'
  );
  assert.deepEqual(
    extractDirectMediaUrlsFromHtml(
      'var s="https:\\/\\/cdn.example.com\\/stream.m3u8?tok=1"; var ad="https://propellerads.com/v.mp4";'
    ),
    ['https://cdn.example.com/stream.m3u8?tok=1']
  );
});

test('filterLiveHttpAddonStreams drops dead HTTP URLs while preserving torrents and reachable URLs', async () => {
  const input = [
    { name: 'Dead HTTP', url: 'https://dead-host.invalid/movie.mp4' },
    { name: 'Live HLS', url: 'https://live-cdn.example/master.m3u8' },
    { name: 'Torrent 4K', infoHash: 'abcdef1234567890abcdef1234567890abcdef12' },
  ];
  const out = await filterLiveHttpAddonStreams(input, async (url) => url.includes('live-cdn.example'));
  assert.deepEqual(
    out.map((s) => s.name),
    ['Live HLS', 'Torrent 4K']
  );
});

test('isLegacyTvUserAgent catches old TV engines and spares modern browsers', () => {
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/53.0.2785.34 Safari/537.36 WebAppManager'),
    true
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (SMART-TV; Linux; Tizen 4.0) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/2.1 TV Safari/537.36'),
    true
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (Unknown; Linux armv7l) AppleWebKit/537.1+ (KHTML, like Gecko) Safari/537.1+ LG Browser/6.00.00(+mouse+3D+SCREEN+TUNER; LGE; NetCast; TV)'),
    true
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/79.0.3945.136 Safari/537.36'),
    true
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'),
    false
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15'),
    false
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0'),
    false
  );
  assert.equal(
    isLegacyTvUserAgent('Mozilla/5.0 (SMART-TV; Linux; Tizen 8.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.0.0 TV Safari/537.36'),
    false
  );
});

test('HTTP integration: /tv serves ES5 TV mode and legacy UA redirects with ?modern=1 override', async () => {
  const server = createFluxServer({
    hlsManager: {
      isAvailable: () => false,
      stopAll: () => {},
    },
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  try {
    const { port } = server.address();
    const base = `http://127.0.0.1:${port}`;

    const tvRes = await fetch(`${base}/tv`);
    assert.equal(tvRes.status, 200);
    assert.match(tvRes.headers.get('content-type') || '', /text\/html/);
    const tvHtml = await tvRes.text();
    assert.match(tvHtml, /\/tv\/app\.js/);
    assert.doesNotMatch(tvHtml, /type="module"/);

    const jsRes = await fetch(`${base}/tv/app.js`);
    assert.equal(jsRes.status, 200);
    assert.match(jsRes.headers.get('content-type') || '', /javascript/);

    const cssRes = await fetch(`${base}/tv/style.css`);
    assert.equal(cssRes.status, 200);
    assert.match(cssRes.headers.get('content-type') || '', /text\/css/);

    const legacyRes = await fetch(`${base}/legacy`);
    assert.equal(legacyRes.status, 200);

    const qrRes = await fetch(`${base}/api/qr.png?data=${encodeURIComponent('flux://web-setup?id=abc123')}`);
    assert.equal(qrRes.status, 200);
    assert.match(qrRes.headers.get('content-type') || '', /image\/png/);
    const qrBuf = new Uint8Array(await qrRes.arrayBuffer());
    // PNG magic header: 0x89 0x50 0x4E 0x47
    assert.equal(qrBuf[0], 0x89);
    assert.equal(qrBuf[1], 0x50);
    assert.equal(qrBuf[2], 0x4e);
    assert.equal(qrBuf[3], 0x47);

    const badQrRes = await fetch(`${base}/api/qr.png`);
    assert.equal(badQrRes.status, 400);

    const oldTvUa = 'Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 Chrome/53.0.2785.34 Safari/537.36';
    const redirRes = await fetch(`${base}/`, {
      redirect: 'manual',
      headers: { 'User-Agent': oldTvUa },
    });
    assert.equal(redirRes.status, 302);
    assert.equal(redirRes.headers.get('location'), '/tv');

    const modernBypass = await fetch(`${base}/?modern=1`, {
      redirect: 'manual',
      headers: { 'User-Agent': oldTvUa },
    });
    assert.notEqual(modernBypass.status, 302);
    assert.match(modernBypass.headers.get('set-cookie') || '', /fluxweb_ui=modern/);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
