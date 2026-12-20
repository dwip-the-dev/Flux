import React, { useEffect, useMemo, useState } from 'react';
import QRCode from 'qrcode';
import { CheckCircle2, RefreshCw, Smartphone, Upload, X } from 'lucide-react';
import { getServerInfo, initTransferSession, pollTransferSession, type ServerInfo } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';

interface QrTransferModalProps {
  open: boolean;
  onClose: () => void;
}

export const QrTransferModal: React.FC<QrTransferModalProps> = ({ open, onClose }) => {
  const { applyTransferPayload, setLiveError } = useFluxStore();
  const [serverInfo, setServerInfo] = useState<ServerInfo | null>(null);
  const [selectedBaseUrl, setSelectedBaseUrl] = useState<string>('');
  const [sessionId, setSessionId] = useState<string>('');
  const [qrDataUrl, setQrDataUrl] = useState<string>('');
  const [status, setStatus] = useState<'loading' | 'waiting' | 'imported' | 'expired' | 'error'>('loading');
  const [summary, setSummary] = useState<string>('');
  const [showPaste, setShowPaste] = useState(false);
  const [pasteJson, setPasteJson] = useState('');

  const startSession = async () => {
    setStatus('loading');
    setSummary('');
    try {
      const [info, sess] = await Promise.all([getServerInfo(), initTransferSession()]);
      setServerInfo(info);
      setSelectedBaseUrl((prev) => prev || info.urls[0] || `http://localhost:${info.port}`);
      setSessionId(sess.id);
      setStatus('waiting');
    } catch (err) {
      setStatus('error');
      setLiveError(err instanceof Error ? err.message : 'Failed to start QR transfer');
    }
  };

  useEffect(() => {
    if (!open) return;
    void startSession();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const deepLink = useMemo(() => {
    if (!sessionId || !selectedBaseUrl) return '';
    const target = `${selectedBaseUrl.replace(/\/+$/, '')}/api/transfer/${sessionId}`;
    return `flux://web-setup?id=${encodeURIComponent(sessionId)}&url=${encodeURIComponent(target)}`;
  }, [sessionId, selectedBaseUrl]);

  useEffect(() => {
    if (!deepLink) return;
    let cancelled = false;
    QRCode.toDataURL(deepLink, {
      width: 240,
      margin: 1,
      color: { dark: '#08080c', light: '#ffffff' },
    })
      .then((url) => {
        if (!cancelled) setQrDataUrl(url);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [deepLink]);

  useEffect(() => {
    if (!open || status !== 'waiting' || !sessionId) return;
    const timer = window.setInterval(async () => {
      try {
        const res = await pollTransferSession(sessionId);
        if (res.status === 'ready' && res.payload) {
          window.clearInterval(timer);
          const {
            importedAddons,
            importedPlugins,
            importedWatched,
            importedWatchlist,
            importedHistory,
            importedCustomLists,
          } = applyTransferPayload(res.payload);
          setStatus('imported');
          setSummary(
            `Full transfer complete: ${importedAddons} addon(s), ${importedPlugins} plugin(s), ${importedCustomLists} list(s), ${importedWatchlist} watchlist, ${importedWatched} watched, ${importedHistory} history, plus all accounts, provider URLs, and settings.`
          );
        } else if (res.status === 'expired' || res.status === 'invalid') {
          window.clearInterval(timer);
          setStatus('expired');
        }
      } catch {
        // Keep polling across transient hiccups
      }
    }, 2000);
    return () => window.clearInterval(timer);
  }, [open, status, sessionId, applyTransferPayload]);

  if (!open) return null;

  const handleManualImport = () => {
    try {
      const parsed = JSON.parse(pasteJson);
      const {
        importedAddons,
        importedPlugins,
        importedWatched,
        importedWatchlist,
        importedHistory,
        importedCustomLists,
      } = applyTransferPayload(parsed);
      setStatus('imported');
      setSummary(
        `Imported ${importedAddons} addon(s), ${importedPlugins} plugin(s), ${importedCustomLists} list(s), ${importedWatchlist} watchlist, ${importedWatched} watched, and ${importedHistory} history entries from JSON.`
      );
      setPasteJson('');
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Invalid JSON');
    }
  };

  return (
    <div className="modal" role="dialog" aria-modal="true" aria-labelledby="qrModalTitle">
      <div className="modal-card stack">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <Smartphone size={20} color="#9ad1ff" />
            <h3 id="qrModalTitle" style={{ margin: 0, fontSize: 20 }}>
              Transfer from Flux Phone
            </h3>
          </div>
          <button type="button" className="iconpill" aria-label="Close" onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        <p className="muted" style={{ margin: 0, fontSize: 13.5, lineHeight: 1.5 }}>
          One-way, one-time full sync: scan this QR code inside Flux (Settings → Trakt, Simkl &amp;
          Lists → Scan FluxWeb QR) to transfer addons, plugins, Trakt, Simkl, AniList, Stremio Core,
          debrid &amp; API keys, provider URLs, watchlist, watched history, ratings, lists, and settings.
        </p>

        {status === 'imported' ? (
          <div
            className="glass-card"
            style={{
              background: 'rgba(31, 77, 54, 0.45)',
              borderColor: 'rgba(110, 231, 183, 0.45)',
              display: 'flex',
              alignItems: 'flex-start',
              gap: 12,
            }}
          >
            <CheckCircle2 size={22} color="#6ee7b7" style={{ flexShrink: 0, marginTop: 2 }} />
            <div className="stack" style={{ gap: 6 }}>
              <strong style={{ color: '#6ee7b7' }}>Setup Imported</strong>
              <span style={{ fontSize: 13.5 }}>{summary}</span>
            </div>
          </div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 14 }}>
            {qrDataUrl && status !== 'expired' ? (
              <div className="qr-frame">
                <img src={qrDataUrl} alt="FluxWeb setup QR code" width={220} height={220} />
              </div>
            ) : (
              <div
                className="glass-card"
                style={{ width: 220, height: 220, display: 'flex', alignItems: 'center', justifyContent: 'center' }}
              >
                <span className="muted" style={{ fontSize: 13 }}>
                  {status === 'expired' ? 'QR expired' : 'Generating QR…'}
                </span>
              </div>
            )}

            <div style={{ fontSize: 13, color: status === 'expired' ? '#fa6863' : '#9ad1ff', fontWeight: 600 }}>
              {status === 'waiting' && 'Waiting for phone scan (single-use, 5 min TTL)…'}
              {status === 'expired' && 'Session expired. Generate a fresh QR code.'}
              {status === 'error' && 'Could not start transfer session.'}
            </div>

            {serverInfo && serverInfo.urls.length > 0 && (
              <div className="field" style={{ width: '100%' }}>
                <label htmlFor="lanUrlSelect">PC LAN address (must be reachable from phone Wi-Fi)</label>
                <select
                  id="lanUrlSelect"
                  className="input mono"
                  value={selectedBaseUrl}
                  onChange={(e) => setSelectedBaseUrl(e.target.value)}
                >
                  {serverInfo.urls.map((u) => (
                    <option key={u} value={u} style={{ background: '#13131a' }}>
                      {u}
                    </option>
                  ))}
                </select>
              </div>
            )}
          </div>
        )}

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <button type="button" className="btn-glass btn-sm" onClick={() => setShowPaste((v) => !v)}>
            <Upload size={14} />
            {showPaste ? 'Hide JSON Paste' : 'Paste Backup JSON'}
          </button>

          <div style={{ display: 'flex', gap: 8 }}>
            <button type="button" className="btn-glass btn-sm" onClick={startSession}>
              <RefreshCw size={14} />
              New QR
            </button>
            <button type="button" className="btn-primary btn-sm" onClick={onClose}>
              Done
            </button>
          </div>
        </div>

        {showPaste && (
          <div className="stack" style={{ gap: 8 }}>
            <textarea
              className="input mono"
              rows={4}
              placeholder="Paste Flux Android backup JSON or FluxWeb export JSON…"
              value={pasteJson}
              onChange={(e) => setPasteJson(e.target.value)}
            />
            <button type="button" className="btn-primary btn-sm" onClick={handleManualImport}>
              Import JSON
            </button>
          </div>
        )}
      </div>
    </div>
  );
};
