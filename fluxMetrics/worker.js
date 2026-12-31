/* Flux anonymous usage counter — live users, total users, downloads. No PII. */
const LIVE_WINDOW_MS = 5 * 60 * 1000;
const ID_RE = /^[A-Za-z0-9_-]{16,64}$/;
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Cache-Control': 'no-store',
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...CORS, 'Content-Type': 'application/json; charset=utf-8' },
  });
}

async function stats(env) {
  const now = Date.now();
  const [live, total, downloads] = await env.DB.batch([
    env.DB.prepare('SELECT COUNT(*) AS n FROM users WHERE last_seen >= ?').bind(now - LIVE_WINDOW_MS),
    env.DB.prepare('SELECT COUNT(*) AS n FROM users'),
    env.DB.prepare('SELECT COUNT(*) AS n FROM downloads'),
  ]);
  return {
    liveUsers: live.results[0]?.n ?? 0,
    totalUsers: total.results[0]?.n ?? 0,
    downloads: downloads.results[0]?.n ?? 0,
    ts: now,
  };
}

const PAGE = `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Flux usage</title><style>
body{margin:0;background:#0b0b0d;color:#fff;font:16px system-ui,sans-serif;display:grid;place-items:center;min-height:100vh}
main{display:grid;gap:16px;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));padding:24px;width:min(720px,100%)}
.card{background:#16161b;border:1px solid #2b2b33;border-radius:14px;padding:20px;text-align:center}
.n{font-size:38px;font-weight:700;color:#7ce7ff}.l{font-size:12px;letter-spacing:.08em;text-transform:uppercase;color:#8b8b96;margin-top:6px}
</style></head><body><main>
<div class="card"><div class="n" id="live">-</div><div class="l">Live users</div></div>
<div class="card"><div class="n" id="total">-</div><div class="l">Total users</div></div>
<div class="card"><div class="n" id="downloads">-</div><div class="l">Downloads</div></div>
</main><script>
async function tick(){try{const r=await fetch('/stats');const d=await r.json();
live.textContent=d.liveUsers;total.textContent=d.totalUsers;downloads.textContent=d.downloads;}catch(e){}}
tick();setInterval(tick,10000);
</script></body></html>`;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });

    if (request.method === 'GET' && url.pathname === '/') {
      return new Response(PAGE, { headers: { ...CORS, 'Content-Type': 'text/html; charset=utf-8' } });
    }
    if (request.method === 'GET' && url.pathname === '/stats') {
      return json(await stats(env));
    }
    if (request.method === 'POST' && url.pathname === '/event') {
      let body;
      try { body = await request.json(); } catch { return json({ ok: false, error: 'bad json' }, 400); }
      const id = typeof body?.id === 'string' ? body.id.trim() : '';
      const event = body?.event;
      if (!ID_RE.test(id) || !['open', 'heartbeat', 'download'].includes(event)) {
        return json({ ok: false, error: 'invalid payload' }, 400);
      }
      const now = Date.now();
      const statements = [
        env.DB.prepare(
          'INSERT INTO users (install_id, first_seen, last_seen) VALUES (?, ?, ?) ' +
          'ON CONFLICT(install_id) DO UPDATE SET last_seen = excluded.last_seen',
        ).bind(id, now, now),
      ];
      if (event === 'download') {
        statements.push(env.DB.prepare('INSERT OR IGNORE INTO downloads (install_id, ts) VALUES (?, ?)').bind(id, now));
      }
      await env.DB.batch(statements);
      return json({ ok: true });
    }
    return json({ ok: false, error: 'not found' }, 404);
  },
};
