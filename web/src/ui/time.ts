// Times on screen, port of the app's TimeFmt.kt: Vienna wall time whatever the device zone (website.md 5.11).
// Intl gives the numeric parts only; weekday and month words come from the string tables.
import type { Iso, Lang } from '../contract';
import { kit, type KitKey } from '../i18n/kit';

export const VIENNA = 'Europe/Vienna';

const PARTS = new Intl.DateTimeFormat('en-US', {
  timeZone: VIENNA,
  hourCycle: 'h23',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric',
  hour: 'numeric',
  minute: 'numeric',
  second: 'numeric',
});

/** Vienna wall time of an instant; month 1 to 12, weekday 1 (Monday) to 7 (Sunday). */
export interface ViennaParts { y: number; mo: number; d: number; h: number; mi: number; s: number; weekday: number }

const cache = new Map<number, ViennaParts>();

export function viennaParts(ms: number): ViennaParts {
  const second = Math.floor(ms / 1000);
  const hit = cache.get(second);
  if (hit) return hit;
  const p: ViennaParts = { y: 0, mo: 0, d: 0, h: 0, mi: 0, s: 0, weekday: 0 };
  for (const part of PARTS.formatToParts(ms)) {
    const v = Number(part.value);
    switch (part.type) {
      case 'year': p.y = v; break;
      case 'month': p.mo = v; break;
      case 'day': p.d = v; break;
      case 'hour': p.h = v % 24; break;
      case 'minute': p.mi = v; break;
      case 'second': p.s = v; break;
    }
  }
  const dow = new Date(Date.UTC(p.y, p.mo - 1, p.d)).getUTCDay();
  p.weekday = dow === 0 ? 7 : dow;
  if (cache.size > 4096) cache.clear();
  cache.set(second, p);
  return p;
}

const pad2 = (n: number): string => String(n).padStart(2, '0');

/** Milliseconds of an ISO-8601 time with offset; null for null or an unreadable text. */
export function parseIso(s: Iso | null | undefined): number | null {
  if (s == null) return null;
  const t = Date.parse(s);
  return Number.isNaN(t) ? null : t;
}

/** "16:05" */
export function hm(ms: number): string {
  const p = viennaParts(ms);
  return `${pad2(p.h)}:${pad2(p.mi)}`;
}

/** "16:05:12" */
export function hms(ms: number): string {
  const p = viennaParts(ms);
  return `${pad2(p.h)}:${pad2(p.mi)}:${pad2(p.s)}`;
}

/** "2026-12-13", the Vienna calendar day. */
export function dayKey(ms: number): string {
  const p = viennaParts(ms);
  return `${String(p.y).padStart(4, '0')}-${pad2(p.mo)}-${pad2(p.d)}`;
}

/** The day key of the Vienna calendar day [days] before or after the one of [ms]. */
export function dayKeyPlus(ms: number, days: number): string {
  const p = viennaParts(ms);
  const d = new Date(Date.UTC(p.y, p.mo - 1, p.d + days));
  return `${String(d.getUTCFullYear()).padStart(4, '0')}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`;
}

/** "13.12." or "13 Dec"; with the year: "13.12.2026" or "13 Dec 2026". */
export function date(ms: number, lang: Lang, withYear = false): string {
  const p = viennaParts(ms);
  if (lang === 'de') return `${pad2(p.d)}.${pad2(p.mo)}.${withYear ? p.y : ''}`;
  const month = kit('en', `month.${p.mo}` as KitKey);
  return withYear ? `${p.d} ${month} ${p.y}` : `${p.d} ${month}`;
}

/**
 * A moment relative to [now]: "16:51" on the same Vienna day, "10.12. 16:51" on another day of the same year,
 * "10.12.2025 16:51" in another year. [seconds] adds the seconds to the time.
 */
export function moment(ms: number, now: number, lang: Lang, seconds = false): string {
  const time = seconds ? hms(ms) : hm(ms);
  const a = viennaParts(ms);
  const b = viennaParts(now);
  if (a.y === b.y && a.mo === b.mo && a.d === b.d) return time;
  return `${date(ms, lang, a.y !== b.y)} ${time}`;
}

/** The two ends of a span; the second end leaves out the date when it is on the same day as the first. */
export function span(from: number, to: number, now: number, lang: Lang): [string, string] {
  const a = moment(from, now, lang);
  const b = dayKey(from) === dayKey(to) ? hm(to) : moment(to, now, lang);
  return [a, b];
}

/** A duration: "45 s", "1 min 05 s", "2 h 05 min", "3 d 4 h" ("3 T 4 h" in German). Negative values keep their sign. */
export function duration(ms: number, lang: Lang): string {
  const sign = ms < 0 ? '−' : '';
  const total = Math.floor(Math.abs(ms) / 1000);
  const d = Math.floor(total / 86_400);
  const h = Math.floor((total % 86_400) / 3_600);
  const m = Math.floor((total % 3_600) / 60);
  const s = total % 60;
  const body =
    d > 0 ? `${d} ${lang === 'de' ? 'T' : 'd'} ${h} h`
      : h > 0 ? `${h} h ${pad2(m)} min`
        : m > 0 ? `${m} min ${pad2(s)} s`
          : `${s} s`;
  return sign + body;
}

/**
 * How long ago: "gerade eben" under a minute (or for a time ahead of the clock), "vor 7 min" under an hour,
 * "vor 2 h" under two days, then "vor 3 Tagen"; English "7 min ago" and so on. Whole units, rounded down.
 */
export function ago(ms: number, now: number, lang: Lang): string {
  const diff = now - ms;
  if (diff < 60_000) return kit(lang, 'ago.now');
  if (diff < 3_600_000) return kit(lang, 'ago.min', Math.floor(diff / 60_000));
  if (diff < 172_800_000) return kit(lang, 'ago.h', Math.floor(diff / 3_600_000));
  return kit(lang, 'ago.days', Math.floor(diff / 86_400_000));
}
