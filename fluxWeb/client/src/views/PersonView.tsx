import React, { useEffect, useState } from 'react';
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
  const [tab, setTab] = useState<'popular' | 'latest'>('popular');
  const [bioExpanded, setBioExpanded] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    fetchPersonDetail(name, state.accounts.tmdbApiKey)
      .then((d) => {
        if (!cancelled) setPerson(d);
      })
      .catch((err) => {
        if (!cancelled) setLiveError(err instanceof Error ? err.message : 'Failed to load actor profile');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [name, state.accounts.tmdbApiKey, setLiveError]);

  const handleCreditClick = async (credit: PersonCreditItem) => {
    // If credit already has a Cinemeta/IMDb id, open directly
    if (credit.id.startsWith('tt') || credit.imdbId) {
      onOpenTitle({
        ...credit,
        id: credit.imdbId || credit.id,
      });
      return;
    }
    // Otherwise resolve via Cinemeta search by title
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

  const credits =
    tab === 'popular' ? person?.popularCredits || [] : person?.latestCredits || [];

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
        <div className="glass-card stack" style={{ padding: 26 }}>
          <div style={{ display: 'flex', gap: 20, alignItems: 'center' }}>
            <div className="person-avatar" style={{ position: 'relative', overflow: 'hidden' }}>
              <div className="img-shimmer" />
            </div>
            <div className="stack" style={{ flex: 1 }}>
              <div style={{ fontSize: 24, fontWeight: 800 }}>{name}</div>
              <div className="muted">Loading biography &amp; filmography…</div>
            </div>
          </div>
        </div>
      ) : person ? (
        <>
          <section className="glass-card person-header">
            <div className="person-avatar">
              {person.photo ? (
                <SmartImage src={person.photo} alt={person.name} className="person-avatar-img" eager />
              ) : (
                <User size={40} color="#9ad1ff" />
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
                    <Calendar size={14} className="muted" />
                    {person.birthdayLine}
                  </span>
                )}
                {person.birthPlace && (
                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                    <MapPin size={14} className="muted" />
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
                      WebkitBoxOrient: 'vertical',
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
                    >
                      {bioExpanded ? 'Show less' : 'Read more'}
                    </button>
                  )}
                </div>
              )}
            </div>
          </section>

          <section className="stack" style={{ gap: 14 }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12 }}>
              <h2 style={{ margin: 0, fontSize: 20 }}>
                Filmography ({credits.length})
              </h2>
              <div className="chip-row">
                <button
                  type="button"
                  className={`chip ${tab === 'popular' ? 'active' : ''}`}
                  onClick={() => setTab('popular')}
                >
                  Popular
                </button>
                <button
                  type="button"
                  className={`chip ${tab === 'latest' ? 'active' : ''}`}
                  onClick={() => setTab('latest')}
                >
                  Latest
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
