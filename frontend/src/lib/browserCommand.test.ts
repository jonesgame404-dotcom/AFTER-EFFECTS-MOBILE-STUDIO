import { describe, expect, it } from 'vitest';
import { browserTaskLine, findSite, isBrowserRequest, normalizeSite, parseBrowserIntent } from './browserCommand';

describe('browser voice commands', () => {
  it('recognises website tasks and keeps the site', () => {
    const i = parseBrowserIntent('Open github.com and log in');
    expect(i).not.toBeNull();
    expect(i!.site).toBe('https://github.com');
    expect(i!.request).toMatch(/website/i);
  });

  it('finds well-known sites by name', () => {
    expect(findSite('go to gmail and check my inbox')).toBe('https://mail.google.com');
    expect(findSite('log in to my makemytrip account')).toBe('https://www.makemytrip.com');
    expect(findSite('open the income tax portal and download my form')).toBe('https://www.incometax.gov.in');
  });

  it('reads a website spoken as words', () => {
    expect(normalizeSite('example dot com')).toBe('https://example.com');
    expect(normalizeSite('https://www.example.org/path')).toBe('https://www.example.org/path');
    expect(normalizeSite('not a site')).toBe('');
  });

  it('takes the current task list examples', () => {
    for (const said of [
      'open this website: example.com',
      'log in to my account on example.com',
      'fill in my details on example.com',
      'download the PDF from example.com',
    ]) {
      expect(isBrowserRequest(said)).toBe(true);
    }
  });

  it('does not treat phone-control commands as website tasks', () => {
    expect(isBrowserRequest('open the camera app')).toBe(false);
    expect(isBrowserRequest('play the next song')).toBe(false);
    expect(isBrowserRequest('set an alarm for 7 am')).toBe(false);
    expect(isBrowserRequest('call mom')).toBe(false);
    expect(isBrowserRequest('remind me to pay the rent tomorrow at 6 pm')).toBe(false);
    expect(isBrowserRequest('start pilot mode')).toBe(false);
  });

  it('still hands an unclear website-sounding request to the browser', () => {
    // "search for a product on amazon" names a site → browser
    const i = parseBrowserIntent('search for a product on amazon');
    expect(i?.site).toBe('https://www.amazon.in');
  });

  it('announces the site it is opening', () => {
    expect(browserTaskLine({ request: 'x', site: 'https://github.com', title: 'x' })).toContain('github.com');
    expect(browserTaskLine({ request: 'x', site: '', title: 'x' })).toContain('the website');
  });

  it('handles a URL with a path, and strips only the site mention from the request', () => {
    const i = parseBrowserIntent('download the invoice from example.com/billing');
    expect(i?.site).toBe('https://example.com/billing');
    expect(i?.request).toContain('invoice');
  });
});
