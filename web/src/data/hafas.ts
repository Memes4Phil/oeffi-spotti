// Pure helpers for the ÖBB HAFAS endpoint (website.md 4.1 and 4.2). No network access in this file.
import { viennaOffsetAt } from '../../../tools/golden/engine.mjs';

export const OEBB_CONFIG_URL = 'https://fahrplan.oebb.at/webapp/js/hafas_webapp_config.js';
export const OEBB_GATE_URL = 'https://fahrplan.oebb.at/gate';

/** Messages asked for. An answer with this many messages may be cut off (the reducer reads it as PARTIAL "cap"). */
export const HIM_MAX_NUM = 100;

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

const two = (n: number): string => String(n).padStart(2, '0');

/** Vienna wall time of an instant as ["yyyyMMdd", "HHmmss"], whatever the device zone. */
export function viennaDateTime(at: number): [string, string] {
  const l = new Date(at + viennaOffsetAt(at));
  const date = `${l.getUTCFullYear()}${two(l.getUTCMonth() + 1)}${two(l.getUTCDate())}`;
  const time = `${two(l.getUTCHours())}${two(l.getUTCMinutes())}${two(l.getUTCSeconds())}`;
  return [date, time];
}

/**
 * The HimSearch request body: the field set of the app's OebbHimSource.body, in the same key order.
 * dateB, timeB and dateE are Vienna local time: from now until the end of today.
 */
export function buildHimSearchRequest(cfg: HafasConfig, at: number): string {
  const [date, time] = viennaDateTime(at);
  return JSON.stringify({
    id: '1',
    ver: cfg.hciVersion,
    ext: cfg.hciExt,
    lang: 'deu',
    auth: { type: 'AID', aid: cfg.aid },
    client: { id: 'OEBB', type: 'WEB', name: 'webapp', l: 'vs_webapp' },
    formatted: false,
    svcReqL: [{
      meth: 'HimSearch',
      id: '1|1|',
      req: {
        himFltrL: [{ type: 'CH', mode: 'INC', value: 'MAP_CUSTOMER' }],
        maxNum: HIM_MAX_NUM,
        dateB: date,
        timeB: time,
        dateE: date,
      },
    }],
  });
}
