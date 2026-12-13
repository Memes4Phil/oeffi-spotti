// The detail model (website.md 5.5, 6.1 row E): the cases of the app's DetailModelTest.kt in both languages,
// every timeline of the tracked scenarios read as words, the four stamps and three lags, "–" for notified with
// the site's note, the snapshot and browser notes, the sources with folded copies, and ÖBB markup as plain text.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import type { FeedEventJson, IncidentJson, Lang, SourceText } from '../contract';
import { golden, trackedScenarios } from '../../test/support/golden';
import { originalText, plainText, sources, timeline, timing, title, eventType, deviceReason, deviceLocation, deviceWindow } from './detailModel';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const at = (s: string): number => Date.parse(s);
const now = at('2026-12-13T16:30:00+01:00');
const t = '2026-12-13T16:05:00.000+01:00';

type Entry = IncidentJson['timeline'][number];

function entry(type: string, o: Partial<Entry> = {}): Entry {
  return { at: t, type, rawId: null, part: null, n: null, sourceAt: null, rule: null, evidence: null, facets: null, text: null, ...o };
}

/** A golden incident to build on: line 31 of pc-1657 (a control-centre message with display texts). */
function base(): IncidentJson {
  const i = golden<IncidentJson[]>('pc-1657', 'incidents.json').find((x) => x.id.startsWith('wl:lang:I20261212-0029@'));
  if (!i) throw new Error('line 31 of pc-1657 is missing');
  return structuredClone(i);
}

function withTimeline(entries: Entry[]): IncidentJson {
  return { ...base(), timeline: entries };
}

function event(type: FeedEventJson['type'], detail: FeedEventJson['detail'], when = t): FeedEventJson {
  return {
    id: 1, at: when, pollId: 1, type, source: 'wl', incidentId: 'wl:lang:T1@20261213T150400Z', kind: 'LINE', category: 'DISRUPTION',
    severity: 'WARNING', audience: 'MAIN', catchUp: false, wouldNotify: false, notifiedAt: null, title: 'Testmeldung', lines: ['18'], detail,
  };
}

function one(e: Entry, events: FeedEventJson[] = [], lang: Lang = 'de') {
  const lines = timeline(withTimeline([e]), events, now, lang);
  expect(lines).toHaveLength(1);
  return lines[0]!;
}

const both = (e: Entry, events: FeedEventJson[] = []) => [one(e, events, 'de'), one(e, events, 'en')] as const;
const notes = (e: Entry, events: FeedEventJson[] = []) => both(e, events).map((l) => l.note);

/** A run of two or more capitals is a type token, never a word of the timeline. */
const TOKEN = /[A-Z]{2,}/;

describe('timeline titles', () => {
  it('every entry type has a title in words', () => {
    const expected: [Entry, string, string][] = [
      [entry('FIRST_SEEN'), 'Hier zuerst gesehen', 'First seen here'],
      [entry('ROOT'), 'Meldung der Leitstelle', 'Control-centre message'],
      [entry('FOLLOW_UP', { n: 2 }), 'Folgemeldung 2', 'Follow-up 2'],
      [entry('PART_JOINED'), 'Weiterer Teil dazugekommen', 'Another part joined'],
      [entry('PART_ENDED'), 'Ein Teil ist beendet', 'A part ended'],
      [entry('PART_BACK'), 'Ein Teil ist wieder da', 'A part is back'],
      [entry('TEXT_CHANGED'), 'Text geändert', 'Text changed'],
      [entry('SILENT_CHANGE'), 'Geändert ohne Eintrag', 'Changed without an entry'],
      [entry('EVENT:NEW'), 'Neu', 'New'],
      [entry('EVENT:UPDATED', { facets: ['TEXT', 'FOLLOW_UP'] }), 'Geändert: Text, Folgemeldung', 'Changed: text, follow-up'],
      [entry('EVENT:UPDATED'), 'Geändert', 'Changed'],
      [entry('EVENT:ENDED'), 'Beendet', 'Ended'],
      [entry('EVENT:REOPENED'), 'Wieder da', 'Back again'],
      [entry('EVENT:STARTED'), 'Begonnen', 'Started'],
      [entry('EVENT:MISSED'), 'Verpasst', 'Missed'],
      // No incident has these, and a type a later version may add is not shown by its token either.
      [entry('EVENT:BASELINE'), 'Sonstiger Eintrag', 'Other entry'],
      [entry('EVENT:SOURCE_DOWN'), 'Sonstiger Eintrag', 'Other entry'],
      [entry('EVENT:SOURCE_BACK'), 'Sonstiger Eintrag', 'Other entry'],
      [entry('EVENT:SOMETHING_ELSE'), 'Sonstiger Eintrag', 'Other entry'],
      [entry('SOMETHING_ELSE'), 'Sonstiger Eintrag', 'Other entry'],
    ];
    for (const [e, de, en] of expected) {
      expect([title(e, 'de'), title(e, 'en')], e.type).toEqual([de, en]);
      expect(both(e).map((l) => l.title), e.type).toEqual([de, en]);
    }
  });

  it('every type the engine writes has a title of its own, never "Sonstiger Eintrag" and no token', () => {
    const engine = fs.readFileSync(path.join(ROOT, 'tools', 'golden', 'engine.mjs'), 'utf8');
    const literals = new Set([...engine.matchAll(/\{ at: \w+, type: '([A-Z_]+)'/g)].map((m) => m[1]!));
    expect(literals.size).toBeGreaterThanOrEqual(6);
    // ROOT and FOLLOW_UP are the roles of a control-centre item; "EVENT:" + the type of every event of an incident.
    expect(engine).toContain('type: ref.role');
    expect(engine).toContain("type: 'EVENT:' + p.type");
    const events = ['NEW', 'UPDATED', 'ENDED', 'REOPENED', 'STARTED', 'MISSED'].map((x) => `EVENT:${x}`);
    const fromGolden = new Set(trackedScenarios().flatMap((s) => golden<IncidentJson[]>(s, 'incidents.json').flatMap((i) => i.timeline.map((e) => e.type))));
    expect(fromGolden.size).toBeGreaterThanOrEqual(10);
    const facets = ['TEXT', 'SEVERITY', 'EXPECTED_END', 'LINES', 'FOLLOW_UP', 'CATEGORY', 'PERIOD', 'SCOPE', 'EFFECT'];
    for (const type of new Set([...literals, 'ROOT', 'FOLLOW_UP', ...events, ...fromGolden])) {
      const e = entry(type, { n: 1, facets });
      for (const lang of ['de', 'en'] as const) {
        const words = title(e, lang);
        expect(words, `${type} ${lang}`).not.toBe(lang === 'de' ? 'Sonstiger Eintrag' : 'Other entry');
        expect(TOKEN.test(words), `${type} ${lang}: ${words}`).toBe(false);
      }
    }
  });

  it('eventType reads only known event entries', () => {
    expect(eventType('EVENT:UPDATED')).toBe('UPDATED');
    expect(eventType('EVENT:NOPE')).toBeNull();
    expect(eventType('UPDATED')).toBeNull();
  });
});

describe('timeline notes', () => {
  it('an update reads like the feed, with its values below (the line 18 case from the phone)', () => {
    const facets = ['TEXT', 'FOLLOW_UP'];
    const update = event('UPDATED', { facets, from: { TEXT: 'a1b2c3', FOLLOW_UP: 0 }, to: { TEXT: 'd4e5f6', FOLLOW_UP: 1 } });
    const e = entry('EVENT:UPDATED', { facets });
    const [de, en] = both(e, [update]);
    expect([de.title, en.title]).toEqual(['Geändert: Text, Folgemeldung', 'Changed: text, follow-up']);
    // The text is a hash and is named in the title only.
    expect([de.note, en.note]).toEqual(['Folgemeldung: keine → 1', 'follow-up: none → 1']);
    expect(de.text).toBeNull();
    expect(de.eventType).toBe('UPDATED');

    // The whole timeline of those two polls, oldest first (entries of one poll keep their order), in English.
    const text: SourceText = { lang: 'de', title: '18: Testmeldung', body: 'Linie 18: Fahrtbehinderung.', headRawId: 'T1' };
    const first = '2026-12-13T16:04:26.000+01:00';
    const entries = [
      entry('FOLLOW_UP', { rawId: 'T1-F01', n: 1, sourceAt: '2026-12-13T16:05:00.000+01:00', text }),
      entry('FIRST_SEEN', { at: first }),
      entry('ROOT', { at: first, rawId: 'T1', n: 0, sourceAt: '2026-12-13T15:57:00.000+01:00', text }),
      entry('PART_JOINED', { at: first, text }),
      entry('EVENT:UPDATED', { facets }),
    ];
    const lines = timeline(withTimeline(entries), [update], now, 'en');
    expect(lines.map((l) => l.title)).toEqual(['First seen here', 'Control-centre message', 'Another part joined', 'Follow-up 1', 'Changed: text, follow-up']);
    expect(lines.map((l) => l.time)).toEqual(['16:04', '16:04', '16:04', '16:05', '16:05']);
    expect(lines[1]!.note).toBe('created 15:57');
    expect(lines[1]!.text).toEqual(text);
    expect(lines[4]!.note).toBe('follow-up: none → 1');
    expect(timeline(withTimeline(entries), [update], now, 'de')[3]!.note).toBe('erstellt 16:05');
  });

  it('update values are readable; a missing side is a dash; another poll is not taken', () => {
    const minutes = at('2026-12-13T22:11:00+01:00') / 60_000;
    const facets = ['SEVERITY', 'EXPECTED_END', 'LINES', 'TEXT'];
    const update = event('UPDATED', {
      facets,
      from: { SEVERITY: 'WARNING', EXPECTED_END: 'UNKNOWN', LINES: '18', TEXT: 'a1' },
      to: { SEVERITY: 'SEVERE', EXPECTED_END: `AT:${minutes}`, LINES: '18,O', TEXT: 'b2' },
    });
    const e = entry('EVENT:UPDATED', { facets });
    expect(notes(e, [update])).toEqual([
      'Schwere: Warnung → Schwer\nerwartetes Ende: Ende unbekannt → 22:11\nLinien: 18 → 18, O',
      'severity: Warning → Severe\nexpected end: End unknown → 22:11\nlines: 18 → 18, O',
    ]);
    expect([title(e, 'de'), title(e, 'en')]).toEqual(['Geändert: Schwere, erwartetes Ende, Linien, Text', 'Changed: severity, expected end, lines, text']);
    const half = event('UPDATED', { to: { SEVERITY: 'SEVERE' } });
    expect(notes(entry('EVENT:UPDATED', { facets: ['SEVERITY'] }), [half])).toEqual(['Schwere: – → Schwer', 'severity: – → Severe']);
    expect(notes(e)).toEqual([null, null]);
    expect(notes(e, [{ ...update, at: '2026-12-13T16:04:30.000+01:00' }])).toEqual([null, null]);
  });

  it('ends say why; entries without anything to add have no note and no text', () => {
    const ended = event('ENDED', { evidence: 'ABSENT_2' });
    expect(notes(entry('EVENT:ENDED'), [ended])).toEqual(['in zwei Antworten hintereinander nicht mehr enthalten', 'missing from two answers in a row']);
    expect(notes(entry('PART_ENDED', { evidence: 'SOURCE_STATUS' }))).toEqual(['von der Quelle als erledigt gemeldet', 'marked as resolved by the source']);
    expect(notes(entry('PART_ENDED', { evidence: 'NOT_A_THING' }))).toEqual([null, null]);
    expect(notes(entry('EVENT:MISSED'))).toEqual(['Zwischen zwei Abrufen gemeldet und schon beendet', 'Reported and already ended between two checks']);
    const text: SourceText = { lang: 'de', title: 'x', body: 'y', headRawId: 'z' };
    for (const type of ['EVENT:NEW', 'EVENT:REOPENED', 'EVENT:STARTED', 'FIRST_SEEN', 'PART_BACK']) {
      const [de, en] = both(entry(type, { text }));
      expect([de.note, en.note, de.text], type).toEqual([null, null, null]);
    }
    expect(one(entry('TEXT_CHANGED', { text })).text).toEqual(text);
  });

  it('a silent change names only fields that have a word; a source path is never shown', () => {
    expect(notes(entry('SILENT_CHANGE', { facets: ['attributes.reason'] }))).toEqual(['Grund', 'reason']);
    expect(notes(entry('SILENT_CHANGE', { facets: ['attributes.reason', 'time.lastUpdate'] }))).toEqual(['Grund', 'reason']);
    for (const fields of [['comp'], ['act'], ['prod'], ['time.lastUpdate'], [], null]) {
      expect(notes(entry('SILENT_CHANGE', { facets: fields })), JSON.stringify(fields)).toEqual([null, null]);
    }
  });
});

/** Every timeline of a list of incidents in both languages: no token in a title, no path or raw facet name in a note. */
function checkTimelines(incidents: IncidentJson[], events: FeedEventJson[]): { entries: number; silent: number; bad: string[] } {
  const pathLike = /[A-Za-z_]+\.[A-Za-z_]+/;
  let entries = 0;
  let silent = 0;
  const bad: string[] = [];
  for (const i of incidents) {
    const own = events.filter((e) => e.incidentId === i.id);
    for (const e of i.timeline) {
      entries++;
      if (e.type === 'SILENT_CHANGE') silent++;
      const raw = (e.facets ?? []).map((f) => new RegExp(`(?<![\\w.])${f.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\w.])`));
      for (const lang of ['de', 'en'] as const) {
        const line = timeline({ ...i, timeline: [e] }, own, now, lang)[0]!;
        if (TOKEN.test(line.title)) bad.push(`${e.type} ${lang}: title`);
        if (line.note && pathLike.test(line.note)) bad.push(`${e.type} ${lang}: note has a path`);
        if (line.note && raw.some((r) => r.test(line.note!))) bad.push(`${e.type} ${lang}: note has a raw name`);
      }
    }
  }
  return { entries, silent, bad };
}

describe('every timeline of the scenarios reads as words', () => {
  it('tracked scenarios, both languages', () => {
    let entries = 0;
    let silent = 0;
    const bad: string[] = [];
    for (const s of trackedScenarios()) {
      const r = checkTimelines(golden<IncidentJson[]>(s, 'incidents.json'), golden<FeedEventJson[]>(s, 'events.json'));
      entries += r.entries;
      silent += r.silent;
      bad.push(...r.bad.map((b) => `${s} ${b}`));
    }
    expect(bad).toEqual([]);
    expect(entries).toBeGreaterThan(500);
    expect(silent).toBeGreaterThanOrEqual(5);
  });

  // The local ÖBB recordings are git-ignored; their content never goes into a message, only counts.
  const local = path.join(ROOT, 'fixtures', 'expected', 'oebb');
  const dirs = fs.existsSync(local)
    ? fs.readdirSync(local, { withFileTypes: true }).filter((d) => d.isDirectory() && fs.existsSync(path.join(local, d.name, 'incidents.json'))).map((d) => d.name)
    : [];
  it.skipIf(dirs.length === 0)('local ÖBB scenarios, both languages (counts only)', () => {
    let entries = 0;
    let badCount = 0;
    for (const d of dirs) {
      const incidents = JSON.parse(fs.readFileSync(path.join(local, d, 'incidents.json'), 'utf8')) as IncidentJson[];
      const eventsFile = path.join(local, d, 'events.json');
      const events = fs.existsSync(eventsFile) ? JSON.parse(fs.readFileSync(eventsFile, 'utf8')) as FeedEventJson[] : [];
      const r = checkTimelines(incidents, events);
      entries += r.entries;
      badCount += r.bad.length;
    }
    expect(badCount).toBe(0);
    expect(entries).toBeGreaterThan(0);
  });
});

describe('timing', () => {
  it('a Wiener Linien incident of the window start: four stamps, three lags, notified "–" with the site note', () => {
    const i = base();
    const n = at('2026-12-12T17:30:00+01:00');
    const de = timing(i, 'snapshot', n, 'de');
    expect(de.map((x) => x.label)).toEqual([
      'Angegebener Beginn', 'Von der Quelle erstellt', 'Zuerst gesehen', 'Benachrichtigt',
      'Beginn → Quelle', 'Quelle → zuerst gesehen', 'Gesehen → benachrichtigt',
    ]);
    expect(de.map((x) => x.value)).toEqual(['16:15:00', null, '16:57:38', null, null, null, null]);
    expect(de[2]!.note).toBe('Vom Snapshot-Job (Abruf alle 5 min, Zeit entsprechend grob). Schon beim Beginn des Aufzeichnungsfensters gemeldet: Diese Verzögerungen sagen nichts darüber, wie schnell die Seite ist.');
    expect(de[3]!.note).toBe('Die Website sendet keine Benachrichtigungen.');
    expect(de.filter((x) => x !== de[2] && x !== de[3]).every((x) => x.note === null)).toBe(true);
    const en = timing(i, 'snapshot', n, 'en');
    expect(en.map((x) => x.label)).toEqual(['Stated start', 'Created by the source', 'First seen', 'Notified', 'Start → source', 'Source → first seen', 'Seen → notified']);
    expect(en[2]!.note).toMatch(/^By the snapshot job \(it checks every 5 min, so the time is rough\)\. Already listed when the recorded window began/);
    expect(en[3]!.note).toBe('The website sends no notifications.');
  });

  it('a live first sight gives the lags and the poll gap; ÖBB says "in diesem Browser"', () => {
    const live = golden<IncidentJson[]>('s3-follow-up', 'incidents.json').find((x) => x.id === 'wl:lang:I20261212-0041@20261212T212100Z')!;
    const n = at('2026-12-12T22:30:00+01:00');
    const de = timing(live, 'snapshot', n, 'de');
    expect(de.map((x) => x.value)).toEqual(['21:15:00', '21:16:00', '22:21:00', null, '1 min 00 s', '1 h 05 min', null]);
    expect(de[2]!.note).toBe('Vom Snapshot-Job (Abruf alle 5 min, Zeit entsprechend grob). Erschienen zwischen 22:20 und 22:21.');

    const him = golden<IncidentJson[]>('him-adhoc-comp', 'incidents.json').find((x) => x.key === 'oebb:him:9000007')!;
    const b = timing(him, 'browser', n, 'en');
    expect(b[2]!.note).toBe('In this browser. It appeared between 22:00 and 22:01.');
    expect(timing(him, 'browser', n, 'de')[2]!.note).toBe('In diesem Browser. Erschienen zwischen 22:00 und 22:01.');
    // Created at 08:00 for a period from 21:45: a negative lag keeps its sign.
    expect(b[4]!.value).toBe('−13 h 45 min');
  });

  it('a catch-up says so; a first check of this browser has the browser note', () => {
    const i = base();
    i.firstSeenDetail = { kind: 'CATCH_UP', previousOkPoll: '2026-12-12T14:05:00.000+01:00', pollGapMs: 10_358_000 };
    const n = at('2026-12-12T17:30:00+01:00');
    expect(timing(i, 'snapshot', n, 'de')[2]!.note).toBe('Vom Snapshot-Job (Abruf alle 5 min, Zeit entsprechend grob). Nach einer Lücke gesehen: erschienen zwischen 14:05 und 16:57.');
    i.firstSeenDetail = { kind: 'BASELINE', previousOkPoll: null, pollGapMs: null };
    expect(timing(i, 'browser', n, 'de')[2]!.note).toBe('In diesem Browser. Beim ersten Abruf dieses Browsers gesehen: Diese Verzögerungen sagen nichts darüber, wie schnell die Seite ist.');
    i.times = { ...i.times, notified: '2026-12-12T16:58:00.000+01:00' };
    const withNotified = timing(i, 'browser', n, 'de');
    expect(withNotified[3]).toEqual({ label: 'Benachrichtigt', value: '16:58:00', note: null });
    expect(withNotified[6]!.value).toBe('22 s');
  });
});

describe('sources', () => {
  it('message items one by one, per-stop copies folded with their count, the operator first', () => {
    expect(sources(base(), 'de')).toEqual([
      { label: 'Betreiber', value: 'Wiener Linien' },
      { label: 'I20261212-0029-F01', value: 'Folgemeldung 1' },
      { label: 'R2160-131', value: 'Anzeigetext je Haltestelle · 4 Kopien je Haltestelle zusammengefasst' },
      { label: 'R2193-131', value: 'Anzeigetext je Haltestelle' },
      { label: 'R2195-131', value: 'Anzeigetext je Haltestelle · 2 Kopien je Haltestelle zusammengefasst' },
    ]);
    expect(sources(base(), 'en')[2]).toEqual({ label: 'R2160-131', value: 'Display text per stop · 4 per-stop copies folded in' });
  });

  it('an ÖBB message that is no longer listed says so; a lift is a device', () => {
    const him = golden<IncidentJson[]>('him-adhoc-comp', 'incidents.json').find((x) => x.key === 'oebb:him:9000007')!;
    expect(sources(him, 'de')).toEqual([
      { label: 'Betreiber', value: 'ÖBB' },
      { label: 'HIM_FREETEXT_9000007', value: 'Meldung · nicht mehr gelistet' },
    ]);
    const lift = golden<IncidentJson[]>('pc-1657', 'incidents.json').find((x) => x.kind === 'LIFT')!;
    expect(sources(lift, 'de')[1]).toEqual({ label: 'ftazS_1016592', value: 'Aufzug oder Rolltreppe' });
  });
});

describe('original text', () => {
  it('ÖBB markup becomes plain text with line breaks', () => {
    const him = golden<IncidentJson[]>('him-catalog', 'incidents.json').find((x) => x.key === 'oebb:him:9000002')!;
    expect(him.text.body).toContain('<b>');
    expect(originalText(him)).toEqual({
      title: 'Gleiserneuerung zwischen Wien Erfundenplatz und Obersdorf Test',
      body: 'Die Züge werden über die Ausweichstrecke umgeleitet.\nBitte rechnen Sie mit längeren Fahrzeiten.',
    });
  });

  it('Wiener Linien texts stay exactly as delivered', () => {
    const i = base();
    i.text = { ...i.text, body: 'Linie 31: a <b>b</b>  c' };
    expect(originalText(i).body).toBe('Linie 31: a <b>b</b>  c');
  });

  it('plainText: tags out, entities once, spaces collapse, nothing left is markup', () => {
    expect(plainText(null)).toBeNull();
    expect(plainText('<p></p>')).toBeNull();
    expect(plainText('a<br/>b<BR>c<br />d')).toBe('a\nb\nc\nd');
    expect(plainText('<div>Eins</div><div>Zwei&nbsp;&nbsp;Drei</div>')).toBe('Eins\nZwei Drei');
    expect(plainText('A &amp; B &lt;x&gt; &quot;q&quot; &#228; &#xE4; &amp;lt;')).toBe('A & B <x> "q" ä ä &lt;');
    expect(plainText('<script>alert(1)</script><img src=x onerror=y>Text')).toBe('alert(1)Text');
    expect(plainText('  Zeile 1  \r\n\r\n   Zeile 2 ')).toBe('Zeile 1\nZeile 2');
    expect(plainText('&bogus; &#0; &#99999999;')).toBe('&bogus; &#0; &#99999999;');
  });

  it('timeline texts of ÖBB incidents are plain text too', () => {
    const him = structuredClone(golden<IncidentJson[]>('him-catalog', 'incidents.json').find((x) => x.key === 'oebb:him:9000002')!);
    him.timeline = [entry('TEXT_CHANGED', { text: { lang: 'de', title: 'T', body: '<p>a<br>b</p>', headRawId: 'h' } })];
    expect(timeline(him, [], now, 'de')[0]!.text).toEqual({ lang: 'de', title: 'T', body: 'a\nb', headRawId: 'h' });
  });

  it('a lift: reason, location and window as the source states them', () => {
    const lift = golden<IncidentJson[]>('pc-1657', 'incidents.json').find((x) => x.kind === 'LIFT')!;
    expect(deviceReason(lift)).toBe('Störung bekannt, erforderliche Maßnahmen wurden eingeleitet.');
    expect(deviceLocation(lift)).toBe('Ausgang Neustiftgasse - U2 Bahnsteig Fahrtrichtung Karlsplatz');
    expect(deviceWindow(lift)).toBeNull();
    const esc = golden<IncidentJson[]>('evening-20261212', 'incidents.json').find((x) => x.id === 'wl:esc:ftazS_245@20261212T210949Z')!;
    expect(deviceWindow(esc)).toEqual({ from: '16.12.2026 20:45', to: '17.12.2026 00:45' });
  });
});
