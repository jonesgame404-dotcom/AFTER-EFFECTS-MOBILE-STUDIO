/* ============================================================
   Sabarimala Online Booking — front-end application
   ============================================================ */

const view = document.getElementById('view');
const header = document.getElementById('siteHeader');
const headerActions = document.getElementById('headerActions');
const bottomNav = document.getElementById('bottomNav');
const mobileMenu = document.getElementById('mobileMenu');
const navToggle = document.getElementById('navToggle');
const toastRoot = document.getElementById('toastRoot');
const modalRoot = document.getElementById('modalRoot');

const state = {
  user: null,
  config: null,
  loaded: false,
};

/* ------------------------------ utilities ----------------------- */

class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.status = status;
  }
}

async function api(path, opts = {}) {
  const isForm = opts.body instanceof FormData;
  const res = await fetch(path, {
    method: opts.method || 'GET',
    headers: isForm
      ? { ...(opts.headers || {}) }
      : { 'Content-Type': 'application/json', ...(opts.headers || {}) },
    body: opts.body ? (isForm ? opts.body : JSON.stringify(opts.body)) : undefined,
    credentials: 'same-origin',
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = { error: text || 'Request failed' };
  }
  if (!res.ok) throw new ApiError(data?.error || 'Request failed', res.status);
  return data;
}

function esc(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function initials(name) {
  return String(name || 'P')
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((w) => w[0]?.toUpperCase() || '')
    .join('');
}

function fmtDate(iso) {
  if (!iso) return '—';
  const d = new Date(iso.length <= 10 ? iso + 'T00:00:00' : iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleDateString('en-IN', {
    weekday: 'short',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  });
}

function fmtDateShort(iso) {
  if (!iso) return { d: '—', m: '' };
  const d = new Date(iso + 'T00:00:00');
  return {
    d: String(d.getDate()).padStart(2, '0'),
    m: d.toLocaleDateString('en-IN', { month: 'short' }),
  };
}

function fmtDateTime(iso) {
  if (!iso) return '—';
  const d = new Date(String(iso).replace(' ', 'T'));
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/* DD-MM-YYYY format used on the printed Virtual-Q coupon */
function fmtDMY(value) {
  if (!value) return '—';
  const m = String(value).slice(0, 10).match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (!m) return String(value);
  return `${m[3]}-${m[2]}-${m[1]}`;
}

/* "04:00 AM – 06:00 AM" -> { text: "04:00 - 06:00", startMin: 240 } */
function slotRange24(label) {
  const parts = String(label || '').split(/[-–—]/).map((s) => s.trim()).filter(Boolean);
  const conv = (t) => {
    const m = t && t.match(/^(\d{1,2}):(\d{2})\s*(AM|PM)?$/i);
    if (!m) return null;
    let h = Number(m[1]) % 12;
    if (/pm/i.test(m[3] || '')) h += 12;
    return { h, min: Number(m[2]), sum: h * 60 + Number(m[2]) };
  };
  const a = conv(parts[0]);
  const b = conv(parts[1]);
  if (!a || !b) return { text: String(label || ''), startMin: 0 };
  const pad = (n) => String(n).padStart(2, '0');
  return { text: `${pad(a.h)}:${pad(a.min)} - ${pad(b.h)}:${pad(b.min)}`, startMin: a.sum };
}

/* Reporting window: opens 3 hours before the slot, closes 1 hour before.
   e.g. a 07:00 slot reports 04:00 - 06:00, as on the official coupon. */
function reportingWindow(label) {
  const { startMin } = slotRange24(label);
  const fmt = (min) => {
    const v = ((min % 1440) + 1440) % 1440;
    return `${String(Math.floor(v / 60)).padStart(2, '0')}:${String(v % 60).padStart(2, '0')}`;
  };
  return `${fmt(startMin - 180)} - ${fmt(startMin - 60)}`;
}

const COUPON_ROUTE = 'Vandiperiyar - Sathram - Pulmedu - 16 Kms';

function couponIcon(kind) {
  const s = 'width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#111111" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"';
  const icons = {
    calendar: `<svg ${s}><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M4 10h16M8 3v4M16 3v4"/><circle cx="8.5" cy="13.5" r="0.6" fill="#111"/><circle cx="12" cy="13.5" r="0.6" fill="#111"/><circle cx="15.5" cy="13.5" r="0.6" fill="#111"/><circle cx="8.5" cy="17" r="0.6" fill="#111"/><circle cx="12" cy="17" r="0.6" fill="#111"/></svg>`,
    calendarCheck: `<svg ${s}><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M4 10h16M8 3v4M16 3v4"/><path d="M9 15.5l2 2 4-4.5"/></svg>`,
    clock: `<svg ${s}><circle cx="12" cy="12" r="8.5"/><path d="M12 7v5l3.5 2"/></svg>`,
    reporting: `<svg ${s}><circle cx="12" cy="13" r="7.5"/><path d="M12 9.5V13l2.5 1.8M9 2.8h6"/></svg>`,
    user: `<svg ${s}><circle cx="12" cy="8.5" r="3.4"/><path d="M5.5 20c.8-3.4 3.4-5.2 6.5-5.2s5.7 1.8 6.5 5.2"/></svg>`,
    route: `<svg ${s}><circle cx="6" cy="19" r="2.4"/><circle cx="18" cy="5" r="2.4"/><path d="M8.2 17.8C11 15 13 12.5 15.6 7.2" stroke-dasharray="2.5 2.5"/></svg>`,
  };
  return icons[kind] || icons.calendar;
}

function stampSvg(cancelled, uid) {
  const c = cancelled ? '#b3261e' : '#8f8f8f';
  const top = cancelled ? 'CANCELLED' : 'SUCCESS';
  const bottom = cancelled ? 'INVALID COUPON' : 'FREE OF COST';
  const mark = cancelled
    ? `<path d="M72 72 L128 128 M128 72 L72 128" stroke="${c}" stroke-width="15" stroke-linecap="round"/>`
    : `<path d="M62 105 L91 135 L143 68" stroke="${c}" stroke-width="15" fill="none" stroke-linecap="round" stroke-linejoin="round"/>`;
  return `<svg viewBox="0 0 200 200" role="img" aria-label="${esc(top)} stamp">
    <defs>
      <path id="stampTop-${uid}" d="M 36 100 A 64 64 0 0 1 164 100" fill="none"/>
      <path id="stampBot-${uid}" d="M 34 100 A 66 66 0 0 0 166 100" fill="none"/>
    </defs>
    <circle cx="100" cy="100" r="95" fill="none" stroke="${c}" stroke-width="3"/>
    <circle cx="100" cy="100" r="87" fill="none" stroke="${c}" stroke-width="1.4"/>
    <circle cx="100" cy="100" r="52" fill="none" stroke="${c}" stroke-width="2"/>
    <text font-size="18" font-weight="800" fill="${c}" letter-spacing="3" font-family="Arial, sans-serif"><textPath href="#stampTop-${uid}" startOffset="50%" text-anchor="middle">${top}</textPath></text>
    <text font-size="15" font-weight="800" fill="${c}" letter-spacing="2" font-family="Arial, sans-serif"><textPath href="#stampBot-${uid}" startOffset="50%" text-anchor="middle">${bottom}</textPath></text>
    <polygon points="40,90 42.8,96.8 50,97.2 44.4,101.4 46.2,108.3 40,104.4 33.8,108.3 35.6,101.4 30,97.2 37.2,96.8" fill="${c}"/>
    ${mark}
  </svg>`;
}

function couponHeadHtml() {
  return `<div class="coupon__head2">
    <img class="coupon__emblem" src="/assets/temple.svg" alt="Sabarimala temple emblem" />
    <div class="coupon__headc">
      <div class="coupon__board">Travancore Devaswom Board</div>
      <div class="coupon__bar">SABARIMALA VIRTUAL-Q Booking Coupon</div>
      <div class="coupon__verifyline">Verification of this coupon is compulsory for Darshan through Virtual-Q</div>
    </div>
    <img class="coupon__seal" src="/assets/board.svg" alt="Travancore Devaswom Board emblem" />
  </div>`;
}

function couponDetailsHtml({ bookingDate, visitDate, slotLabel, pilgrimLine }) {
  const row = (icon, label, value) => `
      <div class="coupon__drow">
        <span class="coupon__dicon">${couponIcon(icon)}</span>
        <span class="coupon__dtext"><span class="coupon__dlabel">${label}</span><span class="coupon__dvalue">${value}</span></span>
      </div>`;
  return `<div class="coupon__details">
      ${row('calendar', 'Date of Booking', esc(bookingDate))}
      ${row('calendarCheck', 'Date of Visit', esc(visitDate))}
      <div class="coupon__ddiv"></div>
      ${row('clock', 'Selected Time Slot', esc(slotRange24(slotLabel).text))}
      ${row('reporting', 'Reporting Time', esc(reportingWindow(slotLabel)))}
      <div class="coupon__ddiv"></div>
      ${row('user', 'Pilgrim Name / Gender', esc(pilgrimLine))}
      <div class="coupon__ddiv"></div>
      ${row('route', 'Route', esc(COUPON_ROUTE))}
    </div>`;
}

function toast(message, type = 'info', timeout = 3200) {
  const el = document.createElement('div');
  el.className = `toast toast--${type}`;
  el.innerHTML = `<span>${esc(message)}</span>`;
  toastRoot.appendChild(el);
  setTimeout(() => {
    el.classList.add('is-out');
    setTimeout(() => el.remove(), 260);
  }, timeout);
}

function openModal({ title, body, actions }) {
  modalRoot.innerHTML = `
    <div class="modal-backdrop">
      <div class="modal" role="dialog" aria-modal="true" aria-label="${esc(title)}">
        <h3>${esc(title)}</h3>
        <p>${body || ''}</p>
        <div class="modal__actions">
          ${actions
            .map(
              (a, i) =>
                `<button class="btn ${a.class || ''}" data-modal="${i}" type="button">${esc(a.label)}</button>`
            )
            .join('')}
        </div>
      </div>
    </div>`;
  const backdrop = modalRoot.firstElementChild;
  backdrop.addEventListener('click', (e) => {
    if (e.target === backdrop) closeModal();
  });
  actions.forEach((a, i) => {
    backdrop.querySelector(`[data-modal="${i}"]`).addEventListener('click', () => {
      if (a.onClick) a.onClick();
      if (a.keep !== true) closeModal();
    });
  });
}

function closeModal() {
  modalRoot.innerHTML = '';
}

function setLoading(btn, loading, label = 'Please wait…') {
  if (!btn) return;
  if (loading) {
    btn.dataset.label = btn.innerHTML;
    btn.disabled = true;
    btn.innerHTML = `<span class="btn__spinner" aria-hidden="true"></span> ${esc(label)}`;
  } else {
    btn.disabled = false;
    btn.innerHTML = btn.dataset.label || btn.innerHTML;
  }
}

function avatarHtml(user, cls = 'userchip__avatar') {
  if (user?.photo_path) {
    return `<span class="${cls}"><img src="/api/profile/photo" alt="" loading="lazy"
      onerror="this.parentNode.textContent='${esc(initials(user.name))}';this.parentNode.classList.add('userchip__avatar')"></span>`;
  }
  return `<span class="${cls}">${esc(initials(user?.name))}</span>`;
}

/* ------------------------------ header -------------------------- */

function renderHeaderActions() {
  if (state.user) {
    headerActions.innerHTML = `
      <a href="#/dashboard" class="userchip" data-link>
        ${avatarHtml(state.user)}
        <span class="userchip__name">${esc(state.user.name.split(' ')[0])}</span>
      </a>`;
  } else {
    headerActions.innerHTML = `
      <a href="#/auth" class="btn btn--primary btn--sm" data-link>Sign in</a>`;
  }
  const mobileAuthBtn = document.getElementById('mobileAuthBtn');
  if (mobileAuthBtn) {
    mobileAuthBtn.textContent = state.user ? `Signed in as ${state.user.name.split(' ')[0]}` : 'Sign in';
    mobileAuthBtn.onclick = () => {
      closeMobileMenu();
      go(state.user ? '#/dashboard' : '#/auth');
    };
  }
}

function setActiveNav(key) {
  document.querySelectorAll('[data-nav]').forEach((el) => {
    el.classList.toggle('is-active', el.dataset.nav === key);
  });
}

function closeMobileMenu() {
  mobileMenu.hidden = true;
  navToggle.setAttribute('aria-expanded', 'false');
}

navToggle.addEventListener('click', () => {
  const open = mobileMenu.hidden;
  mobileMenu.hidden = !open;
  navToggle.setAttribute('aria-expanded', String(open));
});

window.addEventListener('scroll', () => {
  header.classList.toggle('is-scrolled', window.scrollY > 8);
}, { passive: true });

/* ------------------------------ router -------------------------- */

const routes = {
  '/': { view: viewHome, nav: 'home' },
  '/auth': { view: viewAuth, nav: 'home' },
  '/dashboard': { view: viewDashboard, nav: 'dashboard', auth: true },
  '/book': { view: viewBook, nav: 'book', auth: true },
  '/booking/:id': { view: viewBooking, nav: 'dashboard', auth: true },
  '/profile': { view: viewProfile, nav: 'profile', auth: true },
  '/verify/:ref': { view: viewVerify, nav: 'home', public: true },
  '/verify': { view: viewVerify, nav: 'home', public: true },
};

function parseHash() {
  const raw = location.hash.replace(/^#/, '') || '/';
  const [pathPart, queryPart] = raw.split('?');
  const path = pathPart || '/';
  const query = Object.fromEntries(new URLSearchParams(queryPart || ''));
  return { path, query };
}

function matchRoute(path) {
  if (routes[path]) return { def: routes[path], params: {} };
  const segs = path.split('/').filter(Boolean);
  for (const key of Object.keys(routes)) {
    const rsegs = key.split('/').filter(Boolean);
    if (rsegs.length !== segs.length) continue;
    const params = {};
    let ok = true;
    for (let i = 0; i < rsegs.length; i++) {
      if (rsegs[i].startsWith(':')) params[rsegs[i].slice(1)] = decodeURIComponent(segs[i]);
      else if (rsegs[i] !== segs[i]) { ok = false; break; }
    }
    if (ok) return { def: routes[key], params };
  }
  return { def: routes['/'], params: {} };
}

async function router() {
  const { path, query } = parseHash();
  const { def, params } = matchRoute(path);

  if (state.user === null) {
    await bootstrap(false);
  }

  if (def.auth && !state.user) {
    toast('Please sign in to continue.', 'error');
    go('#/auth');
    return;
  }

  closeMobileMenu();
  setActiveNav(def.nav);
  view.classList.remove('view-enter');
  void view.offsetWidth;
  view.classList.add('view-enter');
  window.scrollTo(0, 0);

  try {
    await def.view(params, query);
  } catch (err) {
    console.error(err);
    view.innerHTML = `<div class="wrap section"><div class="empty"><h3>Something went wrong</h3><p>${esc(err.message)}</p></div></div>`;
  }
}

function go(hash) {
  if (location.hash === hash) router();
  else location.hash = hash;
}

window.addEventListener('hashchange', router);

/* ------------------------------ bootstrap ----------------------- */

async function bootstrap(rethrow = true) {
  try {
    const [me, config] = await Promise.all([
      api('/api/me'),
      api('/api/config'),
    ]);
    state.user = me.user;
    state.config = config;
    state.loaded = true;
    renderHeaderActions();
  } catch (err) {
    if (rethrow) throw err;
    console.error(err);
  }
}

/* ==============================================================
   VIEW: Home
   ============================================================== */

function heroArt() {
  return `
  <svg viewBox="0 0 520 400" fill="none" role="img" aria-label="Illustration of the Sabarimala temple among hills">
    <rect x="8" y="8" width="504" height="384" rx="14" stroke="#111111" stroke-width="2.5"/>
    <circle cx="398" cy="88" r="34" fill="#e8590c" fill-opacity="0.9"/>
    <circle cx="398" cy="88" r="46" stroke="#111111" stroke-width="2" stroke-dasharray="3 6"/>
    <path d="M20 236 C 96 176, 168 176, 244 228 C 320 280, 420 286, 500 232" stroke="#111111" stroke-width="2.2"/>
    <path d="M20 292 C 112 238, 214 240, 292 282 C 372 324, 452 326, 500 292" stroke="#111111" stroke-width="2.2"/>
    <path d="M20 346 H 500" stroke="#111111" stroke-width="2.6"/>
    <g stroke="#111111" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
      <path d="M150 346 h220"/>
      <path d="M168 346 v-42 h184 v42"/>
      <path d="M184 304 v-36 h152 v36"/>
      <path d="M198 268 l62-72 62 72"/>
      <path d="M256 196 l4-14 4 14"/>
      <path d="M260 182 v-14"/>
      <circle cx="260" cy="162" r="4.5" fill="#111111" stroke="none"/>
      <path d="M234 346 v-24 a26 26 0 0 1 52 0 v24"/>
      <path d="M168 326 h184"/>
      <path d="M206 346 v-16 M314 346 v-16"/>
    </g>
    <g stroke="#111111" stroke-width="2" stroke-linecap="round">
      <path d="M84 346 v-58"/>
      <path d="M84 288 c-16-4-24-16-24-30 M84 288 c16-4 24-16 24-30 M84 288 v-34 M84 300 c-10-10-12-22-10-34 M84 300 c10-10 12-22 10-34"/>
      <path d="M436 346 v-52"/>
      <path d="M436 294 c-14-4-21-14-21-27 M436 294 c14-4 21-14 21-27 M436 294 v-30"/>
    </g>
    <g stroke="#111111" stroke-width="1.8" stroke-linecap="round">
      <path d="M120 96 c8-8 16-8 24 0 M150 84 c7-7 14-7 21 0"/>
      <path d="M330 70 c8-8 16-8 24 0 M360 60 c7-7 14-7 21 0"/>
    </g>
    <g fill="#111111">
      <circle cx="70" cy="352" r="3"/><circle cx="450" cy="352" r="3"/>
    </g>
  </svg>`;
}

function fakeQr() {
  // decorative QR-like pattern for the sample coupon
  const cells = [];
  let seed = 7;
  const rand = () => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed / 0x7fffffff; };
  const n = 21;
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      const finder =
        (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7);
      if (finder) continue;
      if (rand() > 0.52) cells.push(`<rect x="${x * 8}" y="${y * 8}" width="7" height="7"/>`);
    }
  }
  const finderBox = (ox, oy) => `
    <rect x="${ox}" y="${oy}" width="56" height="56" fill="none" stroke="#111" stroke-width="5"/>
    <rect x="${ox + 14}" y="${oy + 14}" width="28" height="28" fill="#111"/>`;
  return `<svg viewBox="0 0 168 168" class="coupon__qrimg" aria-hidden="true">
    <rect width="168" height="168" fill="#fff"/>
    <g fill="#111">${cells.join('')}</g>
    ${finderBox(0, 0)}${finderBox(112, 0)}${finderBox(0, 112)}
  </svg>`;
}

async function viewHome() {
  let stats = { users: 0, bookings: 0 };
  try { stats = await api('/api/stats'); } catch {}

  view.innerHTML = `
  <section class="hero">
    <div class="wrap hero__inner">
      <div class="hero__copy">
        <span class="hero__badge"><i></i> Travancore Devaswom Board &middot; Virtual-Q</span>
        <h1 class="hero__title">Sabarimala <em>Online Booking</em></h1>
        <p class="hero__lead">
          Reserve your Virtual-Q darshan slot at the holy hill shrine of Lord Ayyappan.
          Register once, choose a date and time slot, upload the pilgrim photograph and
          download your booking coupon — all from your mobile phone.
        </p>
        <div class="hero__cta">
          <a class="btn btn--accent btn--lg" href="#/book" data-link>Book Virtual-Q</a>
          <a class="btn btn--lg" href="#/dashboard" data-link>My bookings</a>
        </div>
        <div class="hero__meta">
          <div><b>${state.config?.slots.length || 10}</b><span>Daily slots</span></div>
          <div><b>${stats.bookings}</b><span>Bookings made</span></div>
          <div><b>60 days</b><span>Advance window</span></div>
        </div>
      </div>
      <div class="hero__art">${heroArt()}</div>
    </div>
  </section>

  <div class="stat-strip">
    <div class="wrap stat-strip__inner">
      <div class="stat-strip__item"><b>${stats.users}</b><span>Registered pilgrims</span></div>
      <div class="stat-strip__item"><b>${stats.bookings}</b><span>Virtual-Q coupons</span></div>
      <div class="stat-strip__item"><b>${state.config?.season || '2026–27'}</b><span>Pilgrimage season</span></div>
    </div>
  </div>

  <section class="section">
    <div class="wrap">
      <span class="eyebrow">How it works</span>
      <h2 class="section-title">Book your darshan in three steps</h2>
      <p class="section-lead">A simple, paperless queue coupon for every pilgrim.</p>
      <div class="steps mt-20">
        <div class="step reveal" style="--d:0ms">
          <h3>Create your account</h3>
          <p>Register with your name, mobile number and email. Keep your pilgrim details handy.</p>
        </div>
        <div class="step reveal" style="--d:70ms">
          <h3>Choose date &amp; slot</h3>
          <p>Pick a visit date within the season and an available Virtual-Q time slot.</p>
        </div>
        <div class="step reveal" style="--d:140ms">
          <h3>Upload photo &amp; download</h3>
          <p>Add the pilgrim photograph, confirm and save your QR coupon for verification.</p>
        </div>
      </div>
    </div>
  </section>

  <section class="section" id="instructions">
    <div class="wrap">
      <span class="eyebrow">Guidelines</span>
      <h2 class="section-title">Before you book</h2>
      <p class="section-lead">Please read these instructions carefully. They help the queue move smoothly.</p>
      <div class="instructions mt-20">
        <div class="instruction reveal" style="--d:0ms">
          <span class="instruction__ic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="2"><rect x="4" y="4" width="16" height="16" rx="2"/><path d="M8 9h8M8 13h5"/></svg></span>
          <p><b>One coupon per pilgrim.</b> Each booking is linked to a single pilgrim and a single time slot.</p>
        </div>
        <div class="instruction reveal" style="--d:60ms">
          <span class="instruction__ic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="2"><path d="M12 3l7 4v5c0 4-3 7-7 9-4-2-7-5-7-9V7z"/></svg></span>
          <p><b>Carry a valid photo ID.</b> The pilgrim must carry the original identity proof used at booking.</p>
        </div>
        <div class="instruction reveal" style="--d:120ms">
          <span class="instruction__ic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="2"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 3"/></svg></span>
          <p><b>Report early.</b> Arrive at the queue complex at least 30 minutes before your slot begins.</p>
        </div>
        <div class="instruction reveal" style="--d:180ms">
          <span class="instruction__ic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="2"><path d="M4 8h16v12H4z"/><path d="M4 8l2-4h12l2 4"/></svg></span>
          <p><b>Show the QR coupon.</b> Your coupon is verified at entry — keep it on your phone or print a copy.</p>
        </div>
        <div class="instruction reveal" style="--d:240ms">
          <span class="instruction__ic"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="2"><path d="M5 12h14M12 5v14"/></svg></span>
          <p><b>Advance booking only.</b> Slots open tomorrow and stay open for 60 days ahead of darshan.</p>
        </div>
      </div>
    </div>
  </section>

  <section class="section">
    <div class="wrap">
      <span class="eyebrow">Your coupon</span>
      <h2 class="section-title">A Virtual-Q coupon in your pocket</h2>
      <p class="section-lead">Every confirmed booking generates a signed QR coupon like the one below.</p>
      <div class="grid coupon-preview-grid mt-20">
        <div class="coupon reveal" style="--d:0ms; max-width: 440px;">
          ${couponHeadHtml()}
          <div class="coupon__photo">
            <div class="coupon__photoFallback">
              <svg width="86" height="86" viewBox="0 0 24 24" fill="none" stroke="#9a9a9a" stroke-width="1.2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="8.5" r="3.8"/><path d="M4.5 20c.9-3.8 3.9-5.8 7.5-5.8s6.6 2 7.5 5.8"/></svg>
            </div>
          </div>
          <div class="coupon__detailsWrap">
            ${couponDetailsHtml({
              bookingDate: fmtDMY(state.config?.today || state.config?.minDate),
              visitDate: fmtDMY(state.config?.minDate),
              slotLabel: state.config?.slots?.[1]?.label || state.config?.slots?.[0]?.label || '',
              pilgrimLine: 'SAMPLE PILGRIM / Male',
            })}
            <div class="coupon__stamp">${stampSvg(false, 'sample')}</div>
          </div>
          <div class="coupon__qrbox">${fakeQr()}</div>
          <div class="coupon__bignref">TDB-VQ-SAMPLE</div>
          <div class="coupon__foot">Sample layout &middot; Not a valid entry pass</div>
        </div>
        <div class="reveal" style="--d:120ms">
          <div class="card card--pad">
            <h3 style="font-size:20px">Ready for the holy hill?</h3>
            <p class="muted mt-8" style="font-size:14px">Create your free account and book a Virtual-Q slot in under two minutes.</p>
            <div class="mt-16" style="display:grid;gap:9px">
              <a class="btn btn--accent btn--block" href="#/book" data-link>Book a Virtual-Q slot</a>
              <a class="btn btn--block" href="#/auth" data-link>${state.user ? 'Go to dashboard' : 'Create an account'}</a>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>`;
}

/* ==============================================================
   VIEW: Auth
   ============================================================== */

function viewAuth(params, query) {
  const mode = query.mode === 'login' ? 'login' : 'register';
  view.innerHTML = `
  <div class="auth-wrap">
    <div class="auth-card card">
      <div class="auth-tabs" role="tablist">
        <button class="auth-tab ${mode === 'register' ? 'is-active' : ''}" data-mode="register" role="tab" type="button">Register</button>
        <button class="auth-tab ${mode === 'login' ? 'is-active' : ''}" data-mode="login" role="tab" type="button">Sign in</button>
      </div>

      <div class="auth-block" data-block="register" ${mode === 'register' ? '' : 'hidden'}>
        <h1 class="auth-title">Create your account</h1>
        <p class="auth-sub">Register with your name, mobile number and email.</p>
        <form id="registerForm" novalidate>
          <div class="field">
            <label class="field__label" for="regName">Full name <span>*</span></label>
            <input class="input" id="regName" name="name" type="text" autocomplete="name" placeholder="e.g. Rakesh Kumar" maxlength="80" />
          </div>
          <div class="field">
            <label class="field__label" for="regMobile">Mobile number <span>*</span></label>
            <input class="input" id="regMobile" name="mobile" type="tel" inputmode="numeric" autocomplete="tel" placeholder="10-digit mobile number" maxlength="10" />
            <p class="field__hint">An Indian 10-digit number, without +91.</p>
          </div>
          <div class="field">
            <label class="field__label" for="regEmail">Email address <span>*</span></label>
            <input class="input" id="regEmail" name="email" type="email" autocomplete="email" placeholder="you@example.com" />
          </div>
          <div class="field">
            <label class="field__label" for="regPassword">Password <span>*</span></label>
            <input class="input" id="regPassword" name="password" type="password" autocomplete="new-password" placeholder="Minimum 6 characters" />
          </div>
          <button class="btn btn--primary btn--block btn--lg" type="submit">Create account</button>
        </form>
      </div>

      <div class="auth-block" data-block="login" ${mode === 'login' ? '' : 'hidden'}>
        <h1 class="auth-title">Welcome back</h1>
        <p class="auth-sub">Sign in to manage your Virtual-Q bookings.</p>
        <form id="loginForm" novalidate>
          <div class="field">
            <label class="field__label" for="loginId">Mobile or email <span>*</span></label>
            <input class="input" id="loginId" name="login" type="text" autocomplete="username" placeholder="Mobile number or email" />
          </div>
          <div class="field">
            <label class="field__label" for="loginPassword">Password <span>*</span></label>
            <input class="input" id="loginPassword" name="password" type="password" autocomplete="current-password" placeholder="Your password" />
          </div>
          <button class="btn btn--primary btn--block btn--lg" type="submit">Sign in</button>
        </form>
        <p class="small muted center mt-16">New pilgrim? <a href="#/auth" data-mode-link="register" style="text-decoration:underline;font-weight:600">Create an account</a></p>
      </div>
    </div>
    <p class="small muted center mt-16">Your details are used only to manage bookings. Please do not share your password.</p>
  </div>`;

  document.querySelectorAll('.auth-tab').forEach((tab) => {
    tab.addEventListener('click', () => {
      document.querySelectorAll('.auth-tab').forEach((t) => t.classList.toggle('is-active', t === tab));
      document.querySelectorAll('.auth-block').forEach((b) => {
        b.hidden = b.dataset.block !== tab.dataset.mode;
      });
    });
  });
  view.querySelector('[data-mode-link]')?.addEventListener('click', (e) => {
    e.preventDefault();
    const tab = view.querySelector('.auth-tab[data-mode="register"]');
    tab.click();
  });

  const regForm = view.querySelector('#registerForm');
  regForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = regForm.querySelector('button[type=submit]');
    setLoading(btn, true, 'Creating account…');
    try {
      const { user } = await api('/api/auth/register', {
        method: 'POST',
        body: {
          name: regForm.name.value,
          mobile: regForm.mobile.value,
          email: regForm.email.value,
          password: regForm.password.value,
        },
      });
      state.user = user;
      renderHeaderActions();
      toast(`Welcome, ${user.name.split(' ')[0]}!`, 'success');
      go('#/dashboard');
    } catch (err) {
      toast(err.message, 'error');
      setLoading(btn, false);
    }
  });

  const loginForm = view.querySelector('#loginForm');
  loginForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = loginForm.querySelector('button[type=submit]');
    setLoading(btn, true, 'Signing in…');
    try {
      const { user } = await api('/api/auth/login', {
        method: 'POST',
        body: { login: loginForm.login.value, password: loginForm.password.value },
      });
      state.user = user;
      renderHeaderActions();
      toast(`Signed in as ${user.name}`, 'success');
      go('#/dashboard');
    } catch (err) {
      toast(err.message, 'error');
      setLoading(btn, false);
    }
  });
}

/* ==============================================================
   VIEW: Dashboard
   ============================================================== */

function bookingCard(b) {
  const d = fmtDateShort(b.visit_date);
  const cancelled = b.status === 'cancelled';
  return `
  <article class="booking-card reveal" style="--d:0ms">
    <div class="booking-card__date"><b>${esc(d.d)}</b><span>${esc(d.m)}</span></div>
    <div class="booking-card__body">
      <div class="booking-card__top">
        <div>
          <div class="booking-card__name">${esc(b.pilgrim_name)}</div>
          <div class="booking-card__ref">${esc(b.booking_ref)} &middot; ${esc(b.slot?.short || '')}</div>
        </div>
        <span class="badge ${cancelled ? 'badge--cancelled' : 'badge--confirmed'}">${esc(b.status)}</span>
      </div>
      <div class="booking-card__slot"><b>${esc(fmtDate(b.visit_date))}</b> &middot; ${esc(b.slot?.label || '')}</div>
      <div class="booking-card__actions">
        <a class="btn btn--sm" href="#/booking/${encodeURIComponent(b.id)}" data-link>View coupon</a>
        ${
          cancelled
            ? ''
            : `<a class="btn btn--sm" href="#/book?edit=${encodeURIComponent(b.id)}" data-link>Edit</a>
               <button class="btn btn--sm btn--danger" data-cancel="${esc(b.id)}" type="button">Cancel</button>`
        }
      </div>
    </div>
  </article>`;
}

async function viewDashboard() {
  view.innerHTML = `<div class="wrap section"><div class="empty"><div class="skeleton" style="width:180px;height:18px;margin:0 auto 10px"></div><div class="skeleton" style="width:240px;height:12px;margin:0 auto"></div></div></div>`;
  const { bookings } = await api('/api/bookings');

  const today = state.config?.today || new Date().toISOString().slice(0, 10);
  const upcoming = bookings.filter((b) => b.status !== 'cancelled' && b.visit_date >= today);
  const active = bookings.filter((b) => b.status !== 'cancelled');

  view.innerHTML = `
  <div class="wrap">
    <div class="dash-head">
      <span class="dash-head__hi">Namaste${state.user?.name ? ',' : ''}</span>
      <h1 class="dash-head__name">${esc(state.user?.name || 'Pilgrim')}</h1>
      <div class="dash-stats">
        <div class="dash-stat"><b>${bookings.length}</b><span>Total bookings</span></div>
        <div class="dash-stat"><b>${active.length}</b><span>Active coupons</span></div>
        <div class="dash-stat"><b>${upcoming.length}</b><span>Upcoming darshan</span></div>
      </div>
      <div class="mt-20" style="display:flex;gap:9px;flex-wrap:wrap">
        <a class="btn btn--accent" href="#/book" data-link>Book a new slot</a>
        <a class="btn" href="#/profile" data-link>Edit profile</a>
      </div>
    </div>

    <hr class="divider" />

    <section class="section--tight">
      <div class="between mb-12">
        <h2 style="font-size:22px">Booking history</h2>
        <a class="small" href="#/book" data-link style="font-weight:600">+ New booking</a>
      </div>
      ${
        bookings.length
          ? `<div class="booking-list">${bookings.map(bookingCard).join('')}</div>`
          : `<div class="empty">
              <div class="empty__icon">
                <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="1.8"><path d="M5 5h14v3H5zM5 11h14v3H5zM5 17h9v3H5z"/></svg>
              </div>
              <h3>No bookings yet</h3>
              <p>Reserve your first Virtual-Q darshan slot to see your coupon here.</p>
              <a class="btn btn--accent" href="#/book" data-link>Book your first slot</a>
            </div>`
      }
    </section>
  </div>`;

  view.querySelectorAll('[data-cancel]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const id = btn.dataset.cancel;
      openModal({
        title: 'Cancel this booking?',
        body: 'The Virtual-Q coupon will be marked as cancelled and the slot released. This cannot be undone.',
        actions: [
          { label: 'Keep booking', class: 'btn--ghost' },
          {
            label: 'Yes, cancel',
            class: 'btn--danger',
            onClick: async () => {
              try {
                await api(`/api/bookings/${encodeURIComponent(id)}/cancel`, { method: 'POST' });
                toast('Booking cancelled.', 'success');
                router();
              } catch (err) {
                toast(err.message, 'error');
              }
            },
          },
        ],
      });
    });
  });
}

/* ==============================================================
   VIEW: Book (Virtual-Q form)
   ============================================================== */

function slotGridHtml(slots, selected) {
  return `<div class="slot-grid">
    ${slots
      .map((s) => {
        const pct = s.capacity ? Math.min(100, Math.round((s.booked / s.capacity) * 100)) : 0;
        const cls = [
          'slot',
          selected === s.id ? 'is-active' : '',
          s.available ? '' : 'is-disabled',
        ].join(' ');
        return `
        <button class="${cls}" type="button" data-slot="${esc(s.id)}" ${s.available ? '' : 'disabled'}>
          <span class="slot__time">${esc(s.short)}</span>
          <span class="slot__meta">${s.available ? `${s.remaining} slots left` : 'Full'}</span>
          <span class="slot__bar"><i style="width:${pct}%"></i></span>
        </button>`;
      })
      .join('')}
  </div>`;
}

function photoDropzoneHtml({ id, title, hint, preview }) {
  return `
  <div class="field">
    <span class="field__label">${title} <span>*</span></span>
    <div class="photo-upload" id="${id}" role="button" tabindex="0" aria-label="${esc(title)}">
      <input type="file" id="${id}Input" accept="image/jpeg,image/png,image/webp" hidden />
      ${
        preview
          ? `<div class="photo-preview" style="margin-top:10px">
               <img src="${preview}" alt="Pilgrim photograph preview" />
               <button class="photo-preview__rm" type="button" data-remove="${id}">Remove</button>
             </div>`
          : `<div class="photo-upload__icon">
               <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="1.8"><path d="M12 16V5M8 9l4-4 4 4"/><path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>
             </div>
             <div class="photo-upload__title">Tap to upload photograph</div>
             <div class="photo-upload__hint">${hint}</div>`
      }
    </div>
    <p class="field__error hidden" id="${id}Error"></p>
  </div>`;
}

async function viewBook(params, query) {
  const editId = query.edit || null;
  let booking = null;
  if (editId) {
    try {
      const res = await api(`/api/bookings/${encodeURIComponent(editId)}`);
      booking = res.booking;
    } catch (err) {
      toast(err.message, 'error');
    }
  }
  const u = state.user || {};
  const pre = booking || u;

  view.innerHTML = `
  <div class="profile-wrap">
    <a class="small" href="#/dashboard" data-link style="font-weight:600">&larr; Back to dashboard</a>
    <h1 class="section-title mt-8">${booking ? 'Edit booking' : 'Virtual-Q booking'}</h1>
    <p class="section-lead">
      ${booking
        ? `Updating coupon <b>${esc(booking.booking_ref)}</b>. Pilgrim details and slot can be changed.`
        : 'Fill in the pilgrim details, choose a darshan slot and upload a photograph.'}
    </p>

    <form id="bookForm" class="card card--pad mt-20" novalidate>
      <div class="grid grid--2">
        <div class="field">
          <label class="field__label" for="pName">Pilgrim full name <span>*</span></label>
          <input class="input" id="pName" name="pilgrim_name" value="${esc(pre.pilgrim_name || pre.name || '')}" maxlength="80" placeholder="Full name as on ID" />
        </div>
        <div class="field">
          <label class="field__label" for="pAge">Age <span>*</span></label>
          <input class="input" id="pAge" name="age" type="number" min="1" max="110" inputmode="numeric" value="${esc(pre.age ?? '')}" placeholder="Years" />
        </div>
      </div>

      <div class="field">
        <span class="field__label">Gender <span>*</span></span>
        <div class="choice-row" id="genderRow">
          ${['Male', 'Female', 'Other']
            .map(
              (g) => `<button class="choice ${pre.gender === g ? 'is-active' : ''}" type="button" data-gender="${g}">${g}</button>`
            )
            .join('')}
        </div>
      </div>

      <div class="grid grid--2">
        <div class="field">
          <label class="field__label" for="pMobile">Mobile number <span>*</span></label>
          <input class="input" id="pMobile" name="mobile" type="tel" inputmode="numeric" maxlength="10" value="${esc(pre.mobile || '')}" placeholder="10-digit mobile" />
        </div>
        <div class="field">
          <label class="field__label" for="pEmail">Email address <span>*</span></label>
          <input class="input" id="pEmail" name="email" type="email" value="${esc(pre.email || '')}" placeholder="you@example.com" />
        </div>
      </div>

      <div class="field">
        <label class="field__label" for="pDate">Date of visit <span>*</span></label>
        <input class="input" id="pDate" name="visit_date" type="date"
          min="${state.config?.minDate}" max="${state.config?.maxDate}"
          value="${esc(booking?.visit_date || '')}" />
        <p class="field__hint">Bookings open ${esc(fmtDate(state.config?.minDate))} and close ${esc(fmtDate(state.config?.maxDate))}.</p>
      </div>

      <div class="field">
        <span class="field__label">Darshan time slot <span>*</span></span>
        <div id="slotStatus" class="small muted mb-8">Select a date to see available slots.</div>
        <div id="slotGrid"><div class="skeleton" style="height:120px"></div></div>
      </div>

      ${photoDropzoneHtml({
        id: 'photoDrop',
        title: 'Pilgrim photograph',
        hint: 'Recent passport-size photo, JPG / PNG / WEBP, up to 5 MB.',
        preview: booking?.photo_path ? `/api/bookings/${encodeURIComponent(booking.id)}/photo` : (u.photo_path ? '/api/profile/photo' : ''),
      })}

      <div class="mt-20" style="display:grid;gap:9px">
        <button class="btn btn--accent btn--lg" type="submit">${booking ? 'Save changes' : 'Confirm booking'}</button>
        <a class="btn btn--block" href="#/dashboard" data-link>Cancel</a>
      </div>
    </form>
  </div>`;

  /* gender */
  let gender = pre.gender || '';
  const genderRow = view.querySelector('#genderRow');
  genderRow.querySelectorAll('[data-gender]').forEach((btn) => {
    btn.addEventListener('click', () => {
      gender = btn.dataset.gender;
      genderRow.querySelectorAll('.choice').forEach((c) => c.classList.toggle('is-active', c === btn));
    });
  });

  /* photo */
  let photoFile = null;
  const drop = view.querySelector('#photoDrop');
  const input = view.querySelector('#photoDropInput');
  const errEl = view.querySelector('#photoDropError');

  function setPhoto(file) {
    if (!file) return;
    const okTypes = ['image/jpeg', 'image/png', 'image/webp'];
    if (!okTypes.includes(file.type)) {
      errEl.textContent = 'Only JPG, PNG or WEBP photographs are allowed.';
      errEl.classList.remove('hidden');
      return;
    }
    if (file.size > 5 * 1024 * 1024) {
      errEl.textContent = 'Photograph must be 5 MB or smaller.';
      errEl.classList.remove('hidden');
      return;
    }
    errEl.classList.add('hidden');
    photoFile = file;
    const url = URL.createObjectURL(file);
    drop.innerHTML = `
      <input type="file" id="photoDropInput" accept="image/jpeg,image/png,image/webp" hidden />
      <div class="photo-preview" style="margin-top:10px">
        <img src="${url}" alt="Pilgrim photograph preview" />
        <button class="photo-preview__rm" type="button" data-remove="photoDrop">Remove</button>
      </div>`;
    bindDrop();
  }

  function bindDrop() {
    const d = view.querySelector('#photoDrop');
    const i = view.querySelector('#photoDropInput');
    d.addEventListener('click', (e) => {
      if (e.target.closest('[data-remove]')) {
        photoFile = null;
        if (d.querySelector('img')) URL.revokeObjectURL(d.querySelector('img').src);
        d.innerHTML = `
          <input type="file" id="photoDropInput" accept="image/jpeg,image/png,image/webp" hidden />
          <div class="photo-upload__icon">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="1.8"><path d="M12 16V5M8 9l4-4 4 4"/><path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>
          </div>
          <div class="photo-upload__title">Tap to upload photograph</div>
          <div class="photo-upload__hint">Recent passport-size photo, JPG / PNG / WEBP, up to 5 MB.</div>`;
        bindDrop();
        return;
      }
      i.click();
    });
    d.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); i.click(); } });
    i.addEventListener('change', () => setPhoto(i.files[0]));
    d.addEventListener('dragover', (e) => { e.preventDefault(); d.classList.add('is-drag'); });
    d.addEventListener('dragleave', () => d.classList.remove('is-drag'));
    d.addEventListener('drop', (e) => {
      e.preventDefault(); d.classList.remove('is-drag');
      if (e.dataTransfer.files[0]) setPhoto(e.dataTransfer.files[0]);
    });
  }
  bindDrop();

  /* slots */
  let selectedSlot = booking?.slot_id || '';
  const slotGrid = view.querySelector('#slotGrid');
  const slotStatus = view.querySelector('#slotStatus');
  const dateInput = view.querySelector('#pDate');

  async function loadSlots(date, preserve) {
    if (!date) {
      slotStatus.textContent = 'Select a date to see available slots.';
      slotGrid.innerHTML = '';
      return;
    }
    slotStatus.textContent = 'Checking availability…';
    slotGrid.innerHTML = '<div class="skeleton" style="height:120px"></div>';
    try {
      const { slots } = await api(`/api/slots?date=${encodeURIComponent(date)}`);
      if (!preserve) selectedSlot = '';
      if (!slots.some((s) => s.available)) {
        slotStatus.textContent = 'No availability on this date. Try another day.';
      } else {
        slotStatus.textContent = 'Choose a time slot:';
      }
      slotGrid.innerHTML = slotGridHtml(slots, selectedSlot);
      slotGrid.querySelectorAll('[data-slot]').forEach((btn) => {
        btn.addEventListener('click', () => {
          selectedSlot = btn.dataset.slot;
          slotGrid.querySelectorAll('.slot').forEach((s) => s.classList.toggle('is-active', s === btn));
        });
      });
    } catch (err) {
      slotStatus.textContent = err.message;
      slotGrid.innerHTML = '';
    }
  }

  dateInput.addEventListener('change', () => loadSlots(dateInput.value, false));
  if (booking?.visit_date) {
    loadSlots(booking.visit_date, true);
  }

  /* submit */
  const form = view.querySelector('#bookForm');
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    errEl.classList.add('hidden');

    const errors = [];
    if (!form.pilgrim_name.value.trim()) errors.push('Pilgrim full name is required.');
    if (!gender) errors.push('Please select a gender.');
    const age = Number(form.age.value);
    if (!Number.isInteger(age) || age < 1 || age > 110) errors.push('Enter a valid age.');
    if (!/^[6-9]\d{9}$/.test(form.mobile.value.trim())) errors.push('Enter a valid 10-digit mobile number.');
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(form.email.value.trim())) errors.push('Enter a valid email address.');
    if (!state.config || form.visit_date.value < state.config.minDate || form.visit_date.value > state.config.maxDate)
      errors.push('Select a valid date of visit.');
    if (!selectedSlot) errors.push('Please choose a time slot.');
    if (!booking && !photoFile) errors.push('Please upload the pilgrim photograph.');

    if (errors.length) {
      toast(errors[0], 'error');
      const firstInvalid = form.querySelector('#pName');
      firstInvalid?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }

    const fd = new FormData();
    fd.set('pilgrim_name', form.pilgrim_name.value.trim());
    fd.set('gender', gender);
    fd.set('age', form.age.value);
    fd.set('mobile', form.mobile.value.trim());
    fd.set('email', form.email.value.trim());
    fd.set('visit_date', form.visit_date.value);
    fd.set('slot_id', selectedSlot);
    if (photoFile) fd.set('photo', photoFile);

    const btn = form.querySelector('button[type=submit]');
    setLoading(btn, true, booking ? 'Saving…' : 'Confirming…');
    try {
      if (booking) {
        const res = await api(`/api/bookings/${encodeURIComponent(booking.id)}`, { method: 'PUT', body: fd });
        toast('Booking updated.', 'success');
        go(`#/booking/${encodeURIComponent(res.booking.id)}`);
      } else {
        const res = await api('/api/bookings', { method: 'POST', body: fd });
        toast('Booking confirmed!', 'success');
        go(`#/booking/${encodeURIComponent(res.booking.id)}`);
      }
    } catch (err) {
      toast(err.message, 'error');
      setLoading(btn, false);
    }
  });
}

/* ==============================================================
   VIEW: Booking coupon
   ============================================================== */

async function viewBooking(params) {
  const id = params.id;
  view.innerHTML = `<div class="wrap section"><div class="empty"><div class="skeleton" style="width:200px;height:18px;margin:0 auto 10px"></div><div class="skeleton" style="width:260px;height:12px;margin:0 auto"></div></div></div>`;

  let data;
  try {
    data = await api(`/api/bookings/${encodeURIComponent(id)}`);
  } catch (err) {
    view.innerHTML = `<div class="wrap section"><div class="empty"><h3>Coupon not found</h3><p>${esc(err.message)}</p><a class="btn" href="#/dashboard" data-link>Back to dashboard</a></div></div>`;
    return;
  }
  const b = data.booking;
  const cancelled = b.status === 'cancelled';

  view.innerHTML = `
  <div class="coupon-wrap">
    <div class="between mb-12">
      <a class="small" href="#/dashboard" data-link style="font-weight:600">&larr; Dashboard</a>
      <span class="badge ${cancelled ? 'badge--cancelled' : 'badge--confirmed'}">${esc(b.status)}</span>
    </div>

    <div class="coupon" id="couponCard">
      ${couponHeadHtml()}
      <div class="coupon__photo">
        <div class="coupon__photoFallback">${esc(initials(b.pilgrim_name))}</div>
        <img src="/api/bookings/${encodeURIComponent(b.id)}/photo" alt="Pilgrim photograph" onerror="this.remove()" />
      </div>
      <div class="coupon__detailsWrap">
        ${couponDetailsHtml({
          bookingDate: fmtDMY(b.created_at),
          visitDate: fmtDMY(b.visit_date),
          slotLabel: b.slot?.label || '',
          pilgrimLine: `${String(b.pilgrim_name || '').toUpperCase()} / ${b.gender || ''}`,
        })}
        <div class="coupon__stamp ${cancelled ? 'is-cancelled' : ''}">${stampSvg(cancelled, 'main')}</div>
      </div>
      <div class="coupon__qrbox">
        ${data.qr ? `<img class="coupon__qrimg" src="${data.qr}" alt="Verification QR code" />` : ''}
      </div>
      <div class="coupon__bignref">${esc(b.booking_ref)}</div>
    </div>
    <p class="small muted center mt-12">
      ${esc(b.pilgrim_name)} &middot; Age ${esc(b.age)} &middot; +91 ${esc(b.mobile)} &middot; ${esc(b.email)}<br />
      Report at the queue within the reporting time &middot; Carry a valid photo ID &middot; One coupon per pilgrim
    </p>

    <div class="coupon__actions">
      <button class="btn btn--primary btn--block" id="printBtn" type="button">Print / save coupon</button>
      ${
        cancelled
          ? ''
          : `<a class="btn btn--block" href="#/book?edit=${encodeURIComponent(b.id)}" data-link>Edit booking</a>
             <button class="btn btn--danger btn--block" id="cancelBtn" type="button">Cancel booking</button>`
      }
    </div>
    <p class="small muted center mt-16">This coupon is computer generated and does not require a physical signature.</p>
  </div>`;

  view.querySelector('#printBtn').addEventListener('click', () => window.print());
  const cancelBtn = view.querySelector('#cancelBtn');
  if (cancelBtn) {
    cancelBtn.addEventListener('click', () => {
      openModal({
        title: 'Cancel this booking?',
        body: `Coupon ${b.booking_ref} will be cancelled and the slot released.`,
        actions: [
          { label: 'Keep booking', class: 'btn--ghost' },
          {
            label: 'Yes, cancel',
            class: 'btn--danger',
            onClick: async () => {
              try {
                await api(`/api/bookings/${encodeURIComponent(b.id)}/cancel`, { method: 'POST' });
                toast('Booking cancelled.', 'success');
                router();
              } catch (err) {
                toast(err.message, 'error');
              }
            },
          },
        ],
      });
    });
  }
}

/* ==============================================================
   VIEW: Profile
   ============================================================== */

function viewProfile() {
  const u = state.user;
  view.innerHTML = `
  <div class="profile-wrap">
    <h1 class="section-title">My profile</h1>
    <p class="section-lead">Your account and pilgrim information. These details prefill the booking form.</p>

    <div class="profile-head mt-20">
      <div class="profile-head__avatar" id="profileAvatar">
        ${u.photo_path ? `<img src="/api/profile/photo" alt="" />` : esc(initials(u.name))}
      </div>
      <div class="profile-head__meta">
        <h2>${esc(u.name)}</h2>
        <p>${esc(u.email)}</p>
        <p>+91 ${esc(u.mobile)}</p>
      </div>
    </div>

    <form id="profileForm" class="card card--pad" novalidate>
      <div class="grid grid--2">
        <div class="field">
          <label class="field__label" for="pfName">Full name <span>*</span></label>
          <input class="input" id="pfName" name="name" value="${esc(u.name)}" maxlength="80" />
        </div>
        <div class="field">
          <label class="field__label" for="pfAge">Age</label>
          <input class="input" id="pfAge" name="age" type="number" min="1" max="110" value="${esc(u.age ?? '')}" placeholder="Years" />
        </div>
      </div>

      <div class="field">
        <span class="field__label">Gender</span>
        <div class="choice-row" id="pfGenderRow">
          ${['Male', 'Female', 'Other']
            .map((g) => `<button class="choice ${u.gender === g ? 'is-active' : ''}" type="button" data-gender="${g}">${g}</button>`)
            .join('')}
        </div>
      </div>

      <div class="grid grid--2">
        <div class="field">
          <label class="field__label" for="pfMobile">Mobile number <span>*</span></label>
          <input class="input" id="pfMobile" name="mobile" type="tel" maxlength="10" value="${esc(u.mobile)}" />
        </div>
        <div class="field">
          <label class="field__label" for="pfEmail">Email address <span>*</span></label>
          <input class="input" id="pfEmail" name="email" type="email" value="${esc(u.email)}" />
        </div>
      </div>

      <div class="field">
        <span class="field__label">Pilgrim photograph</span>
        <div class="photo-upload" id="pfPhoto" role="button" tabindex="0">
          <input type="file" id="pfPhotoInput" accept="image/jpeg,image/png,image/webp" hidden />
          <div class="photo-upload__icon">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#111" stroke-width="1.8"><path d="M12 16V5M8 9l4-4 4 4"/><path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/></svg>
          </div>
          <div class="photo-upload__title">${u.photo_path ? 'Replace photograph' : 'Upload a photograph'}</div>
          <div class="photo-upload__hint">Optional &middot; JPG / PNG / WEBP up to 5 MB</div>
        </div>
      </div>

      <div style="display:grid;gap:9px;margin-top:16px">
        <button class="btn btn--primary btn--block" type="submit">Save changes</button>
        <button class="btn btn--ghost btn--block" id="logoutBtn" type="button">Sign out</button>
      </div>
    </form>
  </div>`;

  let gender = u.gender || '';
  const genderRow = view.querySelector('#pfGenderRow');
  genderRow.querySelectorAll('[data-gender]').forEach((btn) => {
    btn.addEventListener('click', () => {
      gender = btn.dataset.gender;
      genderRow.querySelectorAll('.choice').forEach((c) => c.classList.toggle('is-active', c === btn));
    });
  });

  let photoFile = null;
  const drop = view.querySelector('#pfPhoto');
  const input = view.querySelector('#pfPhotoInput');
  drop.addEventListener('click', () => input.click());
  drop.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); input.click(); } });
  input.addEventListener('change', () => {
    const f = input.files[0];
    if (!f) return;
    if (f.size > 5 * 1024 * 1024) { toast('Photograph must be 5 MB or smaller.', 'error'); return; }
    photoFile = f;
    drop.innerHTML = `
      <div class="photo-preview" style="margin-top:10px">
        <img src="${URL.createObjectURL(f)}" alt="Photograph preview" />
      </div>`;
  });

  const form = view.querySelector('#profileForm');
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = form.querySelector('button[type=submit]');
    const fd = new FormData();
    fd.set('name', form.name.value.trim());
    fd.set('mobile', form.mobile.value.trim());
    fd.set('email', form.email.value.trim());
    fd.set('age', form.age.value);
    if (gender) fd.set('gender', gender);
    if (photoFile) fd.set('photo', photoFile);

    setLoading(btn, true, 'Saving…');
    try {
      const { user } = await api('/api/profile', { method: 'PUT', body: fd });
      state.user = user;
      renderHeaderActions();
      toast('Profile updated.', 'success');
      router();
    } catch (err) {
      toast(err.message, 'error');
      setLoading(btn, false);
    }
  });

  view.querySelector('#logoutBtn').addEventListener('click', async () => {
    try { await api('/api/auth/logout', { method: 'POST' }); } catch {}
    state.user = null;
    renderHeaderActions();
    toast('Signed out.', 'success');
    go('#/');
  });
}

/* ==============================================================
   VIEW: Verify (public)
   ============================================================== */

async function viewVerify(params) {
  const ref = params.ref ? decodeURIComponent(params.ref) : '';
  view.innerHTML = `
  <div class="verify-wrap">
    <span class="eyebrow">Coupon verification</span>
    <h1 class="section-title">Verify a Virtual-Q coupon</h1>
    <p class="section-lead">Enter the booking reference printed on the coupon, or scan its QR code.</p>

    <form id="verifyForm" class="card card--pad mt-20">
      <div class="field">
        <label class="field__label" for="verifyRef">Booking reference</label>
        <input class="input" id="verifyRef" value="${esc(ref)}" placeholder="e.g. TDB-VQ-AB12CD" maxlength="30" />
      </div>
      <button class="btn btn--primary btn--block" type="submit">Verify coupon</button>
    </form>

    <div id="verifyResult" class="mt-16"></div>
  </div>`;

  const form = view.querySelector('#verifyForm');
  const result = view.querySelector('#verifyResult');
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const value = form.verifyRef.value.trim().toUpperCase();
    if (!value) { toast('Enter a booking reference.', 'error'); return; }
    result.innerHTML = '<div class="card card--pad center"><div class="skeleton" style="width:120px;height:14px;margin:0 auto"></div></div>';
    try {
      const b = await api(`/api/verify/${encodeURIComponent(value)}`);
      const ok = b.status !== 'cancelled';
      result.innerHTML = `
        <div class="card verify-card">
          <div class="verify-status ${ok ? 'ok' : 'bad'}">
            <svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="${ok ? '#1f7a4d' : '#b3261e'}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              ${ok ? '<path d="M5 13l4 4L19 7"/>' : '<path d="M6 6l12 12M18 6L6 18"/>'}
            </svg>
          </div>
          <h2 style="font-size:21px">${ok ? 'Valid coupon' : 'Cancelled coupon'}</h2>
          <p class="muted small mt-8">Reference <b>${esc(b.booking_ref)}</b></p>
          <div class="coupon__rows mt-16" style="padding:0">
            <div class="coupon__row"><span>Pilgrim</span><b>${esc(b.pilgrim_name)}</b></div>
            <div class="coupon__row"><span>Date of visit</span><b>${esc(fmtDate(b.visit_date))}</b></div>
            <div class="coupon__row"><span>Time slot</span><b>${esc(b.slot?.label || '')}</b></div>
            <div class="coupon__row"><span>Status</span><b>${esc(b.status)}</b></div>
          </div>
        </div>`;
    } catch (err) {
      result.innerHTML = `
        <div class="card verify-card">
          <div class="verify-status bad">
            <svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="#b3261e" stroke-width="2.4" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>
          </div>
          <h2 style="font-size:19px">Not found</h2>
          <p class="muted small mt-8">${esc(err.message)}</p>
        </div>`;
    }
  });

  if (ref) form.requestSubmit();
}

/* ------------------------------ boot ---------------------------- */

document.getElementById('year').textContent = String(new Date().getFullYear());

// footer "booking guidelines" scroll helper
document.body.addEventListener('click', (e) => {
  const link = e.target.closest('[data-scroll]');
  if (!link) return;
  e.preventDefault();
  const target = link.dataset.scroll;
  const doScroll = () => {
    const el = document.getElementById(target);
    if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };
  if (parseHash().path !== '/') {
    const cleanup = () => setTimeout(doScroll, 60);
    window.addEventListener('hashchange', cleanup, { once: true });
    location.hash = '#/';
  } else {
    doScroll();
  }
  closeMobileMenu();
});

bootstrap(false).then(router);
