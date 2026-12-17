// Aktuell / Now (website.md 5.3), like the app's NowScreen.kt: header art, the source health strip, what happened
// since the last visit, the honest notice (all clear only when both sources are FRESH), the affected lines, the
// board in four foldable sections, the refresh button and the attribution. Pure: (state, ctx) => VNode.
import '../styles/now.css';
import {
  h, hrefOf,
  type BoardNotice, type BoardRowJson, type BoardSectionJson, type Child, type LineRef,
  type RadarState, type SectionId, type SourceView, type StationGroupJson, type View,
  type ViewContext, type VNode,
} from '../contract';
import { HEADER_SUBJECTS, artNode } from '../art/index';
import { kit } from '../i18n/kit';
import { nowWords } from '../i18n/site-now';
import { appPlural, appString } from '../i18n/strings';
import { card, freshnessDot, icon, lineBadge, lineBadges, operatorChip, sectionHeader, severityMark, tag, vh, type Accent } from '../ui/atoms';
import { visitTime } from '../ui/feedItems';
import * as labels from '../ui/labels';
import { lineOrder } from '../ui/lineStyle';
import { stopLabelsOf } from '../ui/stopLabels';
import { UI_REFRESH, freshnessTone, isOffline, type RefreshUi } from '../ui/shell';
import { ago, moment } from '../ui/time';

/** Keys of the per-visit UI state: open sections, unfolded rows and stations, the line filter, refresh waits. */
export const UI_OPEN = (id: SectionId): string => `now.open.${id}`;
export const UI_FOLD = (rowId: string): string => `now.fold.${rowId}`;
export const UI_STATION = (key: string): string => `now.station.${key}`;
export const UI_LINE = 'now.line';

const SECTION_TITLE: Record<SectionId, string> = {
  NOW: 'section_now', PLANNED: 'section_planned', FACILITIES: 'section_facilities', LONG_RUNNING: 'section_long',
};
const SECTION_ACCENT: Record<SectionId, Accent> = { NOW: 'red', PLANNED: 'amber', FACILITIES: 'cyan', LONG_RUNNING: 'steel' };
/** Lifts and long-running works are folded until opened. */
const OPEN_BY_DEFAULT: Record<SectionId, boolean> = { NOW: true, PLANNED: true, FACILITIES: false, LONG_RUNNING: false };

export const nowView: View = (state, ctx) => {
  const lang = ctx.lang;
  const nothingYet = state.health.wl.state == null && state.health.oebb.state == null;
  const line = selectedLine(state, ctx);
  return h('div', { key: 'now', class: 'page page--now' },
    h('h1', { key: 'h1', class: 'vh', tabindex: '-1' }, appString(lang, 'nav_now')),
    artNode(ctx.art('header', HEADER_SUBJECTS), {
      lang, key: 'art-header', onTap: () => ctx.nextArt('header', HEADER_SUBJECTS),
    }),
    healthStrip(state, ctx),
    sinceVisit(state, ctx),
    nothingYet
      ? h('p', { key: 'nodata', class: 'now__nodata' }, kit(lang, 'ui.noData'))
      : [
        notice(state, ctx),
        affectedLines(state, ctx, line),
        state.board.sections.map((s) => section(s, state, ctx, line)),
        state.board.hiddenCount > 0
          ? h('p', { key: 'hidden', class: 'now__hidden' }, appPlural(lang, 'board_hidden', state.board.hiddenCount))
          : null,
      ],
    refresh(state, ctx),
    attribution(ctx),
  );
};

// ---------- health ----------

/** One line per source: dot, name, state and time. Only FRESH looks fine. The strip opens Mehr. */
function healthStrip(state: RadarState, ctx: ViewContext): VNode {
  const { wl, oebb } = state.health;
  return h('a', { key: 'health', class: 'health', href: hrefOf({ name: 'more' }) },
    healthLine(wl, ctx), healthLine(oebb, ctx), vh(`(${appString(ctx.lang, 'health_tap_hint')})`));
}

function healthLine(v: SourceView, ctx: ViewContext): VNode {
  const parts = [labels.freshnessLine(v, ctx.now, ctx.lang)];
  if (v.via === 'snapshot') parts.push(kit(ctx.lang, 'via.snapshot'));
  return h('span', { key: v.source, class: `health__row health__row--${v.source}` },
    freshnessDot(v.freshness),
    h('span', { class: 'health__name' }, labels.source(v.source, ctx.lang)),
    h('span', { class: `health__line health__line--${freshnessTone(v)} tnum` }, parts.join(' · ')));
}

// ---------- since the last visit ----------

/** "Seit deinem letzten Besuch (Sa 18:10): 3 neu, 2 beendet", from the MAIN events after the stored visit. */
function sinceVisit(state: RadarState, ctx: ViewContext): VNode | null {
  const last = state.lastVisitAt;
  if (last == null) return null;
  let added = 0;
  let updated = 0;
  let ended = 0;
  for (const e of state.events) {
    if (Date.parse(e.at) <= last) break; // newest first
    if (e.audience !== 'MAIN') continue;
    if (e.type === 'NEW' || e.type === 'REOPENED') added++;
    else if (e.type === 'UPDATED') updated++;
    else if (e.type === 'ENDED') ended++;
  }
  const parts = [
    added ? nowWords(ctx.lang, 'visit.new', added) : null,
    updated ? nowWords(ctx.lang, 'visit.updated', updated) : null,
    ended ? nowWords(ctx.lang, 'visit.ended', ended) : null,
  ].filter((p): p is string => p != null);
  if (!parts.length) return null;
  return h('a', { key: 'visit', class: 'since-visit', href: hrefOf({ name: 'feed', filter: null }) },
    h('span', { class: 'since-visit__text' }, nowWords(ctx.lang, 'visit', visitTime(last, ctx.lang), parts.join(', '))),
    h('span', { class: 'since-visit__chevron', 'aria-hidden': 'true' }, icon('chevron')));
}

// ---------- notice ----------

/**
 * The notice the page shows. The all-clear needs the radar's ALL_CLEAR, both sources FRESH, and a page that is
 * online (website.md 2.3: offline never all clear). Otherwise it is shown as "no current data" for the sources that
 * are not fresh (both when offline), never with the art.
 */
export function shownNotice(state: RadarState, offline = false): BoardNotice {
  const n = state.notice;
  if (n.kind !== 'ALL_CLEAR') return n;
  const stale = (['wl', 'oebb'] as const).filter((s) => state.health[s].freshness !== 'FRESH');
  if (stale.length === 0 && state.allFresh && !offline) return n;
  return { kind: 'NO_CURRENT_DATA', sources: stale.length ? [...stale] : ['wl', 'oebb'] };
}

function notice(state: RadarState, ctx: ViewContext): VNode | null {
  const lang = ctx.lang;
  const n = shownNotice(state, isOffline(state, ctx));
  switch (n.kind) {
    case 'NONE': return null;
    case 'STALE':
      return h('div', { key: 'notice-stale', class: 'notice notice--stale' },
        freshnessDot('STALE'),
        h('p', { class: 'notice__text' }, appString(lang, 'board_stale_banner', labels.sources(n.sources, lang))));
    case 'NO_CURRENT_DATA':
      return h('div', { key: 'notice-nodata', class: 'notice notice--nodata' },
        h('p', { class: 'notice__title' }, freshnessDot('STALE'), ' ',
          `${appString(lang, 'board_no_current_data', labels.sources(n.sources, lang))} – ${nowWords(lang, 'noCurrent.noAllClear')}`),
        h('p', { class: 'notice__text' }, appString(lang, 'board_no_current_data_sub')));
    case 'ALL_CLEAR': {
      const { wl, oebb } = state.health;
      const wlAt = wl.lastOkAt ?? state.now;
      const oebbAt = oebb.lastOkAt ?? state.now;
      return h('div', { key: 'notice-clear', class: 'allclear' },
        artNode(ctx.art('allclear', ['allclear']), { lang, key: 'art-allclear' }),
        h('p', { class: 'allclear__title' }, appString(lang, 'board_all_clear')),
        h('p', { class: 'allclear__times tnum' },
          nowWords(lang, 'allClear.times', moment(wlAt, ctx.now, lang), ago(wlAt, ctx.now, lang), moment(oebbAt, ctx.now, lang, true))));
    }
  }
}

// ---------- affected lines ----------

/** The line chosen with a chip, while it still has a chip. */
function selectedLine(state: RadarState, ctx: ViewContext): string | null {
  const v = ctx.ui[UI_LINE];
  return typeof v === 'string' && state.board.lineStatus.some((s) => s.line.name === v) ? v : null;
}

/** One chip per affected line in the app's line order; a tap shows only that line's rows, a second tap all. */
function affectedLines(state: RadarState, ctx: ViewContext, selected: string | null): VNode | null {
  const list = [...state.board.lineStatus].sort((a, b) => lineOrder(a.line, b.line));
  if (!list.length) return null;
  const lang = ctx.lang;
  return h('section', { key: 'lines', class: 'lines' },
    h('h2', { class: 'lines__title' }, appString(lang, 'board_affected_lines')),
    h('div', { class: 'lines__chips' },
      list.map((s) => {
        const on = s.line.name === selected;
        return h('button', {
          key: `line-${s.line.name}`,
          type: 'button',
          class: `line-chip${on ? ' line-chip--on' : ''}`,
          'aria-pressed': on,
          'aria-label': nowWords(lang, 'lineChip', s.line.name, labels.severity(s.worst, lang)),
          onclick: () => ctx.setUi(UI_LINE, on ? null : s.line.name),
        }, lineBadge(s.line), severityMark(s.worst, lang, 'sm'));
      })),
    selected
      ? h('p', { class: 'lines__filter' },
        nowWords(lang, 'lineFilter', selected), ' · ',
        h('button', { type: 'button', class: 'lines__clear', onclick: () => ctx.setUi(UI_LINE, null) }, nowWords(lang, 'lineFilter.clear')))
      : null);
}

const hasLine = (lines: readonly LineRef[], name: string): boolean => lines.some((l) => l.name === name);

// ---------- sections ----------

function section(s: BoardSectionJson, state: RadarState, ctx: ViewContext, line: string | null): VNode {
  const stored = ctx.ui[UI_OPEN(s.id)];
  const open = typeof stored === 'boolean' ? stored : OPEN_BY_DEFAULT[s.id];
  const rows = line ? s.rows.filter((r) => hasLine(r.lines, line)) : s.rows;
  const stations = line
    ? s.stations.filter((g) => [...g.lifts, ...g.escalators].some((r) => hasLine(r.lines, line)))
    : s.stations;
  const count = line
    ? rows.reduce((n, r) => n + r.incidentIds.length, 0) + stations.reduce((n, g) => n + g.lifts.length + g.escalators.length, 0)
    : s.incidentCount;
  const empty = rows.length === 0 && stations.length === 0;
  let body: Child = null;
  if (open) {
    if (empty && (s.id !== 'NOW' || line)) body = h('p', { class: 'board-section__empty' }, appString(ctx.lang, 'board_section_empty'));
    else if (s.id === 'FACILITIES') body = sortedStations(stations, state).map((g) => stationCard(g, state, ctx));
    else body = rows.map((r) => boardRow(r, state, ctx));
  }
  return h('section', { key: `sec-${s.id}`, class: `board-section board-section--${s.id.toLowerCase()}` },
    sectionHeader({
      key: 'head',
      title: appString(ctx.lang, SECTION_TITLE[s.id]),
      count,
      accent: SECTION_ACCENT[s.id],
      open,
      onToggle: () => ctx.setUi(UI_OPEN(s.id), !open),
    }),
    open ? h('div', { key: 'list', class: 'board-section__list' }, body) : null);
}

/** The words under a row's title: "seit 15:56 · bis ca. 16:20", and "13 Haltestellen" while their names are not known. */
function rowMeta(r: BoardRowJson, ctx: ViewContext, named: boolean): string {
  return [
    labels.since(r.since, r.status, ctx.now, ctx.lang),
    labels.expectedEnd(r.expectedEnd, r.displayUntil, ctx.now, ctx.lang),
    !named && r.stopCount > 0 ? appPlural(ctx.lang, 'board_stops', r.stopCount) : null,
  ].filter((p): p is string => p != null).join(' · ');
}

/**
 * One row of the board: badges (or the operator chip), the German headline, since and until when, the names
 * of the stops, effect and operator, the severity mark and a left bar in its colour. A single row opens the detail; a row
 * standing for several lines with the same notice unfolds into its incidents.
 */
function boardRow(r: BoardRowJson, state: RadarState, ctx: ViewContext): VNode {
  const lang = ctx.lang;
  const folded = r.incidentIds.length > 1;
  const unfolded = folded && ctx.ui[UI_FOLD(r.rowId)] === true;
  const stops = stopLabelsOf(ctx.ui).short(r.incidentIds.flatMap((id) => state.incident(id)?.stops ?? []));
  const meta = rowMeta(r, ctx, stops != null);
  const content: Child[] = [
    h('span', { class: 'row__top' },
      h('span', { class: 'row__badges' }, lineBadges(r.lines, r.operator, lang)),
      r.scope === 'TOUCHES' ? tag(appString(lang, 'board_tag_touches'), 'accent2') : null,
      severityMark(r.severity, lang, 'lg')),
    h('span', { class: 'row__title', lang: 'de' }, r.title),
    meta ? h('span', { class: 'row__meta tnum' }, meta) : null,
    stops ? h('span', { class: 'row__stops', lang: 'de' }, stops) : null,
    h('span', { class: 'row__effect' }, `${labels.effectRule(r.effectRule, r.effect, lang)} · ${labels.operator(r.operator, lang)}`),
  ];
  if (!folded) {
    return card({ key: `row-${r.rowId}`, severity: r.severity, href: hrefOf({ name: 'incident', id: r.incidentIds[0]! }) }, content);
  }
  return card({ key: `row-${r.rowId}`, severity: r.severity },
    content,
    h('button', {
      type: 'button', class: 'row__fold', 'aria-expanded': unfolded,
      onclick: () => ctx.setUi(UI_FOLD(r.rowId), !unfolded),
    }, appString(lang, unfolded ? 'board_fold_hide' : 'board_fold_show', r.incidentIds.length)),
    unfolded
      ? h('ul', { class: 'row__members' }, r.incidentIds.map((id) => foldedIncident(id, state, ctx)))
      : null);
}

/** One incident inside an unfolded row. */
function foldedIncident(id: string, state: RadarState, ctx: ViewContext): VNode {
  const i = state.incident(id);
  const lang = ctx.lang;
  return h('li', { key: id },
    h('a', { class: 'member', href: hrefOf({ name: 'incident', id }) },
      i == null
        ? h('span', { class: 'member__text' }, '…')
        : [
          lineBadges(i.lines, i.operator, lang, 'sm'),
          memberText(labels.since(i.times.statedStart, i.status, ctx.now, lang), i.title),
          severityMark(i.severity, lang, 'sm'),
        ]));
}

/** "seit 16:51 · 1A: Einkaufssamstag": the time in the page's language, the title as the source wrote it. */
function memberText(since: string | null, title: string): VNode {
  return h('span', { class: 'member__text tnum' }, since ? `${since} · ` : null, h('span', { lang: 'de' }, title));
}

// ---------- lifts and escalators ----------

/** The name of a station group: ÖBB groups carry the station id, named from this browser's ÖBB messages. */
function stationName(g: StationGroupJson, state: RadarState): string {
  if (g.operator !== 'OEBB') return g.station;
  return state.stations[g.station]?.name ?? g.station;
}

/** By name, as the app sorts them once the ÖBB names are known. */
function sortedStations(groups: readonly StationGroupJson[], state: RadarState): StationGroupJson[] {
  const name = (g: StationGroupJson): string => stationName(g, state);
  return [...groups].sort((a, b) => (name(a) < name(b) ? -1 : name(a) > name(b) ? 1 : a.operator < b.operator ? -1 : a.operator > b.operator ? 1 : 0));
}

/** The lifts and escalators of one station; unfolds into its devices with their location and reason. */
function stationCard(g: StationGroupJson, state: RadarState, ctx: ViewContext): VNode {
  const lang = ctx.lang;
  const key = `${g.operator}-${g.station}`;
  const open = ctx.ui[UI_STATION(key)] === true;
  const devices = [...g.lifts, ...g.escalators];
  const seen = new Set<string>();
  const lines = devices.flatMap((d) => d.lines).filter((l) => !seen.has(l.name) && seen.add(l.name)).sort(lineOrder);
  const counts = [
    g.lifts.length ? appPlural(lang, 'board_lifts', g.lifts.length) : null,
    g.escalators.length ? appPlural(lang, 'board_escalators', g.escalators.length) : null,
  ].filter((p): p is string => p != null).join(', ');
  return card({ key: `st-${key}` },
    h('button', { type: 'button', class: 'station__head', 'aria-expanded': open, onclick: () => ctx.setUi(UI_STATION(key), !open) },
      h('span', { class: 'station__top' },
        icon(g.lifts.length ? 'lift' : 'escalator'),
        h('span', { class: 'station__name', lang: 'de' }, stationName(g, state)),
        lines.length ? lineBadges(lines, g.operator, lang, 'sm') : operatorChip(g.operator, lang, 'sm')),
      h('span', { class: 'station__counts' }, `${counts} · ${labels.operator(g.operator, lang)}`)),
    open ? h('ul', { class: 'station__devices' }, devices.map((d) => deviceLine(d, state, ctx))) : null);
}

function deviceLine(r: BoardRowJson, state: RadarState, ctx: ViewContext): VNode {
  const id = r.incidentIds[0]!;
  const i = state.incident(id);
  const location = i?.parts.find((p) => p.type === 'DEVICE')?.text.body ?? null;
  const reasonRaw = i?.causeRaw?.['reason'];
  const reason = typeof reasonRaw === 'string' && reasonRaw.trim() ? reasonRaw : null;
  const head = [labels.kind(r.kind, ctx.lang), labels.expectedEnd(r.expectedEnd, r.displayUntil, ctx.now, ctx.lang)]
    .filter((p): p is string => p != null).join(' · ');
  return h('li', { key: id },
    h('a', { class: 'device', href: hrefOf({ name: 'incident', id }) },
      h('span', { class: 'device__head tnum' }, icon(r.kind === 'ESCALATOR' ? 'escalator' : 'lift'), head),
      location ? h('span', { class: 'device__location', lang: 'de' }, location) : null,
      reason ? h('span', { class: 'device__reason', lang: 'de' }, reason) : null));
}

// ---------- refresh and attribution ----------

/** "Aktualisieren": the radar never asks sooner than its gates allow, and the waits are said. */
function refresh(state: RadarState, ctx: ViewContext): VNode {
  const lang = ctx.lang;
  const ui = ctx.ui[UI_REFRESH] as RefreshUi | undefined;
  const waits = (ui?.waits ?? []).filter((w) => w.until > state.now);
  return h('div', { key: 'refresh', class: 'refresh' },
    h('button', { type: 'button', class: 'refresh__button', onclick: () => ctx.refresh(), disabled: ui?.running === true },
      icon('refresh'), h('span', null, kit(lang, 'ui.refresh'))),
    ui?.running ? h('p', { class: 'refresh__note' }, appString(lang, 'refresh_running')) : null,
    waits.map((w) => h('p', { key: `wait-${w.source}`, class: 'refresh__note tnum' }, labels.refreshWait(w.source, w.until, state.now, lang))));
}

/** The attribution: the Wiener Linien line is never translated. */
export function attribution(ctx: ViewContext): VNode {
  return h('footer', { key: 'attribution', class: 'attribution' },
    h('p', { lang: 'de' }, appString(ctx.lang, 'ui_attribution_wl')),
    h('p', null, appString(ctx.lang, 'ui_attribution_oebb')));
}
