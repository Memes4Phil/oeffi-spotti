import type { ConfigResult, GateResult, SnapshotResult } from './checks';

/** Formats a duration as e.g. "2 d 3 h 4 min 5 s"; negative values get a leading minus. */
export function formatAge(ms: number): string {
  const sign = ms < 0 ? '-' : '';
  let s = Math.floor(Math.abs(ms) / 1000);
  const d = Math.floor(s / 86400);
  s -= d * 86400;
  const h = Math.floor(s / 3600);
  s -= h * 3600;
  const m = Math.floor(s / 60);
  s -= m * 60;
  const parts: string[] = [];
  if (d) parts.push(`${d} d`);
  if (d || h) parts.push(`${h} h`);
  if (d || h || m) parts.push(`${m} min`);
  parts.push(`${s} s`);
  return sign + parts.join(' ');
}

export interface RunReport {
  time: Date;
  origin: string;
  userAgent: string;
  snapshot: SnapshotResult;
  config: ConfigResult;
  gate: GateResult;
}

const v = (x: string | number | null): string => (x === null ? '-' : String(x));

/** Plain-text report for copying. Contains no ÖBB message texts. */
export function formatReport(r: RunReport): string {
  const { snapshot: s, config: c, gate: g } = r;
  const lines = [
    'Oeffi-Spotti phase 0 browser check',
    `time: ${r.time.toISOString()}`,
    `origin: ${r.origin}`,
    `userAgent: ${r.userAgent}`,
    '',
    `[1] snapshot: ${s.ok ? 'OK' : 'FAILED'} status=${v(s.status)} ms=${s.ms}`,
    `    url: ${s.url}`,
    ...Object.entries(s.headers).map(([k, val]) => `    ${k}: ${val ?? '(not readable)'}`),
    `    generatedAt: ${v(s.generatedAt)}`,
    `    age: ${s.ageMs === null ? '-' : formatAge(s.ageMs)}`,
  ];
  if (s.error) lines.push(`    error: ${s.error}`);
  lines.push(
    `[2] oebb-config: ${c.ok ? 'OK (live)' : 'FAILED (recorded fallback used)'} status=${v(c.status)} ms=${c.ms}`,
    `    hciVersion=${c.config.hciVersion} hciExt=${c.config.hciExt} aid=${c.config.aid}`,
  );
  if (c.error) lines.push(`    error: ${c.error}`);
  lines.push(
    `[3] oebb-gate: ${g.ok ? 'OK' : 'FAILED'} status=${v(g.status)} ms=${g.ms}`,
    `    err=${v(g.err)} svcErr=${v(g.svcErr)} serverDateTime=${v(g.serverDateTime)}`,
  );
  if (g.error) lines.push(`    error: ${g.error}`);
  return lines.join('\n');
}
