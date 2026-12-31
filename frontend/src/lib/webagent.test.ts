import { beforeEach, describe, expect, it, vi } from 'vitest';

// Shared state is hoisted so the mock factories can use it (vi.mock is hoisted above consts).
const h = vi.hoisted(() => {
  const calls: string[] = [];
  const planReplies: string[] = [];
  const state = {
    scan: [] as { id: number; kind: 'button' | 'text' | 'link'; tag: string; type: string; label: string }[],
    loginFields: {} as Record<string, unknown>,
    approved: false,
    accounts: [] as { username: string; hasPassword: boolean }[],
    pageText: 'Welcome back. Log out',
    noAi: false,
  };
  return { calls, planReplies, state };
});

vi.mock('./brain', () => ({
  routes: () => (h.state.noAi ? [] : [{ name: 'fake', url: '', key: '', body: {} }]),
  answer: async function* () {
    yield h.planReplies.shift() ?? '[]';
  },
  errorText: (e: unknown) => String((e as Error)?.message ?? e),
  pcKeys: () => ({}),
  gemmaState: async () => ({ state: 'off' }),
}));
vi.mock('./phone', () => ({
  loadLink: () => ({ address: '', key: '', cloudKey: '', standalone: true }),
}));

const mock = vi.hoisted(() => ({
  browserOpen: vi.fn(async (url: string) => {
    h.calls.push(`open ${url}`);
    return { ok: true, url, title: 'Test', error: '' };
  }),
  browserState: vi.fn(async () => ({ url: 'https://example.com/account', title: 'Account', loading: false, error: '', paused: false })),
  browserScan: vi.fn(async () => {
    h.calls.push('scan');
    return h.state.scan;
  }),
  browserText: vi.fn(async () => h.state.pageText),
  browserLoginFields: vi.fn(async () => h.state.loginFields),
  browserClick: vi.fn(async (id: number) => {
    h.calls.push(`click ${id}`);
    return { ok: true, url: 'https://example.com/account', loading: false };
  }),
  browserClickLogin: vi.fn(async () => ({ ok: true, url: 'https://example.com', loading: false })),
  browserType: vi.fn(async (id: number, text: string) => {
    h.calls.push(`type ${id} ${text}`);
    return { ok: true, url: 'https://example.com', loading: false };
  }),
  browserScroll: vi.fn(async () => ({ y: 600 })),
  browserSelect: vi.fn(async () => ({ ok: true, result: 'ok' })),
  browserUpload: vi.fn(async () => ({ ok: true, note: 'sent' })),
  browserDownloads: vi.fn(async () => [{ path: '/x/invoice.pdf', name: 'invoice.pdf' }]),
  browserScreenshot: vi.fn(async () => 'BASE64'),
  browserBack: vi.fn(async () => ({ ok: true })),
  browserSaved: vi.fn(async () => ({ accounts: h.state.accounts, approved: h.state.approved, host: 'example.com' })),
  browserApprove: vi.fn(async () => {
    h.state.approved = true;
    return { approved: true, host: 'example.com' };
  }),
  browserAutofill: vi.fn(async () => {
    h.calls.push('autofill');
    return { usernameFilled: true, passwordFilled: true, username: 'me@example.com', submitted: true, url: 'https://example.com/home', title: 'Home', loading: false };
  }),
  browserSaveLogin: vi.fn(async () => ({ saved: true })),
  browserPickFile: vi.fn(async () => ({ path: '/data/uploads/a.pdf', name: 'a.pdf' })),
  browserClose: vi.fn(async () => undefined),
}));
vi.mock('./air', async (orig) => ({ ...(await orig<Record<string, unknown>>()), ...mock }));

import { newTask, parsePlan, runTask, PLANNER_SYSTEM, type BrowserTask } from './webagent';

const ui = (over: Partial<Parameters<typeof runTask>[1]['ui']> = {}) => ({
  ask: vi.fn(async () => true),
  status: vi.fn(),
  history: vi.fn(),
  ...over,
});

beforeEach(() => {
  h.calls.length = 0;
  h.planReplies.length = 0;
  h.state.scan = [];
  h.state.loginFields = {};
  h.state.approved = false;
  h.state.accounts = [];
  h.state.pageText = 'Welcome back. Log out';
  h.state.noAi = false;
  vi.clearAllMocks();
});

describe('the planner prompt and parser', () => {
  it('tells the AI it may never see a password', () => {
    expect(PLANNER_SYSTEM).toMatch(/NEVER type or ask for a password/i);
    expect(PLANNER_SYSTEM).toMatch(/password is filled natively/i);
    expect(PLANNER_SYSTEM).toMatch(/confirm before they run/i);
  });

  it('parses a JSON plan, with or without fences and prose', () => {
    const plain = parsePlan('[{"action":"open","url":"https://a.com"},{"action":"click","target":"Sign in"},{"action":"done","text":"ok"}]');
    expect(plain.map((s) => s.action)).toEqual(['open', 'click', 'done']);
    expect(plain[0].url).toBe('https://a.com');
    expect(plain[1].target).toBe('Sign in');
    expect(plain[2].note).toBe('ok');
    const fenced = parsePlan('Here is my plan:\n```json\n[{"action":"login"}]\n```\nDone.');
    expect(fenced).toHaveLength(1);
    expect(fenced[0].action).toBe('login');
  });

  it('drops actions it cannot run and ignores nonsense', () => {
    expect(parsePlan('[{"action":"fly"},{"action":"click","target":"Go"}]').map((s) => s.action)).toEqual(['click']);
    expect(parsePlan('no plan here')).toEqual([]);
    expect(parsePlan('{not json}')).toEqual([]);
  });

  it('marks paying, submitting, deleting and publishing as sensitive', () => {
    const steps = parsePlan(
      '[{"action":"click","target":"Pay now"},{"action":"click","target":"Delete account"},{"action":"click","target":"Publish post"},{"action":"click","target":"Search"}]',
    );
    expect(steps.map((s) => !!s.sensitive)).toEqual([true, true, true, false]);
  });
});

describe('running a task', () => {
  it('logs in through the vault after the user approves the site, never typing the password', async () => {
    h.state.scan = [{ id: 1, kind: 'button', tag: 'button', type: 'button', label: 'Log out' }];
    h.state.accounts = [{ username: 'me@example.com', hasPassword: true }];
    h.planReplies.push(JSON.stringify([{ action: 'login' }, { action: 'done', text: 'You are logged in.' }]));
    const task = newTask('log in to example.com', 'https://example.com');
    const u = ui();
    await runTask(task, { signal: new AbortController().signal, ui: u });
    expect(task.status).toBe('done');
    expect(u.ask).toHaveBeenCalledWith(task, expect.stringMatching(/approved/i));
    expect(mock.browserApprove).toHaveBeenCalled();
    expect(mock.browserAutofill).toHaveBeenCalledWith(expect.stringContaining('example.com'), true);
    // no step ever carries a password
    expect(JSON.stringify(task.steps)).not.toMatch(/password/i);
    expect(task.result).toContain('logged in');
  });

  it('stops every sensitive step until the user explicitly confirms', async () => {
    h.planReplies.push(JSON.stringify([{ action: 'click', target: 'Pay now' }, { action: 'done', text: 'paid' }]));
    const task = newTask('pay the bill', 'https://example.com');
    const u = ui({ ask: vi.fn(async () => false) });
    await runTask(task, { signal: new AbortController().signal, ui: u });
    expect(u.ask).toHaveBeenCalledWith(task, expect.stringMatching(/Pay now/));
    expect(mock.browserClick).not.toHaveBeenCalled();
    expect(task.status).toBe('stopped');
  });

  it('does the sensitive step when the user says yes', async () => {
    h.state.scan = [{ id: 7, kind: 'button', tag: 'button', type: 'button', label: 'Pay now' }];
    h.planReplies.push(JSON.stringify([{ action: 'click', target: 'Pay now' }, { action: 'done', text: 'Done.' }]));
    const task = newTask('pay the bill', 'https://example.com');
    const u = ui();
    await runTask(task, { signal: new AbortController().signal, ui: u });
    expect(mock.browserClick).toHaveBeenCalledWith(7);
    expect(task.status).toBe('done');
  });

  it('pauses for CAPTCHA / one-time codes and never tries to get past them', async () => {
    h.state.scan = [{ id: 1, kind: 'text', tag: 'input', type: 'text', label: 'Enter the code' }];
    h.state.loginFields = { hasPasswordForm: true, username: [{ id: 'L1', type: 'email', autocomplete: '', name: '' }] };
    h.state.pageText = 'Enter the code we sent to your phone';
    h.state.accounts = [{ username: 'me@example.com', hasPassword: true }];
    h.state.approved = true;
    h.planReplies.push(JSON.stringify([{ action: 'login' }, { action: 'done', text: 'ok' }]));
    // After the login submit "loading" the page asks for the code: mimic a fresh page.
    const task = newTask('log in', 'https://example.com');
    const ask = vi.fn(async (_t: BrowserTask, _text: string) => true);
    const u = ui({ ask });
    await runTask(task, { signal: new AbortController().signal, ui: u });
    const asked = ask.mock.calls.map((c) => String(c[1]));
    expect(asked.some((t) => /two-step|code|verification/i.test(t))).toBe(true);
    // The app never types the code on the user's behalf.
    expect(h.calls.some((c) => c.startsWith('type '))).toBe(false);
  });

  it('asks which website when none was named', async () => {
    const task = newTask('log in to my account', '');
    const u = ui();
    await runTask(task, {
      signal: new AbortController().signal,
      ui: { ...u, askSite: vi.fn(async () => 'https://example.com') },
    });
    expect(h.calls).toContain('open https://example.com');
  });

  it('reports a clear message when there is no AI key at all', async () => {
    h.state.noAi = true;
    const task = newTask('open something', 'https://example.com');
    await runTask(task, { signal: new AbortController().signal, ui: ui() });
    expect(task.status).toBe('failed');
    expect(task.error).toMatch(/AI key/i);
  });

  it('extracts the answer from the page and finishes with it', async () => {
    h.planReplies.push(JSON.stringify([{ action: 'extract', target: 'the account name' }, { action: 'done', text: 'Your account is Example Ltd.' }]));
    h.state.pageText = 'Account: Example Ltd. Balance: 12';
    const task = newTask('find my account name', 'https://example.com');
    await runTask(task, { signal: new AbortController().signal, ui: ui() });
    expect(task.status).toBe('done');
    expect(task.result).toContain('Example Ltd');
  });
});

describe('the task object', () => {
  it('starts with no steps and a clean state', () => {
    const t: BrowserTask = newTask('do a thing', 'https://x.com');
    expect(t.steps).toEqual([]);
    expect(t.status).toBe('planned');
    expect(t.site).toBe('https://x.com');
    expect(t.id).toMatch(/-/);
  });
});
