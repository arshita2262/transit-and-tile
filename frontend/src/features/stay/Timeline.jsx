import { statusLabel } from './stayLabels';

export default function Timeline({ events = [], zone }) {
  if (!events.length) return null;
  const formatter = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short', timeZone: zone || 'Asia/Kolkata' });
  return <section className="border-top pt-3 mt-3" aria-label="Stay timeline">
    <h3 className="h6">Stay timeline</h3>
    <ol className="list-group list-group-flush">
      {events.map((event) => <li key={event.version} className="list-group-item px-0 small">
        <strong>{statusLabel(event.status)}</strong>{' '}
        {event.at ? <time className="text-muted" dateTime={event.at}>{formatter.format(new Date(event.at))}</time>
          : <span className="text-muted">Previous record; exact event time not available</span>}
        {event.actor === 'STAFF' && <span className="text-muted"> · Recorded by staff</span>}
      </li>)}
    </ol>
  </section>;
}
