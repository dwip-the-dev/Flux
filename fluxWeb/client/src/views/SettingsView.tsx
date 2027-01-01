import React, { useEffect, useRef, useState } from 'react';
import {
  CheckCircle2,
  Download,
  ExternalLink,
  Link2,
  Loader2,
  QrCode,
  RefreshCw,
  Server,
  Trash2,
  Tv,
  Upload,
} from 'lucide-react';
import {
  anilistSyncNow,
  fetchMdblistList,
  getServerInfo,
  simklPollPinAuth,
  simklStartPinAuth,
  simklSyncNow,
  traktPollDeviceAuth,
  traktStartDeviceAuth,
  traktSyncNow,
  type ServerInfo,
} from '../lib/api';
import { safeHref } from '../lib/safeHref';
import { useFluxStore } from '../store/fluxStore';

interface SettingsViewProps {
  onOpenQr: () => void;
}

export const SettingsView: React.FC<SettingsViewProps> = ({ onOpenQr }) => {
  const {
    state,
    updateAccounts,
    updateSettings,
    updateProviderUrls,
    mergeSyncedLists,
    applyTransferPayload,
    exportAllJson,
    clearAllData,
    setLiveError,
  } = useFluxStore();

  const [serverInfo, setServerInfo] = useState<ServerInfo | null>(null);
  const [notice, setNotice] = useState<string>('');
  const [busyAction, setBusyAction] = useState<string | null>(null);

  // Trakt Device Code flow
  const [traktCode, setTraktCode] = useState<{
    device_code: string;
    user_code: string;
    verification_url: string;
  } | null>(null);

  // Simkl PIN flow
  const [simklPin, setSimklPin] = useState<{
    user_code: string;
    verification_url: string;
  } | null>(null);

  // MDBList import
  const [mdbListInput, setMdbListInput] = useState('');
  const fileInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    getServerInfo().then(setServerInfo).catch(() => {});
  }, []);

  // Poll Trakt Device Code
  useEffect(() => {
    if (!traktCode || !state.accounts.traktClientId) return;
    const timer = window.setInterval(async () => {
      try {
        const res = await traktPollDeviceAuth({
          clientId: state.accounts.traktClientId,
          clientSecret: state.accounts.traktClientSecret,
          code: traktCode.device_code,
        });
        if (res.status === 'success' && res.accessToken) {
          window.clearInterval(timer);
          updateAccounts({
            traktAccessToken: res.accessToken,
            traktRefreshToken: res.refreshToken || '',
            traktUsername: res.username || '',
          });
          setTraktCode(null);
          setNotice(`Connected Trakt${res.username ? ` as @${res.username}` : ''}!`);
        } else if (res.status === 'expired' || res.status === 'denied') {
          window.clearInterval(timer);
          setTraktCode(null);
          setLiveError(`Trakt authorization ${res.status}.`);
        }
      } catch {
        // retry next tick
      }
    }, 5000);
    return () => window.clearInterval(timer);
  }, [traktCode, state.accounts.traktClientId, state.accounts.traktClientSecret, updateAccounts, setLiveError]);

  // Poll Simkl PIN
  useEffect(() => {
    if (!simklPin || !state.accounts.simklClientId) return;
    const timer = window.setInterval(async () => {
      try {
        const res = await simklPollPinAuth({
          clientId: state.accounts.simklClientId,
          userCode: simklPin.user_code,
        });
        if (res.status === 'success' && res.accessToken) {
          window.clearInterval(timer);
          updateAccounts({ simklAccessToken: res.accessToken });
          setSimklPin(null);
          setNotice('Connected Simkl!');
        }
      } catch {
        // retry next tick
      }
    }, 5000);
    return () => window.clearInterval(timer);
  }, [simklPin, state.accounts.simklClientId, updateAccounts]);

  const handleStartTrakt = async () => {
    setBusyAction('trakt-code');
    try {
      const code = await traktStartDeviceAuth(state.accounts.traktClientId);
      setTraktCode(code);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Failed to start Trakt login');
    } finally {
      setBusyAction(null);
    }
  };

  const handleSyncTrakt = async () => {
    setBusyAction('trakt-sync');
    try {
      const res = await traktSyncNow({
        clientId: state.accounts.traktClientId,
        accessToken: state.accounts.traktAccessToken,
      });
      if (res.username) updateAccounts({ traktUsername: res.username });
      mergeSyncedLists({ watchlist: res.watchlist, history: res.history });
      setNotice(
        `Synced Trakt: ${res.watchlist.length} watchlist, ${res.history.length} playback progress items.`
      );
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Trakt sync failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleStartSimkl = async () => {
    setBusyAction('simkl-pin');
    try {
      const pin = await simklStartPinAuth(state.accounts.simklClientId);
      setSimklPin(pin);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Failed to start Simkl login');
    } finally {
      setBusyAction(null);
    }
  };

  const handleSyncSimkl = async () => {
    setBusyAction('simkl-sync');
    try {
      const res = await simklSyncNow({
        clientId: state.accounts.simklClientId,
        accessToken: state.accounts.simklAccessToken,
      });
      mergeSyncedLists({ watchlist: res.watchlist });
      setNotice(`Synced Simkl: ${res.watchlist.length} items added to Watchlist.`);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Simkl sync failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleSyncAnilist = async () => {
    setBusyAction('anilist-sync');
    try {
      const res = await anilistSyncNow(state.accounts.anilistAccessToken);
      mergeSyncedLists({ watchlist: res.watchlist });
      setNotice(`Synced AniList (@${res.username}): ${res.watchlist.length} anime synced.`);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'AniList sync failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleImportMdblist = async () => {
    if (!mdbListInput.trim()) return;
    setBusyAction('mdblist');
    try {
      const res = await fetchMdblistList({
        listIdOrUrl: mdbListInput,
        apiKey: state.accounts.mdblistApiKey,
      });
      mergeSyncedLists({ watchlist: res.items });
      setMdbListInput('');
      setNotice(`Imported ${res.items.length} titles from MDBList into Watchlist.`);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'MDBList import failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleExport = () => {
    const json = exportAllJson();
    const blob = new Blob([json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `fluxweb-backup-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleImportFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const text = await file.text();
      const parsed = JSON.parse(text);
      const {
        importedAddons,
        importedPlugins,
        importedWatched,
        importedWatchlist,
        importedHistory,
        importedCustomLists,
      } = applyTransferPayload(parsed);
      setNotice(
        `Imported ${importedAddons} addon(s), ${importedPlugins} plugin(s), ${importedCustomLists} list(s), ${importedWatchlist} watchlist, ${importedWatched} watched, and ${importedHistory} history entries.`
      );
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Invalid backup file');
    } finally {
      e.target.value = '';
    }
  };

  const isTraktConnected = Boolean(state.accounts.traktAccessToken && state.accounts.traktClientId);
  const isSimklConnected = Boolean(state.accounts.simklAccessToken && state.accounts.simklClientId);

  return (
    <main className="page-pad stack" style={{ gap: 20, maxWidth: 1020, margin: '0 auto' }}>
      <div>
        <h1 style={{ margin: 0, fontSize: 28 }}>Settings &amp; Integrations</h1>
        <p className="muted" style={{ margin: '4px 0 0', fontSize: 13.5 }}>
          All logins, tokens, and state live in your browser&apos;s localStorage. Request a fresh QR transfer anytime.
        </p>
      </div>

      {notice && (
        <div
          className="glass-card"
          style={{
            borderColor: 'rgba(110, 231, 183, 0.45)',
            color: '#6ee7b7',
            padding: '12px 18px',
            display: 'flex',
            alignItems: 'center',
            gap: 10,
          }}
        >
          <CheckCircle2 size={18} />
          <span>{notice}</span>
        </div>
      )}

      {/* QR Transfer & Local Node Status */}
      <section className="grid-2">
        <div className="glass-card stack" style={{ position: 'relative', overflow: 'hidden' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <QrCode size={20} color="#9ad1ff" />
            <h2 style={{ margin: 0, fontSize: 18 }}>Phone QR Pairing</h2>
            <span className="badge badge-accent">Recommended</span>
          </div>
          <p className="muted" style={{ margin: 0, fontSize: 13.5, lineHeight: 1.5 }}>
            Scan a one-time QR with the Flux Android app to transfer addons, plugins, Trakt/Simkl/AniList logins, debrid keys, and settings in one step.
          </p>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
            <button type="button" className="btn-primary btn-sm" onClick={onOpenQr}>
              <QrCode size={15} />
              Start QR Pairing
            </button>
            <span className="muted" style={{ fontSize: 12 }}>
              One-time code · expires automatically
            </span>
          </div>
        </div>

        <div className="glass-card stack">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <Server size={20} color="#9ad1ff" />
            <h2 style={{ margin: 0, fontSize: 18 }}>Local Node Server</h2>
          </div>
          {serverInfo ? (
            <div className="stack" style={{ gap: 6, fontSize: 13.5 }}>
              <div>
                Port: <span className="mono">{serverInfo.port}</span>
              </div>
              <div>
                ffmpeg HLS fallback:{' '}
                <span style={{ color: serverInfo.ffmpegAvailable ? '#6ee7b7' : '#e7b643', fontWeight: 700 }}>
                  {serverInfo.ffmpegAvailable ? 'Available' : 'Not detected (direct HTTP/HLS only)'}
                </span>
              </div>
              {serverInfo.urls.length > 0 && (
                <div className="muted mono" style={{ fontSize: 12 }}>
                  LAN: {serverInfo.urls.join(', ')}
                </div>
              )}
            </div>
          ) : (
            <span className="muted">Checking local server…</span>
          )}
        </div>
      </section>

      {/* TV / Legacy Browser Mode */}
      <section className="glass-card stack">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <Tv size={20} color="#9ad1ff" />
            <h2 style={{ margin: 0, fontSize: 18 }}>TV / Legacy Browser Mode</h2>
          </div>
          <a href="/tv" className="btn-primary btn-sm" style={{ textDecoration: 'none' }}>
            <Tv size={15} />
            Open TV Mode
          </a>
        </div>
        <p className="muted" style={{ margin: 0, fontSize: 13.5, lineHeight: 1.5 }}>
          Zero-dependency ES5 interface with legacy-safe CSS, 10-foot D-pad remote navigation (Samsung Tizen, LG webOS, Android TV, older Chromium/WebKit), shared localStorage state, and FFmpeg compatibility streaming fallback. Older Smart TV browsers are automatically redirected to <span className="mono">/tv</span> (override anytime with <span className="mono">/?modern=1</span>).
        </p>
        {serverInfo?.tvUrls && serverInfo.tvUrls.length > 0 && (
          <div className="muted mono" style={{ fontSize: 12 }}>
            TV Mode LAN URL: {serverInfo.tvUrls.join(', ')}
          </div>
        )}
      </section>

      {/* Trakt Integration */}
      <section className="glass-card stack">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 10 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <h2 style={{ margin: 0, fontSize: 18 }}>Trakt.tv</h2>
            <span className={`badge ${isTraktConnected ? 'badge-success' : ''}`}>
              {isTraktConnected
                ? `Connected${state.accounts.traktUsername ? ` (@${state.accounts.traktUsername})` : ''}`
                : 'Not connected'}
            </span>
          </div>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {!isTraktConnected ? (
              <button
                type="button"
                className="btn-primary btn-sm"
                disabled={busyAction === 'trakt-code'}
                onClick={() => void handleStartTrakt()}
              >
                {busyAction === 'trakt-code' ? <Loader2 size={14} /> : <Link2 size={14} />}
                Connect Device Code
              </button>
            ) : (
              <>
                <button
                  type="button"
                  className="btn-primary btn-sm"
                  disabled={busyAction === 'trakt-sync'}
                  onClick={() => void handleSyncTrakt()}
                >
                  {busyAction === 'trakt-sync' ? <Loader2 size={14} /> : <RefreshCw size={14} />}
                  Sync Now
                </button>
                <button
                  type="button"
                  className="btn-glass btn-sm btn-danger"
                  onClick={() =>
                    updateAccounts({ traktAccessToken: '', traktRefreshToken: '', traktUsername: '' })
                  }
                >
                  Disconnect
                </button>
              </>
            )}
          </div>
        </div>

        {traktCode && (
          <div className="glass-card" style={{ borderColor: 'rgba(154, 209, 255, 0.45)', padding: 16 }}>
            <div style={{ fontSize: 13.5 }}>
              Open{' '}
              <a
                href={safeHref(traktCode.verification_url)}
                target="_blank"
                rel="noreferrer"
                style={{ color: '#9ad1ff', fontWeight: 700 }}
              >
                {traktCode.verification_url} <ExternalLink size={12} />
              </a>{' '}
              and enter code:
            </div>
            <div className="mono" style={{ fontSize: 28, fontWeight: 800, letterSpacing: 4, marginTop: 6 }}>
              {traktCode.user_code}
            </div>
            <div className="muted" style={{ fontSize: 12, marginTop: 4 }}>
              Waiting for confirmation…
            </div>
          </div>
        )}

        <div className="grid-2">
          <div className="field">
            <label htmlFor="traktClientId">Trakt Client ID</label>
            <input
              id="traktClientId"
              type="text"
              className="input mono"
              value={state.accounts.traktClientId}
              onChange={(e) => updateAccounts({ traktClientId: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="traktClientSecret">Trakt Client Secret (optional)</label>
            <input
              id="traktClientSecret"
              type="password"
              className="input mono"
              value={state.accounts.traktClientSecret}
              onChange={(e) => updateAccounts({ traktClientSecret: e.target.value })}
            />
          </div>
        </div>
      </section>

      {/* Simkl & AniList & MDBList */}
      <section className="grid-2">
        <div className="glass-card stack">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
            <h2 style={{ margin: 0, fontSize: 18 }}>Simkl</h2>
            <span className={`badge ${isSimklConnected ? 'badge-success' : ''}`}>
              {isSimklConnected ? 'Connected' : 'Not connected'}
            </span>
          </div>
          <div className="field">
            <label htmlFor="simklClientId">Simkl Client ID</label>
            <input
              id="simklClientId"
              type="text"
              className="input mono"
              value={state.accounts.simklClientId}
              onChange={(e) => updateAccounts({ simklClientId: e.target.value })}
            />
          </div>
          {simklPin && (
            <div className="glass-card" style={{ borderColor: 'rgba(154, 209, 255, 0.45)', padding: 14 }}>
              <div style={{ fontSize: 13 }}>
                Open{' '}
                <a href={safeHref(simklPin.verification_url)} target="_blank" rel="noreferrer" style={{ color: '#9ad1ff' }}>
                  {simklPin.verification_url}
                </a>{' '}
                and enter PIN: <strong className="mono">{simklPin.user_code}</strong>
              </div>
            </div>
          )}
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {!isSimklConnected ? (
              <button
                type="button"
                className="btn-primary btn-sm"
                disabled={busyAction === 'simkl-pin'}
                onClick={() => void handleStartSimkl()}
              >
                Connect PIN
              </button>
            ) : (
              <>
                <button
                  type="button"
                  className="btn-primary btn-sm"
                  disabled={busyAction === 'simkl-sync'}
                  onClick={() => void handleSyncSimkl()}
                >
                  Sync Simkl
                </button>
                <button
                  type="button"
                  className="btn-glass btn-sm btn-danger"
                  onClick={() => updateAccounts({ simklAccessToken: '' })}
                >
                  Disconnect
                </button>
              </>
            )}
          </div>
        </div>

        <div className="glass-card stack">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
            <h2 style={{ margin: 0, fontSize: 18 }}>AniList &amp; MDBList</h2>
            <span className={`badge ${state.accounts.anilistAccessToken ? 'badge-success' : ''}`}>
              {state.accounts.anilistAccessToken ? 'AniList Ready' : 'Optional'}
            </span>
          </div>
          <div className="field">
            <label htmlFor="anilistToken">AniList Access Token</label>
            <input
              id="anilistToken"
              type="password"
              className="input mono"
              value={state.accounts.anilistAccessToken}
              onChange={(e) => updateAccounts({ anilistAccessToken: e.target.value })}
            />
          </div>
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              type="button"
              className="btn-glass btn-sm"
              disabled={!state.accounts.anilistAccessToken || busyAction === 'anilist-sync'}
              onClick={() => void handleSyncAnilist()}
            >
              <RefreshCw size={14} />
              Sync AniList
            </button>
          </div>
          <div className="field">
            <label htmlFor="mdbKey">MDBList API Key &amp; Import List URL/ID</label>
            <div style={{ display: 'flex', gap: 8 }}>
              <input
                id="mdbKey"
                type="password"
                className="input mono"
                placeholder="MDBList API key"
                value={state.accounts.mdblistApiKey}
                onChange={(e) => updateAccounts({ mdblistApiKey: e.target.value })}
              />
            </div>
            <div style={{ display: 'flex', gap: 8, marginTop: 6 }}>
              <input
                type="text"
                className="input"
                placeholder="https://mdblist.com/lists/... or list ID"
                value={mdbListInput}
                onChange={(e) => setMdbListInput(e.target.value)}
              />
              <button
                type="button"
                className="btn-primary btn-sm"
                disabled={busyAction === 'mdblist' || !mdbListInput.trim()}
                onClick={() => void handleImportMdblist()}
              >
                Import
              </button>
            </div>
          </div>
        </div>
      </section>

      {/* Debrid & Metadata Keys */}
      <section className="glass-card stack">
        <h2 style={{ margin: 0, fontSize: 18 }}>Debrid &amp; Metadata API Keys</h2>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="rdKey">Real-Debrid API Key</label>
            <input
              id="rdKey"
              type="password"
              className="input mono"
              value={state.accounts.realDebridKey}
              onChange={(e) => updateAccounts({ realDebridKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="tbKey">TorBox API Key</label>
            <input
              id="tbKey"
              type="password"
              className="input mono"
              value={state.accounts.torBoxKey}
              onChange={(e) => updateAccounts({ torBoxKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="adKey">AllDebrid API Key</label>
            <input
              id="adKey"
              type="password"
              className="input mono"
              value={state.accounts.allDebridKey}
              onChange={(e) => updateAccounts({ allDebridKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="pmKey">Premiumize API Key</label>
            <input
              id="pmKey"
              type="password"
              className="input mono"
              value={state.accounts.premiumizeKey}
              onChange={(e) => updateAccounts({ premiumizeKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="tsUrl">TorrServe URL</label>
            <input
              id="tsUrl"
              type="url"
              className="input mono"
              placeholder="http://127.0.0.1:8090"
              value={state.accounts.torrServeUrl}
              onChange={(e) => updateAccounts({ torrServeUrl: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="tmdbKey">TMDB API Key (rich cast photos &amp; credits)</label>
            <input
              id="tmdbKey"
              type="password"
              className="input mono"
              value={state.accounts.tmdbApiKey}
              onChange={(e) => updateAccounts({ tmdbApiKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="subdlKey">SubDL API Key</label>
            <input
              id="subdlKey"
              type="password"
              className="input mono"
              value={state.accounts.subdlApiKey}
              onChange={(e) => updateAccounts({ subdlApiKey: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="auddKey">AudD API Token (Song ID)</label>
            <input
              id="auddKey"
              type="password"
              className="input mono"
              value={state.accounts.auddApiToken}
              onChange={(e) => updateAccounts({ auddApiToken: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="stremioEmail">Stremio Core Account</label>
            <input
              id="stremioEmail"
              type="text"
              className="input mono"
              placeholder="Synced from phone"
              value={state.accounts.stremioCoreEmail}
              onChange={(e) => updateAccounts({ stremioCoreEmail: e.target.value })}
            />
          </div>
        </div>
      </section>

      {/* Synced Provider URLs & Phone State Summary */}
      <section className="glass-card stack">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 10 }}>
          <h2 style={{ margin: 0, fontSize: 18 }}>Provider URLs &amp; Synced State</h2>
          <span className="badge badge-accent">
            {state.watchedRecords.length || state.watchedIds.length} watched · {Object.keys(state.userRatings).length} ratings · {state.customLists.length} lists · {state.favoritePins.length} pins
          </span>
        </div>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="urlMoviebox">MovieBox Web API</label>
            <input
              id="urlMoviebox"
              type="url"
              className="input mono"
              placeholder="https://h5-api.aoneroom.com"
              value={state.providerUrls.moviebox || ''}
              onChange={(e) => updateProviderUrls({ moviebox: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="urlCastle">Castle API Host</label>
            <input
              id="urlCastle"
              type="url"
              className="input mono"
              placeholder="https://api.hwnou.com"
              value={state.providerUrls.castle || ''}
              onChange={(e) => updateProviderUrls({ castle: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="urlAnifam">AniFam Host</label>
            <input
              id="urlAnifam"
              type="url"
              className="input mono"
              placeholder="https://anifam.net"
              value={state.providerUrls.anifam || ''}
              onChange={(e) => updateProviderUrls({ anifam: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="urlPikashow">PikaShow Host</label>
            <input
              id="urlPikashow"
              type="url"
              className="input mono"
              placeholder="https://manoda.co"
              value={state.providerUrls.pikashow || ''}
              onChange={(e) => updateProviderUrls({ pikashow: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="urlYts">YTS Base URL</label>
            <input
              id="urlYts"
              type="url"
              className="input mono"
              placeholder="https://yts.pw"
              value={state.providerUrls.yts || ''}
              onChange={(e) => updateProviderUrls({ yts: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="urlEmbedServers">Embed Servers List URL</label>
            <input
              id="urlEmbedServers"
              type="url"
              className="input mono"
              placeholder="https://…/servers/list.json"
              value={state.providerUrls.embedServers || ''}
              onChange={(e) => updateProviderUrls({ embedServers: e.target.value })}
            />
          </div>
        </div>
      </section>

      {/* Playback & Filters */}
      <section className="glass-card stack">
        <h2 style={{ margin: 0, fontSize: 18 }}>Playback &amp; Filters</h2>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="subLang">Preferred Subtitle Language</label>
            <input
              id="subLang"
              type="text"
              className="input"
              value={state.settings.subtitleLang}
              onChange={(e) => updateSettings({ subtitleLang: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="subSize">Subtitle Font Size (px)</label>
            <input
              id="subSize"
              type="number"
              min={14}
              max={48}
              className="input"
              value={state.settings.subtitleFontSizePx}
              onChange={(e) => updateSettings({ subtitleFontSizePx: Number(e.target.value) || 22 })}
            />
          </div>
          <div className="field">
            <label htmlFor="incFilter">Stream Include Text Filter</label>
            <input
              id="incFilter"
              type="text"
              className="input"
              placeholder="e.g. 1080p"
              value={state.settings.streamIncludeText}
              onChange={(e) => updateSettings({ streamIncludeText: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="excFilter">Stream Exclude Text Filter</label>
            <input
              id="excFilter"
              type="text"
              className="input"
              placeholder="e.g. CAM"
              value={state.settings.streamExcludeText}
              onChange={(e) => updateSettings({ streamExcludeText: e.target.value })}
            />
          </div>
        </div>

        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          {[
            {
              label: 'Autoplay next episode',
              value: state.settings.autoplay,
              onChange: (v: boolean) => updateSettings({ autoplay: v }),
            },
            {
              label: 'Prefer ffmpeg HLS remux/transcode',
              value: state.settings.preferFfmpegTranscode,
              onChange: (v: boolean) => updateSettings({ preferFfmpegTranscode: v }),
            },
          ].map((opt) => (
            <div
              key={opt.label}
              style={{
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                gap: 12,
                flexWrap: 'wrap',
              }}
            >
              <span style={{ fontSize: 13.5, fontWeight: 600 }}>{opt.label}</span>
              <div
                role="group"
                aria-label={opt.label}
                style={{
                  display: 'inline-flex',
                  borderRadius: 100,
                  background: 'rgba(255,255,255,0.08)',
                  border: '1px solid rgba(255,255,255,0.16)',
                  padding: 3,
                  gap: 2,
                }}
              >
                {[false, true].map((v) => (
                  <button
                    key={String(v)}
                    type="button"
                    aria-pressed={opt.value === v}
                    onClick={() => opt.onChange(v)}
                    style={{
                      padding: '6px 14px',
                      borderRadius: 100,
                      fontSize: 12.5,
                      fontWeight: 700,
                      background: opt.value === v ? '#ffffff' : 'transparent',
                      color: opt.value === v ? '#111111' : 'rgba(255,255,255,0.82)',
                      border: 0,
                      cursor: 'pointer',
                      transition: 'background 0.18s, color 0.18s',
                    }}
                  >
                    {v ? 'On' : 'Off'}
                  </button>
                ))}
              </div>
            </div>
          ))}
        </div>
      </section>

      {/* Backup / Restore */}
      <section className="glass-card stack">
        <h2 style={{ margin: 0, fontSize: 18 }}>Data Management</h2>
        <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
          <button type="button" className="btn-glass btn-sm" onClick={handleExport}>
            <Download size={15} />
            Export JSON
          </button>
          <button
            type="button"
            className="btn-glass btn-sm"
            onClick={() => fileInputRef.current?.click()}
          >
            <Upload size={15} />
            Import JSON
          </button>
          <input
            ref={fileInputRef}
            type="file"
            accept=".json,application/json"
            hidden
            onChange={(e) => void handleImportFile(e)}
          />
          <button
            type="button"
            className="btn-glass btn-sm btn-danger"
            onClick={() => {
              clearAllData();
              setNotice('All local FluxWeb data cleared.');
            }}
          >
            <Trash2 size={15} />
            Clear All Data
          </button>
        </div>
      </section>
    </main>
  );
};
