// Pure helpers for the ÖBB HAFAS endpoint. No network access in this file.

export const OEBB_CONFIG_URL = 'https://fahrplan.oebb.at/webapp/js/hafas_webapp_config.js';
export const OEBB_GATE_URL = 'https://fahrplan.oebb.at/gate';

export interface HafasConfig {
  aid: string;
  hciVersion: string;
  hciExt: string;
}

/**
 * Values recorded from the ÖBB web app config on 2026-12-12, used when the live config cannot be read.
 * They are the client id and protocol version that the ÖBB web app sends with every request, served to
 * every browser; not message content.
 */
export const RECORDED_CONFIG: HafasConfig = {
  aid: '5vHavmuWPWIfetEe',
  hciVersion: '1.88',
  hciExt: 'OEBB.14',
};

const Q = `["']`;

function pick(source: string, pattern: RegExp): string | null {
  const m = pattern.exec(source);
  return m ? m[1] : null;
}

/**
 * Extracts aid, hciVersion and hciExt from the minified hafas_webapp_config.js.
 * Returns null when any of the three is missing.
 */
export function extractHafasConfig(source: string): HafasConfig | null {
  const hciVersion = pick(source, new RegExp(`${Q}?hciVersion${Q}?\\s*:\\s*${Q}([^"']+)${Q}`));
  const hciExt = pick(source, new RegExp(`${Q}?hciExt${Q}?\\s*:\\s*${Q}([^"']+)${Q}`));
  const aid = pick(source, new RegExp(`${Q}?hciAuth${Q}?\\s*:\\s*\\{[^}]*?${Q}?aid${Q}?\\s*:\\s*${Q}([^"']+)${Q}`));
  if (!aid || !hciVersion || !hciExt) return null;
  return { aid, hciVersion, hciExt };
}

/** The ServerInfo request body, matching the request recorded on 2026-12-12. */
export function buildServerInfoRequest(cfg: HafasConfig): object {
  return {
    id: '1',
    ver: cfg.hciVersion,
    ext: cfg.hciExt,
    lang: 'deu',
    auth: { type: 'AID', aid: cfg.aid },
    client: { id: 'OEBB', type: 'WEB', name: 'webapp', l: 'vs_webapp' },
    formatted: false,
    svcReqL: [{ meth: 'ServerInfo', id: '1|1|', req: {} }],
  };
}

export interface ServerInfoSummary {
  err: string | null;
  svcErr: string | null;
  /** Server date and time as "YYYY-MM-DD HH:MM:SS" (server local time), or null. */
  serverDateTime: string | null;
}

/**
 * Reads only the error codes and the server date/time from a ServerInfo response.
 * Nothing else from the response is kept.
 */
export function summarizeServerInfo(body: unknown): ServerInfoSummary {
  const root = (body ?? {}) as Record<string, unknown>;
  const err = typeof root.err === 'string' ? root.err : null;
  const list = Array.isArray(root.svcResL) ? (root.svcResL as Record<string, unknown>[]) : [];
  const first = list.find((r) => r && r.meth === 'ServerInfo') ?? list[0];
  const svcErr = first && typeof first.err === 'string' ? first.err : null;
  const res = (first?.res ?? {}) as Record<string, unknown>;
  return { err, svcErr, serverDateTime: formatHafasDateTime(res.sD, res.sT) };
}

export function formatHafasDateTime(sD: unknown, sT: unknown): string | null {
  if (typeof sD !== 'string' || !/^\d{8}$/.test(sD)) return null;
  const date = `${sD.slice(0, 4)}-${sD.slice(4, 6)}-${sD.slice(6, 8)}`;
  if (typeof sT !== 'string' || !/^\d{6}$/.test(sT)) return date;
  return `${date} ${sT.slice(0, 2)}:${sT.slice(2, 4)}:${sT.slice(4, 6)}`;
}
