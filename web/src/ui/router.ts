// Hash routes (website.md 5.1): GitHub Pages has no fallback for other paths, so every page lives behind "#".
// The route names and their hashes are the contract's parseHash and hrefOf; this file only connects them to a window.
import { hrefOf, parseHash, type Route } from '../contract';

/** The route the window's hash names; anything unknown is the start page. */
export function currentRoute(win: Window): Route {
  return parseHash(win.location.hash);
}

/** Calls [listener] with the new route whenever the hash changes; returns the unsubscribe function. */
export function onRoute(win: Window, listener: (r: Route) => void): () => void {
  const handler = (): void => listener(currentRoute(win));
  win.addEventListener('hashchange', handler);
  return () => win.removeEventListener('hashchange', handler);
}

/** Goes to [r] through the hash, so that the browser's back button works; nothing happens when it is already there. */
export function go(win: Window, r: Route): void {
  const href = hrefOf(r);
  if (win.location.hash !== href) win.location.hash = href;
}
