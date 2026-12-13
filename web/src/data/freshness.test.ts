import { describe, expect, it } from 'vitest';
import type { BoardJson, BoardRowJson, Freshness, SnapshotInfo, SourceKey, SourceStateJson } from '../contract';
import { SNAPSHOT_URL } from '../contract';
import { iso } from '../../../tools/golden/model-json.mjs';
import {
  boardNotice, isFresh, LINE_CATEGORIES, OEBB_FRESH_MS, oebbFreshness, partialOf, WL_DELAYED_MS, WL_FRESH_MS, WL_STOPPED_MS, wlFreshness,
} from './freshness';

const now = Date.parse('2026-12-12T22:30:00+01:00');
const MIN = 60_000;

function st(source: SourceKey, o: { okAgo?: number | null; attemptAgo?: number; outcome?: SourceStateJson['outcome']; why?: string; down?: boolean } = {}): SourceStateJson {
  const okAgo = o.okAgo === undefined ? 10_000 : o.okAgo;
  return {
    source, seeded: true,
    lastAttemptAt: iso(now - (o.attemptAgo ?? okAgo ?? 5_000)),
    lastOkAt: okAgo == null ? null : iso(now - okAgo),
    outcome: o.outcome ?? 'OK', why: o.why ?? '', consecutiveFails: o.outcome === 'REFUSED' || o.outcome === 'NO_ANSWER' ? 1 : 0,
    down: o.down ?? false, lastItemCount: 63, prevCounts: {}, holds: {},
  };
}

const loaded: SnapshotInfo = {
  url: SNAPSHOT_URL, loadedAt: now - 5_000, fromCache: false, loadError: null, writtenAt: now - 60_000, windowFrom: now - 86_400_000,
  bytes: 400_000, polls: 200, job: null,
};

describe('constants', () => {
  it('are the limits of 5.8', () => {
    expect([WL_FRESH_MS, WL_DELAYED_MS, WL_STOPPED_MS, OEBB_FRESH_MS]).toEqual([25 * MIN, 60 * MIN, 6 * 60 * MIN, 150_000]);
    expect([...LINE_CATEGORIES]).toEqual(['stoerunglang', 'stoerungkurz', 'him', 'cap']);
  });
});

describe('Wiener Linien through the snapshot', () => {
  const wl = (s: SourceStateJson | null, snap: Partial<SnapshotInfo> = {}) => wlFreshness(s, { ...loaded, ...snap }, now);

  it('NO_DATA_YET before a window, LOAD_FAILED when it failed and none is held', () => {
    expect(wl(null, { loadedAt: null })).toBe('NO_DATA_YET');
    expect(wl(null, { loadedAt: null, loadError: 'http_404' })).toBe('LOAD_FAILED');
    expect(wl(null, { loadedAt: null, loadError: 'network' })).toBe('LOAD_FAILED');
    // a window without any recorded poll
    expect(wl(null)).toBe('NO_DATA_YET');
  });

  it('a later failed reload keeps the held window: its age decides', () => {
    expect(wl(st('wl', { okAgo: 60_000 }), { loadError: 'network' })).toBe('FRESH');
    expect(wl(st('wl', { okAgo: 30 * MIN }), { loadError: 'http_429' })).toBe('DELAYED');
  });

  it('a window of a newer schema is LOAD_FAILED even while an old one is held', () => {
    expect(wl(st('wl'), { loadError: 'schema_2' })).toBe('LOAD_FAILED');
  });

  it('FRESH up to and including 25 min, DELAYED to 60 min, STALE after', () => {
    expect(wl(st('wl', { okAgo: 0 }))).toBe('FRESH');
    expect(wl(st('wl', { okAgo: 25 * MIN }))).toBe('FRESH');
    expect(wl(st('wl', { okAgo: 25 * MIN + 1 }))).toBe('DELAYED');
    expect(wl(st('wl', { okAgo: 60 * MIN }))).toBe('DELAYED');
    expect(wl(st('wl', { okAgo: 60 * MIN + 1 }))).toBe('STALE');
  });

  it('JOB_STOPPED when the newest recorded poll of any outcome is older than 6 h', () => {
    expect(wl(st('wl', { okAgo: 6 * 60 * MIN }))).toBe('STALE');
    expect(wl(st('wl', { okAgo: 6 * 60 * MIN + 1 }))).toBe('JOB_STOPPED');
    // a recent recorded failure means the job runs: not stopped
    expect(wl(st('wl', { okAgo: 7 * 60 * MIN, attemptAgo: 10 * MIN, outcome: 'REFUSED', why: 'mc_316' }))).toBe('REFUSED');
    expect(wl(st('wl', { okAgo: null, attemptAgo: 6 * 60 * MIN + 1, outcome: 'REFUSED', why: 'mc_316' }))).toBe('JOB_STOPPED');
  });

  it('an old copy from the browser\'s cache (offline) is STALE, never JOB_STOPPED: the page, not the job, is cut off', () => {
    expect(wl(st('wl', { okAgo: 7 * 60 * MIN }), { fromCache: true })).toBe('STALE');
    expect(wl(st('wl', { okAgo: 7 * 60 * MIN, outcome: 'REFUSED', why: 'mc_316' }), { fromCache: true })).toBe('REFUSED');
  });

  it('REFUSED and NO_ANSWER when the newest recorded poll failed', () => {
    expect(wl(st('wl', { okAgo: 10 * MIN, attemptAgo: 1 * MIN, outcome: 'REFUSED', why: 'mc_316' }))).toBe('REFUSED');
    expect(wl(st('wl', { okAgo: null, attemptAgo: 1 * MIN, outcome: 'REFUSED', why: 'http_403' }))).toBe('REFUSED');
    expect(wl(st('wl', { okAgo: 10 * MIN, attemptAgo: 1 * MIN, outcome: 'NO_ANSWER', why: 'timeout' }))).toBe('NO_ANSWER');
  });

  it('PARTIAL only with a line category held and within 25 min; a held lift list stays FRESH', () => {
    expect(wl(st('wl', { outcome: 'PARTIAL', why: 'held:stoerungkurz' }))).toBe('PARTIAL');
    expect(wl(st('wl', { outcome: 'PARTIAL', why: 'held:aufzugsinfo,fahrtreppeninfo' }))).toBe('FRESH');
    expect(wl(st('wl', { okAgo: 25 * MIN + 1, outcome: 'PARTIAL', why: 'held:stoerunglang' }))).toBe('DELAYED');
  });

  it('down is never FRESH', () => {
    expect(wl(st('wl', { down: true }))).not.toBe('FRESH');
  });
});

describe('ÖBB from this browser', () => {
  const on = { enabled: true, blocked: false };

  it('ports the cases of FreshnessTest', () => {
    expect(oebbFreshness(st('oebb', { okAgo: 0 }), now, on)).toBe('FRESH');
    expect(oebbFreshness(st('oebb', { okAgo: 150_000 }), now, on)).toBe('FRESH');
    expect(oebbFreshness(st('oebb', { okAgo: 150_001 }), now, on)).toBe('STALE');
    expect(oebbFreshness(st('oebb', { outcome: 'REFUSED', why: 'http_403', attemptAgo: 5_000 }), now, on)).toBe('REFUSED');
    expect(oebbFreshness(st('oebb', { outcome: 'REFUSED', why: 'err_AUTH', okAgo: null, attemptAgo: 5_000 }), now, on)).toBe('REFUSED');
    expect(oebbFreshness(st('oebb', { outcome: 'NO_ANSWER', why: 'timeout', attemptAgo: 5_000 }), now, on)).toBe('NO_ANSWER');
    expect(oebbFreshness(null, now, on)).toBe('NO_DATA_YET');
    expect(oebbFreshness(st('oebb', { outcome: 'PARTIAL', why: 'cap' }), now, on)).toBe('PARTIAL');
    expect(oebbFreshness(st('oebb', { outcome: 'PARTIAL', why: 'held:him' }), now, on)).toBe('PARTIAL');
    expect(oebbFreshness(st('oebb', { outcome: 'PARTIAL', why: 'cap', okAgo: 600_000 }), now, on)).toBe('STALE');
  });

  it('OFF when switched off, BLOCKED after three blocked refusals; both before anything else', () => {
    expect(oebbFreshness(st('oebb'), now, { enabled: false, blocked: false })).toBe('OFF');
    expect(oebbFreshness(st('oebb'), now, { enabled: false, blocked: true })).toBe('OFF');
    expect(oebbFreshness(st('oebb', { outcome: 'REFUSED', why: 'blocked_wl_ok' }), now, { enabled: true, blocked: true })).toBe('BLOCKED');
  });
});

describe('isFresh and partialOf (Board.fresh)', () => {
  it('needs a good answer, not down, within the limit, no line category held', () => {
    expect(isFresh(null, now, OEBB_FRESH_MS)).toBe(false);
    expect(isFresh(st('oebb'), now, OEBB_FRESH_MS)).toBe(true);
    expect(isFresh(st('oebb', { down: true }), now, OEBB_FRESH_MS)).toBe(false);
    expect(isFresh(st('oebb', { outcome: 'PARTIAL', why: 'cap' }), now, OEBB_FRESH_MS)).toBe(false);
    expect(isFresh(st('wl', { outcome: 'PARTIAL', why: 'held:fahrtreppeninfo' }), now, WL_FRESH_MS)).toBe(true);
    expect(partialOf(st('wl', { outcome: 'PARTIAL', why: 'held:aufzugsinfo,stoerungkurz' }))).toEqual(['aufzugsinfo', 'stoerungkurz']);
    expect(partialOf(st('oebb', { outcome: 'PARTIAL', why: 'cap' }))).toEqual(['cap']);
    expect(partialOf(st('oebb', { outcome: 'OK', why: 'held:x' }))).toEqual([]);
  });
});

describe('boardNotice (BoardNotice.of)', () => {
  const row = { rowId: 'a' } as BoardRowJson;
  const board = (nowRows: BoardRowJson[], plannedRows: BoardRowJson[] = []): BoardJson => ({
    asOf: iso(now),
    sections: [
      { id: 'NOW', incidentCount: nowRows.length, rows: nowRows, stations: [] },
      { id: 'PLANNED', incidentCount: plannedRows.length, rows: plannedRows, stations: [] },
      { id: 'FACILITIES', incidentCount: 0, rows: [], stations: [] },
      { id: 'LONG_RUNNING', incidentCount: 0, rows: [], stations: [] },
    ],
    lineStatus: [], hiddenCount: 0,
  });

  it('gives all four kinds', () => {
    expect(boardNotice(board([]), 'FRESH', 'FRESH')).toEqual({ kind: 'ALL_CLEAR' });
    // planned works do not stop "no disruptions reported"
    expect(boardNotice(board([], [row]), 'FRESH', 'FRESH')).toEqual({ kind: 'ALL_CLEAR' });
    expect(boardNotice(board([]), 'FRESH', 'STALE')).toEqual({ kind: 'NO_CURRENT_DATA', sources: ['oebb'] });
    expect(boardNotice(board([row]), 'DELAYED', 'FRESH')).toEqual({ kind: 'STALE', sources: ['wl'] });
    expect(boardNotice(board([row]), 'FRESH', 'FRESH')).toEqual({ kind: 'NONE' });
  });

  it('never says all clear unless both are FRESH, and names every source that is not', () => {
    const all: Freshness[] = ['FRESH', 'DELAYED', 'STALE', 'PARTIAL', 'REFUSED', 'NO_ANSWER', 'NO_DATA_YET', 'JOB_STOPPED', 'LOAD_FAILED', 'BLOCKED', 'OFF'];
    for (const w of all) {
      for (const o of all) {
        const n = boardNotice(board([]), w, o);
        const truth = w === 'FRESH' && o === 'FRESH';
        expect(n.kind === 'ALL_CLEAR').toBe(truth);
        if (!truth) {
          expect(n.kind).toBe('NO_CURRENT_DATA');
          const named = (n as { sources: SourceKey[] }).sources;
          expect(named.includes('wl')).toBe(w !== 'FRESH');
          expect(named.includes('oebb')).toBe(o !== 'FRESH');
        }
      }
    }
  });

  it('ÖBB OFF never gives all clear', () => {
    expect(boardNotice(board([]), 'FRESH', 'OFF')).toEqual({ kind: 'NO_CURRENT_DATA', sources: ['oebb'] });
  });
});
