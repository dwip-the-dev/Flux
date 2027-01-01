import React from 'react';
import type { MediaSummary } from '../types/flux';
import { SmartImage } from './SmartImage';

interface MediaCardProps {
  item: MediaSummary;
  variant?: 'landscape' | 'poster';
  progressPct?: number;
  subLabel?: string;
  badge?: string;
  onOpen: (item: MediaSummary) => void;
}

export const MediaCard: React.FC<MediaCardProps> = ({
  item,
  variant = 'poster',
  progressPct,
  subLabel,
  badge,
  onOpen,
}) => {
  const rawImg = variant === 'landscape' ? item.backdrop || item.poster : item.poster || item.backdrop;
  const imgKind = variant === 'landscape' ? 'background' : 'poster';

  return (
    <button
      type="button"
      className={`card ${variant === 'poster' ? 'poster-card' : ''}`}
      aria-label={item.title}
      onClick={() => onOpen(item)}
    >
      <SmartImage
        src={rawImg}
        id={item.id}
        imdbId={item.imdbId}
        kind={imgKind}
        alt={item.title}
      />
      <div className="card-grad" />
      {(badge || item.rating) && (
        <span className="card-badge">{badge || `★ ${item.rating}`}</span>
      )}
      <div className="card-info">
        <div className="card-title">{item.title}</div>
        <div className="card-meta">
          <span>
            {subLabel || (item.type === 'anime' ? 'Anime' : item.type === 'series' ? 'Series' : 'Movie')}
          </span>
          {item.year && <span>{item.year}</span>}
        </div>
      </div>
      {typeof progressPct === 'number' && progressPct > 0 && (
        <div className="card-progress">
          <div
            className="card-progress-bar"
            style={{ width: `${Math.min(100, Math.max(2, progressPct))}%` }}
          />
        </div>
      )}
    </button>
  );
};
