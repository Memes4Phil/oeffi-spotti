import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { buildHimSearchRequest, extractHafasConfig, OEBB_CONFIG_URL, OEBB_GATE_URL, RECORDED_CONFIG, viennaDateTime } from './hafas';

// ÖBB recordings are git-ignored, so these tests skip when the files are absent (e.g. in CI).
const OEBB_DIR = new URL('../../../fixtures/raw/20261212T1657/oebb/', import.meta.url);
const CONFIG_JS = fileURLToPath(new URL('01-webapp-config.js', OEBB_DIR));
const HIMSEARCH_META = fileURLToPath(new URL('04-gate-HimSearch.meta.json', OEBB_DIR));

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

describe('URLs', () => {
  it('are the ÖBB web app endpoints', () => {
    expect(OEBB_GATE_URL).toBe('https://fahrplan.oebb.at/gate');
    expect(OEBB_CONFIG_URL).toBe('https://fahrplan.oebb.at/webapp/js/hafas_webapp_config.js');
  });
});

describe('buildHimSearchRequest', () => {
  it('gives exactly the string of website.md 4.1 for the recorded config at 2026-12-13 14:05:12 Vienna', () => {
    const at = Date.parse('2026-12-13T14:05:12+01:00');
    expect(buildHimSearchRequest(RECORDED_CONFIG, at)).toBe(
      '{"id":"1","ver":"1.88","ext":"OEBB.14","lang":"deu","auth":{"type":"AID","aid":"5vHavmuWPWIfetEe"},'
      + '"client":{"id":"OEBB","type":"WEB","name":"webapp","l":"vs_webapp"},"formatted":false,'
      + '"svcReqL":[{"meth":"HimSearch","id":"1|1|","req":{"himFltrL":[{"type":"CH","mode":"INC","value":"MAP_CUSTOMER"}],'
      + '"maxNum":100,"dateB":"20261213","timeB":"140512","dateE":"20261213"}}]}',
    );
  });

  it('uses Vienna wall time, never the device zone: winter, summer, both sides of midnight', () => {
    // 23:30 UTC is already the next day in Vienna
    expect(viennaDateTime(Date.parse('2026-12-13T23:30:00Z'))).toEqual(['20261214', '003000']);
    expect(viennaDateTime(Date.parse('2026-12-13T22:59:59Z'))).toEqual(['20261213', '235959']);
    // summer time: +02:00
    expect(viennaDateTime(Date.parse('2027-07-01T21:59:59Z'))).toEqual(['20270701', '235959']);
    expect(viennaDateTime(Date.parse('2027-07-01T22:00:00Z'))).toEqual(['20270702', '000000']);
    // the switch days of 2027
    expect(viennaDateTime(Date.parse('2027-03-28T00:59:59Z'))).toEqual(['20270328', '015959']);
    expect(viennaDateTime(Date.parse('2027-03-28T01:00:00Z'))).toEqual(['20270328', '030000']);
    expect(viennaDateTime(Date.parse('2027-10-31T00:59:59Z'))).toEqual(['20271031', '025959']);
    expect(viennaDateTime(Date.parse('2027-10-31T01:00:00Z'))).toEqual(['20271031', '020000']);
  });

  it('takes the three values from the config it is given', () => {
    const body = JSON.parse(buildHimSearchRequest({ aid: 'A1', hciVersion: '9.9', hciExt: 'X.2' }, Date.parse('2026-12-13T08:00:00+01:00')));
    expect([body.ver, body.ext, body.auth.aid]).toEqual(['9.9', 'X.2', 'A1']);
    expect(body.svcReqL[0].req.timeB).toBe('080000');
  });

  it.skipIf(!existsSync(HIMSEARCH_META))('has the field set of the recorded request', () => {
    const meta = JSON.parse(readFileSync(HIMSEARCH_META, 'utf8')) as { request: { body: Record<string, any> } };
    const recorded = meta.request.body;
    const ours = JSON.parse(buildHimSearchRequest(RECORDED_CONFIG, Date.parse('2026-12-12T16:58:59+01:00')));
    // the request was built at 16:58:59 Vienna; every field, its order and its value are the same
    expect(JSON.stringify(ours)).toBe(JSON.stringify(recorded));
  });
});
