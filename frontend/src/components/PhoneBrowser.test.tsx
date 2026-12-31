import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it, vi } from 'vitest';

vi.mock('@tauri-apps/api/core', () => ({
  invoke: async (_cmd: string, args?: Record<string, unknown>) => {
    if (args && 'url' in args) return { accounts: [], approved: false, host: 'example.com' };
    return {};
  },
}));

import { PhoneBrowser } from './PhoneBrowser';

it('shows the task box, the safety rules and the saved-logins tab', () => {
  const html = renderToStaticMarkup(<PhoneBrowser />).replace(/<style>.*?<\/style>/gs, '');
  expect(html).toContain('Do something on a website');
  expect(html).toContain('Start task');
  expect(html).toContain('Tasks');
  expect(html).toContain('Saved logins');
  // the safety promises the user asked for are on the screen
  expect(html).toContain('Every new site needs your permission');
  expect(html).toContain('Passwords stay encrypted on this phone');
  expect(html).toContain('CAPTCHA, one-time codes');
  expect(html).toContain('Stop is always on screen');
});

it('starts with no running task and a hint how to begin', () => {
  const html = renderToStaticMarkup(<PhoneBrowser />).replace(/<style>.*?<\/style>/gs, '');
  expect(html).toContain('No tasks yet');
  expect(html).not.toContain('Pause');
});
