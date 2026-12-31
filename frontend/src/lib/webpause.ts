/**
 * The pause gate for the browser task agent: a step loop waits here while the user has
 * paused, and resumes when they tap Resume or Stop.
 */
let paused = false;
let waiters: Array<() => void> = [];

export function setPaused(value: boolean): void {
  paused = value;
  if (!paused) {
    const w = waiters;
    waiters = [];
    w.forEach((f) => f());
  }
}

export function isPaused(): boolean {
  return paused;
}

/** Waits while paused; resolves at once when running, or when the signal aborts. */
export async function waitWhilePaused(signal: AbortSignal): Promise<void> {
  while (paused && !signal.aborted) {
    await new Promise<void>((resolve) => {
      waiters.push(resolve);
      signal.addEventListener('abort', () => resolve(), { once: true });
    });
  }
}
