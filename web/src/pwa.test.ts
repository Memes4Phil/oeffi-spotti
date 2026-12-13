// Installability and offline start (website.md 5.13, 6.1 row D): the registration, the service worker's routing
// table and precache list, the manifest and the page shell in index.html.
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { registerServiceWorker } from './pwa';
// The worker is a plain module in public/; it only installs its handlers inside a service worker.
import { assetsOf, swRoute } from '../public/sw.js';

const WEB = fileURLToPath(new URL('..', import.meta.url));
const read = (rel: string): string => readFileSync(`${WEB}${rel}`, 'utf8');
const SCOPE = 'http://localhost:4173/oeffi-spotti/';

describe('registerServiceWorker', () => {
  it('registers the module worker for the site path, never cached by HTTP', async () => {
    const register = vi.fn(() => Promise.resolve({}));
    await registerServiceWorker({ serviceWorker: { register } } as unknown as Navigator, '/oeffi-spotti/');
    expect(register).toHaveBeenCalledWith('/oeffi-spotti/sw.js', { scope: '/oeffi-spotti/', type: 'module', updateViaCache: 'none' });
  });

  it('does nothing without workers, and never throws', async () => {
    await expect(registerServiceWorker({} as Navigator, '/oeffi-spotti/')).resolves.toBeUndefined();
    const register = vi.fn(() => Promise.reject(new TypeError('module workers unsupported')));
    await expect(registerServiceWorker({ serviceWorker: { register } } as unknown as Navigator, '/oeffi-spotti/')).resolves.toBeUndefined();
  });
});

describe('swRoute', () => {
  const cases: [string, string, ReturnType<typeof swRoute>][] = [
    // Page loads of the site: network first, the cached page offline.
    [SCOPE, 'navigate', 'network-first'],
    [`${SCOPE}?snapshot=dev`, 'navigate', 'network-first'],
    [`${SCOPE}index.html`, 'navigate', 'network-first'],
    // Hashed assets: cache first.
    [`${SCOPE}assets/index-B4x9Qz1a.js`, 'cors', 'cache-first'],
    [`${SCOPE}assets/index-Dk2LwP0e.css`, 'no-cors', 'cache-first'],
    // Everything else of the site goes to the network (and the browser's HTTP cache).
    [`${SCOPE}manifest.webmanifest`, 'same-origin', 'pass'],
    [`${SCOPE}icons/icon-192.png`, 'no-cors', 'pass'],
    [`${SCOPE}sw.js`, 'same-origin', 'pass'],
    [`${SCOPE}dev-data/window.json`, 'cors', 'pass'],
    // Other sites on the same origin, and every other host, are never touched.
    ['http://localhost:4173/other-site/', 'navigate', 'pass'],
    ['http://localhost:4173/other-site/assets/x.js', 'cors', 'pass'],
    ['http://localhost:4173/oeffi-spotti-old/', 'navigate', 'pass'],
    ['https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/data/wl/window.json', 'cors', 'pass'],
    ['https://fahrplan.oebb.at/gate', 'cors', 'pass'],
    ['https://fahrplan.oebb.at/', 'navigate', 'pass'],
    ['not a url', 'navigate', 'pass'],
  ];
  it.each(cases)('%s (%s) → %s', (url, mode, expected) => {
    expect(swRoute(url, mode, SCOPE)).toBe(expected);
  });
});

describe('the worker', () => {
  it('precaches the hashed files a page names, and nothing else', () => {
    const html = [
      '<script type="module" crossorigin src="/oeffi-spotti/assets/index-B4x9Qz1a.js"></script>',
      '<link rel="stylesheet" crossorigin href="/oeffi-spotti/assets/index-Dk2LwP0e.css">',
      '<link rel="manifest" href="/oeffi-spotti/manifest.webmanifest" />',
      '<link rel="icon" href="/oeffi-spotti/icons/icon-192.png" />',
      '<a href="https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/data/wl/window.json">x</a>',
    ].join('\n');
    expect(assetsOf(html, SCOPE)).toEqual([`${SCOPE}assets/index-B4x9Qz1a.js`, `${SCOPE}assets/index-Dk2LwP0e.css`]);
  });

  it('touches only its own caches, and about 60 lines of logic', () => {
    const src = read('public/sw.js');
    expect(src).toContain("key.startsWith('oeffiSpotti-')");
    expect(src).not.toMatch(/caches\.delete\((?!key|old)/);
    expect(src.split('\n').filter((l) => l.trim() && !l.trim().startsWith('//')).length).toBeLessThan(100);
  });
});

describe('the worker inside a fake service worker scope', () => {
  // Just enough of a worker global: event listeners, the registration's scope, clients, the Cache API and fetch.
  type Res = { ok: boolean; type: string; status: number; headers: Headers; body: string; clone(): Res; text(): Promise<string> };
  const res = (body: string, contentType: string, ok = true): Res => ({
    ok, type: 'basic', status: ok ? 200 : 404, headers: new Headers({ 'content-type': contentType }), body,
    clone() { return res(body, contentType, ok); },
    text() { return Promise.resolve(body); },
  });
  const keyOf = (k: string | { url: string }): string => (typeof k === 'string' ? k : k.url);
  const PAGE = '<script type="module" crossorigin src="/oeffi-spotti/assets/index-B4x9Qz1a.js"></script>\n<link rel="stylesheet" href="/oeffi-spotti/assets/index-Dk2LwP0e.css">';

  async function boot(network: (url: string) => Promise<Res>, existing: string[] = []) {
    const store = new Map<string, Map<string, Res>>();
    for (const name of existing) store.set(name, new Map());
    const open = (name: string) => {
      const m = store.get(name) ?? store.set(name, new Map()).get(name)!;
      return {
        put: async (k: string | { url: string }, r: Res) => { m.set(keyOf(k), r); },
        match: async (k: string | { url: string }) => m.get(keyOf(k)),
        keys: async () => [...m.keys()].map((url) => ({ url })),
        delete: async (k: string | { url: string }) => m.delete(keyOf(k)),
        addAll: async (urls: string[]) => { for (const u of urls) m.set(u, await network(u)); },
      };
    };
    const caches = {
      open: async (name: string) => open(name),
      keys: async () => [...store.keys()],
      delete: async (name: string) => store.delete(name),
      match: async (k: string, o: { cacheName: string }) => store.get(o.cacheName)?.get(k),
    };
    const listeners = new Map<string, (e: unknown) => void>();
    class ServiceWorkerGlobalScope {}
    const self = Object.assign(new ServiceWorkerGlobalScope(), {
      registration: { scope: SCOPE },
      clients: { claim: vi.fn(() => Promise.resolve()) },
      skipWaiting: vi.fn(() => Promise.resolve()),
      addEventListener: (type: string, fn: (e: unknown) => void) => listeners.set(type, fn),
    });
    const fetchFn = vi.fn((req: string | { url: string }) => network(keyOf(req)));
    vi.stubGlobal('ServiceWorkerGlobalScope', ServiceWorkerGlobalScope);
    vi.stubGlobal('self', self);
    vi.stubGlobal('caches', caches);
    vi.stubGlobal('fetch', fetchFn);
    vi.resetModules();
    await import('../public/sw.js');
    // The answer comes back wrapped, so that awaiting fire() never waits for the response itself.
    const fire = async (type: string, extra: Record<string, unknown> = {}): Promise<{ answer: Promise<Res> } | null> => {
      let waited: Promise<unknown> | null = null;
      let answer: Promise<Res> | null = null;
      listeners.get(type)!({ ...extra, waitUntil: (p: Promise<unknown>) => { waited = p; }, respondWith: (p: Promise<Res>) => { answer = p; } });
      if (waited) await waited;
      return answer ? { answer } : null;
    };
    const respond = async (url: string, mode: string): Promise<Res> => (await fire('fetch', { request: { url, mode, method: 'GET' } }))!.answer;
    const request = (url: string, mode: string) => ({ request: { url, mode, method: 'GET' } });
    return { store, self, fetchFn, fire, request, respond };
  }

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  const online = (url: string): Promise<Res> =>
    Promise.resolve(url.startsWith(`${SCOPE}assets/`) ? res(`asset ${url}`, 'text/javascript') : res(PAGE, 'text/html; charset=utf-8'));

  it('install keeps the page and its hashed files, so that the first visit can start offline', async () => {
    const w = await boot(online);
    await w.fire('install');
    expect([...w.store.get('oeffiSpotti-page-v1')!.keys()]).toEqual([SCOPE]);
    expect([...w.store.get('oeffiSpotti-assets-v1')!.keys()]).toEqual([`${SCOPE}assets/index-B4x9Qz1a.js`, `${SCOPE}assets/index-Dk2LwP0e.css`]);
    expect(w.self.skipWaiting).toHaveBeenCalled();
  });

  it('activate deletes only its own old caches', async () => {
    const w = await boot(online, ['oeffiSpotti-page-v0', 'oeffiSpotti-assets-v1', 'anotherSite-v3', 'workbox-precache']);
    await w.fire('activate');
    expect([...w.store.keys()].sort()).toEqual(['anotherSite-v3', 'oeffiSpotti-assets-v1', 'workbox-precache']);
    expect(w.self.clients.claim).toHaveBeenCalled();
  });

  it('a page load: the network first and kept; offline the kept page; slow (a tunnel) the kept page after 4 s', async () => {
    let mode: 'up' | 'down' | 'slow' = 'up';
    const w = await boot((url) => (mode === 'down' ? Promise.reject(new TypeError('offline')) : mode === 'slow' ? new Promise(() => {}) : online(url)));
    const live = await w.respond(`${SCOPE}?snapshot=dev`, 'navigate');
    expect(live.body).toBe(PAGE);
    expect(w.store.get('oeffiSpotti-page-v1')!.get(SCOPE)!.body).toBe(PAGE);
    mode = 'down';
    expect((await w.respond(SCOPE, 'navigate')).body).toBe(PAGE);
    vi.useFakeTimers();
    mode = 'slow';
    const pending = (await w.fire('fetch', w.request(SCOPE, 'navigate')))!.answer;
    let done = false;
    void pending.then(() => { done = true; });
    await vi.advanceTimersByTimeAsync(3999);
    expect(done).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect((await pending).body).toBe(PAGE);
  });

  it('a page that is no page (a 404, a file opened directly) is never kept as the page', async () => {
    const w = await boot((url) => Promise.resolve(url.endsWith('missing') ? res('Not found', 'text/html', false) : res('{}', 'application/json')));
    expect((await w.respond(`${SCOPE}missing`, 'navigate')).status).toBe(404);
    await w.respond(`${SCOPE}manifest.webmanifest`, 'navigate');
    expect(w.store.get('oeffiSpotti-page-v1')?.size ?? 0).toBe(0);
  });

  it('hashed files: from the cache when kept, else from the network and kept', async () => {
    const w = await boot(online);
    const url = `${SCOPE}assets/index-B4x9Qz1a.js`;
    expect((await w.respond(url, 'cors')).body).toBe(`asset ${url}`);
    expect(w.fetchFn).toHaveBeenCalledTimes(1);
    expect((await w.respond(url, 'cors')).body).toBe(`asset ${url}`);
    expect(w.fetchFn).toHaveBeenCalledTimes(1);
  });

  it('the snapshot, ÖBB, other files and other methods pass untouched', async () => {
    const w = await boot(online);
    for (const [url, mode] of [
      ['https://raw.githubusercontent.com/Memes4Phil/oeffi-spotti/data/wl/window.json', 'cors'],
      ['https://fahrplan.oebb.at/gate', 'cors'],
      [`${SCOPE}icons/icon-192.png`, 'no-cors'],
    ]) expect(await w.fire('fetch', w.request(url!, mode!))).toBeNull();
    expect(await w.fire('fetch', { request: { url: SCOPE, mode: 'navigate', method: 'POST' } })).toBeNull();
    expect(w.fetchFn).not.toHaveBeenCalled();
  });
});

describe('manifest and page', () => {
  it('the manifest: id, start and scope under /oeffi-spotti/, standalone, dark colours, three icons', () => {
    const m = JSON.parse(read('public/manifest.webmanifest')) as Record<string, unknown>;
    expect([m.id, m.start_url, m.scope]).toEqual(['/oeffi-spotti/', '/oeffi-spotti/', '/oeffi-spotti/']);
    expect(m.display).toBe('standalone');
    expect(m.lang).toBe('de');
    expect([m.background_color, m.theme_color]).toEqual(['#0b0f14', '#0b0f14']);
    const icons = m.icons as { src: string; sizes: string; purpose: string }[];
    expect(icons.map((i) => [i.src, i.sizes, i.purpose])).toEqual([
      ['icons/icon-192.png', '192x192', 'any'],
      ['icons/icon-512.png', '512x512', 'any'],
      ['icons/maskable-512.png', '512x512', 'maskable'],
    ]);
    for (const i of icons) expect(existsSync(`${WEB}public/${i.src}`)).toBe(true);
  });

  it('index.html: charset, viewport, both theme colours, manifest, the app root, noscript, the module', () => {
    const html = read('index.html');
    expect(html).toContain('<meta charset="UTF-8" />');
    expect(html).toContain('name="viewport"');
    expect(html).toContain('<meta name="theme-color" content="#0b0f14" media="(prefers-color-scheme: dark)" />');
    expect(html).toContain('<meta name="theme-color" content="#f3f5f8" media="(prefers-color-scheme: light)" />');
    expect(html).toContain('<link rel="manifest" href="%BASE_URL%manifest.webmanifest" />');
    expect(html).toContain('<div id="app"></div>');
    expect(html).toMatch(/<noscript>[^<]+<\/noscript>/);
    expect(html).toContain('<script type="module" src="/src/main.ts"></script>');
    // The CSP allows no inline script or style: the page has none.
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/);
    expect(html).not.toMatch(/\sstyle=|<style/);
  });
});
