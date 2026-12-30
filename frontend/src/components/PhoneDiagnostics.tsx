import { useCallback, useEffect, useState } from 'react';
import { airStatus, deviceInfo, voicesFor, type AirStatus, type DeviceInfo } from '../lib/air';
import { onNativePhone } from '../lib/phone';
import { AIR_CSS } from './airCss';

/**
 * Diagnostics (MY PERSONAL AI ASSISTANT): a plain health check — versions, device, what is
 * granted, whether speech works, and what is stored. Useful when something doesn't work and
 * for reporting a problem without sharing private content.
 */
export function PhoneDiagnostics() {
  const native = onNativePhone();
  const [st, setSt] = useState<AirStatus | null>(null);
  const [info, setInfo] = useState<DeviceInfo | null>(null);
  const [voices, setVoices] = useState<number | null>(null);
  const [err, setErr] = useState('');

  const refresh = useCallback(() => {
    if (!native) return;
    airStatus().then(setSt).catch((e) => setErr(String(e)));
    deviceInfo().then(setInfo).catch(() => undefined);
    voicesFor(navigator.language || 'en-IN').then((v) => setVoices(v.voices.length)).catch(() => undefined);
  }, [native]);
  useEffect(refresh, [refresh]);

  const storage = (() => {
    try {
      let n = 0;
      for (const k of Object.keys(localStorage)) if (k.startsWith('ultron.')) n++;
      return n;
    } catch {
      return 0;
    }
  })();
  const online = typeof navigator !== 'undefined' && navigator.onLine;

  return (
    <>
      <style>{AIR_CSS}</style>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      <div className="ps-card air-card">
        <h4>App</h4>
        <div className="air-grid">
          <span>App version</span><b>{st?.version ?? '—'}</b>
          <span>Platform</span><b>{native ? 'Android app' : 'Browser / desktop'}</b>
          <span>Android</span><b>{st ? `${st.android} (SDK ${st.sdk})` : '—'}</b>
          <span>Device</span><b>{st ? `${st.manufacturer} ${st.model}` : '—'}</b>
          <span>Speech engine</span><b>{st ? (st.tts ? 'Installed' : 'Missing') : '—'}</b>
          <span>Installed voices</span><b>{voices === null ? '—' : voices}</b>
        </div>
      </div>

      <div className="ps-card air-card">
        <h4>System</h4>
        <div className="air-grid">
          <span>Network</span><b>{online ? 'Online' : 'Offline'}</b>
          <span>Battery</span><b>{info ? `${info.battery}%${info.charging ? ' · charging' : ''}` : '—'}</b>
          <span>Free RAM</span><b>{info ? `${Math.round(info.availRamMb / 1024 * 10) / 10} GB` : '—'}</b>
          <span>Free storage</span><b>{info ? `${Math.round(info.freeStorageMb / 1024 * 10) / 10} GB` : '—'}</b>
          <span>Saved items on phone</span><b>{storage}</b>
        </div>
      </div>

      <div className="ps-card air-card">
        <h4>Health check</h4>
        <ul className="air-checks">
          <li className={st?.permissions.microphone ? 'ok' : 'bad'}>{st?.permissions.microphone ? '✓' : '✗'} Microphone to hear you</li>
          <li className={st?.tts ? 'ok' : 'bad'}>{st?.tts ? '✓' : '✗'} Text-to-speech to answer aloud</li>
          <li className={st?.permissions.camera ? 'ok' : 'bad'}>{st?.permissions.camera ? '✓' : '✗'} Camera for vision</li>
          <li className={st?.accessibility ? 'ok' : ''}>{st?.accessibility ? '✓' : '○'} Accessibility (Pilot), optional</li>
          <li className={online ? 'ok' : 'bad'}>{online ? '✓' : '✗'} Internet for cloud AI (not needed for offline Gemma)</li>
        </ul>
        <div className="air-btns">
          <button onClick={refresh}>Run check again</button>
        </div>
      </div>
      <p className="jv-hint">This screen never uploads anything. Copy what you see if you report a problem.</p>
    </>
  );
}
