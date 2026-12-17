import { useState } from 'react';
import { issueChallenge, proveChallenge } from '../../services/api';

export default function GuestVerification({ purpose = 'ACCESS', initialReference = '', initialEmail = '', onVerified }) {
  const [reference, setReference] = useState(initialReference);
  const [email, setEmail] = useState(initialEmail);
  const [challenge, setChallenge] = useState(null);
  const [code, setCode] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  async function submit(event) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError('');
    try {
      if (challenge) await onVerified(await proveChallenge(challenge.challengeId, code.trim()));
      else setChallenge(await issueChallenge({ reference, email, purpose }));
    } catch (failure) {
      setError(failure.fieldErrors?.join(' ') || failure.message);
    } finally {
      setBusy(false);
    }
  }
  return <form className="card p-3 p-md-4 mb-3" onSubmit={submit}>
    <h2 className="h6">{purpose === 'CANCEL' ? 'Verify to cancel this guest booking' : 'Verify a guest reservation'}</h2>
    {error && <p className="text-danger small" role="alert">{error}</p>}
    {challenge ? <>
      <p className="small mb-2" role="status">If the details match a guest reservation, a six-digit code will be sent to the booking email. It expires in 10 minutes.</p>
      <label className="form-label" htmlFor={`guestCode-${purpose}`}>Verification code</label>
      <input className="form-control mb-3" id={`guestCode-${purpose}`} value={code} onChange={(e) => setCode(e.target.value)}
        inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} required />
      <button className="btn btn-tt-primary" disabled={busy}>{busy ? 'Checking…' : 'Verify code'}</button>
      <button type="button" className="btn btn-link btn-sm mt-1" disabled={busy} onClick={() => {
        setChallenge(null); setCode(''); setError('');
      }}>Start again (wait 1 minute between sends)</button>
    </> : <>
      <div className="row g-2 mb-3">
        <div className="col-md-6">
          <label className="form-label" htmlFor={`guestReference-${purpose}`}>Booking reference</label>
          <input className="form-control" id={`guestReference-${purpose}`} value={reference} onChange={(e) => setReference(e.target.value)}
            maxLength={30} required readOnly={purpose === 'CANCEL'} autoComplete="off" />
        </div>
        <div className="col-md-6">
          <label className="form-label" htmlFor={`guestEmail-${purpose}`}>Booking email</label>
          <input className="form-control" id={`guestEmail-${purpose}`} value={email} onChange={(e) => setEmail(e.target.value)}
            maxLength={254} type="email" required readOnly={purpose === 'CANCEL'} autoComplete="email" />
        </div>
      </div>
      <button className="btn btn-tt-primary" disabled={busy}>{busy ? 'Requesting…' : 'Send verification code'}</button>
    </>}
  </form>;
}
