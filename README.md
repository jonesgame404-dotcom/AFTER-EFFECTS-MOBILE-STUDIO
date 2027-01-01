# Sabarimala Online Booking

A professional, mobile-first **Virtual-Q booking portal for Sabarimala pilgrimage**,
inspired by the Travancore Devaswom Board Virtual-Q booking coupon.

- Clean white background with black text and borders
- English temple & board emblems in the header (replace with official assets when authorised)
- Website title: **Sabarimala Online Booking**
- Optimised for Android phones (bottom navigation, touch-friendly controls, safe-area insets)
- Smooth animations, toasts, bottom-sheet confirmations and printable QR coupons

## Features

### Accounts
- Registration with full name, 10-digit mobile number, email and password
- Sign in with mobile number **or** email
- Secure password hashing (bcrypt) and 30-day `httpOnly` cookie sessions

### Dashboard & profile
- Booking history with total / active / upcoming counts
- Edit personal profile and pilgrim information (name, age, gender, mobile, email, photograph)

### Virtual-Q booking
- Pilgrim full name, gender, age, mobile number, email
- Pilgrim photograph upload (JPG / PNG / WEBP, up to 5 MB, with preview)
- Date-of-visit picker (tomorrow → +60 days) with live slot availability
- 10 daily darshan slots (04:00 AM – 11:30 PM) with capacity enforcement
- QR booking coupon (`TDB-VQ-XXXXXX`) that can be printed / saved
- Public coupon verification page (including via the QR code link)
- Edit or cancel a booking (slots are released on cancellation)

## Running locally

Requires Node.js 18+ (uses the built-in `node:sqlite` module).

```bash
npm install
npm start
```

Then open <http://localhost:3000>.

Data is stored in a local SQLite database at `data/sabarimala.db` and
photographs under `uploads/` — no external database setup is needed.

## Project structure

```
public/            Front-end (HTML shell, CSS, vanilla JS SPA)
  assets/          Temple & board emblems, favicon
  css/styles.css
  js/app.js
src/
  server.js        Express API (auth, profile, bookings, slots, verify)
  db.js            SQLite data layer
  slots.js         Virtual-Q slot definitions and booking window
data/              SQLite database (created at runtime, git-ignored)
uploads/           Pilgrim photographs (git-ignored)
```

## API summary

| Method | Route | Description |
|---|---|---|
| POST | `/api/auth/register` | Create account |
| POST | `/api/auth/login` | Sign in (mobile or email) |
| POST | `/api/auth/logout` | Sign out |
| GET | `/api/me` | Current user |
| PUT | `/api/profile` | Update profile (multipart) |
| GET | `/api/profile/photo` | Current user's photograph |
| GET | `/api/config` | Season, booking window, slot list |
| GET | `/api/slots?date=YYYY-MM-DD` | Availability for a date |
| POST | `/api/bookings` | Create booking (multipart with photo) |
| GET | `/api/bookings` | My bookings |
| GET | `/api/bookings/:id` | Booking detail + QR code |
| PUT | `/api/bookings/:id` | Edit booking (multipart) |
| POST | `/api/bookings/:id/cancel` | Cancel booking |
| GET | `/api/bookings/:id/photo` | Pilgrim photograph |
| GET | `/api/verify/:ref` | Public coupon verification |
| GET | `/api/stats` | Portal statistics |

## Notes

This is a demonstration portal built for evaluation purposes and is **not** an
official Travancore Devaswom Board service. Replace the emblem SVGs with
officially authorised assets, and plug in a production database, SMS/email
notifications and payment (if required) before any public launch.
