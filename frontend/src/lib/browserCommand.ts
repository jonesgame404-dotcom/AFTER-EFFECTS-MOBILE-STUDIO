/**
 * Turns what the user says into a browser task, without needing the AI just to know that
 * this IS a browser task. "Open github.com and log in", "find my latest booking on
 * makemytrip", "go to the site, fill the form and tell me when it's done".
 *
 * It only decides: is this a website task, which site, and what to do. The AI then plans
 * the actual steps from the live page (lib/webagent.ts).
 */

export type BrowserIntent = {
  /** The request, cleaned up for the planner. */
  request: string;
  /** The starting site (https://…), or '' when the user did not say one. */
  site: string;
  /** What the user wants, short, for the task title. */
  title: string;
};

const SITE_WORDS =
  /\b(web ?site|site|web ?page|page|portal|dashboard|web|online|app)\b/i;
const BROWSER_VERB =
  /^\s*(?:please\s+)?(?:open|go to|goto|visit|browse|navigate to|load|launch|log ?in to|login to|sign ?in to|sign ?into|log ?into|check|book|buy|order|download|upload|fill|apply|search|find|track|update|manage|pay|reserve|register|subscribe|cancel|renew|compare|look ?up|look for|see)\b/i;
const TASK_WORDS =
  /\b(log ?in|login|sign ?in|sign ?up|register|create (?:an? )?account|my (?:account|profile|order|orders|booking|bookings|reservation|reservations|document|documents|application|application status|bill|invoice|statement|subscription|ticket|tickets)|download|upload|fill|form|apply|application|search for|look for|find my|find the|track|order|orders|booking|bookings|reservation|reservations|checkout|payment|pay|buy|purchase|book|book a|reserve|update my|change my|edit my|profile|dashboard|cart|invoice|receipt|statement|renew|subscribe|unsubscribe|cancel my|delete my|account|website|web ?site|online)\b/i;
const NOT_BROWSER =
  /\b(call|sms|text message|telegram|youtube video|play (?:the |a )?(?:song|music|video|next|previous)|alarm|timer|reminder|remind me|flashlight|torch|wifi|wi-fi|bluetooth|airplane mode|battery|camera|photo|picture|screenshot of (?:my|the) (?:screen|phone)|spotify|navigate to (?:my|the) (?:home|work))\b/i;
// "open the camera app", "launch the calculator app": the phone's own apps, not websites.
const PHONE_APP = /\b(?:open|launch|start|turn on)\s+(?:the\s+|my\s+)?[\w ]{0,20}\bapp\b(?!\s*\.)/i;
const MORE_NOT_BROWSER = /\b(?:open|show|go to) (?:the |my )?(?:[\w-]+ )?settings\b|\bwhatsapp\b(?!\s*web)|\b(?:youtube)\b(?!.*\b(?:site|website|page|video on|search|comment|channel|playlist|upload)\b)/i;

/** A readable name from a spoken site: "GitHub dot com" → "github.com". */
export function normalizeSite(spoken: string): string {
  let s = spoken.trim().replace(/^["'“]|["'”.,]+$/g, '');
  s = s
    .replace(/\s+dot\s+com\b/gi, '.com')
    .replace(/\s+dot\s+org\b/gi, '.org')
    .replace(/\s+dot\s+net\b/gi, '.net')
    .replace(/\s+dot\s+in\b/gi, '.in')
    .replace(/\s+dot\s+io\b/gi, '.io')
    .replace(/\s+dot\s+co\s+in\b/gi, '.co.in')
    .replace(/\s+dot\s+co\b/gi, '.co')
    .replace(/\bdot\s+com\b/gi, '.com');
  // "github dot com" → "github.com"
  s = s.replace(/\s+dot\s+/gi, '.');
  if (/^https?:\/\//i.test(s)) return s;
  if (/^[\w-]+(\.[\w-]+)+(\/\S*)?$/i.test(s)) return `https://${s.replace(/^www\./i, '')}`;
  return '';
}

/** Common sites people say by name only, to open the right page first. */
const KNOWN_SITES: Array<[RegExp, string]> = [
  [/\bgmail\b/i, 'https://mail.google.com'],
  [/\bgoogle drive\b/i, 'https://drive.google.com'],
  [/\bgoogle docs?\b/i, 'https://docs.google.com'],
  [/\byoutube\b/i, 'https://m.youtube.com'],
  [/\bamazon\b/i, 'https://www.amazon.in'],
  [/\bflipkart\b/i, 'https://www.flipkart.com'],
  [/\bmakemytrip\b|\bmake my trip\b/i, 'https://www.makemytrip.com'],
  [/\birctc\b/i, 'https://www.irctc.co.in'],
  [/\bgst portal\b|\bgst site\b/i, 'https://www.gst.gov.in'],
  [/\bincometax\b|\bincome tax portal\b/i, 'https://www.incometax.gov.in'],
  [/\bgithub\b/i, 'https://github.com'],
  [/\blinkedin\b/i, 'https://www.linkedin.com'],
  [/\btwitter\b|\bx\.com\b/i, 'https://x.com'],
  [/\binstagram\b/i, 'https://www.instagram.com'],
  [/\bfacebook\b/i, 'https://www.facebook.com'],
  [/\bwhatsapp web\b/i, 'https://web.whatsapp.com'],
  [/\bnetflix\b/i, 'https://www.netflix.com'],
  [/\bpv?r cinema\b|\bbookmyshow\b/i, 'https://in.bookmyshow.com'],
  [/\bsbi\b|\bsbi bank\b/i, 'https://www.onlinesbi.sbi'],
  [/\bhdfc\b|\bhdfc bank\b/i, 'https://netbanking.hdfcbank.com'],
  [/\bicici\b|\bicici bank\b/i, 'https://www.icicibank.com'],
  [/\bpaytm\b/i, 'https://paytm.com'],
  [/\bphonepe\b/i, 'https://www.phonepe.com'],
  [/\bzerodha\b|\bkite\b/i, 'https://kite.zerodha.com'],
  [/\bgroww\b/i, 'https://groww.in'],
  [/\bupstox\b/i, 'https://upstox.com'],
  [/\bdigilocker\b/i, 'https://www.digilocker.gov.in'],
  [/\baadhaar\b|\buidai\b/i, 'https://myaadhaar.uidai.gov.in'],
  [/\bepfo\b|\bpf portal\b|\bprovident fund\b/i, 'https://unifiedportal-mem.epfindia.gov.in'],
];

/** Finds the website a sentence names, as a URL, or ''. */
export function findSite(text: string): string {
  const direct = text.match(/https?:\/\/[^\s,;]+|\b(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}(?:\/[^\s,;]*)?/i);
  if (direct) {
    const url = normalizeSite(direct[0]);
    if (url) return url;
  }
  for (const [re, url] of KNOWN_SITES) if (re.test(text)) return url;
  return '';
}

/** The site the user asked to log in to on the phone, without "open" or a site name. */
export function isBrowserRequest(text: string): boolean {
  const t = text.trim();
  if (!t || t.length < 4) return false;
  if (/^\W*(start |open |turn on )?pilot( mode)?( on)?\W*$/i.test(t)) return false;
  const site = findSite(t);
  // A named website plus anything to do with it is a browser task.
  if (site && (BROWSER_VERB.test(t) || TASK_WORDS.test(t) || SITE_WORDS.test(t))) return true;
  // "on the website", "my account online" without a site name: only when it is clearly a
  // website (not the phone's own apps) and there is something to do there.
  if ((NOT_BROWSER.test(t) || PHONE_APP.test(t) || MORE_NOT_BROWSER.test(t)) && !/\b(website|web ?site|web ?page|portal|online)\b/i.test(t)) return false;
  if (/\b(website|web ?site|web ?page|portal)\b/i.test(t) && (TASK_WORDS.test(t) || BROWSER_VERB.test(t) || SITE_WORDS.test(t))) return true;
  if (/\b(open|go to|visit|browse)\b/i.test(t) && /\b(website|web ?page|site|\.com|\.in|\.org|\.net)\b/i.test(t)) return true;
  return false;
}

/** "…and log in", "…then download the invoice", "…and tell me when finished". */
function titleFor(text: string, site: string): string {
  const t = text.replace(/\s+/g, ' ').trim().replace(/[.!?]+$/, '');
  return t.length > 70 ? `${t.slice(0, 67)}…` : t;
}

export function parseBrowserIntent(text: string): BrowserIntent | null {
  const t = text.trim();
  if (!isBrowserRequest(t)) return null;
  const site = findSite(t);
  // Clean the request for the planner: keep what to do, drop the "open X and" lead-in noise
  // only when the site was named, so the planner is not told to search for a URL.
  let request = t;
  if (site) {
    const bare = site.replace(/^https?:\/\//, '').replace(/^www\./, '');
    request = t.replace(
      new RegExp(`(?:the\\s+)?(?:web ?site|site)?\\s*(?:of\\s+)?(?:https?:\\/\\/)?(?:www\\.)?${bare.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?:\\/\\S*)?`, 'i'),
      'the website',
    );
  }
  return { request, site, title: titleFor(t, site) };
}

/** The spoken confirmation for what the browser is about to do. */
export function browserTaskLine(intent: BrowserIntent): string {
  const where = intent.site ? ` on ${intent.site.replace(/^https?:\/\/(www\.)?/, '')}` : '';
  return `I'll open the website${where} and do it in the browser. Starting now.`;
}
