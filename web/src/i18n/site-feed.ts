// Site-only words of the feed (website.md 5.4). Everything the app already says comes from strings.ts.
import { defineStrings } from './strings';

export const feedWords = defineStrings({
  de: {
    'baseline.wl': 'Beginn der Wiener-Linien-Aufzeichnung',
    'baseline.wl.one': 'Beginn der Wiener-Linien-Aufzeichnung: {1} Meldung',
    'baseline.wl.other': 'Beginn der Wiener-Linien-Aufzeichnung: {1} Meldungen',
    'visit': 'seit deinem letzten Besuch ({1})',
    'older': 'Ältere Einträge: Verlauf des data-Zweigs',
    'filters': 'Filter',
  },
  en: {
    'baseline.wl': 'Start of the Wiener Linien record',
    'baseline.wl.one': 'Start of the Wiener Linien record: {1} entry',
    'baseline.wl.other': 'Start of the Wiener Linien record: {1} entries',
    'visit': 'since your last visit ({1})',
    'older': 'Older entries: history of the data branch',
    'filters': 'Filter',
  },
});
