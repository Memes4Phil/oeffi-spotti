// The Mehr page (website.md 5.7), like the app's MoreScreen: the two sources in detail (the Wiener Linien
// snapshot job and this browser's ÖBB polling), the settings the site has, and where everything comes from.
import '../styles/detail.css';
import '../styles/more.css';
import {
  REPO_URL, WORKFLOW_URL, h, type Child, type Lang, type RadarState, type RecordedPollView, type Settings,
  type SourceView, type VNode, type View, type ViewContext,
} from '../contract';
import { artNode } from '../art/index';
import { appString } from '../i18n/strings';
import { kit } from '../i18n/kit';
import { moreWords, type MoreWord } from '../i18n/site-more';
import { chip, freshnessDot, icon, sectionHeader, vh } from '../ui/atoms';
import * as labels from '../ui/labels';
import { ago, duration, moment, parseIso } from '../ui/time';
import { kvList, panel, type KvRow } from './detail';

/** Set by the first tap on "Daten dieses Browsers löschen"; the second tap deletes. */
export const CLEAR_KEY = 'more.confirmClear';
export const LICENSE_URL = 'https://creativecommons.org/licenses/by/4.0/';

const build = (): string => (typeof __BUILD__ === 'string' ? __BUILD__ : 'local');

/** An outside link: a new tab, without referrer, and said so for screen readers. */
function outLink(href: string, text: string, lang: Lang, key?: string): VNode {
  return h('a', { key, class: 'more__link', href, target: '_blank', rel: 'noopener noreferrer' },
    icon('external'), h('span', {}, text), vh(kit(lang, 'ui.external')));
}

/** "OK", "abgelehnt (mc_316)", "keine Antwort (timeout)". */
function outcomeWord(outcome: string, why: string | null, lang: Lang): string {
  if (outcome === 'REFUSED') return appString(lang, 'health_refused', why || '?');
  if (outcome === 'NO_ANSWER') return why ? kit(lang, 'state.noAnswerWhy', why) : appString(lang, 'health_no_answer');
  return labels.outcome(outcome, lang);
}

function recentList(polls: readonly RecordedPollView[], now: number, lang: Lang, key: string): VNode {
  if (!polls.length) return h('p', { key, class: 'more__empty' }, moreWords(lang, 'recent.none'));
  return h('ol', { key, class: 'polls', 'aria-label': moreWords(lang, 'recent') }, polls.slice(0, 20).map((p, i) =>
    h('li', { key: `p${i}`, class: `polls__row polls__row--${p.outcome.toLowerCase()}` },
      h('span', { class: 'polls__time' }, h('time', { datetime: new Date(p.at).toISOString() }, moment(p.at, now, lang, true))),
      h('span', { class: 'polls__outcome' }, outcomeWord(p.outcome, p.why, lang)),
      h('span', { class: 'polls__counts tnum' }, p.outcome === 'OK'
        ? [`+${p.appeared} ~${p.changed} −${p.gone}`, p.n != null ? ` · ${moreWords(lang, 'recent.items', p.n)}` : '']
        : ''),
      h('span', { class: 'polls__reason' }, moreWords(lang, `reason.${p.reason}` as MoreWord)))));
}

/** The rows both sources share: last answer, last good answer, failures, the token as logged, what is missing. */
function commonRows(v: SourceView, now: number, lang: Lang): KvRow[] {
  const never = appString(lang, 'more_never');
  const at = (ms: number | null): string => (ms != null && ms > 0 ? moment(ms, now, lang, true) : never);
  const s = v.state;
  const outcome = s?.outcome ?? v.recent[0]?.outcome ?? null;
  const rows: KvRow[] = [
    { key: 'last', label: appString(lang, 'more_last_answer'), value: v.lastAttemptAt != null ? `${at(v.lastAttemptAt)} · ${outcomeWord(outcome ?? '', s?.why ?? v.why, lang)}` : never },
    { key: 'ok', label: appString(lang, 'more_last_ok'), value: v.lastOkAt != null ? `${at(v.lastOkAt)} · ${ago(v.lastOkAt, now, lang)}` : never },
  ];
  if (s?.lastItemCount != null) rows.push({ key: 'items', label: appString(lang, 'more_items'), value: String(s.lastItemCount) });
  const fails = s?.consecutiveFails ?? 0;
  rows.push({ key: 'fails', label: appString(lang, 'more_fails'), value: s?.down ? `${fails} · ${appString(lang, 'health_down')}` : String(fails) });
  rows.push({ key: 'why', label: appString(lang, 'more_reason'), value: v.why || '–', mono: true });
  if (v.partial.length) rows.push({ key: 'partial', label: appString(lang, 'more_partial'), value: v.partial.map((c) => labels.rawCategory(c, lang)).join(', ') });
  return rows;
}

function sourceHead(v: SourceView, now: number, lang: Lang): VNode {
  return h('div', { class: 'source__head' },
    freshnessDot(v.freshness),
    h('h3', { class: 'source__name' }, labels.source(v.source, lang)),
    h('span', { class: `source__state source__state--${v.freshness === 'FRESH' ? 'fresh' : 'not'}` }, labels.freshnessState(v, lang)),
    h('p', { class: 'source__line' }, `${moreWords(lang, v.via === 'snapshot' ? 'via.snapshot' : 'via.browser')} · ${labels.freshnessLine(v, now, lang)}`));
}

function wlCard(v: SourceView, now: number, lang: Lang): VNode {
  const snap = v.snapshot;
  const job = snap?.job ?? null;
  const rows = commonRows(v, now, lang);
  if (snap) {
    const newest = v.lastAttemptAt ?? snap.writtenAt;
    if (snap.windowFrom != null && newest != null) {
      rows.push({
        key: 'window', label: moreWords(lang, 'window'),
        value: moreWords(lang, 'window.value', moment(snap.windowFrom, now, lang), moment(newest, now, lang)),
        note: moreWords(lang, 'window.polls', snap.polls),
      });
    }
    if (snap.bytes != null) rows.push({ key: 'bytes', label: moreWords(lang, 'fileSize'), value: labels.size(snap.bytes, lang) });
    if (snap.loadedAt != null) {
      rows.push({ key: 'loaded', label: moreWords(lang, 'loaded'), value: [moment(snap.loadedAt, now, lang, true), snap.fromCache ? moreWords(lang, 'loaded.cache') : null].filter(Boolean).join(' · ') });
    }
    if (snap.loadError) rows.push({ key: 'loadError', label: moreWords(lang, 'loadError'), value: snap.loadError, mono: true });
  }
  if (v.nextAt != null) rows.push({ key: 'next', label: moreWords(lang, 'nextLoad'), value: v.nextAt > now ? moment(v.nextAt, now, lang, true) : appString(lang, 'more_next_now') });
  if (job) {
    rows.push({ key: 'version', label: moreWords(lang, 'job.version'), value: job.version, mono: true });
    rows.push({ key: 'cron', label: moreWords(lang, 'job.cron'), value: job.cron, mono: true });
    rows.push({ key: 'heartbeat', label: moreWords(lang, 'job.heartbeat'), value: moreWords(lang, 'job.heartbeatValue', Math.round(job.heartbeatMs / 60_000)) });
    if (job.repoSizeKb != null) rows.push({ key: 'repo', label: moreWords(lang, 'job.repoSize'), value: labels.size(job.repoSizeKb * 1024, lang) });
    if (job.error) {
      const at = parseIso(job.error.at);
      rows.push({ key: 'jobError', label: kit(lang, 'job.error', job.error.token), value: at != null ? moment(at, now, lang) : '–' });
    }
  }
  return panel({ key: 'wl', cls: 'source' },
    sourceHead(v, now, lang),
    kvList(rows),
    h('h4', { class: 'source__sub' }, moreWords(lang, 'recent')),
    recentList(v.recent, now, lang, 'recent'),
    h('p', { class: 'panel__note' }, moreWords(lang, 'job.lag')),
    outLink(WORKFLOW_URL, moreWords(lang, 'job.workflow'), lang));
}

function oebbCard(v: SourceView, state: RadarState, now: number, lang: Lang): VNode {
  const rows = commonRows(v, now, lang);
  rows.splice(2, 0, { key: 'next', label: appString(lang, 'more_next'), value: v.nextAt != null && v.nextAt > now ? moment(v.nextAt, now, lang, true) : appString(lang, 'more_next_now') });
  const s = v.state;
  if (s && s.consecutiveFails > 0 && v.nextAt != null && v.lastAttemptAt != null && v.nextAt > v.lastAttemptAt) {
    rows.push({ key: 'backoff', label: moreWords(lang, 'oebb.backoff'), value: duration(v.nextAt - v.lastAttemptAt, lang) });
  }
  if (v.configFrom) {
    rows.push({
      key: 'config', label: moreWords(lang, 'oebb.config'),
      value: v.configFrom === 'live' && v.configReadAt != null ? moreWords(lang, 'oebb.configLive', ago(v.configReadAt, now, lang)) : moreWords(lang, 'oebb.configRecorded'),
    });
  }
  rows.push({ key: 'stored', label: moreWords(lang, 'oebb.stored'), value: v.storedBytes != null ? labels.size(v.storedBytes, lang) : '–' });
  // The first recorded poll of this browser's log: its baseline event is the oldest ÖBB event.
  let since: number | null = null;
  for (const e of state.events) if (e.source === 'oebb') since = parseIso(e.at) ?? since;
  if (since != null) rows.push({ key: 'since', label: moreWords(lang, 'oebb.since'), value: moment(since, now, lang) });
  return panel({ key: 'oebb', cls: 'source' },
    sourceHead(v, now, lang),
    kvList(rows),
    h('h4', { class: 'source__sub' }, moreWords(lang, 'recent')),
    recentList(v.recent, now, lang, 'recent'),
    h('p', { class: 'panel__note' }, moreWords(lang, 'oebb.limit')));
}

function choices<T extends string>(o: { id: string; label: string; current: T; options: readonly (readonly [T, string, Lang?])[]; pick: (v: T) => void }): VNode {
  return h('div', { key: o.id, class: 'setting' },
    h('span', { class: 'setting__label', id: `${o.id}-label` }, o.label),
    h('div', { class: 'setting__choices', role: 'group', 'aria-labelledby': `${o.id}-label` },
      o.options.map(([value, text, textLang]) => chip({ key: `${o.id}-${value}`, text, lang: textLang, selected: o.current === value, onclick: () => o.pick(value) }))));
}

function settings(ctx: ViewContext): VNode {
  const lang = ctx.lang;
  const s: Settings = ctx.settings;
  const confirming = ctx.ui[CLEAR_KEY] === true;
  return panel({ key: 'settings', cls: 'settings' },
    choices<Settings['lang']>({
      id: 'set-lang', label: appString(lang, 'set_language'), current: s.lang,
      // each language named in itself, so it is read out in that language
      options: [['auto', moreWords(lang, 'lang.auto')], ['de', moreWords(lang, 'lang.de'), 'de'], ['en', moreWords(lang, 'lang.en'), 'en']],
      pick: (v) => ctx.setSetting('lang', v),
    }),
    choices<Settings['artStyle']>({
      id: 'set-art', label: appString(lang, 'set_art'), current: s.artStyle,
      options: [['random', appString(lang, 'set_art_random')], ['blocks', appString(lang, 'set_art_blocks')], ['lines', appString(lang, 'set_art_lines')]],
      pick: (v) => ctx.setSetting('artStyle', v),
    }),
    h('div', { key: 'set-oebb', class: 'setting setting--switch' },
      h('div', { class: 'setting__text' },
        h('span', { class: 'setting__label', id: 'set-oebb-label' }, moreWords(lang, 'oebbLive')),
        h('span', { class: 'setting__sub', id: 'set-oebb-sub' }, moreWords(lang, s.oebbLive ? 'oebbLive.on' : 'oebbLive.off'))),
      h('button', {
        type: 'button', class: `switch${s.oebbLive ? ' switch--on' : ''}`, role: 'switch', 'aria-checked': s.oebbLive,
        'aria-labelledby': 'set-oebb-label', 'aria-describedby': 'set-oebb-sub',
        onclick: () => ctx.setSetting('oebbLive', !s.oebbLive),
      }, h('span', { class: 'switch__thumb', 'aria-hidden': 'true' }))),
    h('div', { key: 'set-clear', class: 'setting setting--clear' },
      confirming
        ? [
          h('p', { key: 'what', class: 'setting__warn', role: 'alert' }, moreWords(lang, 'clear.what')),
          h('div', { key: 'buttons', class: 'actions' },
            h('button', {
              type: 'button', class: 'btn btn--danger',
              onclick: () => {
                ctx.clearLocalData();
                ctx.setUi(CLEAR_KEY, false);
                ctx.setUi(CLEAR_RETURN_KEY, true);
                ctx.toast(moreWords(lang, 'clear.done'));
              },
            }, moreWords(lang, 'clear.confirm')),
            // the button that replaced the one just pressed takes the focus; cancelling is the safe default
            h('button', {
              type: 'button', class: 'btn', onmount: focusEl,
              onclick: () => {
                ctx.setUi(CLEAR_KEY, false);
                ctx.setUi(CLEAR_RETURN_KEY, true);
              },
            }, moreWords(lang, 'clear.cancel'))),
        ]
        : h('button', {
          key: 'ask', type: 'button', class: 'btn', 'aria-expanded': false, onclick: () => ctx.setUi(CLEAR_KEY, true),
          // back from the confirmation: the focus returns here instead of falling to the page body
          onmount: ctx.ui[CLEAR_RETURN_KEY] === true
            ? (el: Element) => {
              if (focusLost(el)) focusEl(el);
              ctx.setUi(CLEAR_RETURN_KEY, false);
            }
            : undefined,
        }, moreWords(lang, 'clear'))));
}

/** Set after the confirmation closes, so that the "clear" button takes the focus back. */
export const CLEAR_RETURN_KEY = 'more.clearReturn';

function focusEl(el: Element): void {
  const f = (el as HTMLElement).focus;
  if (typeof f === 'function') (el as HTMLElement).focus();
}

/** True when nothing has the focus: the focused button was just removed. */
function focusLost(el: Element): boolean {
  const doc = el.ownerDocument;
  const active = doc?.activeElement ?? null;
  return active == null || active === doc?.body;
}

function about(ctx: ViewContext): Child[] {
  const lang = ctx.lang;
  return [
    artNode(ctx.art('about', ['logo']), { lang, key: 'about-art' }),
    panel({ key: 'about', cls: 'about' },
      h('p', { class: 'about__tagline' }, appString(lang, 'about_tagline')),
      kvList([{ key: 'version', label: appString(lang, 'about_version'), value: build(), mono: true }]),
      h('p', { class: 'about__attr', lang: 'de' }, appString(lang, 'ui_attribution_wl')),
      h('p', { class: 'about__line' },
        outLink(LICENSE_URL, moreWords(lang, 'about.license'), lang, 'license'),
        h('span', { class: 'about__changed' }, moreWords(lang, 'about.changed'))),
      h('p', { class: 'about__line' }, moreWords(lang, 'about.oebb')),
      h('p', { class: 'about__line' }, moreWords(lang, 'about.privacy')),
      h('p', { class: 'about__line' }, moreWords(lang, 'about.60days')),
      outLink(WORKFLOW_URL, moreWords(lang, 'about.workflow'), lang, 'workflow'),
      outLink(REPO_URL, appString(lang, 'about_repo'), lang, 'repo')),
  ];
}

export const moreView: View = (state, ctx) => {
  const lang = ctx.lang;
  const now = ctx.now;
  return h('div', { class: 'page-e more' },
    h('h1', { key: 'h1', class: 'more__title', tabindex: '-1' }, appString(lang, 'nav_more')),
    sectionHeader({ key: 'health-h', title: appString(lang, 'more_health'), accent: 'mint' }),
    wlCard(state.health.wl, now, lang),
    oebbCard(state.health.oebb, state, now, lang),
    h('div', { key: 'refresh', class: 'actions' },
      h('button', { type: 'button', class: 'btn btn--primary', onclick: () => ctx.refresh() }, icon('refresh'), moreWords(lang, 'refresh'))),
    sectionHeader({ key: 'settings-h', title: appString(lang, 'more_settings'), accent: 'red' }),
    settings(ctx),
    sectionHeader({ key: 'about-h', title: appString(lang, 'more_about'), accent: 'cyan' }),
    about(ctx));
};
