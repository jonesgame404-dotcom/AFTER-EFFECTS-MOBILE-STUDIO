import { useCallback, useEffect, useState } from 'react';
import { airAvailable, addReminder, listReminders, removeReminder, updateReminder, type Reminder } from '../lib/air';
import { AIR_CSS } from './airCss';

/**
 * Reminders & routines (MY PERSONAL AI ASSISTANT): real Android alarms/reminders that ring with
 * the app closed, in private no-backup storage. Add one by voice ("remind me at 7 to take my
 * medicine") or here. Routines stay in OpenUltron's own routines store and are run by voice.
 */
type Routine = { say: string; steps: string[] };
const readRoutines = (): Routine[] => {
  try {
    const kept = JSON.parse(localStorage.getItem('ultron.phone.routines') || '[]');
    return Array.isArray(kept) ? kept.filter((r) => typeof r?.say === 'string' && Array.isArray(r.steps)) : [];
  } catch {
    return [];
  }
};
const saveRoutines = (items: Routine[]) => localStorage.setItem('ultron.phone.routines', JSON.stringify(items));

const REPEATS: [Reminder['repeat'], string][] = [
  ['', 'Once'],
  ['daily', 'Every day'],
  ['weekdays', 'Weekdays'],
  ['weekly', 'Every week'],
];

function toLocalInput(ms: number): string {
  const d = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function PhoneReminders() {
  const native = airAvailable();
  const [list, setList] = useState<Reminder[]>([]);
  const [title, setTitle] = useState('');
  const [when, setWhen] = useState(() => toLocalInput(Date.now() + 3600_000));
  const [repeat, setRepeat] = useState<Reminder['repeat']>('');
  const [note, setNote] = useState('');
  const [msg, setMsg] = useState('');
  const [err, setErr] = useState('');
  const [routines, setRoutines] = useState<Routine[]>(readRoutines);

  const refresh = useCallback(() => {
    if (!native) return;
    listReminders().then(setList).catch((e) => setErr(String(e)));
  }, [native]);
  useEffect(refresh, [refresh]);

  if (!native)
    return (
      <p className="jv-hint">
        Reminders that ring with the app closed are made by the Android app. Dialogs and the “Set a reminder” voice command work everywhere.
      </p>
    );

  const add = () => {
    setErr('');
    setMsg('');
    const at = new Date(when).getTime();
    if (!title.trim()) return setErr('Give the reminder a name.');
    if (!at || at <= Date.now()) return setErr('Pick a time in the future.');
    addReminder({ title, at, repeat, note, enabled: true })
      .then((r) => {
        setList(r.reminders ?? []);
        setTitle('');
        setNote('');
        setMsg('Reminder saved. It will ring even when the app is closed.');
      })
      .catch((e) => setErr(String(e)));
  };

  const toggle = (r: Reminder) => {
    // Turning one back on needs a future time: roll a passed one forward.
    const at = r.enabled || r.at > Date.now() ? r.at : Date.now() + 60_000;
    updateReminder({ ...r, at, enabled: !r.enabled }).then((x) => setList(x.reminders ?? [])).catch((e) => setErr(String(e)));
  };

  return (
    <>
      <style>{AIR_CSS}</style>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      {msg && <p className="jv-hint" role="status">{msg}</p>}
      <div className="ps-card air-card">
        <h4>New reminder</h4>
        <label>
          What
          <input value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Take my medicine" maxLength={140} />
        </label>
        <label>
          When
          <input type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} />
        </label>
        <label>
          Repeat
          <select value={repeat} onChange={(e) => setRepeat(e.target.value as Reminder['repeat'])}>
            {REPEATS.map(([v, n]) => <option key={v} value={v}>{n}</option>)}
          </select>
        </label>
        <label>
          Note (optional)
          <input value={note} onChange={(e) => setNote(e.target.value)} maxLength={300} />
        </label>
        <button className="jv-reset jv-go" onClick={add}>Save reminder</button>
      </div>

      <div className="ps-card air-card">
        <h4>Your reminders</h4>
        {!list.length && <p className="jv-hint">No reminders yet. Say “remind me at 7 to call mom” too.</p>}
        {list.map((r) => (
          <div key={r.id} className={`air-rem ${r.enabled ? '' : 'off'}`}>
            <div>
              <b>{r.title}</b>
              <small>
                {new Date(r.at).toLocaleString()}
                {r.repeat ? ` · ${REPEATS.find(([v]) => v === r.repeat)?.[1] ?? r.repeat}` : ''}
                {r.note ? ` · ${r.note}` : ''}
              </small>
            </div>
            <div className="air-btns">
              <button onClick={() => toggle(r)}>{r.enabled ? 'Pause' : 'Resume'}</button>
              <button onClick={() => void removeReminder(r.id).then((x) => setList(x.reminders ?? [])).catch((e) => setErr(String(e)))}>Delete</button>
            </div>
          </div>
        ))}
      </div>
      <p className="jv-hint">Reminders live only on this phone (not in cloud backups) and ring through Android’s alarm system, so they work even after a restart.</p>

      <div className="ps-card air-card">
        <h4>Routines</h4>
        <p className="jv-hint">
          One phrase that does several things. Say: “When I say movie time, volume 40 and turn off the flashlight.” Then just say “movie time”.
        </p>
        {routines.length ? (
          routines.map((r) => (
            <div key={r.say} className="air-rem">
              <div>
                <b>“{r.say}”</b>
                <small>{r.steps.join(' → ')}</small>
              </div>
              <div className="air-btns">
                <button onClick={() => { const next = routines.filter((x) => x.say !== r.say); saveRoutines(next); setRoutines(next); }}>Delete</button>
              </div>
            </div>
          ))
        ) : (
          <p className="jv-hint">No routines yet. Make one by voice, or type: when I say morning, volume 30 and battery.</p>
        )}
      </div>
    </>
  );
}
