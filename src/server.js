import express from 'express';
import cookieParser from 'cookie-parser';
import multer from 'multer';
import path from 'node:path';
import fs from 'node:fs';
import crypto from 'node:crypto';
import QRCode from 'qrcode';
import { fileURLToPath } from 'node:url';
import {
  createUser,
  getUserById,
  getUserByLogin,
  getUserByMobile,
  getUserByEmail,
  updateUser,
  verifyPassword,
  publicUser,
  createSession,
  getSessionUser,
  deleteSession,
  createBooking,
  getBooking,
  getBookingByRef,
  listBookings,
  updateBooking,
  setBookingStatus,
  countBookingsForSlot,
  stats,
} from './db.js';
import {
  SLOTS,
  getSlot,
  todayISO,
  addDays,
  MIN_ADVANCE_DAYS,
  MAX_ADVANCE_DAYS,
  isValidVisitDate,
} from './slots.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const PUBLIC_DIR = path.join(ROOT, 'public');
// On Vercel the project filesystem is read-only — only /tmp is writable.
const UPLOADS_DIR = process.env.UPLOAD_DIR
  ? path.resolve(process.env.UPLOAD_DIR)
  : process.env.VERCEL
    ? '/tmp/sabarimala-uploads'
    : path.join(ROOT, 'uploads');
fs.mkdirSync(UPLOADS_DIR, { recursive: true });

const PORT = Number(process.env.PORT || 3000);
const COOKIE_NAME = 'sab_session';
const SESSION_DAYS = 30;
const MAX_PHOTO_BYTES = 5 * 1024 * 1024;

const app = express();
app.disable('x-powered-by');
app.set('trust proxy', 1);
app.use(express.json({ limit: '1mb' }));
app.use(express.urlencoded({ extended: false }));
app.use(cookieParser());

/* ----------------------------- uploads ---------------------------- */

const ALLOWED_MIME = {
  'image/jpeg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp',
};

const storage = multer.diskStorage({
  destination: (_req, _file, cb) => cb(null, UPLOADS_DIR),
  filename: (_req, file, cb) => {
    const ext = ALLOWED_MIME[file.mimetype] || 'jpg';
    const name = `${Date.now()}-${crypto.randomBytes(6).toString('hex')}.${ext}`;
    cb(null, name);
  },
});

const upload = multer({
  storage,
  limits: { fileSize: MAX_PHOTO_BYTES, files: 1 },
  fileFilter: (_req, file, cb) => {
    if (!ALLOWED_MIME[file.mimetype]) {
      return cb(new Error('Only JPG, PNG or WEBP photographs are allowed.'));
    }
    cb(null, true);
  },
});

function safePhotoPath(filename) {
  if (!filename) return null;
  const resolved = path.resolve(UPLOADS_DIR, filename);
  if (!resolved.startsWith(UPLOADS_DIR + path.sep)) return null;
  return resolved;
}

function deletePhoto(filename) {
  const p = safePhotoPath(filename);
  if (p) {
    fs.promises.unlink(p).catch(() => {});
  }
}

/* ------------------------------ helpers --------------------------- */

const MOBILE_RE = /^[6-9]\d{9}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

function bad(res, message, status = 400) {
  return res.status(status).json({ error: message });
}

function isNonEmptyString(v, max = 200) {
  return typeof v === 'string' && v.trim().length > 0 && v.trim().length <= max;
}

function parseAge(v) {
  const n = Number(v);
  return Number.isInteger(n) && n >= 1 && n <= 110 ? n : null;
}

/* ------------------------------- auth ----------------------------- */

function setSessionCookie(res, token, expires) {
  res.cookie(COOKIE_NAME, token, {
    httpOnly: true,
    sameSite: 'lax',
    // Vercel (and any production HTTPS host) must send Secure cookies.
    secure: Boolean(process.env.VERCEL) || process.env.NODE_ENV === 'production',
    expires,
    path: '/',
  });
}

function clearSessionCookie(res) {
  res.clearCookie(COOKIE_NAME, { path: '/' });
}

app.use((req, _res, next) => {
  const user = getSessionUser(req.cookies?.[COOKIE_NAME]);
  if (user) req.user = publicUser(user);
  next();
});

function requireAuth(req, res, next) {
  if (!req.user) return bad(res, 'Please sign in to continue.', 401);
  next();
}

app.post('/api/auth/register', (req, res) => {
  const { name, mobile, email, password } = req.body || {};
  if (!isNonEmptyString(name, 80)) return bad(res, 'Please enter your full name.');
  if (!MOBILE_RE.test(String(mobile || '').trim()))
    return bad(res, 'Enter a valid 10-digit Indian mobile number.');
  if (!EMAIL_RE.test(String(email || '').trim()))
    return bad(res, 'Enter a valid email address.');
  if (String(password || '').length < 6)
    return bad(res, 'Password must be at least 6 characters.');

  const m = String(mobile).trim();
  const e = String(email).trim().toLowerCase();
  if (getUserByMobile(m)) return bad(res, 'An account with this mobile number already exists.', 409);
  if (getUserByEmail(e)) return bad(res, 'An account with this email already exists.', 409);

  const user = createUser({ name, mobile: m, email: e, password });
  const { token, expires } = createSession(user.id, SESSION_DAYS);
  setSessionCookie(res, token, expires);
  res.status(201).json({ user: publicUser(user) });
});

app.post('/api/auth/login', (req, res) => {
  const { login, password } = req.body || {};
  if (!isNonEmptyString(login, 120)) return bad(res, 'Enter your mobile number or email.');
  const user = getUserByLogin(login);
  if (!user || !verifyPassword(user, password))
    return bad(res, 'Invalid credentials. Please try again.', 401);
  const { token, expires } = createSession(user.id, SESSION_DAYS);
  setSessionCookie(res, token, expires);
  res.json({ user: publicUser(user) });
});

app.post('/api/auth/logout', (req, res) => {
  deleteSession(req.cookies?.[COOKIE_NAME]);
  clearSessionCookie(res);
  res.json({ ok: true });
});

app.get('/api/me', (req, res) => {
  if (!req.user) return res.json({ user: null });
  res.json({ user: req.user });
});

/* ----------------------------- profile ---------------------------- */

app.put('/api/profile', requireAuth, upload.single('photo'), (req, res) => {
  const body = req.body || {};
  const fields = {};

  if (body.name !== undefined) {
    if (!isNonEmptyString(body.name, 80)) return bad(res, 'Please enter your full name.');
    fields.name = body.name.trim();
  }
  if (body.mobile !== undefined) {
    const m = String(body.mobile).trim();
    if (!MOBILE_RE.test(m)) return bad(res, 'Enter a valid 10-digit mobile number.');
    const existing = getUserByMobile(m);
    if (existing && existing.id !== req.user.id)
      return bad(res, 'This mobile number is already in use.', 409);
    fields.mobile = m;
  }
  if (body.email !== undefined) {
    const e = String(body.email).trim().toLowerCase();
    if (!EMAIL_RE.test(e)) return bad(res, 'Enter a valid email address.');
    const existing = getUserByEmail(e);
    if (existing && existing.id !== req.user.id)
      return bad(res, 'This email is already in use.', 409);
    fields.email = e;
  }
  if (body.gender !== undefined) {
    if (!['Male', 'Female', 'Other'].includes(body.gender))
      return bad(res, 'Select a valid gender.');
    fields.gender = body.gender;
  }
  if (body.age !== undefined && body.age !== '') {
    const age = parseAge(body.age);
    if (age === null) return bad(res, 'Enter a valid age between 1 and 110.');
    fields.age = age;
  }

  if (req.file) {
    if (req.user.photo_path) deletePhoto(req.user.photo_path);
    fields.photo_path = req.file.filename;
  }

  const user = updateUser(req.user.id, fields);
  res.json({ user: publicUser(user) });
});

app.get('/api/profile/photo', requireAuth, (req, res) => {
  if (!req.user.photo_path) return bad(res, 'No photograph uploaded.', 404);
  const p = safePhotoPath(req.user.photo_path);
  if (!p || !fs.existsSync(p)) return bad(res, 'Photograph not found.', 404);
  res.sendFile(p);
});

/* ------------------------------ slots ----------------------------- */

app.get('/api/config', (_req, res) => {
  const today = todayISO();
  res.json({
    slots: SLOTS,
    minDate: addDays(today, MIN_ADVANCE_DAYS),
    maxDate: addDays(today, MAX_ADVANCE_DAYS),
    today,
    season: 'Mandalam – Makaravilakku 2026 – 2027',
  });
});

app.get('/api/slots', (req, res) => {
  const date = String(req.query.date || '');
  if (!isValidVisitDate(date))
    return bad(res, 'Please choose a valid visit date.');
  const slots = SLOTS.map((s) => {
    const booked = countBookingsForSlot(date, s.id);
    const remaining = Math.max(0, s.capacity - booked);
    return { ...s, booked, remaining, available: remaining > 0 };
  });
  res.json({ date, slots });
});

/* ----------------------------- bookings --------------------------- */

function validateBookingPayload(body) {
  const errors = [];
  const data = {};
  if (!isNonEmptyString(body.pilgrim_name, 80)) errors.push('Pilgrim full name is required.');
  else data.pilgrim_name = body.pilgrim_name;

  if (!['Male', 'Female', 'Other'].includes(body.gender)) errors.push('Select a gender.');
  else data.gender = body.gender;

  const age = parseAge(body.age);
  if (age === null) errors.push('Enter a valid age between 1 and 110.');
  else data.age = age;

  const mobile = String(body.mobile || '').trim();
  if (!MOBILE_RE.test(mobile)) errors.push('Enter a valid 10-digit mobile number.');
  else data.mobile = mobile;

  const email = String(body.email || '').trim().toLowerCase();
  if (!EMAIL_RE.test(email)) errors.push('Enter a valid email address.');
  else data.email = email;

  if (!isValidVisitDate(String(body.visit_date || '')))
    errors.push('Select a valid date of visit.');
  else data.visit_date = body.visit_date;

  const slot = getSlot(body.slot_id);
  if (!slot) errors.push('Select a darshan time slot.');
  else data.slot_id = slot.id;

  return { errors, data };
}

app.post('/api/bookings', requireAuth, upload.single('photo'), (req, res) => {
  const { errors, data } = validateBookingPayload(req.body || {});
  if (!req.file) errors.push('Please upload the pilgrim photograph.');
  if (errors.length) {
    if (req.file) deletePhoto(req.file.filename);
    return bad(res, errors.join(' '));
  }

  const slot = getSlot(data.slot_id);
  const booked = countBookingsForSlot(data.visit_date, slot.id);
  if (booked >= slot.capacity) {
    deletePhoto(req.file.filename);
    return bad(res, 'This time slot is full. Please choose another slot.', 409);
  }

  const booking = createBooking({
    user_id: req.user.id,
    ...data,
    photo_path: req.file.filename,
  });
  res.status(201).json({ booking });
});

function ownsBooking(req, res, next) {
  const booking = getBooking(req.params.id);
  if (!booking) return bad(res, 'Booking not found.', 404);
  if (booking.user_id !== req.user.id) return bad(res, 'You do not have access to this booking.', 403);
  req.booking = booking;
  next();
}

app.get('/api/bookings', requireAuth, (req, res) => {
  const bookings = listBookings(req.user.id).map((b) => ({
    ...b,
    slot: getSlot(b.slot_id),
  }));
  res.json({ bookings });
});

app.get('/api/bookings/:id', requireAuth, ownsBooking, async (req, res) => {
  const booking = req.booking;
  const origin = `${req.protocol}://${req.get('host')}`;
  const verifyUrl = `${origin}/#/verify/${booking.booking_ref}`;
  let qr = null;
  try {
    qr = await QRCode.toDataURL(verifyUrl, {
      margin: 1,
      width: 240,
      color: { dark: '#111111', light: '#ffffff' },
      errorCorrectionLevel: 'M',
    });
  } catch {
    qr = null;
  }
  res.json({ booking: { ...booking, slot: getSlot(booking.slot_id) }, qr, verifyUrl });
});

app.put('/api/bookings/:id', requireAuth, ownsBooking, upload.single('photo'), (req, res) => {
  const booking = req.booking;
  if (booking.status === 'cancelled')
    return bad(res, 'A cancelled booking cannot be edited.', 409);

  const { errors, data } = validateBookingPayload(req.body || {});
  if (errors.length) {
    if (req.file) deletePhoto(req.file.filename);
    return bad(res, errors.join(' '));
  }

  const slot = getSlot(data.slot_id);
  const others = countBookingsForSlot(data.visit_date, slot.id);
  // count excludes cancelled, but includes this booking; allow if capacity not exceeded
  if (others >= slot.capacity && !(booking.visit_date === data.visit_date && booking.slot_id === slot.id)) {
    if (req.file) deletePhoto(req.file.filename);
    return bad(res, 'This time slot is full. Please choose another slot.', 409);
  }

  const fields = { ...data };
  if (req.file) {
    if (booking.photo_path) deletePhoto(booking.photo_path);
    fields.photo_path = req.file.filename;
  }
  const updated = updateBooking(booking.id, fields);
  res.json({ booking: { ...updated, slot: getSlot(updated.slot_id) } });
});

app.post('/api/bookings/:id/cancel', requireAuth, ownsBooking, (req, res) => {
  const booking = setBookingStatus(req.booking.id, 'cancelled');
  res.json({ booking: { ...booking, slot: getSlot(booking.slot_id) } });
});

app.get('/api/bookings/:id/photo', requireAuth, ownsBooking, (req, res) => {
  if (!req.booking.photo_path) return bad(res, 'No photograph on this booking.', 404);
  const p = safePhotoPath(req.booking.photo_path);
  if (!p || !fs.existsSync(p)) return bad(res, 'Photograph not found.', 404);
  res.sendFile(p);
});

/* ------------------------------ verify ---------------------------- */

app.get('/api/verify/:ref', (req, res) => {
  const booking = getBookingByRef(String(req.params.ref || '').trim().toUpperCase());
  if (!booking) return bad(res, 'Invalid booking reference.', 404);
  res.json({
    booking_ref: booking.booking_ref,
    pilgrim_name: booking.pilgrim_name,
    visit_date: booking.visit_date,
    slot: getSlot(booking.slot_id),
    status: booking.status,
    created_at: booking.created_at,
  });
});

app.get('/api/stats', (_req, res) => {
  res.json(stats());
});

/* ------------------------------ static ---------------------------- */

app.use(express.static(PUBLIC_DIR, { index: 'index.html', maxAge: '1h' }));

app.get('*', (req, res, next) => {
  if (req.path.startsWith('/api/')) return next();
  res.sendFile(path.join(PUBLIC_DIR, 'index.html'));
});

/* ------------------------------- errors --------------------------- */

app.use((err, _req, res, _next) => {
  if (err instanceof multer.MulterError) {
    if (err.code === 'LIMIT_FILE_SIZE')
      return bad(res, 'Photograph must be 5 MB or smaller.');
    return bad(res, err.message);
  }
  if (err && /photograph|JPG, PNG/.test(err.message || '')) return bad(res, err.message);
  console.error(err);
  res.status(500).json({ error: 'Something went wrong. Please try again.' });
});

export default app;

// Local / traditional hosting only. On Vercel the app is invoked as a
// serverless function (see api/index.js) and must not call listen().
if (!process.env.VERCEL) {
  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Sabarimala Online Booking running at http://0.0.0.0:${PORT}`);
  });
}
