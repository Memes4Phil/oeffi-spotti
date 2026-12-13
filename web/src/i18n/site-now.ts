// Site-only words of the start page, Aktuell (website.md 5.3). Everything the app already says comes from strings.ts.
import { defineStrings } from './strings';

export const nowWords = defineStrings({
  de: {
    'noCurrent.noAllClear': 'keine Entwarnung möglich',
    'allClear.times': 'Wiener Linien Stand {1} ({2}) · ÖBB {3}',
    'visit': 'Seit deinem letzten Besuch ({1}): {2}',
    'visit.new': '{1} neu',
    'visit.updated': '{1} geändert',
    'visit.ended': '{1} beendet',
    'lineFilter': 'Nur Linie {1}',
    'lineFilter.clear': 'alle zeigen',
    'lineChip': 'Linie {1}, {2}',
  },
  en: {
    'noCurrent.noAllClear': 'no all-clear possible',
    'allClear.times': 'Wiener Linien as of {1} ({2}) · ÖBB {3}',
    'visit': 'Since your last visit ({1}): {2}',
    'visit.new': '{1} new',
    'visit.updated': '{1} changed',
    'visit.ended': '{1} ended',
    'lineFilter': 'Only line {1}',
    'lineFilter.clear': 'show all',
    'lineChip': 'Line {1}, {2}',
  },
});
