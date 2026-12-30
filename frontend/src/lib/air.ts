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
