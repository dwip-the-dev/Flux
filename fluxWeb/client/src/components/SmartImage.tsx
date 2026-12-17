import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Film } from 'lucide-react';
import { directOrProxyImgUrl, metahubFallbackUrl, proxyImgUrl } from '../lib/api';

interface SmartImageProps {
  src?: string;
  id?: string;
  imdbId?: string;
  kind?: 'poster' | 'background' | 'logo';
  alt: string;
  className?: string;
  eager?: boolean;
  hideOnFail?: boolean;
  onLoadSuccess?: () => void;
  onAllFailed?: () => void;
}

export const SmartImage: React.FC<SmartImageProps> = ({
  src,
  id = '',
  imdbId,
  kind = 'poster',
  alt,
  className = '',
  eager = false,
  hideOnFail = false,
  onLoadSuccess,
  onAllFailed,
}) => {
  const candidates = useMemo(() => {
    const list: string[] = [];
    // Prefer local disk-cached /api/img proxy for instant repeat loads & zero CORS/Referer issues
    const proxied = src ? proxyImgUrl(src) : undefined;
    if (proxied) list.push(proxied);
    const direct = directOrProxyImgUrl(src);
    if (direct && !list.includes(direct)) list.push(direct);
    const meta = metahubFallbackUrl(id, imdbId, kind);
    const metaProxied = meta ? proxyImgUrl(meta) : undefined;
    if (metaProxied && !list.includes(metaProxied)) list.push(metaProxied);
    if (meta && !list.includes(meta)) list.push(meta);
    return list;
  }, [src, id, imdbId, kind]);

  const [idx, setIdx] = useState(0);
  const [loaded, setLoaded] = useState(false);
  const imgRef = useRef<HTMLImageElement>(null);

  useEffect(() => {
    setIdx(0);
    setLoaded(false);
  }, [src, id, imdbId, kind]);

  const activeUrl = candidates[idx];

  // Handle already-cached images & prevent stuck shimmer if upstream hangs
  useEffect(() => {
    if (!activeUrl) {
      onAllFailed?.();
      return;
    }
    if (imgRef.current?.complete && imgRef.current.naturalWidth > 0) {
      setLoaded(true);
      onLoadSuccess?.();
      return;
    }
    if (loaded) return;
    const timer = window.setTimeout(() => {
      setIdx((i) => i + 1);
    }, 4500);
    return () => window.clearTimeout(timer);
  }, [activeUrl, loaded, onAllFailed, onLoadSuccess]);

  if (!activeUrl) {
    if (hideOnFail) return null;
    return (
      <div className={`img-fallback ${className}`} aria-hidden="true">
        <Film size={26} opacity={0.35} />
      </div>
    );
  }

  return (
    <>
      {!loaded && !hideOnFail && <div className="img-shimmer" aria-hidden="true" />}
      <img
        ref={imgRef}
        src={activeUrl}
        alt={alt}
        className={`${className} ${loaded ? 'img-ready' : 'img-loading'}`}
        loading={eager ? 'eager' : 'lazy'}
        decoding="async"
        onLoad={() => {
          setLoaded(true);
          onLoadSuccess?.();
        }}
        onError={() => {
          setLoaded(false);
          setIdx((i) => i + 1);
        }}
      />
    </>
  );
};
