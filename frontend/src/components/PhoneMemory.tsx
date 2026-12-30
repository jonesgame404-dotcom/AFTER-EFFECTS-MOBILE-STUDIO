import { useCallback, useEffect, useState } from 'react';
import { memoryClear, memoryGet, memorySet } from '../lib/air';
import { onNativePhone } from '../lib/phone';
import { MAIN, openChat, readChats, type Chat } from '../lib/chats';
import { AIR_CSS } from './airCss';

/**
 * Memory & history (MY PERSONAL AI ASSISTANT): the things you asked the assistant to remember
 * (kept on this phone), personal profile notes kept in Android Keystore-encrypted storage, and
 * the chats saved on this phone. Everything here can be cleared by you.
 */
const MEMORY = 'ultron.phone.memory';

const readFacts = (): string[] => {
  try {
    const kept = JSON.parse(localStorage.getItem(MEMORY) || '[]');
    return Array.isArray(kept) ? kept.filter((x) => typeof x === 'string') : [];
  } catch {
    return [];
  }
};

export function PhoneMemory() {
  const native = onNativePhone();
  const [facts, setFacts] = useState<string[]>(readFacts);
  const [chats, setChats] = useState<Chat[]>(() => readChats().list);
  const [profile, setProfile] = useState<Record<string, string>>({});
  const [saved, setSaved] = useState('');
  const [err, setErr] = useState('');

  useEffect(() => {
    if (!native) return;
    memoryGet()
      .then((d) => {
        const p = (d.profile as Record<string, string> | undefined) ?? {};
        setProfile(p);
      })
      .catch((e) => setErr(String(e)));
  }, [native]);

  const removeFact = (f: string) => {
    const next = facts.filter((x) => x !== f);
    setFacts(next);
    try {
      localStorage.setItem(MEMORY, JSON.stringify(next));
    } catch { /* ignore */ }
  };

  const saveProfile = useCallback(() => {
    if (!native) return;
    memorySet({ profile })
      .then(() => setSaved('Profile saved, encrypted on this phone.'))
      .catch((e) => setErr(String(e)));
  }, [native, profile]);

  const wipeProfile = () => {
    if (!window.confirm('Erase the encrypted profile and memories on this phone?')) return;
    memoryClear()
      .then(() => {
        setProfile({});
        try { localStorage.removeItem(MEMORY); } catch { /* ignore */ }
        setFacts([]);
        setSaved('Encrypted memory erased.');
      })
      .catch((e) => setErr(String(e)));
  };

  const wipeChats = () => {
    if (!window.confirm('Delete all chat history on this phone?')) return;
    try {
      for (const k of Object.keys(localStorage)) if (k.startsWith('ultron.chats')) localStorage.removeItem(k);
    } catch { /* ignore */ }
    setChats(readChats().list);
    setSaved('Chat history deleted.');
  };

  const open = openChat(readChats());

  return (
    <>
      <style>{AIR_CSS}</style>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      {saved && <p className="jv-hint" role="status">{saved}</p>}

      <div className="ps-card air-card">
        <h4>Things you asked me to remember</h4>
        {facts.length ? (
          <div className="air-facts">
            {facts.map((f) => (
              <div key={f} className="air-rem">
                <div><b>{f}</b></div>
                <div className="air-btns"><button onClick={() => removeFact(f)}>Forget</button></div>
              </div>
            ))}
          </div>
        ) : (
          <p className="jv-hint">Nothing yet. Say “remember that I park on level 3” or “remember my sister’s birthday is 4 May”.</p>
        )}
      </div>

      <div className="ps-card air-card">
        <h4>Personal profile (encrypted)</h4>
        <p className="jv-hint">
          Kept with AES-256-GCM in Android Keystore on this phone (never in cloud backups). The assistant uses it when it matters.
        </p>
        {(['name', 'city', 'family', 'work', 'notes'] as const).map((k) => (
          <label key={k}>
            {k[0].toUpperCase() + k.slice(1)}
            <input
              value={profile[k] ?? ''}
              onChange={(e) => setProfile({ ...profile, [k]: e.target.value })}
              placeholder={k === 'name' ? 'What should I call you?' : k === 'city' ? 'Your city for weather' : ''}
              maxLength={200}
            />
          </label>
        ))}
        <div className="air-btns">
          <button className="jv-reset jv-go" onClick={saveProfile} disabled={!native}>Save profile</button>
          <button onClick={wipeProfile}>Erase encrypted memory</button>
        </div>
        {!native && <p className="jv-hint">Encrypted storage is available in the Android app.</p>}
      </div>

      <div className="ps-card air-card">
        <h4>Chat history on this phone</h4>
        <p className="jv-hint">{chats.length} saved chat{chats.length === 1 ? '' : 's'}. Newest: “{open.title || 'New chat'}”.</p>
        <div className="air-btns">
          <button onClick={wipeChats}>Delete chat history</button>
        </div>
      </div>
      <p className="jv-hint">Chats are stored only on this phone unless you link your PC (then the main chat also syncs to it).</p>
    </>
  );
}

/** Named so the main chat stays easy to find in tests. */
export const MAIN_CHAT = MAIN;
