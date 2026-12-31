/**
 * MY PERSONAL AI ASSISTANT — phone capabilities added on top of OpenUltron's original plugins.
 *
 * Every call goes through the same Tauri-compatible IPC bridge (window.__TAURI_INTERNALS__) to
 * the Activity's native plugins (airdevice, airmedia, airreminder, airfiles, airmemory,
 * airvoice, airdiag). On the desktop/browser none of these exist: `available()` is false and
 * callers fall back to what OpenUltron always did.
 *
 * Official Android APIs only. Nothing here bypasses permissions or Android's security model.
 */
import { invoke } from '@tauri-apps/api/core';
import { onNativePhone } from './phone';

export const airAvailable = (): boolean => onNativePhone();

const air = <T>(cmd: string, args?: Record<string, unknown>): Promise<T> =>
  invoke<T>(`plugin:air${cmd}`, args ?? {});

// ------------------------------------------------------------------ device (airdevice)
export type DeviceInfo = {
  battery: number;
  charging: boolean;
  temperature: number;
  health: number;
  model: string;
  manufacturer: string;
  device: string;
  android: string;
  sdk: number;
  totalRamMb: number;
  availRamMb: number;
  freeStorageMb: number;
};
export const deviceInfo = (): Promise<DeviceInfo> => air('device|info');

export type InstalledApp = { label: string; pkg: string };
export async function installedApps(): Promise<InstalledApp[]> {
  const r = await air<{ apps?: InstalledApp[] }>('device|apps');
  return r?.apps ?? [];
}
export const launchApp = (app: string): Promise<{ launched: string }> => air('device|launch', { app });

export type SettingsPageId =
  | 'main' | 'wifi' | 'bluetooth' | 'display' | 'sound' | 'battery' | 'storage' | 'apps'
  | 'location' | 'notifications' | 'accessibility' | 'lockscreen';
/** Opens the matching Android Settings page. */
export const openSettingsPage = (page: SettingsPageId): Promise<void> => air('device|page', { page });
export const setTorch = (on: boolean): Promise<{ on: boolean }> => air('device|torch', { on });
/** Opens the dialer with a number — you press call. */
export const openDialer = (number: string): Promise<void> => air('device|dial', { number });
/** Opens the SMS composer — you press send. */
export const openSms = (number: string, text: string): Promise<void> => air('device|sms', { number, text });
export const openCameraApp = (): Promise<void> => air('device|camera');
export const openUrl = (query: string): Promise<void> => air('device|openurl', { query });

// ------------------------------------------------------------------ media (airmedia)
export type MediaState = { volume: number; max: number; current: number; playing: boolean };
export const mediaState = (): Promise<MediaState> => air('media|state');
export type MediaAction = 'play' | 'pause' | 'next' | 'previous' | 'louder' | 'quieter' | 'mute' | 'volume' | 'ringermode';
export const mediaRun = (
  action: MediaAction,
  extra?: { percent?: number; stream?: 'music' | 'ring' | 'alarm' | 'call' | 'notification' },
): Promise<{ volume: number; playing: boolean }> => air('media|run', { action, ...extra });

// ------------------------------------------------------------------ reminders (airreminder)
export type Reminder = {
  id: string;
  title: string;
  at: number; // epoch ms
  repeat: '' | 'daily' | 'weekly' | 'weekdays';
  enabled: boolean;
  note: string;
};
export async function listReminders(): Promise<Reminder[]> {
  const r = await air<{ reminders?: Reminder[] }>('reminder|list');
  return r?.reminders ?? [];
}
export const addReminder = (r: Omit<Reminder, 'id'> & { id?: string }): Promise<{ reminders: Reminder[] }> =>
  air('reminder|add', r);
export const updateReminder = (r: Reminder): Promise<{ reminders: Reminder[] }> => air('reminder|update', r);
export const removeReminder = (id: string): Promise<{ reminders: Reminder[] }> => air('reminder|remove', { id });

// ------------------------------------------------------------------ files & photos (airfiles)
export type MediaItem = { uri: string; name: string; date: number; size: number; mime: string };
export async function recentPhotos(kind: 'images' | 'videos' = 'images', limit = 50): Promise<MediaItem[]> {
  const r = await air<{ items?: MediaItem[] }>('files|recent', { kind, limit });
  return r?.items ?? [];
}
export const pickPhoto = (): Promise<void> => air('files|pick');
/** Find files by name (documents, audio, photos) through Android's MediaStore. */
export async function searchFiles(query: string): Promise<MediaItem[]> {
  const r = await air<{ items?: MediaItem[] }>('files|search', { query, limit: 60 });
  return r?.items ?? [];
}

// ------------------------------------------------------------------ memory (airmemory, AES-GCM + Keystore)
export async function memoryGet(): Promise<Record<string, unknown>> {
  const r = await air<{ data?: string }>('memory|get');
  try {
    return r?.data ? (JSON.parse(r.data) as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}
export const memorySet = (data: Record<string, unknown>): Promise<void> =>
  air('memory|set', { data: JSON.stringify(data) });
export const memoryClear = (): Promise<void> => air('memory|clear');

// ------------------------------------------------------------------ voice tuning (ultronvoice — one TTS engine)
export type PhoneVoice = {
  name: string;
  lang: string;
  display: string;
  offline: boolean;
  quality: number;
  male: boolean | null;
};
/** The phone's installed voices for a language (offline flag included). */
export async function voicesFor(lang: string): Promise<{ voices: PhoneVoice[]; engine: string }> {
  const r = await invoke<{ voices?: PhoneVoice[]; engine?: string }>('plugin:ultronvoice|voices', { lang });
  return { voices: r?.voices ?? [], engine: r?.engine ?? '' };
}
export type VoiceOptions = {
  text: string;
  lang: string;
  male?: boolean;
  voice?: string; // remembered TTS voice name
  rate?: number; // 0.5 .. 2.0
  pitch?: number; // multiplier on the gender default, 0.5 .. 2.0
  volume?: number; // 0 .. 1
};
/** Speaks through the one shared TextToSpeech engine; resolves when the sentence finishes. */
export const speakTuned = (o: VoiceOptions): Promise<void> =>
  invoke('plugin:ultronvoice|speak', { male: false, ...o });
export const stopTuned = (): Promise<void> => invoke('plugin:ultronvoice|stop');

// ------------------------------------------------------------------ diagnostics (airdiag)
export type AirStatus = {
  version: string;
  android: string;
  sdk: number;
  model: string;
  manufacturer: string;
  permissions: { microphone: boolean; camera: boolean; photos: boolean; notifications: boolean };
  accessibility: boolean;
  notifications: boolean;
  tts: boolean;
};
export const airStatus = (): Promise<AirStatus> => air('diag|status');

// ------------------------------------------------------------------ AI web browser (airbrowser)
export type PageElement = {
  id: number;
  kind: 'link' | 'button' | 'text' | 'select' | 'check' | 'file' | 'other';
  tag: string;
  type: string;
  label: string;
  href?: string;
  name?: string;
  autocomplete?: string;
  value?: string;
  checked?: boolean;
  options?: string[];
};
export type PageScan = { ok: boolean; url: string; title: string; error: string };
export type LoginFields = {
  password?: { id: string; autocomplete: string; name: string }[];
  username?: { id: string; type: string; autocomplete: string; name: string }[];
  hasPasswordForm?: boolean;
  loginLinks?: number;
};
export type BrowserState = { url: string; title: string; loading: boolean; error: string; paused: boolean };
export type BrowserAction = { ok: boolean; url?: string; title?: string; loading?: boolean; error?: string };

export const browserOpen = (url: string, show = true): Promise<PageScan> => air('browser|open', { url, show });
export const browserShow = (): Promise<void> => air('browser|show');
export const browserClose = (): Promise<void> => air('browser|close');
export const browserBack = (): Promise<{ ok: boolean }> => air('browser|back');
export const browserState = (): Promise<BrowserState> => air('browser|state');
export const browserStatus = (text: string): Promise<void> => air('browser|status', { text });
export async function browserScan(): Promise<PageElement[]> {
  const r = await air<{ elements?: PageElement[] }>('browser|scan');
  return r?.elements ?? [];
}
export async function browserText(): Promise<string> {
  const r = await air<{ text?: string }>('browser|text');
  return r?.text ?? '';
}
export async function browserLoginFields(): Promise<LoginFields> {
  const r = await air<{ fields?: LoginFields }>('browser|loginFields');
  return r?.fields ?? {};
}
export async function browserScreenshot(): Promise<string> {
  const r = await air<{ image?: string }>('browser|screenshot');
  return r?.image ?? '';
}
export async function browserCookies(): Promise<string> {
  const r = await air<{ cookies?: string }>('browser|cookies');
  return r?.cookies ?? '';
}
export const browserClick = (id: number): Promise<BrowserAction> => air('browser|click', { id });
export const browserClickLogin = (): Promise<BrowserAction> => air('browser|clickLogin');
export const browserType = (id: number, text: string, enter = false): Promise<BrowserAction> => air('browser|type', { id, text, enter });
export async function browserFind(text: string, kind = ''): Promise<PageElement[]> {
  const r = await air<{ matches?: PageElement[] }>('browser|find', { text, kind });
  return r?.matches ?? [];
}
export const browserScroll = (px?: number): Promise<{ y: number }> => air('browser|scroll', { px: px ?? 0 });
export const browserSelect = (id: number, option: string): Promise<{ ok: boolean; result: string }> =>
  air('browser|select', { id, option });
export const browserUpload = (id: number, path: string): Promise<{ ok: boolean; note: string }> =>
  air('browser|upload', { id, path });
export const browserPickFile = (mime = '*/*'): Promise<{ path: string; name: string }> =>
  air('browser|pickFile', { mime });
export async function browserDownloads(): Promise<{ path: string; name: string }[]> {
  const r = await air<{ files?: { path: string; name: string }[] }>('browser|downloads');
  return r?.files ?? [];
}
// Credentials vault: usernames and approval only cross to JavaScript; passwords stay native.
export type SavedAccount = { username: string; hasPassword: boolean };
export async function browserSaved(url: string): Promise<{ accounts: SavedAccount[]; approved: boolean; host: string }> {
  const r = await air<{ accounts?: SavedAccount[]; approved?: boolean; host?: string }>('browser|saved', { url });
  return { accounts: r?.accounts ?? [], approved: !!r?.approved, host: r?.host ?? '' };
}
export const browserApprove = (url: string): Promise<{ approved: boolean; host: string }> => air('browser|approve', { url });
export const browserUnapprove = (url: string): Promise<void> => air('browser|unapprove', { url });
export const browserSaveLogin = (url: string, username: string, password: string): Promise<{ saved: boolean }> =>
  air('browser|save', { url, username, password });
export const browserForgetLogin = (url: string, username = ''): Promise<void> => air('browser|forget', { url, username });
export const browserClearVault = (): Promise<void> => air('browser|clearVault');
export type AutofillResult = {
  usernameFilled: boolean;
  passwordFilled: boolean;
  username: string;
  submitted?: boolean;
  url: string;
  title: string;
  loading: boolean;
};
export const browserAutofill = (url = '', submit = true): Promise<AutofillResult> =>
  air('browser|autofill', { url, submit });
export const browserSignout = (url = ''): Promise<{ ok: boolean; clickedControl: boolean; url: string }> =>
  air('browser|signout', { url });

// ------------------------------------------------------------------ Chrome control (ultronchrome, v2.2.0)
// Drives the real Chrome screen when Pilot (Accessibility) is allowed; falls back to a plain
// ACTION_VIEW intent when it is not. See chromeCommand.ts / chromeRun.ts.
const chrome = <T>(cmd: string, args?: Record<string, unknown>): Promise<T> =>
  invoke<T>(`plugin:ultronchrome|${cmd}`, args ?? {});

export type ChromeBrowser = { pkg: string; label: string; chrome: boolean };
export type ChromePhoneStatus = {
  browsers: ChromeBrowser[];
  piloting: boolean;
  accessibility: boolean;
  chrome: string;
  chromeLabel: string;
  whyNoChrome: string;
};
/** What this phone really has: Chrome (or another browser) and whether Pilot can drive it. */
export async function chromePhoneStatus(): Promise<ChromePhoneStatus> {
  const empty: ChromePhoneStatus = { browsers: [], piloting: false, accessibility: false, chrome: '', chromeLabel: '', whyNoChrome: '' };
  try {
    const r = await chrome<Partial<ChromePhoneStatus>>('status');
    return { ...empty, ...r, browsers: r?.browsers ?? [] };
  } catch {
    return empty;
  }
}
export type ChromeGoalKind = 'search' | 'open' | 'login' | 'search-login';
/** Full Chrome job on the real screen (needs Pilot allowed). Resolves with what to say. */
export const chromeRunJob = (query: string, url = '', goal: ChromeGoalKind = 'search', pkg = ''): Promise<{ said: string }> =>
  chrome('job', { query, url, goal, pkg });
/** Opens the search/address with a plain ACTION_VIEW intent — no Accessibility needed. */
export const chromeOpenView = (query: string, url = '', goal = 'search', pkg = ''): Promise<{ url: string }> =>
  chrome('view', { query, url, goal, pkg });
/** Opens Android's Accessibility settings so Pilot can be switched on. */
export const chromeAllowPilot = (): Promise<void> => chrome<void>('allow').catch(() => undefined);
/** Ends the running Chrome job (STOP button). */
export const chromeHaltJob = (): Promise<void> => chrome<void>('halt').catch(() => undefined);
