// Virtual-Q time slots for the Sabarimala pilgrimage.
// Each slot has a fixed darshan capacity; availability is computed from bookings.

export const SLOTS = [
  { id: 's1', label: '04:00 AM – 06:00 AM', short: '04:00 AM', capacity: 60 },
  { id: 's2', label: '06:00 AM – 08:00 AM', short: '06:00 AM', capacity: 80 },
  { id: 's3', label: '08:00 AM – 10:00 AM', short: '08:00 AM', capacity: 100 },
  { id: 's4', label: '10:00 AM – 12:00 PM', short: '10:00 AM', capacity: 100 },
  { id: 's5', label: '12:00 PM – 02:00 PM', short: '12:00 PM', capacity: 80 },
  { id: 's6', label: '02:00 PM – 04:00 PM', short: '02:00 PM', capacity: 100 },
  { id: 's7', label: '04:00 PM – 06:00 PM', short: '04:00 PM', capacity: 80 },
  { id: 's8', label: '06:00 PM – 08:00 PM', short: '06:00 PM', capacity: 60 },
  { id: 's9', label: '08:00 PM – 10:00 PM', short: '08:00 PM', capacity: 40 },
  { id: 's10', label: '10:00 PM – 11:30 PM', short: '10:00 PM', capacity: 30 },
];

export function getSlot(id) {
  return SLOTS.find((s) => s.id === id) || null;
}

export function todayISO() {
  return toISO(new Date());
}

export function toISO(d) {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

export function addDays(iso, n) {
  const d = new Date(iso + 'T00:00:00');
  d.setDate(d.getDate() + n);
  return toISO(d);
}

// Booking window: opens tomorrow, closes 60 days ahead.
export const MIN_ADVANCE_DAYS = 1;
export const MAX_ADVANCE_DAYS = 60;

export function isValidVisitDate(iso) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) return false;
  const today = todayISO();
  return iso >= addDays(today, MIN_ADVANCE_DAYS) && iso <= addDays(today, MAX_ADVANCE_DAYS);
}

export function formatDate(iso) {
  if (!iso) return '';
  const d = new Date(iso + 'T00:00:00');
  return d.toLocaleDateString('en-IN', {
    weekday: 'short',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  });
}

export function formatDateTime(iso) {
  if (!iso) return '';
  const d = new Date(iso.replace(' ', 'T'));
  return d.toLocaleString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}
