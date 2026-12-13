// The channels of the report hub (website.md 5.6): every address is one of the list in the brief, as the design
// copies it. They are plain links: the hub copies the text and the link opens natively. Nothing is submitted, and
// the report text never goes into an address.
import type { IncidentJson, StationInfo } from '../contract';
import type { ReportDraft } from './compose';

export type ChannelId = 'wl-confirm' | 'wl-feedback' | 'wl-phone' | 'oebb-service' | 'oebb-phone' | 'oebb-compensation' | 'maps' | 'sagswien' | 'osm-note';
export interface Channel { id: ChannelId; group: 'WL' | 'OEBB' | 'CITY' | 'MAP'; href: string; kind: 'web' | 'tel' | 'app' }

export const WL_CONFIRM_URL = 'https://helpcenter.wienerlinien.at/s/stoerungsbestaetigung?language=de';
export const WL_FEEDBACK_URL = 'https://helpcenter.wienerlinien.at/s/lob?language=de';
export const WL_PHONE = 'tel:+4317909100';
export const OEBB_SERVICE_URL = 'https://www.oebb.at/de/reiseplanung-services/kundenservice';
/** 05-1717 */
export const OEBB_PHONE = 'tel:+4351717';
export const OEBB_COMPENSATION_URL = 'https://www.oebb.at/de/reiseplanung-services/nach-ihrer-reise/fahrgastrechte/zugverspaetungen';
export const SAGSWIEN_PACKAGE = 'at.gv.wien.sagswien.app.droid';
export const SAGSWIEN_STORE_URL = 'https://play.google.com/store/apps/details?id=at.gv.wien.sagswien.app.droid';
/** Opens the app on Android, else the store page Chrome falls back to. */
export const SAGSWIEN_INTENT =
  'intent://#Intent;package=at.gv.wien.sagswien.app.droid;S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Dat.gv.wien.sagswien.app.droid;end';

/** The phone numbers as they are shown. */
export const PHONE_TEXT: Readonly<Record<'wl-phone' | 'oebb-phone', string>> = { 'wl-phone': '+43 1 7909 100', 'oebb-phone': '05-1717' };

/** Google Maps search for a stop in Vienna. */
export function mapsUrl(stop: string): string {
  return `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(stop + ' Wien')}`;
}

/** A new OpenStreetMap note at a place, 5 decimals. */
export function osmNoteUrl(lat: number, lon: number): string {
  return `https://www.openstreetmap.org/note/new#map=18/${lat.toFixed(5)}/${lon.toFixed(5)}`;
}

/** Coordinates of the incident's ÖBB station: the one named in the draft, else the first in Vienna, else any. */
function placeOf(d: ReportDraft, incident: IncidentJson | null, stations: Readonly<Record<string, StationInfo>>): { lat: number; lon: number } | null {
  if (!incident) return null;
  const known = incident.stations
    .map((s) => ({ s, info: stations[s.extId] }))
    .filter((x) => x.info != null && typeof x.info.lat === 'number' && typeof x.info.lon === 'number'
      && Number.isFinite(x.info.lat) && Number.isFinite(x.info.lon));
  const stop = d.stop.trim();
  const best = known.find((x) => stop !== '' && x.info!.name === stop) ?? known.find((x) => x.s.inVienna) ?? known[0];
  return best ? { lat: best.info!.lat!, lon: best.info!.lon! } : null;
}

const isFacility = (d: ReportDraft, incident: IncidentJson | null): boolean =>
  d.kind === 'FACILITY' || incident?.kind === 'LIFT' || incident?.kind === 'ESCALATOR';

/**
 * The channels for a draft, in the order they are offered: the operator's (Wiener Linien, ÖBB, or both without
 * context), then the map ones, then the city's.
 * - Wiener Linien: the confirmation form first for a confirmation; for lifts and escalators the feedback form
 *   without the confirmation; otherwise feedback, confirmation, phone.
 * - ÖBB: customer service, phone 05-1717, passenger rights for delays.
 * - Google Maps when a stop name is known; an OpenStreetMap note when coordinates are known (ÖBB stations).
 * - Sag's Wien always: the app on Android, its store page elsewhere.
 */
export function channelsFor(
  d: ReportDraft, incident: IncidentJson | null, stations: Readonly<Record<string, StationInfo>>, platform: 'android' | 'other',
): Channel[] {
  const op = d.operator ?? incident?.operator ?? null;
  const out: Channel[] = [];
  if (op !== 'OEBB') {
    const confirm: Channel = { id: 'wl-confirm', group: 'WL', href: WL_CONFIRM_URL, kind: 'web' };
    const feedback: Channel = { id: 'wl-feedback', group: 'WL', href: WL_FEEDBACK_URL, kind: 'web' };
    const phone: Channel = { id: 'wl-phone', group: 'WL', href: WL_PHONE, kind: 'tel' };
    if (d.kind === 'CONFIRMATION') out.push(confirm, feedback, phone);
    else if (isFacility(d, incident)) out.push(feedback, phone);
    else out.push(feedback, confirm, phone);
  }
  if (op !== 'WL') {
    out.push(
      { id: 'oebb-service', group: 'OEBB', href: OEBB_SERVICE_URL, kind: 'web' },
      { id: 'oebb-phone', group: 'OEBB', href: OEBB_PHONE, kind: 'tel' },
      { id: 'oebb-compensation', group: 'OEBB', href: OEBB_COMPENSATION_URL, kind: 'web' },
    );
  }
  const stop = d.stop.trim();
  if (stop) out.push({ id: 'maps', group: 'MAP', href: mapsUrl(stop), kind: 'web' });
  const place = placeOf(d, incident, stations);
  if (place) out.push({ id: 'osm-note', group: 'MAP', href: osmNoteUrl(place.lat, place.lon), kind: 'web' });
  out.push(platform === 'android'
    ? { id: 'sagswien', group: 'CITY', href: SAGSWIEN_INTENT, kind: 'app' }
    : { id: 'sagswien', group: 'CITY', href: SAGSWIEN_STORE_URL, kind: 'web' });
  return out;
}
