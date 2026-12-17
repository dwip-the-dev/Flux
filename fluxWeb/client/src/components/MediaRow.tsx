import React, { useRef } from 'react';
import { motion } from 'framer-motion';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import type { MediaSummary } from '../types/flux';
import { MediaCard } from './MediaCard';

interface MediaRowProps {
  title: string;
  items: MediaSummary[];
  variant?: 'landscape' | 'poster';
  onOpen: (item: MediaSummary) => void;
}

export const MediaRow: React.FC<MediaRowProps> = ({
  title,
  items,
  variant = 'poster',
  onOpen,
}) => {
  const scrollRef = useRef<HTMLDivElement>(null);

  if (items.length === 0) return null;

  const scrollBy = (dir: -1 | 1) => {
    const el = scrollRef.current;
    if (!el) return;
    el.scrollBy({ left: dir * Math.max(360, el.clientWidth * 0.78), behavior: 'smooth' });
  };

  return (
    <motion.section
      className="row-block"
      initial={{ opacity: 0, y: 14 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.35, ease: [0.22, 1, 0.36, 1] }}
    >
      <div className="section-header">
        <h2 className="section-title">{title}</h2>
      </div>
      <button
        type="button"
        className="row-arrow row-arrow-prev"
        aria-label={`Scroll ${title} left`}
        onClick={() => scrollBy(-1)}
      >
        <ChevronLeft size={22} />
      </button>
      <div ref={scrollRef} className="row-scroll">
        {items.slice(0, 30).map((item) => (
          <MediaCard
            key={`${item.type}-${item.id}`}
            item={item}
            variant={variant}
            onOpen={onOpen}
          />
        ))}
      </div>
      <button
        type="button"
        className="row-arrow row-arrow-next"
        aria-label={`Scroll ${title} right`}
        onClick={() => scrollBy(1)}
      >
        <ChevronRight size={22} />
      </button>
    </motion.section>
  );
};

export const MediaRowSkeleton: React.FC<{ title?: string }> = ({ title }) => (
  <section className="row-block">
    <div className="section-header">
      <h2 className="section-title">{title || 'Loading…'}</h2>
    </div>
    <div className="row-scroll">
      {Array.from({ length: 8 }).map((_, i) => (
        <div key={i} className="skeleton-card">
          <div className="img-shimmer" />
        </div>
      ))}
    </div>
  </section>
);
