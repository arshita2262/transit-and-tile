export default function VerifiedRating({ value, demo }) {
  if (value && value.count > 0) return <span className="tt-rating-pill">
    ★ {Number(value.average).toFixed(1)} <span className="small">({value.count} verified {value.count===1?'review':'reviews'})</span>
  </span>;
  if (value) return <span className="small text-muted">No verified reviews</span>;
  if (demo != null) return <span className="small text-muted">Demo rating: {Number(demo).toFixed(1)}</span>;
  return null;
}
