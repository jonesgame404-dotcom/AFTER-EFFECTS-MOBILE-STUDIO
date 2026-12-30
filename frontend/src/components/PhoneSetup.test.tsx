import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it, vi } from 'vitest';

vi.mock('@tauri-apps/api/core', () => ({ Channel: class {}, invoke: async () => ({}) }));
import { loadLink } from '../lib/phone';
import type { GemmaState } from '../lib/brain';
import { GemmaStep } from './PhoneSetup';

const link = loadLink();
const html = (gemma: Partial<GemmaState> | null) =>
  renderToStaticMarkup(
    <GemmaStep link={link} gemma={gemma ? { state: 'none', done: 0, lowMemory: false, ...gemma } : null} onSave={vi.fn()} />,
  ).replace(/<style>.*?<\/style>/gs, '');

it('offers the Gemma download without requiring Wi-Fi', () => {
  const page = html({ state: 'none', metered: false });
  expect(page).toContain('Download (2.5 GB)');
  expect(page).not.toContain('on Wi‑Fi)');
  expect(page).toContain('Wait for Wi‑Fi instead');
});

it('asks before using 2.5 GB of mobile data, and allows it', () => {
  const page = html({ state: 'none', metered: true });
  expect(page).toContain('You’re on mobile data');
  expect(page).toContain('Download on mobile data (2.5 GB)');
  expect(page).toContain('Wait for Wi‑Fi');
});

it('says the download is on mobile data while it runs', () => {
  const page = html({ state: 'loading', done: 0.5, metered: true });
  expect(page).toContain('50%');
  expect(page).toContain('On mobile data');
});

it('offers to switch to mobile data when the download chose to wait for Wi-Fi', () => {
  const page = html({ state: 'waiting', done: 0.25, metered: true, wifiOnly: true });
  expect(page).toContain('Waiting for Wi‑Fi (25%)');
  expect(page).toContain('Use mobile data now (2.5 GB)');
});

it('says to connect when there is no network at all', () => {
  const page = html({ state: 'waiting', done: 0, metered: false, wifiOnly: false });
  expect(page).toContain('Waiting for the network');
  expect(page).not.toContain('Use mobile data now');
});
