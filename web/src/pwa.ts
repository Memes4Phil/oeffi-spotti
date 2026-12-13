// Installability and offline start (website.md 5.13): registers the module service worker public/sw.js for the
// site's own path. Called only in production builds (main.ts); the dev server never gets a worker.
//
// Kill switch, should a worker ever keep a broken page alive: replace public/sw.js by a worker that removes itself
// and deploy it. Browsers check the worker script on every navigation (updateViaCache 'none'), so the next visit
// installs it, it unregisters, and the page after that comes straight from the network:
//
//   self.addEventListener('install', () => self.skipWaiting());
//   self.addEventListener('activate', (event) => event.waitUntil((async () => {
//     for (const key of await caches.keys()) if (key.startsWith('oeffiSpotti-')) await caches.delete(key);
//     await self.registration.unregister();
//     for (const client of await self.clients.matchAll({ type: 'window' })) client.navigate(client.url);
//   })()));

/** Registers `<base>sw.js` with the scope `<base>`; does nothing where workers are missing, and never throws. */
export async function registerServiceWorker(nav: Navigator, base: string): Promise<void> {
  const sw = (nav as Partial<Navigator>).serviceWorker;
  if (!sw || typeof sw.register !== 'function') return;
  try {
    await sw.register(`${base}sw.js`, { scope: base, type: 'module', updateViaCache: 'none' });
  } catch {
    // No worker (private mode, an old browser without module workers): the site works the same, only not offline.
  }
}
