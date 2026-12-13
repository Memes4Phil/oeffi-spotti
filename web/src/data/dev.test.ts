import { describe, expect, it } from 'vitest';
import { readHim } from '../../../tools/golden/engine.mjs';
import { DEV_WINDOW_URL, devRadarOptions, SYNTHETIC_CYCLE, syntheticFetch } from './dev';
import { extractHafasConfig, OEBB_CONFIG_URL, OEBB_GATE_URL, RECORDED_CONFIG } from './hafas';
import { fakeFetch } from './testFakes';

const loc = (search: string) => ({ search }) as Location;

describe('devRadarOptions (the test runner counts as dev)', () => {
  it('?snapshot=dev reads the dev window; ?snapshot=<url> any other', () => {
    expect(devRadarOptions(loc('?snapshot=dev')).snapshotUrl).toBe(DEV_WINDOW_URL);
    expect(DEV_WINDOW_URL).toBe('/oeffi-spotti/dev-data/window.json');
    expect(devRadarOptions(loc('?snapshot=http%3A%2F%2Flocalhost%3A5173%2Fw.json')).snapshotUrl).toBe('http://localhost:5173/w.json');
    expect(devRadarOptions(loc('')).snapshotUrl).toBeUndefined();
  });

  it('ÖBB is synthetic by default, with a fetch that answers ÖBB itself; live and off on request', () => {
    const d = devRadarOptions(loc(''));
    expect(d.oebb).toBe('synthetic');
    expect(typeof d.fetch).toBe('function');
    expect(devRadarOptions(loc('?oebb=live'))).toEqual({ oebb: 'live' });
    expect(devRadarOptions(loc('?oebb=off&snapshot=dev'))).toEqual({ oebb: 'off', snapshotUrl: DEV_WINDOW_URL });
    expect(devRadarOptions(loc('?oebb=nonsense')).oebb).toBe('synthetic');
  });
});

describe('syntheticFetch', () => {
  it('answers the config and HimSearch from the synthetic files and never passes an ÖBB request on', async () => {
    const real = fakeFetch(() => new Response('passed on', { status: 200 }));
    const files: Record<string, string> = {
      base: JSON.stringify({ err: 'OK', svcResL: [{ err: 'OK', res: { msgL: [{ hid: 'HIM_FREETEXT_9000001' }] } }] }),
      adhoc: JSON.stringify({ err: 'OK', svcResL: [{ err: 'OK', res: { msgL: [{ hid: 'HIM_FREETEXT_9000002' }] } }] }),
      planned: JSON.stringify({ err: 'OK', svcResL: [{ err: 'OK', res: { msgL: [] } }] }),
    };
    let loads = 0;
    const f = syntheticFetch(real, async () => { loads++; return files; });
    const cfg = await f(OEBB_CONFIG_URL);
    expect(extractHafasConfig(await cfg.text())).toEqual(RECORDED_CONFIG);
    const seen: string[] = [];
    for (let i = 0; i < SYNTHETIC_CYCLE.length + 1; i++) {
      const r = await f(OEBB_GATE_URL, { method: 'POST', body: '{}' });
      expect(r.status).toBe(200);
      seen.push(await r.text());
    }
    expect(seen.slice(0, SYNTHETIC_CYCLE.length)).toEqual(SYNTHETIC_CYCLE.map((n) => files[n]));
    expect(seen[SYNTHETIC_CYCLE.length]).toBe(files[SYNTHETIC_CYCLE[0]]);
    expect(loads).toBe(1);
    expect(real.calls).toEqual([]);
    const other = await f('http://localhost:5173/oeffi-spotti/dev-data/window.json');
    expect(await other.text()).toBe('passed on');
    expect(real.calls.length).toBe(1);
  });

  it('the dev options read the real synthetic files of fixtures/synthetic/him', async () => {
    const d = devRadarOptions(loc(''));
    const seen = new Set<string>();
    for (let i = 0; i < SYNTHETIC_CYCLE.length; i++) {
      const text = await (await d.fetch!(OEBB_GATE_URL, { method: 'POST' })).text();
      const r = readHim(text, 100);
      expect(r.outcome).toBe('OK');
      if (r.outcome === 'OK') for (const it of r.items) seen.add(it.rawId);
    }
    expect(seen.size).toBeGreaterThan(0);
    // synthetic message ids only (9 000 000 and up)
    for (const id of seen) expect(Number(id.replace(/\D+/g, ''))).toBeGreaterThanOrEqual(9_000_000);
  });
});
