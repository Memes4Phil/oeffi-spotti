// Declarations for the parts of the reference reducer that the site uses (website.md 9.2).
// The module exports more; the engine's internals stay opaque.
import type { PollInput, PollOutcome, ReadResult, SourceKey } from '../../web/src/contract';

export const RULES_VERSION: number;
export const MIN: number;
export const HOUR: number;
export const DAY: number;
/** SHA-256 of the UTF-8 text, 64 lower-case hex digits. */
export function sha(s: string): string;
/** JSON with the keys of every object sorted. */
export function canon(o: unknown): string;
/** Unicode NFC, line ends unified, blanks collapsed, empty lines dropped. */
export function N1(t: string | null | undefined): string;
/** The Europe/Vienna offset at an instant: 3 600 000 or 7 200 000. */
export function viennaOffsetAt(ms: number): number;
/** A Vienna wall time to an instant; month 0-based, fields may overflow like Date.UTC. */
export function viennaLocal(y: number, mo: number, d: number, h?: number, mi?: number, s?: number): number;
/** Classifies a trafficInfoList answer. Never throws on JSON it can parse into the expected shape. */
export function readWl(bodyText: string): ReadResult;
/** Classifies a HimSearch answer; `capped` when it holds `maxNum` messages or more. */
export function readHim(bodyText: string, maxNum?: number): ReadResult;
export interface HimLocation { extId: string | null; name: string | null; crd: { x: number; y: number } | null }
/** The locations of a denormalized HimSearch message (as `readHim` yields it in `raw`). */
export function himLocations(d: Record<string, unknown>): HimLocation[];

export interface EngineIncident {
  readonly id: string;
  readonly key: string;
  readonly source: SourceKey;
  readonly status: string;
  readonly scope: string;
}
export interface EngineEvent {
  readonly seq: number;
  readonly at: number;
  readonly pollId: number;
  readonly source: SourceKey;
  readonly type: string;
  readonly incidentId?: string;
}
export interface EnginePollRow {
  readonly id: number;
  readonly source: SourceKey;
  readonly at: number;
  readonly outcome: PollOutcome;
  readonly why: string;
  readonly itemCount: number | null;
  readonly changed: boolean;
}
export class Engine {
  constructor(opts?: Record<string, never>);
  /** Applies one poll; polls of one source must come oldest first. Returns the events of this poll. */
  apply(poll: PollInput): EngineEvent[];
  readonly incidents: EngineIncident[];
  readonly events: EngineEvent[];
  readonly polls: EnginePollRow[];
}
