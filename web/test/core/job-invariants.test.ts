// What the job's recording policy may change (website.md 3.4). The same steps as the round trips, recorded with
// JOB_POLICY (only news, confirmations, recoveries, failures and heartbeats are kept), must give:
// - the same NEW, REOPENED, UPDATED and ENDED events, with the same time and incident key;
// - ENDED: the same endedBetween[1], and endedBetween[0] the same or earlier;
// - STARTED: the same or a later time: the first recorded poll at or after the direct one, at most one heartbeat later;
// - BASELINE the same;
// - catchUp different only where the recorded gap is over 20 minutes and the direct gap is not (ENDED: the span of
//   endedBetween, which is how the engine decides it);
// SOURCE_DOWN and SOURCE_BACK are the same too, because every failure and every recovery is recorded.
// s5-category-guard is exempt: guard G1 counts recorded polls. Local scenarios report only what kind of check failed.
import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { listScenarios, loadScenario, missingBodies } from '../../../tools/golden/scenario.mjs';
import { Engine, readWl } from '../../../tools/golden/engine.mjs';
import { eventOut } from '../../../tools/golden/model-json.mjs';
import { emptyLog, foldInputs, JOB_POLICY, recordPoll } from '../../../tools/snapshot/log.mjs';

const EXEMPT = new Set(['s5-category-guard']);
const CATCH_UP_MS = 20 * 60_000;
const SAME_TIME: readonly string[] = ['NEW', 'REOPENED', 'UPDATED', 'ENDED', 'BASELINE', 'SOURCE_DOWN', 'SOURCE_BACK'];
const FEEDS = { wl: 'wl.trafficInfoList', oebb: 'oebb.HimSearch' } as const;

interface Scenario { name: string; dir: string; local: boolean }
type Input = Record<string, any>;
interface Ev { type: string; at: number; key: string | null; catchUp: boolean; detail: Record<string, any> }

const sourcesOf = (dir: string): string[] =>
  [...new Set<string>(JSON.parse(fs.readFileSync(path.join(dir, 'scenario.json'), 'utf8')).polls.map((p: { source: string }) => p.source))].sort();

function deliveryOf(p: Input) {
  return p.outcome === 'OK'
    ? { at: p.at, outcome: 'OK', why: '', items: p.items, capped: !!p.capped, http: 200, bytes: null, ms: null, anomalies: [] }
    : { at: p.at, outcome: p.outcome, why: p.why, items: null, capped: false, http: null, bytes: null, ms: null, anomalies: [] };
}

function run(inputs: Input[]): { eng: any; events: Ev[]; okAts: number[] } {
  const eng: any = new Engine();
  for (const p of inputs) eng.apply(p);
  const keyOf = new Map<string, string>(eng.incidents.map((i: { id: string; key: string }) => [i.id, i.key]));
  const events: Ev[] = eng.events.map((e: any) => ({
    type: e.type, at: e.at, key: e.incidentId ? keyOf.get(e.incidentId) ?? null : null, catchUp: !!e.catchUp, detail: eventOut(e).detail,
  }));
  const okAts = eng.polls.filter((r: any) => r.outcome === 'OK' || r.outcome === 'PARTIAL').map((r: any) => r.at);
  return { eng, events, okAts };
}

const sig = (e: Ev) => `${e.type} ${new Date(e.at).toISOString()} ${e.key ?? '-'}`;
// the newest OK poll before `at`, or null
const prevOk = (okAts: number[], at: number): number | null => {
  let best: number | null = null;
  for (const t of okAts) if (t < at && (best == null || t > best)) best = t;
  return best;
};
const gapOver = (okAts: number[], at: number): boolean => { const p = prevOk(okAts, at); return p != null && at - p > CATCH_UP_MS; };
// an ENDED event's span, last seen to first absent, over 20 minutes
const spanOver = (e: Ev): boolean => { const [a, b] = e.detail.endedBetween.map(Date.parse); return b - a > CATCH_UP_MS; };

interface Run { events: Ev[]; okAts: number[] }

/** Runs `inputs` directly and through a JOB_POLICY log, and lists every broken invariant of 3.4. */
function compareJob(inputs: Input[], source: 'wl' | 'oebb', local: boolean): string[] {
  let log = emptyLog(source, FEEDS[source]);
  for (const p of inputs) log = recordPoll(log, deliveryOf(p) as never, JOB_POLICY).log;
  const recordedOk = log.polls.filter((p) => p.outcome === 'OK').map((p) => Date.parse(p.at));
  return checkInvariants(run(inputs), run(foldInputs(log)), recordedOk, local);
}

/** The invariants of 3.4 between a direct run and a job run. Local scenarios report only what kind of check failed. */
function checkInvariants(direct: Run, job: Run, recordedOk: number[], local: boolean): string[] {
  const problems: string[] = [];
  const say = (kind: string, detail: string) => problems.push(local ? kind : `${kind}: ${detail}`);

  // the same events, same time, same key
  for (const type of SAME_TIME) {
    const a = direct.events.filter((e) => e.type === type).map(sig).sort();
    const b = job.events.filter((e) => e.type === type).map(sig).sort();
    if (a.join('\n') !== b.join('\n')) {
      say(`${type} events differ`, `only direct [${a.filter((x) => !b.includes(x)).join('; ')}], only job [${b.filter((x) => !a.includes(x)).join('; ')}]`);
    }
  }
  // pairs of the same event, in order of occurrence per signature
  const pairs: [Ev, Ev][] = [];
  const pool = new Map<string, Ev[]>();
  for (const e of job.events) pool.set(sig(e), [...(pool.get(sig(e)) ?? []), e]);
  for (const e of direct.events) {
    if (!SAME_TIME.includes(e.type)) continue;
    const m = pool.get(sig(e))?.shift();
    if (m) pairs.push([e, m]);
  }
  for (const [d, j] of pairs) {
    if (d.type === 'ENDED') {
      const [d0, d1] = d.detail.endedBetween.map(Date.parse), [j0, j1] = j.detail.endedBetween.map(Date.parse);
      if (j1 !== d1) say('ENDED endedBetween[1] differs', sig(d));
      if (!(j0 <= d0)) say('ENDED endedBetween[0] is later', sig(d));
    }
    if (d.type === 'BASELINE' && JSON.stringify(d.detail) !== JSON.stringify(j.detail)) say('BASELINE detail differs', sig(d));
    if (d.catchUp !== j.catchUp) {
      // ENDED: the engine decides catch-up from endedBetween (span over 20 min), not from the gap before the poll
      const allowed = d.type === 'ENDED'
        ? j.catchUp && spanOver(j) && !spanOver(d)
        : j.catchUp && gapOver(job.okAts, j.at) && !gapOver(direct.okAts, d.at);
      if (!allowed) say('catchUp differs', sig(d));
    }
  }
  // STARTED: the same incidents, as often, each at the first recorded poll at or after the direct time
  const startedBy = (evs: Ev[]) => {
    const m = new Map<string, number[]>();
    for (const e of evs) if (e.type === 'STARTED') m.set(e.key ?? '-', [...(m.get(e.key ?? '-') ?? []), e.at]);
    return m;
  };
  const sd = startedBy(direct.events), sj = startedBy(job.events);
  if ([...sd.keys()].sort().join('\n') !== [...sj.keys()].sort().join('\n')) say('STARTED incidents differ', `${[...sd.keys()]} / ${[...sj.keys()]}`);
  for (const [key, ats] of sd) {
    const jts = sj.get(key) ?? [];
    if (jts.length !== ats.length) say('STARTED count differs', `${key} direct ${ats.length} job ${jts.length}`);
    ats.forEach((t, k) => {
      const jt = jts[k];
      if (jt == null) return;
      const expected = recordedOk.find((r) => r >= t);
      if (jt < t || jt - t > JOB_POLICY.heartbeatMs || jt !== expected) say('STARTED time', `${key} direct ${new Date(t).toISOString()} job ${new Date(jt).toISOString()}`);
    });
  }
  return problems;
}

describe('the job policy against the direct run', () => {
  const cases: { s: Scenario; source: 'wl' | 'oebb' }[] = [];
  for (const s of listScenarios() as Scenario[]) for (const source of sourcesOf(s.dir)) cases.push({ s, source: source as 'wl' | 'oebb' });

  it('covers the tracked scenarios', () => {
    expect(cases.filter((c) => !c.s.local).length).toBeGreaterThanOrEqual(27);
  });

  for (const { s, source } of cases) {
    const skip = EXEMPT.has(s.name) || (s.local && missingBodies(s.dir).length > 0);
    it.skipIf(skip)(`${s.name} (${source})`, () => {
      const inputs: Input[] = loadScenario(s.dir).steps.map((x: { input: Input }) => x.input)
        .filter((p: Input) => p.source === source && p.outcome !== 'SKIPPED' && p.outcome !== 'CANCELLED');
      expect(compareJob(inputs, source, s.local)).toEqual([]);
    });
  }
});

describe('the invariant checker itself', () => {
  const PHONE = path.resolve(import.meta.dirname, '..', '..', '..', 'fixtures', 'raw', '20261212T2123-phone', 'wl', '20261212T212318-484-seed.json');
  const at = (hms: string) => Date.parse(`2026-12-14T${hms}+01:00`);

  it('ENDED catch-up follows the span of endedBetween, not the gap before the poll', () => {
    const r = readWl(fs.readFileSync(PHONE, 'utf8'));
    if (r.outcome !== 'OK') throw new Error('fixture not OK');
    const all = r.items;
    const rest = all.filter((i: { rawId: string }) => i.rawId !== 'I20261212-0042');
    // base, heartbeat, an unrecorded OK, a recorded failure, gone, confirmed: the job last saw the message at 10:30
    const inputs: Input[] = [
      { source: 'wl', at: at('10:20:00'), outcome: 'OK', items: all },
      { source: 'wl', at: at('10:30:00'), outcome: 'OK', items: all },
      { source: 'wl', at: at('10:38:00'), outcome: 'OK', items: all },
      { source: 'wl', at: at('10:44:00'), outcome: 'REFUSED', why: 'mc_316' },
      { source: 'wl', at: at('10:50:30'), outcome: 'OK', items: rest },
      { source: 'wl', at: at('10:55:30'), outcome: 'OK', items: rest },
    ];
    const ended = (evs: Ev[]) => evs.filter((e) => e.type === 'ENDED').map((e) => [e.catchUp, e.detail.endedBetween[0]]);
    expect(ended(run(inputs).events)).toEqual([[false, '2026-12-14T10:38:00.000+01:00']]);
    let log = emptyLog('wl', FEEDS.wl);
    for (const p of inputs) log = recordPoll(log, deliveryOf(p) as never, JOB_POLICY).log;
    expect(log.polls.map((p) => p.reason)).toEqual(['base', 'heartbeat', 'failure', 'change', 'confirm']);
    expect(ended(run(foldInputs(log)).events)).toEqual([[true, '2026-12-14T10:30:00.000+01:00']]);
    expect(compareJob(inputs, 'wl', false)).toEqual([]);
  });

  it('a job run with fewer STARTED events of an incident is reported', () => {
    const ev = (t: number): Ev => ({ type: 'STARTED', at: t, key: 'wl:msg:X', catchUp: false, detail: {} });
    const direct: Run = { events: [ev(at('10:00:00')), ev(at('12:00:00'))], okAts: [at('10:00:00'), at('12:00:00')] };
    const job: Run = { events: [ev(at('10:00:00'))], okAts: direct.okAts };
    expect(checkInvariants(direct, job, direct.okAts, false)).toEqual(['STARTED count differs: wl:msg:X direct 2 job 1']);
    expect(checkInvariants(direct, direct, direct.okAts, false)).toEqual([]);
  });
});
