import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useState } from 'react';
import { useSession } from '../features/account/SessionContext';

export default function Navbar() {
  const location = useLocation();
  const navigate = useNavigate();
  const { actor, signOut } = useSession();
  const [error, setError] = useState('');
  const [leaving, setLeaving] = useState(false);
  async function logout() {
    setLeaving(true);
    setError('');
    try {
      await signOut();
      navigate('/', { replace: true });
    } catch {
      setError('Couldn’t sign out. Reload and try again.');
      setLeaving(false);
    }
  }

  return (
    <nav className="tt-navbar sticky-top">
      <div className="container d-flex justify-content-between align-items-center">
        <Link to="/" className="tt-brand">
          <div className="tt-brand-badge">T&T</div>
          <span>TRANSIT & TILE</span>
        </Link>
        <div className="d-flex flex-wrap justify-content-end align-items-center gap-1 gap-md-2">
          <Link
            to="/"
            className={`tt-nav-link ${location.pathname === '/' || location.pathname === '/search' ? 'active' : ''}`}
          >
            Explore Stays
          </Link>
          <Link
            to="/my-bookings"
            className={`tt-nav-link ${location.pathname === '/my-bookings' ? 'active' : ''}`}
          >
            My Bookings
          </Link>
          {actor?.role==='CUSTOMER' && <Link to="/saved-hotels" className="tt-nav-link">Saved hotels</Link>}
          {actor?.role==='CUSTOMER' && <Link to="/inbox" className="tt-nav-link">Inbox</Link>}
          {actor ? <>
            {actor.role === 'PLATFORM_ADMIN'
              ? <Link to="/admin" className="tt-nav-link">Staff workspace</Link>
              : <Link to="/profile" className="tt-nav-link">Profile</Link>}
            <button type="button" className="btn btn-sm btn-link" onClick={logout} disabled={leaving}>Sign out</button>
          </> : <Link to="/login" className="tt-nav-link">Sign in</Link>}
          {error && <span className="small text-danger" role="alert">{error}</span>}
        </div>
      </div>
    </nav>
  );
}
