// The window roll and the size cap (tools/snapshot/log.mjs rollWindow, website.md 1.4): a daily rebase at the first
// OK poll at or after 03:00 Vienna time 24 hours back, including the two switch days of 2027, and the 12-hour steps
// of the size cap.
import { describe, expect, it } from 'vitest';
import { canon, sha } from '../../../tools/golden/engine.mjs';
import { iso } from '../../../tools/golden/model-json.mjs';
import {
  emptyLog, foldInputs, JOB_POLICY, JOB_ROLL, LOCAL_POLICY, LOCAL_ROLL, recordPoll, rollWindow, serializeLog, validateLog,
  windowCut,
} from '../../../tools/snapshot/log.mjs';

const HOUR = 3_600_000;
const t = (s: string) => Date.parse(s);
type Log = ReturnType<typeof emptyLog>;

function item(rawId: string, text: string, pad = 0) {
  const raw = { name: rawId, title: text, description: 'x'.repeat(pad) };
  return { source: 'wl' as const, rawId, category: 'stoerunglang', hash: sha(canon(raw)).slice(0, 16), raw };
}
const ok = (at: number, items: ReturnType<typeof item>[]) =>
  ({ at, outcome: 'OK', why: '', items, capped: false, http: 200, bytes: 100, ms: 100, anomalies: [] });
const fail = (at: number) => ({ at, outcome: 'REFUSED', why: 'mc_316', items: null, capped: false, http: 200, bytes: 88, ms: 90, anomalies: [] });
const rec = (log: Log, d: unknown, policy = JOB_POLICY) => recordPoll(log, d as never, policy).log;
const valid = (log: Log) => { const v = validateLog(JSON.parse(serializeLog(log))); return v.ok ? 'valid' : v.why; };

describe('windowCut: the latest 03:00 Vienna time not later than now minus keepMs', () => {
  it('on an ordinary day', () => {
    expect(iso(windowCut(t('2026-12-13T17:05:00+01:00'), JOB_ROLL))).toBe('2026-12-12T03:00:00.000+01:00');
    expect(iso(windowCut(t('2026-12-13T03:00:00+01:00'), JOB_ROLL))).toBe('2026-12-12T03:00:00.000+01:00');
    expect(iso(windowCut(t('2026-12-13T02:59:59.999+01:00'), JOB_ROLL))).toBe('2026-12-11T03:00:00.000+01:00');
    expect(iso(windowCut(t('2026-12-20T10:00:00+01:00'), LOCAL_ROLL))).toBe('2026-12-13T03:00:00.000+01:00');
  });

  it('on 2027-03-28, when 02:00 becomes 03:00', () => {
    expect(iso(windowCut(t('2027-03-29T03:30:00+02:00'), JOB_ROLL))).toBe('2027-03-28T03:00:00.000+02:00');
    expect(iso(windowCut(t('2027-03-29T03:00:00+02:00'), JOB_ROLL))).toBe('2027-03-28T03:00:00.000+02:00');
    expect(iso(windowCut(t('2027-03-29T02:59:59.999+02:00'), JOB_ROLL))).toBe('2027-03-27T03:00:00.000+01:00');
    expect(windowCut(t('2027-03-29T03:00:00+02:00'), JOB_ROLL)).toBe(Date.UTC(2027, 2, 28, 1));
  });

  it('on 2027-10-31, when 03:00 becomes 02:00 again: 03:00 exists once', () => {
    expect(iso(windowCut(t('2027-11-01T03:00:00+01:00'), JOB_ROLL))).toBe('2027-10-31T03:00:00.000+01:00');
    expect(windowCut(t('2027-11-01T03:00:00+01:00'), JOB_ROLL)).toBe(Date.UTC(2027, 9, 31, 2));
    // both 02:30 of that night are before it
    expect(iso(windowCut(t('2027-10-31T02:30:00+01:00') + 24 * HOUR, JOB_ROLL))).toBe('2027-10-30T03:00:00.000+02:00');
    expect(iso(windowCut(t('2027-10-31T02:30:00+02:00') + 25 * HOUR, JOB_ROLL))).toBe('2027-10-30T03:00:00.000+02:00');
  });
});

describe('rollWindow', () => {
  const A = item('I1', 'U6: Verspätungen'), A2 = item('I1', 'U6: Verspätungen, Weichenstörung'), B = item('R2', '13A: Umleitung'), C = item('L3', 'Aufzug');
  const log = (() => {
    let l = emptyLog('wl', 'wl.trafficInfoList');
    l = rec(l, ok(t('2026-12-12T03:05:00+01:00'), [A, B]));
    l = rec(l, ok(t('2026-12-12T12:00:00+01:00'), [A2, B]));
    l = rec(l, fail(t('2026-12-13T02:58:00+01:00')));
    l = rec(l, ok(t('2026-12-13T03:04:00+01:00'), [A2, C]));
    l = rec(l, ok(t('2026-12-13T03:14:00+01:00'), [A2, C])); // confirms B gone
    l = rec(l, ok(t('2026-12-13T17:00:00+01:00'), [A2]));
    return l;
  })();

  it('keeps the window while its oldest poll is not before the cut', () => {
    const r = rollWindow(log, t('2026-12-14T02:59:00+01:00'), JOB_ROLL);
    expect(r.rolled).toBe(false);
    expect(r.log).toBe(log);
    expect(iso(r.from)).toBe('2026-12-12T03:05:00.000+01:00');
  });

  it('rebases at the first OK poll at or after the cut: full item map, older polls and payloads gone', () => {
    const r = rollWindow(log, t('2026-12-14T03:01:00+01:00'), JOB_ROLL);
    expect(r.rolled).toBe(true);
    expect(iso(r.from)).toBe('2026-12-13T03:04:00.000+01:00');
    expect(r.log.polls.map((p) => [p.at.slice(5, 16), p.reason])).toEqual([['12-13T03:04', 'base'], ['12-13T03:14', 'confirm'], ['12-13T17:00', 'change']]);
    expect(r.log.polls[0]).toMatchObject({ set: [[C.rawId, C.hash], [A2.rawId, A2.hash]].sort(), gone: [], n: 2 });
    expect(Object.keys(r.log.payloads)).toEqual(r.log.polls[0].set.map(([, h]) => h));
    expect(valid(r.log)).toBe('valid');
    // the rolled log folds to exactly what the full log gives from that poll on
    expect(foldInputs(r.log)).toEqual(foldInputs(log).filter((p) => p.at >= r.from!));
    // rolling again changes nothing
    const again = rollWindow(r.log, t('2026-12-14T03:01:00+01:00'), JOB_ROLL);
    expect([again.rolled, serializeLog(again.log)]).toEqual([false, serializeLog(r.log)]);
    // the input is not touched
    expect(log.polls.length).toBe(6);
  });

  it('keeps the log when no OK poll is at or after the cut (a dead job keeps its last picture)', () => {
    let l = rec(emptyLog('wl', 'wl.trafficInfoList'), ok(t('2026-12-12T10:00:00+01:00'), [A]));
    l = rec(l, fail(t('2026-12-13T09:00:00+01:00')));
    const r = rollWindow(l, t('2026-12-14T10:00:00+01:00'), JOB_ROLL);
    expect([r.rolled, r.log.polls.length]).toEqual([false, 2]);
  });

  it('a log of failures only keeps the failures since the cut', () => {
    let l = rec(emptyLog('wl', 'wl.trafficInfoList'), fail(t('2026-12-12T10:00:00+01:00')));
    l = rec(l, fail(t('2026-12-13T09:00:00+01:00')));
    const r = rollWindow(l, t('2026-12-14T10:00:00+01:00'), JOB_ROLL);
    expect(r.rolled).toBe(true);
    expect(r.log.polls.map((p) => p.at)).toEqual(['2026-12-13T09:00:00.000+01:00']);
    expect(valid(r.log)).toBe('valid');
    expect(rollWindow(emptyLog('wl', 'wl.trafficInfoList'), t('2026-12-14T10:00:00+01:00'), JOB_ROLL)).toMatchObject({ rolled: false, from: null });
  });

  it('cuts at 03:00 on the spring switch day', () => {
    let l = emptyLog('wl', 'wl.trafficInfoList');
    for (const [at, items] of [['2027-03-28T01:30:00+01:00', [A]], ['2027-03-28T03:00:00+02:00', [A, B]], ['2027-03-28T04:00:00+02:00', [B]]] as const) {
      l = rec(l, ok(t(at), [...items]), LOCAL_POLICY);
    }
    const r = rollWindow(l, t('2027-03-29T03:30:00+02:00'), JOB_ROLL);
    expect(r.rolled).toBe(true);
    expect(iso(r.from)).toBe('2027-03-28T03:00:00.000+02:00');
    expect(valid(r.log)).toBe('valid');
  });

  it('cuts at the one 03:00 on the autumn switch day, after both 02:30', () => {
    let l = emptyLog('wl', 'wl.trafficInfoList');
    for (const [at, items] of [['2027-10-31T02:30:00+02:00', [A]], ['2027-10-31T02:30:00+01:00', [A, B]], ['2027-10-31T03:00:00+01:00', [B]], ['2027-10-31T04:00:00+01:00', [C]]] as const) {
      l = rec(l, ok(t(at), [...items]), LOCAL_POLICY);
    }
    expect(l.polls.map((p) => p.at.slice(11))).toEqual(['02:30:00.000+02:00', '02:30:00.000+01:00', '03:00:00.000+01:00', '04:00:00.000+01:00']);
    const r = rollWindow(l, t('2027-11-01T03:00:00+01:00'), JOB_ROLL);
    expect(iso(r.from)).toBe('2027-10-31T03:00:00.000+01:00');
    expect(r.log.polls[0]).toMatchObject({ reason: 'base', set: [[B.rawId, B.hash]] });
  });

  it('moves the base once a day, at the poll of 03:00, so the window covers 24 to 48 hours', () => {
    let l = emptyLog('wl', 'wl.trafficInfoList');
    const start = t('2026-12-12T00:00:00+01:00');
    const rolledAt: string[] = [];
    const spans: number[] = [];
    for (let k = 0; k < 72 * 12; k++) {
      const now = start + k * 5 * 60_000;
      l = rec(l, ok(now, [k % 2 ? A : A2, B]));
      const r = rollWindow(l, now, JOB_ROLL);
      if (r.rolled) rolledAt.push(iso(now)!.slice(5, 16));
      l = r.log;
      if (rolledAt.length) spans.push(now - r.from!);
    }
    expect(rolledAt).toEqual(['12-13T03:00', '12-14T03:00']);
    expect(Math.min(...spans)).toBe(24 * HOUR);
    expect(Math.max(...spans)).toBeLessThan(48 * HOUR);
    expect(valid(l)).toBe('valid');
  });
});

describe('the size cap', () => {
  // hourly polls from 2026-12-13 03:10 to 2026-12-14 09:10, each delivering a new 10 000-character text
  const opts = (maxBytes: number) => ({ keepMs: 24 * HOUR, boundaryHour: 3, maxBytes });
  const now = t('2026-12-14T10:00:00+01:00'); // cut: 2026-12-13 03:00
  const big = (() => {
    let l = emptyLog('wl', 'wl.trafficInfoList');
    for (let k = 0; k <= 30; k++) l = rec(l, ok(t('2026-12-13T03:10:00+01:00') + k * HOUR, [item('I1', 'Text ' + k, 10_000)]));
    return rec(l, fail(t('2026-12-14T09:40:00+01:00')));
  })();
  const bytes = (l: Log) => Buffer.byteLength(serializeLog(l), 'utf8');

  it('leaves a log under the cap alone', () => {
    expect(bytes(big)).toBeGreaterThan(300_000);
    expect(rollWindow(big, now, opts(400_000)).rolled).toBe(false);
  });

  it('rebases at the first OK poll at or after cut + 12 h when that is enough', () => {
    const r = rollWindow(big, now, opts(200_000));
    expect(r.rolled).toBe(true);
    expect(iso(r.from)).toBe('2026-12-13T15:10:00.000+01:00');
    expect(bytes(r.log)).toBeLessThanOrEqual(200_000);
    expect(valid(r.log)).toBe('valid');
  });

  it('steps on by 12 hours until it fits', () => {
    const r = rollWindow(big, now, opts(100_000));
    expect(iso(r.from)).toBe('2026-12-14T03:10:00.000+01:00');
    expect(bytes(r.log)).toBeLessThanOrEqual(100_000);
    expect(r.log.polls.at(-1)!.outcome).toBe('REFUSED');
  });

  it('stops at the last OK poll, even when that is still too big', () => {
    const r = rollWindow(big, now, opts(5_000));
    expect(iso(r.from)).toBe('2026-12-14T09:10:00.000+01:00');
    expect(r.log.polls.map((p) => p.reason)).toEqual(['base', 'failure']);
    expect(bytes(r.log)).toBeGreaterThan(5_000);
    expect(valid(r.log)).toBe('valid');
  });
});
