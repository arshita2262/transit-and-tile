import { useState } from 'react';
import illustration from '../../assets/stay-illustration.svg';

export default function CatalogPhoto({ src, alt, className, loading, showFallbackLabel = true }) {
  const [failedUrl, setFailedUrl] = useState(null);
  const unavailable = !src || failedUrl === src;
  return <div className="position-relative w-100 h-100 overflow-hidden rounded">
    <img src={unavailable ? illustration : src} alt={unavailable ? 'Illustrated stay placeholder' : alt}
      className={className} loading={loading} onError={unavailable ? undefined : () => setFailedUrl(src)} />
    {unavailable && showFallbackLabel && <span className="position-absolute top-0 start-0 m-2 badge bg-dark text-wrap">
      Illustration · photo unavailable
    </span>}
  </div>;
}
