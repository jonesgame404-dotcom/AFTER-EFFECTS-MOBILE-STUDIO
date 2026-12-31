import { useMemo, useState } from 'react';
import {
  SKILL_CATALOG,
  SKILL_GROUPS,
  STATE_LABEL,
  STATE_MARK,
  catalogCounts,
  catalogTotals,
  searchCatalog,
  type CatalogItem,
  type SkillGroup,
  type SkillState,
} from '../lib/phoneSkills';
import { AIR_CSS } from './airCss';

/**
 * Skill Manager (v2.2.0): every tool, skill pipeline, connector, channel, engine and speech
 * service OpenUltron ships, with what really exists on this phone.
 *
 * Nothing here is a switch that pretends. Each row says what happens on the phone today:
 *   ✓ On this phone      — implemented with official Android APIs; the note says where.
 *   ◐ Partly on phone   — some of it exists, see the note.
 *   ◇ Needs porting      — possible on Android, not built yet.
 *   —  Not on phone      — desktop/server only; the reason is shown.
 */
const STATE_CSS: Record<SkillState, string> = {
  integrated: 'ok',
  port: 'todo',
  unsupported: 'no',
  partial: 'part',
};

function ItemRow({ it }: { it: CatalogItem }) {
  return (
    <li className={`sk-item ${STATE_CSS[it.state]}`}>
      <div className="sk-head">
        <b>{it.name}</b>
        <span className="sk-state" aria-label={STATE_LABEL[it.state]}>{STATE_MARK[it.state]} {STATE_LABEL[it.state]}</span>
      </div>
      {it.notes ? <p className="sk-note">{it.notes}</p> : null}
      <p className="sk-impl">{it.impl || (it.state === 'integrated' ? 'On this phone.' : '—')}</p>
      <small>{it.group === 'tools' ? `tool · ${it.category}` : it.category}</small>
    </li>
  );
}

export function PhoneSkills() {
  const [group, setGroup] = useState<SkillGroup | 'all'>('all');
  const [q, setQ] = useState('');
  const counts = useMemo(() => catalogCounts(), []);
  const totals = useMemo(() => catalogTotals(), []);
  const items = useMemo(() => searchCatalog(q, group === 'all' ? undefined : group), [q, group]);
  const hint = group === 'all' ? '' : SKILL_GROUPS.find((g) => g.id === group)?.hint ?? '';

  return (
    <>
      <style>{AIR_CSS}</style>
      <div className="ps-card air-card sk-card">
        <h4>What this phone can do</h4>
        <div className="air-grid">
          <span>On this phone now</span><b>{totals.integrated}</b>
          <span>Partly on the phone</span><b>{totals.partial}</b>
          <span>Needs porting</span><b>{totals.port}</b>
          <span>Not on the phone (PC/server only)</span><b>{totals.unsupported}</b>
          <span>Everything audited</span><b>{totals.total}</b>
        </div>
        <p className="jv-hint">Every tool, skill pipeline, connector, channel, engine and speech service in OpenUltron is listed. Nothing is shown as working unless the phone really has it.</p>
      </div>

      <label className="sk-search">
        Search skills and tools
        <input
          value={q}
          onChange={(e) => setQ(e.target.value)}
          placeholder="weather, browser, memory, calculator…"
          spellCheck={false}
          autoCapitalize="none"
          inputMode="search"
        />
      </label>

      <div className="sk-tabs" role="tablist" aria-label="Groups">
        <button role="tab" aria-selected={group === 'all'} className={group === 'all' ? 'on' : ''} onClick={() => setGroup('all')}>
          All <small>{totals.total}</small>
        </button>
        {SKILL_GROUPS.map((g) => (
          <button key={g.id} role="tab" aria-selected={group === g.id} className={group === g.id ? 'on' : ''} onClick={() => setGroup(g.id)}>
            {g.label} <small>{counts[g.id].total}</small>
          </button>
        ))}
      </div>

      {hint && <p className="jv-hint">{hint}</p>}

      {items.length === 0 ? (
        <p className="jv-hint" role="status">Nothing matches “{q}”. Try “weather”, “browser” or “memory”.</p>
      ) : (
        <ul className="sk-list" aria-label={`${items.length} items`}>
          {items.slice(0, 300).map((it) => (
            <ItemRow key={`${it.group}:${it.name}`} it={it} />
          ))}
        </ul>
      )}
      {items.length > 300 && <p className="jv-hint">Showing the first 300 of {items.length}. Narrow it down with search or a group.</p>}
      <p className="jv-hint">This is a catalogue of what exists, generated from the OpenUltron audit. Your own settings stay in Privacy and your apps.</p>
    </>
  );
}

/** CSS for the Skill Manager (appended after AIR_CSS rules in PhoneSettings). */
export const SKILLS_CSS = `
.sk-search{display:flex;flex-direction:column;gap:8px;font-size:15px;color:var(--muted)}
.sk-search input{width:100%;border-radius:999px}
.sk-tabs{display:flex;flex-wrap:wrap;gap:8px}
.sk-tabs button{display:flex;align-items:center;gap:6px;min-height:40px;padding:8px 14px;border:1px solid var(--edge);border-radius:999px;background:rgba(255,255,255,.04);color:var(--text);font:500 14px/1.2 "Geist Variable",sans-serif;cursor:pointer}
.sk-tabs button.on{background:var(--acc);border-color:var(--acc);color:#0a0303}
.sk-tabs small{font-size:12px;opacity:.75}
.sk-list{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:10px}
.sk-item{padding:12px 16px;border:1px solid var(--edge);border-radius:18px;background:#1d0b0b}
.sk-head{display:flex;align-items:baseline;justify-content:space-between;gap:10px;flex-wrap:wrap}
.sk-head b{font:500 16px/1.3 "Geist Variable",sans-serif;color:var(--text);overflow-wrap:anywhere}
.sk-state{flex:none;font-size:13px;color:var(--muted)}
.sk-item.ok .sk-state{color:#4be08a}
.sk-item.part .sk-state{color:#e8b84b}
.sk-item.todo .sk-state{color:#8ab4f8}
.sk-item.no .sk-state{color:var(--muted)}
.sk-impl{margin:6px 0 0;font-size:14px;line-height:1.4;color:var(--text);opacity:.85;text-wrap:pretty}
.sk-note{margin:4px 0 0;font-size:13px;line-height:1.4;color:var(--muted);text-wrap:pretty}
.sk-item small{display:block;margin-top:6px;font-size:12px;color:var(--muted);letter-spacing:.02em}
`;
