/**
 * Chrome voice commands (v2.2.0): "Open Chrome and search Sabarimala online booking website and login".
 *
 * Turns what was said (English, Kannada, Hindi or a mix) into one structured browser job:
 *   { kind: 'search' | 'open' | 'login' | 'search-login', query, url, title }
 *
 * It never answers the sentence itself: it only decides whether it is a Chrome/browser job and
 * what the words ask for. A job runs on the real Chrome screen (ChromePlugin -> PilotService.chrome),
 * or, when Pilot is off, opens the real Google results through an ACTION_VIEW intent.
 */
import { invoke } from '@tauri-apps/api/core';

export type ChromeGoal = 'search' | 'open' | 'login' | 'search-login';
export type ChromeIntent = {
  kind: ChromeGoal;
  /** What to search Google for ('' when a direct address was given). */
  query: string;
  /** A direct web address, when the user named one ("open sabarimalatemple.in"). */
  url: string;
  /** A short name for the task ("Sabarimala online booking"). */
  title: string;
};

/** Leading "hey Ultron, please..." noise and trailing punctuation. */
const FILLER =
  /^[^\p{L}\p{M}\p{N}]*((?:hey|ok|okay|hi)\s+)?(?:ultron[\s,.!]+)?(?:(?:please|can you|could you|will you|would you)\s+)*|(?:[\s,]+(?:please|ultron|sir|madam))*[^\p{L}\p{M}\p{N}]*$/giu;
/** "on my phone", "on the phone", as opposed to a linked PC. */
const ON_PHONE = /\s+(?:on|in) (?:my |the |this )?(?:phone|mobile)$/iu;

export const cleanSaid = (said: string): string =>
  said.replace(/’/g, "'").replace(FILLER, '').replace(/[\s.!?।]+$/u, '').trim();

// ---- Kannada (KN) and Hindi (HI) words used by spoken commands. Native scripts only.
const KN = {
  open: /ತೆರೆಯಿರಿ|ತೆರೆದು|ತೆರೆಯುವುದು|ಓಪನ್|ತೆರೆ/u,
  search: /ಹುಡುಕಿ|ಹುಡುಕುವುದು|ಹುಡುಕು|ಸರ್ಚ್|ಶೋಧಿಸಿ/u,
  login: /ಲಾಗಿನ್|ಸೈನ್\s*ಇನ್|ಲಾಗ್\s*ಇನ್/u,
  chrome: /ಕ್ರೋಮ್|ಕ್ರೋಮ|ಬ್ರೌಸರ್/u,
  site: /ವೆಬ್\s*ಸೈಟ್|ವೆಬ್ಸೈಟ್|ಸೈಟ್|ಜಾಲತಾಣ/u,
};
const HI = {
  open: /खोलो|खोल दो|खोलिए|खोलकर|ओपन\s*करो|खोल/u,
  search: /ढूंढो|ढूँढो|ढूंढिए|खोजो|खोजिए|खोज|सर्च/u,
  login: /लॉग\s*इन|लॉगिन|लॉगइन|साइन\s*इन/u,
  chrome: /क्रोम|क्रम|क्रौम|ब्राउज़र|ब्राउजर/u,
  site: /वेबसाइट|वेब\s*साइट|साइट|जालस्थल/u,
};
// Romanised Hinglish / Kanglish words speech recognition often returns instead of native script.
const ROMAN = {
  open: /\b(?:kholo|khol|kholiye|khol\s+do|tere?yiri|thereyiri|open\s+karo|on\s+karo)\b/i,
  search: /\b(?:dhundo|dhoondo|dhondho|dhunde|khojo|khoje|hudukiri|huduku|hudki|search\s+karo|hudku)\b/i,
  login: /\b(?:login\s+karo|log\s*in\s+karo|sign\s*in\s+karo|login\s+maadi|login\s+maad(u|i)|signin\s+maadi)\b/i,
  chrome: /\b(?:chrome|chromium|google\s+chrome|browser|web\s+browser|chrome\s+me[in]?|chrom\s+me[in]?)\b/i,
  site: /\b(?:website|web\s+site|site|portal|web\s*page)\b/i,
};

/** Words naming the browser itself. Chrome and "browser" mean the same job. */
function namesChrome(t: string): boolean {
  return /\b(?:chrome|chromium|google chrome)\b/i.test(t) || KN.chrome.test(t) || HI.chrome.test(t) || ROMAN.chrome.test(t);
}

function hasOpen(t: string): boolean {
  return /\b(?:open|launch|start|go to|goto|visit|load)\b/i.test(t) || KN.open.test(t) || HI.open.test(t) || ROMAN.open.test(t);
}
function hasSearch(t: string): boolean {
  return /\b(?:search(?: for)?|google|look up|look for|find)\b/i.test(t) || KN.search.test(t) || HI.search.test(t) || ROMAN.search.test(t);
}
function hasLogin(t: string): boolean {
  return /\b(?:log ?in|login|sign ?in|signin)\b/i.test(t) || KN.login.test(t) || HI.login.test(t) || ROMAN.login.test(t);
}

/** A web address said out loud ("x dot com") as https://..., or ''. */
export function chromeUrl(spoken: string): string {
  const s = spoken
    .replace(/\s+dot\s+com\b/gi, '.com')
    .replace(/\s+dot\s+in\b/gi, '.in')
    .replace(/\s+dot\s+org\b/gi, '.org')
    .replace(/\s+dot\s+net\b/gi, '.net')
    .replace(/\s+dot\s+gov\s+in\b/gi, '.gov.in')
    .replace(/\s+dot\s+co\s+in\b/gi, '.co.in')
    .replace(/\s+dot\s+/gi, '.');
  const m = s.match(/https?:\/\/[^\s,;]+|\b(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:gov\.in|nic\.in|co\.in|org\.in|ac\.in|com|in|org|net|io|co|info)(?:\/[^\s,;]*)?/i);
  if (!m) return '';
  const raw = m[0].replace(/[.,;!?।)»"']+$/u, '');
  return /^https?:\/\//i.test(raw) ? raw : `https://${raw.replace(/^www\./i, '')}`;
}

// Single scaffolding words (whole tokens). Only used in the leading part (before the search verb)
// and for trimming ends of the phrase, never for real words in the middle of the query.
const SCAFFOLD = new Set([
  'open', 'launch', 'start', 'go', 'goto', 'visit', 'load', 'search', 'searching', 'google', 'look', 'up',
  'for', 'find', 'the', 'a', 'an', 'and', 'then', 'also', 'please', 'of', 'on', 'in', 'to', 'with', 'using',
  'chrome', 'chromium', 'browser', 'web', 'website', 'webpage', 'site', 'portal', 'page', 'app', 'log', 'login',
  'sign', 'signin', 'into', 'my', 'me', 'can', 'you', 'could', 'will', 'would', 'ultron', 'hey', 'ok', 'okay',
  'kholo', 'khol', 'do', 'kholiye', 'karo', 'kar', 'kro', 'kardo', 'aur', 'phir', 'fir', 'mein', 'par', 'ko', 'se',
  'dhundo', 'dhoondo', 'dhondho', 'dhunde', 'khojo', 'khoje', 'huduku', 'hudkiri', 'hudki', 'searching',
  'karna', 'kijiye', 'maadi', 'maadu', 'madi', 'tere', 'theyiri', 'thereyiri', 'me',
  'ತೆರೆಯಿರಿ', 'ತೆರೆದು', 'ತೆರೆಯುವುದು', 'ತೆರೆ', 'ಓಪನ್', 'ಮಾಡಿ', 'ಮಾಡು', 'ಕ್ರೋಮ್', 'ಕ್ರೋಮ', 'ಬ್ರೌಸರ್',
  'ವೆಬ್ಸೈಟ್', 'ವೆಬ್', 'ಸೈಟ್', 'ಜಾಲತಾಣ', 'ಹುಡುಕಿ', 'ಹುಡುಕು', 'ಹುಡುಕುವುದು', 'ಸರ್ಚ್', 'ಶೋಧಿಸಿ',
  'ಲಾಗಿನ್', 'ಲಾಗ್', 'ಸೈನ್', 'ಇನ್', 'ಮತ್ತು', 'ನಂತರ', 'ಗೂಗಲ್', 'ಅನ್ನು', 'ಗೆ', 'ಆನ್‌ಲೈನ್', 'ಅಧಿಕೃತ',
  'खोलो', 'खोल', 'दो', 'खोलिए', 'खोलकर', 'ओपन', 'करो', 'कर', 'कीजिए', 'और', 'फिर', 'फ़िर', 'सर्च', 'खोजो',
  'खोज', 'खोजिए', 'ढूंढो', 'ढूँढो', 'ढूंढिए', 'क्रोम', 'क्रम', 'क्रौम', 'ब्राउज़र', 'ब्राउजर', 'वेबसाइट',
  'वेब', 'साइट', 'जालस्थल', 'लॉगिन', 'लॉग', 'लॉगइन', 'इन', 'साइन', 'साइनइन', 'गूगल', 'को', 'पर', 'का',
  'की', 'के', 'में', 'से', 'ऑनलाइन', 'ऑनलाईन', 'आधिकारिक',
]);
// Words that mark where the search verb is: the query starts right after them (English / Kannada / Hindi).
const VERB = new RegExp(
  [
    'search\\s+karo', 'search\\s+kijiye', 'search\\s+karna', 'search\\s+maadi', 'google\\s+karo',
    'search(?:ing)?(?:\\s+(?:the\\s+web|google|online))?(?:\\s+for)?', 'google', 'look\\s+up(?:\\s+for)?', 'look\\s+for', 'find',
    'dhundo', 'dhoondo', 'dhondho', 'dhunde', 'khojo', 'khoje', 'huduku', 'hudkiri', 'hudki',
    '(?:ಹುಡುಕಿ|ಹುಡುಕು|ಹುಡುಕುವುದು|ಸರ್ಚ್(?:\\s*ಮಾಡಿ)?|ಶೋಧಿಸಿ)',
    '(?:ढूंढो|ढूँढो|ढूंढिए|खोजो|खोजिए|खोज|सर्च(?:\\s*करो)?|हुडुकी)',
  ].join('|'),
  'iu',
);
// The login part of a job: from "login / लॉगिन / ಲಾಗಿನ್ / login karo" (with its joiner) to the end.
const LOGIN_WORD = '(?:log\\s*in|login|sign\\s*in|signin|ಲಾಗಿನ್|ಸೈನ್\\s*ಇನ್|ಲಾಗ್\\s*ಇನ್|लॉग\\s*इन|लॉगिन|लॉगइन|साइन\\s*इन)';
const LOGIN_VERB = '(?:(?:ಮಾಡಿ|ಮಾಡು|करो|कर|कीजिए|karo|kar\\s*do|kro|maadi|maadu)\\s*)?';
const LOGIN_FROM = new RegExp('(?:^|[\\s,.]+)(?:(?:and|then|also|and\\s+then|aur|phir|fir|ಮತ್ತು|ನಂತರ|और|फिर)\\s+)?' + LOGIN_WORD + '(?:\\s+(?:to|into|on|in|to\\s+it))?' + LOGIN_VERB + '[\\s\\S]*$', 'iu');
const SITE_TAIL_TOKENS = new Set([
  'website', 'websites', 'site', 'sites', 'portal', 'webpage', 'webpage', 'page', 'web', 'official', 'online',
  'ವೆಬ್ಸೈಟ್', 'ವೆಬ್', 'ಸೈಟ್', 'ಜಾಲತಾಣ', 'ವೆಬ්ಸೈಟ್', 'ಅಧಿಕೃತ', 'ಆನ್ಲೈನ್', 'ಆನ್ಲೈನ್',
  'वेबसाइट', 'वेब', 'साइट', 'जालस्थल', 'वेबसाइट', 'आधिकारिक', 'ऑनलाइन', 'ऑनलाईन',
]);

const isScaffold = (w: string): boolean => {
  const bare = w.toLowerCase().replace(/[\u200c\u200d]/g, '').replace(/[,.;:!?।]+$/u, '');
  return !bare || SCAFFOLD.has(bare) || SITE_TAIL_TOKENS.has(bare);
};
const trimTail = (words: string[]): string[] => {
  const out = [...words];
  while (out.length && isScaffold(out[out.length - 1])) out.pop();
  return out;
};
const stripLead = (words: string[]): string[] => {
  let i = 0;
  while (i < words.length && isScaffold(words[i])) i++;
  return words.slice(i);
};
const tokens = (t: string): string[] => t.split(/\s+/).filter(Boolean);

/** The search phrase: what the user wants searched, without the command scaffolding. */
export function searchPhrase(said: string): string {
  let t = cleanSaid(said).replace(ON_PHONE, '').trim();
  const url = chromeUrl(t);
  if (url) {
    const bare = url.replace(/^https?:\/\//i, '').replace(/^www\./i, '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    t = t.replace(new RegExp(`(?:https?:\\/\\/)?(?:www\\.)?${bare}`, 'i'), ' ');
  }
  t = t.replace(/\s+/g, ' ').trim();
  // 1) Drop the login part (it is a separate goal, not part of the query).
  t = t.replace(LOGIN_FROM, '').trim();
  // 2) If there is a search verb, the query is what follows it; a verb at the end
  //    ("... ಹುಡುಕಿ", "search karo") puts the query before it.
  let words: string[];
  const m = VERB.exec(t);
  if (m) {
    const after = trimTail(tokens(t.slice(m.index + m[0].length)));
    const before = trimTail(tokens(t.slice(0, m.index)));
    words = stripLead(after.length ? after : before);
  } else {
    // No verb: drop the leading scaffolding ("open Chrome and ...", "chrome me ...").
    words = stripLead(trimTail(tokens(t)));
  }
  // 3) Trim any scaffolding left at the front ("for booking tickets", "the best ...").
  while (words.length) {
    const low = words[0].toLowerCase().replace(/[,.;:!?।]+$/u, '');
    if (['for', 'about', 'on', 'of', 'in', 'to', 'and', 'then', 'also', 'please', 'the', 'a', 'an'].includes(low)) words.shift();
    else break;
  }
  return words.join(' ').replace(/[,.!?।;:]+$/u, '').trim();
}

/**
 * The Chrome job this sentence asks for, or null when it is not a Chrome command.
 * It must name Chrome (or a browser) so the app's other handlers keep their sentences.
 * Works in English, Kannada, Hindi and mixed speech.
 */
export function chromeIntent(said: string): ChromeIntent | null {
  if (!said || said.length > 400) return null;
  const cleaned = cleanSaid(said).replace(ON_PHONE, '').trim();
  if (cleaned.length < 4) return null;
  const t = cleaned;
  // Phone-control and app commands keep their own handlers.
  if (/\b(?:set|create|make) (?:an |my )?alarm\b|wake me|\b(?:flash ?light|torch)\b|\bvolume\b|\bremind me\b|\bcall\b|\btext\b|\bsms\b|\btimer\b|\bplay (?:the |a )?(?:song|music|video)\b|\bcamera\b|\bphoto\b|\bgallery\b|\bsettings\b/i.test(t)) return null;
  if (/^\W*(?:start |open |turn on )?pilot( mode)?( on)?\W*$/i.test(t)) return null;
  // Chrome (or a browser) must be named, in any of the languages.
  if (!namesChrome(t)) return null;

  const open = hasOpen(t);
  const search = hasSearch(t);
  const login = hasLogin(t);
  const url = chromeUrl(t);
  if (!open && !search && !login && !url) return null;

  const query = searchPhrase(t);
  // "Open Chrome" alone is the plain app-open, not a job here.
  if (!url && !query && !login) return null;
  // Chrome named with something to find, or a login, or an address: a job.
  const kind: ChromeGoal = login ? (url ? 'login' : 'search-login') : url ? 'open' : 'search';
  const title = (query || url.replace(/^https?:\/\/(www\.)?/i, '')).slice(0, 60);
  return { kind, query: url ? '' : query, url, title };
}

// ------------------------------------------------------------------ state & events

export type ChromeStage =
  | 'idle' | 'opening-chrome' | 'searching' | 'finding-site' | 'opening-login' | 'waiting'
  | 'login-required' | 'otp-required' | 'done' | 'failed' | 'stopped';

const STAGE_LINE: Record<ChromeStage, string> = {
  idle: '',
  'opening-chrome': 'Opening Chrome…',
  searching: 'Searching Google…',
  'finding-site': 'Finding the official website…',
  'opening-login': 'Opening the login page…',
  waiting: 'Waiting for the website…',
  'login-required': 'Login required — your turn',
  'otp-required': 'OTP / CAPTCHA required — please do it in Chrome',
  done: 'Task completed',
  failed: 'Task failed',
  stopped: 'Stopped',
};

export const chromeStageLine = (s: ChromeStage): string => STAGE_LINE[s] ?? '';

type StageListener = (stage: ChromeStage, line: string) => void;
const stageListeners = new Set<StageListener>();
let lastStage: ChromeStage = 'idle';

function setStage(s: ChromeStage): void {
  lastStage = s;
  stageListeners.forEach((fn) => { try { fn(s, STAGE_LINE[s]); } catch { /* page gone */ } });
}
export const chromeStage = (): ChromeStage => lastStage;
export function onChromeStage(fn: StageListener): () => void {
  stageListeners.add(fn);
  return () => stageListeners.delete(fn);
}
/** Resets the stage to idle (when a new command starts). */
export function chromeStageIdle(): void {
  setStage('idle');
}

const STAGE_MAP: Record<string, ChromeStage> = {
  'opening-chrome': 'opening-chrome',
  searching: 'searching',
  'finding-site': 'finding-site',
  'opening-login': 'opening-login',
  waiting: 'waiting',
  'login-required': 'login-required',
  'otp-required': 'otp-required',
  done: 'done',
  failed: 'failed',
  stopped: 'stopped',
};

/** Native progress states -> the same names used in the UI. Called by MainActivity's sink. */
let eventsBound = false;
export function bindChromeEvents(): void {
  if (eventsBound || typeof window === 'undefined') return;
  eventsBound = true;
  (window as unknown as { __airChromeState?: (s: string) => void }).__airChromeState = (s: string) => {
    const stage = STAGE_MAP[s];
    if (stage) setStage(stage);
  };
}

export type ChromeStatus = {
  browsers: { pkg: string; label: string; chrome: boolean }[];
  piloting: boolean;
  accessibility: boolean;
  chrome: string;
  chromeLabel: string;
  whyNoChrome: string;
};

/** What this phone has: Chrome or another browser, and whether Pilot (Accessibility) is allowed. */
export async function chromeStatus(): Promise<ChromeStatus> {
  const empty: ChromeStatus = { browsers: [], piloting: false, accessibility: false, chrome: '', chromeLabel: '', whyNoChrome: '' };
  try {
    const r = await invoke<Partial<ChromeStatus>>('plugin:ultronchrome|status');
    return { ...empty, ...r, browsers: r?.browsers ?? [] };
  } catch {
    return empty;
  }
}

/** Opens a search/address in the browser with a plain ACTION_VIEW intent (no Accessibility needed). */
export const chromeView = (query: string, url = '', goal = 'search', pkg = ''): Promise<{ url: string }> =>
  invoke<{ url: string }>('plugin:ultronchrome|view', { query, url, goal, pkg });

/** Runs the full Chrome job on the real Chrome screen through PilotService (needs Pilot allowed). */
export const chromeJob = (query: string, url = '', goal: ChromeGoal = 'search', pkg = ''): Promise<{ said: string }> =>
  invoke<{ said: string }>('plugin:ultronchrome|job', { query, url, goal, pkg });

export const chromeAllow = (): Promise<void> => invoke<void>('plugin:ultronchrome|allow').catch(() => undefined);
export const chromeHalt = (): Promise<void> => invoke<void>('plugin:ultronchrome|halt').catch(() => undefined);

/** What to say before the job starts (short, spoken). */
export function chromeOpeningLine(intent: ChromeIntent): string {
  const name = intent.title;
  if (intent.kind === 'search') return `I'll open Chrome, search Google for ${name}, and open the official website.`;
  if (intent.kind === 'open') return `I'll open ${intent.url.replace(/^https?:\/\/(www\.)?/i, '')} in Chrome.`;
  if (intent.kind === 'login') return `I'll open ${intent.url.replace(/^https?:\/\/(www\.)?/i, '')} and find its login page.`;
  return `I'll open Chrome, search for ${name}, open the official website and find its login page.`;
}
