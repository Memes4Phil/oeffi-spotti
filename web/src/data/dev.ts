// Development switches (website.md 6.2 and 9.4), read from the page's query, only in the dev server:
//   ?snapshot=dev        the window written by `npm run dev-data` (/oeffi-spotti/dev-data/window.json)
//   ?snapshot=<url>      any other window
//   ?oebb=synthetic      the default in dev: HimSearch answers from fixtures/synthetic/him, never the network
//   ?oebb=live | off
// Production builds get {} and bundle none of this: the synthetic answers are loaded by a dynamic import inside
// a branch that only exists when import.meta.env.DEV is true.
import type { RadarOptions } from '../contract';
import { OEBB_CONFIG_URL, OEBB_GATE_URL, RECORDED_CONFIG } from './hafas';

export const DEV_WINDOW_URL = '/oeffi-spotti/dev-data/window.json';

/** The order in which the synthetic answers follow each other, one per HimSearch call, then again from the start. */
export const SYNTHETIC_CYCLE: readonly string[] = ['base', 'base', 'adhoc', 'adhoc', 'adhoc', 'planned', 'planned', 'base'];

const urlOf = (input: RequestInfo | URL): string =>
  typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;

/**
 * A fetch that answers the two ÖBB URLs from synthetic files and passes everything else to `real`.
 * `load` returns the synthetic HimSearch bodies by name.
 */
export function syntheticFetch(real: typeof fetch, load: () => Promise<Record<string, string>>): typeof fetch {
  let bodies: Promise<Record<string, string>> | null = null;
  let n = 0;
  return async (input, init) => {
    const url = urlOf(input);
    if (url === OEBB_CONFIG_URL) {
      const c = RECORDED_CONFIG;
      const js = `var HCI={hciVersion:"${c.hciVersion}",hciExt:"${c.hciExt}",hciAuth:{type:"AID",aid:"${c.aid}"}};`;
      return new Response(js, { status: 200, headers: { 'Content-Type': 'application/javascript' } });
    }
    if (url === OEBB_GATE_URL) {
      bodies ??= load();
      const all = await bodies;
      const name = SYNTHETIC_CYCLE[n++ % SYNTHETIC_CYCLE.length];
      const body = all[name] ?? all.base;
      if (body == null) return new Response('', { status: 500 });
      return new Response(body, { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    return real(input, init);
  };
}

/** The synthetic HimSearch answers of fixtures/synthetic/him, by file name without ".json". */
async function loadSynthetic(): Promise<Record<string, string>> {
  const mods = import.meta.glob('../../../fixtures/synthetic/him/*.json', { query: '?raw', import: 'default' });
  const out: Record<string, string> = {};
  for (const [path, get] of Object.entries(mods)) {
    const name = path.slice(path.lastIndexOf('/') + 1).replace(/\.json$/, '');
    out[name] = String(await get());
  }
  return out;
}

export function devRadarOptions(loc: Location): RadarOptions {
  if (import.meta.env.DEV) {
    const q = new URLSearchParams(loc.search);
    const out: RadarOptions = {};
    const snap = q.get('snapshot');
    if (snap === 'dev') out.snapshotUrl = DEV_WINDOW_URL;
    else if (snap) out.snapshotUrl = snap;
    const oebb = q.get('oebb');
    out.oebb = oebb === 'live' || oebb === 'off' ? oebb : 'synthetic';
    if (out.oebb === 'synthetic') out.fetch = syntheticFetch((i, init) => globalThis.fetch(i, init), loadSynthetic);
    return out;
  }
  return {};
}
