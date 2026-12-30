import { useCallback, useEffect, useState } from 'react';
import { airStatus, memoryClear, openSettingsPage, type AirStatus } from '../lib/air';
import { onNativePhone } from '../lib/phone';
import { AIR_CSS } from './airCss';

/**
 * Privacy & permissions (MY PERSONAL AI ASSISTANT): what the assistant can access, what is
 * stored on this phone, and how to clear it. Android's own permission model decides every
 * switch; this screen only reports the truth and links to the right Android page.
 */
const PERMS: [keyof AirStatus['permissions'], string, string][] = [
  ['microphone', 'Microphone', 'To hear you and start listening'],
  ['camera', 'Camera', 'Only when you open Vision or take a picture'],
  ['photos', 'Photos', 'To show recent pictures for a question'],
  ['notifications', 'Notifications', 'To ring reminders and alerts'],
];

export function PhonePrivacy() {
  const native = onNativePhone();
  const [st, setSt] = useState<AirStatus | null>(null);
  const [cleared, setCleared] = useState('');
  const [err, setErr] = useState('');

  const refresh = useCallback(() => {
    if (!native) return;
    airStatus().then(setSt).catch((e) => setErr(String(e)));
  }, [native]);
  useEffect(refresh, [refresh]);

  const clearChats = () => {
    if (!window.confirm('Delete all chats, memory and settings on this phone? This can’t be undone.')) return;
    try {
      for (const k of Object.keys(localStorage)) if (k.startsWith('ultron.')) localStorage.removeItem(k);
    } catch { /* storage closed: nothing to clear */ }
    setCleared('Chats, memory and settings cleared.');
  };

  const clearMemory = () => {
    if (!window.confirm('Erase everything the assistant remembers on this phone?')) return;
    memoryClear()
      .then(() => {
        try { localStorage.removeItem('ultron.phone.memory'); } catch { /* ignore */ }
        setCleared('Personal memory erased.');
      })
      .catch((e) => setErr(String(e)));
  };

  return (
    <>
      <style>{AIR_CSS}</style>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      {cleared && <p className="jv-hint" role="status">{cleared}</p>}
      <div className="ps-card air-card">
        <h4>What the assistant can use</h4>
        {native && st ? (
          <div className="air-grid">
            {PERMS.map(([k, name, why]) => (
              <PermRow key={k} name={name} why={why} granted={st.permissions[k]} />
            ))}
            <PermRow name="Accessibility (Pilot)" why="Automation only while you ask; STOP ends it" granted={st.accessibility} />
            <PermRow name="Notification access" why="To read notifications you allow" granted={st.notifications} />
            <PermRow name="Text-to-speech" why={st.tts ? 'Installed: the phone speaks replies' : 'Missing: replies are on screen only'} granted={st.tts} />
          </div>
        ) : (
          <p className="jv-hint">Open the Android app to see exactly what is granted.</p>
        )}
        {native && (
          <div className="air-btns">
            <button onClick={() => void openSettingsPage('apps').catch(() => undefined)}>Android app permissions</button>
            <button onClick={() => void openSettingsPage('accessibility').catch(() => undefined)}>Accessibility</button>
          </div>
        )}
      </div>

      <div className="ps-card air-card">
        <h4>What stays on this phone</h4>
        <p className="jv-hint">
          Chats, memory and settings are stored on this phone. AI keys go to Android Keystore (encrypted). Reminders are in private no-backup storage.
          Nothing is uploaded unless you ask the assistant a question — then the question (and any picture you show it) goes to the AI provider you chose.
        </p>
        <div className="air-btns">
          <button onClick={clearMemory}>Erase personal memory</button>
          <button onClick={clearChats}>Clear chats & settings</button>
        </div>
      </div>

      <div className="ps-card air-card">
        <h4>No hidden monitoring</h4>
        <p className="jv-hint">
          There are no background listeners or trackers. Pilot runs only while you start it and stops with STOP. Microphone stays on only while
          you are talking to the assistant. No ads, no analytics accounts, no third-party accounts.
        </p>
      </div>
    </>
  );
}

function PermRow({ name, why, granted }: { name: string; why: string; granted: boolean }) {
  return (
    <div className="air-perm">
      <span>
        <b>{name}</b>
        <small>{why}</small>
      </span>
      <span className={granted ? 'air-on' : 'air-off'}>{granted ? 'Allowed' : 'Not allowed'}</span>
    </div>
  );
}
