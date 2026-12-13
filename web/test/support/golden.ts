// Test support for the views (website.md 9.3): the golden files of a tracked scenario as a RadarState, plausible
// source views, and a ViewContext that records what a view asked for. Only tracked scenarios are read here
// (fixtures/expected/<scenario>/); the ÖBB scenarios under fixtures/expected/oebb/ are never touched.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  DEFAULT_SETTINGS, REPO_URL, SNAPSHOT_URL,
  type ArtChoice, type ArtStyle, type ArtSubject, type BoardJson, type BoardNotice, type FeedEventJson, type IncidentJson,
  type JobInfo, type Lang, type RadarState, type RecordedPollView, type Route, type Settings, type SourceKey,
  type SourceStateJson, type SourceView, type StationInfo, type ViewContext,
} from '../../src/contract';

const EXPECTED = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'fixtures', 'expected');

export type GoldenFile = 'incidents.json' | 'events.json' | 'board.json' | 'health.json';

/** The scenario every helper uses unless told otherwise: one Wiener Linien answer of 2026-12-12, 16:57:38. */
export const DEFAULT_SCENARIO = 'pc-1657';
/** The board time of the default scenario, 2026-12-12T16:57:38+01:00: the default clock of the helpers. */
export const DEFAULT_NOW = Date.parse('2026-12-12T16:57:38.000+01:00');

const cache = new Map<string, unknown>();

/** One expected file of a tracked scenario, parsed (cached; treat it as read-only). */
export function golden<T = unknown>(scenario: string, file: GoldenFile): T {
  if (scenario.split(/[\\/]/).includes('oebb') || scenario.includes('..')) {
    throw new Error('golden() reads tracked scenarios only');
  }
  const p = path.join(EXPECTED, scenario, file);
  let v = cache.get(p);
  if (v === undefined) {
    v = JSON.parse(fs.readFileSync(p, 'utf8')) as unknown;
    cache.set(p, v);
  }
  return v as T;
}

/** The tracked scenarios with expected files, sorted; the ignored ÖBB folder is left out. */
export function trackedScenarios(): string[] {
  return fs.readdirSync(EXPECTED, { withFileTypes: true })
    .filter((d: { name: string; isDirectory(): boolean }) => d.isDirectory() && d.name !== 'oebb' && fs.existsSync(path.join(EXPECTED, d.name, 'board.json')))
    .map((d: { name: string }) => d.name)
    .sort();
}

interface HealthJson { polls: unknown[]; sources: SourceStateJson[] }

const ms = (iso: string | null | undefined): number | null => (iso == null ? null : Date.parse(iso));

const JOB: JobInfo = {
  version: '1.0.0',
  userAgent: `OeffiSpotti/1.0.0 (+${REPO_URL})`,
  cron: '3-58/5 * * * *',
  heartbeatMs: 600_000,
  repoSizeKb: 5120,
  error: null,
};

/** A plausible source state of the reducer: last answer OK at [okAt]. */
function stateAt(source: SourceKey, okAt: number): SourceStateJson {
  const at = new Date(okAt).toISOString();
  return {
    source, seeded: true, lastAttemptAt: at, lastOkAt: at, outcome: 'OK', why: '', consecutiveFails: 0, down: false,
    lastItemCount: source === 'wl' ? 113 : 24,
    prevCounts: source === 'wl' ? { aufzugsinfo: 8, fahrtreppeninfo: 26, stoerungkurz: 75, stoerunglang: 4 } : { him: 24 },
    holds: source === 'wl' ? { aufzugsinfo: 0, fahrtreppeninfo: 0, stoerungkurz: 0, stoerunglang: 0 } : { him: 0 },
  };
}

/** A FRESH source view at [now] with plausible times; [state] is the reducer's state when the scenario has one. */
function sourceAt(source: SourceKey, now: number, state: SourceStateJson | null, over: Partial<SourceView>): SourceView {
  const okAt = ms(state?.lastOkAt) ?? (source === 'wl' ? now - 120_000 : now - 20_000);
  const st = state ?? stateAt(source, okAt);
  const attemptAt = ms(st.lastAttemptAt) ?? okAt;
  const recent: RecordedPollView[] = [
    { at: attemptAt, outcome: 'OK', why: '', reason: source === 'wl' ? 'base' : 'all', n: st.lastItemCount, appeared: st.lastItemCount ?? 0, changed: 0, gone: 0 },
  ];
  const base: SourceView = source === 'wl'
    ? {
      source: 'wl', via: 'snapshot', freshness: 'FRESH', freshLimitMs: 1_500_000, state: st,
      lastAttemptAt: attemptAt, lastOkAt: okAt, why: null, partial: [], nextAt: now + 150_000, recent,
      snapshot: {
        url: SNAPSHOT_URL,
        loadedAt: now - 5_000, fromCache: false, loadError: null, writtenAt: attemptAt, windowFrom: attemptAt,
        bytes: 412_000, polls: 1, job: JOB,
      },
      storedBytes: null, configFrom: null, configReadAt: null,
    }
    : {
      source: 'oebb', via: 'browser', freshness: 'FRESH', freshLimitMs: 150_000, state: st,
      lastAttemptAt: attemptAt, lastOkAt: okAt, why: null, partial: [], nextAt: attemptAt + 60_000, recent,
      snapshot: null, storedBytes: 48_000, configFrom: 'recorded', configReadAt: now - 3_600_000,
    };
  return { ...base, ...over };
}

/** A FRESH source view with plausible times around DEFAULT_NOW; [over] replaces any field. */
export function fakeSource(source: SourceKey, over: Partial<SourceView> = {}): SourceView {
  return sourceAt(source, DEFAULT_NOW, null, over);
}

/** Feed order of the radar: at descending, then Wiener Linien before ÖBB, then id descending. */
function newestFirst(a: FeedEventJson, b: FeedEventJson): number {
  const t = Date.parse(b.at) - Date.parse(a.at);
  if (t !== 0) return t;
  if (a.source !== b.source) return a.source === 'wl' ? -1 : 1;
  return b.id - a.id;
}

/**
 * A RadarState from the golden files of a tracked scenario (default "pc-1657"). `now` defaults to the board's asOf;
 * the board is the scenario's as written; events are newest first; both sources FRESH unless overridden (the
 * reducer's state of a source comes from health.json when the scenario has it); `allFresh` defaults to both
 * freshness values being FRESH; `notice` defaults to NONE; no stations and no last visit unless given.
 */
export function fakeState(o: {
  scenario?: string; now?: number; wl?: Partial<SourceView>; oebb?: Partial<SourceView>; allFresh?: boolean;
  notice?: BoardNotice; lastVisitAt?: number | null; stations?: Record<string, StationInfo>;
} = {}): RadarState {
  const scenario = o.scenario ?? DEFAULT_SCENARIO;
  const board = golden<BoardJson>(scenario, 'board.json');
  const incidents = golden<IncidentJson[]>(scenario, 'incidents.json');
  const events = [...golden<FeedEventJson[]>(scenario, 'events.json')].sort(newestFirst);
  const health = golden<HealthJson>(scenario, 'health.json');
  const now = o.now ?? ms(board.asOf) ?? DEFAULT_NOW;
  const stateOf = (s: SourceKey): SourceStateJson | null => health.sources.find((x) => x.source === s) ?? null;
  const wl = sourceAt('wl', now, stateOf('wl'), o.wl ?? {});
  const oebb = sourceAt('oebb', now, stateOf('oebb'), o.oebb ?? {});
  const byId = new Map(incidents.map((i) => [i.id, i]));
  return {
    now,
    version: 1,
    board,
    events,
    incident: (id) => byId.get(id) ?? null,
    incidentByKey: (key) => {
      let best: IncidentJson | null = null;
      for (const i of incidents) {
        if (i.key === key && (best == null || Date.parse(i.times.firstSeen) > Date.parse(best.times.firstSeen))) best = i;
      }
      return best;
    },
    eventsOf: (incidentId) => events.filter((e) => e.incidentId === incidentId).reverse(),
    health: { wl, oebb },
    allFresh: o.allFresh ?? (wl.freshness === 'FRESH' && oebb.freshness === 'FRESH'),
    notice: o.notice ?? { kind: 'NONE' },
    stations: o.stations ?? {},
    lastVisitAt: o.lastVisitAt ?? null,
  };
}

/**
 * A ViewContext for tests. Every method call is recorded in `calls` as the method name, a colon, and the JSON of
 * each argument joined by commas: `setUi:"now.open.NOW",false`, `navigate:{"name":"more"}`, `refresh:`.
 * It also acts: setUi changes `ui`, setSetting changes `settings`, navigate changes `route`, copy resolves true.
 * art(slot) is stable per slot: the first subject in the style of the setting ("random" draws blocks); nextArt
 * moves the slot to the next subject of the list.
 */
export function fakeCtx(o: { route?: Route; lang?: Lang; now?: number; settings?: Partial<Settings>; ui?: Record<string, unknown> } = {}):
  ViewContext & { readonly calls: string[] } {
  const calls: string[] = [];
  const record = (name: string, ...args: unknown[]): void => {
    calls.push(`${name}:${args.map((a) => (a === undefined ? 'undefined' : JSON.stringify(a))).join(',')}`);
  };
  let route: Route = o.route ?? { name: 'now' };
  const ui: Record<string, unknown> = { ...(o.ui ?? {}) };
  const settings: Settings = { ...DEFAULT_SETTINGS, ...(o.settings ?? {}) };
  const slots = new Map<string, ArtChoice>();
  const styleOf = (): ArtStyle => (settings.artStyle === 'lines' ? 'lines' : 'blocks');
  const art = (slot: string, subjects: readonly ArtSubject[]): ArtChoice => {
    let c = slots.get(slot);
    if (!c || !subjects.includes(c.subject)) {
      c = { subject: subjects[0] ?? 'logo', style: styleOf() };
      slots.set(slot, c);
    }
    return c;
  };
  return {
    calls,
    get route() { return route; },
    lang: o.lang ?? 'de',
    now: o.now ?? DEFAULT_NOW,
    get settings() { return settings; },
    get ui() { return ui; },
    setUi(key, value) {
      record('setUi', key, value);
      ui[key] = value;
    },
    setSetting(key, value) {
      record('setSetting', key, value);
      settings[key] = value;
    },
    navigate(r) {
      record('navigate', r);
      route = r;
    },
    refresh() {
      record('refresh');
    },
    copy(text) {
      record('copy', text);
      return Promise.resolve(true);
    },
    toast(text) {
      record('toast', text);
    },
    art(slot, subjects) {
      record('art', slot, subjects);
      return art(slot, subjects);
    },
    nextArt(slot, subjects) {
      record('nextArt', slot, subjects);
      const cur = art(slot, subjects);
      const i = subjects.indexOf(cur.subject);
      slots.set(slot, { subject: subjects[(i + 1) % subjects.length] ?? cur.subject, style: styleOf() });
    },
    clearLocalData() {
      record('clearLocalData');
    },
  };
}
