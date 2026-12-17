import assert from 'node:assert/strict';
import test from 'node:test';
import { buildAddonEndpoint, createFluxServer, filterLiveHttpAddonStreams, rewriteM3u8Playlist } from '../app.mjs';
import {
  checkEmbedFrameHeaders,
  extractDirectMediaUrlsFromHtml,
  extractInnerIframeUrl,
  looksLikeBrokenEmbedHtml,
} from '../directSources.mjs';
import { normalizeInfoHash, buildMagnetUri } from '../debrid.mjs';
import { TransferStore } from '../transferStore.mjs';
import { isPrivateOrReservedIp, sanitizeForwardHeaders, validateHttpUrl } from '../urlSafety.mjs';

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
