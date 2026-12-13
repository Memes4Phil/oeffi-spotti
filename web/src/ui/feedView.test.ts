// The port of FeedView.kt against the feed cases of the app's BoardTest.kt and FeedPresetsTest.kt (website.md 6.1,
// row D). The BoardTest cases run the reference reducer on the same hand-written items as the Kotlin test; the
// ÖBB-shaped answers are invented (ids from 9000001, stations from 9900001), as in the Kotlin test support.
import { describe, expect, it } from 'vitest';
import type { Audience, Category, FeedEventJson, FeedType, Kind, SourceKey } from '../contract';
import { Engine, readHim, readWl } from '../../../tools/golden/engine.mjs';
import { eventOut, iso } from '../../../tools/golden/model-json.mjs';
import { feedMatches, feedRows } from './feedView';

// ---------- the Kotlin test support, as far as these cases need it ----------

const MIN = 60_000;
const HOUR = 3_600_000;
/** A Vienna wall time in December (UTC+1), "2026-12-12T16:00:00". */
const at = (local: string): number => Date.parse(`${local}+01:00`);
const t0 = at('2026-12-12T16:00:00');
const t = (step: number): number => t0 + step * 30_000;
/** A Wiener Linien time as the source writes it: "2026-12-12T16:00:00.000+0100". */
const wlStamp = (ms: number): string => iso(ms)!.replace(/([+-]\d\d):(\d\d)$/, '$1$2');

type Json = Record<string, unknown>;

const Wl = {
  message(name: string, line: string, reason: string, description: string, start: number,
    o: { end?: number | null; lineId?: number } = {}): Json {
    const time: Json = { start: wlStamp(start) };
    if (o.end != null) time['end'] = wlStamp(o.end);
    time['created'] = wlStamp(start + MIN);
    return {
      refTrafficInfoCategoryId: 2, alertCauseId: 77, alertCause: 'accident', reasonId: 12, reasonName: reason,
      name, parentName: name, title: `${line}: ${reason}`, description, time, status: 'active',
      relatedLines: [line], relatedLinesDetails: [{ lineId: o.lineId ?? 100, lineName: line, vehicleType: 'ptTram' }],
    };
  },
  display(stop: number, lineId: number, text: string, start: number, end: number, line: string): Json {
    const name = `R${stop}-${lineId}`;
    return {
      refTrafficInfoCategoryId: 3, alertCauseId: 255, alertCause: 'undefined alert cause', reasonId: 0, reasonName: 'undefined',
      name, parentName: name, title: text, description: text, time: { start: wlStamp(start), end: wlStamp(end) },
      relatedLines: [line], relatedStops: [stop],
    };
  },
  device(name: string, station: string, reason: string, o: { escalator?: boolean; line?: string } = {}): Json {
    return {
      refTrafficInfoCategoryId: o.escalator ? 4 : 1, name, parentName: name, title: station, description: 'Bahnsteig - Ausgang',
      elevatorId: 'XX 01', attributes: { reason, station, status: 'außer Betrieb' }, relatedLines: [o.line ?? 'U1'], relatedStops: [4100],
    };
  },
  body(items: Json[]): string {
    return JSON.stringify({ data: { trafficInfos: items }, message: { value: 'OK', messageCode: 1 } });
  },
};

interface Loc { extId: string; name: string; x: number; y: number }
const OUTSIDE_A: Loc = { extId: '9900003', name: 'Fernhausen', x: 14_300_000, y: 48_300_000 };
const OUTSIDE_B: Loc = { extId: '9900004', name: 'Weitdorf', x: 13_050_000, y: 47_800_000 };
const INSIDE_B: Loc = { extId: '9900002', name: 'Probebahnhof Nord', x: 16_420_000, y: 48_260_000 };

interface Msg { number: number; head: string; text: string; comp?: string; from?: Loc; to?: Loc }

/** A HimSearch-shaped answer with invented messages, as the Kotlin test's Him.body. */
function himBody(messages: Msg[]): string {
  const locations: Loc[] = [];
  const index = (l: Loc): number => {
    const known = locations.findIndex((x) => x.extId === l.extId);
    if (known >= 0) return known;
    locations.push(l);
    return locations.length - 1;
  };
  const msgL = messages.map((m, i) => {
    const o: Json = { hid: `HIM_FREETEXT_${m.number}`, act: true, head: m.head, text: m.text, comp: m.comp ?? 'KI HIM BAU', prio: 100, prod: 0, icoX: i };
    if (m.from) o['fLocX'] = index(m.from);
    if (m.to) o['tLocX'] = index(m.to);
    Object.assign(o, {
      edgeRefL: [], catRefL: [0], sDate: '20261201', sTime: '000000', eDate: '20261231', eTime: '235900', sDaily: '000000', eDaily: '235900',
      lModDate: '20261125', lModTime: '101500',
      pubChL: [{ name: 'kanal', fDate: '20261120', fTime: '080000', tDate: '20261231', tTime: '235900', uRefL: [i] }],
    });
    return o;
  });
  return JSON.stringify({
    ver: '1.88', err: 'OK',
    svcResL: [{
      meth: 'HimSearch', err: 'OK',
      res: {
        common: {
          locL: locations.map((l) => ({ lid: `A=1@L=${l.extId}@`, type: 'S', name: l.name, extId: l.extId, crd: { x: l.x, y: l.y } })),
          himMsgEdgeL: [], himMsgCatL: [{ id: 1 }],
        },
        msgL,
      },
    }],
  });
}

/** Drives one engine and keeps everything it wrote, as the Kotlin test's Run. */
class Run {
  readonly engine = new Engine();
  wlItems(when: number, ...items: Json[]): void {
    const r = readWl(Wl.body(items));
    if (r.outcome !== 'OK') throw new Error(`refused: ${r.why}`);
    this.engine.apply({ source: 'wl', at: when, outcome: 'OK', items: r.items, anomalies: r.anomalies });
  }
  him(when: number, messages: Msg[]): void {
    const r = readHim(himBody(messages), 100);
    if (r.outcome !== 'OK') throw new Error(`refused: ${r.why}`);
    this.engine.apply({ source: 'oebb', at: when, outcome: 'OK', items: r.items, anomalies: r.anomalies, capped: r.capped ?? false });
  }
  get events(): FeedEventJson[] {
    return this.engine.events.map(eventOut);
  }
}

const message60 = (o: { end?: number | null } = {}): Json =>
  Wl.message('I20261212-0042', '60', 'Rettungseinsatz', 'Linie 60: Unregelmäßige Intervalle.', t0, { ...o, lineId: 160 });

// ---------- BoardTest.kt, feed view ----------

describe('feedRows (BoardTest feed cases)', () => {
  it('folds the facility events of one poll into one row per type', () => {
    const run = new Run();
    run.wlItems(t(0));
    const a = Wl.device('ftazS_1', 'Karlsplatz', 'Störung bekannt.', { escalator: true, line: 'U1' });
    const b = Wl.device('ftazS_2', 'Stephansplatz', 'Störung bekannt.', { escalator: true, line: 'U3' });
    const lift = Wl.device('ftazS_3', 'Volkstheater', 'Störung bekannt.', { line: 'U2' });
    run.wlItems(t(1), a, b, message60());
    run.wlItems(t(2), lift, message60());
    run.wlItems(t(3), lift, message60());
    const rows = feedRows(run.events);
    expect(rows.map((r) => r.type)).toEqual(['BASELINE', 'NEW', 'NEW', 'NEW', 'ENDED']);
    // The line row comes first in its poll (kind order), the two escalators are one row.
    expect(rows.map((r) => r.count)).toEqual([1, 1, 2, 1, 2]);
    const folded = rows[2]!;
    expect(folded.eventIds).toHaveLength(2);
    expect(folded.kind).toBe('ESCALATOR');
    expect(folded.incidentId).toBeNull();
    expect(folded.title).toBeNull();
    expect(folded.lines).toEqual(['U1', 'U3']);
    expect(folded.audience).toBe('QUIET');
    const single = rows[3]!;
    expect(single.title).toBe('Volkstheater');
    expect(single.kind).toBe('LIFT');
    expect(single.operator).toBe('WL');
    // The two escalators ended in the same poll with the same bounds: the folded row keeps them.
    const ended = rows[4]!;
    expect(ended.endedBetween).toEqual([t(1), t(2)]);
    expect(ended.evidence).toBeNull();
    expect(rows[0]!.operator).toBeNull();
    expect(rows.flatMap((r) => r.eventIds)).toEqual(run.events.map((e) => e.id));
    expect(new Set(rows.map((r) => r.key)).size).toBe(rows.length);
  });

  it('gives a line row its facets, evidence and bounds', () => {
    const run = new Run();
    run.wlItems(t(0));
    run.wlItems(t(1), message60());
    run.wlItems(t(2), message60({ end: t0 + 45_000 }));
    run.wlItems(t(3));
    run.wlItems(t(4));
    const rows = feedRows([...run.events].reverse());
    expect(rows.map((r) => r.type)).toEqual(['ENDED', 'UPDATED', 'NEW', 'BASELINE']);
    expect(rows[0]!.evidence).toBe('ABSENT_AFTER_STATED_END');
    expect(rows[0]!.endedBetween).toEqual([t(2), t(3)]);
    expect(rows[1]!.facets).toEqual(['EXPECTED_END']);
    expect(rows[2]!.lines).toEqual(['60']);
    expect(rows[2]!.severity).toBe('INFO');
    expect(rows[2]!.catchUp).toBe(false);
    expect(rows[2]!.seenBetween).toBeNull();
    expect(rows[2]!.incidentId).toMatch(/^wl:lang:I20261212-0042@/);
    expect(rows[2]!.operator).toBe('WL');
  });

  it('gives catch-up rows the two polls between which it happened', () => {
    const run = new Run();
    run.wlItems(t(0), Wl.device('ftazS_3', 'Volkstheater', 'Störung bekannt.'));
    const later = t(0) + 4 * HOUR;
    run.wlItems(later, Wl.message('I20261212-0042', '60', 'Rettungseinsatz', 'Linie 60: Unregelmäßige Intervalle.', later - 5 * MIN, { lineId: 160 }));
    run.wlItems(later + 30_000);
    const rows = feedRows(run.events);
    const added = rows.filter((r) => r.type === 'NEW');
    expect(added).toHaveLength(1);
    expect(added[0]!.catchUp).toBe(true);
    expect(added[0]!.seenBetween).toEqual([t(0), later]);
    const ended = rows.filter((r) => r.type === 'ENDED' && r.kind === 'LIFT');
    expect(ended).toHaveLength(1);
    expect(ended[0]!.catchUp).toBe(true);
    expect(ended[0]!.endedBetween).toEqual([t(0), later]);
  });

  it('filter presets on a run with both sources', () => {
    const run = new Run();
    run.wlItems(t(0));
    run.him(t(0), []);
    run.wlItems(
      t(1),
      message60(),
      Wl.display(1974, 466, 'Bauarbeiten\nBusse halten Salvatorianerplatz', t0 - HOUR, t0 + 5 * HOUR, '66A'),
      Wl.device('ftazS_1', 'Karlsplatz', 'Störung bekannt.'),
      Wl.device('ftazS_2', 'Karlsplatz', 'Störung bekannt.', { escalator: true }),
    );
    run.him(t(1), [{ number: 9000003, head: 'Bauarbeiten im Westen', text: 'Schienenersatzverkehr.', from: OUTSIDE_A, to: OUTSIDE_B }]);
    const pass = (f: Parameters<typeof feedMatches>[0]): string[] =>
      run.events.filter((e) => feedMatches(f, e)).map((e) => e.kind ?? e.type);
    expect(pass('ALL')).toEqual(['BASELINE', 'BASELINE', 'LINE', 'LIFT']);
    expect(pass('DISRUPTIONS')).toEqual(['LINE']);
    // The planned notice has kind LINE too; the hidden railway works pass no filter.
    expect(pass('PLANNED')).toEqual(['LINE']);
    expect(pass('FACILITIES')).toEqual(['LIFT', 'ESCALATOR']);
    expect(run.events.filter((e) => e.audience === 'HIDDEN')).toHaveLength(1);
  });
});

// ---------- FeedPresetsTest.kt: what each chip shows ----------

let nextId = 1;
function event(type: FeedType, category: Category | null, kind: Kind | null, audience: Audience, source: SourceKey = 'wl',
  over: Partial<FeedEventJson> = {}): FeedEventJson {
  const id = nextId++;
  return {
    id, at: '2026-12-12T22:30:00.000+01:00', pollId: 1, type, source, incidentId: category == null ? null : `i${id}`,
    kind, category, severity: category == null ? null : 'WARNING', audience, catchUp: false, wouldNotify: false,
    notifiedAt: null, title: 't', lines: [], detail: {}, ...over,
  };
}

describe('feedMatches (FeedPresetsTest)', () => {
  it('selects what each chip says; nothing outside Vienna under any chip', () => {
    const disruption = event('NEW', 'DISRUPTION', 'LINE', 'MAIN');
    const planned = event('NEW', 'WORKS', 'LINE', 'QUIET');
    const longRunningEnd = event('ENDED', 'WORKS', 'LINE', 'MAIN');
    const lift = event('NEW', 'FACILITY', 'LIFT', 'QUIET');
    const escalator = event('ENDED', 'FACILITY', 'ESCALATOR', 'QUIET');
    const baseline = event('BASELINE', null, null, 'SYSTEM');
    const down = event('SOURCE_DOWN', null, null, 'SYSTEM', 'oebb');
    const elsewhere = event('NEW', 'DISRUPTION', 'RAIL', 'HIDDEN', 'oebb');
    const all = [disruption, planned, longRunningEnd, lift, escalator, baseline, down, elsewhere];
    const shown = (f: Parameters<typeof feedMatches>[0]) => all.filter((e) => feedMatches(f, e));
    expect(shown('ALL')).toEqual([disruption, longRunningEnd, lift, baseline, down]);
    expect(shown('DISRUPTIONS')).toEqual([disruption]);
    expect(shown('PLANNED')).toEqual([planned, longRunningEnd]);
    expect(shown('FACILITIES')).toEqual([lift, escalator]);
    for (const f of ['ALL', 'DISRUPTIONS', 'PLANNED', 'FACILITIES'] as const) expect(shown(f)).not.toContain(elsewhere);
  });
});

// ---------- two sources: each has its own poll numbers ----------

describe('feedRows with two sources', () => {
  it('never folds facility events of two sources that share a poll id', () => {
    const wl = new Run();
    const oebb = new Run();
    wl.wlItems(t(0));
    oebb.him(t(0), []);
    wl.wlItems(t(1), Wl.device('ftazS_7', 'Volkstheater', 'Störung bekannt.', { line: 'U2' }));
    oebb.him(t(1), [{ number: 9000004, head: 'Aufzug außer Betrieb', text: 'Der Aufzug zu Bahnsteig 2 ist gestört.', comp: 'VL KI HIM ADHOC', from: INSIDE_B }]);
    const a = wl.events.filter((e) => e.type === 'NEW');
    const b = oebb.events.filter((e) => e.type === 'NEW');
    expect(a).toHaveLength(1);
    expect(b).toHaveLength(1);
    expect(a[0]!.category).toBe('FACILITY');
    expect(b[0]!.category).toBe('FACILITY');
    expect(a[0]!.pollId).toBe(b[0]!.pollId);
    expect(a[0]!.id).toBe(b[0]!.id);
    // The radar's order: at descending, Wiener Linien before ÖBB, id descending.
    const rows = feedRows([a[0]!, b[0]!]);
    expect(rows.map((r) => [r.source, r.count, r.operator, r.title != null])).toEqual([['wl', 1, 'WL', true], ['oebb', 1, 'OEBB', true]]);
    expect(rows.map((r) => r.key)).toEqual([`wl:${a[0]!.id}`, `oebb:${b[0]!.id}`]);
  });

  it('takes the gap of a catch-up poll only from its own source', () => {
    const when = '2026-12-12T21:23:18.484+01:00';
    const missed = event('MISSED', 'DISRUPTION', 'LINE', 'QUIET', 'wl', { at: when, pollId: 2, catchUp: true, detail: { statedEnd: null } });
    const fresh = event('NEW', 'DISRUPTION', 'RAIL', 'MAIN', 'oebb', { at: when, pollId: 2, catchUp: true, detail: { lagMs: null, pollGapMs: 3 * HOUR } });
    const rows = feedRows([missed, fresh]);
    expect(rows.find((r) => r.source === 'wl')!.seenBetween).toBeNull();
    expect(rows.find((r) => r.source === 'oebb')!.seenBetween).toEqual([Date.parse(when) - 3 * HOUR, Date.parse(when)]);
    // With one source the gap of the poll applies to every appeared row of it, as in the app.
    const wlNew = event('NEW', 'DISRUPTION', 'LINE', 'MAIN', 'wl', { at: when, pollId: 2, catchUp: true, detail: { pollGapMs: HOUR } });
    const one = feedRows([wlNew, missed]);
    expect(one.map((r) => r.seenBetween)).toEqual([[Date.parse(when) - HOUR, Date.parse(when)], [Date.parse(when) - HOUR, Date.parse(when)]]);
  });

  it('keeps "ended between" of a folded row only when all its events agree', () => {
    const bounds = (a: string, b: string) => ({ evidence: 'ABSENT_2' as const, endedBetween: [a, b] as [string, string] });
    const x = event('ENDED', 'FACILITY', 'LIFT', 'QUIET', 'wl', { detail: bounds('2026-12-12T22:04:31.353+01:00', '2026-12-12T22:05:01.365+01:00') });
    const y = event('ENDED', 'FACILITY', 'LIFT', 'QUIET', 'wl', { detail: bounds('2026-12-12T22:04:31.353+01:00', '2026-12-12T22:05:01.365+01:00') });
    const z = event('ENDED', 'FACILITY', 'ESCALATOR', 'QUIET', 'wl', { detail: bounds('2026-12-12T21:04:31.353+01:00', '2026-12-12T22:05:01.365+01:00') });
    const agree = feedRows([x, y]);
    expect(agree).toHaveLength(1);
    expect(agree[0]!.endedBetween).toEqual([Date.parse('2026-12-12T22:04:31.353+01:00'), Date.parse('2026-12-12T22:05:01.365+01:00')]);
    expect(agree[0]!.kind).toBe('LIFT');
    const differ = feedRows([x, y, z]);
    expect(differ).toHaveLength(1);
    expect(differ[0]!.endedBetween).toBeNull();
    expect(differ[0]!.kind).toBeNull();
    expect(differ[0]!.severity).toBe('WARNING');
  });

  it('carries the count of a Wiener Linien first check', () => {
    const baseline = event('BASELINE', null, null, 'SYSTEM', 'wl', { title: null, detail: { incidents: 54, rawItems: 64 } });
    expect(feedRows([baseline])[0]!.baselineCount).toBe(54);
    expect(feedRows([event('NEW', 'DISRUPTION', 'LINE', 'MAIN')])[0]!.baselineCount).toBeNull();
  });
});
