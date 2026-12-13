// The site's service worker (website.md 5.13), a module worker with the scope /oeffi-spotti/:
// - same-origin page loads: network first, the last good page as the offline fallback;
// - /oeffi-spotti/assets/*: cache first (the names carry a content hash);
// - everything else, and every other host (the snapshot, ÖBB), passes through untouched.
// The origin is shared by other sites of the same account, so only caches named "oeffiSpotti-…" are ever touched.
// Kill switch: see src/pwa.ts.

const PAGE_CACHE = 'oeffiSpotti-page-v1';
const ASSET_CACHE = 'oeffiSpotti-assets-v1';
const OURS = [PAGE_CACHE, ASSET_CACHE];
const MAX_ASSETS = 40;
const SLOW_MS = 4000;

/** How a request is served: 'network-first' (pages), 'cache-first' (hashed assets) or 'pass' (untouched). */
export function swRoute(url, mode, scope) {
  let u;
  let s;
  try {
    u = new URL(url);
    s = new URL(scope);
  } catch {
    return 'pass';
  }
  if (u.origin !== s.origin || !u.pathname.startsWith(s.pathname)) return 'pass';
  if (mode === 'navigate') return 'network-first';
  if (u.pathname.startsWith(`${s.pathname}assets/`)) return 'cache-first';
  return 'pass';
}

/** The hashed files a page names, so that the first visit can already start offline. */
export function assetsOf(html, scope) {
  const path = new URL(scope).pathname;
  const out = new Set();
  for (const m of html.matchAll(/(?:src|href)="([^"]+)"/g)) {
    const u = new URL(m[1], scope);
    if (u.origin === new URL(scope).origin && u.pathname.startsWith(`${path}assets/`)) out.add(u.href);
  }
  return [...out];
}

const isPage = (res) => res.ok && res.type === 'basic' && (res.headers.get('content-type') || '').includes('text/html');

async function precache(scope) {
  const res = await fetch(scope, { cache: 'no-cache' });
  if (!isPage(res)) return;
  const html = await res.clone().text();
  await (await caches.open(PAGE_CACHE)).put(scope, res);
  await (await caches.open(ASSET_CACHE)).addAll(assetsOf(html, scope));
}

/** The network's page, kept for later; after SLOW_MS without an answer (a tunnel) the kept page, if there is one. */
async function networkFirst(request, scope) {
  const network = fetch(request).then(async (res) => {
    if (isPage(res)) await (await caches.open(PAGE_CACHE)).put(scope, res.clone());
    return res;
  });
  network.catch(() => {});
  try {
    return await Promise.race([network, new Promise((_, slow) => setTimeout(() => slow(new Error('slow')), SLOW_MS))]);
  } catch {
    const cached = await caches.match(scope, { cacheName: PAGE_CACHE });
    return cached ?? network;
  }
}

async function cacheFirst(request) {
  const cache = await caches.open(ASSET_CACHE);
  const hit = await cache.match(request);
  if (hit) return hit;
  const res = await fetch(request);
  if (res.ok && res.type === 'basic') {
    await cache.put(request, res.clone());
    const keys = await cache.keys();
    for (const old of keys.slice(0, Math.max(0, keys.length - MAX_ASSETS))) await cache.delete(old);
  }
  return res;
}

const sw = typeof ServiceWorkerGlobalScope !== 'undefined' && self instanceof ServiceWorkerGlobalScope ? self : null;
if (sw) {
  const scope = sw.registration.scope;
  sw.addEventListener('install', (event) => {
    event.waitUntil(precache(scope).catch(() => {}).then(() => sw.skipWaiting()));
  });
  sw.addEventListener('activate', (event) => {
    event.waitUntil((async () => {
      for (const key of await caches.keys()) if (key.startsWith('oeffiSpotti-') && !OURS.includes(key)) await caches.delete(key);
      await sw.clients.claim();
    })());
  });
  sw.addEventListener('fetch', (event) => {
    const req = event.request;
    if (req.method !== 'GET') return;
    const how = swRoute(req.url, req.mode, scope);
    if (how === 'network-first') event.respondWith(networkFirst(req, scope));
    else if (how === 'cache-first') event.respondWith(cacheFirst(req));
  });
}
