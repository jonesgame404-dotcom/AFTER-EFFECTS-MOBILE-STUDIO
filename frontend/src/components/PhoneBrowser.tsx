import { useEffect, useState } from 'react';
import {
  browserPickFile,
  browserForgetLogin,
  browserSaved,
  browserSaveLogin,
  browserClearVault,
  browserApprove,
  type SavedAccount,
} from '../lib/air';
import {
  answerBrowserAsk,
  answerBrowserUpload,
  answerBrowserSite,
  clearBrowserHistory,
  closeBrowserWindow,
  isBrowserTaskPaused,
  pauseBrowserTask,
  resumeBrowserTask,
  selectBrowserTask,
  startBrowserTask,
  stopBrowserTask,
  subscribeBrowserTasks,
  browserTasksState,
  type BrowserTask,
} from '../lib/webtasks';
import { AIR_CSS } from './airCss';

/**
 * The AI web browser task manager (MY PERSONAL AI ASSISTANT): what the assistant is doing
 * on a website right now, every step it took, what it needs from you (approve a site, add
 * a login, confirm something that pays or submits, or do a CAPTCHA / code yourself), and
 * the history of finished, failed and stopped tasks. Plus the encrypted logins list.
 */
const BROWSE_CSS = `
.air-task{display:flex;flex-direction:column;gap:10px;padding:12px 0}
.air-task+.air-task{border-top:1px solid var(--edge)}
.air-task h5{margin:0;font:500 16px/1.3 "Geist Variable",sans-serif;color:var(--text)}
.air-task small{display:block;font-size:13px;color:var(--muted);word-break:break-all}
.air-steps{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:6px;font-size:14px}
.air-steps li{display:flex;gap:8px;align-items:baseline}
.air-steps li b{flex:none;width:18px;text-align:center}
.air-steps li.done{color:#4be08a}
.air-steps li.failed{color:#ff9b93}
.air-steps li.running{color:var(--text)}
.air-steps li.pending,.air-steps li.waiting{color:var(--muted)}
.air-steps li small{display:inline;font-size:12px;color:var(--muted)}
.air-ask{padding:14px 16px;border:1px solid var(--acc);border-radius:16px;background:rgba(255,255,255,.05);display:flex;flex-direction:column;gap:10px}
.air-ask p{margin:0;font-size:15px;color:var(--text);line-height:1.4}
.air-badge{display:inline-block;padding:2px 10px;border-radius:999px;font-size:12px;font-weight:600;background:rgba(255,255,255,.08);color:var(--muted);margin-right:6px}
.air-badge.run{background:rgba(75,224,138,.16);color:#4be08a}
.air-badge.wait{background:rgba(255,193,94,.18);color:#ffc15e}
.air-badge.fail{background:rgba(255,120,110,.18);color:#ff9b93}
.air-steps .air-note{font-size:13px;color:var(--muted)}
.air-form{display:flex;flex-direction:column;gap:10px}
.air-form label{display:flex;flex-direction:column;gap:6px;font-size:14px;color:var(--muted)}
.air-form input{font-size:16px;padding:10px 12px;border:1px solid var(--edge);border-radius:12px;background:rgba(255,255,255,.04);color:var(--text)}
`;

const STATUS_LABEL: Record<BrowserTask['status'], string> = {
  planned: 'Waiting for you to approve the plan',
  running: 'Working',
  paused: 'Paused',
  waiting: 'Needs you',
  done: 'Done',
  failed: 'Failed',
  stopped: 'Stopped',
};

const STEP_ICON: Record<string, string> = {
  pending: '○', running: '◌', done: '✓', failed: '✕', waiting: '?',
};

/** The one-line "what it is doing now" for a step. */
function stepLine(s: BrowserTask['steps'][number]): string {
  const t = s.target ? ` “${s.target}”` : '';
  switch (s.action) {
    case 'open': return `Open ${s.url || s.target || 'the page'}`;
    case 'click': return `Click${t}`;
    case 'clickLogin': return 'Click the sign-in button';
    case 'type':
    case 'fill': return `Type into${t}`;
    case 'select': return `Choose ${s.option ? `“${s.option}”` : ''} in${t}`;
    case 'scroll': return `Scroll ${Number(s.value) < 0 ? 'up' : 'down'}`;
    case 'wait': return `Wait ${Math.round((Number(s.value) || 1500) / 100) / 10}s`;
    case 'login': return 'Log in with your saved password (filled privately)';
    case 'check_login': return 'Check whether you are logged in';
    case 'logout': return 'Log out / switch account';
    case 'download': return `Download${t || ' the file'}`;
    case 'upload': return `Attach a file${t}`;
    case 'find': return `Look for${t} on the page`;
    case 'screenshot': return 'Look at the page';
    case 'extract': return `Read ${s.target || 'the page'}`;
    case 'ask': return `Ask you: ${s.note || ''}`;
    case 'done': return `Finish: ${s.note || 'report the result'}`;
    case 'back': return 'Go back a page';
    default: return `${s.action}${t}`;
  }
}

/** A task's steps, current state and controls (shared by the live task and the history). */
function TaskCard({ task, live }: { task: BrowserTask; live: boolean }) {
  const doneCount = task.steps.filter((s) => s.status === 'done').length;
  return (
    <div className="air-task">
      <div>
        <h5>{task.title || task.request}</h5>
        <small>
          <span className={`air-badge ${task.status === 'running' ? 'run' : task.status === 'waiting' || task.status === 'paused' || task.status === 'planned' ? 'wait' : task.status === 'failed' ? 'fail' : ''}`}>
            {STATUS_LABEL[task.status]}
          </span>
          {doneCount}/{task.steps.length} steps
        </small>
        {task.url && <small>{task.url}</small>}
      </div>
      {task.steps.length > 0 && (
        <ol className="air-steps">
          {task.steps.map((s) => (
            <li key={s.id} className={s.status}>
              <b aria-hidden="true">{STEP_ICON[s.status] ?? '○'}</b>
              <span>
                {stepLine(s)}
                {s.sensitive && <span className="air-badge wait">confirm</span>}
                {s.note && s.status === 'done' && <small> — {s.note}</small>}
                {s.note && s.status === 'failed' && <small> — {s.note}</small>}
              </span>
            </li>
          ))}
        </ol>
      )}
      {task.result && <p className="jv-hint" role="status">{task.result}</p>}
      {task.error && <p className="jv-hint" role="alert">{task.error}</p>}
      {live && (
        <div className="air-btns">
          {task.status === 'running' && <button onClick={pauseBrowserTask}>Pause</button>}
          {task.status === 'paused' && <button className="on" onClick={resumeBrowserTask}>Resume</button>}
          {(task.status === 'running' || task.status === 'paused' || task.status === 'waiting' || task.status === 'planned') && (
            <button onClick={() => stopBrowserTask()}>Stop</button>
          )}
          {(task.status === 'done' || task.status === 'failed' || task.status === 'stopped') && (
            <button onClick={() => void closeBrowserWindow()}>Close browser</button>
          )}
        </div>
      )}
    </div>
  );
}

/** What the task is waiting for, with the buttons that answer it. */
function AskBox({ task }: { task: BrowserTask }) {
  const [user, setUser] = useState('');
  const [pass, setPass] = useState('');
  const [site, setSite] = useState('');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState('');
  if (!task.askText && !task.ask) return null;
  const text = task.askText || task.ask?.text || '';
  const kind = task.ask?.kind;
  const needCreds = text.startsWith('Add the login') || kind === 'credentials';
  const needFile = text.startsWith('Choose the file');
  const needSite = !!task.askSite;

  const saveCreds = async () => {
    setErr('');
    if (!user.trim() || !pass) { setErr('Enter both the username and the password.'); return; }
    setSaving(true);
    try {
      const url = task.url || task.site;
      await browserApprove(url);
      await browserSaveLogin(url, user.trim(), pass);
      setUser(''); setPass('');
      // The agent's credentials question is answered through the normal ask channel.
      answerBrowserAsk(true);
    } catch (e) {
      setErr(String((e as Error)?.message ?? e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="air-ask" role="alertdialog" aria-label="The browser task needs an answer">
      <p>{text}</p>
      {needSite ? (
        <div className="air-form">
          <label>
            Website address
            <input value={site} onChange={(e) => setSite(e.target.value)} placeholder="example.com" autoCapitalize="none" inputMode="url" onKeyDown={(e) => { if (e.key === 'Enter') answerBrowserSite(site); }} />
          </label>
          <div className="air-btns">
            <button className="on" disabled={!site.trim()} onClick={() => answerBrowserSite(site)}>Open it</button>
            <button onClick={() => answerBrowserSite('')}>Cancel</button>
          </div>
        </div>
      ) : needCreds ? (
        <div className="air-form">
          <label>
            Username or email
            <input value={user} onChange={(e) => setUser(e.target.value)} autoComplete="username" inputMode="email" />
          </label>
          <label>
            Password (kept encrypted on this phone, never shown to the AI)
            <input type="password" value={pass} onChange={(e) => setPass(e.target.value)} autoComplete="new-password" />
          </label>
          {err && <p className="jv-hint" role="alert">{err}</p>}
          <div className="air-btns">
            <button className="on" disabled={saving} onClick={() => void saveCreds()}>{saving ? 'Saving…' : 'Save and log in'}</button>
            <button onClick={() => answerBrowserAsk(false)}>Cancel</button>
          </div>
        </div>
      ) : needFile ? (
        <div className="air-btns">
          <button
            onClick={() => {
              void pickUploadFile().then((path) => answerBrowserUpload(path));
            }}
          >
            Choose a file…
          </button>
          <button onClick={() => answerBrowserUpload(null)}>Cancel</button>
        </div>
      ) : (
        <div className="air-btns">
          <button className="on" onClick={() => answerBrowserAsk(true)}>
            {kind === 'approve-site' ? 'Allow this site' : kind === 'confirm' ? 'Yes, do it' : 'Continue'}
          </button>
          <button onClick={() => answerBrowserAsk(false)}>No, stop</button>
        </div>
      )}
    </div>
  );
}

/**
 * Asks the native browser for a file the user picks from their phone. Returns the file's
 * path on this phone, or null when they cancel. The picker itself is Android's own file
 * chooser (SAF), so only a file the user taps is ever handed to a website.
 */
async function pickUploadFile(): Promise<string | null> {
  try {
    const r = await browserPickFile();
    return r?.path || null;
  } catch {
    return null;
  }
}

/** The encrypted logins list: which sites may be logged in to, and what usernames are saved. */
function VaultCard({ onChanged }: { onChanged: () => void }) {
  const [host, setHost] = useState('');
  const [info, setInfo] = useState<{ accounts: SavedAccount[]; approved: boolean; host: string } | null>(null);
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);

  const look = async (u: string) => {
    setErr('');
    try {
      setInfo(await browserSaved(u));
    } catch (e) {
      setErr(String((e as Error)?.message ?? e));
    }
  };
  useEffect(() => {
    if (host.trim()) void look(host);
  }, [host]);

  const approve = async () => {
    setBusy(true);
    try {
      await browserApprove(host);
      await look(host);
      onChanged();
    } catch (e) { setErr(String((e as Error)?.message ?? e)); }
    setBusy(false);
  };
  const forget = async (u: string) => {
    setBusy(true);
    try {
      await browserForgetLogin(host, u);
      await look(host);
    } catch (e) { setErr(String((e as Error)?.message ?? e)); }
    setBusy(false);
  };
  const removeSite = async () => {
    if (!window.confirm(`Forget the login for ${info?.host || host}?`)) return;
    setBusy(true);
    try {
      await browserForgetLogin(host);
      await look(host);
      onChanged();
    } catch (e) { setErr(String((e as Error)?.message ?? e)); }
    setBusy(false);
  };

  return (
    <div className="ps-card air-card">
      <h4>Saved website logins (encrypted)</h4>
      <p className="jv-hint">
        Kept with AES-256-GCM in Android Keystore on this phone, never in cloud backups. Passwords are never shown here and never sent to the AI: when a task logs in, the browser types the password itself.
      </p>
      <label>
        Website
        <input value={host} onChange={(e) => setHost(e.target.value)} placeholder="github.com" autoCapitalize="none" inputMode="url" />
      </label>
      {err && <p className="jv-hint" role="alert">{err}</p>}
      {info && info.host && (
        <>
          <p className="jv-hint">
            <b>{info.host}</b>: {info.accounts.length} saved login{info.accounts.length === 1 ? '' : 's'}
            {info.approved ? ' · approved for automatic login' : ' · not approved yet'}
          </p>
          {!info.approved && (
            <div className="air-btns">
              <button disabled={busy} onClick={() => void approve()}>Approve logins for this site</button>
            </div>
          )}
          {info.accounts.length > 0 && (
            <div className="air-facts">
              {info.accounts.map((a) => (
                <div key={a.username} className="air-rem">
                  <div><b>{a.username}</b><small>{a.hasPassword ? 'Password saved (hidden)' : 'No password saved'}</small></div>
                  <div className="air-btns">
                    <button disabled={busy} onClick={() => void forget(a.username)}>Forget this login</button>
                  </div>
                </div>
              ))}
            </div>
          )}
          <div className="air-btns">
            {info.accounts.length > 0 && <button disabled={busy} onClick={() => void removeSite()}>Forget all for this site</button>}
          </div>
        </>
      )}
    </div>
  );
}

export function PhoneBrowser() {
  const [state, setState] = useState(browserTasksState);
  const [page, setPage] = useState<'tasks' | 'logins'>('tasks');
  const [, setTick] = useState(0);
  const [req, setReq] = useState('');

  useEffect(() => {
    const unsub = subscribeBrowserTasks(() => setState(browserTasksState()));
    setState(browserTasksState());
    return unsub;
  }, []);

  const { tasks, current } = state;
  const active = current && ['running', 'waiting', 'paused', 'planned'].includes(current.status);
  // The current task, else the newest. Stopped/failed/done tasks live in the history list below.
  const shown = current ?? tasks[0] ?? null;
  const history = tasks.filter((t) => t.id !== shown?.id);
  const paused = isBrowserTaskPaused();

  const run = () => {
    const r = req.trim();
    if (!r) return;
    setReq('');
    void startBrowserTask(r);
  };

  return (
    <>
      <style>{AIR_CSS + BROWSE_CSS}</style>
      <div className="air-btns" style={{ marginBottom: 12 }}>
        <button className={page === 'tasks' ? 'on' : ''} onClick={() => setPage('tasks')}>Tasks</button>
        <button className={page === 'logins' ? 'on' : ''} onClick={() => setPage('logins')}>Saved logins</button>
      </div>

      {page === 'logins' ? (
        <VaultCard onChanged={() => setTick((n) => n + 1)} />
      ) : (
        <>
          <div className="ps-card air-card">
            <h4>Do something on a website</h4>
            <p className="jv-hint">
              Say it in your own words, like “open github.com and log in” or “find my latest booking on makemytrip.com and tell me the dates”. The browser opens, does it step by step, and stops to ask before anything that pays, submits or changes your account.
            </p>
            <div className="air-form">
              <label>
                What should I do on the website?
                <input value={req} onChange={(e) => setReq(e.target.value)} placeholder="Open example.com and download my statement" maxLength={300} onKeyDown={(e) => { if (e.key === 'Enter') run(); }} />
              </label>
              <div className="air-btns">
                <button className="jv-reset jv-go" onClick={run} disabled={!req.trim() || !!active}>Start task</button>
                {active && <button onClick={() => stopBrowserTask()}>Stop</button>}
                {active && current?.status === 'running' && !paused && <button onClick={pauseBrowserTask}>Pause</button>}
                {paused && <button className="on" onClick={resumeBrowserTask}>Resume</button>}
              </div>
            </div>
          </div>

          {shown ? (
            <div className="ps-card air-card">
              <h4>{active ? 'Now' : 'Last task'}</h4>
              {shown.askText || shown.ask ? <AskBox task={shown} /> : null}
              <TaskCard task={shown} live={shown.id === (current?.id ?? shown.id)} />
            </div>
          ) : (
            <div className="ps-card air-card">
              <h4>No tasks yet</h4>
              <p className="jv-hint">Start one above, or just say “open the website and log in”.</p>
            </div>
          )}

          <div className="ps-card air-card">
            <h4>History</h4>
            {history.length ? (
              <>
                {history.slice(0, 12).map((t) => (
                  <div key={t.id} className="air-task">
                    <h5>{t.title || t.request}</h5>
                    <small>
                      <span className={`air-badge ${t.status === 'failed' ? 'fail' : ''}`}>{STATUS_LABEL[t.status]}</span>
                      {new Date(t.at).toLocaleString()}
                    </small>
                    {t.url && <small>{t.url}</small>}
                    {t.error && <p className="jv-hint" role="alert">{t.error}</p>}
                    {t.result && <p className="jv-hint">{t.result}</p>}
                    <div className="air-btns">
                      <button onClick={() => selectBrowserTask(t.id)}>Show steps</button>
                    </div>
                  </div>
                ))}
                <div className="air-btns">
                  <button onClick={() => { if (window.confirm('Delete the browser task history on this phone?')) clearBrowserHistory(); }}>Clear history</button>
                </div>
              </>
            ) : (
              <p className="jv-hint">Finished, failed and stopped tasks show up here.</p>
            )}
          </div>

          <div className="ps-card air-card">
            <h4>How it keeps you safe</h4>
            <ul className="air-checks">
              <li className="ok">Every new site needs your permission before I log in to it.</li>
              <li className="ok">Passwords stay encrypted on this phone and are never sent to the AI or saved in chat.</li>
              <li className="ok">Paying, buying, submitting an official application, deleting an account or publishing something always stops for your explicit yes.</li>
              <li className="ok">CAPTCHA, one-time codes and two-step checks are never bypassed: I pause and let you complete them.</li>
              <li className="ok">Stop is always on screen while the browser is working.</li>
            </ul>
          </div>
        </>
      )}
    </>
  );
}

