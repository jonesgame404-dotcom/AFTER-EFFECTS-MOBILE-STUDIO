import { expect, it, vi } from 'vitest';

vi.mock('@tauri-apps/api/core', () => ({ invoke: async () => ({}) }));

import { chromeIntent, chromeOpeningLine, chromeUrl, searchPhrase } from './chromeCommand';

it('understands the exact command: open Chrome, search, open official site, login', () => {
  const i = chromeIntent('Open Chrome and search Sabarimala online booking website and login');
  expect(i).not.toBeNull();
  expect(i!.kind).toBe('search-login');
  expect(i!.query).toBe('Sabarimala online booking');
  expect(i!.url).toBe('');
  expect(i!.title).toBe('Sabarimala online booking');
});

it('keeps working with "hey ultron, please" and trailing punctuation', () => {
  const i = chromeIntent('Hey Ultron, please open Chrome and google Sabarimala online booking official website!');
  expect(i?.kind).toBe('search');
  expect(i?.query).toBe('Sabarimala online booking');
});

it('searches without login', () => {
  const i = chromeIntent('open chrome and search best places to visit in kerala');
  expect(i?.kind).toBe('search');
  expect(i?.query).toBe('best places to visit in kerala');
});

it('opens a direct address without searching', () => {
  const i = chromeIntent('open chrome and go to sabarimalatemple.in');
  expect(i?.kind).toBe('open');
  expect(i?.url).toBe('https://sabarimalatemple.in');
  expect(i?.query).toBe('');
});

it('logs in to a named site', () => {
  const i = chromeIntent('open sabarimalatemple.in in chrome and login');
  expect(i?.kind).toBe('login');
  expect(i?.url).toBe('https://sabarimalatemple.in');
});

it('reads a site spoken as words', () => {
  expect(chromeUrl('open github dot com in chrome')).toBe('https://github.com');
  expect(chromeUrl('go to https://www.example.org/path please')).toBe('https://www.example.org/path');
  expect(chromeUrl('Sabarimala online booking official website')).toBe('');
});

it('works in Kannada', () => {
  const i = chromeIntent('ಕ್ರೋಮ್ ತೆರೆದು ಶಬರಿಮಲೆ ಆನ್‌ಲೈನ್ ಬುಕಿಂಗ್ ವೆಬ್‌ಸೈಟ್ ಹುಡುಕಿ ಮತ್ತು ಲಾಗಿನ್ ಮಾಡಿ');
  expect(i).not.toBeNull();
  expect(i!.kind).toBe('search-login');
  expect(i!.query).toContain('ಶಬರಿಮಲೆ');
  expect(i!.query).toContain('ಬುಕಿಂಗ್');
});

it('works in Hindi', () => {
  const i = chromeIntent('क्रोम खोलो और सबरीमाला ऑनलाइन बुकिंग वेबसाइट सर्च करो और लॉगिन करो');
  expect(i).not.toBeNull();
  expect(i!.kind).toBe('search-login');
  expect(i!.query).toContain('सबरीमाला');
  expect(i!.query).toContain('बुकिंग');
});

it('works in mixed Hinglish speech', () => {
  const i = chromeIntent('Chrome kholo aur Sabarimala online booking search karo aur login karo');
  expect(i).not.toBeNull();
  expect(i!.kind).toBe('search-login');
  expect(i!.query).toBe('Sabarimala online booking');
});

it('never takes over phone-control or app commands', () => {
  for (const said of [
    'open the camera app',
    'set an alarm for 7 am',
    'turn on the flashlight',
    'call mom',
    'text 98765 43210 saying I am late',
    'play the next song',
    'remind me to pay the rent tomorrow at 6 pm',
    'start pilot mode',
    'what is the weather in Pune',
    'tell me a joke',
  ]) expect(chromeIntent(said), said).toBeNull();
});

it('leaves plain "open Chrome" and plain web lookups to their own handlers', () => {
  expect(chromeIntent('open Chrome')).toBeNull();
  expect(chromeIntent('open the browser')).toBeNull();
  // not naming Chrome = ordinary web search / Pilot
  expect(chromeIntent('search for the height of Mount Kenya')).toBeNull();
  expect(chromeIntent('search posts on instagram')).toBeNull();
});

it('never treats a question about Chrome as a job', () => {
  expect(chromeIntent('what is Chrome')).toBeNull();
  expect(chromeIntent('how do I clear chrome cache')).toBeNull();
});

it('says an opening line that names the real task', () => {
  const i = chromeIntent('Open Chrome and search Sabarimala online booking website and login')!;
  expect(chromeOpeningLine(i)).toContain('Sabarimala online booking');
  expect(chromeOpeningLine(i)).toContain('login');
  expect(chromeOpeningLine({ kind: 'open', query: '', url: 'https://github.com', title: 'github.com' })).toContain('github.com');
});

it('removes only the command scaffolding from the search phrase', () => {
  expect(searchPhrase('open chrome and search Sabarimala online booking website and login')).toBe('Sabarimala online booking');
  expect(searchPhrase('chrome me Kedarnath weather search karo')).toBe('Kedarnath weather');
  expect(searchPhrase('search on chrome for booking tickets')).toBe('booking tickets');
});
