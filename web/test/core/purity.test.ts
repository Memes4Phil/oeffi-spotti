// The shared modules are pure (website.md 3.5): the site bundles them, so they import nothing from Node and never
// read a clock, a random source, the network or the storage. Checked on the source text and by running them under
// two different fake clocks with the random source and fetch made to throw.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { loadScenario, listScenarios } from '../../../tools/golden/scenario.mjs';
import { Engine } from '../../../tools/golden/engine.mjs';
import { outputs, stationsOf } from '../../../tools/golden/model-json.mjs';
import {
  emptyLog, foldInputs, JOB_POLICY, JOB_ROLL, parseLog, recordPoll, rollWindow, serializeLog, validateLog,
} from '../../../tools/snapshot/log.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const PURE = {
  'tools/golden/engine.mjs': ['./sha256.mjs'],
  'tools/golden/board.mjs': ['./engine.mjs'],
  'tools/golden/model-json.mjs': ['./engine.mjs', './board.mjs'],
  'tools/golden/sha256.mjs': [],
  'tools/snapshot/log.mjs': ['../golden/engine.mjs', '../golden/model-json.mjs'],
} as const;

// usages that read the clock, chance, the network, the storage or the process; comments count too (be plain)
const FORBIDDEN: [string, RegExp][] = [
  ['Date.now', /\bDate\.now\b/],
  ['new Date()', /\bnew\s+Date\s*\(\s*\)/],
  ['Math.random', /\bMath\.random\b/],
  ['performance', /\bperformance\b/],
  ['fetch', /\bfetch\b/],
  ['XMLHttpRequest', /\bXMLHttpRequest\b/],
  ['localStorage', /\blocalStorage\b/],
  ['sessionStorage', /\bsessionStorage\b/],
  ['indexedDB', /\bindexedDB\b/],
  ['process', /\bprocess\b/],
  ['require', /\brequire\s*\(/],
  ['globalThis', /\bglobalThis\b/],
  ['window.', /(?<![\w./])window\s*\.\s*[a-z]/],
  ['document', /\bdocument\b/],
  ['navigator', /\bnavigator\b/],
];

function importsOf(text: string): string[] {
  const out: string[] = [];
  for (const m of text.matchAll(/^\s*(?:import|export)\s[^;]*?\bfrom\s*['"]([^'"]+)['"]/gm)) out.push(m[1]);
  for (const m of text.matchAll(/^\s*import\s*['"]([^'"]+)['"]/gm)) out.push(m[1]);
  for (const m of text.matchAll(/\bimport\s*\(\s*['"`]([^'"`]+)/g)) out.push(m[1]);
  return [...new Set(out)].sort();
}

describe('purity of the shared modules', () => {
  for (const [rel, allowed] of Object.entries(PURE)) {
    it(`${rel} imports only its pure neighbours`, () => {
      const text = fs.readFileSync(path.join(ROOT, rel), 'utf8');
      const imports = importsOf(text);
      expect(imports.filter((s) => s.startsWith('node:'))).toEqual([]);
      expect(imports).toEqual([...allowed].sort());
    });

    it(`${rel} reads no clock, chance, network, storage or process`, () => {
      const text = fs.readFileSync(path.join(ROOT, rel), 'utf8');
      expect(FORBIDDEN.filter(([, re]) => re.test(text)).map(([name]) => name)).toEqual([]);
    });
  }
});

describe('the shared modules under fake clocks', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  // a recorded Wiener Linien scenario and a synthetic HimSearch one, read before any trap is set
  const pick = (name: string) => listScenarios().find((s: { name: string }) => s.name === name);
  const inputsOf = (name: string) => loadScenario(pick(name).dir).steps.map((s: { input: unknown }) => s.input);

  function everything(inputs: Array<Record<string, any>>): string {
    const eng = new Engine();
    for (const p of inputs) eng.apply(p as never);
    const last = inputs[inputs.length - 1].at as number;
    const out = outputs(eng, last);
    let log = emptyLog(inputs[0].source, inputs[0].source === 'wl' ? 'wl.trafficInfoList' : 'oebb.HimSearch');
    for (const p of inputs) {
      if (p.outcome === 'SKIPPED' || p.outcome === 'CANCELLED') continue;
      const d = p.outcome === 'OK'
        ? { at: p.at, outcome: 'OK', why: '', items: p.items, capped: !!p.capped, http: 200, bytes: null, ms: null, anomalies: [] }
        : { at: p.at, outcome: p.outcome, why: p.why, items: null, capped: false, http: null, bytes: null, ms: null, anomalies: [] };
      log = recordPoll(log, d as never, JOB_POLICY).log;
    }
    log = rollWindow(log, last, JOB_ROLL).log;
    const text = serializeLog(log);
    const parsed = parseLog(text);
    if (!parsed.ok || !validateLog(JSON.parse(text)).ok) throw new Error('invalid log');
    const folded = new Engine();
    for (const p of foldInputs(parsed.log)) folded.apply(p);
    return JSON.stringify([out, text, outputs(folded, last), stationsOf([eng, folded])]);
  }

  it('give the same results whatever the clock says, without chance or network', () => {
    const wl = inputsOf('phone-11-failed-polls');
    const him = inputsOf('him-vanish-return');
    const trap = (what: string) => () => { throw new Error(what + ' was called'); };
    vi.spyOn(Math, 'random').mockImplementation(trap('Math.random'));
    vi.stubGlobal('fetch', trap('fetch'));
    vi.useFakeTimers({ now: Date.UTC(2031, 0, 1, 12), toFake: ['Date', 'performance'] });
    expect(Date.now()).toBe(Date.UTC(2031, 0, 1, 12));
    const first = [everything(wl), everything(him)];
    vi.setSystemTime(Date.UTC(2026, 6, 1, 3, 0, 0));
    expect(new Date().getUTCFullYear()).toBe(2026);
    const second = [everything(wl), everything(him)];
    expect(second[0] === first[0]).toBe(true);
    expect(second[1] === first[1]).toBe(true);
  });
});
