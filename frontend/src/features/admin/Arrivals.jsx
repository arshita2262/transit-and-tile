import { useRef, useState } from 'react';
import { Field, Feedback } from './AdminFields';
import { getTodayString } from '../../utils/dateUtils';
import { useStaffRead, useStaffWrite, staffQuery, readForm } from './adminHooks';
import Timeline from '../stay/Timeline';
import { actionLabel, statusLabel } from '../stay/stayLabels';

function DeskStay({ reference, onChange }) {
  const [revision, setRevision] = useState(0);
  const [action, setAction] = useState('');
  const intent = useRef(null);
  const { data, error, refreshing } = useStaffRead('/stays/' + encodeURIComponent(reference), revision);
  const { run, pending, notice } = useStaffWrite(() => {
    setRevision((n) => n + 1);
    setAction('');
    onChange();
  });
  if (!data) return error ? <Feedback error={error} /> : <p role="status">Loading booking…</p>;
  const booking = data.booking;
  return <section aria-label="Staff booking details" className="card p-3 mb-3">
    <h3 className="h5">{booking.guestName} · {statusLabel(booking.status)}</h3>
    <p className="mb-1"><span className="font-monospace text-break">{reference}</span> · {booking.hotelName} · {booking.roomName}</p>
    <p className="text-muted small">Agreed arrival: {booking.checkIn} {booking.agreedCheckInTime} · Agreed departure: {booking.checkOut} {booking.agreedCheckOutTime} ({booking.zone})</p>
    <Feedback notice={notice} error={error} />
    {error && <button className="btn btn-tt-outline btn-sm align-self-start" onClick={() => setRevision((n) => n+1)}>Reload stay</button>}
    <div className="d-flex gap-2 flex-wrap mb-2">
      {booking.allowedActions.map((value) => <button type="button" key={value}
        className="btn btn-tt-outline btn-sm" disabled={pending || refreshing} aria-pressed={action === value}
        onClick={() => setAction(value)}>{actionLabel(value)}</button>)}
      {!booking.allowedActions.length && <p className="mb-0 small text-muted">No changes are available right now.</p>}
    </div>
    {booking.allowedActions.includes(action) && <form key={action + booking.version} onSubmit={async (event) => {
      event.preventDefault();
      const form = readForm(event);
      const payload = { action, version: booking.version, guestVerified: form.guestVerified === 'on', reason: form.reason, acceptedFee: 0 };
      const signature = JSON.stringify(payload);
      if (intent.current?.signature !== signature) intent.current = { signature, key: crypto.randomUUID() };
      const result = await run('/stays/' + encodeURIComponent(reference) + '/transitions', 'POST',
        payload, 'Stay status updated.', { 'Idempotency-Key': intent.current.key });
      if (!result) setRevision((n) => n+1);
    }}>
      {(action === 'NO_SHOW' || action === 'CHECK_OUT') && <p className="small text-muted">
        Check the dates before continuing. Only unused nights that have not closed will be released.
      </p>}
      {action === 'CHECK_IN' && <label className="d-block mb-2">
        <input name="guestVerified" type="checkbox" required className="form-check-input me-2" />
        I verified the guest and booking in person. Do not record ID numbers here.
      </label>}
      <Field label="Reason for this stay action (do not include personal details)" id="stayReason" name="reason" maxLength={300} required />
      <button className="btn btn-tt-primary" disabled={pending || refreshing}>Confirm {actionLabel(action).toLowerCase()}</button>
    </form>}
    <Timeline events={data.timeline} zone={booking.zone} />
  </section>;
}

export default function Arrivals() {
  const [filter, setFilter] = useState({ day: getTodayString() });
  const [page, setPage] = useState(0);
  const [reference, setReference] = useState('');
  const [revision, setRevision] = useState(0);
  const { data: properties } = useStaffRead('/hotels?size=50');
  const { data, error, refreshing } = useStaffRead('/stays?' + staffQuery({ ...filter, page, size:25 }), revision);
  return <>
    <h2 className="h4">Arrivals and departures</h2>
    <p className="text-muted">Choose the date at the property, or find one reservation by its exact reference.</p>
    <form className="card p-3 mb-3" onSubmit={(event) => {
      event.preventDefault(); setFilter(readForm(event)); setPage(0); setReference('');
    }}>
      <div className="row">
        <div className="col-md-4"><Field label="Date at the property" name="day" type="date" defaultValue={filter.day} required /></div>
        <div className="col-md-4"><label htmlFor="stay-hotel" className="form-label">Property</label>
          <select className="form-select" name="hotelId" id="stay-hotel"><option value="">All properties</option>
            {properties?.items?.map((hotel) => <option key={hotel.id} value={hotel.id}>{hotel.name}</option>)}
          </select>
        </div>
        <div className="col-md-4"><Field label="Booking reference (optional)" name="reference" maxLength={30} /></div>
      </div>
      <button className="btn btn-tt-primary align-self-start">Find stays</button>
    </form>
    <Feedback error={error} />
    {reference && <DeskStay key={reference} reference={reference} onChange={() => setRevision((n)=>n+1)} />}
    {!error && (!data || refreshing) && <p role="status">Loading stays…</p>}
    {data?.items?.length === 0 && <p className="text-muted">No stays match those filters.</p>}
    <ul className="list-group list-group-flush">
      {data?.items?.map((booking) => <li key={booking.bookingReference}
        className="list-group-item px-0 d-flex flex-wrap justify-content-between gap-2">
        <div><strong>{booking.guestName}</strong> · {booking.hotelName} · {statusLabel(booking.status)}
          <div className="small text-muted">{booking.checkIn} to {booking.checkOut} · {booking.zone}</div></div>
        <button type="button" className="btn btn-tt-outline btn-sm" aria-pressed={reference === booking.bookingReference}
          onClick={() => setReference(booking.bookingReference)}>Open stay <span className="visually-hidden">{booking.bookingReference}</span></button>
      </li>)}
    </ul>
    {data?.totalPages > 1 && <nav className="d-flex gap-2 mt-3" aria-label="Stay pages">
      <button className="btn btn-tt-outline btn-sm" disabled={page === 0} onClick={() => { setPage(page-1); setReference(''); }}>Previous</button>
      <button className="btn btn-tt-outline btn-sm" disabled={page+1 >= data.totalPages} onClick={() => { setPage(page+1); setReference(''); }}>Next</button>
    </nav>}
  </>;
}
