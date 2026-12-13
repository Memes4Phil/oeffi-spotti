import { afterEach, describe, expect, it } from 'vitest';
import { ago, date, dayKey, duration, hm, hms, moment, parseIso, span, viennaParts } from './time';

/** Milliseconds of a Vienna wall time, through an explicit offset. */
const at = (local: string, offset = '+01:00'): number => Date.parse(`${local}${offset}`);

describe('Vienna wall time', () => {
  const now = at('2026-12-12T22:30:00');

  it('hm, hms and the day key', () => {
    expect(hm(at('2026-12-12T16:05:12'))).toBe('16:05');
    expect(hms(at('2026-12-12T16:05:12'))).toBe('16:05:12');
    expect(hms(at('2026-12-12T00:00:00'))).toBe('00:00:00');
    expect(dayKey(at('2026-12-12T23:59:59'))).toBe('2026-12-12');
    // 23:30 UTC on the 12th is already the 13th in Vienna.
    expect(dayKey(Date.parse('2026-12-12T23:30:00Z'))).toBe('2026-12-13');
    expect(hm(Date.parse('2026-12-12T23:30:00Z'))).toBe('00:30');
  });

  it('dates in both languages', () => {
    expect(date(at('2026-12-13T06:00:00'), 'de')).toBe('13.12.');
    expect(date(at('2026-12-13T06:00:00'), 'de', true)).toBe('13.12.2026');
    expect(date(at('2026-12-13T06:00:00'), 'en')).toBe('13 Dec');
    expect(date(at('2026-12-13T06:00:00'), 'en', true)).toBe('13 Dec 2026');
    expect(date(at('2025-03-03T06:12:00'), 'de', true)).toBe('03.03.2025');
    expect(date(at('2026-09-01T12:00:00', '+02:00'), 'en')).toBe('1 Sep');
  });

  it('moment: time today, date and time this year, full date in another year', () => {
    expect(moment(at('2026-12-12T16:51:00'), now, 'de')).toBe('16:51');
    expect(moment(at('2026-12-12T16:51:07'), now, 'de', true)).toBe('16:51:07');
    expect(moment(at('2026-12-10T06:12:00'), now, 'de')).toBe('10.12. 06:12');
    expect(moment(at('2026-12-10T06:12:00'), now, 'en')).toBe('10 Dec 06:12');
    expect(moment(at('2025-03-03T06:12:00'), now, 'de')).toBe('03.03.2025 06:12');
  });

  it('span: the second end drops the date on the same day', () => {
    expect(span(at('2026-12-12T22:04:31'), at('2026-12-12T22:05:01'), now, 'de')).toEqual(['22:04', '22:05']);
    expect(span(at('2026-12-11T23:58:00'), at('2026-12-12T00:01:00'), now, 'de')).toEqual(['11.12. 23:58', '00:01']);
    expect(span(at('2026-12-11T23:58:00'), at('2026-12-12T00:01:00'), now, 'en')).toEqual(['11 Dec 23:58', '00:01']);
  });

  it('durations, as TimeFmt.duration', () => {
    expect(duration(45_000, 'de')).toBe('45 s');
    expect(duration(61_535, 'en')).toBe('1 min 01 s');
    expect(duration((2 * 3600 + 5 * 60) * 1000, 'de')).toBe('2 h 05 min');
    expect(duration((3 * 86400 + 4 * 3600) * 1000, 'de')).toBe('3 T 4 h');
    expect(duration((3 * 86400 + 4 * 3600) * 1000, 'en')).toBe('3 d 4 h');
    expect(duration(-300_000, 'en')).toBe('−5 min 00 s');
    expect(duration(0, 'en')).toBe('0 s');
  });

  it('ago: whole minutes, hours under two days, then days', () => {
    expect(ago(now - 30_000, now, 'de')).toBe('gerade eben');
    expect(ago(now + 30_000, now, 'en')).toBe('just now');
    expect(ago(now - 7 * 60_000 - 59_000, now, 'de')).toBe('vor 7 min');
    expect(ago(now - 7 * 60_000, now, 'en')).toBe('7 min ago');
    expect(ago(now - 2 * 3_600_000 - 1, now, 'de')).toBe('vor 2 h');
    expect(ago(now - 47 * 3_600_000, now, 'en')).toBe('47 h ago');
    expect(ago(now - 3 * 86_400_000, now, 'de')).toBe('vor 3 Tagen');
    expect(ago(now - 3 * 86_400_000, now, 'en')).toBe('3 days ago');
  });

  it('parseIso reads the golden ISO form and refuses junk', () => {
    expect(parseIso('2026-12-12T21:23:18.482+01:00')).toBe(Date.parse('2026-12-12T20:23:18.482Z'));
    expect(parseIso(null)).toBeNull();
    expect(parseIso(undefined)).toBeNull();
    expect(parseIso('not a time')).toBeNull();
  });
});

describe('summer time and the device zone', () => {
  const zone = process.env['TZ'];
  afterEach(() => {
    if (zone === undefined) delete process.env['TZ'];
    else process.env['TZ'] = zone;
  });

  it('crosses both switch days of the Vienna clock', () => {
    // 2027-03-28: 02:00 CET becomes 03:00 CEST.
    expect(hm(Date.parse('2027-03-28T00:59:00Z'))).toBe('01:59');
    expect(hm(Date.parse('2027-03-28T01:00:00Z'))).toBe('03:00');
    // 2026-10-25: 03:00 CEST becomes 02:00 CET; 02:30 happens twice.
    expect(hm(Date.parse('2026-10-25T00:30:00Z'))).toBe('02:30');
    expect(hm(Date.parse('2026-10-25T01:30:00Z'))).toBe('02:30');
    expect(dayKey(Date.parse('2026-10-24T22:30:00Z'))).toBe('2026-10-25');
    expect(viennaParts(Date.parse('2027-03-28T01:00:00Z')).weekday).toBe(7);
    const midsummer = Date.parse('2027-07-01T12:00:00+02:00');
    expect(moment(midsummer, midsummer, 'de')).toBe('12:00');
  });

  it('gives the Vienna wall time whatever the device zone is', () => {
    const t = Date.parse('2026-12-12T21:23:18.482+01:00');
    const results: string[] = [];
    for (const tz of ['UTC', 'America/New_York', 'Asia/Tokyo', 'Pacific/Kiritimati', 'Europe/Vienna']) {
      process.env['TZ'] = tz;
      // A fresh instant per zone, so no cached second can hide a zone dependence.
      const u = t + results.length * 1000;
      results.push(`${hms(u)} ${dayKey(u)} ${date(u, 'en', true)}`);
    }
    expect(results).toEqual([
      '21:23:18 2026-12-12 12 Dec 2026',
      '21:23:19 2026-12-12 12 Dec 2026',
      '21:23:20 2026-12-12 12 Dec 2026',
      '21:23:21 2026-12-12 12 Dec 2026',
      '21:23:22 2026-12-12 12 Dec 2026',
    ]);
  });
});
