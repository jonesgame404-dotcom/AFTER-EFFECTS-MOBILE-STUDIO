import { expect, it } from 'vitest';
import { SKILL_CATALOG, SKILL_GROUPS, STATE_LABEL, STATE_MARK, catalogCounts, catalogTotals, searchCatalog } from './phoneSkills';

it('lists the whole upstream inventory, not a sample', () => {
  const c = catalogCounts();
  expect(c.tools.total).toBe(56);
  expect(c.skills.total).toBe(20);
  expect(c.connectors.total).toBe(39);
  expect(c.channels.total).toBe(33); // 32 upstream + phone notifications
  expect(c.engines.total).toBe(10);
  expect(c.speech.total).toBe(9);
  expect(c.security.total).toBe(18);
  expect(c.packages.total).toBe(35);
  expect(c.packages.total).toBeGreaterThan(30);
  expect(c.examples.total).toBe(14);
  expect(catalogTotals().total).toBe(SKILL_CATALOG.length);
  expect(catalogTotals().total).toBeGreaterThan(200);
});

it('every group has items and every item has an honest state', () => {
  for (const g of SKILL_GROUPS) expect(catalogCounts()[g.id].total, g.id).toBeGreaterThan(0);
  for (const it of SKILL_CATALOG) {
    expect(['integrated', 'port', 'unsupported', 'partial'], it.name).toContain(it.state);
    expect(it.impl.trim().length, it.name).toBeGreaterThan(0);
    expect(it.impl, it.name).not.toMatch(/not reviewed/i);
  }
  for (const s of ['integrated', 'port', 'unsupported', 'partial'] as const) {
    expect(STATE_LABEL[s]).toBeTruthy();
    expect(STATE_MARK[s]).toBeTruthy();
  }
});

it('the things that are really on the phone are marked so, with a real implementation note', () => {
  const on = (name: string) => SKILL_CATALOG.find((i) => i.name === name);
  expect(on('calculator')?.state).toBe('integrated');
  expect(on('browser_navigate')?.state).toBe('integrated');
  expect(on('browser_axtree')?.state).toBe('integrated');
  expect(on('memory_store')?.state).toBe('integrated');
  expect(on('skill_manage')?.state).toBe('integrated');
  expect(on('llm')?.impl).toMatch(/BrainPlugin|Gemma/i);
  expect(on('web_search')?.state).toBe('integrated');
  // desktop-only tools are never claimed
  expect(on('shell_exec')?.state).toBe('unsupported');
  expect(on('code_interpreter')?.state).toBe('unsupported');
  expect(on('agent_spawn')?.state).toBe('unsupported');
});

it('searches by name, purpose and group', () => {
  expect(searchCatalog('chrome', 'tools').some((i) => i.name === 'browser_axtree')).toBe(true);
  expect(searchCatalog('weather', 'connectors').map((i) => i.name)).toContain('weather');
  expect(searchCatalog('calculator', 'tools').map((i) => i.name)).toContain('calculator');
  expect(searchCatalog('', 'speech').length).toBe(9);
  expect(searchCatalog('zzzz-nothing')).toEqual([]);
  expect(searchCatalog('memory').length).toBeGreaterThan(3);
});

it('keeps the total honest: what is not on the phone is the bigger part', () => {
  const t = catalogTotals();
  expect(t.integrated).toBeGreaterThan(40);
  expect(t.unsupported).toBeGreaterThan(t.integrated);
  expect(t.integrated + t.port + t.unsupported + t.partial).toBe(t.total);
});
