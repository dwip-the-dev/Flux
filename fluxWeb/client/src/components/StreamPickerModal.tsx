import React, { useMemo, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { Film, Loader2, Play, Search, X } from 'lucide-react';
import type { StreamCandidate } from '../types/flux';

interface StreamPickerModalProps {
  open: boolean;
  title: string;
  subtitle?: string;
  streams: StreamCandidate[];
  loading: boolean;
  resolvingIdx: number | null;
  hiddenDebridCount: number;
  errors: Array<{ addonName: string; error: string }>;
  onSelect: (stream: StreamCandidate, originalIndex: number) => void;
  onOpenAddons: () => void;
  onClose: () => void;
}

function detectQualityTags(text: string): string[] {
  const tags: string[] = [];
  if (/\b(2160p|4k|uhd)\b/i.test(text)) tags.push('4K');
  else if (/\b1080p\b/i.test(text)) tags.push('1080p');
  else if (/\b720p\b/i.test(text)) tags.push('720p');
  if (/\b(dv|dolby\s*vision)\b/i.test(text)) tags.push('DV');
  if (/\bhdr10?\+?\b/i.test(text)) tags.push('HDR');
  if (/\b(hevc|x265|h\.?265)\b/i.test(text)) tags.push('HEVC');
  return tags;
}

export const StreamPickerModal: React.FC<StreamPickerModalProps> = ({
  open,
  title,
  subtitle,
  streams,
  loading,
  resolvingIdx,
  hiddenDebridCount,
  errors,
  onSelect,
  onOpenAddons,
  onClose,
}) => {
  const [selectedAddon, setSelectedAddon] = useState<string>('all');
  const [qualityFilter, setQualityFilter] = useState<'all' | '4k' | '1080p' | '720p' | 'direct'>('all');
  const [query, setQuery] = useState('');

  const indexedStreams = useMemo(
    () => streams.map((stream, originalIdx) => ({ stream, originalIdx })),
    [streams]
  );

  const addonCounts = useMemo(() => {
    const map = new Map<string, number>();
    for (const s of streams) {
      const name = s.addonName || 'Addon';
      map.set(name, (map.get(name) || 0) + 1);
    }
    return [...map.entries()];
  }, [streams]);

  const visibleStreams = useMemo(() => {
    const q = query.trim().toLowerCase();
    return indexedStreams.filter(({ stream }) => {
      const addon = stream.addonName || 'Addon';
      if (selectedAddon !== 'all' && addon !== selectedAddon) return false;
      const blob = `${stream.name || ''} ${stream.title || ''} ${stream.description || ''}`.toLowerCase();
      if (qualityFilter === '4k' && !/\b(2160p|4k|uhd)\b/i.test(blob)) return false;
      if (qualityFilter === '1080p' && !/\b1080p\b/i.test(blob)) return false;
      if (qualityFilter === '720p' && !/\b720p\b/i.test(blob)) return false;
      if (qualityFilter === 'direct' && !stream.url && !stream.embedUrl) return false;
      if (q && !blob.includes(q) && !addon.toLowerCase().includes(q)) return false;
      return true;
    });
  }, [indexedStreams, selectedAddon, qualityFilter, query]);

  return (
    <AnimatePresence>
      {open && (
        <motion.div
          className="modal"
          role="dialog"
          aria-modal="true"
          aria-label="Stream selector"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          onClick={onClose}
        >
          <motion.div
            className="stream-modal-card"
            initial={{ opacity: 0, y: 24, scale: 0.97 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: 18, scale: 0.97 }}
            transition={{ type: 'spring', stiffness: 360, damping: 30 }}
            onClick={(e) => e.stopPropagation()}
          >
            <div className="stream-modal-head">
              <div style={{ minWidth: 0 }}>
                <h3 style={{ margin: 0, fontSize: 19, fontWeight: 800 }}>
                  Select Stream {streams.length > 0 ? `(${visibleStreams.length})` : ''}
                </h3>
                <div className="muted" style={{ fontSize: 13, marginTop: 2 }}>
                  {title}
                  {subtitle ? ` · ${subtitle}` : ''}
                </div>
              </div>
              <button type="button" className="iconpill" aria-label="Close streams" onClick={onClose}>
                <X size={16} />
              </button>
            </div>

            <div className="stream-modal-filters">
              {addonCounts.length > 1 && (
                <div className="chip-row">
                  <button
                    type="button"
                    className={`chip ${selectedAddon === 'all' ? 'active' : ''}`}
                    onClick={() => setSelectedAddon('all')}
                  >
                    All Sources ({streams.length})
                  </button>
                  {addonCounts.map(([name, count]) => (
                    <button
                      key={name}
                      type="button"
                      className={`chip ${selectedAddon === name ? 'active' : ''}`}
                      onClick={() => setSelectedAddon(name)}
                    >
                      {name} ({count})
                    </button>
                  ))}
                </div>
              )}

              <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
                <div className="chip-row" style={{ flex: 1 }}>
                  {(['all', '4k', '1080p', '720p', 'direct'] as const).map((qf) => (
                    <button
                      key={qf}
                      type="button"
                      className={`chip ${qualityFilter === qf ? 'active' : ''}`}
                      onClick={() => setQualityFilter(qf)}
                    >
                      {qf === 'all' ? 'All Quality' : qf === 'direct' ? 'Direct' : qf.toUpperCase()}
                    </button>
                  ))}
                </div>
                <div className="searchbox" style={{ padding: '5px 11px' }}>
                  <Search size={13} className="muted" />
                  <input
                    type="search"
                    style={{ width: 120, fontSize: 12.5 }}
                    placeholder="Filter…"
                    value={query}
                    onChange={(e) => setQuery(e.target.value)}
                  />
                </div>
              </div>
            </div>

            <div className="stream-modal-list">
              {loading && streams.length === 0 && (
                <div className="muted" style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '24px 6px' }}>
                  <Loader2 size={16} /> Querying enabled stream addons…
                </div>
              )}

              {!loading && visibleStreams.length === 0 && (
                <div className="glass-card stack" style={{ alignItems: 'flex-start' }}>
                  <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                    <Film size={18} color="#9ad1ff" />
                    <strong>No playable streams matched</strong>
                  </div>
                  <span className="muted" style={{ fontSize: 13.5 }}>
                    {hiddenDebridCount > 0
                      ? `${hiddenDebridCount} torrent/debrid stream(s) hidden because no Debrid key or TorrServe URL is configured in Settings.`
                      : 'Check your Addons or filters.'}
                  </span>
                  <button
                    type="button"
                    className="btn-primary btn-sm"
                    onClick={() => {
                      onClose();
                      onOpenAddons();
                    }}
                  >
                    Manage Addons
                  </button>
                </div>
              )}

              {hiddenDebridCount > 0 && visibleStreams.length > 0 && (
                <div className="muted" style={{ fontSize: 12, padding: '2px 4px' }}>
                  {hiddenDebridCount} Debrid/Torrent stream(s) hidden (add a Debrid key or TorrServe in Settings to show them).
                </div>
              )}

              {visibleStreams.map(({ stream, originalIdx }) => {
                const isTorrent = !stream.url && !stream.embedUrl && Boolean(stream.infoHash);
                const isEmbed = Boolean(stream.embedUrl);
                const label = stream.name || stream.addonName || 'Stream';
                const desc = stream.title || stream.description || '';
                const tags = detectQualityTags(`${label} ${desc}`);
                const busy = resolvingIdx === originalIdx;

                return (
                  <button
                    key={`${originalIdx}-${label}`}
                    type="button"
                    className="stream-card"
                    disabled={resolvingIdx !== null}
                    onClick={() => onSelect(stream, originalIdx)}
                  >
                    <div style={{ minWidth: 0, flex: 1 }}>
                      <div style={{ fontWeight: 700, fontSize: 14, display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                        <span>{label.replace(/\n/g, ' · ')}</span>
                        {tags.map((t) => (
                          <span key={t} className="badge badge-accent">
                            {t}
                          </span>
                        ))}
                        <span className={`badge ${isTorrent ? '' : 'badge-success'}`}>
                          {isTorrent ? 'Debrid' : isEmbed ? 'Web Direct' : 'Direct'}
                        </span>
                      </div>
                      {desc && (
                        <div className="muted" style={{ fontSize: 12.5, marginTop: 4, whiteSpace: 'pre-line' }}>
                          {desc}
                        </div>
                      )}
                    </div>
                    <span className="btn-primary btn-sm" style={{ flexShrink: 0 }}>
                      {busy ? <Loader2 size={14} /> : <Play size={14} fill="currentColor" />}
                      {busy ? 'Resolving…' : 'Play'}
                    </span>
                  </button>
                );
              })}

              {errors.length > 0 && (
                <div className="muted" style={{ fontSize: 12, paddingTop: 6 }}>
                  Addon warnings: {errors.map((e) => `${e.addonName} (${e.error})`).join(', ')}
                </div>
              )}
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
};
