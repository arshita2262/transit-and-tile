import VerifiedReviews from '../features/engagement/VerifiedReviews';
import SaveHotelButton from '../features/engagement/SaveHotelButton';
import useSavedFlags from '../features/engagement/useSavedFlags';
import { useSession } from '../features/account/SessionContext';
import PriceBreakdown from '../features/pricing/PriceBreakdown';
import { useState, useEffect } from 'react';
import { useParams, useSearchParams, useNavigate, Link } from 'react-router-dom';
import { getHotelDetails, getRoomOffers } from '../services/api';
import RoomComparison from '../features/booking/RoomComparison';
import CatalogPhoto from '../features/booking/CatalogPhoto';
import { getTodayString, getDefaultCheckOutString, formatCurrency, formatCancellationDeadline } from '../utils/dateUtils';

export default function HotelDetails() {
  const { hotelId } = useParams();
  const {actor}=useSession();
  const favorite=useSavedFlags(actor,hotelId&&/^\d+$/.test(hotelId)?[Number(hotelId)]:[]);
  const [searchParams, setSearchParams] = useSearchParams();
  const navigate = useNavigate();

  const [hotel, setHotel] = useState(null);
  const timeZone = hotel?.propertyInfo?.timeZone || 'Asia/Kolkata';
  const today = getTodayString(timeZone);
  const checkIn = searchParams.get('checkIn') ?? today;
  const checkOut = searchParams.get('checkOut') ?? getDefaultCheckOutString(checkIn || today);
  const guestsInput = searchParams.get('guests') ?? '1';
  const guests = Number(guestsInput);
  const selectedId = Number(searchParams.get('room'));

  const [activeImageIdx, setActiveImageIdx] = useState(0);
  const [comparison, setComparison] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [retried, setRetried] = useState(0);

  function update(criteria) {
    const params = new URLSearchParams(searchParams);
    Object.entries(criteria).forEach(([name, value]) => params.set(name, String(value)));
    setSearchParams(params, { replace: true });
  }

  // 1. Fetch hotel details
  useEffect(() => {
    let isMounted = true;
    async function fetchHotel() {
      try {
        setLoading(true);
        setError('');
        const data = await getHotelDetails(hotelId);
        if (isMounted) setHotel(data);
      } catch (err) {
        if (isMounted) setError(err.message || 'Hotel not found.');
      } finally {
        if (isMounted) setLoading(false);
      }
    }
    fetchHotel();
    return () => { isMounted = false; };
  }, [hotelId]);

  const dateError = !checkIn || !checkOut ? 'Choose both stay dates.'
    : checkIn < today ? 'Check-in cannot be in the past.'
        : checkOut <= checkIn ? 'Check-out must be after check-in.'
    : (Date.parse(checkOut)-Date.parse(checkIn))/86400000 > 366 ? 'Choose a stay of at most 366 nights.'
    : !Number.isInteger(guests) || guests < 1 || guests > 30 ? 'Choose between 1 and 30 guests.' : '';
  const criteriaKey = `${hotelId}|${checkIn}|${checkOut}|${guests}|${retried}`;
  useEffect(() => {
    if (dateError) return;
    const controller = new AbortController();
    getRoomOffers(hotelId, checkIn, checkOut, guests, controller.signal).then((data) => {
      setComparison({ key: criteriaKey, data, error: '' });
    }).catch((failure) => {
      if (!controller.signal.aborted) setComparison({ key: criteriaKey, data: null, error: failure.message });
    });
    return () => controller.abort();
  }, [hotelId, checkIn, checkOut, guests, dateError, criteriaKey]);

  const current = !dateError && comparison?.key === criteriaKey ? comparison : null;
  const rooms = current?.data?.rooms ?? [];
  const chosen = rooms.find((room) => room.id === selectedId)
    || rooms.find((room) => room.availability?.bookable) || rooms[0];
  const checked = chosen?.availability;
  const checkingAvailability = !dateError && !current;

  const handleProceedToBooking = () => {
    if (!hotel || !chosen || !checked?.bookable) return;
    navigate('/booking', {
      state: {
        bookingIntent: crypto.randomUUID(),
        hotelId: hotel.id, hotelName: hotel.name, hotelLocation: hotel.location,
        roomTypeId: chosen.id, roomName: chosen.name, pricePerNight: chosen.pricePerNight,
        cancellationPolicy: chosen.cancellationPolicy, cancellationPolicyVersion: chosen.cancellationPolicyVersion, partySize: guests, checkIn, checkOut,
        nights: checked.nights, estimatedTotal: checked.estimatedTotalPrice,
        cancellationDeadline: checked.cancellationDeadline, freeCancellation: checked.freeCancellation,
        propertyTimeZone: checked.timeZone,
      },
    });
  };

  if (loading) {
    return (
      <div className="container py-5 text-center">
        <div className="spinner-border text-primary" role="status">
          <span className="visually-hidden">Loading hotel details...</span>
        </div>
        <p className="text-muted mt-2">Loading hotel sanctuary details...</p>
      </div>
    );
  }

  if (error || !hotel) {
    return (
      <div className="container py-5 text-center">
        <div className="alert alert-warning py-4 mx-auto" style={{ maxWidth: '520px' }}>
          <h4>Hotel Not Found</h4>
          <p className="mb-3">{error || 'The requested hotel could not be found.'}</p>
          <Link to="/" className="btn btn-tt-primary btn-sm">
            ← Return to Home
          </Link>
        </div>
      </div>
    );
  }

  const images = hotel.imageUrls && hotel.imageUrls.length > 0
    ? hotel.imageUrls
    : [null];

  return (
    <div className="hotel-details-page py-4">
      <div className="container">
        {/* Breadcrumb Navigation */}
        <nav aria-label="breadcrumb" className="mb-3">
          <ol className="breadcrumb small">
            <li className="breadcrumb-item"><Link to="/">Home</Link></li>
            <li className="breadcrumb-item"><Link to={`/search?location=${encodeURIComponent(hotel.location.split(',')[0])}`}>Search</Link></li>
            <li className="breadcrumb-item active" aria-current="page">{hotel.name}</li>
          </ol>
        </nav>

        {/* Title Header */}
        <div className="d-flex flex-wrap justify-content-between align-items-start gap-3 mb-4">
          <div>
            <h1 className="h2 fw-bold mb-1">{hotel.name}</h1>
            <p className="text-muted mb-0">📍 {hotel.location}</p>
          </div>
          <div className="d-flex align-items-center gap-2">
            <SaveHotelButton user={actor} id={hotel.id} hotelName={hotel.name} saved={favorite.flags?.has(hotel.id)} onChange={favorite.update} />
            {favorite.error&&<p className="small text-muted">{favorite.error}</p>}
          </div>
        </div>

        {/* Image Gallery / Carousel */}
        <div className="row g-2 mb-4">
          <div className="col-lg-8">
            <div className="position-relative rounded overflow-hidden shadow-sm" style={{ height: 'clamp(200px, 45vw, 420px)', background: '#eaf6f4' }}>
              <CatalogPhoto key={images[activeImageIdx] ?? 'placeholder'}
                src={images[activeImageIdx]}
                alt={`${hotel.name} view ${activeImageIdx + 1}`}
                className="w-100 h-100 object-fit-cover"
              />
              {images.length > 1 && <div className="position-absolute bottom-0 start-0 m-3 px-3 py-1 bg-dark bg-opacity-75 text-white rounded-pill small">
                View {activeImageIdx + 1} of {images.length}
              </div>}
            </div>
          </div>
          <div className="col-lg-4 d-flex flex-lg-column gap-2 overflow-auto" style={{ maxHeight: '420px' }}>
            {images.map((img, idx) => (
              <button
                key={idx}
                type="button"
                className={`tt-gallery-thumb p-0 rounded overflow-hidden flex-shrink-0 ${activeImageIdx === idx ? 'border-primary shadow' : 'opacity-75'}`}
                style={{
                  cursor: 'pointer',
                  border: activeImageIdx === idx ? '3px solid #0284c7' : '1px solid #e2e8f0',
                }}
                aria-label={`Show property image ${idx + 1}`}
                aria-pressed={activeImageIdx === idx}
                onClick={() => setActiveImageIdx(idx)}
              >
                <CatalogPhoto src={img} alt="" showFallbackLabel={false} loading="lazy"
                  className="w-100 h-100 object-fit-cover" />
              </button>
            ))}
          </div>
        </div>

        <section className="card border p-3 p-md-4 mb-4" aria-labelledby="dates-and-guests">
          <h2 className="h5 fw-bold mb-2" id="dates-and-guests">Choose dates and guests</h2>
          <p className="small text-muted mb-2">Dates and free-cancellation deadlines use hotel time ({timeZone}).</p>
          <div className="row g-3">
              <div className="col-12 col-sm-4 mb-2">
                <label htmlFor="detailCheckIn" className="form-label small fw-bold text-muted">Check-in</label>
                <input
                  id="detailCheckIn"
                  type="date"
                  className="form-control tt-search-input"
                  min={today}
                  value={checkIn}
                  onChange={(e) => {
                    const date = e.target.value;
                    update({ checkIn: date, ...(date && checkOut <= date ? { checkOut: getDefaultCheckOutString(date) } : {}) });
                  }}
                />
              </div>

              <div className="col-12 col-sm-4 mb-2">
                <label htmlFor="detailCheckOut" className="form-label small fw-bold text-muted">Check-out</label>
                <input
                  id="detailCheckOut"
                  type="date"
                  className="form-control tt-search-input"
                  min={checkIn}
                  value={checkOut}
                  onChange={(e) => update({ checkOut: e.target.value })}
                />
              </div>

              <div className="col-12 col-sm-4 mb-2">
                <label className="form-label small fw-bold text-muted" htmlFor="stayGuests">Guests in one room</label>
                <input id="stayGuests" className="form-control" value={guestsInput} type="number" inputMode="numeric"
                  min="1" max="30" step="1" onChange={(e) => update({ guests: e.target.value })} />
              </div>
          </div>
              {dateError && <div className="alert alert-danger py-2 small" role="alert">{dateError}</div>}
        </section>

        {/* Main Content Layout: Left Details & Right Booking Card */}
        <div className="row g-4">
          <div className="col-lg-8">
            {/* Description */}
            <div className="card p-4 border bg-white rounded shadow-sm mb-4">
              <h4 className="fw-bold h5 mb-3">About this sanctuary</h4>
              <p className="text-muted leading-relaxed mb-2">{hotel.description}</p>
              {hotel.propertyInfo && <p className="small mb-0">
                {[hotel.propertyInfo.propertyType, hotel.propertyInfo.city, hotel.propertyInfo.region, hotel.propertyInfo.address,
                  hotel.propertyInfo.stars ? `${hotel.propertyInfo.stars}-star classification` : null].filter(Boolean).join(' · ')}
              </p>}
            </div>

            {dateError ? <p className="text-muted mb-4">Choose valid dates and a guest count to compare rooms.</p>
              : checkingAvailability ? <p className="text-muted mb-4" role="status">Checking room categories…</p>
              : current?.error ? <div className="alert alert-warning" role="status">Couldn’t check availability.
                <button type="button" className="btn btn-link btn-sm" onClick={() => setRetried((n) => n + 1)}>Retry availability</button>
              </div> : <RoomComparison rooms={rooms} chosen={chosen} onSelect={(id) => update({ room: id })}
                onReserve={handleProceedToBooking} />}

            {/* Amenities List */}
            {hotel.amenities && hotel.amenities.length > 0 && (
              <div className="card p-4 border bg-white rounded shadow-sm mb-4">
                <h4 className="fw-bold h5 mb-3">Sanctuary Amenities</h4>
                <div className="row g-3">
                  {hotel.amenities.map((amenity, idx) => (
                    <div key={idx} className="col-md-6 d-flex align-items-center gap-2">
                      <span className="text-primary fw-bold">✓</span>
                      <span className="text-dark small">{amenity}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}

            <VerifiedReviews key={hotel.id} hotelId={hotel.id}/>

            {/* Hotel Policies */}
            <div className="card p-4 border bg-white rounded shadow-sm mb-4">
              <h4 className="fw-bold h5 mb-3">Stay Policies</h4>
              <div className="row g-3 mb-3">
                <div className="col-6">
                  <span className="text-muted small d-block">Check-in Time</span>
                  <span className="fw-semibold text-dark">{hotel.checkInTime || '14:00:00'}</span>
                </div>
                <div className="col-6">
                  <span className="text-muted small d-block">Check-out Time</span>
                  <span className="fw-semibold text-dark">{hotel.checkOutTime || '11:00:00'}</span>
                </div>
              </div>
              <div>
                <span className="text-muted small d-block mb-1">Cancellation Policy</span>
                <div className="p-3 bg-light rounded text-dark small border">
                  {chosen?.cancellationPolicy || 'Choose stay dates and a room category to see its cancellation policy.'}
                </div>
              </div>
            </div>
          </div>

          {/* Right Sticky Booking Calculator Card */}
          <div className="col-lg-4">
            <div className="card border p-4 bg-white rounded shadow-sm sticky-top" style={{ top: '80px' }}>
              <h2 className="h5 fw-bold mb-3">Your stay</h2>
              {chosen && checked && <div className="bg-light p-3 rounded mb-3 border" aria-live="polite">
                <strong>{chosen.name}</strong>
                <div className="d-flex justify-content-between gap-2 small mt-2">
                  <span>One room for {checked.nights} {checked.nights === 1 ? "night" : "nights"}</span>
                  <strong>{checked.priceUnavailable ? "Price unavailable" : formatCurrency(checked.estimatedTotalPrice)}</strong>
                </div>
                <div className="small text-muted mt-1">Estimated total. No payment collected.</div>
                <details className="small mt-2" hidden={checked.priceUnavailable}><summary>See estimated nightly pricing</summary>
                  <PriceBreakdown price={checked.priceBreakdown} title="Estimated price breakdown" />
                </details>
                <div className="small mt-2">{checked.freeCancellation
                  ? `Free cancellation through ${formatCancellationDeadline(checked.cancellationDeadline, checked.timeZone)}.`
                  : checked.cancellationDeadline ? 'Online free cancellation is no longer available for these dates.' : chosen.cancellationPolicy}</div>
              </div>}
              <button type="button" className="btn btn-tt-primary w-100 py-2 fs-6" disabled={!checked?.bookable}
                onClick={handleProceedToBooking}>
                {checkingAvailability ? 'Checking room categories…' : checked?.bookable ? 'Reserve Stay →'
                  : chosen && !chosen.partyFits ? 'Choose a room that fits' : checked?.priceUnavailable ? 'Price unavailable' : chosen ? 'Selected room unavailable' : 'Choose dates to reserve'}
              </button>

              <div className="text-center mt-3">
                <small className="text-muted">
                  Demo reservation &bull; No payment collected
                </small>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
