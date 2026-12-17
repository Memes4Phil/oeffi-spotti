// The site's entry (website.md 9.5): the page styles, the radar (with the development switches of dev.ts, which
// are empty in production), the app with its five views, and the service worker in production builds only.
import './styles/tokens.css';
import './styles/base.css';
import { createRadar } from './data/radar';
import { devRadarOptions } from './data/dev';
import { registerServiceWorker } from './pwa';
import { startApp } from './ui/app';
import { loadStopLabels } from './ui/stopLabels';
import { detailView } from './views/detail';
import { feedView } from './views/feed';
import { moreView } from './views/more';
import { nowView } from './views/now';
import { reportView } from './views/report';

const root = document.getElementById('app');
if (root) {
  const radar = createRadar(devRadarOptions(location));
  startApp({
    radar,
    root,
    win: window,
    stopLabels: loadStopLabels,
    views: { now: nowView, feed: feedView, incident: detailView, report: reportView, more: moreView },
  });
  radar.start();
}

if (import.meta.env.PROD) void registerServiceWorker(navigator, import.meta.env.BASE_URL);
