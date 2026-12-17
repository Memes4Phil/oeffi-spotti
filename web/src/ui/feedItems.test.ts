// The port of FeedItems.kt against the app's FeedPresetsTest.kt (website.md 6.1, row D), plus the site's own
// items: the catch-up header per source, the last-visit divider and the Wiener Linien window start.
import { describe, expect, it } from 'vitest';
import type { Audience, FeedType, Kind, SourceKey } from '../contract';
import { feedItems, headline, detail, quiet, time, visitTime, type FeedItem } from './feedItems';
import type { FeedRow } from './feedView';

const at = (local: string): number => Date.parse(`${local}+01:00`);
const now = at('2026-12-12T22:30:00');

let nextId = 1;
function row(when: number, o: {
  type?: FeedType; catchUp?: boolean; seenBetween?: [number, number] | null; endedBetween?: [number, number] | null;
  kind?: Kind | null; title?: string | null; count?: number; facets?: string[]; audience?: Audience; source?: SourceKey;
  baselineCount?: number | null;
} = {}): FeedRow {
  const id = nextId++;
  const type = o.type ?? 'NEW';
  const count = o.count ?? 1;
  const title = o.title === undefined ? '31: Falschparker' : o.title;
  const source = o.source ?? 'wl';
  return {
    key: `${source}:${id}`, eventIds: [id], at: when, type, audience: o.audience ?? 'MAIN',
    incidentId: count > 1 || title == null ? null : `x${id}`, operator: source === 'wl' ? 'WL' : 'OEBB', source,
    kind: o.kind === undefined ? 'LINE' : o.kind, lines: ['31'], title, severity: 'WARNING', catchUp: o.catchUp ?? false,
    seenBetween: o.seenBetween ?? null, facets: o.facets ?? [], endedBetween: o.endedBetween ?? null,
    evidence: type === 'ENDED' ? 'ABSENT_2' : null, count, baselineCount: o.baselineCount ?? null,
  };
}

const shape = (items: FeedItem[]): string =>
  items.map((it) => (it.kind === 'day' ? 'D' : it.kind === 'catchUp' ? 'C' : it.kind === 'visit' ? 'V' : it.inCatchUp ? 'e' : 'E')).join('');

describe('feedItems (FeedPresetsTest)', () => {
  const back = at('2026-12-12T21:23:18');
  const left = at('2026-12-12T16:57:38');
  const rows = (source: SourceKey): FeedRow[] => [
    row(at('2026-12-12T22:05:01'), { type: 'ENDED', endedBetween: [at('2026-12-12T22:04:31'), at('2026-12-12T22:05:01')], source }),
    row(back, { catchUp: true, seenBetween: [left, back], source }),
    row(back, { type: 'ENDED', catchUp: true, endedBetween: [left, back], source }),
    row(back, { catchUp: true, seenBetween: [left, back], kind: 'LIFT', title: 'Stephansplatz', audience: 'QUIET', source }),
    row(at('2026-12-12T16:57:38'), { type: 'BASELINE', kind: null, title: null, audience: 'SYSTEM', source }),
    row(at('2026-12-11T18:00:00'), { source }),
  ];

  it('day separators and one header over the catch-up of a poll (ÖBB: while you were away)', () => {
    const list = rows('oebb');
    const items = feedItems(list, { now, lang: 'de', lastVisitAt: null });
    expect(shape(items)).toBe('DECeeeEDE');
    expect(items.filter((i) => i.kind === 'day').map((i) => (i as { label: string }).label)).toEqual(['Heute', 'Gestern']);
    const header = items.find((i) => i.kind === 'catchUp') as { label: string };
    expect(header.label).toBe('Während du weg warst, 16:57 bis 21:23');
    expect((feedItems(list, { now, lang: 'en', lastVisitAt: null }).find((i) => i.kind === 'catchUp') as { label: string }).label)
      .toBe('While you were away, 16:57 to 21:23');
    // Catch-up rows show no exact time, but between which polls it happened.
    expect(time(list[1]!)).toBeNull();
    expect(detail(list[1]!, now, 'de')).toBe('zwischen 16:57 und 21:23');
    expect(detail(list[1]!, now, 'en')).toBe('between 16:57 and 21:23');
    expect(time(list[0]!)).toBe('22:05');
    expect(detail(list[0]!, now, 'de')).toBe('beendet zwischen 22:04 und 22:05');
  });

  it('the Wiener Linien catch-up header names the snapshot job', () => {
    const items = feedItems(rows('wl'), { now, lang: 'de', lastVisitAt: null });
    expect((items.find((i) => i.kind === 'catchUp') as { label: string }).label).toBe('Lücke im Snapshot-Job, 16:57 bis 21:23');
    expect((feedItems(rows('wl'), { now, lang: 'en', lastVisitAt: null }).find((i) => i.kind === 'catchUp') as { label: string }).label)
      .toBe('Gap in the snapshot job, 16:57 to 21:23');
  });

  it('a catch-up header covers one poll of one source', () => {
    const when = at('2026-12-12T21:23:18');
    const list = [
      row(when, { catchUp: true, seenBetween: [left, when], source: 'wl' }),
      row(when, { catchUp: true, seenBetween: [at('2026-12-12T20:00:00'), when], source: 'oebb' }),
    ];
    const items = feedItems(list, { now, lang: 'de', lastVisitAt: null });
    expect(shape(items)).toBe('DCeCe');
    expect(items.filter((i) => i.kind === 'catchUp').map((i) => (i as { label: string }).label))
      .toEqual(['Lücke im Snapshot-Job, 16:57 bis 21:23', 'Während du weg warst, 20:00 bis 21:23']);
  });

  it('row words', () => {
    // Lift entries are quiet; folded lift rows too.
    expect(quiet(row(now, { kind: 'LIFT', audience: 'QUIET' }))).toBe(true);
    expect(quiet(row(now, { kind: 'ESCALATOR', title: null, count: 3, audience: 'QUIET' }))).toBe(true);
    expect(quiet(row(now))).toBe(false);
    expect(headline(row(now), 'de')).toBe('31: Falschparker');
    const three = row(now, { kind: 'ESCALATOR', title: null, count: 3 });
    expect([headline(three, 'de'), headline(three, 'en')]).toEqual(['3 Rolltreppen', '3 escalators']);
    const two = row(now, { kind: null, title: null, count: 2 });
    expect([headline(two, 'de'), headline(two, 'en')]).toEqual(['2 Aufzüge und Rolltreppen', '2 lifts and escalators']);
    // The rows of a source itself name it.
    const down = row(now, { type: 'SOURCE_DOWN', kind: null, title: null });
    expect([headline(down, 'de'), headline(down, 'en')]).toEqual(['Wiener Linien antwortet nicht mehr.', 'Wiener Linien stopped answering.']);
    const back2 = row(now, { type: 'SOURCE_BACK', kind: null, title: null, source: 'oebb' });
    expect([headline(back2, 'de'), headline(back2, 'en')]).toEqual(['ÖBB antwortet wieder.', 'ÖBB is answering again.']);
    const first = row(now, { type: 'BASELINE', kind: null, title: null, source: 'oebb' });
    expect([headline(first, 'de'), headline(first, 'en')]).toEqual([
      'Erster Abruf von ÖBB: Der aktuelle Stand wurde ohne Einzelmeldungen gespeichert.',
      'First check of ÖBB: the current state was stored without single entries.',
    ]);
    const changed = row(now, { type: 'UPDATED', facets: ['EXPECTED_END'] });
    expect([detail(changed, now, 'de'), detail(changed, now, 'en')]).toEqual(['Geändert: erwartetes Ende', 'Changed: expected end']);
    expect(detail(row(now), now, 'de')).toBeNull();
    expect(detail(row(now, { type: 'MISSED' }), now, 'de')).toBe('Zwischen zwei Abrufen gemeldet und schon beendet');
    expect(detail(row(now, { type: 'ENDED', catchUp: true }), now, 'de')).toBe('genaue Zeit unbekannt');
  });

  // Wiener Linien titles a lift or escalator with its station only, which reads like trouble on the line.
  it('a single Wiener Linien lift or escalator says what it is', () => {
    const both = (r: FeedRow): string[] => [headline(r, 'de'), headline(r, 'en')];
    for (const type of ['NEW', 'UPDATED', 'ENDED', 'REOPENED'] as const) {
      expect(both(row(now, { type, kind: 'LIFT', title: 'Simmering', audience: 'QUIET' })))
        .toEqual(['Aufzug außer Betrieb: Simmering', 'Lift out of service: Simmering']);
      expect(both(row(now, { type, kind: 'ESCALATOR', title: 'Tscherttegasse', audience: 'QUIET' })))
        .toEqual(['Rolltreppe außer Betrieb: Tscherttegasse', 'Escalator out of service: Tscherttegasse']);
    }
    // ÖBB titles are full sentences already.
    const sentence = 'Der Lift zu Bahnsteig 9 steht bis Freitag still.';
    for (const kind of ['LIFT', 'ESCALATOR'] as const) {
      expect(both(row(now, { kind, title: sentence, audience: 'QUIET', source: 'oebb' }))).toEqual([sentence, sentence]);
    }
    // Folded rows and line disruptions keep their words.
    expect(both(row(now, { kind: 'LIFT', title: null, count: 4 }))).toEqual(['4 Aufzüge', '4 lifts']);
    expect(both(row(now))).toEqual(['31: Falschparker', '31: Falschparker']);
  });
});

describe('feedItems, site additions', () => {
  it('words the Wiener Linien first check as the start of the snapshot window', () => {
    const r = (n: number | null) => row(now, { type: 'BASELINE', kind: null, title: null, audience: 'SYSTEM', baselineCount: n });
    expect(headline(r(54), 'de')).toBe('Beginn der Wiener-Linien-Aufzeichnung: 54 Meldungen');
    expect(headline(r(54), 'en')).toBe('Start of the Wiener Linien record: 54 entries');
    expect(headline(r(1), 'de')).toBe('Beginn der Wiener-Linien-Aufzeichnung: 1 Meldung');
    expect(headline(r(null), 'de')).toBe('Beginn der Wiener-Linien-Aufzeichnung');
  });

  it('puts the last-visit divider before the first row at or before the visit', () => {
    const visit = at('2026-12-12T18:10:00');
    const list = [
      row(at('2026-12-12T22:05:01')),
      row(at('2026-12-12T19:00:00')),
      row(at('2026-12-12T18:10:00')),
      row(at('2026-12-12T17:00:00')),
    ];
    const items = feedItems(list, { now, lang: 'de', lastVisitAt: visit });
    expect(shape(items)).toBe('DEEVEE');
    const divider = items.find((i) => i.kind === 'visit') as { label: string; key: string };
    expect(divider.label).toBe('seit deinem letzten Besuch (Sa 18:10)');
    expect((feedItems(list, { now, lang: 'en', lastVisitAt: visit }).find((i) => i.kind === 'visit') as { label: string }).label)
      .toBe('since your last visit (Sat 18:10)');
    // No divider when nothing is newer, or nothing older, than the visit.
    expect(shape(feedItems(list, { now, lang: 'de', lastVisitAt: at('2026-12-12T23:00:00') }))).toBe('DEEEE');
    expect(shape(feedItems(list, { now, lang: 'de', lastVisitAt: at('2026-12-12T12:00:00') }))).toBe('DEEEE');
  });

  it('the divider stands before the day separator of an older day', () => {
    const list = [row(at('2026-12-12T09:00:00')), row(at('2026-12-11T20:00:00'))];
    expect(shape(feedItems(list, { now, lang: 'de', lastVisitAt: at('2026-12-11T21:00:00') }))).toBe('DEVDE');
  });

  it('keys are unique', () => {
    const list = [row(at('2026-12-12T22:05:01')), row(at('2026-12-11T19:00:00')), row(at('2026-12-10T19:00:00'))];
    const items = feedItems(list, { now, lang: 'de', lastVisitAt: at('2026-12-11T20:00:00') });
    expect(new Set(items.map((i) => i.key)).size).toBe(items.length);
    expect(items.filter((i) => i.kind === 'day').map((i) => (i as { label: string }).label)).toEqual(['Heute', 'Gestern', 'Do 10.12.']);
  });

  it('visitTime is the weekday and the Vienna time', () => {
    expect(visitTime(at('2026-12-12T18:10:00'), 'de')).toBe('Sa 18:10');
    expect(visitTime(at('2026-12-13T09:05:00'), 'en')).toBe('Sun 09:05');
  });
});
