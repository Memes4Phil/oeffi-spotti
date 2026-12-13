// Loading the Wiener Linien window (website.md 1.1, 1.7, 2.1 and 9.4): the snapshot job's delivery log, read from
// the data branch. `no-cache` first, so the browser revalidates with the ETag; `force-cache` only after a failure
// that looks like no network (a tunnel), so a cached copy can still be shown, marked as such.
import type { DeliveryLog } from '../contract';
import { parseLog } from '../../../tools/snapshot/log.mjs';
import { utf8Bytes } from './storage';

/** The window is reloaded this often while the page is visible. */
export const RELOAD_MS = 150_000;
/** On becoming visible, the window is reloaded when the last load started at least this long ago. */
export const VISIBLE_RELOAD_MS = 60_000;
/** After failures the reload interval doubles up to this. */
export const MAX_BACKOFF_MS = 900_000;
export const SNAPSHOT_TIMEOUT_MS = 20_000;

export interface Timers {
  set(fn: () => void, ms: number): number;
  clear(id: number): void;
}

export type SnapshotLoad =
  | { ok: true; at: number; status: number; fromCache: boolean; unchanged: boolean; log: DeliveryLog | null; text: string | null; bytes: number | null }
  | { ok: false; at: number; status: number | null; why: string; offline: boolean };

/** The reload interval after `fails` consecutive failed loads: 150 s, 300 s, 600 s, then 15 min. */
export function reloadDelay(fails: number): number {
  if (fails <= 0) return RELOAD_MS;
  return Math.min(MAX_BACKOFF_MS, RELOAD_MS * 2 ** Math.min(fails, 10));
}

const isAbort = (e: unknown): boolean => !!e && typeof e === 'object' && (e as { name?: unknown }).name === 'AbortError';

/**
 * One GET of the window. `previousText` is the text of the window the page already holds: the same text again,
 * or an HTTP 304, is `unchanged`. Never throws.
 */
export async function fetchWindow(
  url: string,
  cache: RequestCache,
  deps: { fetch: typeof fetch; now: () => number; timers: Timers; timeoutMs?: number },
  previousText: string | null,
): Promise<SnapshotLoad> {
  const at = deps.now();
  const ctl = new AbortController();
  const timer = deps.timers.set(() => ctl.abort(), deps.timeoutMs ?? SNAPSHOT_TIMEOUT_MS);
  try {
    const res = await deps.fetch(url, { cache, mode: 'cors', signal: ctl.signal });
    if (res.status === 304 && previousText != null) {
      return { ok: true, at, status: 304, fromCache: cache === 'force-cache', unchanged: true, log: null, text: null, bytes: null };
    }
    if (res.status !== 200) return { ok: false, at, status: res.status, why: 'http_' + res.status, offline: false };
    const text = await res.text();
    if (previousText != null && text === previousText) {
      return { ok: true, at, status: 200, fromCache: cache === 'force-cache', unchanged: true, log: null, text: null, bytes: null };
    }
    const parsed = parseLog(text);
    if (!parsed.ok) return { ok: false, at, status: 200, why: parsed.why, offline: false };
    if (parsed.log.source !== 'wl') return { ok: false, at, status: 200, why: 'shape:source', offline: false };
    return { ok: true, at, status: 200, fromCache: cache === 'force-cache', unchanged: false, log: parsed.log, text, bytes: utf8Bytes(text) };
  } catch (e) {
    if (isAbort(e)) return { ok: false, at, status: null, why: 'timeout', offline: true };
    return { ok: false, at, status: null, why: 'network', offline: true };
  } finally {
    deps.timers.clear(timer);
  }
}

/** When the newest recorded poll of a window was made; -Infinity for a window without polls. */
export function newestPollAt(log: DeliveryLog): number {
  const last = log.polls[log.polls.length - 1];
  const t = last ? Date.parse(last.at) : NaN;
  return Number.isFinite(t) ? t : -Infinity;
}

/**
 * The page's copy of the window: the newest good load, the state of the last attempt, and when the next load is due.
 * `load` tries `no-cache`; when that fails like a missing network and the page holds no window yet, it tries the
 * browser's cache (`force-cache`) once. HTTP errors (404, 429 …) are never retried at once.
 */
export class SnapshotSource {
  text: string | null = null;
  log: DeliveryLog | null = null;
  bytes: number | null = null;
  loadedAt: number | null = null;          // the newest good load
  fromCache = false;
  networkOkAt: number | null = null;       // the newest good load from the network (for the ÖBB peer rule)
  loadError: string | null = null;         // the token of the last attempt when it failed
  lastStartAt: number | null = null;
  fails = 0;
  busy: Promise<SnapshotLoad> | null = null;

  constructor(
    readonly url: string,
    private readonly deps: { fetch: typeof fetch; now: () => number; timers: Timers; timeoutMs?: number },
  ) {}

  /** The earliest time a reload may start: 60 s after the last start, or the backoff after failures. */
  allowedAt(): number {
    if (this.lastStartAt == null) return -Infinity;
    return this.lastStartAt + (this.fails > 0 ? reloadDelay(this.fails) : VISIBLE_RELOAD_MS);
  }

  /** When the next periodic reload is due. */
  dueAt(): number {
    if (this.lastStartAt == null) return -Infinity;
    return this.lastStartAt + reloadDelay(this.fails);
  }

  /** Loads once; concurrent calls share the request. `online` false goes to the browser's cache directly. */
  load(online = true): Promise<SnapshotLoad> {
    if (this.busy) return this.busy;
    const run = async (): Promise<SnapshotLoad> => {
      this.lastStartAt = this.deps.now();
      let r = await fetchWindow(this.url, online ? 'no-cache' : 'force-cache', this.deps, this.text);
      if (!r.ok && r.offline && online && this.log == null) {
        const cached = await fetchWindow(this.url, 'force-cache', this.deps, this.text);
        if (cached.ok) r = cached;
      }
      this.settle(r);
      return r;
    };
    this.busy = run().finally(() => { this.busy = null; });
    return this.busy;
  }

  private settle(r: SnapshotLoad): void {
    if (!r.ok) {
      this.fails++;
      this.loadError = r.why;
      return;
    }
    this.fails = 0;
    this.loadError = null;
    this.loadedAt = r.at;
    this.fromCache = r.fromCache;
    if (!r.fromCache) this.networkOkAt = r.at;
    // an older copy (another CDN edge, cached up to 5 min) never rolls the picture back: the held window stays.
    // A rebase keeps the newest poll, so a newer window is never older by this measure.
    if (!r.unchanged && r.log && !(this.log && newestPollAt(r.log) < newestPollAt(this.log))) {
      this.log = r.log;
      this.text = r.text;
      this.bytes = r.bytes;
    }
  }
}
