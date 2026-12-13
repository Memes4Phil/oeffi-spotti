// The one file shared by all writer areas of phase 3 (.local/design/website.md, section 9.1).
// It holds the types that cross an area boundary, four tiny pure helpers (h, textOf, findAll for views;
// hrefOf, parseHash for routes) and a few constants. No writer edits it; changes go through the main session.

declare global {
  /** Short commit hash of the build, or "local" (set in vite.config.ts). */
  const __BUILD__: string;
}

// ---------- 1. The golden model: the JSON that tools/golden writes (incidents.md sections 1 and 4) ----------

/** ISO-8601 with milliseconds and the Vienna offset, e.g. "2026-12-12T21:23:18.482+01:00". */
export type Iso = string;
export type SourceKey = 'wl' | 'oebb';
export type Operator = 'WL' | 'OEBB';
export type Kind = 'LINE' | 'STOP' | 'RAIL' | 'LIFT' | 'ESCALATOR';
export type Category = 'DISRUPTION' | 'WORKS' | 'FACILITY';
export type Status = 'SUSPECTED' | 'ACTIVE' | 'PLANNED' | 'RESOLVED';
export type Scope = 'LOCAL' | 'TOUCHES' | 'ELSEWHERE' | 'UNKNOWN';
export type Severity = 'INFO' | 'WARNING' | 'SEVERE';
export type Cause =
  | 'UNKNOWN_CAUSE' | 'OTHER_CAUSE' | 'TECHNICAL_PROBLEM' | 'STRIKE' | 'DEMONSTRATION' | 'ACCIDENT'
  | 'HOLIDAY' | 'WEATHER' | 'MAINTENANCE' | 'CONSTRUCTION' | 'POLICE_ACTIVITY' | 'MEDICAL_EMERGENCY';
export type Effect =
  | 'NO_SERVICE' | 'REDUCED_SERVICE' | 'SIGNIFICANT_DELAYS' | 'DETOUR' | 'ADDITIONAL_SERVICE' | 'MODIFIED_SERVICE'
  | 'OTHER_EFFECT' | 'UNKNOWN_EFFECT' | 'STOP_MOVED' | 'NO_EFFECT' | 'ACCESSIBILITY_ISSUE';
export type EndEvidence = 'SOURCE_STATUS' | 'ABSENT_AFTER_STATED_END' | 'GAP_SUPERSEDED' | 'ABSENT_2';
export type FirstSeenKind = 'LIVE' | 'CATCH_UP' | 'BASELINE';
export type PartType = 'MESSAGE' | 'DISPLAY' | 'DEVICE' | 'HIM';
export type LinkRule = 'FOUNDER' | 'L1' | 'L1G' | 'L2' | 'L3';
export type FeedType =
  | 'NEW' | 'UPDATED' | 'ENDED' | 'REOPENED' | 'STARTED' | 'MISSED' | 'BASELINE' | 'SOURCE_DOWN' | 'SOURCE_BACK';
export type Audience = 'MAIN' | 'QUIET' | 'SYSTEM' | 'HIDDEN';
export type SectionId = 'NOW' | 'PLANNED' | 'FACILITIES' | 'LONG_RUNNING';
export type FeedFilter = 'ALL' | 'DISRUPTIONS' | 'PLANNED' | 'FACILITIES';
/** Outcome of a poll row; PARTIAL is set by the reducer (held category or capped answer). */
export type PollOutcome = 'OK' | 'PARTIAL' | 'REFUSED' | 'NO_ANSWER' | 'SKIPPED' | 'CANCELLED';

export interface LineRef { id: number | null; name: string; type: string | null }
export interface SourceText { lang: 'de'; title: string | null; body: string | null; headRawId: string | null }
export interface ExpectedEnd {
  kind: 'UNKNOWN' | 'NOT_FORESEEABLE' | 'AT';
  at: Iso | null;
  precision: 'MINUTE' | 'DAY' | 'YEAR' | null;
  from: string | null;
  raw: string | null;
}
export interface PartJson {
  id: string; key: string; type: PartType;
  link: { rule: LinkRule; pollAt: Iso; evidence: Record<string, unknown> | null };
  open: boolean; line: string | null; text: SourceText;
  category: Category; effect: Effect; effectRule: string | null; severity: Severity;
  stops: number[]; copies: number; statedStart: Iso | null; displayUntil: Iso | null;
  firstSeen: Iso; lastSeen: Iso; firstAbsent: Iso | null;
  end: { at: Iso; evidence: EndEvidence; statedEnd: Iso | null } | null;
}
export interface SourceRefJson {
  feed: 'wl.trafficInfoList' | 'oebb.HimSearch'; category: string; rawId: string; part: string;
  role: string; n: number; firstSeen: Iso; lastSeen: Iso; present: boolean;
}
export interface TimelineJson {
  at: Iso; type: string; rawId: string | null; part: string | null; n: number | null; sourceAt: Iso | null;
  rule: string | null; evidence: string | null; facets: string[] | null; text: SourceText | null;
}
export interface IncidentJson {
  id: string; key: string; rulesVersion: number;
  operator: Operator; kind: Kind; category: Category; status: Status; longRunning: boolean; scope: Scope;
  cause: Cause; causeRaw: Record<string, unknown> | null;
  effect: Effect; effectRule: string | null; severity: Severity;
  title: string; lines: LineRef[]; stops: number[]; stations: { extId: string; inVienna: boolean }[];
  activePeriod: { start: Iso | null; end: Iso | null };
  expectedEnd: ExpectedEnd; displayUntil: Iso | null; followUp: number; text: SourceText;
  parts: PartJson[]; sources: SourceRefJson[];
  times: { statedStart: Iso | null; sourceCreated: Iso | null; firstSeen: Iso; notified: Iso | null };
  firstSeenDetail: { kind: FirstSeenKind; previousOkPoll: Iso | null; pollGapMs: number | null };
  end: { confirmedAt: Iso; evidence: EndEvidence; statedEnd: Iso | null; lastSeen: Iso; firstAbsent: Iso | null } | null;
  extra: Record<string, unknown>;
  timeline: TimelineJson[];
}
/** The detail of a feed event; which fields exist depends on the type (incidents.md section 4). */
export interface FeedDetail {
  lagMs?: number | null; pollGapMs?: number | null;                                        // NEW
  facets?: string[]; from?: Record<string, string | number | null>; to?: Record<string, string | number | null>; // UPDATED
  evidence?: EndEvidence; endedBetween?: [Iso, Iso]; statedEnd?: Iso | null;              // ENDED (statedEnd also MISSED)
  incidents?: number; rawItems?: number;                                                   // BASELINE
  why?: string; fails?: number;                                                            // SOURCE_DOWN
}
export interface FeedEventJson {
  id: number; at: Iso; pollId: number; type: FeedType; source: SourceKey; incidentId: string | null;
  kind: Kind | null; category: Category | null; severity: Severity | null; audience: Audience;
  catchUp: boolean; wouldNotify: boolean; notifiedAt: Iso | null; title: string | null; lines: string[];
  detail: FeedDetail;
}
export interface PollRowJson {
  pollId: number; at: Iso; source: SourceKey; outcome: PollOutcome; why: string; itemCount: number | null; changed: boolean;
}
export interface SourceStateJson {
  source: SourceKey; seeded: boolean; lastAttemptAt: Iso | null; lastOkAt: Iso | null;
  outcome: PollOutcome | null; why: string | null; consecutiveFails: number; down: boolean;
  lastItemCount: number | null; prevCounts: Record<string, number>; holds: Record<string, number>;
}
export interface BoardRowJson {
  rowId: string; incidentIds: string[]; operator: Operator; kind: Kind; lines: LineRef[]; title: string;
  severity: Severity; effect: Effect; effectRule: string | null; status: Status; scope: Scope;
  since: Iso | null; expectedEnd: ExpectedEnd; displayUntil: Iso | null; stopCount: number; firstSeenKind: FirstSeenKind;
}
export interface StationGroupJson { station: string; operator: Operator; lifts: BoardRowJson[]; escalators: BoardRowJson[] }
export interface BoardSectionJson { id: SectionId; incidentCount: number; rows: BoardRowJson[]; stations: StationGroupJson[] }
export interface LineStatusJson { line: LineRef; worst: Severity; incidentIds: string[] }
export interface BoardJson { asOf: Iso | null; sections: BoardSectionJson[]; lineStatus: LineStatusJson[]; hiddenCount: number }

// ---------- 2. The reducer's input (tools/golden/engine.mjs) ----------

export interface RawItem { source: SourceKey; rawId: string; category: string; hash: string; raw: Record<string, unknown> }
export type ReadResult =
  | { outcome: 'OK'; items: RawItem[]; anomalies: string[]; serverTime?: number | null; capped?: boolean }
  | { outcome: 'REFUSED'; why: string };
export type PollInput =
  | { source: SourceKey; at: number; outcome: 'OK'; items: RawItem[]; anomalies?: string[]; capped?: boolean }
  | { source: SourceKey; at: number; outcome: 'REFUSED' | 'NO_ANSWER' | 'SKIPPED' | 'CANCELLED'; why: string };

// ---------- 3. The delivery log (tools/snapshot/log.mjs; wl/window.json and the browser's ÖBB log) ----------

export type RecordReason = 'base' | 'failure' | 'change' | 'confirm' | 'recovery' | 'heartbeat' | 'all';
export interface LoggedPoll {
  at: Iso; outcome: 'OK' | 'REFUSED' | 'NO_ANSWER'; why: string; reason: RecordReason;
  n: number | null; capped: boolean;
  set: [rawId: string, hash: string][]; gone: string[];
  http: number | null; bytes: number | null; ms: number | null; anomalies: string[];
}
export interface Payload { c: string; raw: Record<string, unknown> }
export interface JobInfo {
  version: string; userAgent: string; cron: string; heartbeatMs: number; repoSizeKb: number | null;
  error: { token: string; at: Iso } | null;
}
export interface DeliveryLog {
  schema: 1; source: SourceKey; feed: 'wl.trafficInfoList' | 'oebb.HimSearch';
  attribution: string | null; license: string | null; writtenAt: Iso | null;
  job: JobInfo | null;
  polls: LoggedPoll[];
  payloads: Record<string, Payload>;
}
/** One request and its classified answer, before it is recorded. */
export interface Delivery {
  at: number; outcome: 'OK' | 'REFUSED' | 'NO_ANSWER'; why: string; items: RawItem[] | null; capped: boolean;
  http: number | null; bytes: number | null; ms: number | null; anomalies: string[];
}
export interface RecordPolicy { recordAll: boolean; heartbeatMs: number }
export interface RecordResult {
  log: DeliveryLog; recorded: boolean; reason: RecordReason | 'unchanged'; appeared: number; changed: number; gone: number;
}
export interface RollOptions { keepMs: number; boundaryHour: number; maxBytes: number }

// ---------- 4. What the site's data layer hands to the views ----------

export type Lang = 'de' | 'en';
/** How a source reads on screen. Only FRESH may look fine (website.md 5.8). */
export type Freshness =
  | 'FRESH' | 'DELAYED' | 'STALE' | 'PARTIAL' | 'REFUSED' | 'NO_ANSWER' | 'NO_DATA_YET'
  | 'JOB_STOPPED' | 'LOAD_FAILED' | 'BLOCKED' | 'OFF';
export interface RecordedPollView {
  at: number; outcome: 'OK' | 'REFUSED' | 'NO_ANSWER'; why: string; reason: RecordReason;
  n: number | null; appeared: number; changed: number; gone: number;
}
export interface SnapshotInfo {
  url: string; loadedAt: number | null; fromCache: boolean; loadError: string | null;
  writtenAt: number | null; windowFrom: number | null; bytes: number | null; polls: number; job: JobInfo | null;
}
export interface SourceView {
  source: SourceKey;
  via: 'snapshot' | 'browser';
  freshness: Freshness;
  freshLimitMs: number;
  state: SourceStateJson | null;     // from the fold; null before the first recorded poll
  lastAttemptAt: number | null;      // newest recorded poll (WL: job clock)
  lastOkAt: number | null;
  why: string | null;                // token of the state shown: last poll's why, or a load/blocked token
  partial: string[];                 // held categories, or "cap"
  nextAt: number | null;             // ÖBB: next allowed request; WL: next file load
  recent: RecordedPollView[];        // newest first, at most 20
  snapshot: SnapshotInfo | null;     // WL only
  storedBytes: number | null;        // ÖBB only: size of this browser's log
  configFrom: 'live' | 'recorded' | null; configReadAt: number | null;   // ÖBB only
}
export type BoardNotice =
  | { kind: 'ALL_CLEAR' }
  | { kind: 'NO_CURRENT_DATA'; sources: SourceKey[] }
  | { kind: 'STALE'; sources: SourceKey[] }
  | { kind: 'NONE' };
export interface StationInfo { name: string | null; lat: number | null; lon: number | null }
export interface RadarState {
  readonly now: number;
  readonly version: number;                                // grows with every change of data
  readonly board: BoardJson;                               // both sources, asOf = now
  readonly events: readonly FeedEventJson[];               // both sources, newest first: at desc, wl before oebb, id desc
  incident(id: string): IncidentJson | null;               // open or resolved, either source
  incidentByKey(key: string): IncidentJson | null;         // the newest incident with that key (deep links after a rebase)
  eventsOf(incidentId: string): readonly FeedEventJson[];  // oldest first
  readonly health: { readonly wl: SourceView; readonly oebb: SourceView };
  readonly allFresh: boolean;
  readonly notice: BoardNotice;
  readonly stations: Readonly<Record<string, StationInfo>>; // ÖBB extId -> name and coordinates (this browser only)
  readonly lastVisitAt: number | null;                     // stored before this page load
}
export type ArtStyleSetting = 'random' | 'blocks' | 'lines';
export interface Settings { lang: 'auto' | Lang; artStyle: ArtStyleSetting; oebbLive: boolean; feedFilter: FeedFilter }
export const DEFAULT_SETTINGS: Readonly<Settings> = { lang: 'auto', artStyle: 'random', oebbLive: true, feedFilter: 'ALL' };
export interface RefreshResult { waits: { source: SourceKey; until: number }[] }
export interface Radar {
  start(): void;                       // load and poll from now on, following page visibility
  stop(): void;
  state(): RadarState;                 // never null; before any data the sources are NO_DATA_YET
  subscribe(listener: () => void): () => void;
  refresh(): Promise<RefreshResult>;   // never earlier than the gates allow
  settings(): Settings;
  setSettings(patch: Partial<Settings>): void;
  clearLocalData(): void;              // removes every "oeffiSpotti." key and resets the ÖBB engine
  noteActivity(): void;                // user input, for the idle cadence of 4.3
}
export interface PageSignals {
  visible(): boolean;
  online(): boolean;
  onVisibility(listener: () => void): () => void;
  onOnline(listener: () => void): () => void;
  onStorage(listener: (key: string | null) => void): () => void;
}
export interface RadarOptions {
  snapshotUrl?: string;
  oebb?: 'live' | 'synthetic' | 'off';     // production: always 'live' (the setting can still switch ÖBB off)
  fetch?: typeof fetch;
  now?: () => number;
  storage?: Storage;
  locks?: LockManager | null;
  timers?: { set(fn: () => void, ms: number): number; clear(id: number): void };
  page?: PageSignals;
}
export const SNAPSHOT_URL = 'https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/data/wl/window.json';
export const REPO_URL = 'https://github.com/Memes4Phil/oeffi-spotti';
export const WORKFLOW_URL = 'https://github.com/Memes4Phil/oeffi-spotti/actions/workflows/snapshot.yml';
export const DATA_HISTORY_URL = 'https://github.com/Memes4Phil/oeffi-spotti/commits/data';

// ---------- 5. Art ----------

export type ArtSubject = 'logo' | 'bim' | 'ubahn' | 'sbahn' | 'badner' | 'allclear';
export type ArtStyle = 'blocks' | 'lines';
export interface ArtChoice { subject: ArtSubject; style: ArtStyle }

// ---------- 6. Views ----------

export type Child = VNode | string | number | null | undefined | false | Child[];
export interface Attrs {
  /** Identity among siblings; keeps the element (focus, scroll, canvas) across renders. */
  key?: string;
  class?: string;
  /** CSS properties, applied through the CSSOM (allowed by the CSP; a style attribute is not). */
  style?: Readonly<Record<string, string>>;
  /** Called once after the element was inserted; a returned function runs when it is removed. */
  onmount?: (el: Element) => void | (() => void);
  [name: string]: unknown;
}
export interface VNode {
  readonly tag: string;
  readonly attrs: Attrs;
  readonly children: readonly (VNode | string)[];
}

export function h(tag: string, attrs?: Attrs | null, ...children: Child[]): VNode {
  const out: (VNode | string)[] = [];
  const add = (c: Child): void => {
    if (c === null || c === undefined || c === false) return;
    if (Array.isArray(c)) {
      for (const x of c) add(x);
      return;
    }
    out.push(typeof c === 'number' ? String(c) : c);
  };
  for (const c of children) add(c);
  return { tag, attrs: attrs ?? {}, children: out };
}

/** All text of a tree, concatenated; for tests. */
export function textOf(node: Child): string {
  if (node === null || node === undefined || node === false) return '';
  if (typeof node === 'string') return node;
  if (typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(textOf).join('');
  return node.children.map(textOf).join('');
}

/** Every node of a tree that matches; for tests. */
export function findAll(node: Child, pred: (n: VNode) => boolean): VNode[] {
  const out: VNode[] = [];
  const walk = (c: Child): void => {
    if (c === null || c === undefined || c === false || typeof c === 'string' || typeof c === 'number') return;
    if (Array.isArray(c)) {
      c.forEach(walk);
      return;
    }
    if (pred(c)) out.push(c);
    c.children.forEach(walk);
  };
  walk(node);
  return out;
}

export type Route =
  | { name: 'now' }
  | { name: 'feed'; filter: FeedFilter | null }
  | { name: 'incident'; id: string }
  | { name: 'report'; incidentId: string | null }
  | { name: 'more' };

const FEED_FILTERS: readonly FeedFilter[] = ['ALL', 'DISRUPTIONS', 'PLANNED', 'FACILITIES'];

export function hrefOf(r: Route): string {
  switch (r.name) {
    case 'now': return '#/';
    case 'feed': return r.filter ? `#/feed/${r.filter}` : '#/feed';
    case 'incident': return `#/i/${encodeURIComponent(r.id)}`;
    case 'report': return r.incidentId ? `#/report/${encodeURIComponent(r.incidentId)}` : '#/report';
    case 'more': return '#/more';
  }
}

export function parseHash(hash: string): Route {
  const [head = '', ...rest] = hash.replace(/^#\/?/, '').split('/');
  let arg: string | null = null;
  if (rest.length) {
    try {
      arg = decodeURIComponent(rest.join('/'));
    } catch {
      arg = null;
    }
  }
  switch (head) {
    case 'feed': return { name: 'feed', filter: FEED_FILTERS.find((f) => f === arg) ?? null };
    case 'i': return arg ? { name: 'incident', id: arg } : { name: 'now' };
    case 'report': return { name: 'report', incidentId: arg || null };
    case 'more': return { name: 'more' };
    default: return { name: 'now' };
  }
}

export interface ViewContext {
  readonly route: Route;
  readonly lang: Lang;
  readonly now: number;
  readonly settings: Settings;
  /** Per-visit UI state, keys namespaced by view ("now.open.FACILITIES", "report.draft"). */
  readonly ui: Readonly<Record<string, unknown>>;
  setUi(key: string, value: unknown): void;
  setSetting<K extends keyof Settings>(key: K, value: Settings[K]): void;
  navigate(route: Route): void;
  refresh(): void;
  copy(text: string): Promise<boolean>;
  toast(text: string): void;
  /** A piece for this slot, stable for the visit ("header", "allclear", "detail:<id>"). */
  art(slot: string, subjects: readonly ArtSubject[]): ArtChoice;
  nextArt(slot: string, subjects: readonly ArtSubject[]): void;
  clearLocalData(): void;
}
/** A page: pure; the shell adds top bar, banner and navigation around it. */
export type View = (state: RadarState, ctx: ViewContext) => VNode;
