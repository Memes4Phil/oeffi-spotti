// Re-runs every scenario and compares the result byte for byte with the expected files on disk.
// Also checks that a replay from the log gives the same files, and that steps without an answer
// (error, skip, refused) wrote no log row and changed no incident. Exit code 1 on any difference.
// Scenarios under fixtures/expected/oebb/ read real ÖBB answers that exist only locally; they are
// reported as skipped when a body is missing.
//   node tools/golden/check.mjs
import fs from 'node:fs';
import path from 'node:path';
import { listScenarios, runScenario, missingBodies, OUTPUT_FILES } from './scenario.mjs';

let bad = 0, ok = 0, skipped = 0;
for (const s of listScenarios()) {
  const missing = missingBodies(s.dir);
  if (missing.length) { skipped++; console.log(`SKIP ${s.name}: missing ${missing.join(', ')}`); continue; }
  const r = runScenario(s.dir);
  const problems = [];
  for (const f of OUTPUT_FILES) {
    const p = path.join(s.dir, f);
    if (!fs.existsSync(p)) { problems.push(`${f} missing`); continue; }
    const want = fs.readFileSync(p, 'utf8');
    if (want !== r.outputs[f]) {
      const a = want.split('\n'), b = r.outputs[f].split('\n');
      let k = 0; while (k < a.length && a[k] === b[k]) k++;
      problems.push(`${f} differs at line ${k + 1}: expected ${JSON.stringify(a[k] ?? '<end>')} got ${JSON.stringify(b[k] ?? '<end>')}`);
    }
  }
  if (r.replayDiff.length) problems.push(`replay from the log differs in ${r.replayDiff.join(', ')}`);
  if (r.violations.length) problems.push(`steps ${r.violations.join(',')} without an answer changed the log or an incident`);
  const c = r.counts;
  if (problems.length) { bad++; console.log(`FAIL ${s.name}`); for (const x of problems) console.log('     ' + x); }
  else { ok++; console.log(`OK   ${s.name}: steps ${c.steps}, incidents ${c.incidents}, events ${c.events}`); }
}
console.log(`${ok} equal, ${bad} different, ${skipped} skipped`);
process.exit(bad ? 1 : 0);
