// The incident detail (website.md 5.5), like the app's DetailScreen and the b5-detail screenshots: the vehicle
// that fits, identity, the original German text, facts, timeline, timing, sources, and the way to report it.
import '../styles/detail.css';
import { h, hrefOf, type Child, type IncidentJson, type Lang, type RadarState, type VNode, type View, type ViewContext } from '../contract';
import { artNode, vehicleFor } from '../art/index';
import { appPlural, appString } from '../i18n/strings';
import { kit } from '../i18n/kit';
import { detailWords } from '../i18n/site-detail';
import { icon, lineBadges, sectionHeader, severityMark, tag, timeEl } from '../ui/atoms';
import * as labels from '../ui/labels';
import { stopLabelsOf, type StopLabels } from '../ui/stopLabels';
import { moment, parseIso } from '../ui/time';
import { deviceReason, deviceWindow, originalText, deviceLocation, sources, timeline, timing } from '../ui/detailModel';
import { DRAFT_KEY, draftFrom, storedDraft } from '../report/compose';

/** One row of a key-value panel. */
export interface KvRow { label: string; value: Child; note?: string | null; lang?: 'de'; mono?: boolean; key?: string }

/** A panel of label/value rows (dl); a note sits under its row. */
export function kvList(rows: readonly KvRow[], cls = ''): VNode {
  return h('dl', { class: `kv${cls ? ` ${cls}` : ''}` }, rows.map((r, i) =>
    h('div', { key: r.key ?? `kv${i}`, class: 'kv__row' },
      h('dt', { class: 'kv__label' }, r.label),
      h('dd', { class: `kv__value${r.mono ? ' mono' : ''}`, lang: r.lang }, r.value ?? '–'),
      r.note ? h('dd', { class: 'kv__note' }, r.note) : null)));
}

/** A surface panel, as the app's Panel. */
export function panel(o: { key?: string; cls?: string; label?: string }, ...children: Child[]): VNode {
  return h('section', { key: o.key, class: `panel${o.cls ? ` ${o.cls}` : ''}` },
    o.label ? h('h2', { class: 'panel__label' }, o.label) : null,
    children);
}

/** The back arrow: the browser's back when there is somewhere to go, else the start page. */
function backLink(lang: Lang): VNode {
  return h('a', {
    key: 'back',
    class: 'page-bar__back',
    href: hrefOf({ name: 'now' }),
    'aria-label': appString(lang, 'action_back'),
    onclick: (ev: Event) => {
      const hist = typeof history !== 'undefined' ? history : null;
      if (hist && hist.length > 1) {
        ev.preventDefault();
        hist.back();
      }
    },
  }, icon('back'));
}

function bar(lang: Lang): VNode {
  return h('div', { key: 'bar', class: 'page-bar' }, backLink(lang), h('span', { class: 'page-bar__title' }, appString(lang, 'detail_title')));
}

/** The key of an incident id: ids are "<key>@<stamp of first sight>"; the stamp has no "@", a source's raw id may. */
export function keyOfId(id: string): string {
  const at = id.lastIndexOf('@');
  return at > 0 ? id.slice(0, at) : id;
}

/** The incident a link names; after a rebase of the window the newest incident with the same key. */
export function lookup(state: RadarState, id: string | null): { incident: IncidentJson | null; rekeyed: boolean } {
  if (!id) return { incident: null, rekeyed: false };
  const direct = state.incident(id);
  if (direct) return { incident: direct, rekeyed: false };
  const byKey = state.incidentByKey(keyOfId(id));
  return { incident: byKey, rekeyed: byKey != null };
}

function notFound(ctx: ViewContext): VNode {
  const lang = ctx.lang;
  return h('div', { class: 'page-e detail detail--gone' },
    bar(lang),
    h('h1', { key: 'h1', class: 'detail__title', tabindex: '-1' }, detailWords(lang, 'lookup.gone')),
    h('p', { key: 'text', class: 'detail__notice' }, detailWords(lang, 'lookup.goneText')),
    h('div', { key: 'actions', class: 'actions' },
      h('a', { class: 'btn', href: hrefOf({ name: 'feed', filter: null }) }, icon('feed'), detailWords(lang, 'lookup.toFeed'))));
}

function head(i: IncidentJson, lang: Lang): VNode {
  const resolved = i.status === 'RESOLVED';
  return h('div', { key: 'head', class: 'detail__head' },
    lineBadges(i.lines, i.operator, lang),
    h('h1', { class: 'detail__title', lang: 'de', tabindex: '-1' }, i.title),
    h('div', { class: 'detail__chips' },
      h('span', { class: `detail__sev detail__sev--${i.severity.toLowerCase()}` },
        severityMark(i.severity, lang), h('span', { 'aria-hidden': 'true' }, labels.severity(i.severity, lang))),
      tag(labels.status(i.status, lang), resolved ? 'fresh' : 'muted'),
      tag(labels.category(i.category, lang)),
      i.scope === 'TOUCHES' ? tag(appString(lang, 'board_tag_touches'), 'accent2') : null),
    h('p', { class: 'detail__effect' }, `${labels.effectRule(i.effectRule, i.effect, lang)} · ${labels.operator(i.operator, lang)}`));
}

/** The source's own words, in German, as text only. */
function original(i: IncidentJson, lang: Lang): VNode {
  const ot = originalText(i);
  const device = i.kind === 'LIFT' || i.kind === 'ESCALATOR';
  const lines: Child[] = device
    ? [ot.title ? h('p', { class: 'quote__title' }, ot.title) : null,
      (deviceLocation(i) ?? ot.body) ? h('p', { class: 'quote__body' }, deviceLocation(i) ?? ot.body) : null]
    : [ot.title && (ot.title !== i.title || !ot.body) ? h('p', { class: 'quote__title' }, ot.title) : null,
      ot.body ? h('p', { class: 'quote__body' }, ot.body) : null];
  return panel({ key: 'text', cls: 'detail__text', label: appString(lang, 'detail_text') },
    h('div', { class: 'quote', lang: 'de' }, lines),
    h('p', { class: 'panel__note' }, detailWords(lang, 'text.note')));
}

function facts(i: IncidentJson, state: RadarState, now: number, lang: Lang, stopLabels: StopLabels): VNode {
  const rows: KvRow[] = [];
  if (i.end) {
    const confirmed = parseIso(i.end.confirmedAt);
    rows.push({ key: 'ended', label: appString(lang, 'detail_ended'), value: [confirmed != null ? moment(confirmed, now, lang) : null, labels.evidence(i.end.evidence, lang)].filter(Boolean).join(' · ') });
    const stated = parseIso(i.end.statedEnd);
    if (stated != null) rows.push({ key: 'stated', label: appString(lang, 'detail_stated_end'), value: moment(stated, now, lang) });
  }
  rows.push({ key: 'end', label: appString(lang, 'detail_expected_end'), value: labels.expectedEndOrUnknown(i.expectedEnd, i.displayUntil, now, lang) });
  if (i.cause !== 'UNKNOWN_CAUSE') rows.push({ key: 'cause', label: appString(lang, 'detail_cause'), value: labels.cause(i.cause, lang) });
  if (i.stops.length) {
    const names = stopLabels.all(i.stops);
    rows.push(names.length
      ? { key: 'stops', label: appString(lang, 'detail_affected'), value: names.join('\n'), lang: 'de' }
      : { key: 'stops', label: appString(lang, 'detail_affected'), value: appPlural(lang, 'board_stops', i.stops.length), note: detailWords(lang, 'facts.stopIds', i.stops.join(', ')) });
  }
  if (i.stations.length) {
    const names = i.stations.map((s) => (state.stations[s.extId]?.name ?? s.extId) + (s.inVienna ? '' : ' *'));
    rows.push({
      key: 'stations', label: appString(lang, 'detail_stations'), value: names.join('\n'), lang: 'de',
      note: i.stations.some((s) => !s.inVienna) ? appString(lang, 'detail_stations_note') : null,
    });
  }
  if (i.kind === 'LIFT' || i.kind === 'ESCALATOR') {
    const reason = deviceReason(i);
    if (reason) rows.push({ key: 'reason', label: detailWords(lang, 'facts.reason'), value: reason, lang: 'de' });
    const w = deviceWindow(i);
    if (w) {
      const value = w.from && w.to ? `${w.from} – ${w.to}` : w.from ? detailWords(lang, 'facts.windowFrom', w.from) : detailWords(lang, 'facts.windowTo', w.to ?? '');
      rows.push({ key: 'window', label: detailWords(lang, 'facts.window'), value });
    }
  }
  return panel({ key: 'facts', cls: 'detail__facts' }, kvList(rows));
}

function timelineList(i: IncidentJson, state: RadarState, now: number, lang: Lang): VNode {
  const lines = timeline(i, state.eventsOf(i.id), now, lang);
  return h('ol', { key: 'timeline', class: 'timeline' }, lines.map((l, idx) => {
    const words = l.text ? [l.text.title, l.text.body].filter((x): x is string => Boolean(x && x.trim())).join('\n') : '';
    return h('li', { key: `tl${idx}`, class: 'timeline__item' },
      h('span', { class: 'timeline__time' }, timeEl(l.at, l.time)),
      h('span', { class: 'timeline__dot', 'aria-hidden': 'true' }),
      h('div', { class: 'timeline__body' },
        h('p', { class: 'timeline__title' }, l.title),
        l.note ? h('p', { class: 'timeline__note' }, l.note) : null,
        words ? h('p', { class: 'timeline__text', lang: 'de' }, words) : null));
  }));
}

export const detailView: View = (state, ctx) => {
  const lang = ctx.lang;
  const now = ctx.now;
  const id = ctx.route.name === 'incident' ? ctx.route.id : null;
  const { incident: i, rekeyed } = lookup(state, id);
  if (!i) return notFound(ctx);
  const subject = vehicleFor(i.operator, i.kind, i.lines);
  const slot = `detail:${i.id}`;
  const firstSeen = parseIso(i.times.firstSeen);
  const reportHref = hrefOf({ name: 'report', incidentId: i.id });
  const via = i.operator === 'WL' ? 'snapshot' : 'browser';
  return h('div', { class: 'page-e detail' },
    bar(lang),
    artNode(ctx.art(slot, [subject]), { lang, key: 'art', lines: i.lines, onTap: () => ctx.nextArt(slot, [subject]) }),
    head(i, lang),
    rekeyed && firstSeen != null ? h('p', { key: 'rekeyed', class: 'detail__notice' }, detailWords(lang, 'lookup.rekeyed', moment(firstSeen, now, lang))) : null,
    original(i, lang),
    facts(i, state, now, lang, stopLabelsOf(ctx.ui)),
    h('div', { key: 'actions', class: 'actions' },
      h('a', { class: 'btn btn--primary', href: reportHref }, icon('report'), kit(lang, 'ui.report')),
      i.operator === 'WL'
        ? h('a', {
          class: 'btn', href: reportHref,
          // Opens the hub with the confirmation preset; what was typed for this incident stays.
          onclick: () => {
            const draft = storedDraft(ctx.ui, i.id);
            ctx.setUi(DRAFT_KEY, draft ? { ...draft, kind: 'CONFIRMATION' } : draftFrom(i, state.stations, now, 'CONFIRMATION'));
          },
        }, detailWords(lang, 'action.confirm'))
        : null),
    sectionHeader({ key: 'tl-h', title: appString(lang, 'detail_timeline'), accent: 'cyan' }),
    timelineList(i, state, now, lang),
    sectionHeader({ key: 'timing-h', title: appString(lang, 'detail_timing'), accent: 'amber' }),
    panel({ key: 'timing', cls: 'detail__timing' },
      kvList(timing(i, via, now, lang).map((t, n) => ({ key: `t${n}`, label: t.label, value: t.value ?? '–', note: t.note })))),
    sectionHeader({ key: 'src-h', title: appString(lang, 'detail_sources'), accent: 'steel' }),
    panel({ key: 'sources', cls: 'detail__sources' },
      kvList(sources(i, lang).map((s, n) => ({ key: `s${n}`, label: s.label, value: s.value })), 'kv--sources')),
    h('p', { key: 'attr', class: 'attribution', lang: i.operator === 'WL' ? 'de' : undefined }, appString(lang, i.operator === 'WL' ? 'ui_attribution_wl' : 'ui_attribution_oebb')));
};
