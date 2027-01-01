import React, { useState } from 'react';
import { ArrowDown, ArrowUp, CheckCircle2, Plus, Puzzle, QrCode, Trash2 } from 'lucide-react';
import { fetchAddonManifest, SUGGESTED_ADDONS } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';

interface AddonsViewProps {
  onOpenQr: () => void;
}

export const AddonsView: React.FC<AddonsViewProps> = ({ onOpenQr }) => {
  const {
    state,
    addAddon,
    toggleAddon,
    removeAddon,
    moveAddon,
    restoreDefaultAddons,
    togglePlugin,
    removePlugin,
    setLiveError,
  } = useFluxStore();
  const [manifestInput, setManifestInput] = useState('');
  const [adding, setAdding] = useState(false);
  const [lastInstalled, setLastInstalled] = useState<string | null>(null);

  const installByUrl = async (rawUrl: string) => {
    const clean = rawUrl.trim();
    if (!clean) return;
    setAdding(true);
    setLastInstalled(null);
    try {
      const normalized = clean.replace(/^stremio:\/\//i, 'https://');
      const addon = await fetchAddonManifest(normalized);
      addAddon(addon);
      setManifestInput('');
      setLastInstalled(addon.name);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Failed to install addon');
    } finally {
      setAdding(false);
    }
  };

  return (
    <main className="page-pad stack" style={{ gap: 22, maxWidth: 1020, margin: '0 auto' }}>
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: 12,
        }}
      >
        <div>
          <h1 style={{ margin: 0, fontSize: 28 }}>Addons &amp; Plugins</h1>
          <p className="muted" style={{ margin: '4px 0 0', fontSize: 13.5 }}>
            Stored locally in your browser. Fetch requests are proxied cleanly through your local Node server.
          </p>
        </div>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <button type="button" className="btn-glass btn-sm" onClick={restoreDefaultAddons}>
            Restore Defaults
          </button>
          <button type="button" className="btn-glass btn-sm" onClick={onOpenQr}>
            <QrCode size={15} aria-hidden="true" />
            Transfer from Phone
          </button>
        </div>
      </div>

      <form
        className="glass-card"
        style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}
        onSubmit={(e) => {
          e.preventDefault();
          void installByUrl(manifestInput);
        }}
        aria-label="Install addon by manifest URL"
      >
        <input
          type="url"
          className="input"
          style={{ flex: 1, minWidth: 240 }}
          placeholder="Paste Stremio addon manifest URL (https://.../manifest.json)"
          value={manifestInput}
          onChange={(e) => setManifestInput(e.target.value)}
          aria-label="Addon manifest URL"
        />
        <button
          type="submit"
          className="btn-primary btn-sm"
          disabled={adding || !manifestInput.trim()}
          aria-busy={adding}
        >
          <Plus size={15} aria-hidden="true" />
          {adding ? 'Installing…' : 'Install Addon'}
        </button>
      </form>

      {lastInstalled && (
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
          role="status"
        >
          <CheckCircle2 size={18} aria-hidden="true" />
          <span>Installed {lastInstalled}.</span>
        </div>
      )}

      <section className="stack" style={{ gap: 10 }}>
        <h2 style={{ margin: 0, fontSize: 18 }}>
          Installed Stremio Addons ({state.addons.length})
        </h2>
        {state.addons.length === 0 ? (
          <div className="glass-card muted">
            No addons installed yet. Paste a manifest URL above or pick from Suggested below.
          </div>
        ) : (
          state.addons.map((addon, idx) => (
            <div
              key={addon.id + addon.manifestUrl}
              className="glass-card"
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 14,
                padding: '16px 18px',
                opacity: addon.enabled ? 1 : 0.6,
              }}
            >
              <div style={{ minWidth: 0 }}>
                <div
                  style={{
                    fontWeight: 700,
                    fontSize: 15.5,
                    display: 'flex',
                    alignItems: 'center',
                    gap: 8,
                    flexWrap: 'wrap',
                  }}
                >
                  <span>{addon.name}</span>
                  <span className={`badge ${addon.enabled ? 'badge-success' : ''}`}>
                    {addon.enabled ? 'Enabled' : 'Disabled'}
                  </span>
                  {addon.builtIn && <span className="badge">Built-in</span>}
                </div>
                {addon.description && (
                  <div className="muted" style={{ fontSize: 13, marginTop: 4 }}>
                    {addon.description}
                  </div>
                )}
                <div
                  className="muted mono"
                  style={{ fontSize: 11.5, marginTop: 4, wordBreak: 'break-all' }}
                >
                  {addon.manifestUrl}
                </div>
              </div>

              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 6,
                  flexShrink: 0,
                  flexWrap: 'wrap',
                  justifyContent: 'flex-end',
                }}
              >
                <button
                  type="button"
                  className="iconpill"
                  aria-label="Move up"
                  disabled={idx === 0}
                  onClick={() => moveAddon(addon.id, -1)}
                >
                  <ArrowUp size={15} />
                </button>
                <button
                  type="button"
                  className="iconpill"
                  aria-label="Move down"
                  disabled={idx === state.addons.length - 1}
                  onClick={() => moveAddon(addon.id, 1)}
                >
                  <ArrowDown size={15} />
                </button>
                <button
                  type="button"
                  className={`btn-glass btn-sm ${addon.enabled ? 'active' : ''}`}
                  aria-pressed={addon.enabled}
                  onClick={() => toggleAddon(addon.id)}
                >
                  {addon.enabled ? 'Disable' : 'Enable'}
                </button>
                <button
                  type="button"
                  className="iconpill btn-danger"
                  aria-label={`Remove ${addon.name}`}
                  onClick={() => removeAddon(addon.id)}
                >
                  <Trash2 size={15} />
                </button>
              </div>
            </div>
          ))
        )}
      </section>

      {state.plugins.length > 0 && (
        <section className="stack" style={{ gap: 10 }}>
          <h2 style={{ margin: 0, fontSize: 18 }}>
            Imported Flux Plugins ({state.plugins.length})
          </h2>
          {state.plugins.map((p) => (
            <div
              key={p.id + p.url}
              className="glass-card"
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 14,
                padding: '14px 18px',
                opacity: p.enabled ? 1 : 0.6,
              }}
            >
              <div style={{ minWidth: 0 }}>
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 8,
                    flexWrap: 'wrap',
                  }}
                >
                  <Puzzle size={15} color="#9ad1ff" aria-hidden="true" />
                  <strong>{p.name}</strong>
                  <span className="badge badge-accent">{p.kind}</span>
                  {p.repoName && <span className="badge">{p.repoName}</span>}
                  <span className={`badge ${p.enabled ? 'badge-success' : ''}`}>
                    {p.enabled ? 'Enabled' : 'Disabled'}
                  </span>
                </div>
                {p.description && (
                  <div className="muted" style={{ fontSize: 12.5, marginTop: 4 }}>
                    {p.description}
                  </div>
                )}
                <div
                  className="muted mono"
                  style={{ fontSize: 11.5, marginTop: 4, wordBreak: 'break-all' }}
                >
                  {p.url}
                </div>
              </div>
              <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0 }}>
                <button
                  type="button"
                  className={`btn-glass btn-sm ${p.enabled ? 'active' : ''}`}
                  aria-pressed={p.enabled}
                  onClick={() => togglePlugin(p.id)}
                >
                  {p.enabled ? 'Disable' : 'Enable'}
                </button>
                <button
                  type="button"
                  className="iconpill btn-danger"
                  aria-label={`Remove ${p.name}`}
                  onClick={() => removePlugin(p.id)}
                >
                  <Trash2 size={15} />
                </button>
              </div>
            </div>
          ))}
        </section>
      )}

      <section className="stack" style={{ gap: 10 }}>
        <h2 style={{ margin: 0, fontSize: 18 }}>Suggested Addons</h2>
        <div className="grid-2">
          {SUGGESTED_ADDONS.map((s) => {
            const installed = state.addons.some((a) => a.manifestUrl === s.manifestUrl);
            return (
              <div
                key={s.manifestUrl}
                className="glass-card"
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  gap: 12,
                }}
              >
                <div style={{ minWidth: 0 }}>
                  <div style={{ fontWeight: 700 }}>{s.name}</div>
                  <div className="muted" style={{ fontSize: 13, marginTop: 4 }}>
                    {s.description}
                  </div>
                </div>
                <button
                  type="button"
                  className={installed ? 'btn-glass btn-sm active' : 'btn-primary btn-sm'}
                  disabled={adding || installed}
                  onClick={() => void installByUrl(s.manifestUrl)}
                  aria-busy={adding}
                >
                  {installed ? 'Installed' : 'Install'}
                </button>
              </div>
            );
          })}
        </div>
      </section>
    </main>
  );
};