// Freshness and honesty (website.md 5.8): how each source reads on screen, and the board notice.
// Ports of the app's Board.fresh, SourceFreshness.of and BoardNotice.of, plus the site's own states.
import type { BoardJson, BoardNotice, Freshness, SnapshotInfo, SourceKey, SourceStateJson } from '../contract';

/** Wiener Linien through the snapshot: FRESH up to 25 min after the newest good recorded poll (heartbeat 10 + jitter + CDN 5 + slack). */
export const WL_FRESH_MS = 1_500_000;
/** Wiener Linien: DELAYED up to 60 min, STALE after. */
export const WL_DELAYED_MS = 3_600_000;
/** Wiener Linien: the job counts as stopped when its newest recorded poll of any outcome is older than 6 h. */
export const WL_STOPPED_MS = 21_600_000;
/** ÖBB from this browser: the app's limit. */
export const OEBB_FRESH_MS = 150_000;

/** What a PARTIAL answer must not lack for the list of line disruptions to be trusted (Board.kt). */
export const LINE_CATEGORIES: readonly string[] = ['stoerunglang', 'stoerungkurz', 'him', 'cap'];

const ms = (iso: string | null | undefined): number | null => {
  if (iso == null) return null;
  const t = Date.parse(iso);
  return Number.isFinite(t) ? t : null;
};

/** What a PARTIAL answer lacks: the held categories, or "cap" (ReadModels.toHealth). */
export function partialOf(s: SourceStateJson | null): string[] {
  if (!s || s.outcome !== 'PARTIAL') return [];
  const why = s.why ?? '';
  if (why.startsWith('held:')) return why.slice(5).split(',').filter((x) => x.length > 0);
  return [why];
}

/**
 * Board.fresh: the last request gave a good answer that lacks no line category, the source is not marked down,
 * and the last good answer is not older than the limit.
 */
export function isFresh(s: SourceStateJson | null, now: number, limitMs: number): boolean {
  if (!s || s.down) return false;
  const ok = ms(s.lastOkAt);
  if (ok == null || ok <= 0 || now - ok > limitMs) return false;
  if (s.outcome !== 'OK' && s.outcome !== 'PARTIAL') return false;
  return !partialOf(s).some((c) => LINE_CATEGORIES.includes(c));
}

/** Wiener Linien through the snapshot, rows of 5.8 in order. */
export function wlFreshness(s: SourceStateJson | null, snap: SnapshotInfo, now: number): Freshness {
  // a window of a newer format: this page is outdated, whatever it still holds
  if (snap.loadError != null && snap.loadError.startsWith('schema_')) return 'LOAD_FAILED';
  if (snap.loadedAt == null) return snap.loadError != null ? 'LOAD_FAILED' : 'NO_DATA_YET';
  if (!s) return 'NO_DATA_YET';
  const attempt = ms(s.lastAttemptAt);
  // a copy from the browser's cache (offline) is old because this page cannot load, which says nothing about the job
  if (attempt != null && now - attempt > WL_STOPPED_MS && !snap.fromCache) return 'JOB_STOPPED';
  if (isFresh(s, now, WL_FRESH_MS)) return 'FRESH';
  if (s.outcome === 'REFUSED') return 'REFUSED';
  if (s.outcome === 'NO_ANSWER') return 'NO_ANSWER';
  const ok = ms(s.lastOkAt);
  if (ok == null || ok <= 0) return 'NO_DATA_YET';
  if (s.outcome === 'PARTIAL' && !s.down && now - ok <= WL_FRESH_MS) return 'PARTIAL';
  return now - ok <= WL_DELAYED_MS ? 'DELAYED' : 'STALE';
}

/** ÖBB from this browser: OFF and BLOCKED first, then the app's SourceFreshness.of with 150 s. */
export function oebbFreshness(s: SourceStateJson | null, now: number, o: { enabled: boolean; blocked: boolean }): Freshness {
  if (!o.enabled) return 'OFF';
  if (o.blocked) return 'BLOCKED';
  if (isFresh(s, now, OEBB_FRESH_MS)) return 'FRESH';
  if (!s) return 'NO_DATA_YET';
  if (s.outcome === 'REFUSED') return 'REFUSED';
  if (s.outcome === 'NO_ANSWER') return 'NO_ANSWER';
  const ok = ms(s.lastOkAt);
  if (s.outcome == null || ok == null || ok <= 0) return 'NO_DATA_YET';
  if (s.outcome === 'PARTIAL' && !s.down && now - ok <= OEBB_FRESH_MS) return 'PARTIAL';
  return 'STALE';
}

const SOURCES: readonly SourceKey[] = ['wl', 'oebb'];

/**
 * BoardNotice.of: "all clear" only when the NOW section is empty and both sources are FRESH; otherwise the
 * notice names the sources without current data.
 */
export function boardNotice(board: BoardJson, wl: Freshness, oebb: Freshness): BoardNotice {
  const fresh: Record<SourceKey, Freshness> = { wl, oebb };
  const notFresh = SOURCES.filter((s) => fresh[s] !== 'FRESH');
  const allFresh = notFresh.length === 0;
  const nowSection = board.sections.find((x) => x.id === 'NOW');
  const nowEmpty = !nowSection || nowSection.rows.length === 0;
  const named = notFresh.length ? notFresh : [...SOURCES];
  if (nowEmpty && allFresh) return { kind: 'ALL_CLEAR' };
  if (nowEmpty) return { kind: 'NO_CURRENT_DATA', sources: named };
  if (!allFresh) return { kind: 'STALE', sources: named };
  return { kind: 'NONE' };
}
