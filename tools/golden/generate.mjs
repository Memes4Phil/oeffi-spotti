// Runs every scenario under fixtures/expected/ and prints its counts.
// With --write it (re)writes the expected files next to each scenario.json; review the result as a diff.
//   node tools/golden/generate.mjs            dry run: counts only
//   node tools/golden/generate.mjs --write    write incidents.json, events.json, log.json, health.json, board.json
// An optional name filters the scenarios (substring match), e.g. node tools/golden/generate.mjs --write s8
import fs from 'node:fs';
import path from 'node:path';
import { listScenarios, runScenario, missingBodies, OUTPUT_FILES } from './scenario.mjs';

const args = process.argv.slice(2);
const write = args.includes('--write');
const filter = args.find((a) => !a.startsWith('--'));
let failed = false;

for (const s of listScenarios().filter((x) => !filter || x.name.includes(filter))) {
  const missing = missingBodies(s.dir);
  if (missing.length) { console.log(`SKIP  ${s.name}: missing ${missing.join(', ')}`); continue; }
  const r = runScenario(s.dir);
  const c = r.counts;
  const problems = [...(r.replayDiff.length ? [`replay differs in ${r.replayDiff.join(', ')}`] : []),
    ...(r.violations.length ? [`steps ${r.violations.join(',')} without an answer changed state`] : [])];
  if (problems.length) failed = true;
  if (write) for (const f of OUTPUT_FILES) fs.writeFileSync(path.join(s.dir, f), r.outputs[f]);
  console.log(`${write ? 'WROTE' : 'RAN  '} ${s.name}: steps ${c.steps}, incidents ${c.incidents} (open ${c.open}), events ${c.events} ${JSON.stringify(c.byType)}, log rows ${c.logRows}${problems.length ? '  PROBLEM: ' + problems.join('; ') : ''}`);
}
process.exit(failed ? 1 : 0);
