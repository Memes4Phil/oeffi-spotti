// The ÖBB client in the browser (website.md 4): one HimSearch POST to fahrplan.oebb.at/gate with the app's request
// body, at most once a minute across tabs and reloads. The whole sequence (read gate, write stamp, fetch, classify,
// record, save log, update gate) runs inside one Web Lock; without Web Locks a random 0 to 2 s jitter and a second
// read of the stamp stand in. The config file is read at most once per 24 h, early (at most hourly) after an err_*
// refusal. Nothing from an ÖBB answer is ever sent anywhere or put into an error message.
import type { Delivery, DeliveryLog } from '../contract';
import { readHim } from '../../../tools/golden/engine.mjs';
import { lastRecorded } from '../../../tools/snapshot/log.mjs';
import {
  buildHimSearchRequest, extractHafasConfig, HIM_MAX_NUM, OEBB_CONFIG_URL, OEBB_GATE_URL, RECORDED_CONFIG, type HafasConfig,
} from './hafas';
import { BLOCKED_AFTER, BLOCKED_TOKEN, blockedStreak, type LocalLog } from './localLog';
import {
  aheadStamp, CALL_TIMEOUT_MS, CLOCK_SLACK_MS, readGate, settleGate, writeGate, type GateResult, type GateStamp,
} from './oebbGate';
import { KEYS, utf8Bytes, type Store } from './storage';
import type { Timers } from './snapshot';

export const LOCK_NAME = 'oeffiSpotti.oebb';
export const CONFIG_EVERY_MS = 86_400_000;
export const CONFIG_EARLY_MS = 3_600_000;
/** A failure within this time after a good Wiener Linien load is read as a refusal: the network is fine (the app's peerOk). */
export const PEER_OK_MS = 120_000;
export const JITTER_MS = 2_000;

/** The cached config: the three values, when they were read, where they came from, and the last attempt. */
export interface StoredConfig extends HafasConfig {
  readAt: number | null;
  from: 'live' | 'recorded';
  triedAt: number | null;
}

const finite = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
const str = (v: unknown): v is string => typeof v === 'string' && v.length > 0;

export function readConfig(store: Store): StoredConfig | null {
  const r = store.getJson(KEYS.oebbConfig) as Partial<StoredConfig> | null;
  if (!r || typeof r !== 'object' || !str(r.aid) || !str(r.hciVersion) || !str(r.hciExt)) return null;
  return {
    aid: r.aid, hciVersion: r.hciVersion, hciExt: r.hciExt,
    readAt: finite(r.readAt) ? r.readAt : null,
    from: r.from === 'live' ? 'live' : 'recorded',
    triedAt: finite(r.triedAt) ? r.triedAt : null,
  };
}

/** Whether the config file is due: never tried, 24 h after the last try, or hourly after an err_* refusal. */
export function configDue(cfg: StoredConfig | null, log: DeliveryLog, now: number): boolean {
  if (!cfg || cfg.triedAt == null || cfg.triedAt > now + CLOCK_SLACK_MS) return true;
  if (now - cfg.triedAt >= CONFIG_EVERY_MS) return true;
  const last = lastRecorded(log);
  return !!last && last.outcome === 'REFUSED' && last.why.startsWith('err_') && now - cfg.triedAt >= CONFIG_EARLY_MS;
}

export interface OebbDeps {
  fetch: typeof fetch;
  now: () => number;
  store: Store;
  locks: LockManager | null;
  timers: Timers;
  rng: () => number;
  online: () => boolean;
  /** The newest good Wiener Linien load from the network, for the peer rule; null when none. */
  peerOkAt: () => number | null;
}

export type PollResult =
  | { sent: false; reason: 'gate' | 'busy' | 'offline' | 'store'; nextAt: number }
  | { sent: true; delivery: Delivery; recorded: boolean; gate: GateResult; blocked: boolean; nextAt: number };

/** One classified answer before it is recorded; `null` when nothing may be recorded (offline). */
export interface Classified { delivery: Delivery | null; gate: GateResult }

const errName = (e: unknown): string => (e && typeof e === 'object' && typeof (e as { name?: unknown }).name === 'string' ? (e as { name: string }).name : '');

function wait(timers: Timers, ms: number): Promise<void> {
  return new Promise((resolve) => { timers.set(resolve, ms); });
}

/** A fetch cut off after CALL_TIMEOUT_MS; the body is read inside the same limit. */
async function timedFetch(deps: OebbDeps, url: string, init: RequestInit): Promise<{ status: number; text: string }> {
  const ctl = new AbortController();
  const timer = deps.timers.set(() => ctl.abort(), CALL_TIMEOUT_MS);
  try {
    const res = await deps.fetch(url, { ...init, signal: ctl.signal });
    const text = await res.text();
    return { status: res.status, text };
  } finally {
    deps.timers.clear(timer);
  }
}

/** Reads hafas_webapp_config.js once and caches the values; on any failure the cached or recorded values stay. */
export async function refreshConfig(deps: OebbDeps, prev: StoredConfig | null): Promise<StoredConfig> {
  const at = deps.now();
  const keep: StoredConfig = prev ?? { ...RECORDED_CONFIG, readAt: null, from: 'recorded', triedAt: null };
  let next: StoredConfig = { ...keep, triedAt: at };
  try {
    const r = await timedFetch(deps, OEBB_CONFIG_URL, { cache: 'no-store', mode: 'cors' });
    const cfg = r.status === 200 ? extractHafasConfig(r.text) : null;
    if (cfg) next = { ...cfg, readAt: at, from: 'live', triedAt: at };
  } catch {
    /* no answer: the cached or recorded values stay */
  }
  deps.store.setJson(KEYS.oebbConfig, next);
  return next;
}

/** An answer that came back but cannot be read (a field of an unexpected type): a refusal, never a transport failure. */
export const READ_ERROR_TOKEN = 'read_error';

/** The classification table of 4.5. */
export async function himSearch(deps: OebbDeps, cfg: HafasConfig, at: number): Promise<Classified> {
  const base = { at, items: null, capped: false, anomalies: [] as string[] };
  let r: { status: number; text: string };
  try {
    r = await timedFetch(deps, OEBB_GATE_URL, {
      method: 'POST',
      mode: 'cors',
      cache: 'no-store',
      headers: { 'Content-Type': 'application/json' },
      body: buildHimSearchRequest(cfg, at),
    });
  } catch (e) {
    return transportFailure(deps, base, at, e);
  }
  // the answer is read outside the transport try: a reader exception is about the answer, not the network
  const end = deps.now();
  const transport = { http: r.status, bytes: utf8Bytes(r.text), ms: end - at };
  if (r.status !== 200) {
    return { gate: 'refused', delivery: { ...base, ...transport, outcome: 'REFUSED', why: 'http_' + r.status } };
  }
  let read: ReturnType<typeof readHim>;
  try {
    read = readHim(r.text, HIM_MAX_NUM);
  } catch {
    return { gate: 'refused', delivery: { ...base, ...transport, outcome: 'REFUSED', why: READ_ERROR_TOKEN } };
  }
  if (read.outcome !== 'OK') return { gate: 'refused', delivery: { ...base, ...transport, outcome: 'REFUSED', why: read.why } };
  return {
    gate: 'ok',
    delivery: { ...base, ...transport, outcome: 'OK', why: '', items: read.items, capped: !!read.capped, anomalies: [...read.anomalies] },
  };
}

/** No answer: timeout, offline, or a TypeError while online (CORS, a block or the network; a page cannot tell which). */
function transportFailure(
  deps: OebbDeps, base: { at: number; items: null; capped: boolean; anomalies: string[] }, at: number, e: unknown,
): Classified {
  const end = deps.now();
  const transport = { http: null, bytes: null, ms: end - at };
  const peer = deps.peerOkAt();
  const peerOk = peer != null && end - peer <= PEER_OK_MS && end - peer >= -CLOCK_SLACK_MS;
  if (errName(e) === 'AbortError') {
    return peerOk
      ? { gate: 'refused', delivery: { ...base, ...transport, outcome: 'REFUSED', why: 'timeout_wl_ok' } }
      : { gate: 'transport', delivery: { ...base, ...transport, outcome: 'NO_ANSWER', why: 'timeout' } };
  }
  // offline: nothing was answered and nothing is recorded; the gate still counts the attempt
  if (!deps.online()) return { gate: 'transport', delivery: null };
  // a TypeError while online: CORS or a block, or a network failure; a page cannot tell which
  return peerOk
    ? { gate: 'refused', delivery: { ...base, ...transport, outcome: 'REFUSED', why: BLOCKED_TOKEN } }
    : { gate: 'transport', delivery: { ...base, ...transport, outcome: 'NO_ANSWER', why: 'fetch_failed' } };
}

/** The sequence of 4.4, run by whoever holds the lock. */
async function sequence(deps: OebbDeps, log: LocalLog, jitter: boolean): Promise<PollResult> {
  if (!deps.online()) return { sent: false, reason: 'offline', nextAt: readGate(deps.store, deps.now()).nextAt };
  let g: GateStamp = readGate(deps.store, deps.now());
  if (g.nextAt > deps.now()) return { sent: false, reason: 'gate', nextAt: g.nextAt };
  if (jitter) {
    await wait(deps.timers, Math.floor(deps.rng() * JITTER_MS));
    g = readGate(deps.store, deps.now());
    if (g.nextAt > deps.now()) return { sent: false, reason: 'gate', nextAt: g.nextAt };
  }
  log.sync();
  const start = deps.now();
  let cfg = readConfig(deps.store);
  const due = configDue(cfg, log.log, start);
  if (!writeGate(deps.store, aheadStamp(g, start, due ? 2 : 1))) return { sent: false, reason: 'store', nextAt: g.nextAt };
  if (due) cfg = await refreshConfig(deps, cfg);
  const reqAt = deps.now();
  const c = await himSearch(deps, cfg ?? RECORDED_CONFIG, reqAt);
  const end = deps.now();
  let recorded = false;
  if (c.delivery) recorded = log.record(c.delivery).recorded;
  const blocked = blockedStreak(log.log) >= BLOCKED_AFTER;
  const settled = settleGate(g, c.gate, reqAt, end, blocked && c.gate !== 'ok');
  writeGate(deps.store, settled);
  if (!c.delivery) return { sent: false, reason: 'offline', nextAt: settled.nextAt };
  return { sent: true, delivery: c.delivery, recorded, gate: c.gate, blocked, nextAt: settled.nextAt };
}

/**
 * One poll if the gate allows it. With Web Locks the lock is only taken when free: a second tab, or a reload while
 * a request is running, sends nothing. Never throws for network reasons.
 */
export async function pollOnce(deps: OebbDeps, log: LocalLog): Promise<PollResult> {
  if (deps.locks) {
    const r = await deps.locks.request(LOCK_NAME, { ifAvailable: true }, async (lock) => {
      if (!lock) return null;
      return sequence(deps, log, false);
    });
    return r ?? { sent: false, reason: 'busy', nextAt: readGate(deps.store, deps.now()).nextAt };
  }
  return sequence(deps, log, true);
}
