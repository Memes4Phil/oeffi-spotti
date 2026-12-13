// Declarations for the delivery log (website.md 1.2 to 1.4 and 9.2).
import type {
  Delivery, DeliveryLog, LoggedPoll, PollInput, RecordPolicy, RecordResult, RollOptions, SourceKey,
} from '../../web/src/contract';

export const LOG_SCHEMA: 1;
/** { recordAll: false, heartbeatMs: 600_000 } */
export const JOB_POLICY: RecordPolicy;
/** { recordAll: true, heartbeatMs: 0 }; a heartbeat of 0 means none. */
export const LOCAL_POLICY: RecordPolicy;
/** { keepMs: 86_400_000, boundaryHour: 3, maxBytes: 1_500_000 } */
export const JOB_ROLL: RollOptions;
/** { keepMs: 604_800_000, boundaryHour: 3, maxBytes: 1_000_000 } */
export const LOCAL_ROLL: RollOptions;
/** A log without polls; Wiener Linien logs carry the attribution and the licence. */
export function emptyLog(source: SourceKey, feed: DeliveryLog['feed']): DeliveryLog;
/**
 * Records one delivery; pure, never mutates `log`. Not recorded: `{ log, recorded: false, reason: 'unchanged' }`
 * with the same log object. Throws a RangeError when `d.at` is not after the newest recorded poll, and an Error
 * when an item's raw id is delivered twice.
 */
export function recordPoll(log: DeliveryLog, d: Delivery, policy: RecordPolicy): RecordResult;
/** Rolls the window at the daily boundary and caps its size; `from` is the oldest poll's time after the roll. */
export function rollWindow(log: DeliveryLog, now: number, opts: RollOptions): { log: DeliveryLog; rolled: boolean; from: number | null };
/** The latest boundary hour (Vienna) not later than `now - keepMs`. */
export function windowCut(now: number, opts: RollOptions): number;
/** Oldest first; OK polls carry the full delivered item list (raw-id order); only polls with at > after. */
export function foldInputs(log: DeliveryLog, after?: number): PollInput[];
export function lastRecorded(log: DeliveryLog): LoggedPoll | null;
/** why: "schema_<n>" | "shape:<path>" */
export function validateLog(json: unknown): { ok: true; log: DeliveryLog } | { ok: false; why: string };
/** Adds "non_json" to the reasons of validateLog. */
export function parseLog(text: string): { ok: true; log: DeliveryLog } | { ok: false; why: string };
/** The fixed serialization of website.md 1.2; byte-stable. */
export function serializeLog(log: DeliveryLog): string;
