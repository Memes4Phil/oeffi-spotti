// The site's data layer (website.md 2, 4 and 5.8): one reducer per source, never merged.
// - Wiener Linien: the snapshot job's window, folded into a fresh Engine on load; later loads apply only the polls
//   after the newest one already applied, unless the window was rebased (its first poll changed): then it refolds.
// - ÖBB: this browser's own delivery log, folded on load; every poll this browser makes is recorded and applied.
// Board, feed and lookups are the shared projection (model-json.mjs) over the incidents and events of both engines.
import {
  DEFAULT_SETTINGS, SNAPSHOT_URL,
  type BoardJson, type DeliveryLog, type FeedEventJson, type Freshness, type IncidentJson, type PageSignals, type Radar,
  type RadarOptions, type RadarState, type RecordedPollView, type RefreshResult, type Settings, type SnapshotInfo,
  type SourceKey, type SourceView, type StationInfo,
} from '../contract';
import { Engine, type EngineIncident } from '../../../tools/golden/engine.mjs';
import { boardOutOf, eventOut, incidentOut, sourceStateOut, stationsOf } from '../../../tools/golden/model-json.mjs';
import { foldInputs } from '../../../tools/snapshot/log.mjs';
import { boardNotice, OEBB_FRESH_MS, oebbFreshness, partialOf, WL_FRESH_MS, wlFreshness } from './freshness';
import { BLOCKED_AFTER, BLOCKED_TOKEN, blockedStreak, LocalLog, type StorageMode } from './localLog';
import { pollOnce, readConfig, type OebbDeps, type PollResult } from './oebbClient';
import { readGate, writeGate } from './oebbGate';
import { loadSettings, patchSettings, sameSettings, saveSettings } from './settings';
import { SnapshotSource, type Timers } from './snapshot';
import { KEYS, openStorageInfo, Store } from './storage';

/** The radar re-emits this often while visible, so freshness follows the clock. */
export const TICK_MS = 15_000;
/** ÖBB cadence while the visitor is active, and after IDLE_AFTER_MS without input. */
export const OEBB_ACTIVE_MS = 60_000;
export const OEBB_IDLE_MS = 120_000;
export const IDLE_AFTER_MS = 900_000;
/** lastVisitAt is stored when the page hides after being visible at least this long. */
export const VISIT_MIN_MS = 10_000;
/** After another tab held the ÖBB lock, the next try waits at least this long. */
export const BUSY_RETRY_MS = 5_000;
/** The ÖBB reason (Mehr, "Grund") when ÖBB is off because this browser keeps no site data. */
export const NO_STORAGE_TOKEN = 'no_storage';

/**
 * The least wait before the next ÖBB try after an attempt. Never 0 when nothing was settled: another tab's lock
 * (its stamp decides), a stamp that could not be written (full or broken storage), or an exception would
 * otherwise be retried at once, in a loop.
 */
export function retryDelay(r: PollResult | null): number {
  if (r == null) return OEBB_ACTIVE_MS;
  if (r.sent) return 0;
  if (r.reason === 'busy') return BUSY_RETRY_MS;
  if (r.reason === 'store') return OEBB_ACTIVE_MS;
  return 0;
}

/** Where this browser keeps its ÖBB log, for Mehr; not in the contract (see the area C report). */
export interface OebbStorageNote { mode: StorageMode; dropped: string | null }
export type OebbSourceView = SourceView & { storage: OebbStorageNote };

// ---------- one engine per source ----------

const samePoll = (a: unknown, b: unknown): boolean => JSON.stringify(a) === JSON.stringify(b);

/**
 * A source's engine and the log it was folded from. `update` applies only the polls after the newest applied one
 * when the new log continues the old one (same first poll, the old newest poll still in place); otherwise it
 * refolds into a fresh Engine. A reducer exception leaves no engine and the token "reduce_error".
 */
export class SourceFold {
  engine: Engine | null = null;
  error: string | null = null;
  private log: DeliveryLog | null = null;
  /** Grows with every change of the engine. */
  version = 0;

  update(log: DeliveryLog): 'none' | 'incremental' | 'refold' | 'error' {
    // the same log object again: nothing new, and a fold that failed would only fail again (the reducer is pure)
    if (log === this.log && (this.engine || this.error)) return 'none';
    try {
      const old = this.log;
      if (this.engine && old && continues(old, log)) {
        if (log.polls.length === old.polls.length) {
          this.log = log;
          return 'none';
        }
        const after = Date.parse(old.polls[old.polls.length - 1].at);
        for (const p of foldInputs(log, after)) this.engine.apply(p);
        this.log = log;
        this.error = null;
        this.version++;
        return 'incremental';
      }
      const eng = new Engine();
      for (const p of foldInputs(log)) eng.apply(p);
      this.engine = eng;
      this.log = log;
      this.error = null;
      this.version++;
      return 'refold';
    } catch {
      this.engine = null;
      this.log = log;
      this.error = 'reduce_error';
      this.version++;
      return 'error';
    }
  }

  reset(): void {
    this.engine = null;
    this.log = null;
    this.error = null;
    this.version++;
  }
}

function continues(old: DeliveryLog, next: DeliveryLog): boolean {
  const n = old.polls.length;
  if (n === 0 || next.polls.length < n) return false;
  if (next.polls[n - 1].at !== old.polls[n - 1].at) return false;
  return samePoll(next.polls[0], old.polls[0]);
}

// ---------- projections ----------

/** Feed order: at descending, then Wiener Linien before ÖBB, then id descending. */
export function newestFirst(a: FeedEventJson, b: FeedEventJson): number {
  const t = Date.parse(b.at) - Date.parse(a.at);
  if (t !== 0) return t;
  if (a.source !== b.source) return a.source === 'wl' ? -1 : 1;
  return b.id - a.id;
}

const recentCache = new WeakMap<DeliveryLog, RecordedPollView[]>();

/** The newest recorded polls of a log, newest first, with appeared, changed and gone counts. */
export function recentOf(log: DeliveryLog | null, max = 20): RecordedPollView[] {
  if (!log) return [];
  const hit = max === 20 ? recentCache.get(log) : undefined;
  if (hit) return hit;
  const out = computeRecent(log).slice(-max).reverse();
  if (max === 20) recentCache.set(log, out);
  return out;
}

function computeRecent(log: DeliveryLog): RecordedPollView[] {
  const known = new Set<string>();
  const out: RecordedPollView[] = [];
  for (const p of log.polls) {
    let appeared = 0;
    let changed = 0;
    if (p.outcome === 'OK') {
      if (p.reason === 'base') {
        known.clear();
        appeared = p.set.length;
      } else {
        for (const [id] of p.set) {
          if (known.has(id)) changed++;
          else appeared++;
        }
      }
      for (const id of p.gone) known.delete(id);
      for (const [id] of p.set) known.add(id);
    }
    out.push({ at: Date.parse(p.at), outcome: p.outcome, why: p.why, reason: p.reason, n: p.n, appeared, changed, gone: p.gone.length });
  }
  return out;
}

const msOf = (iso: string | null | undefined): number | null => {
  if (iso == null) return null;
  const t = Date.parse(iso);
  return Number.isFinite(t) ? t : null;
};

interface Projection {
  key: string;
  events: FeedEventJson[];
  byId: Map<string, { i: EngineIncident; eng: Engine }>;
  byKey: Map<string, { i: EngineIncident; eng: Engine }[]>;
  eventsByIncident: Map<string, FeedEventJson[]>;
  json: Map<string, IncidentJson>;
  stations: Record<string, StationInfo>;
  incidents: EngineIncident[];
}

function project(engines: Engine[], key: string): Projection {
  const events = engines.flatMap((e) => e.events.map(eventOut)).sort(newestFirst);
  const byId = new Map<string, { i: EngineIncident; eng: Engine }>();
  const byKey = new Map<string, { i: EngineIncident; eng: Engine }[]>();
  const incidents: EngineIncident[] = [];
  for (const eng of engines) {
    for (const i of eng.incidents) {
      incidents.push(i);
      if (!byId.has(i.id)) byId.set(i.id, { i, eng });
      const list = byKey.get(i.key) ?? [];
      list.push({ i, eng });
      byKey.set(i.key, list);
    }
  }
  const eventsByIncident = new Map<string, FeedEventJson[]>();
  for (let k = events.length - 1; k >= 0; k--) {
    const e = events[k];
    if (e.incidentId == null) continue;
    const list = eventsByIncident.get(e.incidentId) ?? [];
    list.push(e);
    eventsByIncident.set(e.incidentId, list);
  }
  return { key, events, byId, byKey, eventsByIncident, json: new Map(), stations: stationsOf(engines), incidents };
}

// ---------- the page ----------

function browserPage(): PageSignals {
  const g = globalThis as { document?: Document; window?: Window; navigator?: Navigator };
  const d = g.document;
  const w = g.window;
  if (!d || !w) {
    return { visible: () => true, online: () => true, onVisibility: () => () => {}, onOnline: () => () => {}, onStorage: () => () => {} };
  }
  return {
    visible: () => d.visibilityState !== 'hidden',
    online: () => g.navigator?.onLine !== false,
    onVisibility(listener) {
      d.addEventListener('visibilitychange', listener);
      return () => d.removeEventListener('visibilitychange', listener);
    },
    onOnline(listener) {
      w.addEventListener('online', listener);
      w.addEventListener('offline', listener);
      return () => {
        w.removeEventListener('online', listener);
        w.removeEventListener('offline', listener);
      };
    },
    onStorage(listener) {
      const h = (e: StorageEvent): void => listener(e.key);
      w.addEventListener('storage', h);
      return () => w.removeEventListener('storage', h);
    },
  };
}

const defaultTimers: Timers = {
  set: (fn, ms) => globalThis.setTimeout(fn, ms) as unknown as number,
  clear: (id) => globalThis.clearTimeout(id),
};

const SOURCES: readonly SourceKey[] = ['wl', 'oebb'];

/** Internal options for tests; production uses the defaults. */
export interface RadarInternals { rng?: () => number }

export function createRadar(opts: RadarOptions & RadarInternals = {}): Radar {
  const now = opts.now ?? (() => Date.now());
  const fetchFn: typeof fetch = opts.fetch ?? ((input, init) => globalThis.fetch(input, init));
  const timers = opts.timers ?? defaultTimers;
  const opened = openStorageInfo(opts.storage);
  const store = new Store(opened.storage);
  const locks: LockManager | null = 'locks' in opts
    ? opts.locks ?? null
    : (globalThis as { navigator?: Navigator }).navigator?.locks ?? null;
  const page = opts.page ?? browserPage();
  const rng = opts.rng ?? (() => Math.random());
  // 'synthetic' answers come only through the fetch that dev.ts supplies; without one ÖBB stays off.
  // Without a storage that outlives the page (site data blocked) the gate stamp is lost on a reload and not shared
  // between tabs, so the once-a-minute limit cannot hold: ÖBB stays off, with the token NO_STORAGE_TOKEN.
  const oebbMode = !opened.persistent ? 'off' : opts.oebb === 'synthetic' && !opts.fetch ? 'off' : opts.oebb ?? 'live';
  const snapshotUrl = opts.snapshotUrl ?? SNAPSHOT_URL;

  let settings: Settings = loadSettings(store);
  const storedVisit = Number(store.get(KEYS.lastVisitAt));
  let lastVisitAt: number | null = Number.isFinite(storedVisit) && storedVisit > 0 ? storedVisit : null;

  const snapshot = new SnapshotSource(snapshotUrl, { fetch: fetchFn, now, timers });
  const wl = new SourceFold();
  const oebb = new SourceFold();
  const localLog = new LocalLog(store, now);

  const listeners = new Set<() => void>();
  let version = 0;
  let cached: RadarState | null = null;
  let proj: Projection | null = null;
  let running = false;
  let visible = false;
  let visibleSince = 0;
  let lastActivityAt = 0;
  let oebbBusy: Promise<PollResult | null> | null = null;
  let wlTimer: number | null = null;
  let oebbTimer: number | null = null;
  let tickTimer: number | null = null;
  let unsubs: (() => void)[] = [];

  const oebbEnabled = (): boolean => oebbMode !== 'off' && settings.oebbLive;

  const deps: OebbDeps = {
    fetch: fetchFn, now, store, locks, timers, rng,
    online: () => page.online(),
    peerOkAt: () => snapshot.networkOkAt,
  };

  // ---------- emitting ----------
  function notify(): void {
    for (const l of [...listeners]) {
      try {
        l();
      } catch {
        /* a listener's failure is its own */
      }
    }
  }
  function changed(): void {
    version++;
    cached = null;
    notify();
  }

  // ---------- the state ----------
  function projection(): Projection {
    const key = `${wl.version}:${oebb.version}`;
    if (proj && proj.key === key) return proj;
    const engines = [wl.engine, oebb.engine].filter((e): e is Engine => e != null);
    proj = project(engines, key);
    return proj;
  }

  function snapshotInfo(): SnapshotInfo {
    const log = snapshot.log;
    return {
      url: snapshotUrl,
      loadedAt: snapshot.loadedAt,
      fromCache: snapshot.fromCache,
      loadError: snapshot.loadError,
      writtenAt: msOf(log?.writtenAt),
      windowFrom: log && log.polls.length ? msOf(log.polls[0].at) : null,
      bytes: snapshot.bytes,
      polls: log ? log.polls.length : 0,
      job: log?.job ?? null,
    };
  }

  function wlView(t: number): SourceView {
    const st = wl.engine ? sourceStateOut(wl.engine, 'wl') : null;
    const snap = snapshotInfo();
    const freshness: Freshness = wl.error ? 'LOAD_FAILED' : wlFreshness(st, snap, t);
    const why = wl.error ?? (freshness === 'LOAD_FAILED' ? snap.loadError : st?.why || null);
    const due = snapshot.dueAt();
    return {
      source: 'wl', via: 'snapshot', freshness, freshLimitMs: WL_FRESH_MS, state: st,
      lastAttemptAt: msOf(st?.lastAttemptAt), lastOkAt: msOf(st?.lastOkAt), why, partial: partialOf(st),
      nextAt: Number.isFinite(due) ? due : null, recent: recentOf(snapshot.log), snapshot: snap,
      storedBytes: null, configFrom: null, configReadAt: null,
    };
  }

  function oebbView(t: number): OebbSourceView {
    const st = oebb.engine ? sourceStateOut(oebb.engine, 'oebb') : null;
    const enabled = oebbEnabled();
    const blocked = blockedStreak(localLog.log) >= BLOCKED_AFTER;
    const freshness: Freshness = enabled && oebb.error ? 'LOAD_FAILED' : oebbFreshness(st, t, { enabled, blocked });
    const why = freshness === 'LOAD_FAILED' ? oebb.error
      : freshness === 'BLOCKED' ? BLOCKED_TOKEN
        : freshness === 'OFF' ? (opened.persistent ? null : NO_STORAGE_TOKEN) : st?.why || null;
    const gate = readGate(store, t);
    const cfg = readConfig(store);
    return {
      source: 'oebb', via: 'browser', freshness, freshLimitMs: OEBB_FRESH_MS, state: st,
      lastAttemptAt: msOf(st?.lastAttemptAt), lastOkAt: msOf(st?.lastOkAt), why, partial: partialOf(st),
      nextAt: gate.nextAt > 0 ? gate.nextAt : null, recent: recentOf(localLog.log), snapshot: null,
      storedBytes: localLog.log.polls.length ? localLog.bytes : null,
      configFrom: cfg ? cfg.from : null, configReadAt: cfg?.readAt ?? null,
      storage: { mode: localLog.mode, dropped: localLog.dropped },
    };
  }

  function build(t: number): RadarState {
    const p = projection();
    const board: BoardJson = boardOutOf(p.incidents, t);
    const health = { wl: wlView(t), oebb: oebbView(t) as SourceView };
    const allFresh = health.wl.freshness === 'FRESH' && health.oebb.freshness === 'FRESH';
    const notice = boardNotice(board, health.wl.freshness, health.oebb.freshness);
    const json = (x: { i: EngineIncident; eng: Engine }): IncidentJson => {
      let j = p.json.get(x.i.id);
      if (!j) {
        j = incidentOut(x.i, x.eng);
        p.json.set(x.i.id, j);
      }
      return j;
    };
    const visitAt = lastVisitAt;
    return {
      now: t,
      version,
      board,
      events: p.events,
      incident(id) {
        const x = p.byId.get(id);
        return x ? json(x) : null;
      },
      incidentByKey(key) {
        let best: IncidentJson | null = null;
        for (const x of p.byKey.get(key) ?? []) {
          const j = json(x);
          if (!best || Date.parse(j.times.firstSeen) > Date.parse(best.times.firstSeen)) best = j;
        }
        return best;
      },
      eventsOf(incidentId) {
        return p.eventsByIncident.get(incidentId) ?? [];
      },
      health,
      allFresh,
      notice,
      stations: p.stations,
      lastVisitAt: visitAt,
    };
  }

  function state(): RadarState {
    const t = now();
    if (cached && cached.version === version && t === cached.now) return cached;
    cached = build(t);
    return cached;
  }

  // ---------- Wiener Linien ----------
  function clearWl(): void {
    if (wlTimer != null) timers.clear(wlTimer);
    wlTimer = null;
  }
  function scheduleWl(): void {
    clearWl();
    if (!running || !visible) return;
    const due = snapshot.dueAt();
    wlTimer = timers.set(() => { void loadWl(); }, Math.max(0, (Number.isFinite(due) ? due : now()) - now()));
  }
  async function loadWl(): Promise<void> {
    if (!running) return;
    clearWl();
    if (!page.online() && snapshot.log) {
      // no network and a window in hand: nothing to try; the online event or the next round reloads
      wlTimer = timers.set(() => { void loadWl(); }, snapshot.dueAt() > now() ? snapshot.dueAt() - now() : 150_000);
      return;
    }
    const r = await snapshot.load(page.online());
    if (!running) return;
    if (r.ok && snapshot.log) wl.update(snapshot.log);
    changed();
    scheduleWl();
  }

  // ---------- ÖBB ----------
  function clearOebb(): void {
    if (oebbTimer != null) timers.clear(oebbTimer);
    oebbTimer = null;
  }
  function scheduleOebb(minDelay = 0): void {
    clearOebb();
    if (!running || !visible || !oebbEnabled() || oebbBusy) return;
    const t = now();
    const g = readGate(store, t);
    const cadence = t - lastActivityAt >= IDLE_AFTER_MS ? OEBB_IDLE_MS : OEBB_ACTIVE_MS;
    const at = Math.max(g.nextAt, g.lastStartAt != null ? g.lastStartAt + cadence : -Infinity, t + minDelay);
    oebbTimer = timers.set(() => { void attemptOebb(); }, Math.max(0, at - t));
  }
  function attemptOebb(): Promise<PollResult | null> {
    if (oebbBusy) return oebbBusy;
    if (!running || !visible || !oebbEnabled() || !page.online()) return Promise.resolve(null);
    clearOebb();
    const run = async (): Promise<PollResult | null> => {
      let r: PollResult | null = null;
      try {
        r = await pollOnce(deps, localLog);
      } catch {
        r = null; // the write-ahead stamp keeps the gate shut; nothing else to undo
      }
      if (running) {
        if (localLog.log.polls.length) oebb.update(localLog.log);
        else if (oebb.engine || oebb.error) oebb.reset();
        changed();
      }
      return r;
    };
    const job = run().then((r) => {
      oebbBusy = null;
      scheduleOebb(retryDelay(r));
      return r;
    });
    oebbBusy = job;
    return job;
  }

  // ---------- the page ----------
  function startTick(): void {
    if (tickTimer != null) return;
    const loop = (): void => {
      tickTimer = timers.set(() => {
        tickTimer = null;
        if (!running || !visible) return;
        cached = null;
        notify();
        loop();
      }, TICK_MS);
    };
    loop();
  }
  function stopTick(): void {
    if (tickTimer != null) timers.clear(tickTimer);
    tickTimer = null;
  }

  function becameVisible(): void {
    const t = now();
    visibleSince = t;
    lastActivityAt = t;
    startTick();
    if (t >= snapshot.allowedAt()) void loadWl();
    else scheduleWl();
    scheduleOebb();
    changed();
  }
  function becameHidden(): void {
    const t = now();
    stopTick();
    clearWl();
    clearOebb();
    if (t - visibleSince >= VISIT_MIN_MS) store.set(KEYS.lastVisitAt, String(t));
  }
  function onVisibility(): void {
    const v = page.visible();
    if (v === visible || !running) return;
    visible = v;
    if (v) becameVisible();
    else becameHidden();
  }
  function onOnline(): void {
    if (!running) return;
    if (page.online() && visible) {
      const offlineFailure = snapshot.loadError === 'network' || snapshot.loadError === 'timeout';
      if (snapshot.log == null || offlineFailure) void loadWl();
      scheduleOebb();
    }
    changed();
  }
  function onStorage(key: string | null): void {
    if (!running) return;
    let dirty = false;
    if (key === null || key === KEYS.oebbLog) {
      if (localLog.sync()) {
        if (localLog.log.polls.length) oebb.update(localLog.log);
        else oebb.reset();
        dirty = true;
      }
    }
    if (key === null || key === KEYS.settings) {
      const s = loadSettings(store);
      if (!sameSettings(s, settings)) {
        settings = s;
        dirty = true;
      }
    }
    if (key === null || key === KEYS.oebbGate || key === KEYS.settings) {
      if (oebbEnabled()) scheduleOebb();
      else clearOebb();
      dirty = true;
    }
    if (dirty) changed();
  }

  // ---------- the interface ----------
  const radar: Radar = {
    start() {
      if (running) return;
      running = true;
      const t = now();
      visible = page.visible();
      visibleSince = t;
      lastActivityAt = t;
      unsubs = [page.onVisibility(onVisibility), page.onOnline(onOnline), page.onStorage(onStorage)];
      localLog.sync();
      if (localLog.log.polls.length) oebb.update(localLog.log);
      changed();
      void loadWl();
      if (visible) {
        startTick();
        scheduleOebb();
      }
    },
    stop() {
      running = false;
      for (const u of unsubs) u();
      unsubs = [];
      stopTick();
      clearWl();
      clearOebb();
    },
    state,
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    async refresh(): Promise<RefreshResult> {
      const t = now();
      lastActivityAt = t;
      const waits: RefreshResult['waits'] = [];
      const jobs: Promise<unknown>[] = [];
      if (snapshot.busy) jobs.push(snapshot.busy);
      else if (t >= snapshot.allowedAt()) jobs.push(loadWl());
      else waits.push({ source: 'wl', until: snapshot.allowedAt() });
      let oebbJob: Promise<PollResult | null> | null = null;
      if (oebbEnabled() && page.online()) {
        const g = readGate(store, t);
        if (oebbBusy) oebbJob = oebbBusy;
        else if (g.nextAt > t) waits.push({ source: 'oebb', until: g.nextAt });
        else oebbJob = attemptOebb();
      }
      if (oebbJob) jobs.push(oebbJob);
      await Promise.all(jobs);
      if (oebbJob) {
        const r = await oebbJob;
        if (r && !r.sent && (r.reason === 'gate' || r.reason === 'busy') && r.nextAt > t) waits.push({ source: 'oebb', until: r.nextAt });
      }
      waits.sort((a, b) => SOURCES.indexOf(a.source) - SOURCES.indexOf(b.source));
      return { waits };
    },
    settings() {
      return { ...settings };
    },
    setSettings(patch) {
      const next = patchSettings(settings, patch);
      if (sameSettings(next, settings)) return;
      const was = oebbEnabled();
      settings = next;
      saveSettings(store, next);
      if (oebbEnabled() !== was) {
        if (oebbEnabled()) scheduleOebb();
        else clearOebb();
      }
      changed();
    },
    clearLocalData() {
      const t = now();
      // the rate limit is not this browser's data: it survives, so a clear never allows an early request
      const gate = readGate(store, t);
      store.clearOwn();
      if (gate.nextAt > t) writeGate(store, gate);
      localLog.clear();
      oebb.reset();
      settings = { ...DEFAULT_SETTINGS };
      lastVisitAt = null;
      changed();
      scheduleOebb();
    },
    noteActivity() {
      const t = now();
      const wasIdle = t - lastActivityAt >= IDLE_AFTER_MS;
      lastActivityAt = t;
      if (wasIdle) scheduleOebb();
    },
  };
  return radar;
}
