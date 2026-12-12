import {
  OEBB_CONFIG_URL,
  OEBB_GATE_URL,
  RECORDED_CONFIG,
  buildServerInfoRequest,
  extractHafasConfig,
  summarizeServerInfo,
  type HafasConfig,
} from './hafas';

// Requests from this page carry the browser's own User-Agent, not the project one: a page cannot
// replace that header reliably, and any custom header would force a preflight that the ÖBB config
// host does not allow.
const TIMEOUT_MS = 15000;

export const SNAPSHOT_HEADERS = ['cache-control', 'etag', 'last-modified', 'content-type'] as const;

export interface SnapshotResult {
  ok: boolean;
  url: string;
  status: number | null;
  ms: number;
  /** null means the header is absent or not exposed to the page by CORS. */
  headers: Record<string, string | null>;
  generatedAt: string | null;
  ageMs: number | null;
  error: string | null;
}

export interface ConfigResult {
  ok: boolean;
  status: number | null;
  ms: number;
  config: HafasConfig;
  fromRecorded: boolean;
  error: string | null;
}

export interface GateResult {
  ok: boolean;
  status: number | null;
  ms: number;
  err: string | null;
  svcErr: string | null;
  serverDateTime: string | null;
  error: string | null;
}

function describe(e: unknown): string {
  if (e instanceof DOMException && (e.name === 'TimeoutError' || e.name === 'AbortError')) {
    return `timeout after ${TIMEOUT_MS / 1000} s`;
  }
  if (e instanceof Error) return `${e.name}: ${e.message}`;
  return String(e);
}

export async function checkSnapshot(url: string): Promise<SnapshotResult> {
  const t0 = performance.now();
  const result: SnapshotResult = {
    ok: false,
    url,
    status: null,
    ms: 0,
    headers: Object.fromEntries(SNAPSHOT_HEADERS.map((h) => [h, null])),
    generatedAt: null,
    ageMs: null,
    error: null,
  };
  try {
    const res = await fetch(url, { cache: 'no-store', mode: 'cors', signal: AbortSignal.timeout(TIMEOUT_MS) });
    result.status = res.status;
    for (const h of SNAPSHOT_HEADERS) result.headers[h] = res.headers.get(h);
    const body: unknown = await res.json();
    const g = (body as Record<string, unknown> | null)?.generatedAt;
    if (typeof g === 'string') {
      result.generatedAt = g;
      const t = Date.parse(g);
      if (!Number.isNaN(t)) result.ageMs = Date.now() - t;
    }
    result.ok = res.ok && result.generatedAt !== null;
    if (!res.ok) result.error = `HTTP ${res.status}`;
    else if (result.generatedAt === null) result.error = 'generatedAt missing';
  } catch (e) {
    result.error = describe(e);
  }
  result.ms = Math.round(performance.now() - t0);
  return result;
}

export async function checkOebbConfig(): Promise<ConfigResult> {
  const t0 = performance.now();
  let status: number | null = null;
  let error: string | null = null;
  let config: HafasConfig | null = null;
  try {
    const res = await fetch(OEBB_CONFIG_URL, { cache: 'no-store', mode: 'cors', signal: AbortSignal.timeout(TIMEOUT_MS) });
    status = res.status;
    if (res.ok) {
      config = extractHafasConfig(await res.text());
      if (!config) error = 'aid/hciVersion/hciExt not found';
    } else {
      error = `HTTP ${res.status}`;
    }
  } catch (e) {
    error = describe(e);
  }
  const ms = Math.round(performance.now() - t0);
  return config
    ? { ok: true, status, ms, config, fromRecorded: false, error: null }
    : { ok: false, status, ms, config: RECORDED_CONFIG, fromRecorded: true, error };
}

export async function checkOebbGate(config: HafasConfig): Promise<GateResult> {
  const t0 = performance.now();
  const result: GateResult = { ok: false, status: null, ms: 0, err: null, svcErr: null, serverDateTime: null, error: null };
  try {
    const res = await fetch(OEBB_GATE_URL, {
      method: 'POST',
      mode: 'cors',
      cache: 'no-store',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(buildServerInfoRequest(config)),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    result.status = res.status;
    const summary = summarizeServerInfo(await res.json());
    result.err = summary.err;
    result.svcErr = summary.svcErr;
    result.serverDateTime = summary.serverDateTime;
    result.ok = res.ok && summary.err === 'OK' && summary.svcErr === 'OK';
    if (!res.ok) result.error = `HTTP ${res.status}`;
  } catch (e) {
    result.error = describe(e);
  }
  result.ms = Math.round(performance.now() - t0);
  return result;
}
