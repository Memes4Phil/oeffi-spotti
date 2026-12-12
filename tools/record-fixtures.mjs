// Records real responses from Wiener Linien and OEBB as test fixtures.
//
// Polite by construction: one request at a time, at least 16 s between any two
// Wiener Linien calls (their fair-use rule is 15 s, counted across endpoints),
// at least 21 s between OEBB calls and never the same OEBB method twice in a run.
// A source's sequence stops at the first sign of trouble instead of retrying.
// Earlier runs count as well: a run first waits until the newest recorded call of a source is
// old enough (16 s for Wiener Linien, 61 s for OEBB).
//
// Usage:  node tools/record-fixtures.mjs [--only wl|oebb]
// Output: fixtures/raw/<timestamp>/<source>/<nn>-<name>.<ext> plus <nn>-<name>.meta.json,
//         and one summary.txt per source inside its folder

import { mkdir, readdir, readFile, writeFile } from 'node:fs/promises';
import https from 'node:https';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const USER_AGENT = 'OeffiSpotti/0.1 (+https://github.com/Memes4Phil/oeffi-spotti)';
const PAGES_ORIGIN = 'https://memes4phil.github.io';
const WL_BASE = 'https://www.wienerlinien.at/ogd_realtime/';
const WL_GAP_MS = 16_000;
const OEBB_GAP_MS = 21_000;
const OEBB_RERUN_GAP_MS = 61_000;
const TIMEOUT_MS = 25_000;

// Fallback values seen on 2026-12-11; the live config file is read first. They are the client id and
// protocol version that the OEBB web app sends with every request, served to every browser.
const OEBB_FALLBACK = {
  aid: '5vHavmuWPWIfetEe',
  ver: '1.88',
  ext: 'OEBB.14',
  client: { id: 'OEBB', type: 'WEB', name: 'webapp', l: 'vs_webapp' },
};

const only = (() => {
  const i = process.argv.indexOf('--only');
  return i > 0 ? process.argv[i + 1] : null;
})();

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const stamp = viennaParts(new Date());
const rawRoot = path.join(repoRoot, 'fixtures', 'raw');
const outRoot = path.join(rawRoot, `${stamp.date}T${stamp.time.slice(0, 4)}`);
// One summary per source. The OEBB one holds response content and is written into the git-ignored oebb/ folder.
const summaries = { wl: [], oebb: [] };
let summary = summaries.wl;

function viennaParts(d) {
  const f = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/Vienna', hourCycle: 'h23',
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit',
  });
  const p = Object.fromEntries(f.formatToParts(d).map((x) => [x.type, x.value]));
  return { date: `${p.year}${p.month}${p.day}`, time: `${p.hour}${p.minute}${p.second}` };
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The limits hold across runs, and a run that stopped early is often started again at once.
async function waitAfterEarlierRuns(source, gapMs) {
  let newest = 0;
  for (const run of await readdir(rawRoot).catch(() => [])) {
    const dir = path.join(rawRoot, run, source);
    for (const file of await readdir(dir).catch(() => [])) {
      if (!file.endsWith('.meta.json')) continue;
      try {
        const meta = JSON.parse(await readFile(path.join(dir, file), 'utf8'));
        // End of that call; a call without an answer counts with the full timeout.
        const end = Date.parse(meta.requestedAt) + (meta.ms ?? TIMEOUT_MS);
        if (Number.isFinite(end)) newest = Math.max(newest, end);
      } catch { /* unreadable meta file: skip it */ }
    }
  }
  // Capped, so that a clock that was set back cannot hold the run for long.
  const wait = Math.min(newest + gapMs - Date.now(), gapMs + TIMEOUT_MS);
  if (wait > 0) {
    console.log(`${source}: waiting ${Math.ceil(wait / 1000)} s after the previous run`);
    await sleep(wait);
  }
}

function extFor(contentType, fallback) {
  const ct = (contentType || '').toLowerCase();
  if (ct.includes('json')) return 'json';
  if (ct.includes('xml')) return 'xml';
  if (ct.includes('javascript')) return 'js';
  if (ct.includes('html')) return 'html';
  return fallback;
}

function request({ url, method = 'GET', headers = {}, body = null }) {
  // node:https on purpose: it sends exactly the headers given (including Origin).
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const req = https.request(url, {
      method,
      headers: { 'User-Agent': USER_AGENT, Accept: '*/*', ...headers },
      timeout: TIMEOUT_MS,
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => resolve({
        status: res.statusCode,
        headers: res.headers,
        body: Buffer.concat(chunks),
        ms: Date.now() - started,
      }));
    });
    req.on('timeout', () => req.destroy(new Error(`timeout after ${TIMEOUT_MS} ms`)));
    req.on('error', reject);
    if (body != null) req.write(body);
    req.end();
  });
}

async function record(source, nn, name, spec, fallbackExt = 'txt') {
  const requestedAt = new Date().toISOString();
  const dir = path.join(outRoot, source);
  await mkdir(dir, { recursive: true });
  const base = `${String(nn).padStart(2, '0')}-${name}`;
  let res;
  try {
    res = await request(spec);
  } catch (err) {
    const meta = { requestedAt, request: spec, error: String(err.message || err) };
    await writeFile(path.join(dir, `${base}.meta.json`), JSON.stringify(meta, null, 2));
    summary.push(`${source}/${base}: NETWORK ERROR ${meta.error}`);
    return { error: meta.error };
  }
  const ext = extFor(res.headers['content-type'], fallbackExt);
  await writeFile(path.join(dir, `${base}.${ext}`), res.body);
  // Set-Cookie holds session tokens and backend addresses: it is never recorded.
  const { 'set-cookie': _cookies, ...headers } = res.headers;
  const meta = {
    requestedAt,
    request: { ...spec, body: spec.body ? JSON.parse(spec.body) : undefined },
    status: res.status,
    ms: res.ms,
    bytes: res.body.length,
    headers,
  };
  await writeFile(path.join(dir, `${base}.meta.json`), JSON.stringify(meta, null, 2));
  const h = res.headers;
  const interesting = ['content-type', 'content-encoding', 'cache-control', 'etag', 'last-modified',
    'access-control-allow-origin', 'access-control-allow-headers', 'access-control-allow-methods']
    .filter((k) => h[k] !== undefined).map((k) => `${k}=${h[k]}`).join(' | ');
  summary.push(`${source}/${base}.${ext}: HTTP ${res.status}, ${res.body.length} bytes, ${res.ms} ms | ${interesting}`);
  let json = null;
  const text = res.body.toString('utf8');
  try { json = JSON.parse(text); } catch { /* not JSON */ }
  return { status: res.status, headers: res.headers, text, json };
}

// ---------------------------------------------------------------- Wiener Linien

function wlHealthy(r) {
  return r && !r.error && r.status === 200 && r.json && r.json.message && r.json.message.messageCode === 1;
}

function note(line) { summary.push(`    ${line}`); }

async function runWienerLinien() {
  await waitAfterEarlierRuns('wl', WL_GAP_MS);
  let n = 0;
  const get = async (name, query) => {
    if (n > 0) await sleep(WL_GAP_MS);
    n += 1;
    return record('wl', n, name, { url: WL_BASE + query });
  };

  const version = await get('version', 'version');
  if (!wlHealthy(version)) { note('STOP: version call not healthy'); return; }
  note(`version payload: ${JSON.stringify(version.json.data).slice(0, 300)}`);

  const listDefault = await get('trafficInfoList-default', 'trafficInfoList');
  if (!wlHealthy(listDefault)) { note('STOP: trafficInfoList not healthy'); return; }
  const itemsDefault = listDefault.json.data?.trafficInfos ?? [];
  note(`default list: ${itemsDefault.length} items, by category ${JSON.stringify(countBy(itemsDefault, (t) => t.refTrafficInfoCategoryId))}`);
  note(`serverTime ${listDefault.json.message.serverTime}`);

  const listAll = await get('trafficInfoList-all4',
    'trafficInfoList?name=stoerunglang&name=stoerungkurz&name=aufzugsinfo&name=fahrtreppeninfo');
  if (!wlHealthy(listAll)) { note('STOP: four-category list not healthy'); return; }
  const items = listAll.json.data?.trafficInfos ?? [];
  note(`four-name list: ${items.length} items, by category ${JSON.stringify(countBy(items, (t) => t.refTrafficInfoCategoryId))}`);
  const lang = items.filter((t) => t.refTrafficInfoCategoryId === 2);
  note(`stoerunglang status: ${JSON.stringify(countBy(lang, (t) => t.status))}`);

  // A stop for the monitor checks: prefer one named by an active control-centre incident.
  const activeWithStop = lang.find((t) => t.status === 'active' && t.relatedStops?.length);
  const kurzWithStop = items.find((t) => t.refTrafficInfoCategoryId === 3 && t.relatedStops?.length);
  const stopA = activeWithStop?.relatedStops[0] ?? kurzWithStop?.relatedStops[0] ?? 4609;
  const stopB = stopA === 4201 ? 4609 : 4201;
  note(`monitor stops: ${stopA} (${activeWithStop ? 'from active incident ' + activeWithStop.name : 'fallback'}) and ${stopB}`);

  const monWith = await get('monitor-with-trafficinfo',
    `monitor?stopId=${stopA}&stopId=${stopB}&activateTrafficInfo=stoerunglang&activateTrafficInfo=stoerungkurz&activateTrafficInfo=aufzugsinfo`);
  if (!wlHealthy(monWith)) { note('STOP: monitor not healthy'); return; }
  const embedded = monWith.json.data?.trafficInfos ?? [];
  note(`monitor (two stopIds): ${monWith.json.data?.monitors?.length ?? 0} monitors, ${embedded.length} embedded trafficInfos`);
  for (const e of embedded.filter((x) => x.time?.start).slice(0, 3)) {
    const ref = items.find((t) => t.name === e.name);
    note(`time check ${e.name}: monitor start ${e.time.start} vs list start ${ref?.time?.start ?? 'not in list'}`);
  }

  const monWithout = await get('monitor-without-trafficinfo', `monitor?stopId=${stopA}`);
  if (!wlHealthy(monWithout)) { note('STOP: plain monitor not healthy'); return; }
  note(`monitor without activateTrafficInfo: trafficInfos ${monWithout.json.data?.trafficInfos ? 'PRESENT (' + monWithout.json.data.trafficInfos.length + ')' : 'absent'}`);

  const news = await get('newsList', 'newsList');
  if (!wlHealthy(news)) { note('STOP: newsList not healthy'); return; }
  const pois = news.json.data?.pois ?? [];
  note(`newsList: ${pois.length} items, by category ${JSON.stringify(countBy(pois, (p) => p.refPoiCategoryId))}`);

  const oneName = (lang.find((t) => t.status === 'active') ?? lang[0])?.name;
  if (oneName) {
    const single = await get('trafficInfo-single', `trafficInfo?name=${encodeURIComponent(oneName)}`);
    note(`single trafficInfo ${oneName}: ${single.json ? JSON.stringify(single.json).slice(0, 200) : 'NOT JSON: ' + (single.text || '').slice(0, 120)}`);
  }
  const oneNews = pois[0]?.name;
  if (oneNews) {
    const single = await get('news-single', `news?name=${encodeURIComponent(oneNews)}`);
    note(`single news ${oneNews}: ${single.json ? JSON.stringify(single.json).slice(0, 200) : 'NOT JSON: ' + (single.text || '').slice(0, 120)}`);
  }
}

function countBy(list, keyFn) {
  const out = {};
  for (const x of list) { const k = String(keyFn(x)); out[k] = (out[k] ?? 0) + 1; }
  return out;
}

// ------------------------------------------------------------------------ OEBB

function pick(text, re) { const m = re.exec(text); return m ? m[1] : null; }

async function runOebb() {
  await waitAfterEarlierRuns('oebb', OEBB_RERUN_GAP_MS);
  let n = 0;
  const step = async (name, spec, fallbackExt) => {
    if (n > 0) await sleep(OEBB_GAP_MS);
    n += 1;
    return record('oebb', n, name, spec, fallbackExt);
  };

  const cfgRes = await step('webapp-config', { url: 'https://fahrplan.oebb.at/webapp/js/hafas_webapp_config.js' }, 'js');
  if (cfgRes.error || cfgRes.status !== 200) { note('STOP: config file not readable'); return; }
  const cfg = {
    aid: pick(cfgRes.text, /["']?aid["']?\s*:\s*["']([A-Za-z0-9]{8,})["']/) ?? OEBB_FALLBACK.aid,
    ver: pick(cfgRes.text, /["']?hciVersion["']?\s*:\s*["']([0-9.]+)["']/) ?? OEBB_FALLBACK.ver,
    ext: pick(cfgRes.text, /["']?hciExt["']?\s*:\s*["']([A-Za-z0-9._-]+)["']/) ?? OEBB_FALLBACK.ext,
  };
  note(`config: aid ${cfg.aid === OEBB_FALLBACK.aid ? 'unchanged' : 'CHANGED'}, ver ${cfg.ver}, ext ${cfg.ext}`);
  const clientSnippet = pick(cfgRes.text, /(["']?hciClient["']?\s*:\s*\{[^}]*\})/);
  note(`config hciClient: ${clientSnippet ?? 'not found by regex'}`);

  const now = viennaParts(new Date());
  const gate = (meth, req, extraHeaders = {}) => ({
    url: 'https://fahrplan.oebb.at/gate',
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...extraHeaders },
    body: JSON.stringify({
      id: '1', ver: cfg.ver, ext: cfg.ext, lang: 'deu',
      auth: { type: 'AID', aid: cfg.aid },
      client: OEBB_FALLBACK.client,
      formatted: false,
      svcReqL: [{ meth, id: '1|1|', req }],
    }),
  });
  const svc = (r) => r.json?.svcResL?.[0];
  const gateOk = (r) => r && !r.error && r.status === 200 && r.json?.err === 'OK' && svc(r)?.err === 'OK';
  const describeErr = (r) => `HTTP ${r.status}, err ${r.json?.err}, svc err ${svc(r)?.err} ${svc(r)?.errTxt ?? ''} ${(r.text || '').slice(0, 160)}`;

  const info = await step('gate-ServerInfo', gate('ServerInfo', {}, { Origin: PAGES_ORIGIN }));
  if (info.error) { note('STOP: gate unreachable'); return; }
  if (!gateOk(info)) { note(`STOP: ServerInfo failed: ${describeErr(info)}`); return; }
  note(`ServerInfo: ${JSON.stringify(svc(info).res).slice(0, 300)}`);

  const pre = await step('gate-preflight', {
    url: 'https://fahrplan.oebb.at/gate',
    method: 'OPTIONS',
    headers: {
      Origin: PAGES_ORIGIN,
      'Access-Control-Request-Method': 'POST',
      'Access-Control-Request-Headers': 'content-type',
    },
  });
  if (pre.error) { note('STOP: preflight request failed'); return; }

  const him = await step('gate-HimSearch', gate('HimSearch', {
    himFltrL: [{ type: 'CH', mode: 'INC', value: 'MAP_CUSTOMER' }],
    maxNum: 100, dateB: now.date, timeB: now.time, dateE: now.date,
  }));
  if (him.error) { note('STOP: HimSearch network error'); return; }
  if (gateOk(him)) {
    const msgs = svc(him).res?.msgL ?? [];
    note(`HimSearch: ${msgs.length} messages, comp ${JSON.stringify(countBy(msgs, (m) => m.comp))}`);
    note(`HimSearch message keys: ${[...new Set(msgs.flatMap((m) => Object.keys(m)))].sort().join(',')}`);
    note(`HimSearch common keys: ${Object.keys(svc(him).res?.common ?? {}).join(',')}`);
    note(`HimSearch hids: ${msgs.slice(0, 5).map((m) => m.hid).join(', ')}`);
  } else { note(`HimSearch failed: ${describeErr(him)}`); }

  const rss = await step('rss', { url: 'https://fahrplan.oebb.at/bin/help.exe/dnl?protocol=https:&tpl=rss_WI_oebb&' }, 'xml');
  if (rss.error) { note('STOP: RSS network error'); return; }
  const guids = [...(rss.text || '').matchAll(/<guid[^>]*>([^<]*)<\/guid>/g)].map((m) => m[1]);
  note(`RSS: ${guids.length} guids, first ${guids.slice(0, 3).join(' ; ')}`);

  const board = await step('gate-StationBoard', gate('StationBoard', {
    stbLoc: { lid: 'A=1@L=8103000@' }, type: 'DEP', date: now.date, time: now.time,
    maxJny: 40, dur: 120, jnyFltrL: [{ type: 'PROD', mode: 'INC', value: '8191' }],
  }));
  if (board.error) { note('STOP: StationBoard network error'); return; }
  let jid = null;
  if (gateOk(board)) {
    const res = svc(board).res ?? {};
    const jny = res.jnyL ?? [];
    jid = jny[0]?.jid ?? null;
    note(`StationBoard: ${jny.length} journeys, operators ${JSON.stringify((res.common?.opL ?? []).map((o) => o.name))}`);
    note(`StationBoard journey keys: ${[...new Set(jny.flatMap((j) => Object.keys(j)))].sort().join(',')}`);
    note(`StationBoard with realtime: ${jny.filter((j) => j.stbStop?.dTimeR).length} of ${jny.length}; common keys ${Object.keys(res.common ?? {}).join(',')}`);
  } else { note(`StationBoard failed: ${describeErr(board)}`); }

  const loc = await step('gate-LocMatch', gate('LocMatch', {
    input: { loc: { type: 'S', name: 'Wien Meidling?' }, maxLoc: 4, field: 'S' },
  }));
  if (loc.error) { note('STOP: LocMatch network error'); return; }
  note(gateOk(loc)
    ? `LocMatch: ${(svc(loc).res?.match?.locL ?? []).map((l) => `${l.name} (${l.extId})`).join(', ')}`
    : `LocMatch failed: ${describeErr(loc)}`);

  if (jid) {
    const det = await step('gate-JourneyDetails', gate('JourneyDetails', { jid, getPolyline: false }));
    if (det.error) { note('JourneyDetails network error'); return; }
    note(gateOk(det)
      ? `JourneyDetails: ${(svc(det).res?.journey?.stopL ?? []).length} stops`
      : `JourneyDetails failed: ${describeErr(det)}`);
  }
}

// ------------------------------------------------------------------------ main

console.log(`Recording to ${outRoot}`);
console.log(`User-Agent: ${USER_AGENT}`);
if (only !== 'oebb') { summary = summaries.wl; summary.push('--- Wiener Linien'); await runWienerLinien(); }
if (only !== 'wl') { summary = summaries.oebb; summary.push('--- OEBB'); await runOebb(); }
for (const [source, lines] of Object.entries(summaries)) {
  if (lines.length === 0) continue;
  await mkdir(path.join(outRoot, source), { recursive: true });
  await writeFile(path.join(outRoot, source, 'summary.txt'), lines.join('\n') + '\n');
  console.log(lines.join('\n'));
}
