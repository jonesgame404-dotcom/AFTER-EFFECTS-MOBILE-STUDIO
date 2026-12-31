/**
 * Runs a Chrome job (v2.2.0) from a voice/text command, on the Android app only.
 *
 * Two ways, always honest about which one ran:
 *  1. Pilot allowed (Android Accessibility): ChromePlugin → PilotService.chrome() drives the real
 *     Chrome screen — launches Chrome by package, searches Google, reads results, opens the
 *     official site, finds the login page. Progress states arrive as they really happen.
 *  2. Pilot off or unavailable: the app opens the real Google results / address in the browser
 *     with an ACTION_VIEW intent and says exactly that — it does not claim it logged in.
 *
 * Chrome missing or disabled: says so, and offers the browsers this phone does have.
 */
import {
  bindChromeEvents,
  chromeHalt,
  chromeIntent,
  chromeJob,
  chromeOpeningLine,
  chromeStatus,
  chromeView,
  type ChromeIntent,
  type ChromeStage,
} from './chromeCommand';
import { onNativePhone } from './phone';

export type ChromeResult = { said: string; stage: ChromeStage };

const pilotOffLine = (chrome: string) =>
  `I opened ${chrome || 'Chrome'} with the Google results for you. To have me search, pick the official site and open the login page by myself, switch on Pilot in Settings, Privacy & permissions — I only drive when you ask, and STOP ends it.`;

/** Does the Chrome job and returns what to say. Never throws. */
export async function runChrome(intent: ChromeIntent, signal?: AbortSignal): Promise<ChromeResult> {
  bindChromeEvents();
  if (!onNativePhone()) return { said: 'Chrome control only works on the Android app.', stage: 'failed' };
  const st = await chromeStatus();
  // No browser at all, or Chrome asked for and missing/disabled.
  if (!st.browsers.length) {
    const said = st.whyNoChrome || 'No browser is installed on this phone, so I can’t search the web.';
    return { said, stage: 'failed' };
  }
  const pkg = st.chrome || st.browsers[0].pkg;
  const label = st.chromeLabel || st.browsers[0].label;

  if (!st.piloting) {
    // Without Accessibility, the real Google page still opens; we never pretend more happened.
    if (signal?.aborted) return { said: 'Stopped.', stage: 'stopped' };
    try {
      await chromeView(intent.query, intent.url, intent.kind === 'open' ? 'open' : 'search', pkg);
    } catch {
      return { said: `I couldn’t open ${label}. Try opening it once yourself, then ask me again.`, stage: 'failed' };
    }
    if (intent.kind === 'open' && intent.url) return { said: `I opened ${intent.url.replace(/^https?:\/\/(www\.)?/i, '')} in ${label}. For me to find the login page myself, switch on Pilot in Settings.`, stage: 'done' };
    const what = intent.query || intent.url.replace(/^https?:\/\/(www\.)?/i, '');
    return { said: pilotOffLine(label) + ` I searched Google for “${what}”.`, stage: 'done' };
  }

  // Pilot is on: drive the real Chrome screen.
  const onAbort = () => void chromeHalt();
  signal?.addEventListener('abort', onAbort);
  try {
    const r = await chromeJob(intent.query, intent.url, intent.kind, pkg);
    const said = r?.said || 'Chrome finished, but I didn’t get an answer.';
    return { said, stage: stageOf(said) };
  } catch (e) {
    const msg = String((e as Error)?.message ?? e);
    if (msg.includes('pilot-off')) return { said: 'Pilot is switched off in Android’s settings, so I couldn’t drive Chrome.', stage: 'failed' };
    return { said: `Chrome automation hit a problem${msg ? ` (${msg})` : ''}, so I stopped.`, stage: 'failed' };
  } finally {
    signal?.removeEventListener('abort', onAbort);
  }
}

/**
 * The real end state, read from what the job said. Order matters: the login-required message
 * mentions "Press STOP when you're done", which is not a stop, and a failure message can mention
 * a login page it could not find.
 */
export function stageOf(said: string): ChromeStage {
  // The job's own stop line (PilotService.halt) first: "I'm already doing something. Press STOP first."
  // is a refusal, not a stop.
  if (/^You pressed STOP/i.test(said) || /^Stopped\b/i.test(said)) return 'stopped';
  if (/couldn.t|could not|can.t|cannot|unavailable|didn.t open|didn't open|didn.t stay|no results|isn.t installed|is disabled|no browser|already doing|robot check|one-time code/i.test(said)) {
    if (/robot check|CAPTCHA|one-time code/i.test(said)) return 'otp-required';
    return 'failed';
  }
  if (/login page|type your email or mobile|enter your email/i.test(said)) return 'login-required';
  return 'done';
}

export type ChromeHandled = { line: string; result: Promise<ChromeResult> } | null;

/**
 * The sentence starts a Chrome job, or it does not. Returns the opening line (to announce now)
 * and the promise with the real outcome (to announce when it ends).
 */
export function startChrome(said: string, signal?: AbortSignal): ChromeHandled {
  if (!onNativePhone()) return null;
  const intent = chromeIntent(said);
  if (!intent) return null;
  return {
    line: chromeOpeningLine(intent),
    result: runChrome(intent, signal),
  };
}

