// Scenario runner. A scenario describes what the transport delivered; each step is classified like the app does it,
// fed to the reference reducer, and the final state is written as incidents, events, log, health and board.
// The fixed serialization of the expected files (fixtures/expected/<scenario>/) lives in model-json.mjs and is
// re-exported here, so that generate.mjs and check.mjs keep their imports.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Engine, replay, readWl, readHim, canon } from './engine.mjs';
import { outputs, OUTPUT_FILES } from './model-json.mjs';

export { iso, serialize, incidentOut, eventOut, healthOut, boardOut, outputs, OUTPUT_FILES } from './model-json.mjs';
export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
export const EXPECTED = path.join(ROOT, 'fixtures', 'expected');

// ---------- reading a scenario ----------
function itemList(j, source) {
  return source === 'oebb' ? { list: j.svcResL[0].res.msgL, key: 'hid' } : { list: j.data.trafficInfos, key: 'name' };
}
function setPath(obj, dotted, value) {
  const keys = dotted.split('.');
  let o = obj;
  for (const k of keys.slice(0, -1)) o = o[k] ?? (o[k] = {});
  o[keys.at(-1)] = value;
}
export function loadScenario(dir) {
  const sc = JSON.parse(fs.readFileSync(path.join(dir, 'scenario.json'), 'utf8'));
  const cache = new Map();
  const file = (rel) => {
    const p = path.resolve(dir, rel);
    if (!cache.has(p)) cache.set(p, fs.readFileSync(p, 'utf8'));
    return cache.get(p);
  };
  const last = {};
  const steps = sc.polls.map((poll, ix) => {
    const kinds = ['body' in poll || 'status' in poll, 'error' in poll, 'skip' in poll].filter(Boolean).length;
    if (kinds !== 1) throw new Error(`${sc.name} poll ${ix + 1}: exactly one of status+body, error, skip`);
    if (poll.patch && !poll.synthetic) throw new Error(`${sc.name} poll ${ix + 1}: a patched step needs "synthetic"`);
    const at = Date.parse(poll.at);
    if (Number.isNaN(at)) throw new Error(`${sc.name} poll ${ix + 1}: bad time ${poll.at}`);
    if ('error' in poll) return { poll, input: { source: poll.source, at, outcome: 'NO_ANSWER', why: poll.error } };
    if ('skip' in poll) return { poll, input: { source: poll.source, at, outcome: poll.skip === 'cancelled' ? 'CANCELLED' : 'SKIPPED', why: poll.skip === 'cancelled' ? '' : poll.skip } };
    let body = poll.body === '@same' ? last[poll.source] : poll.body != null ? file(poll.body) : '';
    if (body == null) throw new Error(`${sc.name} poll ${ix + 1}: "@same" without a previous body`);
    if (poll.patch?.length) {
      const j = JSON.parse(body);
      const { list, key } = itemList(j, poll.source);
      for (const op of poll.patch) {
        if (op.op === 'removeItems') {
          for (const n of op.names) { const k = list.findIndex((t) => t[key] === n); if (k < 0) throw new Error(`removeItems: ${n} not found`); list.splice(k, 1); }
        } else if (op.op === 'addItemsFrom') {
          const other = itemList(JSON.parse(file(op.body)), poll.source).list;
          for (const n of op.names) {
            const it = other.find((t) => t[key] === n);
            if (!it) throw new Error(`addItemsFrom: ${n} not in ${op.body}`);
            const k = list.findIndex((t) => t[key] === n);
            if (k >= 0) list[k] = structuredClone(it); else list.push(structuredClone(it));
          }
        } else if (op.op === 'setField') {
          const it = list.find((t) => t[key] === op.name);
          if (!it) throw new Error(`setField: ${op.name} not found`);
          setPath(it, op.path, structuredClone(op.value));
        } else throw new Error('unknown patch op ' + op.op);
      }
      body = JSON.stringify(j);
    }
    last[poll.source] = body;
    const status = poll.status ?? 200;
    if (status !== 200) return { poll, input: { source: poll.source, at, outcome: 'REFUSED', why: 'http_' + status } };
    const maxNum = poll.maxNum ?? sc.sources?.oebb?.maxNum ?? 100;
    const read = poll.source === 'oebb' ? readHim(body, maxNum) : readWl(body);
    return { poll, input: { source: poll.source, at, ...read } };
  });
  return { scenario: sc, steps };
}

// ---------- running ----------
const NOT_ANSWERS = new Set(['NO_ANSWER', 'REFUSED', 'SKIPPED', 'CANCELLED']);
export function runScenario(dir) {
  const { scenario, steps } = loadScenario(dir);
  const eng = new Engine();
  const violations = [];
  steps.forEach(({ input }, ix) => {
    const quiet = NOT_ANSWERS.has(input.outcome);
    const before = quiet ? { log: eng.log.length, incidents: canon(eng.snapshot().incidents) } : null;
    eng.apply(input);
    if (quiet && (eng.log.length !== before.log || canon(eng.snapshot().incidents) !== before.incidents)) violations.push(ix + 1);
  });
  const asOf = steps.length ? steps.at(-1).input.at : null;
  const live = outputs(eng, asOf);
  const rep = replay(eng);
  const replayed = outputs(rep, asOf);
  const replayDiff = OUTPUT_FILES.filter((f) => live[f] !== replayed[f]);
  if (canon(eng.snapshot()) !== canon(rep.snapshot())) replayDiff.push('snapshot');
  const counts = {
    steps: steps.length,
    incidents: eng.incidents.length,
    open: eng.incidents.filter((i) => i.status !== 'RESOLVED').length,
    events: eng.events.length,
    byType: eng.events.reduce((o, e) => ((o[e.type] = (o[e.type] || 0) + 1), o), {}),
    logRows: eng.log.length,
  };
  return { scenario, outputs: live, replayDiff, violations, counts };
}

// every scenario folder: fixtures/expected/<name>/ (tracked) and fixtures/expected/oebb/<name>/ (local only)
export function listScenarios() {
  const out = [];
  const scan = (base, local) => {
    if (!fs.existsSync(base)) return;
    for (const n of fs.readdirSync(base).sort()) {
      const d = path.join(base, n);
      if (fs.existsSync(path.join(d, 'scenario.json'))) out.push({ name: (local ? 'oebb/' : '') + n, dir: d, local });
    }
  };
  scan(EXPECTED, false);
  scan(path.join(EXPECTED, 'oebb'), true);
  return out;
}

// a local scenario can run only when every body it names exists
export function missingBodies(dir) {
  const sc = JSON.parse(fs.readFileSync(path.join(dir, 'scenario.json'), 'utf8'));
  const names = new Set();
  for (const p of sc.polls) {
    if (p.body && p.body !== '@same') names.add(p.body);
    for (const op of p.patch || []) if (op.body) names.add(op.body);
  }
  return [...names].filter((b) => !fs.existsSync(path.resolve(dir, b)));
}
