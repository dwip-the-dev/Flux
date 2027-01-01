import React, { useEffect, useState } from 'react';
import { motion } from 'framer-motion';
import { Bookmark, Home, Puzzle, QrCode, Search, Settings, Tv } from 'lucide-react';

export type RouteName = 'home' | 'search' | 'library' | 'addons' | 'settings' | 'title';

interface TopBarProps {
  activeRoute: RouteName;
  searchQuery: string;
  showPairCta: boolean;
  onNavigate: (hash: string) => void;
  onSearchChange: (q: string) => void;
  onOpenQr: () => void;
}

const DESKTOP_NAV = [
  { id: 'home' as const, label: 'Home', hash: '#/home' },
  { id: 'library' as const, label: 'Library', hash: '#/library' },
  { id: 'addons' as const, label: 'Addons', hash: '#/addons' },
];

export const TopBar: React.FC<TopBarProps> = ({
  activeRoute,
  searchQuery,
  showPairCta,
  onNavigate,
  onSearchChange,
  onOpenQr,
}) => {
  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 12);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);
  return (
    <>
      <header className={`topbar ${scrolled ? 'topbar-scrolled' : ''}`}>
        <button
          type="button"
          className="logo-btn"
          onClick={() => onNavigate('#/home')}
          aria-label="FluxWeb Home"
        >
          <span className="logo-text">Flux</span>
          <span className="logo-tag">Web</span>
        </button>

        <nav className="topnav" aria-label="Main navigation">
          {DESKTOP_NAV.map((item) => {
            const active = activeRoute === item.id;
            return (
              <button
                key={item.id}
                type="button"
                className={`navpill ${active ? 'active' : ''}`}
                onClick={() => onNavigate(item.hash)}
              >
                {active && (
                  <motion.span
                    layoutId="nav-pill"
                    className="navpill-bg"
                    transition={{ type: 'spring', stiffness: 420, damping: 32 }}
                  />
                )}
                {item.label}
              </button>
            );
          })}
        </nav>

        <div className="topactions">
          <div className="searchbox">
            <Search size={14} className="muted" />
            <input
              type="search"
              value={searchQuery}
              placeholder="Search titles…"
              aria-label="Search titles"
              onChange={(e) => {
                const val = e.target.value;
                onSearchChange(val);
                if (val.trim()) {
                  onNavigate(`#/search/${encodeURIComponent(val)}`);
                } else if (activeRoute === 'search') {
                  onNavigate('#/home');
                }
              }}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && searchQuery.trim()) {
                  onNavigate(`#/search/${encodeURIComponent(searchQuery.trim())}`);
                }
              }}
            />
          </div>

          <a
            href="/tv"
            className="iconpill"
            title="Switch to TV / Legacy Browser Mode"
            aria-label="Switch to TV / Legacy Browser Mode"
          >
            <Tv size={15} />
          </a>

          <button
            type="button"
            className={showPairCta ? 'pairpill' : 'iconpill'}
            title="Transfer setup from Flux phone via QR"
            aria-label="Transfer setup from phone via QR"
            onClick={onOpenQr}
          >
            <QrCode size={15} />
            {showPairCta && <span>Pair Phone</span>}
          </button>

          <button
            type="button"
            className={`iconpill iconpill-settings ${activeRoute === 'settings' ? 'active' : ''}`}
            aria-label="Settings"
            title="Settings"
            onClick={() => onNavigate('#/settings')}
          >
            <Settings size={16} />
          </button>
        </div>
      </header>

      <nav className="mobile-dock" aria-label="Mobile navigation">
        <button
          type="button"
          className={`dock-btn ${activeRoute === 'home' ? 'active' : ''}`}
          onClick={() => onNavigate('#/home')}
        >
          <Home size={18} />
          <span>Home</span>
        </button>
        <button
          type="button"
          className={`dock-btn ${activeRoute === 'search' ? 'active' : ''}`}
          onClick={() => onNavigate(`#/search/${encodeURIComponent(searchQuery)}`)}
        >
          <Search size={18} />
          <span>Search</span>
        </button>
        <button
          type="button"
          className={`dock-btn ${activeRoute === 'library' ? 'active' : ''}`}
          onClick={() => onNavigate('#/library')}
        >
          <Bookmark size={18} />
          <span>Library</span>
        </button>
        <button
          type="button"
          className={`dock-btn ${activeRoute === 'addons' ? 'active' : ''}`}
          onClick={() => onNavigate('#/addons')}
        >
          <Puzzle size={18} />
          <span>Addons</span>
        </button>
        <button
          type="button"
          className={`dock-btn ${activeRoute === 'settings' ? 'active' : ''}`}
          onClick={() => onNavigate('#/settings')}
        >
          <Settings size={18} />
          <span>Settings</span>
        </button>
      </nav>
    </>
  );
};
