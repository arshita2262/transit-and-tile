import { useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { registerAccount, updateProfile } from '../../services/api';
import { useSession } from './SessionContext';

export function SignIn({ register = false }) {
  const { actor, signIn, ready } = useSession();
  const navigate = useNavigate();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  if (actor) return <Navigate to={actor.role === 'PLATFORM_ADMIN' ? '/admin' : '/my-bookings'} replace />;
  async function submit(event) {
    event.preventDefault();
    const data = Object.fromEntries(new FormData(event.currentTarget));
    setBusy(true);
    setError('');
    try {
      if (register) await registerAccount(data);
      const signedIn = await signIn({ email: data.email, password: data.password });
      navigate(signedIn?.role === 'PLATFORM_ADMIN' ? '/admin' : '/my-bookings', { replace: true });
    } catch (failure) {
      setError(failure.fieldErrors?.join(' ') || failure.message);
    } finally {
      setBusy(false);
    }
  }
  return <section className="container py-5" style={{ maxWidth: '520px' }}>
    <h1 className="h2 mb-2">{register ? 'Create an account' : 'Sign in'}</h1>
    <p className="text-muted">See reservations made with your account. You can still book as a guest.</p>
    {error && <div className="alert alert-danger" role="alert">{error}</div>}
    <form className="card p-4" onSubmit={submit}>
      {register && <>
        <label className="form-label" htmlFor="accountName">Name</label>
        <input className="form-control mb-3" id="accountName" name="name" autoComplete="name" required maxLength={120} />
      </>}
      <label className="form-label" htmlFor="accountEmail">Email</label>
      <input className="form-control mb-3" id="accountEmail" name="email" autoComplete="username" type="email" required maxLength={254} />
      <label className="form-label" htmlFor="accountPassword">Password</label>
      <input className="form-control mb-2" id="accountPassword" name="password" type="password"
        aria-describedby={register ? 'passwordHint' : undefined} autoComplete={register ? 'new-password' : 'current-password'}
        required minLength={register ? 15 : undefined} maxLength={72} />
      {register && <p id="passwordHint" className="small text-muted">Use at least 15 characters. Some characters use more than one byte.</p>}
      <button className="btn btn-tt-primary mt-3" disabled={busy || !ready}>{busy ? 'Please wait…' : (register ? 'Create account' : 'Sign in')}</button>
    </form>
    <p className="mt-3 small">{register ? <>Already have an account? <Link to="/login">Sign in</Link></> : <>New here? <Link to="/register">Create an account</Link></>}</p>
  </section>;
}

export function Profile() {
  const { actor, ready, updateActor } = useSession();
  const [feedback, setFeedback] = useState({ text: '', error: false });
  const [busy, setBusy] = useState(false);
  if (!ready) return <p className="container py-4" role="status">Checking your session…</p>;
  if (!actor) return <Navigate to="/login" replace />;
  async function submit(event) {
    event.preventDefault();
    setBusy(true);
    setFeedback({ text: '', error: false });
    try {
      const values = Object.fromEntries(new FormData(event.currentTarget));
      updateActor(await updateProfile({
        name:values.name,phone:values.phone,version:actor.version,
        ...(actor.role==='CUSTOMER'?{stayEmailUpdates:values.stayEmailUpdates==='on',preArrivalReminders:values.preArrivalReminders==='on'}:{}),
      }));
      setFeedback({ text: 'Profile updated.', error: false });
    } catch (error) {
      setFeedback({ text: error.fieldErrors?.join(' ') || error.message, error: true });
    } finally {
      setBusy(false);
    }
  }
  return <section className="container py-5" style={{ maxWidth: '530px' }}>
    <h1 className="h2">Your profile</h1>
    <p className="text-muted">{actor.email}</p>
    {feedback.text && <div className={`alert ${feedback.error ? 'alert-danger' : 'alert-success'}`} role={feedback.error ? 'alert' : 'status'}>{feedback.text}</div>}
    <form className="card p-4" onSubmit={submit}>
      <label className="form-label" htmlFor="profileName">Name</label>
      <input className="form-control mb-3" id="profileName" name="name" defaultValue={actor.name} required maxLength={120} autoComplete="name" />
      <label className="form-label" htmlFor="profilePhone">Phone (optional)</label>
      <input className="form-control mb-3" id="profilePhone" name="phone" defaultValue={actor.phone || ''} autoComplete="tel" type="tel" maxLength={25} />
      {actor.role==='CUSTOMER'&&<fieldset className="border rounded p-3 mb-3">
        <legend className="h6">Booking updates</legend>
        <label className="d-block mb-2"><input className="form-check-input me-2" name="stayEmailUpdates" type="checkbox"
          defaultChecked={actor.stayEmailUpdates}/>Booking update emails</label>
        <label className="d-block mb-2"><input className="form-check-input me-2" name="preArrivalReminders" type="checkbox"
          defaultChecked={actor.preArrivalReminders}/>Optional reminder before check-in</label>
        <p className="small text-muted mb-0">Verification codes are separate. This demo sends stay emails only to a local test inbox.</p>
      </fieldset>}
      <button className="btn btn-tt-primary" disabled={busy}>{busy ? 'Saving…' : 'Save profile'}</button>
    </form>
  </section>;
}
