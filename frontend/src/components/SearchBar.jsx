import { useId, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { getTodayString, getDefaultCheckOutString } from '../utils/dateUtils';

export default function SearchBar({
  initialLocation = '',
  initialCheckIn = '',
  initialCheckOut = '',
  compact = false,
  allowUndated = false,
  onSearch = null,
}) {
  const navigate = useNavigate();
  const today = getTodayString();
  const inputId=useId();

  const [location, setLocation] = useState(initialLocation);
  const [checkIn, setCheckIn] = useState(initialCheckIn || (allowUndated ? '' : today));
  const [checkOut, setCheckOut] = useState(initialCheckOut || (allowUndated && !initialCheckIn ? '' : getDefaultCheckOutString(initialCheckIn || today)));
  const [error, setError] = useState('');

  // Adjust checkOut automatically if checkIn moves past checkOut
  const handleCheckInChange = (e) => {
    const newCheckIn = e.target.value;
    setCheckIn(newCheckIn);
    setError('');
    if (newCheckIn && checkOut <= newCheckIn) {
      setCheckOut(getDefaultCheckOutString(newCheckIn));
    }
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    setError('');

    if ((!checkIn || !checkOut) && !(allowUndated && !checkIn && !checkOut)) {
      setError('Choose both dates, or browse without dates.');
      return;
    }
    if (checkIn && checkIn < today) {
      setError('Check-in date cannot be in the past.');
      return;
    }
    if (checkIn && checkOut <= checkIn) {
      setError('Check-out date must be strictly after check-in date.');
      return;
    }

    if (onSearch) {
      onSearch({ location: location.trim(), checkIn, checkOut });
    } else {
      const params = new URLSearchParams();
      if (location.trim()) params.append('location', location.trim());
      params.append('checkIn', checkIn);
      params.append('checkOut', checkOut);
      navigate(`/search?${params.toString()}`);
    }
  };

  return (
    <div className={`tt-search-container ${compact ? 'py-3' : 'py-4'}`}>
      <form onSubmit={handleSubmit}>
        <div className="row g-2 align-items-end">
          <div className={compact ? 'col-md-4' : 'col-md-4'}>
            <label className="form-label small fw-bold text-muted mb-1" htmlFor={inputId+'-location'}>
              Destination / Hotel
            </label>
            <div className="input-group">
              <span className="input-group-text bg-white border-end-0">📍</span>
              <input
                id={inputId+'-location'}
                type="text"
                className="form-control tt-search-input border-start-0"
                placeholder="Where to? (e.g. Goa, Jaipur)"
                value={location}
                onChange={(e) => {
                  setLocation(e.target.value);
                  setError('');
                }}
              />
            </div>
          </div>

          <div className={compact ? 'col-md-3 col-6' : 'col-md-3 col-6'}>
            <label className="form-label small fw-bold text-muted mb-1" htmlFor={inputId+'-in'}>
              Check-in Date
            </label>
            <input
              id={inputId+'-in'}
              type="date"
              className="form-control tt-search-input"
              min={today}
              value={checkIn}
              onChange={handleCheckInChange}
              required={!allowUndated}
            />
          </div>

          <div className={compact ? 'col-md-3 col-6' : 'col-md-3 col-6'}>
            <label className="form-label small fw-bold text-muted mb-1" htmlFor={inputId+'-out'}>
              Check-out Date
            </label>
            <input
              id={inputId+'-out'}
              type="date"
              className="form-control tt-search-input"
              min={checkIn}
              value={checkOut}
              onChange={(e) => {
                setCheckOut(e.target.value);
                setError('');
              }}
              required={!allowUndated}
            />
          </div>

          <div className={compact ? 'col-md-2' : 'col-md-2'}>
            <button type="submit" className="btn btn-tt-primary w-100">
              {compact ? 'Search' : 'Find Stays'}
            </button>
          </div>
        </div>

        {error && (
          <div className="alert alert-danger py-2 px-3 mt-2 mb-0 small" role="alert">
            {error}
          </div>
        )}
      </form>
    </div>
  );
}
