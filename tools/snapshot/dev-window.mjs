// Writes the delivery log for the local site, web/public/dev-data/window.json (git-ignored): the 11 Wiener Linien
// answers the phone recorded on 2026-12-12 as job polls 5 minutes apart, ending at --now (default: 3 minutes ago),
// recorded and rolled exactly as the snapshot job does it. Offline: no request is sent.
//   node tools/snapshot/dev-window.mjs [--now <iso>] [--out <file>]
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { readWl, MIN } from '../golden/engine.mjs';
import { iso } from '../golden/model-json.mjs';
import { emptyLog, recordPoll, rollWindow, serializeLog, validateLog, JOB_POLICY, JOB_ROLL } from './log.mjs';
import { JOB_VERSION, USER_AGENT, CRON } from './run.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
export const PHONE_BODIES = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
export const DEV_WINDOW = path.join(ROOT, 'web', 'public', 'dev-data', 'window.json');

/** The dev window as a log: the phone bodies at end - 50 min, end - 45 min, …, end. */
export function buildDevWindow(end) {
  const files = fs.readdirSync(PHONE_BODIES).filter((f) => f.endsWith('.json')).sort();
  let log = emptyLog('wl', 'wl.trafficInfoList');
  files.forEach((f, i) => {
    const at = end - (files.length - 1 - i) * 5 * MIN;
    const text = fs.readFileSync(path.join(PHONE_BODIES, f), 'utf8');
    const r = readWl(text);
    const base = { at, capped: false, http: 200, bytes: Buffer.byteLength(text, 'utf8'), ms: null };
    const d = r.outcome === 'OK' ? { ...base, outcome: 'OK', why: '', items: r.items, anomalies: r.anomalies }
      : { ...base, outcome: 'REFUSED', why: r.why, items: null, anomalies: [] };
    log = recordPoll(log, d, JOB_POLICY).log;
    log = rollWindow(log, at, JOB_ROLL).log;
  });
  return {
    ...log, writtenAt: iso(end),
    job: { version: JOB_VERSION, userAgent: USER_AGENT, cron: CRON, heartbeatMs: JOB_POLICY.heartbeatMs, repoSizeKb: null, error: null },
  };
}

function cli(argv) {
  let now = Date.now() - 3 * MIN, out = DEV_WINDOW;
  for (let i = 0; i < argv.length; i += 2) {
    if (argv[i] === '--now') {
      now = Date.parse(argv[i + 1]);
      if (!Number.isFinite(now)) throw new Error('--now is not a time: ' + argv[i + 1]);
    } else if (argv[i] === '--out') out = path.resolve(argv[i + 1]);
    else throw new Error('unknown option ' + argv[i]);
  }
  const log = buildDevWindow(now);
  const v = validateLog(log);
  if (!v.ok) throw new Error('dev window invalid: ' + v.why);
  const text = serializeLog(log);
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, text, 'utf8');
  console.log(`wrote ${out}: ${log.polls.length} recorded polls (${log.polls.map((p) => p.reason).join(', ')}), ${Buffer.byteLength(text, 'utf8')} bytes, newest ${log.polls.at(-1).at}`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) cli(process.argv.slice(2));
