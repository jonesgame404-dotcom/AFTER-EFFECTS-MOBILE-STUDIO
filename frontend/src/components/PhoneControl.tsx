import { useCallback, useEffect, useState } from 'react';
import { AIR_CSS } from './airCss';
import {
  airAvailable,
  deviceInfo,
  installedApps,
  launchApp,
  mediaRun,
  mediaState,
  openSettingsPage,
  searchFiles,
  setTorch,
  type DeviceInfo,
  type InstalledApp,
  type MediaItem,
  type SettingsPageId,
} from '../lib/air';

/**
 * Phone control dashboard (MY PERSONAL AI ASSISTANT): battery and device status, volume and
 * media keys, flashlight, app list with launch, and links to Android's own settings pages.
 * Official Android APIs only; nothing is sent anywhere.
 */
const STREAMS: [id: 'music' | 'ring' | 'alarm' | 'notification', name: string][] = [
  ['music', 'Media'],
  ['ring', 'Ringtone'],
  ['alarm', 'Alarm'],
  ['notification', 'Notifications'],
];

const PAGES: [SettingsPageId, string][] = [
  ['wifi', 'Wi-Fi'],
  ['bluetooth', 'Bluetooth'],
  ['location', 'Location'],
  ['display', 'Display'],
  ['sound', 'Sound'],
  ['battery', 'Battery'],
  ['storage', 'Storage'],
  ['apps', 'Apps'],
  ['notifications', 'Notifications'],
  ['accessibility', 'Accessibility'],
  ['main', 'All settings'],
];

export function PhoneControl() {
  const [info, setInfo] = useState<DeviceInfo | null>(null);
  const [apps, setApps] = useState<InstalledApp[]>([]);
  const [vol, setVol] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [torch, setTorchOn] = useState(false);
  const [err, setErr] = useState('');
  const [note, setNote] = useState('');
  const [showApps, setShowApps] = useState(false);
  const [query, setQuery] = useState('');
  const [found, setFound] = useState<MediaItem[] | null>(null);
  const native = airAvailable();

  const refresh = useCallback(() => {
    if (!native) return;
    deviceInfo().then(setInfo).catch((e) => setErr(String(e)));
    mediaState().then((s) => (setVol(s.volume), setPlaying(s.playing))).catch(() => undefined);
  }, [native]);

  useEffect(() => {
    refresh();
    const id = setInterval(refresh, 8000);
    return () => clearInterval(id);
  }, [refresh]);

  if (!native)
    return <p className="jv-hint">Phone control is available in the Android app. Open My Personal AI Assistant on your phone.</p>;

  const media = (a: Parameters<typeof mediaRun>[0]) =>
    mediaRun(a)
      .then((s) => (setVol(s.volume), setPlaying(s.playing)))
      .catch((e) => setNote(String(e)));

  const toggleTorch = () => {
    const next = !torch;
    setTorch(next);
    setTorchOn(next);
    setTorch(next).catch(() => setTorchOn(!next));
  };

  const loadApps = () => {
    if (!showApps) installedApps().then(setApps).catch(() => setErr('Couldn’t read the app list'));
    setShowApps(!showApps);
  };

  return (
    <>
      <style>{AIR_CSS}</style>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      <Card>
        <h4>Device</h4>
        {info ? (
          <div className="air-grid">
            <span>Battery</span><b>{info.battery}%{info.charging ? ' · charging' : ''}</b>
            <span>Temperature</span><b>{info.temperature > 0 ? `${info.temperature.toFixed(1)} °C` : '—'}</b>
            <span>RAM</span><b>{Math.round(info.availRamMb / 1024 * 10) / 10} / {Math.round(info.totalRamMb / 1024)} GB free</b>
            <span>Storage</span><b>{Math.round(info.freeStorageMb / 1024 * 10) / 10} GB free</b>
            <span>Phone</span><b>{info.manufacturer} {info.model}</b>
            <span>Android</span><b>{info.android} (SDK {info.sdk})</b>
          </div>
        ) : (
          <p className="jv-hint">Reading…</p>
        )}
      </Card>

      <Card>
        <h4>Volume and media</h4>
        <label>
          <span>Media volume <output>{vol}%</output></span>
          <input type="range" min="0" max="100" step="1" value={vol}
            onChange={(e) => setVol(Number(e.target.value))}
            onMouseUp={() => void mediaRun('volume', { percent: vol })}
            onTouchEnd={() => void mediaRun('volume', { percent: vol })} />
        </label>
        <div className="air-btns">
          <button onClick={() => void media('previous')}>⏮ Previous</button>
          <button onClick={() => void media(playing ? 'pause' : 'play')}>{playing ? '⏸ Pause' : '▶ Play'}</button>
          <button onClick={() => void media('next')}>⏭ Next</button>
        </div>
        <div className="air-btns">
          <button onClick={() => void media('quieter')}>Volume −</button>
          <button onClick={() => void media('louder')}>Volume +</button>
          <button onClick={() => void media('mute')}>Mute</button>
        </div>
        <div className="air-btns">
          {STREAMS.map(([id, name]) => (
            <button key={id} onClick={() => void mediaRun('volume', { percent: 50, stream: id }).catch((e) => setNote(String(e)))}>{name} 50%</button>
          ))}
        </div>
        {note && <p className="jv-hint" role="status">{note}</p>}
      </Card>

      <Card>
        <h4>Flashlight</h4>
        <div className="air-btns">
          <button className={torch ? 'on' : ''} onClick={toggleTorch}>{torch ? 'Turn flashlight off' : 'Turn flashlight on'}</button>
        </div>
      </Card>

      <Card>
        <h4>Apps</h4>
        <div className="air-btns">
          <button onClick={loadApps}>{showApps ? 'Hide apps' : 'Show installed apps'}</button>
        </div>
        {showApps && (
          <div className="air-apps">
            {apps.slice(0, 80).map((a) => (
              <button key={a.pkg} onClick={() => void launchApp(a.label).then(() => setNote(`Opened ${a.label}`)).catch((e) => setNote(String(e)))}>
                {a.label}
              </button>
            ))}
          </div>
        )}
      </Card>

      <Card>
        <h4>Find files</h4>
        <label>
          Name contains
          <input value={query} onChange={(e) => setQuery(e.target.value)} placeholder="receipt, holiday, song…" maxLength={60} />
        </label>
        <div className="air-btns">
          <button disabled={query.trim().length < 2} onClick={() => void searchFiles(query).then(setFound).catch((e) => setNote(String(e)))}>Search files</button>
        </div>
        {found && (
          <div className="air-apps">
            {found.length ? found.map((f) => (
              <span key={f.uri} className="air-file">{f.name} <small>{f.mime || 'file'}</small></span>
            )) : <p className="jv-hint">No files with that name.</p>}
          </div>
        )}
      </Card>

      <Card>
        <h4>Android settings</h4>
        <div className="air-btns">
          {PAGES.map(([id, name]) => (
            <button key={id} onClick={() => void openSettingsPage(id).catch((e) => setNote(String(e)))}>{name}</button>
          ))}
        </div>
      </Card>
    </>
  );
}

const Card = ({ children }: { children: React.ReactNode }) => <div className="ps-card air-card">{children}</div>;
