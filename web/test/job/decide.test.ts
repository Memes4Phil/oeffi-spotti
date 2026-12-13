// Whether a run of the job may send its one request (tools/snapshot/decide.mjs, website.md 1.5 step 2).
import { describe, expect, it } from 'vitest';
import { backoffMs, decide, MIN_SPACING_MS } from '../../../tools/snapshot/decide.mjs';
import { iso } from '../../../tools/golden/model-json.mjs';

const MIN = 60_000;
const NOW = Date.parse('2026-12-13T17:05:21.000+01:00');

function logOf(...polls: [msAgo: number, outcome: 'OK' | 'REFUSED' | 'NO_ANSWER'][]) {
  return {
    schema: 1, source: 'wl', feed: 'wl.trafficInfoList', attribution: null, license: null, writtenAt: null, job: null, payloads: {},
    polls: polls.map(([ago, outcome]) => ({
      at: iso(NOW - ago), outcome, why: outcome === 'OK' ? '' : 'mc_316', reason: outcome === 'OK' ? 'change' : 'failure',
      n: outcome === 'OK' ? 0 : null, capped: false, set: [], gone: [], http: 200, bytes: 1, ms: 1, anomalies: [],
    })),
  };
}

describe('decide: spacing', () => {
  it('requests on an empty log without a previous run', () => {
    expect(MIN_SPACING_MS).toBe(240_000);
    expect(decide(logOf(), NOW, null)).toEqual({ request: true });
  });

  it('not within 240 s of the start of the previous completed run', () => {
    expect(decide(logOf(), NOW, NOW - 239_999)).toEqual({ request: false, reason: 'spacing', until: NOW + 1 });
    expect(decide(logOf(), NOW, NOW - 240_000)).toEqual({ request: true });
    expect(decide(logOf(), NOW, NOW - 60 * MIN)).toEqual({ request: true });
  });

  it('not within 240 s of the newest recorded poll', () => {
    expect(decide(logOf([10 * MIN, 'OK'], [3 * MIN, 'OK']), NOW, null)).toEqual({ request: false, reason: 'spacing', until: NOW + MIN });
    expect(decide(logOf([4 * MIN, 'OK']), NOW, null)).toEqual({ request: true });
    expect(decide(logOf([2 * MIN, 'REFUSED']), NOW, null)).toMatchObject({ request: false, reason: 'spacing' });
  });

  it('waits for the later of both', () => {
    expect(decide(logOf([3 * MIN, 'OK']), NOW, NOW - 2 * MIN)).toEqual({ request: false, reason: 'spacing', until: NOW + 2 * MIN });
    expect(decide(logOf([2 * MIN, 'OK']), NOW, NOW - 3 * MIN)).toEqual({ request: false, reason: 'spacing', until: NOW + 2 * MIN });
  });

  it('counts only the recorded time when the previous run is unknown (fail open)', () => {
    expect(decide(logOf([5 * MIN, 'OK']), NOW, null)).toEqual({ request: true });
    expect(decide(logOf([5 * MIN, 'OK']), NOW, Number.NaN)).toEqual({ request: true });
  });

  it('a clock behind the newest recorded poll asks for spacing, never for a request', () => {
    expect(decide(logOf([-MIN, 'OK']), NOW, null)).toMatchObject({ request: false, reason: 'spacing' });
  });
});

describe('decide: backoff after k >= 2 recorded failures in a row', () => {
  it('waits 10, 20, 40, 60, 60 … minutes after the last failure', () => {
    expect([0, 1, 2, 3, 4, 5, 6, 12].map((k) => backoffMs(k) / MIN)).toEqual([0, 0, 10, 20, 40, 60, 60, 60]);
  });

  it('one failure: no backoff', () => {
    expect(decide(logOf([20 * MIN, 'OK'], [5 * MIN, 'REFUSED']), NOW, null)).toEqual({ request: true });
  });

  for (const k of [2, 3, 4, 5, 6]) {
    it(`${k} failures in a row`, () => {
      const wait = backoffMs(k);
      const fails = Array.from({ length: k }, (_, i) => [5 * MIN + (k - 1 - i) * 5 * MIN, i % 2 ? 'NO_ANSWER' : 'REFUSED'] as [number, 'REFUSED' | 'NO_ANSWER']);
      const early = logOf([600 * MIN, 'OK'], ...fails);
      expect(decide(early, NOW, null)).toEqual({ request: false, reason: 'backoff', until: NOW - 5 * MIN + wait });
      // exactly when the wait is over
      expect(decide(early, NOW - 5 * MIN + wait, null)).toEqual({ request: true });
    });
  }

  it('an OK poll ends the run of failures', () => {
    expect(decide(logOf([30 * MIN, 'REFUSED'], [25 * MIN, 'REFUSED'], [20 * MIN, 'OK'], [5 * MIN, 'REFUSED']), NOW, null)).toEqual({ request: true });
  });

  it('failures before any OK poll count too', () => {
    expect(decide(logOf([9 * MIN, 'NO_ANSWER'], [5 * MIN, 'NO_ANSWER']), NOW, null)).toEqual({ request: false, reason: 'backoff', until: NOW + 5 * MIN });
  });

  it('spacing is checked first', () => {
    expect(decide(logOf([9 * MIN, 'REFUSED'], [MIN, 'REFUSED']), NOW, null)).toMatchObject({ reason: 'spacing' });
  });
});
