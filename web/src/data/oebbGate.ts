// The ÖBB rate gate (website.md 4.4), a port of the app's Gate for the key "oebb:HimSearch": at most one request
// per 60 s from start to start, the backoff ladders of Gates.kt, persisted in this browser so that a reload or a
// second tab keeps the distance. The stamp is written before the request (write-ahead, like PrefsGateStore.commit).
import { KEYS, type Store } from './storage';

export const GAP_MS = 60_000;
/** Pauses after failures without an answer: 1 min, then 2 min. */
export const TRANSPORT_LADDER: readonly number[] = [60_000, 120_000];
/** Pauses after refusals: 2, 4, 8, then 15 min. */
export const REFUSED_LADDER: readonly number[] = [120_000, 240_000, 480_000, 900_000];
/** While ÖBB refuses browser requests (BLOCKED) it is asked again every 15 min. */
export const BLOCKED_PAUSE_MS = 900_000;
/** A stamp further in the future than this was written before the clock was set back; it is ignored. */
export const CLOCK_SLACK_MS = 960_000;
/** Hard limit of one request. */
export const CALL_TIMEOUT_MS = 20_000;
const MAX_FAILS = 1000;

export interface GateStamp {
  nextAt: number;
  fails: number;
  lastStartAt: number | null;
}

export type GateResult = 'ok' | 'refused' | 'transport';

const finite = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);

/** The stored stamp; a missing or unreadable stamp is an open gate. A stamp too far in the future is ignored. */
export function readGate(store: Store, now: number): GateStamp {
  const raw = store.getJson(KEYS.oebbGate) as Partial<GateStamp> | null;
  if (!raw || typeof raw !== 'object' || !finite(raw.nextAt)) return { nextAt: 0, fails: 0, lastStartAt: null };
  const fails = finite(raw.fails) ? Math.max(0, Math.min(MAX_FAILS, Math.floor(raw.fails))) : 0;
  const lastStartAt = finite(raw.lastStartAt) && raw.lastStartAt <= now + CLOCK_SLACK_MS ? raw.lastStartAt : null;
  if (raw.nextAt > now + CLOCK_SLACK_MS) return { nextAt: 0, fails, lastStartAt };
  return { nextAt: raw.nextAt, fails, lastStartAt };
}

export function writeGate(store: Store, s: GateStamp): boolean {
  return store.setJson(KEYS.oebbGate, { nextAt: s.nextAt, fails: s.fails, lastStartAt: s.lastStartAt }) === 'ok';
}

/** The pause after a result, given the failures counted so far including this one (Gate.settle). */
export function pauseAfter(result: GateResult, fails: number, blocked = false): number {
  if (result === 'ok') return GAP_MS;
  if (blocked) return Math.max(GAP_MS, BLOCKED_PAUSE_MS);
  const ladder = result === 'refused' ? REFUSED_LADDER : TRANSPORT_LADDER;
  return Math.max(GAP_MS, ladder[Math.min(Math.max(fails, 1), ladder.length) - 1]);
}

/** The stamp after a request: an OK counts from its start, a failure from its end; the first OK resets the ladder. */
export function settleGate(prev: GateStamp, result: GateResult, start: number, end: number, blocked = false): GateStamp {
  const fails = result === 'ok' ? 0 : Math.min(prev.fails + 1, MAX_FAILS);
  const base = result === 'ok' ? start : end;
  return { nextAt: base + pauseAfter(result, fails, blocked), fails, lastStartAt: start };
}

/** The write-ahead stamp: closed as if the request took its full time, so a tab that dies mid-call keeps the gate shut. */
export function aheadStamp(prev: GateStamp, start: number, calls: number): GateStamp {
  return { nextAt: start + calls * CALL_TIMEOUT_MS + GAP_MS, fails: prev.fails, lastStartAt: start };
}
