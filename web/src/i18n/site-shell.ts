// Site-only words of the shell (website.md 5.2): the report tab, landmarks and the error fallback. The banners and
// freshness words are the UI kit's (kit.ts); the other tab names are the app's nav_* strings.
import { defineStrings } from './strings';

export const shellWords = defineStrings({
  de: {
    'nav.report': 'Melden',
    'nav.label': 'Hauptnavigation',
    'top.details': 'Quellen und Einstellungen zeigen',
    'live.source': '{1}: {2}.',
    'error.title': 'Diese Seite konnte nicht angezeigt werden.',
    'error.hint': 'Bitte die Seite neu laden.',
  },
  en: {
    'nav.report': 'Report',
    'nav.label': 'Main navigation',
    'top.details': 'show sources and settings',
    'live.source': '{1}: {2}.',
    'error.title': 'This page could not be shown.',
    'error.hint': 'Please reload the page.',
  },
});
