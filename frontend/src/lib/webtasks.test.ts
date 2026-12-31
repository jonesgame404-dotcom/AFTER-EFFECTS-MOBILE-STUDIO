import { beforeEach, describe, expect, it, vi } from 'vitest';

// The agent is replaced by a controllable fake so the store's pause/resume/stop logic is tested.
let finishTask: (() => void) | null = null;
let seenUi: { ask: (t: unknown, text: string) => Promise<boolean>; pause?: (s: AbortSignal) => Promise<void> } | null = null;
vi.mock('./webagent', () => ({
  newTask: (request: string, site: string) => ({
    id: 't1', title: request, request, site, status: 'planned', steps: [], at: 1, updated: 1,
  }),
  runTask: async (task: { status: string; result?: string; steps: unknown[] }, deps: { signal: AbortSignal; ui: never }) => {
    seenUi = deps.ui;
    task.steps = [{ id: 1, action: 'open', status: 'running' }];
    (deps.ui as { status: (t: unknown) => void }).status(task);
    await new Promise<void>((resolve) => {
      finishTask = () => {
        task.status = 'done';
        task.result = 'all done';
        resolve();
      };
      deps.signal.addEventListener('abort', () => resolve());
    });
    if (deps.signal.aborted) task.status = 'stopped';
  },
  setCredentialAsker: (fn: unknown) => {
    (globalThis as { __credAsker?: unknown }).__credAsker = fn;
  },
  setUploadAsker: () => undefined,
}));
vi.mock('./air', () => ({
  browserClose: async () => undefined,
  browserApproved: async () => undefined,
}));

import {
  answerBrowserAsk,
  browserTasksState,
  clearBrowserHistory,
  closeBrowserWindow,
  onBrowserTaskSpeech,
  pauseBrowserTask,
  resumeBrowserTask,
  startBrowserTask,
  stopBrowserTask,
  subscribeBrowserTasks,
} from './webtasks';

beforeEach(() => {
  (globalThis as { localStorage?: Storage }).localStorage = {
    getItem: () => null,
    setItem: () => undefined,
    removeItem: () => undefined,
    clear: () => undefined,
    key: () => null,
    length: 0,
  } as unknown as Storage;
  finishTask = null;
  seenUi = null;
});

describe('the browser task manager', () => {
  it('runs one task and reports its result aloud', async () => {
    const said: string[] = [];
    const off = onBrowserTaskSpeech((t) => said.push(t));
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    finishTask?.();
    const task = await p;
    off();
    expect(task.status).toBe('done');
    expect(browserTasksState().tasks[0].status).toBe('done');
    expect(browserTasksState().current?.id).toBe('t1');
    expect(said).toContain('all done');
  });

  it('pauses between steps and resumes', async () => {
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    pauseBrowserTask();
    expect(browserTasksState().current?.status).toBe('paused');
    // the pause gate really holds the agent
    const gate = seenUi!.pause!(new AbortController().signal);
    let opened = false;
    void gate.then(() => (opened = true));
    await new Promise((r) => setTimeout(r, 10));
    expect(opened).toBe(false);
    resumeBrowserTask();
    await new Promise((r) => setTimeout(r, 10));
    expect(opened).toBe(true);
    finishTask?.();
    await p;
  });

  it('stops a running task and marks it stopped', async () => {
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    stopBrowserTask();
    await p;
    expect(browserTasksState().tasks[0].status).toBe('stopped');
  });

  it('hands a question to the UI and takes the answer back', async () => {
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    const task = browserTasksState().current!;
    const answer = seenUi!.ask(task, 'Shall I pay?');
    expect(browserTasksState().current?.askText).toBe('Shall I pay?');
    expect(browserTasksState().current?.status).toBe('waiting');
    answerBrowserAsk(true);
    await expect(answer).resolves.toBe(true);
    finishTask?.();
    await p;
  });

  it('notifies subscribers and clears history', async () => {
    const seen = vi.fn();
    const off = subscribeBrowserTasks(seen);
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    finishTask?.();
    await p;
    expect(seen).toHaveBeenCalled();
    clearBrowserHistory();
    expect(browserTasksState().tasks).toEqual([]);
    off();
  });

  it('closes the browser window without losing history', async () => {
    const p = startBrowserTask('open example.com', 'https://example.com');
    await Promise.resolve();
    await Promise.resolve();
    finishTask?.();
    await p;
    await closeBrowserWindow();
    expect(browserTasksState().current).toBeNull();
    expect(browserTasksState().tasks.length).toBeGreaterThan(0);
  });
});
