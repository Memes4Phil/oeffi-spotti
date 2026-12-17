// The feed rows as the page shows them, port of the app's FeedItems.kt (website.md 5.4): day separators, one
// header over the catch-up entries of one poll, and the words of each row. Site additions: the divider at the
// last visit, and the Wiener Linien first check worded as the start of the snapshot window.
import type { Lang, SourceKey } from '../contract';
import { appPlural, appString } from '../i18n/strings';
import { feedWords } from '../i18n/site-feed';
import * as labels from './labels';
import { dayKey, hm, viennaParts } from './time';
import type { FeedRow } from './feedView';

export type FeedItem =
  | { kind: 'day'; key: string; label: string }
  | { kind: 'catchUp'; key: string; label: string }
  | { kind: 'visit'; key: string; label: string }
  | { kind: 'row'; key: string; row: FeedRow; inCatchUp: boolean; time: string | null; headline: string; detail: string | null; quiet: boolean };

/** The catch-up header names how the gap came about: the snapshot job for Wiener Linien, this browser for ÖBB. */
const viaOf = (s: SourceKey): 'snapshot' | 'browser' => (s === 'wl' ? 'snapshot' : 'browser');

/** "Sa 18:10": the weekday and the Vienna time of a past visit. */
export function visitTime(ms: number, lang: Lang): string {
  return `${appString(lang, `day_${viennaParts(ms).weekday}`)} ${hm(ms)}`;
}

/**
 * [rows] newest first. A day separator before the first row of each Vienna day; the catch-up rows of one poll of
 * one source share its time and sit under one header; the divider "seit deinem letzten Besuch" stands before the
 * first row at or before [o.lastVisitAt], when newer rows stand above it.
 */
export function feedItems(rows: readonly FeedRow[], o: { now: number; lang: Lang; lastVisitAt: number | null }): FeedItem[] {
  const { now, lang, lastVisitAt } = o;
  const out: FeedItem[] = [];
  let day: string | null = null;
  let visitShown = false;
  let i = 0;
  while (i < rows.length) {
    const row = rows[i]!;
    if (!visitShown && lastVisitAt != null && row.at <= lastVisitAt) {
      visitShown = true;
      if (i > 0) out.push({ kind: 'visit', key: 'visit', label: feedWords(lang, 'visit', visitTime(lastVisitAt, lang)) });
    }
    const d = dayKey(row.at);
    if (d !== day) {
      out.push({ kind: 'day', key: `day-${d}-${out.length}`, label: labels.dayHeader(row.at, now, lang) });
      day = d;
    }
    if (row.catchUp) {
      // The catch-up rows of one poll share its time; they sit under one header.
      let j = i;
      while (j < rows.length && rows[j]!.catchUp && rows[j]!.at === row.at && rows[j]!.source === row.source) j++;
      const group = rows.slice(i, j);
      const from = Math.min(...group.map((g) => g.seenBetween?.[0] ?? g.endedBetween?.[0] ?? g.at));
      out.push({
        kind: 'catchUp',
        key: `catchUp-${row.source}-${row.at}-${from}`,
        label: labels.catchUpHeader(from, row.at, now, lang, viaOf(row.source)),
      });
      for (const g of group) out.push(entry(g, true, now, lang));
      i = j;
    } else {
      out.push(entry(row, false, now, lang));
      i++;
    }
  }
  return out;
}

function entry(row: FeedRow, inCatchUp: boolean, now: number, lang: Lang): FeedItem {
  return { kind: 'row', key: row.key, row, inCatchUp, time: time(row), headline: headline(row, lang), detail: detail(row, now, lang), quiet: quiet(row) };
}

/** Lift and escalator entries are quiet: smaller, no accent colour. Folded rows are always lifts and escalators. */
export function quiet(row: FeedRow): boolean {
  return row.count > 1 || row.kind === 'LIFT' || row.kind === 'ESCALATOR';
}

/** The time column; null for catch-up rows, whose exact time is unknown. */
export function time(row: FeedRow): string | null {
  return row.catchUp ? null : hm(row.at);
}

/**
 * The main line: the source's own title, or what a folded or system row stands for. Wiener Linien titles a lift or
 * escalator with its station only, so the row says what is out of service there.
 */
export function headline(row: FeedRow, lang: Lang): string {
  if (row.title != null) {
    if (row.source === 'wl' && row.kind === 'LIFT') return appString(lang, 'feed_text_lift', row.title);
    if (row.source === 'wl' && row.kind === 'ESCALATOR') return appString(lang, 'feed_text_escalator', row.title);
    return row.title;
  }
  if (row.count > 1) {
    const id = row.kind === 'LIFT' ? 'feed_folded_lifts' : row.kind === 'ESCALATOR' ? 'feed_folded_escalators' : 'feed_folded_devices';
    return appPlural(lang, id, row.count);
  }
  switch (row.type) {
    case 'BASELINE':
      // On the site the Wiener Linien first check is the start of the snapshot window, not a first start.
      if (row.source === 'wl') {
        const n = row.baselineCount;
        return n == null ? feedWords(lang, 'baseline.wl') : feedWords(lang, n === 1 ? 'baseline.wl.one' : 'baseline.wl.other', n);
      }
      return appString(lang, 'feed_text_baseline', labels.source(row.source, lang));
    case 'SOURCE_DOWN': return appString(lang, 'feed_text_source_down', labels.source(row.source, lang));
    case 'SOURCE_BACK': return appString(lang, 'feed_text_source_back', labels.source(row.source, lang));
    default: return appString(lang, 'feed_text_untitled');
  }
}

/** The second line: what changed, when it ended, or between which polls it appeared. */
export function detail(row: FeedRow, now: number, lang: Lang): string | null {
  if (row.type === 'UPDATED' && row.facets.length > 0) return labels.changed(row.facets, lang);
  if (row.type === 'ENDED' && row.endedBetween != null) return labels.endedBetween(row.endedBetween, now, lang);
  if (row.seenBetween != null) return labels.between(row.seenBetween, now, lang);
  if (row.type === 'MISSED') return appString(lang, 'feed_text_missed');
  if (row.catchUp) return appString(lang, 'label_time_unknown');
  return null;
}
