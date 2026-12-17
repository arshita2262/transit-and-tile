import ConfirmationDocumentButton from '../features/postcard/ConfirmationDocumentButton';
import { CheckoutPanel } from '../features/checkout/PendingPayment';
import { useSandboxMode } from '../features/checkout/sandboxMode';
import ReviewEditor from '../features/engagement/ReviewEditor';
import PriceBreakdown from '../features/pricing/PriceBreakdown';
import { useEffect, useRef, useState } from 'react';
import { useLocation, Link } from 'react-router-dom';
import Timeline from '../features/stay/Timeline';
import { statusLabel } from '../features/stay/stayLabels';
import GuestVerification from '../features/booking/GuestVerification';
import { useSession } from '../features/account/SessionContext';
import { getBooking, getMyBookings, cancelBooking } from '../services/api';
import { formatCancellationDeadline, formatCurrency, formatDateDisplay } from '../utils/dateUtils';

function History({ activeReference, onChoose, revision }) {
  const sandbox=useSandboxMode();
  const [bucket, setBucket] = useState('upcoming');
  const [page, setPage] = useState(0);
  const [results, setResults] = useState(null);
  const [historyError, setHistoryError] = useState('');
  useEffect(() => {
    let current = true;
    getMyBookings(bucket, page).then((response) => {
      if (current) { setResults({ response, bucket, page, revision }); setHistoryError(''); }
    }).catch((error) => {
      if (current) setHistoryError(error.message);
    });
    return () => { current = false; };
  }, [bucket, page, revision]);
  const data = results?.bucket === bucket && results.page === page && results.revision === revision ? results.response : null;
  return <section className="card p-3 p-md-4 mb-4" aria-label="Booking history">
    <h2 className="h5">Your trips</h2>
    <div className="d-flex flex-wrap gap-2 mb-3">
      {[['upcoming', 'Upcoming and current'], ['past', 'Past stays'], ['cancelled', 'Cancelled'], ...(sandbox?.enabled?[['checkout','Test checkouts']]:[]), ['all', 'All trips']].map(([value, label]) => (
        <button key={value} className={`btn btn-sm ${bucket === value ? 'btn-tt-primary' : 'btn-tt-outline'}`}
          type="button" aria-pressed={bucket === value} onClick={() => { setBucket(value); setPage(0); setHistoryError(''); }}>
          {label}
        </button>
      ))}
    </div>
    {historyError ? <p role="alert" className="text-danger mb-0">{historyError}</p> : !data ? <p role="status">Loading trips…</p> :
      data.items.length === 0 ? <p className="text-muted mb-0">No reservations in this view.</p> : (
      <ul className="list-group list-group-flush">
        {data.items.map((trip) => <li className="list-group-item px-0 d-flex flex-wrap gap-2 justify-content-between" key={trip.bookingReference}>
          <div><strong>{trip.hotelName}</strong><br />
            <span className="small text-muted">{formatDateDisplay(trip.checkIn)} to {formatDateDisplay(trip.checkOut)} · {statusLabel(trip.status)}</span>
          </div>
          <button type="button" className="btn btn-sm btn-tt-outline" onClick={() => onChoose(trip.bookingReference)}
            aria-pressed={activeReference === trip.bookingReference}>View reservation</button>
        </li>)}
      </ul>
    )}
    {data?.totalPages > 1 && <div className="d-flex gap-2 align-items-center">
      <button className="btn btn-link" disabled={page === 0} onClick={() => setPage(page-1)}>Previous</button>
      <span className="small">Page {page+1} of {data.totalPages}</span>
      <button className="btn btn-link" disabled={page+1 >= data.totalPages} onClick={() => setPage(page+1)}>Next</button>
    </div>}
  </section>;
}

export default function MyBookings({ booking, onBookingChange }) {
  const location = useLocation();
  const { actor, guestReference, noteGuest, ready, error: sessionError } = useSession();
  const [showLookup, setShowLookup] = useState(location.state?.openLookup === true);
  const [showProof, setShowProof] = useState(false);
  const [cancelProof, setCancelProof] = useState(null);
  const [historyVersion, setHistoryVersion] = useState(0);
  const [loading, setLoading] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [error, setError] = useState('');
  const [cancelSuccessMsg, setCancelSuccessMsg] = useState('');
  const [showCancelModal, setShowCancelModal] = useState(false);
  const cancelIntent = useRef(null);
  const dialog = useRef(null);
  useEffect(() => {
    if (!showCancelModal) return;
    const previous = document.activeElement;
    dialog.current?.querySelector('[data-safe-action]')?.focus();
    return () => { previous?.focus(); };
  }, [showCancelModal]);
  const isGuest = !!booking && ((!actor) || booking.bookingReference === guestReference);

  async function choose(reference) {
    setLoading(true);
    setError('');
    setCancelSuccessMsg('');
    setShowProof(false);
    setCancelProof(null);
    try {
      onBookingChange(await getBooking(reference));
    } catch (failure) {
      setError(failure.message);
    } finally {
      setLoading(false);
    }
  }

  function verified(result) {
    const reference = result.booking.bookingReference;
    noteGuest(reference);
    onBookingChange(result.booking);
    setShowLookup(false);
    setShowProof(false);
    setError('');
    if (result.cancelVerified) {
      setCancelProof(reference);
      setShowCancelModal(true);
    }
  }

  const handleCancelBooking = async () => {
    if (!booking?.cancellable || loading || cancelling) return;
    setCancelling(true);
    setError('');
    try {
      const signature = booking.bookingReference + ':' + booking.version;
      if (cancelIntent.current?.signature !== signature) cancelIntent.current = { signature, key: crypto.randomUUID() };
      const updated = await cancelBooking(booking.bookingReference, booking.version, cancelIntent.current.key);
      onBookingChange(updated);
      setCancelProof(null);
      setHistoryVersion((n) => n+1);
      setCancelSuccessMsg('Your booking was cancelled. Its reserved nights were released.');
    } catch (failure) {
      setError(failure.message);
      if (failure.status === 403 && isGuest) {
        setCancelProof(null);
        setShowProof(true);
      }
      if (failure.status === 409) {
        try { onBookingChange(await getBooking(booking.bookingReference)); }
        catch { onBookingChange({ ...booking, cancellable: false }); }
      }
    } finally {
      setShowCancelModal(false);
      setCancelling(false);
    }
  };

  return (
    <div className="my-bookings-page py-5">
      <div className="container" style={{ maxWidth: '780px' }}>
        <div className="text-center mb-4">
          <h1 className="h2 fw-bold text-dark mb-1">Manage Your Reservation</h1>
          <p className="text-muted small">
            {booking
              ? 'See your reservation details, postcard, and cancellation options.'
              : 'Sign in to see your trips, or verify a guest booking.'}
          </p>
        </div>

        <div className="d-flex justify-content-center mb-3">
          <button
            type="button"
            className="btn btn-tt-outline btn-sm"
            onClick={() => setShowLookup((shown) => !shown)}
            aria-expanded={showLookup}
            aria-controls={showLookup ? 'booking-lookup' : undefined}
            disabled={loading || cancelling}
          >
            {showLookup ? 'Hide booking lookup' : 'Find a booking'}
          </button>
        </div>
        {sessionError && <p className="alert alert-warning" role="alert">{sessionError} Reload to try again.</p>}
        {actor?.role==='CUSTOMER'&&<div className="mb-3 text-center"><Link to="/postcards">Postcard history</Link></div>}
        {actor && <History key={actor.id} activeReference={booking?.bookingReference} revision={historyVersion} onChoose={choose} />}
        {loading && <p className="text-muted" role="status">Opening reservation…</p>}
        {showLookup && <div id="booking-lookup"><GuestVerification onVerified={verified} /></div>}
        {ready && !actor && !booking && !showLookup && <p className="small text-center">
          <Link to="/login">Sign in to see your reservations</Link>
        </p>}
        {showProof && booking && <GuestVerification key={booking.bookingReference} purpose="CANCEL"
          initialReference={booking.bookingReference} initialEmail={booking.email} onVerified={verified} />}

        {/* Error Notification */}
        {error && (
          <div className="alert alert-danger py-3 px-4 mb-4 shadow-sm" role="alert">
            <div className="d-flex align-items-center gap-2">
              <span>⚠️</span>
              <div>{error}</div>
            </div>
          </div>
        )}

        {/* Cancellation Success Notice */}
        {cancelSuccessMsg && (
          <div className="alert alert-success py-3 px-4 mb-4 shadow-sm" role="alert">
            <div className="d-flex align-items-center gap-2">
              <span>✓</span>
              <div>{cancelSuccessMsg}</div>
            </div>
          </div>
        )}

        {/* Booking Card Display */}
        {booking && (
          <div className="card border bg-white rounded shadow-sm overflow-hidden mb-4">
            {/* Card Header with Status */}
            <div className="card-header bg-white py-3 border-bottom d-flex flex-wrap gap-2 justify-content-between align-items-center">
              <div>
                <span className="text-muted small d-block">Booking Reference</span>
                <span className="fw-bold font-monospace text-primary mb-0" style={{ overflowWrap: 'anywhere' }}>
                  {booking.bookingReference}
                </span>
              </div>
              <div>
                <span className={'badge bg-light text-dark border px-3 py-2 fs-6'}>{statusLabel(booking.status)}</span>
              </div>
            </div>

            <div className="card-body p-4">
              <div className="row g-4 mb-4">
                <div className="col-md-6">
                  <h6 className="fw-bold text-dark mb-1">{booking.hotelName}</h6>
                  <p className="text-muted small mb-2">📍 {booking.hotelLocation}</p>
                  <p className="small mb-0">
                    <strong>Room Category:</strong> {booking.roomName}
                  </p>
                  {booking.partySize != null && <p className="small text-muted mb-1">1 room for {booking.partySize} {booking.partySize === 1 ? 'guest' : 'guests'}</p>}
                  {booking.agreedCheckInTime && <p className="small text-muted mb-0">
                    Check-in from {booking.agreedCheckInTime}, check-out by {booking.agreedCheckOutTime} (hotel time).
                  </p>}
                </div>
                <div className="col-md-6 text-md-end">
                  <span className="text-muted small d-block">Guest Contact</span>
                  <span className="fw-bold text-dark d-block">{booking.customerName}</span>
                  <span className="text-muted small d-block">{booking.email}</span>
                  <span className="text-muted small d-block">{booking.phone}</span>
                </div>
              </div>

              {/* Stay Itinerary Box */}
              <div className="p-3 bg-light rounded border mb-4">
                <div className="row g-2 text-center">
                  <div className="col-4 border-end">
                    <span className="text-muted small d-block" style={{ fontSize: '0.75rem' }}>CHECK-IN</span>
                    <span className="fw-bold text-dark small">{formatDateDisplay(booking.checkIn)}</span>
                  </div>
                  <div className="col-4 border-end">
                    <span className="text-muted small d-block" style={{ fontSize: '0.75rem' }}>CHECK-OUT</span>
                    <span className="fw-bold text-dark small">{formatDateDisplay(booking.checkOut)}</span>
                  </div>
                  <div className="col-4">
                    <span className="text-muted small d-block" style={{ fontSize: '0.75rem' }}>STAY LENGTH</span>
                    <span className="fw-bold text-dark small">{booking.nights} {booking.nights === 1 ? 'Night' : 'Nights'}</span>
                  </div>
                </div>
              </div>

              {booking.holdExpiresAt&&<CheckoutPanel key={booking.bookingReference} reference={booking.bookingReference}/>}
              <PriceBreakdown price={booking.priceBreakdown} title="Saved booking price" totalLabel="Total Booking Value" />
              {!booking.priceBreakdown && <p className="small">Saved booking total: <strong>{formatCurrency(booking.totalAmount)}</strong></p>}

              {booking.status === 'CONFIRMED' && booking.cancellationDeadline && (
                <p className="text-muted small mb-3">
                  Free cancellation deadline: <strong>{formatCancellationDeadline(booking.cancellationDeadline, booking.propertyTimeZone)}</strong>.
                </p>
              )}

              {booking.cancellationPolicy && <p className="small text-muted mb-3">{booking.cancellationPolicy}</p>}
              <Timeline events={booking.timeline} zone={booking.propertyTimeZone} />
              {actor?.role==='CUSTOMER' && !isGuest && booking.status==='CHECKED_OUT' &&
                <ReviewEditor key={booking.bookingReference} reference={booking.bookingReference} />}

              {/* Actions Footer */}
              <div className="d-flex flex-wrap justify-content-between align-items-center gap-2 pt-3 border-top">
                {!["PENDING","EXPIRED"].includes(booking.status)&&<Link
                  to="/confirmation"
                  className="btn btn-tt-outline btn-sm"
                >
                  📮 View Destination Postcard
                </Link>}

                {!["PENDING","EXPIRED"].includes(booking.status)&&<ConfirmationDocumentButton reference={booking.bookingReference}/>}

                {booking.cancellable && (
                  <button
                    type="button"
                    className="btn btn-outline-danger btn-sm"
                    onClick={() => {
                      if (isGuest && cancelProof !== booking.bookingReference) setShowProof((open) => !open);
                      else setShowCancelModal(true);
                    }}
                    disabled={loading || cancelling}
                  >
                    Cancel This Booking
                  </button>
                )}
                {booking.status === 'CONFIRMED' && !booking.cancellable && (
                  <span className="text-muted small fst-italic">{booking.cancellationDeadline ? "The online cancellation deadline has passed." : "The saved room policy does not allow cancellation."}</span>
                )}
                {booking.status === 'CANCELLED' && (
                  <span className="text-muted small fst-italic">This reservation has been cancelled.</span>
                )}
              </div>
            </div>
          </div>
        )}

        {/* Cancel Confirmation Modal */}
        {showCancelModal && (
          <div
            ref={dialog}
            className="modal fade show d-block"
            tabIndex="-1"
            role="dialog"
            aria-modal="true"
            aria-labelledby="cancel-heading"
            onKeyDown={(event) => {
              if (event.key === 'Escape' && !cancelling) setShowCancelModal(false);
              if (event.key === 'Tab') {
                const controls = [...event.currentTarget.querySelectorAll('button:not(:disabled)')];
                const boundary = event.shiftKey ? controls[0] : controls.at(-1);
                if (document.activeElement === boundary) {
                  event.preventDefault();
                  (event.shiftKey ? controls.at(-1) : controls[0])?.focus();
                }
              }
            }}
            style={{ backgroundColor: 'rgba(15, 23, 42, 0.5)' }}
          >
            <div className="modal-dialog modal-dialog-centered">
              <div className="modal-content border-0 shadow-lg">
                <div className="modal-header bg-danger text-white">
                  <h5 className="modal-title h6 fw-bold" id="cancel-heading">Confirm Booking Cancellation</h5>
                  <button
                    type="button"
                    className="btn-close btn-close-white" aria-label="Close cancellation dialog"
                    onClick={() => setShowCancelModal(false)}
                    disabled={cancelling}
                  ></button>
                </div>
                <div className="modal-body p-4">
                  <p className="mb-2">
                    Are you sure you want to cancel your stay at <strong>{booking?.hotelName}</strong>?
                  </p>
                  <p className="text-muted small mb-3">
                    Dates: {formatDateDisplay(booking?.checkIn)} to {formatDateDisplay(booking?.checkOut)} ({booking?.nights} nights).
                  </p>
                  <p className="small">Paid: <strong>{formatCurrency(0)}</strong> · Cancellation fee: <strong>{formatCurrency(0)}</strong> · Refund: <strong>{formatCurrency(0)}</strong></p>
                  <div className="alert alert-warning py-2 px-3 small mb-0">
                    ⚠️ This action cannot be reversed. Your reservation will stop holding those nights.
                  </div>
                </div>
                <div className="modal-footer bg-light">
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    data-safe-action
                    onClick={() => setShowCancelModal(false)}
                    disabled={cancelling}
                  >
                    Keep Booking
                  </button>
                  <button
                    type="button"
                    className="btn btn-danger btn-sm"
                    onClick={handleCancelBooking}
                    disabled={cancelling}
                  >
                    {cancelling ? (
                      <>
                        <span className="spinner-border spinner-border-sm me-1" role="status" aria-hidden="true"></span>
                        Cancelling...
                      </>
                    ) : (
                      'Yes, Cancel Booking'
                    )}
                  </button>
                </div>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
