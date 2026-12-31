/**
 * The AI web browser agent: takes the user's spoken request ("log in to my account and
 * download the latest invoice"), has the AI plan the steps in JSON, runs them one by one in
 * the real browser (plugin:airbrowser), reads the page back after each step, and reports.
 *
 * Rules that are enforced here, not just promised:
 *  - Passwords never enter this module. A `login` step calls browserAutofill, where native
 *    code reads the encrypted vault and types the password itself.
 *  - A site the user has not approved is never logged in to: the task pauses and asks.
 *  - Payments, purchases, official submissions, account deletion and publishing stop the
 *    task and wait for the user's explicit "yes" (confirm()).
 *  - CAPTCHA / OTP / 2FA are never bypassed. The task pauses and tells the user what to do
 *    in the browser window, then continues when they say it is done.
 */
import { answer, errorText, gemmaState, pcKeys, routes as phoneRoutes, type Route } from './brain';
import { loadLink, type PhoneLink } from './phone';
import {
  browserApprove,
  browserAutofill,
  browserClick,
  browserClickLogin,
  browserDownloads,
  browserFind,
  browserLoginFields,
  browserSaveLogin,
  browserSaved,
  browserScan,
  browserScroll,
  browserSelect,
  browserScreenshot,
  browserState,
  browserStatus,
  browserText,
  browserType,
  browserUpload,
  browserOpen,
  browserBack,
  browserSignout,
  type LoginFields,
  browserClose,
  type PageElement,
} from './air';

export type StepStatus = 'pending' | 'running' | 'done' | 'failed' | 'waiting';
export type AskKind = 'approve-site' | 'credentials' | 'confirm' | 'human' | 'upload';
export type TaskStatus = 'planned' | 'running' | 'paused' | 'waiting' | 'done' | 'failed' | 'stopped';

export type BrowserStep = {
  id: number;
  action: string;
  target?: string;
  value?: string;
  option?: string;
  path?: string;
  url?: string;
  /** The files the user picked for an upload step (never sent to the AI). */
  filePath?: string;
  status: StepStatus;
  note?: string;
  sensitive?: boolean;
};

export type BrowserTask = {
  id: string;
  title: string;
  request: string;
  site: string;
  status: TaskStatus;
  steps: BrowserStep[];
  at: number;
  updated: number;
  result?: string;
  error?: string;
  /** What the task is waiting for, when status is waiting/paused. */
  ask?: { kind: AskKind; text: string; host?: string; username?: string };
  /** Free-form question the task is waiting on (plan approval, login form, file picker). */
  askText?: string;
  /** The task needs a website address from the user before it can start. */
  askSite?: boolean;
  /** The page the task was last on (shown in the task manager). */
  url?: string;
};

export type AgentEvent = { say: string; level?: 'info' | 'error' };

/** Where the agent asks the UI (and the user) something. */
export type AgentUi = {
  ask: (task: BrowserTask, text: string) => Promise<boolean>;
  status: (task: BrowserTask) => void;
  history: (task: BrowserTask) => void;
  /** Shows the finished plan and waits for the user to approve it (optional). */
  approvePlan?: (task: BrowserTask) => Promise<boolean>;
  /** Waits while the user has paused the task (resolves when resumed or stopped). */
  pause?: (signal: AbortSignal) => Promise<void>;
  /** Asks which website to open when the request names none. Returns a URL/domain or ''. */
  askSite?: (task: BrowserTask) => Promise<string>;
};

/** Thrown when the user said no (did not confirm, did not approve): the whole task stops. */
class Stopped extends Error {
  constructor(reason: string) {
    super(reason);
  }
}

const MAX_TURNS = 24; // a long task is still bounded
const SENSITIVE =
  /pay|payment|purchase|buy now|order now|place order|checkout|subscribe|confirm and pay|delete account|deactivate|close account|publish|post publicly|submit (my |the )?(application|form|claim|return|tax)|file (my |the )?(tax|return|claim)|send (the |my )?(application|claim|message|email|report)/i;
const HUMAN_ONLY =
  /captcha|i'?m not a robot|recaptcha|hcaptcha|turnstile|verify you are human|two[- ]factor|2fa|one[- ]time|otp|we sent a code|enter the code|verification code|authenticator/i;

/** A fresh task object (steps are filled in by the planner). */
export function newTask(request: string, site: string): BrowserTask {
  const now = Date.now();
  return {
    id: `${now.toString(36)}-${Math.random().toString(36).slice(2, 8)}`,
    title: request.slice(0, 80),
    request,
    site,
    status: 'planned',
    steps: [],
    at: now,
    updated: now,
  };
}

/** The system prompt for the planner: it may only use the actions this module can run. */
export const PLANNER_SYSTEM = `You drive a real phone web browser for the user, step by step, to finish one task on a website.
Reply with ONLY a JSON array of steps, no explanation, no markdown. Each step is one object:
{"action": "...", ...}
Actions you can use:
- {"action":"open","url":"https://..."} visit a page (start with the site's main page unless the task names a page)
- {"action":"wait","ms":1500} wait for the page to settle after something loads slowly
- {"action":"scroll","px":600} scroll down (negative = up)
- {"action":"click","target":"visible text of the link or button"} click it (or {"action":"click","id":3} when you were given the id)
- {"action":"clickLogin"} click the page's sign-in / continue / submit button
- {"action":"type","target":"visible label or name of the field","value":"text to type"} fill a text field; add "enter":true to press Enter after
- {"action":"fill","target":"visible label or name of the field","value":"..."} same as type
- {"action":"select","target":"label of the dropdown","option":"visible option text"} choose an option
- {"action":"find","target":"text"} look for that text on the page (used as a check)
- {"action":"login"} log in with the user's saved password-manager login for this site (NEVER type or ask for a password any other way; the password is filled natively, you never see it)
- {"action":"check_login"} check whether the user is logged in (true when a Log out / Sign out / My account control is visible)
- {"action":"logout"} sign out of the current account (clicks Log out if there is one, then clears the session); {"action":"logout","target":"another account"} means switch accounts: log out first, then {"action":"login"}
- {"action":"download","target":"visible text of the download link or button"} click something that downloads a file
- {"action":"upload","target":"visible label of the file input","path":"<the file the user picked>"} attach a file the user chose
- {"action":"screenshot"} look at the page as an image
- {"action":"extract","target":"what to read, e.g. 'the order number and delivery date'"} read the answer from the page text
- {"action":"done","text":"what to tell the user, short and clear"} finish the task
Rules:
- Use the fewest steps. A login is ONE {"action":"login"} step, not typed fields. If the page is a login page and the user has no saved login, still emit {"action":"login"} so the user is asked for one.
- Never invent personal data (names, emails, phone numbers, addresses, card numbers). If the task needs something the user did not give you, emit {"action":"ask","text":"the question for the user"}.
- If the task involves paying, buying, submitting an official application, deleting the account or publishing something, keep those steps; the app will ask the user to confirm before they run.
- If the task names a website, open it first. If not, open the most likely site for the job (e.g. https://www.google.com/search?q=... is allowed for looking something up).
- The phone screen is small: prefer the site's own search box or direct URLs over hunting.`;

const ACTIONS = new Set([
  'open', 'wait', 'scroll', 'click', 'clickLogin', 'type', 'fill', 'select', 'find', 'login',
  'check_login', 'logout', 'download', 'upload', 'screenshot', 'extract', 'done', 'ask', 'back', 'text',
]);

/** Parses the planner's answer into steps; tolerant of prose or fences around the JSON. */
export function parsePlan(raw: string): BrowserStep[] {
  const cleaned = raw.replace(/```(?:json)?/gi, '').trim();
  const start = cleaned.indexOf('[');
  const end = cleaned.lastIndexOf(']');
  if (start < 0 || end <= start) return [];
  let arr: unknown;
  try {
    arr = JSON.parse(cleaned.slice(start, end + 1));
  } catch {
    return [];
  }
  if (!Array.isArray(arr)) return [];
  const out: BrowserStep[] = [];
  let id = 1;
  for (const item of arr) {
    if (!item || typeof item !== 'object') continue;
    const o = item as Record<string, unknown>;
    const action = String(o.action ?? '').trim();
    if (!ACTIONS.has(action)) continue;
    const str = (v: unknown) => (v === undefined || v === null ? undefined : String(v));
    const step: BrowserStep = {
      id: id++,
      action,
      status: 'pending',
    };
    const target = str(o.target);
    if (target) step.target = target.slice(0, 200);
    const value = str(o.value);
    if (value !== undefined) step.value = value.slice(0, 2000);
    if (o.option !== undefined) step.option = str(o.option)?.slice(0, 200);
    if (o.path !== undefined) step.path = str(o.path);
    if (o.url !== undefined) step.url = str(o.url)?.slice(0, 500);
    if (o.text !== undefined) step.note = str(o.text)?.slice(0, 600);
    if (o.ms !== undefined) step.value = String(Number(o.ms) || 1000);
    if (typeof o.px === 'number') step.value = String(o.px);
    if (o.enter === true) step.option = 'enter';
    step.sensitive = SENSITIVE.test(`${action} ${target ?? ''} ${value ?? ''} ${step.note ?? ''}`);
    out.push(step);
  }
  return out;
}

/** The last useful line of the step log (for the final message when the AI says nothing). */
function lastResult(results: string[]): string {
  for (let i = results.length - 1; i >= 0; i--) {
    const m = results[i].match(/^Step \d+ (?:extract|text|find) [^:]*: (.*)$/);
    if (m && m[1] && m[1].length > 2) return m[1].slice(0, 600);
  }
  return '';
}

function summarize(elements: PageElement[], limit = 60): string {
  return elements
    .slice(0, limit)
    .map((e) => {
      const bits = [`[${e.id}]`, e.kind];
      if (e.label) bits.push(JSON.stringify(e.label.slice(0, 70)));
      if (e.kind === 'text' || e.kind === 'select') bits.push(`name=${e.name || '-'}`);
      if (e.kind === 'select' && e.options?.length) bits.push(`options=${e.options.slice(0, 12).join('|')}`);
      if (e.href) bits.push(`href=${e.href.slice(0, 60)}`);
      return bits.join(' ');
    })
    .join('\n');
}

export type RunDeps = {
  signal: AbortSignal;
  ui: AgentUi;
};

/** Asks the AI for the next JSON plan (or one more step) with the given context. */
async function plan(prompt: string, signal: AbortSignal, image: string | null = null): Promise<string> {
  const link: PhoneLink = loadLink();
  const msgs = [
    { role: 'system', content: PLANNER_SYSTEM },
    { role: 'user', content: prompt },
  ];
  const gemma = (await gemmaState().catch(() => ({ state: 'off' }))).state === 'ready';
  // With a screenshot the picture-capable models are preferred; if none has a key, plain
  // text models still try (the page text was in the prompt anyway).
  const ways: Route[] = phoneRoutes(link, pcKeys(), msgs, image, gemma, { temperature: 0.1, max_tokens: 800 });
  const textOnly: Route[] = image ? phoneRoutes(link, pcKeys(), msgs, null, gemma, { temperature: 0.1, max_tokens: 800 }) : [];
  const all = [...ways, ...textOnly.filter((r) => !ways.includes(r))];
  if (!all.length) throw new Error('NO_AI');
  let lastErr: unknown = null;
  for (const r of all) {
    try {
      let text = '';
      // A model that cannot see a picture answers badly or errors: only give it the image
      // when it is one of the picture rows ("sees"), which `routes` already picked.
      for await (const delta of answer(r, msgs, ways.includes(r) ? image : null, signal)) text += delta;
      if (text.trim()) return text;
    } catch (e) {
      if (signal.aborted) throw e;
      lastErr = e;
    }
  }
  throw lastErr ?? new Error('NO_AI');
}

/** Find an element to act on: exact id, then by label/name/href (given `want`). */
function pick(elements: PageElement[], target?: string): PageElement | undefined {
  if (!target) return undefined;
  const t = target.trim().toLowerCase();
  if (/^\d+$/.test(t)) return elements.find((e) => e.id === Number(t));
  const score = (e: PageElement) => {
    const l = (e.label || '').trim().toLowerCase();
    const n = (e.name || '').toLowerCase();
    const h = (e.href || '').toLowerCase();
    if (l === t) return 100;
    if (l.startsWith(t)) return 80;
    if (l.includes(t)) return 60;
    if (t.includes(l) && l.length > 2) return 50;
    if (n === t) return 40;
    if (h.includes(t)) return 30;
    return 0;
  };
  let best: PageElement | undefined;
  let bestScore = 0;
  for (const e of elements) {
    const s = score(e);
    if (s > bestScore) {
      best = e;
      bestScore = s;
    }
  }
  return best;
}

/** Waits for a page to stop loading, then a moment for scripts to draw it. */
async function settle(signal: AbortSignal): Promise<void> {
  // Tests run against a fake browser: no real network, so no real waiting.
  const quick = import.meta.env?.MODE === 'test';
  for (let i = 0; i < 25 && !quick; i++) {
    if (signal.aborted) return;
    const st = await browserState().catch(() => null);
    if (!st || !st.loading) break;
    await new Promise((r) => setTimeout(r, 400));
  }
  if (!quick) await new Promise((r) => setTimeout(r, 700));
  await new Promise<void>((resolve) => {
    const t = setTimeout(resolve, quick ? 0 : 400);
    signal.addEventListener('abort', () => (clearTimeout(t), resolve()), { once: true });
  });
}

/** True when the page looks like the user is logged in (a logout / account control is present). */
async function looksLoggedIn(): Promise<boolean> {
  const els = await browserScan().catch(() => []);
  if (els.some((e) => /\b(log ?out|sign ?out)\b/i.test(e.label || ''))) return true;
  const txt = (await browserText().catch(() => '')).slice(0, 3000);
  if (/\b(log ?out|sign ?out)\b/i.test(txt)) return true;
  const fields = await browserLoginFields().catch((): import('./air').LoginFields => ({}));
  if (fields.hasPasswordForm) return false;
  return /\b(my account|account settings|dashboard|profile)\b/i.test(txt.slice(0, 800));
}

/**
 * Runs a whole task: plan, execute, ask the user when needed, report.
 * Calls ui.status whenever anything changes, and ui.ask for approvals, credentials, confirmations
 * and human-only steps (CAPTCHA, OTP, 2FA).
 */
export async function runTask(task: BrowserTask, deps: RunDeps): Promise<void> {
  const { signal, ui } = deps;
  const say = (t: string) => {
    task.updated = Date.now();
    // No voice hooks here: the page routes ui.events through its own speech/chat.
    ui.history(task);
  };
  const done = (result: string) => {
    task.status = 'done';
    task.result = result;
    task.updated = Date.now();
    ui.status(task);
    say(result);
  };
  const fail = (error: string) => {
    task.status = 'failed';
    task.error = error;
    task.updated = Date.now();
    ui.status(task);
  };
  const stop = () => {
    task.status = 'stopped';
    task.updated = Date.now();
    ui.status(task);
  };

  try {
    task.status = 'running';
    ui.status(task);

    // 0) No website named ("go to the website and log in"): ask which one.
    if (!task.site && !/https?:\/\//i.test(task.request) && ui.askSite) {
      const said = await ui.askSite(task);
      task.askSite = undefined;
      if (!said || signal.aborted) {
        task.status = 'stopped';
        task.updated = Date.now();
        ui.status(task);
        return;
      }
      task.site = said;
      task.updated = Date.now();
      ui.status(task);
    }

    // 1) Open the starting site first if the planner found one; otherwise open it below.
    if (task.site) {
      const r = await browserOpen(task.site);
      task.url = r.url || task.site;
      ui.status(task);
      await settle(signal);
      if (signal.aborted) return stop();
    }

    let turns = 0;
    const results: string[] = [];
    let planned = false;
    let pendingImage: string | null = null;

    // 2) Plan with the first page already on screen so the plan fits the real page.
    while (turns < MAX_TURNS) {
      if (signal.aborted) return stop();
      turns++;
      const elements = await browserScan().catch(() => []);
      const st = await browserState().catch(() => null);
      task.url = st?.url || task.url;
      const page = planned ? await browserText().catch(() => '') : '';
      const prompt = planned
        ? `Task: ${task.request}
Current page: ${task.url} — ${st?.title ?? ''}
What happened so far:
${results.slice(-8).join('\n') || '(nothing yet)'}
${page ? `Visible page text (cut):\n${page.slice(0, 2500)}\n` : ''}
Elements on this page:
${summarize(elements, 50)}
Reply with ONLY the JSON array of the remaining steps (empty array [] if the task is finished, and include a {"action":"done","text":"..."} step with the final answer).`
        : `Task: ${task.request}
Starting page: ${task.url || '(none)'} — ${st?.title ?? ''}
${page ? `Visible page text (cut):\n${page.slice(0, 1500)}\n` : ''}
Elements on this page:
${summarize(elements, 40)}
Reply with ONLY the JSON array of steps to do this task from here.`;
      const shot = pendingImage;
      pendingImage = null;
      const planText = await plan(
        shot && planned ? `${prompt}\n(A screenshot of the page is attached: look at it before deciding the next steps.)` : prompt,
        signal,
        shot,
      );
      if (signal.aborted) return stop();
      const steps = parsePlan(planText);
      if (!steps.length) {
        if (!planned) {
          // The planner said nothing usable before anything ran: say so plainly.
          fail('The AI could not work out the steps for this page. Try saying it in a slightly different way.');
          return;
        }
        // After work was done, an empty plan means the task is finished.
        const summary = [...task.steps].reverse().find((x) => x.action === 'extract' || x.action === 'text')?.note;
        done(summary || lastResult(results) || 'Finished.');
        return;
      }
      // Only keep the new steps that are still pending (the first plan becomes the visible plan).
      if (!planned) {
        task.steps = steps;
        planned = true;
        ui.status(task);
        if (ui.approvePlan) {
          const approved = await ui.approvePlan(task);
          if (!approved || signal.aborted) {
            task.status = 'stopped';
            task.updated = Date.now();
            ui.status(task);
            return;
          }
        }
      } else {
        // Append new steps after the finished ones (the plan can change after a page loads).
        const base = task.steps.length;
        task.steps = [...task.steps, ...steps.map((s) => ({ ...s, id: base + s.id }))];
        ui.status(task);
      }

      // Run every pending step this plan produced, in order.
      for (const step of task.steps.filter((s) => s.status === 'pending')) {
        if (signal.aborted) return stop();
        if (ui.pause) await ui.pause(signal);
        if (signal.aborted) return stop();
        step.status = 'running';
        ui.status(task);
        let out = '';
        try {
          out = await runStep(task, step, { signal, ui, elements, setImage: (img) => (pendingImage = img) });
        } catch (e) {
          if (signal.aborted) return stop();
          step.status = 'failed';
          step.note = errorText(e);
          ui.status(task);
          if (e instanceof Stopped) {
            // The user chose not to go on: stop the task there, do not retry around it.
            task.status = 'stopped';
            task.updated = Date.now();
            ui.status(task);
            return;
          }
          results.push(`Step "${step.action} ${step.target ?? ''}" failed: ${errorText(e)}`);
          // Let the AI recover once: it sees the failure and the new page on the next turn.
          await settle(signal);
          if (signal.aborted) return stop();
          break;
        }
        step.status = 'done';
        if (out) step.note = out.slice(0, 400);
        results.push(`Step ${step.id} ${step.action} ${step.target ?? ''}: ${out || 'ok'}`);
        task.url = (await browserState().catch(() => null))?.url || task.url;
        ui.status(task);
        if (step.action === 'done') {
          done(step.note || out || 'Task finished.');
          return;
        }
        // After acting on the page, let it react before reading it again.
        if (['click', 'type', 'fill', 'clickLogin', 'login', 'open', 'select', 'download', 'back'].includes(step.action)) {
          await settle(signal);
          if (signal.aborted) return stop();
        }
      }
      // If the plan contained no "done" step and nothing is pending, ask the AI to finish up.
      if (!task.steps.some((s) => s.status === 'pending') && task.steps[task.steps.length - 1]?.action !== 'done') {
        results.push('All planned steps ran. Check the page and reply with a done step or the next steps.');
        continue;
      }
    }
    if (task.status === 'running') done(results[results.length - 1]?.replace(/^Step \d+ \w+ ?/, '') || 'Finished.');
  } catch (e) {
    if (signal.aborted) return stop();
    const msg = errorText(e);
    if (msg === 'NO_AI')
      fail('The browser needs an AI key. Add one free key in Settings → AI keys, and try again.');
    else fail(`The task stopped: ${msg}`);
  }
}

type StepCtx = { signal: AbortSignal; ui: AgentUi; elements: PageElement[]; setImage: (img: string | null) => void };

/** Asks the user through the task's `ask` field. Returns their decision. */
async function askUser(task: BrowserTask, ctx: StepCtx, ask: NonNullable<BrowserTask['ask']>): Promise<boolean> {
  task.ask = ask;
  task.status = 'waiting';
  task.updated = Date.now();
  ctx.ui.status(task);
  let ok = false;
  try {
    ok = await ctx.ui.ask(task, ask.text);
  } finally {
    task.ask = undefined;
    task.status = 'running';
    task.updated = Date.now();
    ctx.ui.status(task);
  }
  return ok;
}

/** Runs one step against the real browser. Returns a short note for the task log. */
async function runStep(task: BrowserTask, step: BrowserStep, ctx: StepCtx): Promise<string> {
  const { signal, ui } = ctx;
  const host = (() => {
    try {
      return new URL(task.url || task.site).host.replace(/^www\./, '');
    } catch {
      return task.site;
    }
  })();

  // Confirm every sensitive action before doing it (paying, submitting, deleting, publishing).
  if (step.sensitive && step.action !== 'done') {
    const ok = await askUser(task, ctx, {
      kind: 'confirm',
      text: `About to ${step.target ? `${step.action} “${step.target}”` : step.action}${step.value ? ` with “${step.value.slice(0, 80)}”` : ''}. This looks like it pays, submits or changes something important. Do it?`,
    });
    if (!ok || signal.aborted) {
      throw new Stopped('You did not confirm, so I stopped before that step.');
    }
  }

  switch (step.action) {
    case 'open': {
      const url = step.url || (/^https?:/.test(step.target ?? '') ? step.target! : undefined);
      if (!url) return 'no url to open';
      const r = await browserOpen(url);
      task.url = r.url || url;
      return `opened ${task.url}`;
    }
    case 'wait': {
      const ms = Math.min(Math.max(Number(step.value) || 1500, 200), 15_000);
      await new Promise((r) => setTimeout(r, ms));
      return `waited ${ms}ms`;
    }
    case 'scroll': {
      const px = Number(step.value ?? 600) || 600;
      const r = await browserScroll(px);
      return `scrolled to y=${r.y}`;
    }
    case 'back': {
      const r = await browserBack().catch(() => ({ ok: false }));
      return r.ok ? 'went back a page' : 'there was no page to go back to';
    }
    case 'done': {
      return step.note || 'done';
    }
    case 'screenshot': {
      const img = await browserScreenshot();
      if (!img) return 'no screenshot (page not ready)';
      // The picture goes to the AI's next look at the page (if it can see pictures).
      // It is never stored in the task history.
      ctx.setImage(img);
      return `screenshot taken (${Math.round(img.length / 1024)} KB)`;
    }
    case 'click': {
      let el = pick(ctx.elements, step.target);
      if (el) {
        // The page may have moved on since this turn's scan: a stale id clicks the wrong
        // thing or nothing. Re-find by label before clicking when the id looks old.
        const fresh = pick(await browserScan().catch(() => []), step.target);
        if (fresh) el = fresh;
      } else el = pick(await browserScan().catch(() => []), step.target);
      if (!el) throw new Error(`I could not find “${step.target ?? ''}” on the page`);
      const r = await browserClick(el.id);
      task.url = r.url || task.url;
      if (!r.ok) throw new Error(`“${step.target}” could not be clicked (it may have gone from the page)`);
      return `clicked “${el.label || step.target}”`;
    }
    case 'clickLogin': {
      const r = await browserClickLogin();
      task.url = r.url || task.url;
      return r.ok ? 'clicked the sign-in button' : 'no sign-in button found';
    }
    case 'type':
    case 'fill': {
      if (step.sensitive) {
        const ok = await askUser(task, ctx, {
          kind: 'confirm',
          text: `Type “${step.value?.slice(0, 60) ?? ''}” into “${step.target ?? 'the field'}”?`,
        });
        if (!ok || signal.aborted) throw new Stopped('You did not confirm, so I stopped.');
      }
      const el = pick(await browserScan().catch(() => []), step.target) || pick(ctx.elements, step.target);
      if (!el) throw new Error(`I could not find the field “${step.target ?? ''}” on the page`);
      const r = await browserType(el.id, step.value ?? '', step.option === 'enter');
      if (!r.ok) throw new Error(`could not type into “${step.target}”`);
      task.url = r.url || task.url;
      return `typed into “${el.label || el.name || step.target}”`;
    }
    case 'select': {
      const el = pick(ctx.elements, step.target) || pick(await browserScan().catch(() => []), step.target);
      if (!el) throw new Error(`I could not find the dropdown “${step.target ?? ''}”`);
      const r = await browserSelect(el.id, step.option ?? step.value ?? '');
      return r.ok ? `chose “${step.option ?? step.value}”` : `option “${step.option ?? step.value}” not found`;
    }
    case 'find': {
      const t = (step.target ?? '').toLowerCase();
      const txt = (await browserText()).toLowerCase();
      const found = !!t && txt.includes(t);
      if (!found) throw new Error(`“${step.target}” is not on the page`);
      return `found “${step.target}” on the page`;
    }
    case 'text': {
      const t = await browserText();
      return t.slice(0, 300);
    }
    case 'extract': {
      const txt = await browserText();
      return `page text (for the answer): ${txt.slice(0, 2500)}`;
    }
    case 'download': {
      const before = await browserDownloads();
      if (step.target) {
        const el = pick(ctx.elements, step.target) || pick(await browserScan().catch(() => []), step.target);
        if (el) await browserClick(el.id);
      }
      // Wait for the file to land (a download is a network transfer).
      for (let i = 0; i < 20; i++) {
        await new Promise((r) => setTimeout(r, 700));
        if (signal.aborted) throw new Error('stopped');
        const now = await browserDownloads();
        if (now.length > before.length) return `downloaded ${now[now.length - 1].name} to ${now[now.length - 1].path}`;
      }
      return 'the download started (check the browser’s notification / the Files app)';
    }
    case 'upload': {
      // Only a file the user picked in this app may be uploaded: ask which.
      const path = step.filePath || step.path || (await askForUpload(task, ctx, step));
      if (!path) throw new Stopped('No file was chosen, so I did not upload anything.');
      step.filePath = path;
      const el = pick(ctx.elements, step.target) || pick(await browserScan().catch(() => []), step.target);
      if (!el) throw new Error(`I could not find the file input “${step.target ?? ''}”`);
      const r = await browserUpload(el.id, path);
      if (!r.ok) throw new Error(r.note || 'the upload did not start');
      return `attached ${path.split('/').pop()}`;
    }
    case 'login': {
      // Sign-in may have moved to a single sign-on host (accounts.google.com etc.). The
      // user's yes is for the site they asked about, and the saved login is the one for
      // that site: look it up by the task's own website, not by wherever it redirected.
      const site = task.site || task.url || '';
      const saved = await browserSaved(site);
      if (!saved.approved) {
        const ok = await askUser(task, ctx, {
          kind: 'approve-site',
          host: saved.host || host,
          text: `Log in to ${saved.host || host} using your saved password? You have not approved this site before.`,
        });
        if (!ok || signal.aborted) throw new Stopped('You did not allow this site, so I did not log in.');
        await browserApprove(site);
      }
      // A login must exist for the site, or the user has to give one (we never ask the AI).
      // The UI shows the username/password form and stores it in the vault itself; this only
      // learns whether it is there now.
      const again = await browserSaved(site);
      if (!again.accounts.some((a) => a.hasPassword)) {
        const ok = await askUser(task, ctx, {
          kind: 'credentials',
          host: again.host || host,
          text: `There is no saved login for ${again.host || host}. Add it now? It is stored encrypted on this phone and never shown to the AI.`,
        });
        if (!ok || signal.aborted) throw new Stopped('No login was saved, so I did not log in.');
        const now = await browserSaved(site);
        if (!now.accounts.some((a) => a.hasPassword)) throw new Stopped('No login was saved, so I did not log in.');
      }
      // Fill natively and submit. The password stays in native code, never in JS.
      // Some sites split the login in two screens (email first, then password): after the
      // first screen submits, fill again on whichever screen comes up.
      let r = await browserAutofill(site, true);
      task.url = r.url || task.url;
      if (!r.usernameFilled && !r.passwordFilled) {
        throw new Error('this page has no login form the browser could fill');
      }
      await settle(signal);
      for (let round = 0; round < 2; round++) {
        if (signal.aborted) throw new Stopped('stopped');
        const f = await browserLoginFields().catch((): LoginFields => ({}));
        if (!f.hasPasswordForm) break;
        if (!r.submitted && !r.passwordFilled) break;
        // The password field is still there because the form only wanted the email so far.
        const again = await browserAutofill(site, true).catch(() => null);
        if (!again) break;
        if (again.usernameFilled || again.passwordFilled) {
          r = again;
          task.url = r.url || task.url;
        }
        await settle(signal);
      }
      const tf = await browserLoginFields().catch((): LoginFields => ({}));
      const txt = await browserText().catch(() => '');
      if (HUMAN_ONLY.test(txt.slice(0, 2500)) || HUMAN_ONLY.test((await browserState().catch(() => null))?.title ?? '')) {
        const ok = await askUser(task, ctx, {
          kind: 'human',
          text: `${saved.host || host} is asking for a code or verification (two-step login). I will never bypass it. Complete it in the browser window, then tap Continue.`,
        });
        if (!ok || signal.aborted) throw new Stopped('The verification was not completed, so I stopped.');
        return `signed in to ${saved.host || host} as ${r.username} (verification done by you)`;
      }
      if (tf.hasPasswordForm) throw new Error('the login did not go through (the password form is still showing)');
      return `signed in to ${saved.host || host} as ${r.username}`;
    }
    case 'logout': {
      const r = await browserSignout(task.url || task.site);
      task.url = r.url || task.url;
      return r.clickedControl
        ? `logged out of ${host}`
        : `cleared the session for ${host}`;
    }
    case 'check_login': {
      const on = await looksLoggedIn();
      return on ? 'the user is logged in' : 'NOT logged in (no log out / account control on the page)';
    }
    case 'ask': {
      const ok = await askUser(task, ctx, { kind: 'human', text: step.note || 'The task needs an answer from you.' });
      if (!ok) throw new Stopped('You stopped the task.');
      return 'you answered';
    }
    default:
      throw new Error(`unknown step ${step.action}`);
  }
}

/** Asks the user to pick a file for an upload step. The picker lives in the UI. */
let uploadAsker: ((task: BrowserTask) => Promise<string | null>) | null = null;
export function setUploadAsker(fn: (task: BrowserTask) => Promise<string | null>): void {
  uploadAsker = fn;
}
async function askForUpload(task: BrowserTask, _ctx: StepCtx, _step: BrowserStep): Promise<string | null> {
  return uploadAsker ? uploadAsker(task) : null;
}

/** Remember a login from the UI after the user approved the site. The password goes straight to the vault. */
export async function rememberLogin(url: string, username: string, password: string): Promise<void> {
  const s = await browserSaved(url);
  if (!s.approved) await browserApprove(url);
  await browserSaveLogin(url, username, password);
}

export { browserClose };
