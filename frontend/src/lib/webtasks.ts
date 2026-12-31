/**
 * The browser task manager: one running task at a time, with pause / resume / stop, a
 * short history kept on the phone, and the questions the running task needs answered
 * (approve a site, add a login, confirm something, do a CAPTCHA / code by hand).
 *
 * The UI (PhoneBrowser) subscribes with subscribe(); the voice command handler starts a
 * task with startBrowserTask() from anywhere.
 */
import { runTask, newTask, setUploadAsker, type AgentUi, type BrowserTask } from './webagent';
import { setPaused, isPaused, waitWhilePaused } from './webpause';
import { browserClose } from './air';
import { normalizeSite } from './browserCommand';

type Listener = () => void;
const listeners = new Set<Listener>();
const emit = () => listeners.forEach((l) => l());

/** Things the task wants said aloud / shown in the chat. The page subscribes with onBrowserTaskSpeech. */
type SpeechListener = (text: string) => void;
const speechListeners = new Set<SpeechListener>();
export function onBrowserTaskSpeech(fn: SpeechListener): () => void {
  speechListeners.add(fn);
  return () => speechListeners.delete(fn);
}
function speak(text: string): void {
  speechListeners.forEach((f) => {
    try { f(text); } catch { /* the page is gone */ }
  });
}

export function subscribeBrowserTasks(fn: Listener): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

const HISTORY_KEY = 'ultron.web.tasks';
const MAX_HISTORY = 30;

function loadHistory(): BrowserTask[] {
  try {
    const raw = localStorage.getItem(HISTORY_KEY);
    const arr = raw ? (JSON.parse(raw) as BrowserTask[]) : [];
    if (!Array.isArray(arr)) return [];
    // A task that was running when the app closed is not running any more.
    return arr.map((t) =>
      t.status === 'running' || t.status === 'waiting' || t.status === 'paused' || t.status === 'planned'
        ? { ...t, status: 'stopped' as const, ask: undefined }
        : t,
    );
  } catch {
    return [];
  }
}

/** Keeps the tasks newest first, without step notes for passwords (they never get here anyway). */
function saveHistory(tasks: BrowserTask[]) {
  try {
    const slim = tasks.slice(0, MAX_HISTORY).map((t) => ({
      ...t,
      // Do not keep typed values in the history if they look like a secret.
      steps: t.steps.map((s) => ({
        ...s,
        value: s.sensitive || /pass|secret|token|otp|code|card|cvv/i.test(s.target ?? '') ? undefined : s.value,
      })),
      ask: undefined,
    }));
    localStorage.setItem(HISTORY_KEY, JSON.stringify(slim));
  } catch {
    // storage full or unavailable: the task still runs, history just does not persist
  }
}

export type BrowserTaskState = {
  tasks: BrowserTask[]; // newest first; tasks[0] is the current one when a task is active
  current: BrowserTask | null;
};

let tasks: BrowserTask[] = loadHistory();
let currentId: string | null = null;
let abort: AbortController | null = null;
let askResolver: ((ok: boolean) => void) | null = null;
let siteResolver: ((site: string) => void) | null = null;
let uploadResolver: ((path: string | null) => void) | null = null;
let browserEventsBound = false;

export function browserTasksState(): BrowserTaskState {
  const current = currentId ? tasks.find((t) => t.id === currentId) ?? null : null;
  return { tasks, current };
}

function touch(task: BrowserTask) {
  task.updated = Date.now();
  const i = tasks.findIndex((t) => t.id === task.id);
  if (i < 0) tasks = [task, ...tasks];
  else tasks = tasks.map((t, k) => (k === i ? { ...task } : t));
  saveHistory(tasks);
  emit();
}

/** The phone's own events from the browser window's Stop / Pause buttons. */
function bindBrowserEvents() {
  if (browserEventsBound || typeof window === 'undefined') return;
  browserEventsBound = true;
  (window as unknown as { __airBrowserEvent?: (e: string) => void }).__airBrowserEvent = (e: string) => {
    if (e === 'stop') stopBrowserTask();
    else if (e === 'paused') pauseBrowserTask();
    else if (e === 'resumed') resumeBrowserTask();
  };
}

/** Runs a new browser task: plans, executes, reports. Resolves when it ends. */
export async function startBrowserTask(request: string, site = ''): Promise<BrowserTask> {
  bindBrowserEvents();
  stopBrowserTask(true);
  const task = newTask(request, site);
  currentId = task.id;
  tasks = [task, ...tasks.filter((t) => t.status === 'done' || t.status === 'failed' || t.status === 'stopped').slice(0, MAX_HISTORY - 1)];
  touch(task);
  setPaused(false);
  abort = new AbortController();
  const ctrl = abort;

  const ui: AgentUi = {
    ask: (t, text) => {
      // The question is shown in the task card; say it too, since the user asked by voice.
      speak(text);
      return askForAnswer(t, text);
    },
    status: (t) => touch(t),
    history: (t) => touch(t),
    approvePlan: async (t) => {
      const ok = await askForAnswer(t, 'Here is my plan. Shall I go ahead?', 'plan');
      return ok;
    },
    pause: (signal) => waitWhilePaused(signal),
    askSite: (t) =>
      new Promise<string>((resolve) => {
        siteResolver = resolve;
        t.askSite = true;
        t.askText = 'Which website should I open?';
        touch(t);
      }),
  };

  await runTask(task, { signal: ctrl.signal, ui });
  touch(task);
  emit();
  // Say the outcome (the page shows it in the chat and speaks it).
  if (task.status === 'done' && task.result) speak(task.result);
  else if (task.status === 'failed' && task.error) speak(task.error);
  else if (task.status === 'stopped') speak('I stopped the browser task.');
  return task;
}

/** Asks the user a question for the running task (shown by PhoneBrowser). */
function askForAnswer(task: BrowserTask, text: string, _kind?: string): Promise<boolean> {
  if (abort?.signal.aborted) return Promise.resolve(false);
  // A plan approval is answered by its own button pair, but the same promise channel.
  return new Promise<boolean>((resolve) => {
    askResolver = resolve;
    task.askText = text;
    task.status = 'waiting';
    touch(task);
  });
}

/** PhoneBrowser calls this with the user's answer to the current question. */
export function answerBrowserAsk(ok: boolean): void {
  const r = askResolver;
  askResolver = null;
  if (currentId) {
    const t = tasks.find((x) => x.id === currentId);
    if (t) {
      t.askText = undefined;
      if (ok) t.status = 'running';
    }
  }
  emit();
  r?.(ok);
}

/** Feeds the website address the user typed for a task that named none. */
export function answerBrowserSite(address: string): void {
  const r = siteResolver;
  siteResolver = null;
  if (currentId) {
    const t = tasks.find((x) => x.id === currentId);
    if (t) {
      t.askSite = false;
      t.askText = undefined;
    }
  }
  emit();
  const url = normalizeSite(address.trim());
  r?.(url || address.trim());
}

/** Feeds the upload picker's chosen path back to the agent. */
export function answerBrowserUpload(path: string | null): void {
  const r = uploadResolver;
  uploadResolver = null;
  r?.(path);
}

setUploadAsker(
  (task) =>
    new Promise<string | null>((resolve) => {
      uploadResolver = resolve;
      task.askText = `Choose the file for ${task.site}`;
      touch(task);
    }),
);

/** Pauses between steps, not in the middle of one: the current action finishes safely. */
export function pauseBrowserTask(): void {
  if (!currentId || isPaused()) return;
  setPaused(true);
  const t = tasks.find((x) => x.id === currentId);
  if (t && (t.status === 'running' || t.status === 'planned')) {
    t.status = 'paused';
    touch(t);
  }
  emit();
}

export function resumeBrowserTask(): void {
  if (!isPaused()) return;
  setPaused(false);
  const t = tasks.find((x) => x.id === currentId);
  if (t && t.status === 'paused') {
    t.status = 'running';
    touch(t);
  }
  emit();
}

export function isBrowserTaskPaused(): boolean {
  return isPaused();
}

/** Stops the running task. `silent` is used internally when a new task replaces it. */
export function stopBrowserTask(silent = false): void {
  if (!currentId) return;
  const t = tasks.find((x) => x.id === currentId);
  abort?.abort();
  abort = null;
  setPaused(false);
  // Let any waiting question resolve so the agent does not stay stuck.
  const r = askResolver;
  askResolver = null;
  r?.(false);
  const ur = uploadResolver;
  uploadResolver = null;
  ur?.(null);
  const sr = siteResolver;
  siteResolver = null;
  sr?.('');
  if (t && (t.status === 'running' || t.status === 'waiting' || t.status === 'paused' || t.status === 'planned')) {
    t.status = 'stopped';
    touch(t);
  }
  if (!silent) {
    currentId = null;
    emit();
  }
}

/** Closes the browser window and forgets which task was current (the history stays). */
export async function closeBrowserWindow(): Promise<void> {
  stopBrowserTask();
  currentId = null;
  emit();
  await browserClose().catch(() => undefined);
}

/** Picks a past task to look at (it is not restarted; its page is gone after the window closed). */
export function selectBrowserTask(id: string): void {
  if (currentId && tasks.some((t) => t.id === currentId && ['running', 'waiting', 'paused', 'planned'].includes(t.status))) return;
  currentId = id;
  emit();
}

export function clearBrowserHistory(): void {
  stopBrowserTask();
  tasks = [];
  currentId = null;
  try {
    localStorage.removeItem(HISTORY_KEY);
  } catch {
    // ignore
  }
  emit();
}

export type { BrowserTask };
