// The report hub (website.md 5.6). Nothing is ever submitted: the page puts a German text together from the
// incident, copies it, and opens the operator's own channel as an ordinary link. The draft lives in the view state
// for the visit only.
import '../styles/detail.css';
import '../styles/report.css';
import { h, hrefOf, type Child, type IncidentJson, type Lang, type VNode, type View, type ViewContext } from '../contract';
import { appString } from '../i18n/strings';
import { kit } from '../i18n/kit';
import { reportWords, type ReportWord } from '../i18n/site-report';
import { card, chip, icon, lineBadges, vh } from '../ui/atoms';
import * as labels from '../ui/labels';
import {
  DRAFT_KEY, REPORT_KINDS, composeEvidence, composeReport, draftFrom, parseViennaInput, storedDraft, viennaInputValue,
  type ReportDraft,
} from '../report/compose';
import { PHONE_TEXT, channelsFor, type Channel, type ChannelId } from '../report/channels';
import { lookup, panel } from './detail';

/** Set when copying failed: the text is then shown selected in a read-only field. */
export const MANUAL_KEY = 'report.manual';

/** Android or not, for the Sag's Wien link (an intent there, the store page elsewhere). */
function platform(): 'android' | 'other' {
  const ua = typeof navigator !== 'undefined' && typeof navigator.userAgent === 'string' ? navigator.userAgent : '';
  return /android/i.test(ua) ? 'android' : 'other';
}

const valueOf = (ev: Event): string => {
  const t = ev.target as { value?: unknown } | null;
  return t && typeof t.value === 'string' ? t.value : '';
};

/**
 * Copies [text] without waiting, so that a link's own navigation still happens in the same tap; the toast follows
 * when the copy is done (and the manual field goes again), the manual field when it failed.
 */
function copyThen(ctx: ViewContext, text: string): void {
  let done: Promise<boolean>;
  try {
    done = ctx.copy(text);
  } catch {
    done = Promise.resolve(false);
  }
  const lang = ctx.lang;
  const manual = ctx.ui[MANUAL_KEY] === true;
  done.then(
    (ok) => {
      if (!ok) {
        ctx.setUi(MANUAL_KEY, true);
        return;
      }
      ctx.toast(reportWords(lang, 'copied'));
      if (manual) ctx.setUi(MANUAL_KEY, false);
    },
    () => ctx.setUi(MANUAL_KEY, true),
  );
}

function field(id: string, label: string, control: VNode, extra?: Child): VNode {
  return h('div', { key: id, class: 'field' },
    h('label', { class: 'field__label', for: id }, label),
    control,
    extra ?? null);
}

function textInput(id: string, value: string, onValue: (v: string) => void, o: { lang?: 'de'; autocomplete?: string } = {}): VNode {
  return h('input', {
    id, class: 'field__input', type: 'text', value, lang: o.lang, autocomplete: o.autocomplete ?? 'off', spellcheck: 'false',
    oninput: (ev: Event) => onValue(valueOf(ev)),
  });
}

function context(incident: IncidentJson | null, gone: boolean, lang: Lang): VNode {
  if (incident) {
    return card({ key: 'context', severity: incident.severity, href: hrefOf({ name: 'incident', id: incident.id }) },
      lineBadges(incident.lines, incident.operator, lang, 'sm'),
      h('span', { class: 'report__ctx-title', lang: 'de' }, incident.title),
      h('span', { class: 'report__ctx-sub' }, `${labels.effectRule(incident.effectRule, incident.effect, lang)} · ${labels.operator(incident.operator, lang)}`),
      vh(reportWords(lang, 'context.open')));
  }
  return h('p', { key: 'context', class: 'report__note' }, reportWords(lang, gone ? 'context.gone' : 'context.none'));
}

function fields(d: ReportDraft, incident: IncidentJson | null, ctx: ViewContext, set: (p: Partial<ReportDraft>) => void): VNode {
  const lang = ctx.lang;
  const lines = incident ? incident.lines.map((l) => l.name) : [];
  return h('div', { key: 'fields', class: 'report__fields' },
    field('report-line', reportWords(lang, 'field.line'), textInput('report-line', d.line, (v) => set({ line: v })),
      lines.length > 1 || (lines.length === 1 && d.line !== lines[0])
        ? h('div', { class: 'field__chips', role: 'group', 'aria-label': reportWords(lang, 'field.line') },
          lines.map((name) => chip({ key: `line-${name}`, text: name, selected: d.line === name, onclick: () => set({ line: name }) })))
        : null),
    field('report-direction', reportWords(lang, 'field.direction'), textInput('report-direction', d.direction, (v) => set({ direction: v }), { lang: 'de' })),
    field('report-stop', reportWords(lang, 'field.stop'), textInput('report-stop', d.stop, (v) => set({ stop: v }), { lang: 'de' })),
    field('report-time', reportWords(lang, 'field.time'),
      h('div', { class: 'field__row' },
        h('input', {
          id: 'report-time', class: 'field__input', type: 'datetime-local', value: viennaInputValue(d.at),
          oninput: (ev: Event) => {
            const at = parseViennaInput(valueOf(ev));
            if (at != null) set({ at });
          },
        }),
        h('button', { type: 'button', class: 'btn btn--small', onclick: () => set({ at: ctx.now }) }, reportWords(lang, 'field.now')))),
    h('div', { key: 'report-kind', class: 'field' },
      h('span', { class: 'field__label', id: 'report-kind-label' }, reportWords(lang, 'field.kind')),
      h('div', { class: 'field__chips', role: 'group', 'aria-labelledby': 'report-kind-label' },
        REPORT_KINDS.map((k) => chip({ key: `kind-${k}`, text: reportWords(lang, `kind.${k}` as ReportWord), selected: d.kind === k, onclick: () => set({ kind: k }) })))),
    field('report-note', reportWords(lang, 'field.note'),
      h('textarea', { id: 'report-note', class: 'field__input field__area', rows: '3', value: d.note, lang: 'de', oninput: (ev: Event) => set({ note: valueOf(ev) }) })));
}

const LABEL: Record<ChannelId, ReportWord> = {
  'wl-confirm': 'ch.wl-confirm', 'wl-feedback': 'ch.wl-feedback', 'wl-phone': 'ch.wl-phone',
  'oebb-service': 'ch.oebb-service', 'oebb-phone': 'ch.oebb-phone', 'oebb-compensation': 'ch.oebb-compensation',
  'maps': 'ch.maps', 'sagswien': 'ch.sagswien', 'osm-note': 'ch.osm-note',
};
const SUB: Partial<Record<ChannelId, ReportWord>> = {
  'wl-confirm': 'ch.wl-confirm.sub', 'wl-feedback': 'ch.wl-feedback.sub', 'oebb-service': 'ch.oebb-service.sub',
  'oebb-compensation': 'ch.oebb-compensation.sub', 'maps': 'ch.maps.sub', 'sagswien': 'ch.sagswien.sub', 'osm-note': 'ch.osm-note.sub',
};

/** The words of a channel; the phone number under the phone channels. */
function channelLabel(c: Channel, lang: Lang): { label: string; sub: string | null } {
  const label = reportWords(lang, LABEL[c.id]);
  if (c.id === 'wl-phone' || c.id === 'oebb-phone') return { label, sub: PHONE_TEXT[c.id] };
  const sub = SUB[c.id];
  return { label, sub: sub ? reportWords(lang, sub) : null };
}

function groupName(g: Channel['group'], lang: Lang): string {
  switch (g) {
    case 'WL': return appString(lang, 'source_wl');
    case 'OEBB': return appString(lang, 'source_oebb');
    case 'MAP': return reportWords(lang, 'group.MAP');
    case 'CITY': return reportWords(lang, 'group.CITY');
  }
}

function channelLink(c: Channel, text: string, ctx: ViewContext): VNode {
  const lang = ctx.lang;
  const { label, sub } = channelLabel(c, lang);
  const web = c.kind === 'web';
  return h('li', { key: c.id, class: 'channels__item' },
    h('a', {
      class: `channel channel--${c.kind}`, href: c.href, 'data-channel': c.id,
      target: web ? '_blank' : undefined, rel: web ? 'noopener noreferrer' : undefined,
      // Copy first, then the link opens natively; nothing is prevented and nothing is submitted.
      onclick: () => copyThen(ctx, text),
    },
    h('span', { class: 'channel__icon' }, icon(c.kind === 'tel' ? 'phone' : 'external')),
    h('span', { class: 'channel__text' },
      h('span', { class: 'channel__label' }, label),
      sub ? h('span', { class: `channel__sub${c.kind === 'tel' ? ' tnum' : ''}` }, sub) : null),
    vh(reportWords(lang, c.kind === 'tel' ? 'opens.tel' : c.kind === 'app' ? 'opens.app' : 'opens.web'))));
}

function channelGroups(channels: readonly Channel[], text: string, evidence: string, ctx: ViewContext): VNode[] {
  const order: Channel['group'][] = [];
  for (const c of channels) if (!order.includes(c.group)) order.push(c.group);
  return order.map((g) =>
    h('section', { key: `group-${g}`, class: 'channels__group' },
      h('h3', { class: 'channels__title' }, groupName(g, ctx.lang)),
      h('ul', { class: 'channels' }, channels.filter((c) => c.group === g).map((c) => channelLink(c, c.id === 'oebb-compensation' ? evidence : text, ctx)))));
}

function preview(text: string, ctx: ViewContext, o: { key: string; label: string; note: string; button: string }): VNode {
  return panel({ key: o.key, cls: 'report__preview-panel', label: o.label },
    h('div', { class: 'report__preview', lang: 'de' }, text),
    h('p', { class: 'panel__note' }, o.note),
    h('div', { class: 'actions' },
      h('button', { type: 'button', class: 'btn btn--primary', onclick: () => copyThen(ctx, text) }, icon('copy'), o.button)));
}

export const reportView: View = (state, ctx) => {
  const lang = ctx.lang;
  const routeId = ctx.route.name === 'report' ? ctx.route.incidentId : null;
  const { incident } = lookup(state, routeId);
  const gone = routeId != null && incident == null;
  const draft = storedDraft(ctx.ui, incident?.id ?? null) ?? draftFrom(incident, state.stations, ctx.now);
  const set = (patch: Partial<ReportDraft>): void => ctx.setUi(DRAFT_KEY, { ...draft, ...patch });
  const text = composeReport(draft, incident);
  const channels = channelsFor(draft, incident, state.stations, platform());
  const evidence = channels.some((c) => c.id === 'oebb-compensation') ? composeEvidence(draft, incident) : null;
  const manual = ctx.ui[MANUAL_KEY] === true;
  return h('div', { class: 'page-e report' },
    h('h1', { key: 'h1', class: 'report__title', tabindex: '-1' }, reportWords(lang, 'title')),
    h('p', { key: 'intro', class: 'report__intro' }, reportWords(lang, 'intro')),
    context(incident, gone, lang),
    fields(draft, incident, ctx, set),
    preview(text, ctx, { key: 'preview', label: reportWords(lang, 'preview'), note: reportWords(lang, 'preview.note'), button: kit(lang, 'ui.copy') }),
    manual
      ? h('div', { key: 'manual', class: 'report__manual' },
        h('label', { class: 'field__label', for: 'report-manual' }, reportWords(lang, 'manual')),
        h('textarea', {
          id: 'report-manual', class: 'field__input field__area', readonly: true, rows: '9', value: text, lang: 'de',
          onmount: (el: Element) => {
            const area = el as HTMLTextAreaElement;
            if (typeof area.focus === 'function') area.focus();
            if (typeof area.select === 'function') area.select();
          },
          onfocus: (ev: Event) => {
            const area = ev.target as HTMLTextAreaElement | null;
            if (area && typeof area.select === 'function') area.select();
          },
        }))
      : null,
    h('h2', { key: 'ch-h', class: 'report__h2' }, reportWords(lang, 'channels')),
    h('p', { key: 'ch-hint', class: 'report__note' }, reportWords(lang, 'channels.hint')),
    h('div', { key: 'channels', class: 'report__channels' }, channelGroups(channels, text, evidence ?? text, ctx)),
    evidence != null
      ? preview(evidence, ctx, { key: 'evidence', label: reportWords(lang, 'evidence'), note: reportWords(lang, 'evidence.note'), button: reportWords(lang, 'evidence.copy') })
      : null);
};
