import { useSession } from '../features/account/SessionContext';

export default function SessionRecovery() {
  const { error } = useSession();
  if (!error) return null;
  return (
    <aside className="alert alert-warning rounded-0 mb-0" role="alert">
      We couldn’t verify your session. No booking or payment was submitted by this check.{' '}
      <button className="btn btn-sm btn-outline-dark" type="button"
        onClick={() => window.dispatchEvent(new Event('transit-session-check'))}>Retry session check</button>
    </aside>
  );
}
