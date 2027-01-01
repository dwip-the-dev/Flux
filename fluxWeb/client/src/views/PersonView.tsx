import React, { useEffect, useMemo, useState } from 'react';
import { ArrowLeft, Calendar, MapPin, User } from 'lucide-react';
import { CINEMETA_META_BASE, fetchCatalog, fetchPersonDetail } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type { MediaSummary, PersonCreditItem, PersonDetail } from '../types/flux';
import { MediaCard } from '../components/MediaCard';
import { SmartImage } from '../components/SmartImage';

interface PersonViewProps {
  name: string;
  onBack: () => void;
  onOpenTitle: (item: MediaSummary) => void;
}

export const PersonView: React.FC<PersonViewProps> = ({ name, onBack, onOpenTitle }) => {
  const { state, setLiveError } = useFluxStore();
  const [person, setPerson] = useState<PersonDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [tab, setTab] = useState<'popular' | 'latest'>('popular');
  const [bioExpanded, setBioExpanded] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    fetchPersonDetail(name, state.accounts.tmdbApiKey)
      .then((d) => {
        if (!cancelled) setPerson(d);
      })
      .catch((err) => {
        if (!cancelled) {
          const msg = err instanceof Error ? err.message : 'Failed to load actor profile';
          setError(msg);
          setLiveError(msg);
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [name, state.accounts.tmdbApiKey, setLiveError]);

  const handleCreditClick = async (credit: PersonCreditItem) => {
    if (credit.id.startsWith('tt') || credit.imdbId) {
      onOpenTitle({
        ...credit,
        id: credit.imdbId || credit.id,
      });
      return;
    }
    try {
      const hits = await fetchCatalog(CINEMETA_META_BASE, credit.type, 'top', {
        search: credit.title,
      });
      const exact =
        hits.find((h) => h.title.toLowerCase() === credit.title.toLowerCase()) || hits[0];
      if (exact) {
        onOpenTitle(exact);
        return;
      }
    } catch {
      // fall through
    }
    onOpenTitle(credit);
  };

  const credits = useMemo(
    () => (tab === 'popular' ? person?.popularCredits || [] : person?.latestCredits || []),
    [tab, person]
  );

  return (
    <main className="page-pad stack" style={{ gap: 24, maxWidth: 1120, margin: '0 auto' }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
        <button type="button" className="iconpill" aria-label="Back" onClick={onBack}>
          <ArrowLeft size={18} />
        </button>
        <span className="muted" style={{ fontSize: 13.5, fontWeight: 600 }}>
          Cast &amp; Filmography
        </span>
      </div>

      {loading && !person ? (
        <div className="glass-card stack" style={{ padding: 26, gap: 18 }}>
          <div style={{ display: 'flex', gap: 20, alignItems: 'center', flexWrap: 'wrap' }}>
            <div
              className="person-avatar"
              style={{ position: 'relative', overflow: 'hidden', width: 120, height: 120, borderRadius: '50%' }}
            >
              <div className="img-shimmer" />
            </div>
            <div className="stack" style={{ flex: 1, minWidth: 200 }}>
              <div style={{ fontSize: 24, fontWeight: 800 }}>{name}</div>
              <div className="muted">Loading biography &amp; filmography…</div>
            </div>
          </div>
          <div className="grid" aria-busy="true" aria-label="Loading credits">
            {Array.from({ length: 8 }).map((_, i) => (
              <div key={i} className="skeleton-card" style={{ width: 'auto' }}>
                <div className="img-shimmer" />
              </div>
            ))}
          </div>
        </div>
      ) : error && !person ? (
        <div className="glass-card" role="alert" style={{ color: '#fa6863' }}>
          {error}. Please try again.
        </div>
      ) : person ? (
        <>
          <section className="glass-card person-header" style={{ display: 'flex', gap: 20, alignItems: 'flex-start', flexWrap: 'wrap' }}>
            <div
              className="person-avatar"
              style={{
                width: 128,
                height: 128,
                borderRadius: '50%',
                overflow: 'hidden',
                flex: '0 0 auto',
                background: 'linear-gradient(145deg, #20222f, #11121a)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              {person.photo ? (
                <SmartImage src={person.photo} alt={person.name} className="person-avatar-img" eager />
              ) : (
                <User size={44} color="#9ad1ff" />
              )}
            </div>

            <div className="stack" style={{ gap: 8, flex: 1, minWidth: 0 }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
                <h1 style={{ margin: 0, fontSize: 'clamp(26px, 4vw, 38px)', fontWeight: 800 }}>
                  {person.name}
                </h1>
                {person.knownFor && <span className="badge badge-accent">{person.knownFor}</span>}
              </div>

              <div className="hero-meta" style={{ marginBottom: 0 }}>
                {person.birthdayLine && (
                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                    <Calendar size={14} className="muted" aria-hidden="true" />
                    {person.birthdayLine}
                  </span>
                )}
                {person.birthPlace && (
                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                    <MapPin size={14} className="muted" aria-hidden="true" />
                    {person.birthPlace}
                  </span>
                )}
              </div>

              {person.biography && (
                <div>
                  <p
                    className="muted"
                    style={{
                      margin: '4px 0 0',
                      fontSize: 14,
                      lineHeight: 1.55,
                      display: bioExpanded ? 'block' : '-webkit-box',
                      WebkitLineClamp: bioExpanded ? undefined : 3,
                      WebkitBoxOrient: 'vertical' as React.CSSProperties['WebkitBoxOrient'],
                      overflow: 'hidden',
                    }}
                  >
                    {person.biography}
                  </p>
                  {person.biography.length > 220 && (
                    <button
                      type="button"
                      style={{ color: '#9ad1ff', fontSize: 13, fontWeight: 600, marginTop: 6 }}
                      onClick={() => setBioExpanded((v) => !v)}
                      aria-expanded={bioExpanded}
                    >
                      {bioExpanded ? 'Show less' : 'Read more'}
                    </button>
                  )}
                </div>
              )}
            </div>
          </section>

          <section className="stack" style={{ gap: 14 }}>
            <div
              style={{
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                flexWrap: 'wrap',
                gap: 12,
              }}
            >
              <h2 style={{ margin: 0, fontSize: 20 }}>
                Filmography ({credits.length})
              </h2>
              <div className="chip-row" role="tablist" aria-label="Filmography sort">
                <button
                  type="button"
                  role="tab"
                  aria-selected={tab === 'popular'}
                  className={`chip ${tab === 'popular' ? 'active' : ''}`}
                  onClick={() => setTab('popular')}
                >
                  Popular ({person.popularCredits.length})
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={tab === 'latest'}
                  className={`chip ${tab === 'latest' ? 'active' : ''}`}
                  onClick={() => setTab('latest')}
                >
                  Latest ({person.latestCredits.length})
                </button>
              </div>
            </div>

            {credits.length === 0 ? (
              <div className="glass-card muted">No credits found for {person.name}.</div>
            ) : (
              <div className="grid">
                {credits.map((c) => (
                  <MediaCard
                    key={`${c.type}-${c.id}-${c.title}`}
                    item={c}
                    subLabel={c.character || (c.type === 'series' ? 'Series' : 'Movie')}
                    onOpen={() => void handleCreditClick(c)}
                  />
                ))}
              </div>
            )}
          </section>
        </>
      ) : null}
    </main>
  );
};