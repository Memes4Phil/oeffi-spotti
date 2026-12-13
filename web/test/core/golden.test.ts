// Golden parity (website.md 3.2): the reducer files the site bundles reproduce every expected file byte for byte.
// Scenarios under fixtures/expected/oebb/ read real ÖBB answers that exist only on the recording machine; they are
// skipped when a body is missing, and their failure messages never quote file content.
import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { listScenarios, missingBodies, runScenario, OUTPUT_FILES } from '../../../tools/golden/scenario.mjs';

/** The tracked scenarios on 2026-12-13: phone and PC recordings, s1 to s15, su2 and five synthetic HimSearch runs. */
const TRACKED_TODAY = 27;

interface Scenario { name: string; dir: string; local: boolean }
const scenarios: Scenario[] = listScenarios();

function firstDifference(want: string, got: string, quote: boolean): string {
  const a = want.split('\n'), b = got.split('\n');
  let k = 0;
  while (k < a.length && a[k] === b[k]) k++;
  return quote ? `differs at line ${k + 1}: expected ${JSON.stringify(a[k] ?? '<end>')} got ${JSON.stringify(b[k] ?? '<end>')}` : `differs at line ${k + 1}`;
}

describe('golden parity through the bundled reducer', () => {
  it('finds at least the tracked scenarios of today', () => {
    expect(scenarios.filter((s) => !s.local).length).toBeGreaterThanOrEqual(TRACKED_TODAY);
  });

  for (const s of scenarios) {
    const unavailable = s.local && missingBodies(s.dir).length > 0;
    it.skipIf(unavailable)(s.name, () => {
      const r = runScenario(s.dir);
      const problems: string[] = [];
      for (const f of OUTPUT_FILES) {
        const p = path.join(s.dir, f);
        if (!fs.existsSync(p)) {
          problems.push(`${f} missing`);
          continue;
        }
        const want = fs.readFileSync(p, 'utf8');
        if (want !== r.outputs[f]) problems.push(`${f} ${firstDifference(want, r.outputs[f], !s.local)}`);
      }
      expect(problems).toEqual([]);
      expect(r.replayDiff).toEqual([]);
      expect(r.violations).toEqual([]);
    });
  }
});
