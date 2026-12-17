import { formatCurrency, formatDateDisplay } from '../../utils/dateUtils';

const labelKind = { NIGHT: 'Night', DISCOUNT: 'Discount', FEE: 'Additional charge', TAX: 'Configured tax' };

export default function PriceBreakdown({ price, title = 'Price breakdown', totalLabel = 'Total in INR', details = true }) {
  if (!price) return null;
  const adjustments = !price.legacy && price.lines.some((line) => line.kind !== 'NIGHT');
  return <section aria-label={title} className="mt-2">
    <h3 className="h6">{title}</h3>
    {price.legacy ? <p className="small text-muted">Historical booking total. A nightly breakdown wasn’t recorded.</p> : <>
      <p className="small text-muted mb-2">{price.rooms} {price.rooms===1?'room':'rooms'} · {price.nights} {price.nights===1?'night':'nights'} · {price.currency}</p>
      {details && <details className="mb-2" open={price.nights <= 7}>
        <summary className="small fw-semibold">Nightly rates and adjustments</summary>
        <dl className="mb-0 mt-2 small">
          {price.lines.map((line,i) => <div key={i} className="d-flex gap-2 justify-content-between border-bottom py-1">
            <dt className="fw-normal">{line.night ? formatDateDisplay(line.night) + ' · ' : ''}{line.label}
              {line.kind !== 'NIGHT' && <span className="visually-hidden"> ({labelKind[line.kind]})</span>}</dt>
            <dd className="text-nowrap mb-0">{formatCurrency(line.amount)}</dd>
          </div>)}
        </dl>
      </details>}
      {adjustments && <div className="d-flex justify-content-between gap-2 small text-muted">
        <span>Accommodation before adjustments</span><span className="text-nowrap">{formatCurrency(price.accommodation)}</span>
      </div>}
    </>}
    <div className="d-flex justify-content-between gap-2 fw-bold border-top pt-2">
      <span>{totalLabel}</span><span className="text-primary text-nowrap">{formatCurrency(price.total)}</span>
    </div>
  </section>;
}
