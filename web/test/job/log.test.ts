// The delivery log (tools/snapshot/log.mjs, website.md 1.2 and 1.3): recordPoll row by row, what counts as a change,
// the fixed serialization, validation and the fold input.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { canon, readWl, sha } from '../../../tools/golden/engine.mjs';
import {
  emptyLog, foldInputs, JOB_POLICY, JOB_ROLL, lastRecorded, LOCAL_POLICY, LOCAL_ROLL, LOG_SCHEMA, parseLog, recordPoll,
  serializeLog, validateLog,
} from '../../../tools/snapshot/log.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PHONE = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const MIN = 60_000;
const T0 = Date.parse('2026-12-13T17:00:00.000+01:00');
type Log = ReturnType<typeof emptyLog>;

function item(rawId: string, text: string, category = 'stoerunglang') {
  const raw = { name: rawId, title: text, description: text + ' (Beschreibung)', relatedLines: ['13A'] };
  return { source: 'wl' as const, rawId, category, hash: sha(canon(raw)).slice(0, 16), raw };
}
const ok = (at: number, items: ReturnType<typeof item>[], extra: Record<string, unknown> = {}) =>
  ({ at, outcome: 'OK' as const, why: '', items, capped: false, http: 200, bytes: 1234, ms: 210, anomalies: [], ...extra });
const fail = (at: number, outcome: 'REFUSED' | 'NO_ANSWER', why: string) =>
  ({ at, outcome, why, items: null, capped: false, http: outcome === 'REFUSED' ? 200 : null, bytes: null, ms: 150, anomalies: [] });

const A = item('I20261213-0001', 'U6: Verspätungen');
const A2 = item('I20261213-0001', 'U6: Verspätungen wegen einer Weichenstörung');
const B = item('R2160-131', '13A: Umleitung');
const C = item('L8201', 'Aufzug außer Betrieb', 'aufzugsinfo');

function record(log: Log, d: unknown, policy = JOB_POLICY) {
  const before = serializeLog(log);
  const r = recordPoll(log, d as never, policy);
  expect(serializeLog(log)).toBe(before); // never mutates its input
  return r;
}

describe('emptyLog and lastRecorded', () => {
  it('a Wiener Linien log carries the attribution and the licence, an ÖBB log none', () => {
    expect(emptyLog('wl', 'wl.trafficInfoList')).toEqual({
      schema: 1, source: 'wl', feed: 'wl.trafficInfoList', attribution: 'Datenquelle: Stadt Wien – data.wien.gv.at', license: 'CC BY 4.0',
      writtenAt: null, job: null, polls: [], payloads: {},
    });
    const o = emptyLog('oebb', 'oebb.HimSearch');
    expect([o.attribution, o.license, o.job]).toEqual([null, null, null]);
    expect(lastRecorded(o)).toBe(null);
    expect(LOG_SCHEMA).toBe(1);
  });

  it('the policies and windows of the design', () => {
    expect(JOB_POLICY).toEqual({ recordAll: false, heartbeatMs: 600_000 });
    expect(LOCAL_POLICY).toEqual({ recordAll: true, heartbeatMs: 0 });
    expect(JOB_ROLL).toEqual({ keepMs: 86_400_000, boundaryHour: 3, maxBytes: 1_500_000 });
    expect(LOCAL_ROLL).toEqual({ keepMs: 604_800_000, boundaryHour: 3, maxBytes: 1_000_000 });
  });
});

describe('recordPoll, row by row (the first matching row wins)', () => {
  it('1 base: the first OK poll lists the full item map, sorted by raw id', () => {
    const r = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [B, C, A]));
    expect([r.recorded, r.reason, r.appeared, r.changed, r.gone]).toEqual([true, 'base', 3, 0, 0]);
    const p = r.log.polls[0];
    expect(p).toEqual({
      at: '2026-12-13T17:00:00.000+01:00', outcome: 'OK', why: '', reason: 'base', n: 3, capped: false,
      set: [[A.rawId, A.hash], [C.rawId, C.hash], [B.rawId, B.hash]], gone: [], http: 200, bytes: 1234, ms: 210, anomalies: [],
    });
    expect(Object.keys(r.log.payloads)).toEqual([A.hash, C.hash, B.hash]);
    expect(r.log.payloads[C.hash]).toEqual({ c: 'aufzugsinfo', raw: C.raw });
    expect(lastRecorded(r.log)).toBe(p);
  });

  it('2 failure: always recorded, without items; failures before any base are kept', () => {
    let log = emptyLog('wl', 'wl.trafficInfoList');
    let r = record(log, fail(T0, 'REFUSED', 'mc_316'));
    expect([r.recorded, r.reason]).toEqual([true, 'failure']);
    expect(r.log.polls[0]).toMatchObject({ outcome: 'REFUSED', why: 'mc_316', reason: 'failure', n: null, set: [], gone: [], http: 200 });
    log = r.log;
    r = record(log, fail(T0 + MIN, 'NO_ANSWER', 'timeout'));
    expect(r.reason).toBe('failure');
    log = r.log;
    r = record(log, ok(T0 + 2 * MIN, [A]));
    expect(r.reason).toBe('base'); // the first OK poll, after the failures
    expect(r.log.polls.map((p) => p.reason)).toEqual(['failure', 'failure', 'base']);
    r = record(r.log, fail(T0 + 3 * MIN, 'REFUSED', 'http_503'));
    expect(r.reason).toBe('failure');
  });

  it('3 change: appeared, changed and gone, each list sorted by raw id', () => {
    const base = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A, B])).log;
    const r = record(base, ok(T0 + 5 * MIN, [C, A2]));
    expect([r.reason, r.appeared, r.changed, r.gone]).toEqual(['change', 1, 1, 1]);
    const p = r.log.polls[1];
    expect(p.set).toEqual([[A2.rawId, A2.hash], [C.rawId, C.hash]]);
    expect(p.gone).toEqual([B.rawId]);
    expect(p.n).toBe(2);
    expect(Object.keys(r.log.payloads)).toEqual([A.hash, B.hash, A2.hash, C.hash]);
  });

  it('a change beats a failure before it and a heartbeat after it', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A])).log;
    log = record(log, fail(T0 + 5 * MIN, 'NO_ANSWER', 'ECONNRESET')).log;
    const r = record(log, ok(T0 + 30 * MIN, [A, B]));
    expect(r.reason).toBe('change');
  });

  it('4 confirm: unchanged after a poll with gone rows', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A, B])).log;
    log = record(log, ok(T0 + 5 * MIN, [A])).log;
    const r = record(log, ok(T0 + 10 * MIN, [A]));
    expect([r.recorded, r.reason, r.appeared, r.changed, r.gone]).toEqual([true, 'confirm', 0, 0, 0]);
    expect(r.log.polls[2]).toMatchObject({ set: [], gone: [], n: 1 });
    // only once: the next unchanged poll is not recorded
    const again = record(r.log, ok(T0 + 15 * MIN, [A]));
    expect([again.recorded, again.reason]).toEqual([false, 'unchanged']);
    expect(again.log).toBe(r.log);
  });

  it('4 confirm also after a poll that changed an item (its old part is absent once)', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A, B])).log;
    log = record(log, ok(T0 + 5 * MIN, [A2, B])).log;
    expect(record(log, ok(T0 + 10 * MIN, [A2, B])).reason).toBe('confirm');
    // an appeared item alone does not ask for a confirmation
    let log2 = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A])).log;
    log2 = record(log2, ok(T0 + 5 * MIN, [A, B])).log;
    expect(record(log2, ok(T0 + 10 * MIN, [A, B])).recorded).toBe(false);
  });

  it('5 recovery: unchanged after a failure, also when the poll before the failure had gone rows', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A, B])).log;
    log = record(log, ok(T0 + 5 * MIN, [A])).log;
    log = record(log, fail(T0 + 10 * MIN, 'REFUSED', 'mc_316')).log;
    const r = record(log, ok(T0 + 15 * MIN, [A]));
    expect(r.reason).toBe('recovery');
  });

  it('6 heartbeat: unchanged and the newest recorded poll is 10 minutes old or older', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A])).log;
    const early = record(log, ok(T0 + 10 * MIN - 1, [A]));
    expect([early.recorded, early.reason]).toEqual([false, 'unchanged']);
    const r = record(log, ok(T0 + 10 * MIN, [A]));
    expect(r.reason).toBe('heartbeat');
    log = r.log;
    // the heartbeat counts from the newest recorded poll, not from the newest change
    expect(record(log, ok(T0 + 15 * MIN, [A])).recorded).toBe(false);
    expect(record(log, ok(T0 + 20 * MIN, [A])).reason).toBe('heartbeat');
  });

  it('LOCAL_POLICY records every delivery, with reason "all" when no other row applies, and never a heartbeat', () => {
    let log = record(emptyLog('oebb', 'oebb.HimSearch'), ok(T0, [A]), LOCAL_POLICY).log;
    const r = record(log, ok(T0 + 60 * MIN, [A]), LOCAL_POLICY);
    expect(r.reason).toBe('all');
    log = record(r.log, ok(T0 + 61 * MIN, [A, B]), LOCAL_POLICY).log;
    expect(log.polls.at(-1)!.reason).toBe('change');
  });

  it('carries capped, the anomalies and the transport numbers', () => {
    const r = record(emptyLog('oebb', 'oebb.HimSearch'), ok(T0, [A], { capped: true, anomalies: ['duplicate_hid'], http: 200, bytes: 99, ms: 12 }), LOCAL_POLICY);
    expect(r.log.polls[0]).toMatchObject({ capped: true, anomalies: ['duplicate_hid'], http: 200, bytes: 99, ms: 12 });
    // a failure is never capped
    const f = record(r.log, { ...fail(T0 + MIN, 'REFUSED', 'err_PARSE'), capped: true }, LOCAL_POLICY);
    expect(f.log.polls[1].capped).toBe(false);
  });

  it('refuses a time that is not after the newest recorded poll, and a raw id delivered twice', () => {
    const log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A])).log;
    expect(() => recordPoll(log, ok(T0, [A]) as never, JOB_POLICY)).toThrow(RangeError);
    expect(() => recordPoll(log, ok(T0 - 1, [A]) as never, JOB_POLICY)).toThrow(RangeError);
    expect(() => recordPoll(log, ok(T0 + MIN, [A, A2]) as never, JOB_POLICY)).toThrow(/twice/);
    expect(() => recordPoll(log, { ...ok(T0 + MIN, [A]), at: T0 + 0.5 } as never, JOB_POLICY)).toThrow(TypeError);
  });

  it('keeps one payload per hash, in order of first reference', () => {
    let log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [A, B])).log;
    log = record(log, ok(T0 + 5 * MIN, [A2, B])).log;
    log = record(log, ok(T0 + 10 * MIN, [A, B])).log; // back to the first text: its payload is still there
    expect(Object.keys(log.payloads)).toEqual([A.hash, B.hash, A2.hash]);
    expect(log.polls[2].set).toEqual([[A.rawId, A.hash]]);
  });
});

describe('what counts as a change', () => {
  const body = (f: string) => fs.readFileSync(path.join(PHONE, f), 'utf8');

  it('neither the item order nor message.serverTime: the recordings of 22:11:19 and 22:13:49', () => {
    const a = readWl(body('20261212T221119-853-gone.json'));
    const b = readWl(body('20261212T221349-623-gone.json'));
    if (a.outcome !== 'OK' || b.outcome !== 'OK') throw new Error('recorded answer not OK');
    expect(a.items.map((i) => i.rawId)).not.toEqual(b.items.map((i) => i.rawId)); // another order …
    const log = record(emptyLog('wl', 'wl.trafficInfoList'), ok(Date.parse('2026-12-12T22:11:19+01:00'), a.items as never)).log;
    const r = record(log, ok(Date.parse('2026-12-12T22:13:49+01:00'), b.items as never));
    expect([r.recorded, r.reason]).toEqual([false, 'unchanged']); // … and nothing changed
  });

  it('a body with a new serverTime and reversed items gives the same hashes', () => {
    const text = body('20261212T213500-590-change.json');
    const j = JSON.parse(text);
    j.message.serverTime = '2026-12-12T23:59:59.000+0100';
    j.data.trafficInfos.reverse();
    const a = readWl(text), b = readWl(JSON.stringify(j));
    if (a.outcome !== 'OK' || b.outcome !== 'OK') throw new Error('not OK');
    const hashes = (r: typeof a) => (r.outcome === 'OK' ? r.items.map((i) => `${i.rawId} ${i.hash}`).sort() : []);
    expect(hashes(b)).toEqual(hashes(a));
  });
});

describe('serializeLog', () => {
  const log = (() => {
    let l = record(emptyLog('wl', 'wl.trafficInfoList'), fail(T0 - 10 * MIN, 'REFUSED', 'mc_316')).log;
    l = record(l, ok(T0, [A, B])).log;
    l = record(l, ok(T0 + 5 * MIN, [A2])).log;
    return l;
  })();

  it('writes the fixed layout: header line, one poll per line, one payload per line, LF only', () => {
    const job = { version: '1.0.0', userAgent: 'OeffiSpotti/1.0.0 (+https://github.com/Memes4Phil/oeffi-spotti)', cron: '3-58/5 * * * *', heartbeatMs: 600000, repoSizeKb: 5120, error: null };
    const text = serializeLog({ ...log, writtenAt: '2026-12-13T17:05:21.402+01:00', job });
    const lines = text.split('\n');
    expect(lines[0]).toBe('{"schema":1,"source":"wl","feed":"wl.trafficInfoList","attribution":"Datenquelle: Stadt Wien – data.wien.gv.at","license":"CC BY 4.0",'
      + '"writtenAt":"2026-12-13T17:05:21.402+01:00","job":{"version":"1.0.0","userAgent":"OeffiSpotti/1.0.0 (+https://github.com/Memes4Phil/oeffi-spotti)",'
      + '"cron":"3-58/5 * * * *","heartbeatMs":600000,"repoSizeKb":5120,"error":null},');
    expect(lines[1]).toBe('"polls":[');
    expect(lines[2]).toBe('{"at":"2026-12-13T16:50:00.000+01:00","outcome":"REFUSED","why":"mc_316","reason":"failure","n":null,"capped":false,"set":[],"gone":[],"http":200,"bytes":null,"ms":150,"anomalies":[]},');
    expect(lines[3].startsWith('{"at":"2026-12-13T17:00:00.000+01:00","outcome":"OK","why":"","reason":"base","n":2,')).toBe(true);
    expect(lines[4]).toBe(`{"at":"2026-12-13T17:05:00.000+01:00","outcome":"OK","why":"","reason":"change","n":1,"capped":false,"set":[["${A2.rawId}","${A2.hash}"]],"gone":["${B.rawId}"],"http":200,"bytes":1234,"ms":210,"anomalies":[]}`);
    expect(lines[5]).toBe('],');
    expect(lines[6]).toBe('"payloads":{');
    expect(lines[7]).toBe(`"${A.hash}":${JSON.stringify({ c: 'stoerunglang', raw: A.raw })},`);
    expect(lines[9]).toBe(`"${A2.hash}":${JSON.stringify({ c: 'stoerunglang', raw: A2.raw })}`);
    expect(lines.slice(10)).toEqual(['}}', '']);
    expect(text.includes('\r')).toBe(false);
  });

  it('an empty log', () => {
    expect(serializeLog(emptyLog('oebb', 'oebb.HimSearch'))).toBe(
      '{"schema":1,"source":"oebb","feed":"oebb.HimSearch","attribution":null,"license":null,"writtenAt":null,"job":null,\n"polls":[\n],\n"payloads":{\n}}\n');
  });

  it('serializeLog(parse(x)) === x, and the text is valid JSON of the same log', () => {
    for (const l of [log, emptyLog('wl', 'wl.trafficInfoList'), { ...log, job: { version: 'x', userAgent: 'y', cron: 'z', heartbeatMs: 0, repoSizeKb: null, error: { token: 'job_error:record', at: '2026-12-13T17:30:00.000+01:00' } } }]) {
      const x = serializeLog(l as Log);
      const p = parseLog(x);
      expect(p.ok ? 'ok' : p.why).toBe('ok');
      if (p.ok) expect(serializeLog(p.log)).toBe(x);
      expect(JSON.parse(x)).toEqual(JSON.parse(JSON.stringify(l)));
    }
  });

  it('keeps the key order of the delivered item', () => {
    const odd = { source: 'wl' as const, rawId: 'Z1', category: 'stoerungkurz', hash: '0123456789abcdef', raw: { zeta: 1, alpha: { y: 2, b: 3 }, name: 'Z1' } };
    const l = record(emptyLog('wl', 'wl.trafficInfoList'), ok(T0, [odd as never])).log;
    expect(serializeLog(l)).toContain('"0123456789abcdef":{"c":"stoerungkurz","raw":{"zeta":1,"alpha":{"y":2,"b":3},"name":"Z1"}}');
  });
});

describe('validateLog and parseLog', () => {
  const good = (() => {
    let l = record(emptyLog('wl', 'wl.trafficInfoList'), fail(T0 - 10 * MIN, 'NO_ANSWER', 'timeout')).log;
    l = record(l, ok(T0, [A, B])).log;
    l = record(l, ok(T0 + 5 * MIN, [A2])).log;
    return JSON.parse(serializeLog({ ...l, writtenAt: '2026-12-13T17:05:21.402+01:00', job: { version: '1.0.0', userAgent: 'u', cron: 'c', heartbeatMs: 600000, repoSizeKb: null, error: null } }));
  })();
  const variant = (f: (j: any) => void) => { const j = structuredClone(good); f(j); return validateLog(j); };
  const why = (r: { ok: boolean; why?: string }) => (r.ok ? 'ok' : r.why);

  it('accepts a good log', () => {
    expect(why(validateLog(good))).toBe('ok');
  });

  it('names the schema of another version', () => {
    expect(why(variant((j) => { j.schema = 2; }))).toBe('schema_2');
    expect(why(variant((j) => { j.schema = 0; }))).toBe('schema_0');
    expect(why(variant((j) => { j.schema = '1'; }))).toBe('shape:schema');
  });

  it('rejects bad shapes with the path', () => {
    expect(why(validateLog(null))).toBe('shape:root');
    expect(why(validateLog([good]))).toBe('shape:root');
    expect(why(validateLog('text'))).toBe('shape:root');
    const cases: [string, (j: any) => void][] = [
      ['shape:polls', (j) => { j.polls = {}; }],
      ['shape:payloads', (j) => { j.payloads = []; }],
      ['shape:extra', (j) => { j.extra = 1; }],
      ['shape:license', (j) => { delete j.license; }],
      ['shape:source', (j) => { j.source = 'vor'; }],
      ['shape:feed', (j) => { j.feed = 'oebb.HimSearch'; }],
      ['shape:writtenAt', (j) => { j.writtenAt = '2026-12-13 17:05'; }],
      ['shape:job.heartbeatMs', (j) => { j.job.heartbeatMs = -1; }],
      ['shape:job.error.at', (j) => { j.job.error = { token: 'job_error:x', at: 'yesterday' }; }],
      ['shape:polls[1].at', (j) => { j.polls[1].at = j.polls[0].at; }],
      ['shape:polls[1].at', (j) => { j.polls[1].at = '2026-12-13T17:00:00+01:00'; }],
      ['shape:polls[0].reason', (j) => { j.polls[0].reason = 'base'; }],
      ['shape:polls[0].set', (j) => { j.polls[0].set = [['X', '0123456789abcdef']]; }],
      ['shape:polls[0].n', (j) => { j.polls[0].n = 0; }],
      ['shape:polls[1].reason', (j) => { j.polls[1].reason = 'change'; }],
      ['shape:polls[2].reason', (j) => { j.polls[2].reason = 'base'; }],
      ['shape:polls[1].n', (j) => { j.polls[1].n = 3; }],
      ['shape:polls[1].set[1]', (j) => { j.polls[1].set.reverse(); }],
      ['shape:polls[1].set[0]', (j) => { j.polls[1].set[0][1] = 'ABC'; }],
      ['shape:polls[2].gone[0]', (j) => { j.polls[2].gone = ['nobody']; }],
      ['shape:polls[2].set[0]', (j) => { j.polls[2].set = [[A.rawId, A.hash]]; }],
      ['shape:polls[2].outcome', (j) => { j.polls[2].outcome = 'PARTIAL'; }],
      ['shape:polls[2].anomalies', (j) => { j.polls[2].anomalies = [1]; }],
      ['shape:polls[2].http', (j) => { j.polls[2].http = '200'; }],
      ['shape:polls[2].capped', (j) => { j.polls[2].capped = null; }],
      [`shape:payloads.${A2.hash}`, (j) => { delete j.payloads[A2.hash]; }],
      ['shape:payloads.ffffffffffffffff', (j) => { j.payloads.ffffffffffffffff = { c: 'x', raw: {} }; }],
      [`shape:payloads.${A.hash}.raw`, (j) => { j.payloads[A.hash].raw = 'text'; }],
    ];
    for (const [want, f] of cases) expect(why(variant(f)), want).toBe(want);
  });

  it('parseLog adds non_json', () => {
    expect(why(parseLog('{'))).toBe('non_json');
    expect(why(parseLog('<!DOCTYPE html>'))).toBe('non_json');
    expect(why(parseLog('null'))).toBe('shape:root');
    expect(why(parseLog(JSON.stringify({ schema: 7 })))).toBe('schema_7');
  });
});

describe('foldInputs', () => {
  const l = (() => {
    let x = record(emptyLog('wl', 'wl.trafficInfoList'), fail(T0 - 10 * MIN, 'REFUSED', 'mc_316')).log;
    x = record(x, ok(T0, [B, A], { anomalies: ['duplicate_name'] })).log;
    x = record(x, ok(T0 + 5 * MIN, [A2, C], { capped: true })).log;
    x = record(x, fail(T0 + 10 * MIN, 'NO_ANSWER', 'timeout')).log;
    return x;
  })();

  it('gives the full delivered item list of every OK poll in raw-id order, and failures with their token', () => {
    const f = foldInputs(l);
    expect(f.map((p) => [p.at - T0, p.outcome])).toEqual([[-10 * MIN, 'REFUSED'], [0, 'OK'], [5 * MIN, 'OK'], [10 * MIN, 'NO_ANSWER']]);
    expect(f[0]).toEqual({ source: 'wl', at: T0 - 10 * MIN, outcome: 'REFUSED', why: 'mc_316' });
    expect(f[1]).toEqual({ source: 'wl', at: T0, outcome: 'OK', items: [A, B], anomalies: ['duplicate_name'], capped: false });
    expect(f[2]).toMatchObject({ outcome: 'OK', items: [A2, C], capped: true });
    expect(f[3]).toEqual({ source: 'wl', at: T0 + 10 * MIN, outcome: 'NO_ANSWER', why: 'timeout' });
  });

  it('only the polls after a time, with item lists still counted from the base', () => {
    expect(foldInputs(l, T0 + 5 * MIN).map((p) => p.at)).toEqual([T0 + 10 * MIN]);
    const after = foldInputs(l, T0);
    expect(after.map((p) => p.at)).toEqual([T0 + 5 * MIN, T0 + 10 * MIN]);
    expect(after[0]).toMatchObject({ items: [A2, C] });
    expect(foldInputs(l, T0 - 20 * MIN)).toEqual(foldInputs(l));
  });
});
