import { describe, expect, it } from 'vitest';
import {
  aheadStamp, BLOCKED_PAUSE_MS, CALL_TIMEOUT_MS, CLOCK_SLACK_MS, GAP_MS, pauseAfter, readGate, REFUSED_LADDER, settleGate,
  TRANSPORT_LADDER, writeGate,
} from './oebbGate';
import { KEYS, memoryStorage, Store } from './storage';

const MIN = 60_000;
const T = Date.parse('2026-12-13T14:00:00+01:00');

describe('ladders (Gates.kt, key oebb:HimSearch)', () => {
  it('are 60 s start to start, transport [1, 2] min, refusals [2, 4, 8, 15] min', () => {
    expect(GAP_MS).toBe(MIN);
    expect([...TRANSPORT_LADDER]).toEqual([1 * MIN, 2 * MIN]);
    expect([...REFUSED_LADDER]).toEqual([2 * MIN, 4 * MIN, 8 * MIN, 15 * MIN]);
    expect([1, 2, 3, 4, 5, 9].map((k) => pauseAfter('refused', k))).toEqual([2, 4, 8, 15, 15, 15].map((m) => m * MIN));
    expect([1, 2, 3].map((k) => pauseAfter('transport', k))).toEqual([1, 2, 2].map((m) => m * MIN));
    expect(pauseAfter('ok', 0)).toBe(MIN);
    expect(pauseAfter('refused', 1, true)).toBe(BLOCKED_PAUSE_MS);
  });

  it('an OK counts from its start, a failure from its end; the first OK resets the ladder', () => {
    let g = { nextAt: 0, fails: 0, lastStartAt: null as number | null };
    g = settleGate(g, 'ok', T, T + 5_000);
    expect(g).toEqual({ nextAt: T + MIN, fails: 0, lastStartAt: T });
    g = settleGate(g, 'refused', T + MIN, T + MIN + 3_000);
    expect(g).toEqual({ nextAt: T + MIN + 3_000 + 2 * MIN, fails: 1, lastStartAt: T + MIN });
    g = settleGate(g, 'refused', g.nextAt, g.nextAt + 1_000);
    expect(g.fails).toBe(2);
    expect(g.nextAt - (g.lastStartAt! + 1_000)).toBe(4 * MIN);
    g = settleGate(g, 'transport', g.nextAt, g.nextAt + 20_000);
    expect(g.fails).toBe(3);
    expect(g.nextAt - (g.lastStartAt! + 20_000)).toBe(2 * MIN);
    g = settleGate(g, 'ok', g.nextAt, g.nextAt + 100);
    expect(g.fails).toBe(0);
    expect(g.nextAt - g.lastStartAt!).toBe(MIN);
  });

  it('the write-ahead stamp assumes every call of the sequence takes its full time', () => {
    const prev = { nextAt: 0, fails: 2, lastStartAt: null };
    expect(aheadStamp(prev, T, 1)).toEqual({ nextAt: T + CALL_TIMEOUT_MS + GAP_MS, fails: 2, lastStartAt: T });
    expect(aheadStamp(prev, T, 2)).toEqual({ nextAt: T + 2 * CALL_TIMEOUT_MS + GAP_MS, fails: 2, lastStartAt: T });
  });
});

describe('the stored stamp', () => {
  it('round trips; nothing stored or rubbish is an open gate', () => {
    const store = new Store(memoryStorage());
    expect(readGate(store, T)).toEqual({ nextAt: 0, fails: 0, lastStartAt: null });
    store.set(KEYS.oebbGate, '{"nextAt":"soon"}');
    expect(readGate(store, T).nextAt).toBe(0);
    expect(writeGate(store, { nextAt: T + MIN, fails: 3, lastStartAt: T })).toBe(true);
    expect(readGate(store, T)).toEqual({ nextAt: T + MIN, fails: 3, lastStartAt: T });
  });

  it('a stamp more than 16 min in the future is ignored (the clock was set back); up to 16 min it holds', () => {
    const store = new Store(memoryStorage());
    writeGate(store, { nextAt: T + CLOCK_SLACK_MS, fails: 4, lastStartAt: T });
    expect(readGate(store, T).nextAt).toBe(T + CLOCK_SLACK_MS);
    writeGate(store, { nextAt: T + CLOCK_SLACK_MS + 1, fails: 4, lastStartAt: T + 2 * CLOCK_SLACK_MS });
    expect(readGate(store, T)).toEqual({ nextAt: 0, fails: 4, lastStartAt: null });
    expect(CLOCK_SLACK_MS).toBe(16 * MIN);
  });

  it('a failed write is reported', () => {
    const full = { ...memoryStorage(), setItem: () => { throw new DOMException('x', 'QuotaExceededError'); } } as unknown as Storage;
    expect(writeGate(new Store(full), { nextAt: 1, fails: 0, lastStartAt: null })).toBe(false);
  });
});
