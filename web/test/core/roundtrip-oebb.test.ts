// Round trip of the ÖBB steps through the delivery log (website.md 3.3), as the browser keeps them: the ÖBB steps of
// every scenario (the synthetic him-* runs, and the local recordings), skips removed, are recorded with LOCAL_POLICY,
// written, read back and folded; all five outputs must equal the direct run of the same steps byte for byte. Local
// scenarios (fixtures/expected/oebb/) run only where their bodies exist, and their messages never quote file content.
import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { listScenarios, loadScenario, missingBodies } from '../../../tools/golden/scenario.mjs';
import { Engine } from '../../../tools/golden/engine.mjs';
import { outputs, OUTPUT_FILES } from '../../../tools/golden/model-json.mjs';
import { emptyLog, foldInputs, LOCAL_POLICY, parseLog, recordPoll, serializeLog } from '../../../tools/snapshot/log.mjs';

const SOURCE = 'oebb';
const FEED = 'oebb.HimSearch';

interface Scenario { name: string; dir: string; local: boolean }
type Input = Record<string, any>;

const sourcesOf = (dir: string): Set<string> =>
  new Set(JSON.parse(fs.readFileSync(path.join(dir, 'scenario.json'), 'utf8')).polls.map((p: { source: string }) => p.source));
const scenarios: Scenario[] = listScenarios().filter((s: Scenario) => sourcesOf(s.dir).has(SOURCE));

function deliveryOf(p: Input) {
  return p.outcome === 'OK'
    ? { at: p.at, outcome: 'OK', why: '', items: p.items, capped: !!p.capped, http: 200, bytes: null, ms: null, anomalies: p.anomalies ?? [] }
    : { at: p.at, outcome: p.outcome, why: p.why, items: null, capped: false, http: null, bytes: null, ms: null, anomalies: [] };
}

function firstDifference(want: string, got: string, quote: boolean): string {
  const a = want.split('\n'), b = got.split('\n');
  let k = 0;
  while (k < a.length && a[k] === b[k]) k++;
  return quote ? `differs at line ${k + 1}: direct ${JSON.stringify(a[k] ?? '<end>')} folded ${JSON.stringify(b[k] ?? '<end>')}` : `differs at line ${k + 1}`;
}

function fold(...batches: Input[][]): Engine {
  const eng = new Engine();
  for (const b of batches) for (const p of b) eng.apply(p as never);
  return eng;
}

describe(`round trip of the ${SOURCE} steps through the delivery log`, () => {
  it('covers the tracked scenarios', () => {
    expect(scenarios.filter((s) => !s.local).length).toBeGreaterThanOrEqual(5);
  });

  for (const s of scenarios) {
    it.skipIf(s.local && missingBodies(s.dir).length > 0)(s.name, () => {
      const inputs: Input[] = loadScenario(s.dir).steps.map((x: { input: Input }) => x.input)
        .filter((p: Input) => p.source === SOURCE && p.outcome !== 'SKIPPED' && p.outcome !== 'CANCELLED');
      expect(inputs.length).toBeGreaterThan(0);
      const asOf = inputs[inputs.length - 1].at;
      const direct = outputs(fold(inputs), asOf);

      let log = emptyLog(SOURCE, FEED);
      let half = log;
      inputs.forEach((p, i) => {
        const r = recordPoll(log, deliveryOf(p) as never, LOCAL_POLICY);
        expect(r.recorded).toBe(true);
        log = r.log;
        if (i === Math.floor((inputs.length - 1) / 2)) half = log;
      });
      const text = serializeLog(log);
      const parsed = parseLog(text);
      expect(parsed.ok ? 'valid' : s.local ? 'invalid' : parsed.why).toBe('valid');
      if (!parsed.ok) return;
      expect(serializeLog(parsed.log) === text, 'serializeLog(parseLog(text)) is not the same text').toBe(true);
      const all = foldInputs(parsed.log);
      expect(all.length).toBe(inputs.length);

      const folded = outputs(fold(all), asOf);
      expect(OUTPUT_FILES.filter((f: string) => folded[f] !== direct[f]).map((f: string) => `${f} ${firstDifference(direct[f], folded[f], !s.local)}`)).toEqual([]);

      // what the site does on a reload: fold a shorter log, then apply only the later polls of the longer one
      const halfLast = Date.parse(half.polls[half.polls.length - 1].at);
      const later = foldInputs(parsed.log, halfLast);
      expect(later.length).toBe(inputs.filter((p) => p.at > halfLast).length);
      const incremental = outputs(fold(foldInputs(half), later), asOf);
      expect(OUTPUT_FILES.filter((f: string) => incremental[f] !== direct[f])).toEqual([]);
    });
  }
});
