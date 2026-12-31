import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it } from 'vitest';
import { PhoneSkills, SKILLS_CSS } from './PhoneSkills';
import { catalogTotals } from '../lib/phoneSkills';

const html = renderToStaticMarkup(<PhoneSkills />).replace(/<style>.*?<\/style>/gs, '');
const t = catalogTotals();

it('shows the honest summary of what this phone can do', () => {
  expect(html).toContain('What this phone can do');
  expect(html).toContain(`<span>On this phone now</span><b>${t.integrated}</b>`);
  expect(html).toContain(`<span>Needs porting</span><b>${t.port}</b>`);
  expect(html).toContain(`<span>Not on the phone (PC/server only)</span><b>${t.unsupported}</b>`);
  expect(html).toContain(`<span>Everything audited</span><b>${t.total}</b>`);
  expect(html).toContain('Nothing is shown as working unless the phone really has it.');
});

it('lists skills with three clear states, in plain words', () => {
  expect(html).toContain('On this phone');
  expect(html).toContain('Needs porting');
  expect(html).toContain('Not on phone');
  expect(html).toContain('✓');
  expect(html).toContain('skills and tools');
  // real entries with real notes
  expect(html).toContain('browser_navigate');
  expect(html).toContain('shell_exec');
  expect(html).not.toMatch(/not reviewed individually/i);
});

it('has a search box and a group for every kind of thing upstream ships', () => {
  expect(html).toContain('Search skills and tools');
  for (const label of ['All', 'Upstream tools', 'Skill pipelines', 'Connectors', 'Messaging channels', 'AI engines', 'Speech', 'Security', 'Other packages', 'Examples, recipes &amp; templates'])
    expect(html, label).toContain(label);
  expect(SKILLS_CSS).toContain('.sk-item.ok');
  expect(SKILLS_CSS).toContain('.sk-search');
});
