import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { ArrowLeft, AudioLines, BellRing, Brain, ChevronRight, CircleHelp, ExternalLink, Heart, KeyRound, MessageSquareText, Monitor, Palette, Smartphone, type LucideIcon } from 'lucide-react';
import { cloudNames, errorText, openKeyPage } from '../lib/brain';
import { onNativePhone, onWebPhone, type PhoneLink } from '../lib/phone';
import { PhoneVoicePicker } from './PhoneVoicePicker';
import { PhoneControl } from './PhoneControl';
import { PhoneReminders } from './PhoneReminders';
import { PhonePrivacy } from './PhonePrivacy';
import { PhoneDiagnostics } from './PhoneDiagnostics';
import { PhoneMemory } from './PhoneMemory';
import { NOTES, type Notes } from '../lib/releaseNotes';
import type { License } from '../lib/license';
import type { Settings } from '../pages/UltronPage';
import { OtherAi, PhoneLinkSettings, WebLinkSettings } from './PhoneLink';
import { GemmaStep, KeyStep, SETUP_CSS, useGemma } from './PhoneSetup';
import { UpdateRow, type UpdateState } from './PhoneUpdate';

/**
 * Settings on the phone, laid out like Android's own: a short menu with the current value under
 * each name, every topic on its own page, and "About and help" last. The PC keeps its drawer.
 */
export type SettingsPage = 'menu' | 'ai' | 'gemma' | 'other' | 'pc' | 'voice' | 'talk' | 'look' | 'support' | 'about' | 'help' | 'notes' | 'phone' | 'reminders' | 'privacy' | 'diag' | 'memory';
const PARENT: Partial<Record<SettingsPage, SettingsPage>> = { gemma: 'ai', other: 'ai', help: 'about', notes: 'about' };
/** Where "back" goes; null closes Settings. */
export const pageBefore = (page: SettingsPage): SettingsPage | null => (page === 'menu' ? null : PARENT[page] ?? 'menu');

const TITLES: Record<SettingsPage, string> = {
  menu: 'Settings',
  ai: 'AI and keys',
  gemma: 'Gemma on this phone',
  other: 'Another AI',
  pc: 'Your PC',
  voice: 'Voice and language',
  talk: 'Conversation',
  look: 'Look and theme',
  support: 'Support Ultron',
  about: 'About and help',
  help: 'What you can say',
  notes: 'What’s new',
  phone: 'Phone control',
  reminders: 'Reminders & routines',
  privacy: 'Privacy & permissions',
  diag: 'Diagnostics',
  memory: 'Memory & history',
};
const LANGS: Record<Settings['lang'], string> = {
  'en-IN': 'English (India)',
  'en-GB': 'English (UK)',
  'en-US': 'English (US)',
  'hi-IN': 'Hindi',
  'kn-IN': 'Kannada (ಕನ್ನಡ)',
  'pt-BR': 'Português (Brasil)',
  'es-ES': 'Español',
  'it-IT': 'Italiano',
};
type LookId = Settings['orb'] | 'holo' | 'humanoid';
const LOOKS: [LookId, string, string][] = [
  ['neural', 'Neural orb', 'The orb that reacts to everything'],
  ['classic', 'Web orb', 'A glowing web. Lighter, for older phones'],
  ['holo', 'Hologram (ARIA)', 'Holographic female assistant: lip-sync, expressions, blue/cyan/violet'],
  ['humanoid', 'Humanoid', 'The original full-screen humanoid'],
];
const lookOf = (s: Settings): LookId => (s.look === 'holo' ? 'holo' : s.look === 'humanoid' ? 'humanoid' : s.orb);
const HELP: [title: string, text: string, say?: string][] = [
  ['Talk to it', 'Tap the orb and speak, or type below.', 'What’s the weather in Pune?'],
  ['Quick commands', 'Alarms, timers, music, volume, calls and opening apps work at once, without an AI key.', 'Set a timer for 10 minutes'],
  ['Show it something', 'Tap the camera, point it at a menu, a plant or a page, and ask.', 'Translate this'],
  ['Let it use your apps', 'Tap the crosshair and say the task. Pilot asks before it posts, sends, buys or deletes, and STOP ends it.', 'Open the calculator and work out 5 plus 4'],
  ['Memory', 'It keeps what you tell it on this phone.', 'Remember that I park on level 3'],
  ['Change the look', 'Tap the figure at the top, or say it.', 'Humanoid mode'],
  ['With your PC', 'When it’s linked, your PC gets the commands. Add “on my phone” to do them here.', 'Set an alarm for 7 on my phone'],
];

const WEB_HELP = ['Talk to it', 'Show it something']; // the rest needs the Android app

type Props = {
  page: SettingsPage;
  onPage: (p: SettingsPage | null) => void;
  settings: Settings;
  update: (patch: Partial<Settings>) => void;
  onReset: () => void;
  onLook: (look: Settings['look'], orb: Settings['orb']) => void;
  accents: Record<Settings['accent'], { label: string; c: string }>;
  pcVoices: readonly (readonly [id: string, name: string])[];
  phoneVoices: SpeechSynthesisVoice[];
  link: PhoneLink;
  linked: boolean; // the PC answers right now
  onLink: (l: PhoneLink) => void;
  onSave: (l: PhoneLink) => void;
  onScan: () => void;
  onForget: () => void;
  adhd: boolean | null; // null: kept on the PC, which isn't there
  onAdhd: (on: boolean) => void;
  supporter: License | null;
  onKey: (key: string) => Promise<boolean>;
  onSupport: () => void;
  updates: UpdateState;
};

export function PhoneSettings(p: Props) {
  const { page, onPage: go, settings: s, update, link } = p;
  const web = onWebPhone(); // the PC has the AI and its keys
  const gemma = useGemma();
  const title = useRef<HTMLHeadingElement>(null);
  const body = useRef<HTMLElement>(null);
  useEffect(() => {
    if (body.current) body.current.scrollTop = 0;
    title.current?.focus({ preventScroll: true }); // a screen reader says where you are
  }, [page]);

  const clouds = cloudNames(link);
  const version = p.updates.mine.split('-')[0];
  const found = p.updates.update?.version;
  const male = s.kokoroVoice[1] === 'm';
  const voiceName = !p.linked || s.engine !== 'browser' ? (male ? 'Male' : 'Female') : 'Phone voice';

  return (
    <aside ref={body} className="jv-drawer ps" role="dialog" aria-modal="true" aria-labelledby="ps-title">
      <style>{SETUP_CSS + CSS}</style>
      <header className="ps-head">
        <button className="ph-ico" onClick={() => go(pageBefore(page))} aria-label={page === 'menu' ? 'Close settings' : 'Back'}><ArrowLeft size={24} /></button>
        <h2 id="ps-title" ref={title} tabIndex={-1}>{TITLES[page]}</h2>
      </header>
      <div className="ps-page" key={page}>
        {page === 'menu' && (
          <>
            <Card>
              {!web && <Row icon={KeyRound} name="AI and keys" now={clouds.join(', ') || (gemma?.state === 'ready' ? 'Gemma on this phone' : 'Add a free key')} onClick={() => go('ai')} />}
              <Row icon={Monitor} name="Your PC" now={!web && link.standalone ? 'Not used' : p.linked ? 'Linked' : (web || link.address) && link.key ? 'Not answering' : 'Not linked yet'} onClick={() => go('pc')} />
            </Card>
            <Card>
              <Row icon={AudioLines} name="Voice and language" now={`${voiceName}, ${LANGS[s.lang]}`} onClick={() => go('voice')} />
              <Row icon={MessageSquareText} name="Conversation" now={`${s.replyStyle === 'short' ? 'Short' : 'Detailed'} replies${s.callMe ? `, calls you ${s.callMe}` : ''}`} onClick={() => go('talk')} />
              <Row icon={Palette} name="Look and theme" now={`${LOOKS.find(([l]) => l === lookOf(s))?.[1]}, ${p.accents[s.accent].label}`} onClick={() => go('look')} />
              {!web && <Row icon={Smartphone} name="Phone control" now="Battery, volume, flashlight, apps" onClick={() => go('phone')} />}
              {!web && <Row icon={BellRing} name="Reminders & routines" now="Alarms that ring with the app closed" onClick={() => go('reminders')} />}
              <Row icon={Brain} name="Memory & history" now="What it remembers and your chats" onClick={() => go('memory')} />
            </Card>
            <Card>
              <Row icon={Heart} name="Support Ultron" now={p.supporter ? `Thank you, ${p.supporter.who}` : 'Ultron is free. Help keep it going'} onClick={() => go('support')} />
              {!web && <Row icon={CircleHelp} name="Privacy & permissions" now="What it can use, and what stays here" onClick={() => go('privacy')} />}
              <Row icon={CircleHelp} name="About and help" now={web ? 'What you can say, privacy, source code' : found ? `Version ${found} is ready for you` : `Version ${version}`} dot={!!found} onClick={() => go('about')} />
            </Card>
          </>
        )}

        {page === 'ai' && (
          <>
            <div className="pu ps-pu"><KeyStep link={link} onSave={p.onSave} /></div>
            <Card>
              <Row name="Gemma on this phone" now={gemma?.state === 'ready' ? 'Ready, works without internet' : 'Private and free, no key. 2.5 GB'} onClick={() => go('gemma')} />
              <Row name="Another AI" now={link.cloudKey ? 'Key added' : 'Any service with an OpenAI-style address'} onClick={() => go('other')} />
            </Card>
          </>
        )}
        {page === 'gemma' && <div className="pu ps-pu"><GemmaStep link={link} gemma={gemma} onSave={p.onSave} /></div>}
        {page === 'other' && <OtherAi link={link} onChange={p.onLink} onSave={p.onSave} />}

        {page === 'pc' && (
          <>
            {web ? (
              <WebLinkSettings link={link} linked={p.linked} onChange={p.onLink} onSave={p.onSave} onForget={p.onForget} />
            ) : (
              <PhoneLinkSettings link={link} linked={p.linked} onChange={p.onLink} onSave={p.onSave} onScan={p.onScan} onForget={p.onForget} />
            )}
            {p.linked && (
              <label>
                Your PC answers with
                <select value={s.model} onChange={(e) => update({ model: e.target.value as Settings['model'] })}>
                  <option value="ultron-free">Cloud first (fast, free)</option>
                  <option value="qwen3.5:2b">Its own AI only (private, slower)</option>
                </select>
              </label>
            )}
          </>
        )}

        {page === 'voice' && (
          <>
            <label>
              Language you speak
              <select value={s.lang} onChange={(e) => update({ lang: e.target.value as Settings['lang'] })}>
                {(Object.keys(LANGS) as Settings['lang'][]).map((l) => <option key={l} value={l}>{LANGS[l]}</option>)}
              </select>
            </label>
            {p.linked && (
              <label>
                Voice engine
                <select value={s.engine} onChange={(e) => update({ engine: e.target.value as Settings['engine'] })}>
                  <option value="ultron">Ultron (deep, metallic)</option>
                  <option value="browser">Phone voice (instant)</option>
                  <option value="kokoro">Kokoro (your PC, about 3 s per sentence)</option>
                </select>
              </label>
            )}
            {!p.linked && !web ? (
              <Pick name="Voice" now={male ? 'bm_george' : 'bf_emma'} from={[['bm_george', 'Male'], ['bf_emma', 'Female']]} onPick={(v) => update({ kokoroVoice: v })} />
            ) : s.engine === 'browser' ? (
              <label>
                Voice
                <select value={s.browserVoice} onChange={(e) => update({ browserVoice: e.target.value })}>
                  <option value="">Auto (best British voice)</option>
                  {p.phoneVoices.filter((v) => /^en/i.test(v.lang)).map((v) => <option key={v.name} value={v.name}>{v.name} · {v.lang}</option>)}
                </select>
              </label>
            ) : (
              <label>
                Voice
                <select value={s.kokoroVoice} onChange={(e) => update({ kokoroVoice: e.target.value })}>
                  {p.pcVoices.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
                </select>
              </label>
            )}
            <label>
              <span>Speaking speed <output>{s.rate.toFixed(2)}×</output></span>
              <input type="range" min="0.7" max="1.5" step="0.05" value={s.rate} onChange={(e) => update({ rate: Number(e.target.value) })} />
            </label>
            <label>
              <span>Voice pitch <output>{s.pitch < 1 ? 'lower' : s.pitch > 1 ? 'higher' : 'normal'}</output></span>
              <input type="range" min="0.6" max="1.4" step="0.05" value={s.pitch} onChange={(e) => update({ pitch: Number(e.target.value) })} />
            </label>
            <label>
              <span>Voice volume <output>{Math.round(s.volume * 100)}%</output></span>
              <input type="range" min="0.2" max="1" step="0.05" value={s.volume} onChange={(e) => update({ volume: Number(e.target.value) })} />
            </label>
            {onNativePhone() && <PhoneVoicePicker lang={s.lang} value={s.phoneVoice} onChange={(v) => update({ phoneVoice: v })} />}
            <Card>
              <Switch name="Say “Ultron” to start" now="Follow-ups within 30 seconds don’t need it" on={s.wakeWord} onFlip={(on) => update({ wakeWord: on })} />
            </Card>
          </>
        )}

        {page === 'talk' && (
          <>
            <Pick name="Replies" now={s.replyStyle} from={[['short', 'Short'], ['detailed', 'Detailed']]} onPick={(v) => update({ replyStyle: v })} />
            <label>
              Ultron calls you
              <input value={s.callMe} onChange={(e) => update({ callMe: e.target.value })} placeholder="sir" />
            </label>
            <label>
              Who made it, when someone asks
              <input value={s.creator} onChange={(e) => update({ creator: e.target.value })} placeholder="Your name" />
              <small>Stays on this phone.</small>
            </label>
            {p.adhd !== null && (
              <Card>
                <Switch name="ADHD mode" now="Short answers, the next step first, one step at a time. Kept on your PC" on={p.adhd} onFlip={p.onAdhd} />
              </Card>
            )}
          </>
        )}

        {page === 'look' && (
          <>
            <fieldset>
              <legend>Your default look</legend>
              <Card>
                {LOOKS.filter(([l]) => !web || (l !== 'humanoid' && l !== 'holo')).map(([l, name, about]) => (
                  <label key={l} className="ps-row">
                    <span><b>{name}</b><small>{about}</small></span>
                    <input type="radio" name="look" checked={lookOf(s) === l}
                      onChange={() => p.onLook(l === 'humanoid' ? 'humanoid' : l === 'holo' ? 'holo' : 'orb', l === 'humanoid' || l === 'holo' ? s.orb : l)} />
                  </label>
                ))}
              </Card>
            </fieldset>
            {!web && <p className="jv-hint">Ultron opens with this one. Say “humanoid mode” or “orb mode”, or tap the figure at the top, to change it for now.</p>}
            <fieldset>
              <legend>Colour <output>{p.accents[s.accent].label}</output></legend>
              <div className="jv-swatches">
                {(Object.keys(p.accents) as Settings['accent'][]).map((k) => (
                  <button key={k} className={s.accent === k ? 'on' : ''} style={{ '--sw': p.accents[k].c } as CSSProperties} onClick={() => update({ accent: k })} aria-label={p.accents[k].label} aria-pressed={s.accent === k} />
                ))}
              </div>
            </fieldset>
          </>
        )}

        {page === 'phone' && <PhoneControl />}
        {page === 'reminders' && <PhoneReminders />}
        {page === 'privacy' && <PhonePrivacy />}
        {page === 'diag' && <PhoneDiagnostics />}
        {page === 'memory' && <PhoneMemory />}

        {page === 'support' && <Support supporter={p.supporter} onKey={p.onKey} onSupport={p.onSupport} />}

        {page === 'about' && (
          <>
            {!web && <UpdateRow s={p.updates} />}
            <Card>
              {!web && <Row name="What’s new" now="What changed in each version" onClick={() => go('notes')} />}
              <Row name="What you can say" now="Examples for everything Ultron does" onClick={() => go('help')} />
              {!web && <Row name="Diagnostics" now="Versions, permissions, speech: a health check" onClick={() => go('diag')} />}
            </Card>
            <Links from={[['problem', 'Report a problem', 'Opens GitHub. Never post your AI keys'], ['privacy', 'Privacy', 'What leaves your phone, and where it goes'], ['star', 'Source code', 'Open source (Apache-2.0) on GitHub']]} />
            <h3>Credits</h3>
            <p className="jv-hint">
              My Personal AI Assistant is built on OpenUltron by Nitish and contributors (Apache-2.0). Its humanoid, Pilot, brain plugins
              and interface are their work; the holographic assistant, phone control, reminders and voice tuning are added here.
            </p>
            <Links from={[['instagram', 'Original author', '@mrashwathama (OpenUltron)'], ...(web ? [] : [['credits', 'Open projects', 'What Pilot and the humanoid build on'] as ['credits', string, string]])]} />
            <Reset onReset={p.onReset} />
          </>
        )}
        {page === 'help' && (
          <Card>
            {HELP.filter(([name]) => !web || WEB_HELP.includes(name)).map(([name, text, say]) => (
              <div key={name} className="ps-text">
                <b>{name}</b>
                <p>{text}</p>
                {say && <q>{say}</q>}
              </div>
            ))}
          </Card>
        )}
        {page === 'notes' && (
          <>
            {NOTES.map((n) => (
              <section key={n.version} aria-labelledby={`v${n.version}`}>
                <h3 id={`v${n.version}`}>Version {n.version}{n.version === version && <small>You have this one</small>}</h3>
                <Card><Changes notes={n} /></Card>
              </section>
            ))}
            <Links from={[['releases', 'All versions', 'On GitHub']]} />
          </>
        )}
      </div>
    </aside>
  );
}

/** Once after an update: what the new version brings. */
export function WhatsNew({ notes, onClose }: { notes: Notes; onClose: () => void }) {
  return (
    <div className="ph-scrim up-over" onClick={onClose}>
      <style>{CSS}</style>
      <section className="ph-sheet ps-new" role="dialog" aria-modal="true" aria-labelledby="ps-new" onClick={(e) => e.stopPropagation()}>
        <h2 id="ps-new">What’s new in {notes.version}</h2>
        <div className="ps-scroll" tabIndex={0} role="group" aria-label="Changes"><Changes notes={notes} /></div>
        <button className="ph-start" autoFocus onClick={onClose}>Got it</button>
      </section>
    </div>
  );
}

const Changes = ({ notes }: { notes: Notes }) => notes.items.map(([name, text]) => <div key={name} className="ps-text"><b>{name}</b><p>{text}</p></div>);
const Card = ({ children }: { children: ReactNode }) => <div className="ps-card">{children}</div>;

function Row({ icon: Icon, name, now, dot, out, onClick }: { icon?: LucideIcon; name: string; now: string; dot?: boolean; out?: boolean; onClick: () => void }) {
  return (
    <button className="ps-row" onClick={onClick}>
      {Icon && <Icon size={24} strokeWidth={1.75} aria-hidden />}
      <span><b>{name}</b><small className={dot ? 'on' : ''}>{now}</small></span>
      {out ? <ExternalLink size={18} aria-hidden /> : <ChevronRight size={20} aria-hidden />}
    </button>
  );
}

function Switch({ name, now, on, onFlip }: { name: string; now: string; on: boolean; onFlip: (on: boolean) => void }) {
  return (
    <label className="ps-row">
      <span><b>{name}</b><small>{now}</small></span>
      <input type="checkbox" role="switch" checked={on} onChange={(e) => onFlip(e.target.checked)} />
    </label>
  );
}

/** One of two: both are in sight, one tap. */
function Pick<T extends string>({ name, now, from, onPick }: { name: string; now: T; from: [T, string][]; onPick: (v: T) => void }) {
  return (
    <div className="ps-pick">
      <span>{name}</span>
      <div className="ph-tabs pl-mode" role="group" aria-label={name}>
        {from.map(([v, label]) => <button key={v} aria-pressed={now === v} onClick={() => onPick(v)}>{label}</button>)}
      </div>
    </div>
  );
}

function Links({ from }: { from: [page: Parameters<typeof openKeyPage>[0], name: string, now: string][] }) {
  const [note, setNote] = useState('');
  return (
    <>
      <Card>
        {from.map(([page, name, now]) => <Row key={page} out name={name} now={now} onClick={() => (setNote(''), void openKeyPage(page).catch((e) => setNote(errorText(e))))} />)}
      </Card>
      {note && <p className="jv-hint" role="alert">{note}</p>}
    </>
  );
}

function Reset({ onReset }: { onReset: () => void }) {
  const [step, setStep] = useState<'' | 'ask' | 'done'>('');
  if (step !== 'ask')
    return (
      <>
        <button className="jv-reset" onClick={() => setStep('ask')}>Reset settings</button>
        {step && <p className="jv-hint" role="status">Done. Everything is back to how it came.</p>}
      </>
    );
  return (
    <div className="ps-ask" role="alertdialog" aria-label="Reset settings?">
      <p>Voice, language, conversation, look and colour go back to how they came. Your AI keys, PC link and memory stay.</p>
      <button className="jv-reset jv-go" onClick={() => (onReset(), setStep('done'))}>Yes, reset</button>
      <button className="jv-reset" autoFocus onClick={() => setStep('')}>Cancel</button>
    </div>
  );
}

function Support({ supporter, onKey, onSupport }: { supporter: Props['supporter']; onKey: Props['onKey']; onSupport: () => void }) {
  const [key, setKey] = useState('');
  const [bad, setBad] = useState(false);
  return (
    <>
      <p className="jv-hint">Ultron is free and open source. A small tip pays for the time that goes into it.</p>
      <button className="jv-reset jv-go" onClick={onSupport}>Support Ultron</button>
      {supporter ? (
        <p className="jv-hint">Thank you, {supporter.who}. New features reach you first{supporter.exp < '2090' ? `, until ${supporter.exp}` : ''}.</p>
      ) : (
        <form onSubmit={(e) => (e.preventDefault(), void onKey(key).then((ok) => setBad(!ok)))}>
          <label>
            Supporter key
            <input value={key} onChange={(e) => (setKey(e.target.value), setBad(false))} placeholder="PRO1...." spellCheck={false} autoCapitalize="none" />
          </label>
          <button className="jv-reset" disabled={!key.trim()}>Add key</button>
          <p className="jv-hint" role="status">
            {bad ? 'That key is not valid, or it has run out.' : 'Supporters get new features about six weeks before everyone else. Everything else stays free.'}
          </p>
        </form>
      )}
    </>
  );
}

const CSS = `
.jv-phone .jv-drawer.ps{position:fixed;inset:0;z-index:10;display:block;color-scheme:dark;padding-top:0;animation:ps-in .22s cubic-bezier(.2,.8,.2,1)}
.ps-head{position:sticky;top:0;z-index:2;display:flex;align-items:center;gap:8px;max-width:640px;margin:0 auto;padding:max(env(safe-area-inset-top),36px) 0 14px;background:#0d0404}
.ps-head .ph-ico{flex:none;margin-left:-10px}
.jv-phone .ps-head h2{flex:1;min-width:0;line-height:1.15;outline:none;overflow-wrap:anywhere}
.ps-page{display:flex;flex-direction:column;gap:22px;max-width:640px;margin:0 auto;padding-top:6px;animation:ps-in .22s cubic-bezier(.2,.8,.2,1)}
@keyframes ps-in{from{opacity:0;transform:translateX(24px)}}
.ps-card{overflow:hidden;border:1px solid var(--edge);border-radius:24px;background:#1d0b0b}
.ps-card>*+*{border-top:1px solid var(--edge)}
.jv-phone .jv-drawer .ps-row{display:flex;flex-direction:row;align-items:center;gap:18px;width:100%;min-height:72px;padding:12px 18px;border-width:0;background:none;color:var(--text);text-align:left;font:400 16px/1.35 "Geist Variable",sans-serif}
.ps-card>.ps-row+.ps-row{border-top:1px solid var(--edge)!important}
.ps-row:active{background:rgba(255,255,255,.07)}
.ps-row:focus-visible{outline-offset:-3px}
.ps-row>svg{flex:none;color:var(--muted)}.ps-row>svg:first-child{color:color-mix(in srgb,var(--acc) 62%,#fff)}
.ps-row span{flex:1;min-width:0}.ps b,.ps-new b{font-weight:500}.ps-row b{display:block;font-size:17px}
.ps small{display:block;margin-top:2px;font-size:14px;line-height:1.4;color:var(--muted);overflow-wrap:anywhere}
.ps small.on{color:var(--text)}.ps small.on::before{content:"";display:inline-block;width:8px;height:8px;margin-right:8px;border-radius:50%;background:var(--acc)}
.ps legend output{float:none;margin-left:10px;font-size:15px;font-weight:400;color:var(--muted)}
.ps-pick{display:flex;flex-direction:column;gap:8px;font-size:15px;color:var(--muted)}
.ps-pick .ph-tabs button,.ps .pl-mode button{min-width:0;padding-inline:8px;overflow-wrap:anywhere}
.ps input[type=radio]{flex:none;width:24px;height:24px;margin:0;accent-color:var(--acc)}
.ps-text{padding:16px 18px;font-size:16px;line-height:1.45}.ps-text b{font-size:17px}
.ps-text p{margin:4px 0 0;color:var(--muted);text-wrap:pretty}.ps-text q{display:block;margin-top:8px;color:var(--text)}
.ps h3{display:flex;flex-wrap:wrap;align-items:baseline;gap:2px 12px;margin:0 0 10px;font:500 18px/1.3 "Geist Variable",sans-serif;color:var(--text)}
.ps h3 small{margin:0}
.ps form,.ps-ask{display:flex;flex-direction:column;gap:14px}.ps-ask p{margin:0;font-size:16px;line-height:1.45;color:var(--text)}
.ps .jv-hint{margin:0}.ps .jv-reset{flex:none}
.jv-phone .jv-drawer .pu.ps-pu{position:static;padding:0;overflow:visible;background:none}
.jv-phone .ps-new{height:auto;max-height:86dvh;padding:28px 0 max(env(safe-area-inset-bottom),20px)}
.ps-new h2{margin:0;padding:0 24px 8px;font:400 26px/1.2 "Geist Variable",sans-serif;letter-spacing:-.02em}
.ps-scroll{flex:1;min-height:0;overflow-y:auto;padding:0 6px;margin-bottom:14px}.ps-scroll>*+*{border-top:1px solid var(--edge)}
.ps-new .ph-start{flex:none}
/* narrow phones, big text: the colours wrap */
.jv-phone .ps .jv-swatches{flex-wrap:wrap;justify-content:flex-start;gap:12px}
@media (prefers-reduced-motion:reduce){.jv-phone .jv-drawer.ps,.ps-page{animation:none}}
/* Phone control / reminders / privacy / diagnostics (MY PERSONAL AI ASSISTANT) */
.air-card{padding:16px 18px;display:flex;flex-direction:column;gap:12px}
.air-card>*+*{border-top:0}
.air-card h4{margin:0;font:500 17px/1.3 "Geist Variable",sans-serif;color:var(--text)}
.air-grid{display:grid;grid-template-columns:auto 1fr;gap:8px 16px;align-items:baseline;font-size:15px}
.air-grid>span:nth-child(odd){color:var(--muted)}
.air-grid>b{font-weight:500;text-align:right;color:var(--text)}
.air-btns{display:flex;flex-wrap:wrap;gap:8px}
.air-btns button{flex:0 1 auto;min-height:44px;padding:10px 16px;border:1px solid var(--edge);border-radius:999px;background:rgba(255,255,255,.04);color:var(--text);font:500 14px/1.2 "Geist Variable",sans-serif;cursor:pointer}
.air-btns button.on{background:var(--acc);border-color:var(--acc);color:#0a0303}
.air-btns button:active{opacity:.7}
.air-apps{display:flex;flex-wrap:wrap;gap:6px;max-height:38dvh;overflow-y:auto}
.air-apps button{padding:8px 12px;border:1px solid var(--edge);border-radius:999px;background:none;color:var(--text);font-size:14px;cursor:pointer}
.air-rem{display:flex;flex-direction:column;gap:8px;padding:10px 0}
.air-rem+.air-rem{border-top:1px solid var(--edge)}
.air-rem.off b,.air-rem.off small{opacity:.55}
.air-rem b{display:block;font-size:16px;font-weight:500}
.air-rem small{display:block;margin-top:2px;font-size:13px;color:var(--muted)}
.air-perm{display:flex;align-items:center;gap:14px;padding:8px 0}
.air-perm+.air-perm{border-top:1px solid var(--edge)}
.air-perm span:first-child{flex:1;min-width:0}
.air-perm b{display:block;font-size:16px;font-weight:500}
.air-perm small{display:block;margin-top:2px;font-size:13px;color:var(--muted)}
.air-on{flex:none;padding:4px 12px;border-radius:999px;background:rgba(75,224,138,.16);color:#4be08a;font-size:13px;font-weight:600}
.air-off{flex:none;padding:4px 12px;border-radius:999px;background:rgba(255,255,255,.08);color:var(--muted);font-size:13px;font-weight:600}
.air-big{font:500 30px/1 "Geist Variable",sans-serif;letter-spacing:-.02em;color:var(--text)}
.air-checks{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:8px;font-size:15px}
.air-checks li.ok{color:#4be08a}
.air-checks li.bad{color:var(--muted)}
.air-facts{display:flex;flex-direction:column}
`;
