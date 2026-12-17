/**
 * Date and currency utility functions.
 * Uses local calendar date string handling (YYYY-MM-DD).
 */

export function getTodayString(timeZone) {
  const now = new Date();
  if (timeZone) {
    const parts = new Intl.DateTimeFormat('en-IN', {
      timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
    }).formatToParts(now);
    const value = (key) => parts.find((part) => part.type === key)?.value;
    return `${value('year')}-${value('month')}-${value('day')}`;
  }
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function getDefaultCheckOutString(checkInDateStr) {
  const base = checkInDateStr ? new Date(checkInDateStr + 'T00:00:00') : new Date();
  base.setDate(base.getDate() + 2); // default 2 nights
  const year = base.getFullYear();
  const month = String(base.getMonth() + 1).padStart(2, '0');
  const day = String(base.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function calculateNights(checkIn, checkOut) {
  if (!checkIn || !checkOut) return 0;
  const inDate = new Date(checkIn + 'T00:00:00Z');
  const outDate = new Date(checkOut + 'T00:00:00Z');
  const diffTime = outDate.getTime() - inDate.getTime();
  const diffDays = Math.ceil(diffTime / (1000 * 60 * 60 * 24));
  return diffDays > 0 ? diffDays : 0;
}

export function formatDateDisplay(dateStr) {
  if (!dateStr) return '';
  const date = new Date(dateStr + 'T00:00:00');
  if (isNaN(date.getTime())) return dateStr;
  return date.toLocaleDateString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  });
}

const deadlineOptions = {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
  timeZoneName: 'short',
};

export function formatCancellationDeadline(timestamp, timeZone = 'Asia/Kolkata') {
  if (!timestamp) return '';
  const date = new Date(timestamp);
  return Number.isNaN(date.getTime()) ? '' : new Intl.DateTimeFormat('en-IN', {
    ...deadlineOptions, timeZone: timeZone || 'Asia/Kolkata',
  }).format(date);
}

export function formatCurrency(amount) {
  if (amount === undefined || amount === null) return '₹0.00';
  const num = typeof amount === 'number' ? amount : parseFloat(amount);
  if (isNaN(num)) return '₹0.00';
  return '₹' + num.toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
}
