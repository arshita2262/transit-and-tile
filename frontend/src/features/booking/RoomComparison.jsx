import { formatCancellationDeadline, formatCurrency } from '../../utils/dateUtils';
import CatalogPhoto from './CatalogPhoto';

export default function RoomComparison({ rooms, chosen, onSelect, onReserve }) {
  if (!rooms.length) return <div className="alert alert-light border mb-4" role="status">
    No room categories are offered for this property.
  </div>;

  return <fieldset className="mb-4">
    <legend className="fw-bold h5">Compare room categories</legend>
    <div className="small text-muted mb-3">Choose one room. Prices and remaining rooms are shown separately for each category.</div>
    <div className="d-grid gap-3">
      {rooms.map((room) => {
        const offer = room.availability;
        const selected = chosen?.id === room.id;
        return <article key={room.id} className={`card bg-white shadow-sm ${selected ? 'border-primary' : ''}`}>
          <div className="card-body">
            <div className="d-flex flex-wrap justify-content-between gap-2">
              <div className="form-check">
                <input type="radio" name="room-category" className="form-check-input"
                  id={`category-${room.id}`} checked={selected} onChange={() => onSelect(room.id)} />
                <label className="form-check-label fw-bold" htmlFor={`category-${room.id}`}>{room.name}</label>
                <p className="small text-muted mb-1">Fits up to {room.capacity} {room.capacity === 1 ? 'guest' : 'guests'}
                  {room.bedConfiguration && ` · ${room.bedConfiguration}`}{room.areaM2 && ` · ${room.areaM2} m²`}</p>
              </div>
              <div className="text-lg-end">
                <strong>{formatCurrency(room.pricePerNight)}</strong><span className="small text-muted"> / night</span>
                {offer && <div className="small">{formatCurrency(offer.estimatedTotalPrice)} for {offer.nights} {offer.nights === 1 ? 'night' : 'nights'}</div>}
              </div>
            </div>
            <p className="small text-muted mt-2 mb-2">{room.description}</p>
            {room.photos?.length > 0 && <div className="row g-2 my-2">
              {room.photos.map((photo, index) => <div className="col-6 col-sm-4" key={`${photo.url}-${index}`}>
                <CatalogPhoto src={photo.url} alt={photo.alt} loading="lazy" className="w-100 rounded" />
              </div>)}
            </div>}
            {room.amenities?.length > 0 && <ul className="list-inline mb-2">
              {room.amenities.map((amenity) => <li className="list-inline-item badge text-bg-light border" key={amenity}>{amenity}</li>)}
            </ul>}
            {offer && <div className="small" aria-live="polite">
              {!room.partyFits ? <span className="text-danger fw-semibold">Too small for this party</span>
                : offer.bookable ? <span className="text-success fw-semibold">{offer.availableRooms} {offer.availableRooms === 1 ? 'room' : 'rooms'} available</span>
                : <span className="text-danger fw-semibold">Sold out for these dates</span>}
              <span className="d-block text-muted">{offer.freeCancellation
                ? `Free cancellation through ${formatCancellationDeadline(offer.cancellationDeadline, offer.timeZone)}.`
                : 'The online free-cancellation deadline has passed for these dates.'}</span>
            </div>}
          </div>
        </article>;
      })}
    </div>
    {chosen?.availability?.bookable && <button type="button" className="btn btn-tt-outline w-100 mt-3 d-lg-none" onClick={onReserve}>
      Continue with {chosen.name}
    </button>}
  </fieldset>;
}
