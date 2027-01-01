import { validateHttpUrl } from './urlSafety.mjs';

async function fetchBounded(url, init = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 15_000);
  try {
    return await fetch(url, { ...init, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

const HEX_HASH_RE = /^[a-f0-9]{40}$/;
const BASE32_HASH_RE = /^[a-z2-7]{32}$/;

export function normalizeInfoHash(infoHash, url) {
  if (typeof infoHash === 'string') {
    const clean = infoHash.trim().toLowerCase();
    if (HEX_HASH_RE.test(clean) || BASE32_HASH_RE.test(clean)) return clean;
  }
  if (typeof url === 'string') {
    const m = url.match(/btih:([a-fA-F0-9]{40}|[a-zA-Z2-7]{32})/i);
    if (m) return m[1].toLowerCase();
  }
  return null;
}

export function buildMagnetUri(hash, name, trackers = []) {
  const params = [`xt=urn:btih:${hash}`];
  if (name) params.push(`dn=${encodeURIComponent(name)}`);
  if (Array.isArray(trackers)) {
    for (const tr of trackers.slice(0, 12)) {
      if (typeof tr === 'string' && tr.trim()) {
        params.push(`tr=${encodeURIComponent(tr.trim())}`);
      }
    }
  }
  return `magnet:?${params.join('&')}`;
}

const VIDEO_EXT_RE = /\.(mkv|mp4|webm|avi|mov|m4v|ts|m2ts)(\?|$)/i;

function pickBestFile(files, fileIdx) {
  if (!Array.isArray(files) || files.length === 0) return null;
  if (typeof fileIdx === 'number' && fileIdx >= 0 && fileIdx < files.length) {
    return files[fileIdx];
  }
  const videos = files.filter((f) => VIDEO_EXT_RE.test(f?.path || f?.name || f?.short_name || ''));
  const pool = videos.length > 0 ? videos : files;
  return [...pool].sort((a, b) => (b.bytes || b.size || 0) - (a.bytes || a.size || 0))[0] || files[0];
}

async function resolveRealDebrid(magnet, apiKey, fileIdx) {
  const headers = { Authorization: `Bearer ${apiKey}` };
  const body = new URLSearchParams({ magnet });
  const addRes = await fetchBounded('https://api.real-debrid.com/rest/1.0/torrents/addMagnet', {
    method: 'POST',
    headers,
    body,
  });
  if (!addRes.ok) throw new Error(`Real-Debrid addMagnet failed (${addRes.status})`);
  const added = await addRes.json();
  const torrentId = added.id;
  if (!torrentId) throw new Error('Real-Debrid returned no torrent id');

  const infoRes = await fetchBounded(`https://api.real-debrid.com/rest/1.0/torrents/info/${torrentId}`, { headers });
  if (!infoRes.ok) throw new Error(`Real-Debrid info failed (${infoRes.status})`);
  let info = await infoRes.json();

  if (Array.isArray(info.files) && info.files.length > 0) {
    const picked = pickBestFile(info.files, fileIdx);
    const ids = picked?.id ? String(picked.id) : 'all';
    await fetchBounded(`https://api.real-debrid.com/rest/1.0/torrents/selectFiles/${torrentId}`, {
      method: 'POST',
      headers,
      body: new URLSearchParams({ files: ids }),
    });
  }

  for (let i = 0; i < 6; i++) {
    const pollRes = await fetchBounded(`https://api.real-debrid.com/rest/1.0/torrents/info/${torrentId}`, { headers });
    if (pollRes.ok) {
      info = await pollRes.json();
      if (Array.isArray(info.links) && info.links.length > 0) break;
    }
    await new Promise((r) => setTimeout(r, 1200));
  }

  const link = info.links?.[0];
  if (!link) throw new Error('Torrent is not cached on Real-Debrid yet');

  const unrestrictRes = await fetchBounded('https://api.real-debrid.com/rest/1.0/unrestrict/link', {
    method: 'POST',
    headers,
    body: new URLSearchParams({ link }),
  });
  if (!unrestrictRes.ok) throw new Error(`Real-Debrid unrestrict failed (${unrestrictRes.status})`);
  const unrestricted = await unrestrictRes.json();
  if (!unrestricted.download) throw new Error('Real-Debrid returned no download URL');
  return { url: unrestricted.download, provider: 'Real-Debrid' };
}

async function resolveAllDebrid(magnet, apiKey, fileIdx) {
  const headers = { Authorization: `Bearer ${apiKey}` };
  const addRes = await fetchBounded(
    `https://api.alldebrid.com/v4/magnet/upload?agent=FluxWeb&magnets[]=${encodeURIComponent(magnet)}`,
    { headers }
  );
  if (!addRes.ok) throw new Error(`AllDebrid upload failed (${addRes.status})`);
  const added = await addRes.json();
  const mag = added?.data?.magnets?.[0];
  if (!mag?.id) throw new Error(added?.error?.message || 'AllDebrid upload returned no id');

  const statusRes = await fetchBounded(
    `https://api.alldebrid.com/v4/magnet/status?agent=FluxWeb&id=${encodeURIComponent(mag.id)}`,
    { headers }
  );
  if (!statusRes.ok) throw new Error(`AllDebrid status failed (${statusRes.status})`);
  const statusJson = await statusRes.json();
  const links = statusJson?.data?.magnets?.links || [];
  if (!Array.isArray(links) || links.length === 0) {
    throw new Error('Torrent is not cached on AllDebrid yet');
  }
  const picked = pickBestFile(links, fileIdx);
  const unlockRes = await fetchBounded(
    `https://api.alldebrid.com/v4/link/unlock?agent=FluxWeb&link=${encodeURIComponent(picked.link)}`,
    { headers }
  );
  if (!unlockRes.ok) throw new Error(`AllDebrid unlock failed (${unlockRes.status})`);
  const unlocked = await unlockRes.json();
  const url = unlocked?.data?.link;
  if (!url) throw new Error('AllDebrid returned no unlocked link');
  return { url, provider: 'AllDebrid' };
}

async function resolveTorBox(magnet, apiKey, fileIdx) {
  const headers = { Authorization: `Bearer ${apiKey}` };
  const form = new FormData();
  form.set('magnet', magnet);
  const createRes = await fetchBounded('https://api.torbox.app/v1/api/torrents/createtorrent', {
    method: 'POST',
    headers,
    body: form,
  });
  if (!createRes.ok) throw new Error(`TorBox create failed (${createRes.status})`);
  const created = await createRes.json();
  const torrentId = created?.data?.torrent_id;
  if (!torrentId) throw new Error(created?.detail || 'TorBox returned no torrent_id');

  const listRes = await fetchBounded(
    `https://api.torbox.app/v1/api/torrents/mylist?id=${encodeURIComponent(torrentId)}`,
    { headers }
  );
  if (!listRes.ok) throw new Error(`TorBox list failed (${listRes.status})`);
  const listJson = await listRes.json();
  const files = listJson?.data?.files || [];
  const picked = pickBestFile(files, fileIdx);
  const fileId = picked?.id ?? 0;

  const dlRes = await fetchBounded(
    `https://api.torbox.app/v1/api/torrents/requestdl?token=${encodeURIComponent(apiKey)}&torrent_id=${encodeURIComponent(torrentId)}&file_id=${encodeURIComponent(fileId)}`
  );
  if (!dlRes.ok) throw new Error(`TorBox requestdl failed (${dlRes.status})`);
  const dlJson = await dlRes.json();
  if (!dlJson?.data) throw new Error(dlJson?.detail || 'TorBox returned no download URL');
  return { url: dlJson.data, provider: 'TorBox' };
}

async function resolvePremiumize(magnet, apiKey, fileIdx) {
  const headers = { Authorization: `Bearer ${apiKey}` };
  const res = await fetchBounded('https://www.premiumize.me/api/transfer/directdl', {
    method: 'POST',
    headers,
    body: new URLSearchParams({ src: magnet }),
  });
  if (!res.ok) throw new Error(`Premiumize failed (${res.status})`);
  const json = await res.json();
  if (json.status !== 'success' || !Array.isArray(json.content) || json.content.length === 0) {
    throw new Error(json.message || 'Not cached on Premiumize');
  }
  const picked = pickBestFile(json.content, fileIdx);
  if (!picked?.link) throw new Error('Premiumize returned no stream link');
  return { url: picked.link, provider: 'Premiumize' };
}

function resolveTorrServe(magnet, torrServeUrl, fileIdx) {
  const base = validateHttpUrl(torrServeUrl, { allowPrivate: true });
  if (!base) throw new Error('Invalid TorrServe URL');
  const cleanBase = base.replace(/\/+$/, '');
  const idx = typeof fileIdx === 'number' && fileIdx >= 0 ? fileIdx + 1 : 1;
  return {
    url: `${cleanBase}/stream?link=${encodeURIComponent(magnet)}&index=${idx}&play`,
    provider: 'TorrServe',
  };
}

export async function resolveTorrentStream({ infoHash, url, title, fileIdx, trackers, debrid }) {
  const hash = normalizeInfoHash(infoHash, url);
  if (!hash) {
    throw new Error('Missing or invalid infoHash on torrent stream');
  }
  const magnet = buildMagnetUri(hash, title, trackers);
  const errors = [];

  if (debrid?.realDebridKey) {
    try {
      return await resolveRealDebrid(magnet, debrid.realDebridKey.trim(), fileIdx);
    } catch (e) {
      errors.push(e.message);
    }
  }
  if (debrid?.torBoxKey) {
    try {
      return await resolveTorBox(magnet, debrid.torBoxKey.trim(), fileIdx);
    } catch (e) {
      errors.push(e.message);
    }
  }
  if (debrid?.allDebridKey) {
    try {
      return await resolveAllDebrid(magnet, debrid.allDebridKey.trim(), fileIdx);
    } catch (e) {
      errors.push(e.message);
    }
  }
  if (debrid?.premiumizeKey) {
    try {
      return await resolvePremiumize(magnet, debrid.premiumizeKey.trim(), fileIdx);
    } catch (e) {
      errors.push(e.message);
    }
  }
  if (debrid?.torrServeUrl) {
    try {
      return resolveTorrServe(magnet, debrid.torrServeUrl.trim(), fileIdx);
    } catch (e) {
      errors.push(e.message);
    }
  }

  if (errors.length === 0) {
    throw new Error('No Debrid API key or TorrServe URL configured. Import from Flux phone or add one in Settings.');
  }
  throw new Error(errors.join(' | '));
}

export async function fetchDebridCloudFiles(debrid) {
  const tasks = [];

  if (debrid?.realDebridKey) {
    const key = debrid.realDebridKey.trim();
    tasks.push(
      (async () => {
        const res = await fetchBounded('https://api.real-debrid.com/rest/1.0/downloads?limit=50', {
          headers: { Authorization: `Bearer ${key}` },
        });
        if (!res.ok) return [];
        const arr = await res.json();
        return Array.isArray(arr)
          ? arr.map((d) => ({
              id: `rd:${d.id}`,
              provider: 'Real-Debrid',
              filename: d.filename || 'Download',
              sizeBytes: Number(d.filesize || 0),
              url: d.download || '',
              createdAt: d.generated || '',
            }))
          : [];
      })().catch(() => [])
    );
  }

  if (debrid?.torBoxKey) {
    const key = debrid.torBoxKey.trim();
    tasks.push(
      (async () => {
        const res = await fetchBounded('https://api.torbox.app/v1/api/torrents/mylist', {
          headers: { Authorization: `Bearer ${key}` },
        });
        if (!res.ok) return [];
        const json = await res.json();
        const list = Array.isArray(json?.data) ? json.data : [];
        const out = [];
        for (const t of list.slice(0, 40)) {
          const files = Array.isArray(t.files) ? t.files : [];
          const best = pickBestFile(files);
          if (!best) continue;
          out.push({
            id: `tb:${t.id}:${best.id}`,
            provider: 'TorBox',
            filename: best.short_name || best.name || t.name || 'TorBox file',
            sizeBytes: Number(best.size || t.size || 0),
            torrentId: t.id,
            fileId: best.id,
            createdAt: t.created_at || '',
          });
        }
        return out;
      })().catch(() => [])
    );
  }

  if (debrid?.allDebridKey) {
    const key = debrid.allDebridKey.trim();
    tasks.push(
      (async () => {
        const res = await fetchBounded('https://api.alldebrid.com/v4/user/history?agent=FluxWeb', {
          headers: { Authorization: `Bearer ${key}` },
        });
        if (!res.ok) return [];
        const json = await res.json();
        const links = Array.isArray(json?.data?.links) ? json.data.links : [];
        return links.slice(0, 50).map((l, idx) => ({
          id: `ad:${idx}:${l.link || ''}`,
          provider: 'AllDebrid',
          filename: l.filename || l.link || 'AllDebrid item',
          sizeBytes: Number(l.size || 0),
          rawLink: l.link || '',
        }));
      })().catch(() => [])
    );
  }

  const results = await Promise.all(tasks);
  return results.flat();
}

export async function unrestrictDebridCloudItem({ item, debrid }) {
  if (item?.url) {
    return { url: item.url, provider: item.provider };
  }
  if (item?.provider === 'TorBox' && debrid?.torBoxKey && item.torrentId != null) {
    const dlRes = await fetchBounded(
      `https://api.torbox.app/v1/api/torrents/requestdl?token=${encodeURIComponent(debrid.torBoxKey.trim())}&torrent_id=${encodeURIComponent(item.torrentId)}&file_id=${encodeURIComponent(item.fileId ?? 0)}`
    );
    if (!dlRes.ok) throw new Error(`TorBox requestdl failed (${dlRes.status})`);
    const dlJson = await dlRes.json();
    if (!dlJson?.data) throw new Error('TorBox returned no stream URL');
    return { url: dlJson.data, provider: 'TorBox' };
  }
  if (item?.provider === 'AllDebrid' && debrid?.allDebridKey && item.rawLink) {
    const unlockRes = await fetchBounded(
      `https://api.alldebrid.com/v4/link/unlock?agent=FluxWeb&link=${encodeURIComponent(item.rawLink)}`,
      { headers: { Authorization: `Bearer ${debrid.allDebridKey.trim()}` } }
    );
    if (!unlockRes.ok) throw new Error(`AllDebrid unlock failed (${unlockRes.status})`);
    const unlocked = await unlockRes.json();
    const url = unlocked?.data?.link;
    if (!url) throw new Error('AllDebrid returned no link');
    return { url, provider: 'AllDebrid' };
  }
  throw new Error('Cannot play this cloud item');
}
