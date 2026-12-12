import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { RECORDED_CONFIG, buildServerInfoRequest, extractHafasConfig, summarizeServerInfo } from './hafas';
import { formatAge } from './format';

// ÖBB recordings are git-ignored, so these tests skip when the files are absent (e.g. in CI).
const OEBB_DIR = new URL('../../fixtures/raw/20261212T1657/oebb/', import.meta.url);
const CONFIG_JS = fileURLToPath(new URL('01-webapp-config.js', OEBB_DIR));
const SERVERINFO_META = fileURLToPath(new URL('02-gate-ServerInfo.meta.json', OEBB_DIR));
const SERVERINFO_JSON = fileURLToPath(new URL('02-gate-ServerInfo.json', OEBB_DIR));

describe('extractHafasConfig', () => {
  it.skipIf(!existsSync(CONFIG_JS))('extracts aid, hciVersion and hciExt from the recorded config', () => {
    const cfg = extractHafasConfig(readFileSync(CONFIG_JS, 'utf8'));
    expect(cfg).toEqual(RECORDED_CONFIG);
  });

  it('returns null when a value is missing', () => {
    expect(extractHafasConfig('e.HCI={hciVersion:"1.88",hciExt:"OEBB.14"}')).toBeNull();
  });

  it('accepts quoted keys and whitespace', () => {
    const src = `{"hciVersion": "2.0", "hciExt" : 'X.1', "hciAuth": {"type": "AID", "aid": "abc"}}`;
    expect(extractHafasConfig(src)).toEqual({ aid: 'abc', hciVersion: '2.0', hciExt: 'X.1' });
  });
});

describe('ServerInfo request and response', () => {
  it.skipIf(!existsSync(SERVERINFO_META))('builds the request body that was recorded', () => {
    const meta = JSON.parse(readFileSync(SERVERINFO_META, 'utf8'));
    expect(buildServerInfoRequest(RECORDED_CONFIG)).toEqual(meta.request.body);
  });

  it.skipIf(!existsSync(SERVERINFO_JSON))('reads err and server date/time from the recorded response', () => {
    const s = summarizeServerInfo(JSON.parse(readFileSync(SERVERINFO_JSON, 'utf8')));
    expect(s.err).toBe('OK');
    expect(s.svcErr).toBe('OK');
    expect(s.serverDateTime).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/);
  });

  it('handles an empty body', () => {
    expect(summarizeServerInfo(null)).toEqual({ err: null, svcErr: null, serverDateTime: null });
  });
});

describe('formatAge', () => {
  it('formats durations', () => {
    expect(formatAge(5_000)).toBe('5 s');
    expect(formatAge(125_000)).toBe('2 min 5 s');
    expect(formatAge(90_061_000)).toBe('1 d 1 h 1 min 1 s');
  });
});
