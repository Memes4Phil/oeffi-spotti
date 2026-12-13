// The projection module (tools/golden/model-json.mjs, website.md 3.1 and 3.5): moved out of scenario.mjs without a
// change, plus boardOutOf, sourceStateOut and stationsOf for the site's two engines.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import * as S from '../../../tools/golden/scenario.mjs';
import { Engine } from '../../../tools/golden/engine.mjs';
import * as M from '../../../tools/golden/model-json.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
interface Scenario { name: string; dir: string; local: boolean }
type Input = Record<string, any>;

const scenarios: Scenario[] = S.listScenarios();
const runnable = (s: Scenario) => !(s.local && S.missingBodies(s.dir).length > 0);
const inputsOf = (s: Scenario): Input[] => S.loadScenario(s.dir).steps.map((x: { input: Input }) => x.input);
const byName = (n: string) => scenarios.find((s) => s.name === n)!;
function engineOf(inputs: Input[]): any {
  const eng = new Engine();
  for (const p of inputs) eng.apply(p as never);
  return eng;
}

describe('scenario.mjs re-exports the projection', () => {
  it('the very same functions', () => {
    for (const n of ['iso', 'serialize', 'incidentOut', 'eventOut', 'healthOut', 'boardOut', 'outputs', 'OUTPUT_FILES'] as const) {
      expect((S as Record<string, unknown>)[n], n).toBe((M as Record<string, unknown>)[n]);
    }
    expect(M.OUTPUT_FILES).toEqual(['incidents.json', 'events.json', 'log.json', 'health.json', 'board.json']);
  });
});

describe('iso and serialize', () => {
  it('write Vienna time with milliseconds and the offset', () => {
    expect(M.iso(Date.UTC(2026, 11, 12, 20, 23, 18, 482))).toBe('2026-12-12T21:23:18.482+01:00');
    expect(M.iso(Date.UTC(2027, 6, 1, 10, 0, 0, 5))).toBe('2027-07-01T12:00:00.005+02:00');
    // the switch instants of 2027
    expect(M.iso(Date.UTC(2027, 2, 28, 0, 59, 59, 999))).toBe('2027-03-28T01:59:59.999+01:00');
    expect(M.iso(Date.UTC(2027, 2, 28, 1))).toBe('2027-03-28T03:00:00.000+02:00');
    expect(M.iso(Date.UTC(2027, 9, 31, 0, 59, 59, 999))).toBe('2027-10-31T02:59:59.999+02:00');
    expect(M.iso(Date.UTC(2027, 9, 31, 1))).toBe('2027-10-31T02:00:00.000+01:00');
    expect(M.iso(null)).toBe(null);
    expect(M.iso(undefined)).toBe(null);
  });

  it('serialize is the golden format', () => {
    expect(M.serialize({ a: [1, null], b: 'ä' })).toBe('{\n  "a": [\n    1,\n    null\n  ],\n  "b": "ä"\n}\n');
  });
});

describe('boardOutOf', () => {
  for (const s of scenarios) {
    it.skipIf(!runnable(s))(`equals boardOut on ${s.name}`, () => {
      const inputs = inputsOf(s);
      const eng = engineOf(inputs);
      const asOf = inputs.length ? inputs[inputs.length - 1].at : null;
      expect(M.serialize(M.boardOutOf(eng.incidents, asOf)) === M.serialize(M.boardOut(eng, asOf))).toBe(true);
      // the site's way: one engine per source, never merged
      const wl = engineOf(inputs.filter((p) => p.source === 'wl'));
      const oebb = engineOf(inputs.filter((p) => p.source === 'oebb'));
      expect(M.serialize(M.boardOutOf([...wl.incidents, ...oebb.incidents], asOf)) === M.serialize(M.boardOut(eng, asOf))).toBe(true);
    });
  }

  it('of two tracked sources mixed in time equals the board of one engine', () => {
    const wlIn = inputsOf(byName('phone-11'));
    const himIn = inputsOf(byName('him-catalog'));
    const mixed = [...wlIn, ...himIn].sort((a, b) => a.at - b.at || (a.source < b.source ? -1 : 1));
    const asOf = mixed[mixed.length - 1].at;
    const one = M.boardOut(engineOf(mixed), asOf);
    const two = M.boardOutOf([...engineOf(wlIn).incidents, ...engineOf(himIn).incidents], asOf);
    expect(two).toEqual(one);
    const ops = new Set(two.sections.flatMap((x: any) => [...x.rows, ...x.stations.flatMap((g: any) => [...g.lifts, ...g.escalators])].map((r: any) => r.operator)));
    expect([...ops].sort()).toEqual(['OEBB', 'WL']);
  });

  it('of no incidents is an empty board', () => {
    const b = M.boardOutOf([], null);
    expect(b.asOf).toBe(null);
    expect(b.sections.map((x: any) => [x.id, x.incidentCount, x.rows.length])).toEqual([['NOW', 0, 0], ['PLANNED', 0, 0], ['FACILITIES', 0, 0], ['LONG_RUNNING', 0, 0]]);
    expect(b.lineStatus).toEqual([]);
    expect(b.hiddenCount).toBe(0);
  });
});

describe('sourceStateOut', () => {
  for (const s of scenarios) {
    it.skipIf(!runnable(s))(`is the source entry of healthOut on ${s.name}`, () => {
      const eng = engineOf(inputsOf(s));
      const h = M.healthOut(eng);
      for (const src of ['wl', 'oebb'] as const) {
        const entry = h.sources.find((x: any) => x.source === src) ?? null;
        if (s.local) expect(JSON.stringify(M.sourceStateOut(eng, src)) === JSON.stringify(entry), src).toBe(true);
        else expect(M.sourceStateOut(eng, src)).toEqual(entry);
      }
    });
  }

  it('is null for a source the engine never saw', () => {
    expect(M.sourceStateOut(new Engine(), 'wl')).toBe(null);
  });
});

describe('stationsOf', () => {
  // every station of the synthetic HimSearch answers, from their location lists
  const synthetic = new Map<string, { name: string; lat: number; lon: number }>();
  const dir = path.join(ROOT, 'fixtures', 'synthetic', 'him');
  for (const f of fs.readdirSync(dir).filter((n) => n.endsWith('.json'))) {
    const j = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
    for (const l of j.svcResL?.[0]?.res?.common?.locL ?? []) synthetic.set(l.extId, { name: l.name, lat: l.crd.y / 1e6, lon: l.crd.x / 1e6 });
  }

  const him = scenarios.filter((s) => !s.local && s.name.startsWith('him-'));
  it('has synthetic scenarios to look at', () => {
    expect(him.length).toBeGreaterThanOrEqual(5);
    expect(synthetic.size).toBeGreaterThanOrEqual(5);
  });

  for (const s of him) {
    it(`gives names and coordinates from the synthetic files on ${s.name}`, () => {
      const got = M.stationsOf([engineOf(inputsOf(s))]);
      expect(Object.keys(got).length).toBeGreaterThan(0);
      for (const [id, st] of Object.entries(got)) expect(st, id).toEqual(synthetic.get(id));
      expect(Object.keys(got)).toEqual(Object.keys(got).sort());
    });
  }

  it('reads every station of the catalog, and nothing from Wiener Linien', () => {
    const cat = engineOf(inputsOf(byName('him-catalog')));
    const wl = engineOf(inputsOf(byName('phone-11')));
    expect(M.stationsOf([wl])).toEqual({});
    expect(M.stationsOf([wl, cat])).toEqual(Object.fromEntries([...synthetic].sort(([a], [b]) => (a < b ? -1 : 1))));
  });
});
