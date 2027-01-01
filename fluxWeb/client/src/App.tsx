import React, { useEffect, useState } from 'react';
import { AnimatePresence, MotionConfig, motion } from 'framer-motion';
import { X } from 'lucide-react';
import { FluxStoreProvider, useFluxStore } from './store/fluxStore';
import { TopBar, type RouteName } from './components/TopBar';
import { QrTransferModal } from './components/QrTransferModal';
import { AnnouncementBanner } from './components/Announcement';
import { PlayerOverlay } from './components/PlayerOverlay';
import { HomeView } from './views/HomeView';
import { SearchView } from './views/SearchView';
import { TitleView } from './views/TitleView';
import { PersonView } from './views/PersonView';
import { LibraryView } from './views/LibraryView';
import { AddonsView } from './views/AddonsView';
import { SettingsView } from './views/SettingsView';
import type { MediaKind, MediaSummary, PlayerTarget } from './types/flux';

interface ParsedRoute {
  name: RouteName | 'person';
  searchQuery?: string;
  titleType?: MediaKind;
  titleId?: string;
  titleSeason?: number;
  titleEpisode?: number;
  personName?: string;
}

function parseHash(hash: string): ParsedRoute {
  const cleanFull = hash.replace(/^#/, '') || '/home';
  const [clean, queryStr] = cleanFull.split('?');
  const parts = clean.split('/').filter(Boolean);
  if (parts[0] === 'search') {
    return { name: 'search', searchQuery: decodeURIComponent(parts.slice(1).join('/')) };
  }
  if (parts[0] === 'library') return { name: 'library' };
  if (parts[0] === 'addons') return { name: 'addons' };
  if (parts[0] === 'settings') return { name: 'settings' };
  if (parts[0] === 'person' && parts[1]) {
    return { name: 'person', personName: decodeURIComponent(parts.slice(1).join('/')) };
  }
  if (parts[0] === 'title' && parts[1] && parts[2]) {
    const raw = parts[1];
    const type: MediaKind = raw === 'anime' ? 'anime' : raw === 'series' ? 'series' : 'movie';
    const qs = new URLSearchParams(queryStr || '');
    const s = qs.get('s');
    const e = qs.get('e');
    return {
      name: 'title',
      titleType: type,
      titleId: decodeURIComponent(parts.slice(2).join('/')),
      titleSeason: s ? Number(s) : undefined,
      titleEpisode: e ? Number(e) : undefined,
    };
  }
  return { name: 'home' };
}

const FluxShell: React.FC = () => {
  const { state, liveError, setLiveError } = useFluxStore();
  const [route, setRoute] = useState<ParsedRoute>(() => parseHash(window.location.hash));
  const [searchInput, setSearchInput] = useState<string>(() => route.searchQuery || '');
  const [qrOpen, setQrOpen] = useState(false);
  const [playerTarget, setPlayerTarget] = useState<PlayerTarget | null>(null);

  useEffect(() => {
    const onHashChange = () => {
      const next = parseHash(window.location.hash);
      setRoute(next);
      if (next.name === 'search' && next.searchQuery !== undefined) {
        setSearchInput(next.searchQuery);
      }
      window.scrollTo({ top: 0 });
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);

  useEffect(() => {
    const onErr = (e: ErrorEvent) => {
      if (e.message) setLiveError(e.message);
    };
    const onRej = (e: PromiseRejectionEvent) => {
      const msg = e.reason instanceof Error ? e.reason.message : String(e.reason || '');
      if (msg) setLiveError(msg);
    };
    window.addEventListener('error', onErr);
    window.addEventListener('unhandledrejection', onRej);
    return () => {
      window.removeEventListener('error', onErr);
      window.removeEventListener('unhandledrejection', onRej);
    };
  }, [setLiveError]);

  // Global mouse drag-to-scroll for all horizontal media & cast rows
  useEffect(() => {
    let rowDrag: { el: HTMLElement; x: number; left: number; moved: boolean } | null = null;
    let suppressClick = false;

    const findScroller = (target: EventTarget | null): HTMLElement | null => {
      if (!(target instanceof Element)) return null;
      return target.closest('.row-scroll, .cast-row') as HTMLElement | null;
    };

    const onPointerDown = (e: PointerEvent) => {
      if (e.pointerType !== 'mouse' && e.pointerType !== 'pen') return;
      if (e.button !== 0) return;
      if (e.target instanceof Element && e.target.closest('.row-arrow')) return;
      const el = findScroller(e.target);
      if (!el || el.scrollWidth <= el.clientWidth) return;
      rowDrag = { el, x: e.clientX, left: el.scrollLeft, moved: false };
    };

    const onPointerMove = (e: PointerEvent) => {
      if (!rowDrag) return;
      const dx = e.clientX - rowDrag.x;
      if (!rowDrag.moved && Math.abs(dx) > 6) {
        rowDrag.moved = true;
        rowDrag.el.classList.add('dragging');
      }
      if (rowDrag.moved) {
        rowDrag.el.scrollLeft = rowDrag.left - dx;
      }
    };

    const endDrag = () => {
      if (!rowDrag) return;
      if (rowDrag.moved) {
        suppressClick = true;
        rowDrag.el.classList.remove('dragging');
        window.setTimeout(() => {
          suppressClick = false;
        }, 80);
      }
      rowDrag = null;
    };

    const onClickCapture = (e: MouseEvent) => {
      if (suppressClick) {
        suppressClick = false;
        e.stopPropagation();
        e.preventDefault();
      }
    };

    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('pointermove', onPointerMove);
    document.addEventListener('pointerup', endDrag);
    document.addEventListener('pointercancel', endDrag);
    document.addEventListener('click', onClickCapture, true);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('pointermove', onPointerMove);
      document.removeEventListener('pointerup', endDrag);
      document.removeEventListener('pointercancel', endDrag);
      document.removeEventListener('click', onClickCapture, true);
    };
  }, []);

  const navigate = (hash: string) => {
    window.location.hash = hash;
  };

  const openTitle = (item: MediaSummary) => {
    navigate(`#/title/${item.type}/${encodeURIComponent(item.id)}`);
  };

  return (
    <>
      <div className="aurora-bg" />
      <div className="app-shell">
        <AnnouncementBanner />
        {route.name !== 'title' && route.name !== 'person' && (
          <TopBar
            activeRoute={route.name}
            searchQuery={searchInput}
            showPairCta={state.addons.length === 0}
            onNavigate={navigate}
            onSearchChange={setSearchInput}
            onOpenQr={() => setQrOpen(true)}
          />
        )}

        <AnimatePresence mode="wait">
          <motion.div
            key={`${route.name}|${route.titleId || ''}|${route.searchQuery || ''}|${route.personName || ''}`}
            className="route-view"
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -6 }}
            transition={{ duration: 0.3, ease: [0.22, 1, 0.36, 1] }}
          >
        {route.name === 'home' && (
          <HomeView
            onOpenTitle={openTitle}
            onResumeHistory={(h) => {
              if (!h.isNextUp && h.lastStream && (h.lastStream.url || h.lastStream.embedUrl)) {
                setPlayerTarget({
                  media: {
                    id: h.id,
                    imdbId: h.imdbId,
                    type: h.type,
                    title: h.title,
                    poster: h.poster,
                    backdrop: h.backdrop,
                  },
                  episodeId: h.episodeId,
                  episodeLabel: h.episodeLabel,
                  season: h.season,
                  episode: h.episode,
                  resumeSec: h.positionSec,
                  streamTitle: h.lastStream.streamTitle,
                  url: h.lastStream.url,
                  embedUrl: h.lastStream.embedUrl,
                  headers: h.lastStream.headers,
                  notWebReady: h.lastStream.notWebReady,
                });
              } else if (h.season != null && h.episode != null) {
                navigate(
                  `#/title/${h.type}/${encodeURIComponent(h.id)}?s=${h.season}&e=${h.episode}`
                );
              } else {
                navigate(`#/title/${h.type}/${encodeURIComponent(h.id)}`);
              }
            }}
            onOpenQr={() => setQrOpen(true)}
          />
        )}
        {route.name === 'search' && (
          <SearchView
            query={searchInput}
            onQueryChange={(q) => {
              setSearchInput(q);
              navigate(`#/search/${encodeURIComponent(q)}`);
            }}
            onOpenTitle={openTitle}
          />
        )}
        {route.name === 'library' && (
          <LibraryView
            onOpenTitle={openTitle}
            onPlayDirect={(target) => setPlayerTarget(target)}
          />
        )}
        {route.name === 'addons' && <AddonsView onOpenQr={() => setQrOpen(true)} />}
        {route.name === 'settings' && <SettingsView onOpenQr={() => setQrOpen(true)} />}
        {route.name === 'title' && route.titleType && route.titleId && (
          <TitleView
            type={route.titleType}
            id={route.titleId}
            initialSeason={route.titleSeason}
            initialEpisode={route.titleEpisode}
            onBack={() => window.history.back()}
            onPlay={(target) => setPlayerTarget(target)}
            onOpenAddons={() => navigate('#/addons')}
            onOpenPerson={(personName) => navigate(`#/person/${encodeURIComponent(personName)}`)}
            onOpenTitle={openTitle}
          />
        )}
        {route.name === 'person' && route.personName && (
          <PersonView
            name={route.personName}
            onBack={() => window.history.back()}
            onOpenTitle={openTitle}
          />
        )}
          </motion.div>
        </AnimatePresence>
      </div>

      <QrTransferModal open={qrOpen} onClose={() => setQrOpen(false)} />

      {playerTarget && (
        <PlayerOverlay
          target={playerTarget}
          onPlayTarget={(nextTarget) => setPlayerTarget(nextTarget)}
          onClose={() => setPlayerTarget(null)}
        />
      )}

      <AnimatePresence>
        {liveError && (
          <motion.div
            className="live-error"
            role="alert"
            initial={{ opacity: 0, y: 16 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: 14 }}
            transition={{ duration: 0.22 }}
          >
            <span>{liveError}</span>
            <button
              type="button"
              className="iconpill"
              style={{ width: 28, height: 28 }}
              aria-label="Dismiss error"
              onClick={() => setLiveError(null)}
            >
              <X size={14} />
            </button>
          </motion.div>
        )}
      </AnimatePresence>
    </>
  );
};

export const App: React.FC = () => (
  <MotionConfig reducedMotion="user">
    <FluxStoreProvider>
      <FluxShell />
    </FluxStoreProvider>
  </MotionConfig>
);

export default App;
