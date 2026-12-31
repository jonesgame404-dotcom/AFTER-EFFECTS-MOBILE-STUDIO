/**
 * What changed in each version of the phone app, newest first. It ships inside the app, so
 * "What's new" works without internet. A test fails when the app's version has no notes here.
 */
export type Notes = { version: string; items: [title: string, text: string][] };

export const NOTES: Notes[] = [
  {
    version: '2.2.1',
    items: [
      ['“Open Chrome and search Sabarimala online booking website and login” now works', 'v2.2.0 turned the real official booking site (sabarimalaonline.org) away because its page never says the word “booking”, then opened a government information page that has no login at all. The official site is now recognised by its own address, ranked first, and its login page is opened.'],
      ['Skips a result that has no login', 'If a search result is an information page without any login, Ultron goes back to Google and tries the next result instead of stopping. A result that opens another app (like a Play Store listing) is skipped the same way.'],
      ['Reads each result’s real link address', 'Chrome tells us where a link really goes, so the official site is picked by its domain — and a link written “Click here” is still followed to the login page when its address says /login.'],
    ],
  },
  {
    version: '2.2.0',
    items: [
      ['“Open Chrome and search … and login”', 'Say “Open Chrome and search Sabarimala online booking website and login” (English, Kannada, Hindi or a mix). Ultron opens Chrome itself, searches Google, opens the official site and finds its login page — and says honestly each thing it actually did.'],
      ['Drives real Chrome, or opens the results', 'With Pilot allowed it taps through Chrome’s own screen; without Pilot it opens the real Google results in Chrome and tells you that is all it did. No Chrome installed: it says so and offers the browsers you do have.'],
      ['Passwords, codes and robot checks stay yours', 'It never types passwords, never reads or types one-time codes, and stops at CAPTCHA for you to finish. STOP works at every step.'],
      ['Skills and tools page', 'Settings → Skills & tools lists everything OpenUltron ships — tools, skill pipelines, connectors, channels, engines, speech — with what really works on this phone, what needs porting, and what cannot be here. Search it or browse by group.'],
      ['Works out sums offline', '“Calculate 12 times 7”, “what is 15% of 240” and similar maths are answered on the phone with no AI key and no internet.'],
    ],
  },
  {
    version: '2.1.0',
    items: [
      ['Talks to websites for you', 'Say “open github.com and log in”, “find my latest booking on makemytrip.com” or “download the invoice from example.com”. The app opens a real browser, plans the steps, does them and tells you when it is finished.'],
      ['Logins kept encrypted on this phone', 'Websites need your permission once before I log in to them. Passwords stay in Android Keystore storage and are never shown to the AI or saved in chat.'],
      ['Stops for you before anything important', 'Paying, buying, submitting an official application, deleting an account and publishing something always wait for your clear yes. CAPTCHA, one-time codes and two-step checks are never bypassed.'],
      ['Browser tasks you can watch', 'Settings → Web browser shows the live task, every step it took, pause, resume and stop, and the history of finished, failed and stopped tasks.'],
    ],
  },
  {
    version: '2.0.2',
    items: [
      ['Gemma on mobile data', 'The 2.5 GB Gemma download no longer waits for Wi‑Fi. On mobile data Ultron asks first, and you can still choose to wait for Wi‑Fi.'],
      ['Updates install from this app’s own releases', '“Check for updates” now finds and installs new versions of My Personal AI Assistant.'],
    ],
  },
  {
    version: '2.0.1',
    items: [
      ['Fixed: the app opened to a white “can’t start here” screen', 'The phone bridge now answers at startup, so the assistant appears straight away.'],
      ['Hologram “ARIA”', 'A new look: a blue‑cyan holographic assistant with lip‑sync. Choose it in Settings, Look and theme, or say “hologram mode”.'],
      ['Phone control, reminders, memory, privacy and diagnostics', 'New pages in Settings: torch, volume, apps and settings, reminders with routines, remembered facts and an encrypted profile.'],
    ],
  },
  {
    version: '1.0.12',
    items: [
      ['Saved chats', 'Open the chat at the top right to start a new one, switch, rename or delete. Each chat remembers only itself.'],
      ['Better alarms', '“Wake me at 5.30 pm” works, and the time stays right when the clocks change.'],
    ],
  },
  {
    version: '1.0.11',
    items: [
      ['Speak Italian', 'Choose Italiano in Settings, Voice and language, and Ultron listens and answers in Italian. Say “yes” and “no” in English for now.'],
      ['A new icon', 'Look for the red orb on your home screen.'],
    ],
  },
  {
    version: '1.0.10',
    items: [
      ['AI keys on older phones', 'Adding an AI key now also works on phones with an older Android System WebView.'],
    ],
  },
  {
    version: '1.0.9',
    items: [
      ['Morning brief', 'Say “morning brief for” and your city once. Ultron tells you the day, the weather and the news, without an AI key.'],
      ['In a routine', 'Say “when I wake up, volume 40 and morning brief”. After that, “good morning” does both.'],
    ],
  },
  {
    version: '1.0.8',
    items: [
      ['Speak Spanish', 'Choose Español in Settings, Voice and language, and Ultron listens and answers in Spanish. Say “yes” and “no” in English for now.'],
      ['Opening and holiday hours', 'Ask when a shop or place is open. Ultron looks it up on the web.'],
      ['Gemma download', 'When the download is waiting for Wi-Fi, Ultron says so.'],
      ['Pilot', 'Ultron notices by itself that you switched Pilot on in Android.'],
      ['Clearer errors', 'When an AI provider doesn’t answer, Ultron says why.'],
    ],
  },
  {
    version: '1.0.7',
    items: [
      ['Routines', 'One phrase does several things. Say “When I say movie time, volume 40 and open Netflix”. Then just say “Movie time”.'],
      ['Teach Ultron a task', 'Say “Let me teach you to …” and do it once in any app. Ultron repeats it when you ask, without an AI. It asks before it sends, buys or deletes, and never learns passwords.'],
      ['Pilot with only a Google key', 'When Google’s first AI is overloaded, Pilot asks a second one.'],
      ['Clearer errors', 'Pilot says which error stopped it.'],
      ['Fixed', 'Ultron no longer reads its own rules out loud.'],
    ],
  },
  {
    version: '1.0.6',
    items: [
      ['Updates from inside the app', 'Ultron tells you when a new version is out and installs it when you say so. Look yourself in Settings, About and help.'],
      ['New Settings', 'Every topic has its own page. Your AI keys are under AI and keys.'],
      ['The voice you choose', 'Male or female now also applies when Ultron speaks with your phone’s own voices.'],
      ['Your language', 'Ultron answers in the language you speak, English or Hindi.'],
      ['Your own look', 'The neural orb is the default. Choose another in Settings, Look and theme, or say “humanoid mode” and “orb mode”.'],
      ['A quicker Pilot', 'It opens the app you name at once and no longer waits for a busy AI at every step. It also swipes through video feeds and does every part of a longer request.'],
      ['Fixed', 'The humanoid no longer stays black on phones short of memory, and the chat never claims it took a picture or sent a message.'],
    ],
  },
  {
    version: '1.0.4',
    items: [
      ['Pilot works inside apps', 'It taps, scrolls and writes, and asks before it posts, sends, buys or deletes.'],
      ['Answers without your PC', 'Weather, news and web search.'],
      ['Memory', 'Say “Remember that I park on level 3”. Later ask “Where did I park?”'],
      ['Timers, alarms and reminders', 'They also work when your clock app only takes alarms.'],
    ],
  },
  {
    version: '1.0.3',
    items: [['Instant commands', 'Alarms, timers, music, volume, flashlight, calls and opening apps, without an AI key.']],
  },
  {
    version: '1.0.2',
    items: [
      ['Pilot', 'Tap the crosshair and say what to do. Ultron taps and types for you.'],
      ['Safer keys', 'Your AI keys are encrypted on the phone.'],
    ],
  },
  {
    version: '1.0.1',
    items: [['Ultron on your phone', 'Talk, type or show it something with the camera. On its own, or linked to your PC.']],
  },
];

const SEEN = 'ultron.notes.seen';

/** The notes to show once after an update. A first install has nothing to compare, so it gets none. */
export function unseenNotes(version: string): Notes | null {
  const mine = version.split('-')[0];
  if (!mine || localStorage.getItem(SEEN) === mine) return null;
  const usedBefore = localStorage.getItem(SEEN) || localStorage.getItem('ultron.setup') || localStorage.getItem('ultron.settings');
  const notes = NOTES.find((n) => n.version === mine);
  if (usedBefore && notes) return notes;
  notesSeen(mine);
  return null;
}
export const notesSeen = (version: string) => localStorage.setItem(SEEN, version.split('-')[0]);
