/**
 * Transit & Tile — Central API service
 *
 * All backend communication goes through this module.
 * During development, the Vite proxy forwards /api/* to http://localhost:8081.
 */

const API_BASE = '/api';

/**
 * Shared fetch helper.
 * - Sets Content-Type to application/json for POST/PATCH.
 * - Throws an error carrying parsed JSON error body when server returns non-2xx,
 *   so callers can read status, code, message, and fieldErrors.
 */
async function apiFetch(path, options = {}) {
  const url = `${API_BASE}${path}`;
  const headers = { ...(options.body instanceof FormData ? {} : { 'Content-Type': 'application/json' }), ...options.headers };

  const response = await fetch(url, { ...options, headers });

  if (!response.ok) {
    let errorBody;
    try {
      errorBody = await response.json();
    } catch {
      errorBody = { message: `HTTP error ${response.status}` };
    }
    const error = new Error(errorBody.message || `HTTP error ${response.status}`);
    error.status = response.status;
    error.body = errorBody;
    error.code = errorBody.code || 'UNKNOWN_ERROR';
    error.fieldErrors = errorBody.fieldErrors || [];
    throw error;
  }

  if (response.status === 204) return null;
  return options.headers?.Accept === 'application/pdf' ? response.blob() : response.json();
}

/**
 * Get hotels with optional destination filter.
 * @param {string} [location] - Destination search term
 * @param {string} [checkIn] - Check-in date (YYYY-MM-DD)
 * @param {string} [checkOut] - Check-out date (YYYY-MM-DD)
 */
export async function getHotels(location, checkIn, checkOut) {
  const params = new URLSearchParams();
  if (location && location.trim()) params.append('location', location.trim());
  if (checkIn) params.append('checkIn', checkIn);
  if (checkOut) params.append('checkOut', checkOut);

  const query = params.toString();
  return apiFetch(query ? `/hotels?${query}` : '/hotels');
}

/**
 * Get hotel details by ID including room category, amenities, policies, and photos.
 * @param {number|string} hotelId
 */
export async function getHotelDetails(hotelId) {
  return apiFetch(`/hotels/${hotelId}`);
}

/**
 * Recalculate room availability for selected dates.
 * @param {number|string} hotelId
 * @param {string} checkIn - YYYY-MM-DD
 * @param {string} checkOut - YYYY-MM-DD
 */
export async function checkAvailability(hotelId, checkIn, checkOut) {
  return apiFetch(`/hotels/${hotelId}/availability?checkIn=${encodeURIComponent(checkIn)}&checkOut=${encodeURIComponent(checkOut)}`);
}

export function getRoomOffers(hotelId, checkIn, checkOut, guests = 1, signal) {
  const dates = new URLSearchParams({ guests: String(guests) });
  if (checkIn && checkOut) {
    dates.set('checkIn', checkIn);
    dates.set('checkOut', checkOut);
  }
  return apiFetch(`/v1/hotels/${encodeURIComponent(hotelId)}/rooms?${dates}`, { signal, cache: 'no-store' });
}

let csrf;
let sessionRequest;
let sessionGeneration = 0;
function resetSessionCache() {
  ++sessionGeneration;
  csrf = undefined;
  sessionRequest = null;
}

export function bootstrapSession() {
  if (!sessionRequest) {
    const generation = sessionGeneration;
    const pending = apiFetch('/v1/session', { cache: 'no-store' })
      .then((session) => {
        if (generation !== sessionGeneration) throw new Error('Session changed.');
        csrf = session.csrfToken;
        return session;
      }).finally(() => { if (sessionRequest === pending) sessionRequest = null; });
    sessionRequest = pending;
  }
  return sessionRequest;
}

async function change(path, method, data, headers = {}) {
  if (!csrf) {
    window.dispatchEvent(new Event('transit-session-check'));
    throw new Error('Checking your session. Review the details and try again.');
  }
  try {
    return await apiFetch('/v1' + path, {
      method, headers: { ...headers, 'X-CSRF-TOKEN': csrf },
      body: data === undefined || data instanceof FormData ? data : JSON.stringify(data),
    });
  } catch (error) {
    if (error.status === 403 || error.status === 401) {
      csrf = undefined;
      window.dispatchEvent(new Event('transit-session-check'));
    }
    throw error;
  }
}

export const registerAccount = (data) => change('/auth/register', 'POST', data);
export async function loginAccount(data) {
  const result = await change('/auth/login', 'POST', data);
  resetSessionCache();
  return result;
}
export async function logoutAccount() {
  await change('/auth/logout', 'POST');
  resetSessionCache();
}
export const updateProfile = (values) => change('/me', 'PATCH', values);
export const getMyBookings = (bucket, page) => apiFetch('/v1/me/bookings?' + new URLSearchParams({ bucket, page }), { cache: 'no-store' });
export const quoteStay = (data) => change('/quotes', 'POST', data);
export const createBooking = (data, key) => change('/bookings', 'POST', data, { 'Idempotency-Key': key });
export const getBooking = (reference) => apiFetch('/v1/bookings/' + encodeURIComponent(reference), { cache: 'no-store' });
export const issueChallenge = (data) => change('/guest/challenges', 'POST', data);
export const proveChallenge = (challengeId, code) => change('/guest/verify', 'POST', { challengeId, code });
export const cancelBooking = (reference, version, key) => change('/bookings/' + encodeURIComponent(reference) + '/cancel', 'POST', { version, acceptedFee: 0 }, { 'Idempotency-Key': key });

export const adminRead = (path, signal) => apiFetch('/v1/admin' + path, { cache: 'no-store', signal });
export const adminChange = (path, method, data, extraHeaders) => change('/admin' + path, method, data, extraHeaders);

export const findHotels = (query,signal) => apiFetch('/v1/hotel-search?' + query,{signal,cache:'no-store'});
export const getSavedHotels = (page,signal) => apiFetch('/v1/me/favorites?' + new URLSearchParams({page}),{signal,cache:'no-store'});
export const getSavedFlags = (ids,signal) => apiFetch('/v1/me/favorites/status?' + new URLSearchParams(ids.map(id=>['hotelId',id])),{signal,cache:'no-store'});
export const setSavedHotel = (id,saved) => change('/me/favorites/'+encodeURIComponent(id),saved?'PUT':'DELETE');
export const getVerifiedReviews = (hotel,page,signal) => apiFetch('/v1/hotels/'+encodeURIComponent(hotel)+'/reviews?'+new URLSearchParams({page}),{signal,cache:'no-store'});
const myReview = (reference) => '/me/bookings/'+encodeURIComponent(reference)+'/review';
export const getMyReview = (reference,signal) => apiFetch('/v1'+myReview(reference),{signal,cache:'no-store'});
export const changeMyReview = (reference,draft) => change(myReview(reference),'PUT',draft);
export const withdrawMyReview = (reference,version) => change(myReview(reference)+'/withdraw','POST',{version});

export const getInbox = (page,signal) => apiFetch('/v1/me/notifications?' + new URLSearchParams({page}),{signal,cache:'no-store'});
export const markNoticeRead = (id) => change('/me/notifications/'+encodeURIComponent(id)+'/read','POST');
export const downloadConfirmation = (reference) => apiFetch('/v1/bookings/'+encodeURIComponent(reference)+'/confirmation-document',
  {cache:'no-store',headers:{Accept:'application/pdf'}});

const sandboxCheckout=(reference)=>'/bookings/'+encodeURIComponent(reference)+'/sandbox-payment';
const sandboxInvoice=(reference)=>'/v1/bookings/'+encodeURIComponent(reference)+'/sandbox-invoice';
export const getSandboxMode=(signal)=>apiFetch('/v1/sandbox-payments/mode',{signal,cache:'no-store'});
export const getSandboxCheckout=(reference,signal)=>apiFetch('/v1'+sandboxCheckout(reference),{signal,cache:'no-store'});
export const sandboxAction=(reference,action,body)=>change(sandboxCheckout(reference)+'/'+action,'POST',body);
export const getSandboxInvoice=(reference)=>apiFetch(sandboxInvoice(reference),{cache:'no-store'});
export const downloadSandboxInvoice=(reference)=>apiFetch(sandboxInvoice(reference)+'?pdf=true',
  {cache:'no-store',headers:{Accept:'application/pdf'}});

export { apiFetch };
