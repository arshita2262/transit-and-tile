export const statusLabel = (value) => ({
  PENDING: 'Awaiting test payment', EXPIRED: 'Hold ended', CONFIRMED: 'Confirmed', CANCELLED: 'Cancelled', CHECKED_IN: 'Checked in',
  CHECKED_OUT: 'Checked out', NO_SHOW: 'No-show',
})[value] || 'Status unavailable';

export const actionLabel = (value) => ({
  CHECK_IN: 'Check in', CHECK_OUT: 'Check out', NO_SHOW: 'Mark no-show', CANCEL: 'Cancel reservation',
})[value] || 'Review';
