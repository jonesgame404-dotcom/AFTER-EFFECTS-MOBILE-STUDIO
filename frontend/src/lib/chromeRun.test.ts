import { beforeEach, describe, expect, it, vi } from 'vitest';

const ANDROID = 'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36';
const calls: { cmd: string; args: Record<string, unknown> }[] = [];
let statusReply: Record<string, unknown> = {};
let jobReply: { said: string } = { said: '' };
let jobRejects: string | null = null;
let viewFails = false;

vi.mock('@tauri-apps/api/core', () => ({
  invoke: async (cmd: string, args: Record<string, unknown> = {}) => {
    calls.push({ cmd, args });
    if (cmd === 'plugin:ultronchrome|status') return statusReply;
    if (cmd === 'plugin:ultronchrome|job') {
      if (jobRejects) throw new Error(jobRejects);
      return jobReply;
    }
    if (cmd === 'plugin:ultronchrome|view') {
      if (viewFails) throw new Error('no-browser');
      return { url: `https://www.google.com/search?q=${String(args.query ?? '')}` };
    }
    return {};
  },
}));

const phone = (extra: Record<string, unknown> = {}) => {
  vi.stubGlobal('navigator', { userAgent: ANDROID, maxTouchPoints: 5 });
  vi.stubGlobal('window', {
    __TAURI_INTERNALS__: {}, location: { pathname: '/ultron', search: '', hash: '' }, history: { replaceState: vi.fn() },
    addEventListener: vi.fn(), removeEventListener: vi.fn(), dispatchEvent: vi.fn(), ...extra,
  });
};
const pc = () => {
  vi.stubGlobal('navigator', { userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/130.0 Safari/537.36', maxTouchPoints: 0 });
  vi.stubGlobal('window', { location: { pathname: '/ultron', search: '', hash: '' }, history: { replaceState: vi.fn() } });
};

describe('running a Chrome job on the phone', () => {
  beforeEach(() => {
    vi.resetModules();
    calls.length = 0;
    jobRejects = null;
    viewFails = false;
    statusReply = {
      browsers: [{ pkg: 'com.android.chrome', label: 'Chrome', chrome: true }],
      piloting: true,
      accessibility: true,
      chrome: 'com.android.chrome',
      chromeLabel: 'Chrome',
      whyNoChrome: '',
    };
    jobReply = { said: '' };
    phone();
  });

  it('drives the real Chrome screen when Pilot is allowed', async () => {
    jobReply = { said: 'I opened the login page on Sabarimala Online Booking in Chrome. Please type your email or mobile and your password yourself — I never type passwords or codes. Press STOP when you\'re done.' };
    const { runChrome, stageOf } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search-login', query: 'Sabarimala online booking', url: '', title: 'Sabarimala online booking' });
    expect(calls.map((c) => c.cmd)).toEqual(['plugin:ultronchrome|status', 'plugin:ultronchrome|job']);
    expect(calls[1].args).toEqual({ query: 'Sabarimala online booking', url: '', goal: 'search-login', pkg: 'com.android.chrome' });
    expect(r.stage).toBe('login-required'); // "Press STOP when you're done" is NOT a stop
    expect(r.said).toContain('login page');
    expect(r.said).toContain('never type passwords');
  });

  it('says the truth about OTP, CAPTCHA and failures', async () => {
    const { stageOf } = await import('./chromeRun');
    expect(stageOf('The site wants a one-time code. Please do that step in Chrome yourself — I never read or type codes.')).toBe('otp-required');
    expect(stageOf('The site has a robot check. Please complete it in Chrome, then ask me again.')).toBe('otp-required');
    expect(stageOf('I couldn\'t open the official website for “Sabarimala online booking”. It didn\'t look like the official website, so I stopped.')).toBe('failed');
    expect(stageOf('I couldn\'t find a login page on Sabarimala. Please log in yourself in Chrome.')).toBe('failed');
    expect(stageOf('You pressed STOP, so I stopped.')).toBe('stopped');
    expect(stageOf('I opened sabarimalatemple.in in Chrome.')).toBe('done');
    expect(stageOf("I'm already doing something. Press STOP first.")).toBe('failed');
  });

  it('opens the real Google results when Pilot is off, and never claims more', async () => {
    statusReply = { ...statusReply, piloting: false, accessibility: false };
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search-login', query: 'Sabarimala online booking', url: '', title: 'Sabarimala online booking' });
    expect(calls.map((c) => c.cmd)).toEqual(['plugin:ultronchrome|status', 'plugin:ultronchrome|view']);
    expect(calls[1].args).toMatchObject({ query: 'Sabarimala online booking', goal: 'search', pkg: 'com.android.chrome' });
    expect(r.stage).toBe('done');
    expect(r.said).toContain('I searched Google for “Sabarimala online booking”');
    expect(r.said).toContain('switch on Pilot');
    expect(r.said).not.toMatch(/I opened the login page|I logged in|I signed in/);
  });

  it('opens a direct address with Pilot off and says just that', async () => {
    statusReply = { ...statusReply, piloting: false };
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'open', query: '', url: 'https://sabarimalatemple.in', title: 'sabarimalatemple.in' });
    expect(r.said).toContain('I opened sabarimalatemple.in in Chrome');
    expect(r.said).toContain('switch on Pilot');
    expect(r.stage).toBe('done');
  });

  it('says when there is no browser at all', async () => {
    statusReply = { browsers: [], piloting: false, accessibility: false, chrome: '', chromeLabel: '', whyNoChrome: "Chrome isn't installed on this phone." };
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search', query: 'Sabarimala', url: '', title: 'Sabarimala' });
    expect(r.said).toBe("Chrome isn't installed on this phone.");
    expect(r.stage).toBe('failed');
    expect(calls.map((c) => c.cmd)).toEqual(['plugin:ultronchrome|status']);
  });

  it('falls back to another browser name in what it says', async () => {
    statusReply = { browsers: [{ pkg: 'org.mozilla.firefox', label: 'Firefox', chrome: false }], piloting: false, accessibility: false, chrome: '', chromeLabel: '', whyNoChrome: '' };
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search', query: 'Sabarimala', url: '', title: 'Sabarimala' });
    expect(calls[1].args.pkg).toBe('org.mozilla.firefox');
    expect(r.said).toContain('Firefox');
  });

  it('reports a pilot-off rejection honestly', async () => {
    jobRejects = 'pilot-off';
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search', query: 'Sabarimala', url: '', title: 'Sabarimala' });
    expect(r.said).toContain('Pilot is switched off');
    expect(r.stage).toBe('failed');
  });

  it('reports a browser that will not open', async () => {
    statusReply = { ...statusReply, piloting: false };
    viewFails = true;
    const { runChrome } = await import('./chromeRun');
    const r = await runChrome({ kind: 'search', query: 'Sabarimala', url: '', title: 'Sabarimala' });
    expect(r.said).toContain('I couldn’t open Chrome');
    expect(r.stage).toBe('failed');
  });

  it('startChrome only starts on the Android app, and only for a Chrome sentence', async () => {
    pc();
    let m = await import('./chromeRun');
    expect(m.startChrome('Open Chrome and search Sabarimala online booking website and login')).toBeNull();
    vi.resetModules();
    phone();
    m = await import('./chromeRun');
    const h = m.startChrome('Open Chrome and search Sabarimala online booking website and login');
    expect(h).not.toBeNull();
    expect(h!.line).toContain('Sabarimala online booking');
    expect((await h!.result).said).toBeTruthy();
    expect(m.startChrome('open the camera')).toBeNull();
    expect(m.startChrome('what is the weather in Pune')).toBeNull();
  });

  it('receives native progress states through window.__airChromeState', async () => {
    phone();
    const m = await import('./chromeCommand');
    m.bindChromeEvents();
    const seen: string[] = [];
    const off = m.onChromeStage((stage) => seen.push(stage));
    const sink = (window as unknown as { __airChromeState?: (s: string) => void }).__airChromeState;
    expect(sink).toBeTypeOf('function');
    sink!('searching');
    sink!('finding-site');
    sink!('opening-login');
    sink!('login-required');
    sink!('bogus-state');
    expect(seen).toEqual(['searching', 'finding-site', 'opening-login', 'login-required']);
    expect(m.chromeStage()).toBe('login-required');
    expect(m.chromeStageLine('login-required')).toContain('Login required');
    off();
  });
});
