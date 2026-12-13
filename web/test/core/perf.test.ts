// Perf smoke (website.md 3.5): a synthetic 48-hour window, the 11 recorded phone answers cycled back and forth as
// 576 job polls 5 minutes apart (more churn than real), is read and folded in under 1.5 s in Node. The phone is
// measured in the live check; above 1.5 s there the fold moves into a Web Worker.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { Engine, readWl } from '../../../tools/golden/engine.mjs';
import { boardOut, eventOut, incidentOut } from '../../../tools/golden/model-json.mjs';
import { emptyLog, foldInputs, JOB_POLICY, parseLog, recordPoll, serializeLog } from '../../../tools/snapshot/log.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PHONE = path.join(ROOT, 'fixtures', 'raw', '20261212T2123-phone', 'wl');
const POLLS = 576;
const LIMIT_MS = 1500;

function window48h(): { text: string; last: number } {
  const reads = fs.readdirSync(PHONE).filter((f) => f.endsWith('.json')).sort()
    .map((f) => readWl(fs.readFileSync(path.join(PHONE, f), 'utf8')));
  const order = [...reads.keys(), ...[...reads.keys()].reverse().slice(1, -1)]; // 0 … 10, 9 … 1, 0 …
  const start = Date.parse('2026-12-11T17:03:00.000+01:00');
  let log = emptyLog('wl', 'wl.trafficInfoList');
  for (let k = 0; k < POLLS; k++) {
    const r = reads[order[k % order.length]];
    if (r.outcome !== 'OK') throw new Error('a phone answer is not OK');
    const d = { at: start + k * 300_000, outcome: 'OK', why: '', items: r.items, capped: false, http: 200, bytes: 40_000, ms: 300, anomalies: [] };
    log = recordPoll(log, d as never, JOB_POLICY).log;
  }
  return { text: serializeLog(log), last: start + (POLLS - 1) * 300_000 };
}

describe('perf smoke', () => {
  it(`reads and folds ${POLLS} polls in under ${LIMIT_MS} ms`, () => {
    const { text, last } = window48h();
    const once = () => {
      const t0 = performance.now();
      const p = parseLog(text);
      if (!p.ok) throw new Error('invalid window: ' + p.why);
      const eng: any = new Engine();
      for (const poll of foldInputs(p.log)) eng.apply(poll);
      const t1 = performance.now();
      const board = boardOut(eng, last);
      const events = eng.events.map(eventOut);
      const incidents = eng.incidents.map((i: any) => incidentOut(i, eng));
      const t2 = performance.now();
      return { fold: t1 - t0, projection: t2 - t1, polls: p.log.polls.length, events: events.length, incidents: incidents.length, rows: board.sections.length };
    };
    // the better of two runs, so that a busy machine does not fail the check by chance
    const runs = [once(), once()];
    const best = Math.min(...runs.map((r) => r.fold));
    console.log(`fold of ${runs[0].polls} polls: ${runs.map((r) => r.fold.toFixed(0)).join(' / ')} ms; projection ${runs[0].projection.toFixed(0)} ms; `
      + `${runs[0].events} events, ${runs[0].incidents} incidents; window ${Math.round(text.length / 1024)} KB`);
    expect(runs[0].polls).toBe(POLLS);
    expect(best).toBeLessThan(LIMIT_MS);
  });
});
