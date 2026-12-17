import { useState } from 'react';
import { Field, Feedback } from './AdminFields';
import { optionalNumber, readForm, staffQuery, useStaffRead, useStaffWrite } from './adminHooks';

function policySummary(policy) {
  if (!policy) return '';
  return policy.kind === 'FREE_UNTIL' ? `Free until ${policy.noticeHours} hours before arrival` : 'No cancellation after booking';
}

export function CancellationPolicies() {
  const [revision, setRevision] = useState(0);
  const [kind, setKind] = useState('FREE_UNTIL');
  const [pages, setPages] = useState([]);
  const { data, error, refreshing } = useStaffRead('/policies?' + staffQuery({ before: pages.at(-1) }), revision);
  const { pending, notice, run } = useStaffWrite(() => { setPages([]); setRevision((n) => n+1); });
  return <>
    <h2 className="h4">Cancellation policies</h2>
    <p>Publish a new version, then apply it to a room category. A version never changes an existing reservation.</p>
    <form className="card p-3 mb-3" onSubmit={async (event) => {
      event.preventDefault();
      const dom = event.currentTarget;
      const values = readForm(event);
      const result = await run('/policies', 'POST', {
        name: values.name, kind, noticeHours: kind === 'FREE_UNTIL' ? optionalNumber(values.noticeHours) : null,
        supersedesId: optionalNumber(values.supersedesId), reason: values.reason,
      }, 'Policy version published. Choose a room category to apply it.');
      if (result) dom.reset();
    }}>
      <h3 className="h6">Publish a policy version</h3>
      <Field label="Policy name" name="name" id="stayPolicyName" required maxLength={100} />
      <div className="mb-3"><label className="form-label" htmlFor="policyKind">Cancellation rule</label>
        <select className="form-select" id="policyKind" value={kind} onChange={(event) => setKind(event.currentTarget.value)}>
          <option value="FREE_UNTIL">Free until the notice deadline</option>
          <option value="NO_CANCELLATION">No cancellation after booking</option>
        </select>
      </div>
      {kind === 'FREE_UNTIL' && <Field label="Notice in hours" name="noticeHours" id="policyNotice" type="number" min={1} max={720} value={24} required />}
      <Field label="Previous policy version number (optional)" name="supersedesId" id="policyPrevious" type="number" min={1} />
      <Field label="Reason for publishing" name="reason" id="policyReason" required maxLength={300} />
      <button className="btn btn-tt-primary align-self-start" disabled={pending}>Publish immutable version</button>
    </form>
    <Feedback notice={notice} error={error} />
    {!data && !error && <p role="status">Loading policy versions…</p>}
    <ul className="list-group">
      {data?.items.map((policy) => <li key={policy.id} className="list-group-item">
        <strong>Version {policy.id} · {policy.name}</strong>
        <div className="small text-muted">{policySummary(policy)}{policy.supersedesId ? ` · Replaces version ${policy.supersedesId} for future use` : ''}</div>
      </li>)}
    </ul>
    <nav className="d-flex gap-2 mt-3" aria-label="Policy version pages">
      {pages.length > 0 && <button className="btn btn-tt-outline btn-sm" disabled={refreshing} onClick={() => setPages((p)=>p.slice(0,-1))}>Newer versions</button>}
      {data?.nextBefore && <button className="btn btn-tt-outline btn-sm" disabled={refreshing} onClick={() => setPages((p)=>[...p, data.nextBefore])}>Older versions</button>}
    </nav>
  </>;
}

export function RoomCancellationPolicy({ room, onChange }) {
  const [revision, setRevision] = useState(0);
  const { data, error, refreshing } = useStaffRead(`/rooms/${room.id}/policy`, revision + room.version);
  const { pending, notice, run } = useStaffWrite(() => { setRevision((n)=>n+1); onChange?.(); });
  if (!data) return error ? <Feedback error={error} /> : <p role="status">Loading room cancellation policy…</p>;
  return <form className="card p-3 mb-3" onSubmit={async (event) => {
    event.preventDefault();
    const dom = event.currentTarget;
    const form = readForm(event);
    if (await run(`/rooms/${room.id}/policy`, 'PUT',
      { version: data.version, policyId: Number(form.policyId), reason: form.reason }, 'Policy applied to future bookings only.')) dom.reset();
    else setRevision((n)=>n+1);
  }}>
    <h3 className="h6">Room cancellation policy</h3>
    <p className="small">Using version {data.policy.id}: {data.policy.name}. {policySummary(data.policy)}.</p>
    <Feedback notice={notice} error={error} />
    <Field label="Apply published policy version number" name="policyId" type="number" min={1} required />
    <Field label="Reason for applying a different policy" id="roomPolicyReason" name="reason" maxLength={300} required />
    <button className="btn btn-tt-outline align-self-start" disabled={pending || refreshing}>Apply to future bookings</button>
  </form>;
}
