// Port of the app's LabelsTest and the wording part of FreshnessTest, plus every enum in both languages and the
// site's own freshness words (website.md 5.8).
import { describe, expect, it } from 'vitest';
import type {
  Category, Cause, Effect, EndEvidence, ExpectedEnd, FeedType, Freshness, Kind, Lang, Severity, SourceView, Status,
} from '../contract';
import { appString } from '../i18n/strings';
import { fakeSource } from '../../test/support/golden';
import * as L from './labels';

const at = (local: string): number => Date.parse(`${local}+01:00`);
const iso = (local: string): string => `${local}.000+01:00`;
const now = at('2026-12-12T22:30:00');

const end = (kind: ExpectedEnd['kind'], when: string | null, precision: ExpectedEnd['precision'] = 'MINUTE', from: string | null = 'text'): ExpectedEnd =>
  ({ kind, at: when == null ? null : iso(when), precision, from, raw: null });
const UNKNOWN: ExpectedEnd = { kind: 'UNKNOWN', at: null, precision: null, from: null, raw: null };

/** German and English of one label function. */
const both = (f: (lang: Lang) => string | null): [string | null, string | null] => [f('de'), f('en')];

describe('Labels, as the app', () => {
  it('an end stated by the source is an estimate', () => {
    expect(both((l) => L.expectedEnd(end('AT', '2026-12-12T17:15:00'), null, now, l))).toEqual(['bis ca. 17:15', 'until about 17:15']);
    expect(L.expectedEnd(end('AT', '2026-12-12T22:11:00', 'MINUTE', 'field:time.end'), null, now, 'de')).toBe('bis ca. 22:11');
    expect(L.expectedEnd(end('AT', '2026-12-13T06:00:00'), null, now, 'de')).toBe('bis ca. 13.12. 06:00');
    expect(L.expectedEnd(end('AT', '2026-12-13T06:00:00'), null, now, 'en')).toBe('until about 13 Dec 06:00');
  });

  it('lift ends by day or year', () => {
    const day = end('AT', '2026-12-31T00:00:00', 'DAY');
    expect(both((l) => L.expectedEnd(day, null, now, l))).toEqual(['bis ca. 31.12.2026', 'until about 31 Dec 2026']);
    const year = end('AT', '2030-01-01T00:00:00', 'YEAR');
    expect(both((l) => L.expectedEnd(year, null, now, l))).toEqual(['bis ca. 2030', 'until about 2030']);
  });

  it('an ÖBB period end is shown with its origin', () => {
    const period = end('AT', '2026-12-12T23:59:00', 'MINUTE', 'field:eDate+eTime');
    expect(both((l) => L.expectedEnd(period, null, now, l))).toEqual(['laut Zeitraum bis 23:59', 'period ends 23:59']);
  });

  it('"not foreseeable" only when the source says so', () => {
    expect(both((l) => L.expectedEnd(end('NOT_FORESEEABLE', null, null), null, now, l))).toEqual(['Ende nicht absehbar', 'End not foreseeable']);
    expect(L.expectedEnd(UNKNOWN, null, now, 'de')).toBeNull();
    expect(both((l) => L.expectedEndOrUnknown(UNKNOWN, null, now, l))).toEqual(['Ende unbekannt', 'End unknown']);
  });

  it('the display time only without an estimate', () => {
    const until = iso('2026-12-12T23:30:00');
    expect(both((l) => L.expectedEnd(UNKNOWN, until, now, l))).toEqual(['Anzeige bis 23:30', 'On display until 23:30']);
    expect(both((l) => L.displayUntil(at('2026-12-12T23:30:00'), now, l))).toEqual(['Anzeige bis 23:30', 'On display until 23:30']);
    expect(L.expectedEnd(end('AT', '2026-12-12T22:11:00'), until, now, 'de')).toBe('bis ca. 22:11');
    expect(L.expectedEnd(end('NOT_FORESEEABLE', null, null), until, now, 'de')).toBe('Ende nicht absehbar');
    expect(L.displayUntil(at('2026-12-13T01:00:00'), now, 'de')).toBe('Anzeige bis 13.12. 01:00');
    expect(L.displayUntil(at('2026-12-13T01:00:00'), now, 'en')).toBe('On display until 13 Dec 01:00');
    // An AT without an instant says nothing more than the display time.
    expect(L.expectedEnd({ ...UNKNOWN, kind: 'AT' }, until, now, 'de')).toBe('Anzeige bis 23:30');
  });

  it('"ended between" names both polls', () => {
    const between = [at('2026-12-12T22:04:31'), at('2026-12-12T22:05:01')] as const;
    expect(both((l) => L.endedBetween(between, now, l))).toEqual(['beendet zwischen 22:04 und 22:05', 'ended between 22:04 and 22:05']);
    const night = [at('2026-12-11T23:58:00'), at('2026-12-12T00:01:00')] as const;
    expect(both((l) => L.endedBetween(night, now, l))).toEqual(['beendet zwischen 11.12. 23:58 und 00:01', 'ended between 11 Dec 23:58 and 00:01']);
  });

  it('catch-up says the exact time is unknown; the snapshot gap has its own header', () => {
    const gap = [at('2026-12-12T16:57:38'), at('2026-12-12T21:23:18')] as const;
    expect(both((l) => L.between(gap, now, l))).toEqual(['zwischen 16:57 und 21:23', 'between 16:57 and 21:23']);
    expect(both((l) => L.catchUpHeader(gap[0], gap[1], now, l, 'browser')))
      .toEqual(['Während du weg warst, 16:57 bis 21:23', 'While you were away, 16:57 to 21:23']);
    expect(both((l) => L.catchUpHeader(at('2026-12-12T14:05:00'), at('2026-12-12T14:41:00'), now, l, 'snapshot')))
      .toEqual(['Lücke im Snapshot-Job, 14:05 bis 14:41', 'Gap in the snapshot job, 14:05 to 14:41']);
  });

  it('since and from', () => {
    expect(both((l) => L.since(at('2026-12-12T16:51:00'), 'ACTIVE', now, l))).toEqual(['seit 16:51', 'since 16:51']);
    expect(both((l) => L.since(iso('2026-12-12T23:15:00'), 'PLANNED', now, l))).toEqual(['ab 23:15', 'from 23:15']);
    // A planned incident that has started reads "seit".
    expect(L.since(iso('2026-12-12T20:00:00'), 'PLANNED', now, 'de')).toBe('seit 20:00');
    expect(L.since(at('2026-12-10T06:12:00'), 'ACTIVE', now, 'de')).toBe('seit 10.12. 06:12');
    expect(L.since(at('2025-03-03T06:12:00'), 'ACTIVE', now, 'de')).toBe('seit 03.03.2025 06:12');
    expect(L.since(null, 'ACTIVE', now, 'de')).toBeNull();
  });

  it('day headers', () => {
    expect(both((l) => L.dayHeader(at('2026-12-12T08:00:00'), now, l))).toEqual(['Heute', 'Today']);
    expect(both((l) => L.dayHeader(at('2026-12-11T23:59:00'), now, l))).toEqual(['Gestern', 'Yesterday']);
    expect(L.dayHeader(at('2026-12-10T12:00:00'), now, 'de')).toBe('Do 10.12.');
    expect(L.dayHeader(at('2026-12-10T12:00:00'), now, 'en')).toBe('Thu 10 Dec');
    expect(L.dayHeader(at('2025-12-10T12:00:00'), now, 'de')).toBe('Mi 10.12.2025');
  });

  it('names and changes', () => {
    expect(both((l) => L.sources(['wl', 'oebb'], l))).toEqual(['Wiener Linien und ÖBB', 'Wiener Linien and ÖBB']);
    expect(L.sources(['oebb'], 'de')).toBe('ÖBB');
    expect(L.sources([], 'de')).toBe('');
    expect(both((l) => L.changed(['SEVERITY', 'EXPECTED_END'], l))).toEqual(['Geändert: Schwere, erwartetes Ende', 'Changed: severity, expected end']);
    expect(both((l) => L.feedType('NEW', l))).toEqual(['NEU', 'NEW']);
    expect(both((l) => L.feedType('ENDED', l))).toEqual(['BEENDET', 'ENDED']);
    expect(both((l) => L.feedType('UPDATED', l))).toEqual(['GEÄNDERT', 'CHANGED']);
    expect(both((l) => L.effectRule('kurzfuehrung', 'REDUCED_SERVICE', l))).toEqual(['Betrieb nur auf Teilstrecke', 'Runs on part of the route']);
    expect(both((l) => L.effectRule(null, 'UNKNOWN_EFFECT', l))).toEqual(['Auswirkung unbekannt', 'Effect unknown']);
    expect(L.effectRule('toString', 'NO_EFFECT', 'en')).toBe(L.effect('NO_EFFECT', 'en'));
    const minutes = Math.floor(at('2026-12-12T22:11:00') / 60_000);
    expect(L.facetValue('EXPECTED_END', `AT:${minutes}`, now, 'de')).toBe('22:11');
    expect(L.facetValue('EXPECTED_END', 'UNKNOWN', now, 'de')).toBe('Ende unbekannt');
    expect(L.facetValue('EXPECTED_END', 'NOT_FORESEEABLE', now, 'en')).toBe('End not foreseeable');
    expect(L.facetValue('EXPECTED_END', 'AT:soon', now, 'en')).toBeNull();
    expect(L.facetValue('SEVERITY', 'SEVERE', now, 'de')).toBe('Schwer');
    expect(L.facetValue('SEVERITY', 'LOUD', now, 'de')).toBeNull();
    expect(L.facetValue('CATEGORY', 'WORKS', now, 'en')).toBe('Planned works');
    expect(L.facetValue('TEXT', 'a1b2c3', now, 'de')).toBeNull();
    expect(L.facetValue('PERIOD', '20261201 000000 20270630 235900', now, 'de')).toBeNull();
    expect(both((l) => L.facetValue('LINES', '18,O', now, l))).toEqual(['18, O', '18, O']);
    expect(both((l) => L.facetValue('LINES', '', now, l))).toEqual(['keine', 'none']);
    expect(both((l) => L.facetValue('FOLLOW_UP', '0', now, l))).toEqual(['keine', 'none']);
    // The golden events carry the follow-up as a number.
    expect(both((l) => L.facetValue('FOLLOW_UP', 0, now, l))).toEqual(['keine', 'none']);
    expect(both((l) => L.facetValue('FOLLOW_UP', 2, now, l))).toEqual(['2', '2']);
    expect(L.facetValue('LINES', null, now, 'de')).toBeNull();
    expect(L.facet('SOMETHING_NEW', 'de')).toBe('SOMETHING_NEW');
  });

  it('sizes', () => {
    expect(L.size(0, 'de')).toBe('0 kB');
    expect(L.size(840 * 1024, 'en')).toBe('840 kB');
    expect(L.size(1024 * 1024, 'de')).toBe('1,0 MB');
    expect(L.size(1_250_000, 'en')).toBe('1.2 MB');
    expect(appString('de', 'more_storage')).toBe('Gespeicherter Verlauf auf diesem Telefon');
  });

  it('raw categories and outcome tokens', () => {
    expect(L.rawCategory('stoerungkurz', 'de')).toBe('Anzeigetexte');
    expect(L.rawCategory('nonsense', 'de')).toBe('nonsense');
    expect(L.outcome('REFUSED', 'en')).toBe('Refused');
    expect(L.outcome('NONE', 'en')).toBe('None yet');
    expect(L.outcome('SKIPPED', 'en')).toBe('None yet');
  });
});

describe('every enum reads as words in both languages', () => {
  const severities: Severity[] = ['INFO', 'WARNING', 'SEVERE'];
  const statuses: Status[] = ['SUSPECTED', 'ACTIVE', 'PLANNED', 'RESOLVED'];
  const kinds: Kind[] = ['LINE', 'STOP', 'RAIL', 'LIFT', 'ESCALATOR'];
  const categories: Category[] = ['DISRUPTION', 'WORKS', 'FACILITY'];
  const effects: Effect[] = [
    'NO_SERVICE', 'REDUCED_SERVICE', 'SIGNIFICANT_DELAYS', 'DETOUR', 'ADDITIONAL_SERVICE', 'MODIFIED_SERVICE',
    'OTHER_EFFECT', 'UNKNOWN_EFFECT', 'STOP_MOVED', 'NO_EFFECT', 'ACCESSIBILITY_ISSUE',
  ];
  const causes: Cause[] = [
    'UNKNOWN_CAUSE', 'OTHER_CAUSE', 'TECHNICAL_PROBLEM', 'STRIKE', 'DEMONSTRATION', 'ACCIDENT', 'HOLIDAY', 'WEATHER',
    'MAINTENANCE', 'CONSTRUCTION', 'POLICE_ACTIVITY', 'MEDICAL_EMERGENCY',
  ];
  const evidences: EndEvidence[] = ['SOURCE_STATUS', 'ABSENT_AFTER_STATED_END', 'GAP_SUPERSEDED', 'ABSENT_2'];
  const feedTypes: FeedType[] = ['NEW', 'UPDATED', 'ENDED', 'REOPENED', 'STARTED', 'MISSED', 'BASELINE', 'SOURCE_DOWN', 'SOURCE_BACK'];
  const rules = ['nachwirkung', 'kein_betrieb', 'umleitung', 'kurzfuehrung', 'kein_halt', 'fahrtbehinderung', 'unregelmaessig', 'halt_verlegt', 'fahrplan', 'facility'];
  const facets = ['TEXT', 'SEVERITY', 'EFFECT', 'EXPECTED_END', 'LINES', 'FOLLOW_UP', 'CATEGORY', 'PERIOD', 'SCOPE'];

  const groups: [string, string[], (v: string, lang: Lang) => string][] = [
    ['severity', severities, (v, l) => L.severity(v as Severity, l)],
    ['status', statuses, (v, l) => L.status(v as Status, l)],
    ['kind', kinds, (v, l) => L.kind(v as Kind, l)],
    ['category', categories, (v, l) => L.category(v as Category, l)],
    ['effect', effects, (v, l) => L.effect(v as Effect, l)],
    ['cause', causes, (v, l) => L.cause(v as Cause, l)],
    ['evidence', evidences, (v, l) => L.evidence(v as EndEvidence, l)],
    ['feedType', feedTypes, (v, l) => L.feedType(v as FeedType, l)],
    ['effectRule', rules, (v, l) => L.effectRule(v, 'UNKNOWN_EFFECT', l)],
    ['facet', facets, (v, l) => L.facet(v, l)],
    ['operator', ['WL', 'OEBB'], (v, l) => L.operator(v as 'WL' | 'OEBB', l)],
    ['source', ['wl', 'oebb'], (v, l) => L.source(v as 'wl' | 'oebb', l)],
  ];

  for (const [name, values, f] of groups) {
    it(name, () => {
      for (const lang of ['de', 'en'] as const) {
        const words = values.map((v) => f(v, lang));
        for (const [i, w] of words.entries()) {
          expect(w.trim().length, `${name} ${values[i]} ${lang}`).toBeGreaterThan(0);
          expect(w, `${name} ${values[i]} ${lang}`).not.toMatch(/^[a-z]+_[a-z_]+$/);
        }
      }
      // German and English differ somewhere in the group (each language reads its own file).
      if (!['operator', 'source'].includes(name)) {
        expect(values.map((v) => f(v, 'de'))).not.toEqual(values.map((v) => f(v, 'en')));
      }
    });
  }

  it('every effect rule of the table has its own wording, distinct from the effect fallback', () => {
    for (const r of rules) expect(L.effectRule(r, 'UNKNOWN_EFFECT', 'de')).not.toBe(L.effect('UNKNOWN_EFFECT', 'de'));
  });
});

describe('freshness wording', () => {
  const t = (s: string): number => at(s);
  const wl = (over: Partial<SourceView>): SourceView => fakeSource('wl', over);
  const oebb = (over: Partial<SourceView>): SourceView => fakeSource('oebb', over);

  it('the app lines for ÖBB, from this browser (FreshnessTest)', () => {
    const fresh = oebb({ freshness: 'FRESH', lastOkAt: now - 21_482 });
    expect(both((l) => L.freshnessLine(fresh, now, l))).toEqual(['aktuell · 22:29:38', 'current · 22:29:38']);
    const stale = oebb({ freshness: 'STALE', lastOkAt: now - 600_000 });
    expect(both((l) => L.freshnessLine(stale, now, l)))
      .toEqual(['keine aktuellen Daten · zuletzt Daten 22:20:00', 'no current data · last data 22:20:00']);
    const refused = oebb({ freshness: 'REFUSED', why: 'http_403', lastOkAt: now - 600_000 });
    expect(both((l) => L.freshnessLine(refused, now, l)))
      .toEqual(['abgelehnt (http_403) · zuletzt Daten 22:20:00', 'refused (http_403) · last data 22:20:00']);
    const never = oebb({ freshness: 'NO_ANSWER', why: null, lastOkAt: null });
    expect(both((l) => L.freshnessLine(never, now, l))).toEqual(['keine Antwort · noch nie Daten', 'no answer · never had data']);
    const none = oebb({ freshness: 'NO_DATA_YET', lastOkAt: null, state: null });
    expect(both((l) => L.freshnessLine(none, now, l))).toEqual(['noch keine Daten', 'no data yet']);
    const partial = oebb({ freshness: 'PARTIAL', partial: ['stoerungkurz'], lastOkAt: now - 10_000 });
    expect(L.freshnessLine(partial, now, 'de')).toBe('unvollständig (es fehlen Anzeigetexte) · zuletzt Daten 22:29:50');
  });

  it('the snapshot line: Stand and age, the state word unless FRESH', () => {
    const fresh = wl({ freshness: 'FRESH', lastOkAt: t('2026-12-12T22:23:00') });
    expect(both((l) => L.freshnessLine(fresh, now, l))).toEqual(['Stand 22:23 · vor 7 min', 'as of 22:23 · 7 min ago']);
    const delayed = wl({ freshness: 'DELAYED', lastOkAt: t('2026-12-12T21:56:00') });
    expect(both((l) => L.freshnessLine(delayed, now, l)))
      .toEqual(['verzögert · Stand 21:56 · vor 34 min', 'delayed · as of 21:56 · 34 min ago']);
    const refused = wl({ freshness: 'REFUSED', why: 'mc_316', lastOkAt: t('2026-12-12T22:20:00') });
    expect(L.freshnessLine(refused, now, 'de')).toBe('abgelehnt (mc_316) · Stand 22:20 · vor 10 min');
    const stopped = wl({ freshness: 'JOB_STOPPED', lastOkAt: t('2026-12-12T14:05:00') });
    expect(L.freshnessLine(stopped, now, 'de')).toBe('Snapshot-Job gestoppt · Stand 14:05 · vor 8 h');
    const failed = wl({ freshness: 'LOAD_FAILED', why: 'http_404', lastOkAt: null, state: null });
    expect(both((l) => L.freshnessLine(failed, now, l)))
      .toEqual(['nicht ladbar (http_404) · noch nie Daten', 'cannot be loaded (http_404) · never had data']);
    const offline = wl({ freshness: 'DELAYED', lastOkAt: t('2026-12-12T21:56:00'), snapshot: { ...fakeSource('wl').snapshot!, fromCache: true } });
    expect(L.freshnessLine(offline, now, 'de')).toBe('verzögert · Stand 21:56 · vor 34 min · offline');
    const loading = wl({ freshness: 'NO_DATA_YET', lastOkAt: null, state: null, snapshot: { ...fakeSource('wl').snapshot!, loadedAt: null, loadError: null } });
    expect(both((l) => L.freshnessLine(loading, now, l))).toEqual(['Snapshot wird geladen …', 'loading the snapshot …']);
  });

  it('every state has a word in both languages, and only FRESH says "aktuell"', () => {
    const all: Freshness[] = ['FRESH', 'DELAYED', 'STALE', 'PARTIAL', 'REFUSED', 'NO_ANSWER', 'NO_DATA_YET', 'JOB_STOPPED', 'LOAD_FAILED', 'BLOCKED', 'OFF'];
    for (const source of ['wl', 'oebb'] as const) {
      for (const f of all) {
        const v = fakeSource(source, { freshness: f, why: f === 'REFUSED' ? 'mc_316' : f === 'LOAD_FAILED' ? 'network' : null, partial: f === 'PARTIAL' ? ['stoerunglang'] : [] });
        for (const lang of ['de', 'en'] as const) {
          const word = L.freshnessState(v, lang);
          expect(word.length, `${source} ${f} ${lang}`).toBeGreaterThan(0);
          const fine = word === appString(lang, 'health_fresh');
          expect(fine, `${source} ${f} ${lang}`).toBe(f === 'FRESH');
          expect(L.freshnessLine(v, now, lang).length).toBeGreaterThan(0);
        }
      }
    }
    expect(L.freshnessState(fakeSource('oebb', { freshness: 'BLOCKED' }), 'de')).toBe('im Browser gesperrt');
    expect(L.freshnessState(fakeSource('oebb', { freshness: 'OFF' }), 'en')).toBe('off');
    expect(L.freshnessLine(fakeSource('oebb', { freshness: 'OFF' }), now, 'de')).toBe('aus');
    expect(L.freshnessState(fakeSource('wl', { freshness: 'LOAD_FAILED', why: 'schema_2' }), 'de')).toBe('neue Version, bitte neu laden');
    expect(L.freshnessState(fakeSource('oebb', { freshness: 'NO_ANSWER', why: 'timeout' }), 'de')).toBe('keine Antwort (timeout)');
  });

  it('no current data names the source (FreshnessTest)', () => {
    expect(both((l) => appString(l, 'board_no_current_data', L.sources(['oebb'], l))))
      .toEqual(['Keine aktuellen Daten von ÖBB', 'No current data from ÖBB']);
    expect(both((l) => appString(l, 'board_no_current_data', L.sources(['wl', 'oebb'], l))))
      .toEqual(['Keine aktuellen Daten von Wiener Linien und ÖBB', 'No current data from Wiener Linien and ÖBB']);
  });

  it('a refresh waits for the gates (FreshnessTest)', () => {
    expect(both((l) => L.refreshWait('oebb', at('2026-12-12T22:30:42'), now, l)))
      .toEqual(['ÖBB: nächste Anfrage um 22:30:42', 'ÖBB: next request at 22:30:42']);
  });
});
