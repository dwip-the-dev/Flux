import React from 'react';

export interface Announcement {
  id: string;
  title: string;
  message: string;
  publishedAt?: string;
  expiresAt?: string;
  minimumVersion?: string;
  important?: boolean;
  actionUrl?: string;
}

const POLL_MS = 6 * 60 * 60 * 1000; // same 6h cadence as the Android app
const LAST_NOTIFIED_KEY = 'fluxweb.announcementNotifiedId';
const DISMISSED_KEY = 'fluxweb.announcementDismissedId';

function isExpired(a: Announcement): boolean {
  if (!a.expiresAt) return false;
  const t = Date.parse(a.expiresAt);
  return !Number.isNaN(t) && Date.now() > t;
}

async function fetchAnnouncement(): Promise<Announcement | null> {
  try {
    const res = await fetch('/api/announcement', { cache: 'no-store' });
    if (!res.ok) return null;
    const data = (await res.json()) as Partial<Announcement>;
    if (!data || !data.id || !data.title || !data.message) return null;
    return {
      id: String(data.id),
      title: String(data.title),
      message: String(data.message),
      publishedAt: data.publishedAt,
      expiresAt: data.expiresAt,
      minimumVersion: data.minimumVersion,
      important: Boolean(data.important),
      actionUrl: String(data.actionUrl || '').startsWith('https://') ? data.actionUrl : '',
    };
  } catch {
    return null;
  }
}

/**
 * Admin broadcast banner + browser notification for FluxWeb.
 * Polls /api/announcement (every 6h + on mount), shows a browser
 * Notification when permission is granted (and requests it once on the
 * first click), and renders a dismissible banner until the user closes it.
 */
export const AnnouncementBanner: React.FC = () => {
  const [announcement, setAnnouncement] = React.useState<Announcement | null>(null);
  const [visible, setVisible] = React.useState(false);

  const handle = React.useCallback((a: Announcement | null) => {
    if (!a || isExpired(a)) return;
    let notified = '';
    let dismissed = '';
    try {
      notified = window.localStorage.getItem(LAST_NOTIFIED_KEY) || '';
      dismissed = window.localStorage.getItem(DISMISSED_KEY) || '';
    } catch {
      /* private mode */
    }
    if (a.id !== notified) {
      if ('Notification' in window && Notification.permission === 'granted') {
        try {
          const n = new Notification(a.title, {
            body: a.message,
            tag: `flux-announcement-${a.id}`,
            icon: '/icon-192.png',
          });
          n.onclick = () => {
            window.focus();
            if (a.actionUrl) window.open(a.actionUrl, '_blank', 'noopener');
          };
        } catch {
          /* notification unavailable */
        }
      }
      try {
        window.localStorage.setItem(LAST_NOTIFIED_KEY, a.id);
      } catch {
        /* ignore */
      }
    }
    if (a.id !== dismissed) {
      setAnnouncement(a);
      setVisible(true);
    }
  }, []);

  React.useEffect(() => {
    let alive = true;
    const poll = async () => {
      const a = await fetchAnnouncement();
      if (alive) handle(a);
    };
    poll();
    const timer = window.setInterval(poll, POLL_MS);
    return () => {
      alive = false;
      window.clearInterval(timer);
    };
  }, [handle]);

  // Ask for notification permission on the first user gesture (browsers
  // require a gesture; asking on load is ignored). Only once per install.
  React.useEffect(() => {
    if (!('Notification' in window) || Notification.permission !== 'default') return;
    const onFirstGesture = () => {
      try {
        window.localStorage.setItem('fluxweb.notifAsked', '1');
      } catch {
        /* ignore */
      }
      Notification.requestPermission().catch(() => undefined);
      window.removeEventListener('pointerdown', onFirstGesture);
    };
    window.addEventListener('pointerdown', onFirstGesture, { once: true });
    return () => window.removeEventListener('pointerdown', onFirstGesture);
  }, []);

  if (!visible || !announcement) return null;

  const dismiss = () => {
    try {
      window.localStorage.setItem(DISMISSED_KEY, announcement.id);
    } catch {
      /* ignore */
    }
    setVisible(false);
  };

  return (
    <div className="announcement-banner" role="status">
      <div className="announcement-body">
        <strong className="announcement-title">{announcement.title}</strong>
        <span className="announcement-message">{announcement.message}</span>
      </div>
      <div className="announcement-actions">
        {announcement.actionUrl && (
          <a
            className="announcement-action"
            href={announcement.actionUrl}
            target="_blank"
            rel="noopener noreferrer"
          >
            Open
          </a>
        )}
        <button className="announcement-dismiss" onClick={dismiss} aria-label="Dismiss announcement">
          ✕
        </button>
      </div>
    </div>
  );
};
