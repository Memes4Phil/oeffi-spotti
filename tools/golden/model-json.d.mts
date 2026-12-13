// Declarations for the projection of the reducer's state into the JSON model (website.md 9.2).
import type { Engine, EngineEvent, EngineIncident } from './engine.mjs';
import type {
  BoardJson, FeedEventJson, IncidentJson, Iso, PollRowJson, SourceKey, SourceStateJson, StationInfo,
} from '../../web/src/contract';

export const OUTPUT_FILES: readonly ['incidents.json', 'events.json', 'log.json', 'health.json', 'board.json'];
/** ISO-8601 with milliseconds and the Vienna offset; null for null or undefined. */
export function iso(ms: number | null | undefined): Iso | null;
/** The golden format: two-space indent, final LF. */
export function serialize(v: unknown): string;
export function incidentOut(i: EngineIncident, eng: Engine): IncidentJson;
export function eventOut(e: EngineEvent): FeedEventJson;
export function healthOut(eng: Engine): { polls: PollRowJson[]; sources: SourceStateJson[] };
/** The source entry of `healthOut`; null when the engine never saw a poll of that source. */
export function sourceStateOut(eng: Engine, source: SourceKey): SourceStateJson | null;
export function boardOut(eng: Engine, asOf: number | null): BoardJson;
/** What `boardOut` does, for incidents of several engines (one per source). */
export function boardOutOf(incidents: readonly EngineIncident[], asOf: number | null): BoardJson;
/** ÖBB extId to name and coordinates (degrees), from the messages the engines hold; newest sighting wins. */
export function stationsOf(engines: readonly Engine[]): Record<string, StationInfo>;
export function outputs(eng: Engine, asOf: number | null): Record<(typeof OUTPUT_FILES)[number], string>;
