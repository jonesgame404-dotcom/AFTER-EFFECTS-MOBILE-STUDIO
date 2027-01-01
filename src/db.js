import { DatabaseSync } from 'node:sqlite';
import path from 'node:path';
import fs from 'node:fs';
import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
// On Vercel the project filesystem is read-only — only /tmp is writable.
const DATA_DIR = process.env.DATA_DIR
  ? path.resolve(process.env.DATA_DIR)
  : process.env.VERCEL
    ? '/tmp/sabarimala-data'
    : path.resolve(__dirname, '..', 'data');
fs.mkdirSync(DATA_DIR, { recursive: true });

export const DB_PATH = path.join(DATA_DIR, 'sabarimala.db');

const db = new DatabaseSync(DB_PATH);
db.exec('PRAGMA journal_mode = WAL;');
db.exec('PRAGMA foreign_keys = ON;');

db.exec(`
CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  mobile TEXT NOT NULL UNIQUE,
  email TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  gender TEXT,
  age INTEGER,
  photo_path TEXT,
  created_at TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS sessions (
  token TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL,
  created_at TEXT NOT NULL DEFAULT (datetime('now')),
  expires_at TEXT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS bookings (
  id TEXT PRIMARY KEY,
  booking_ref TEXT NOT NULL UNIQUE,
  user_id INTEGER NOT NULL,
  pilgrim_name TEXT NOT NULL,
  gender TEXT NOT NULL,
  age INTEGER NOT NULL,
  mobile TEXT NOT NULL,
  email TEXT NOT NULL,
  photo_path TEXT,
  visit_date TEXT NOT NULL,
  slot_id TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'confirmed',
  created_at TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at TEXT NOT NULL DEFAULT (datetime('now')),
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_bookings_user ON bookings(user_id);
CREATE INDEX IF NOT EXISTS idx_bookings_date_slot ON bookings(visit_date, slot_id);
`);

/* ----------------------------- users ----------------------------- */

export function createUser({ name, mobile, email, password }) {
  const hash = bcrypt.hashSync(password, 10);
  const info = db
    .prepare(
      `INSERT INTO users (name, mobile, email, password_hash)
       VALUES (?, ?, ?, ?)`
    )
    .run(name.trim(), mobile.trim(), email.trim().toLowerCase(), hash);
  return getUserById(Number(info.lastInsertRowid));
}

export function getUserById(id) {
  return db.prepare('SELECT * FROM users WHERE id = ?').get(id) || null;
}

export function getUserByLogin(login) {
  const key = String(login || '').trim().toLowerCase();
  return (
    db.prepare('SELECT * FROM users WHERE mobile = ? OR email = ?').get(key, key) ||
    null
  );
}

export function getUserByMobile(mobile) {
  return (
    db.prepare('SELECT * FROM users WHERE mobile = ?').get(String(mobile).trim()) ||
    null
  );
}

export function getUserByEmail(email) {
  return (
    db
      .prepare('SELECT * FROM users WHERE email = ?')
      .get(String(email).trim().toLowerCase()) || null
  );
}

export function updateUser(id, fields) {
  const allowed = ['name', 'mobile', 'email', 'gender', 'age', 'photo_path'];
  const sets = [];
  const values = [];
  for (const key of allowed) {
    if (Object.prototype.hasOwnProperty.call(fields, key)) {
      sets.push(`${key} = ?`);
      values.push(fields[key]);
    }
  }
  if (!sets.length) return getUserById(id);
  sets.push(`updated_at = datetime('now')`);
  values.push(id);
  db.prepare(`UPDATE users SET ${sets.join(', ')} WHERE id = ?`).run(...values);
  return getUserById(id);
}

export function verifyPassword(user, password) {
  if (!user || !user.password_hash) return false;
  return bcrypt.compareSync(String(password || ''), user.password_hash);
}

export function publicUser(user) {
  if (!user) return null;
  const { password_hash, ...rest } = user;
  return rest;
}

/* ---------------------------- sessions --------------------------- */

export function createSession(userId, days = 30) {
  const token = crypto.randomBytes(32).toString('hex');
  const expires = new Date(Date.now() + days * 24 * 60 * 60 * 1000);
  db.prepare(
    `INSERT INTO sessions (token, user_id, expires_at) VALUES (?, ?, ?)`
  ).run(token, userId, expires.toISOString().replace('T', ' ').slice(0, 19));
  return { token, expires };
}

export function getSessionUser(token) {
  if (!token) return null;
  const row = db
    .prepare(
      `SELECT u.* FROM sessions s
       JOIN users u ON u.id = s.user_id
       WHERE s.token = ? AND s.expires_at > datetime('now')`
    )
    .get(token);
  return row || null;
}

export function deleteSession(token) {
  if (!token) return;
  db.prepare('DELETE FROM sessions WHERE token = ?').run(token);
}

/* ---------------------------- bookings --------------------------- */

export function createBooking(data) {
  const id = crypto.randomUUID();
  const ref = makeBookingRef();
  db.prepare(
    `INSERT INTO bookings
      (id, booking_ref, user_id, pilgrim_name, gender, age, mobile, email,
       photo_path, visit_date, slot_id, status)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'confirmed')`
  ).run(
    id,
    ref,
    data.user_id,
    data.pilgrim_name.trim(),
    data.gender,
    Number(data.age),
    data.mobile.trim(),
    data.email.trim().toLowerCase(),
    data.photo_path || null,
    data.visit_date,
    data.slot_id
  );
  return getBooking(id);
}

function makeBookingRef() {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let code = '';
  for (let i = 0; i < 6; i++) {
    code += alphabet[crypto.randomInt(0, alphabet.length)];
  }
  return `TDB-VQ-${code}`;
}

export function getBooking(id) {
  return db.prepare('SELECT * FROM bookings WHERE id = ?').get(id) || null;
}

export function getBookingByRef(ref) {
  return (
    db.prepare('SELECT * FROM bookings WHERE booking_ref = ?').get(ref) || null
  );
}

export function listBookings(userId) {
  return db
    .prepare(
      `SELECT * FROM bookings WHERE user_id = ? ORDER BY created_at DESC`
    )
    .all(userId);
}

export function updateBooking(id, fields) {
  const allowed = ['pilgrim_name', 'gender', 'age', 'mobile', 'email', 'visit_date', 'slot_id', 'photo_path'];
  const sets = [];
  const values = [];
  for (const key of allowed) {
    if (Object.prototype.hasOwnProperty.call(fields, key)) {
      sets.push(`${key} = ?`);
      values.push(fields[key]);
    }
  }
  if (!sets.length) return getBooking(id);
  sets.push(`updated_at = datetime('now')`);
  values.push(id);
  db.prepare(`UPDATE bookings SET ${sets.join(', ')} WHERE id = ?`).run(...values);
  return getBooking(id);
}

export function setBookingStatus(id, status) {
  db.prepare(
    `UPDATE bookings SET status = ?, updated_at = datetime('now') WHERE id = ?`
  ).run(status, id);
  return getBooking(id);
}

export function countBookingsForSlot(date, slotId, { includeCancelled = false } = {}) {
  if (includeCancelled) {
    return db
      .prepare(
        `SELECT COUNT(*) AS n FROM bookings WHERE visit_date = ? AND slot_id = ?`
      )
      .get(date, slotId).n;
  }
  return db
    .prepare(
      `SELECT COUNT(*) AS n FROM bookings
       WHERE visit_date = ? AND slot_id = ? AND status != 'cancelled'`
    )
    .get(date, slotId).n;
}

export function stats() {
  const users = db.prepare('SELECT COUNT(*) AS n FROM users').get().n;
  const bookings = db
    .prepare(`SELECT COUNT(*) AS n FROM bookings WHERE status != 'cancelled'`)
    .get().n;
  return { users, bookings };
}
