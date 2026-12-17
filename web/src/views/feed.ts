// Feed (website.md 5.4), like the app's FeedScreen.kt: what would have been notifications, newest first, with day
// separators, one header over the catch-up entries of one poll, the divider at the last visit, the filter chips,
// and at the end the link to the older history and the attribution. Pure: (state, ctx) => VNode.
import '../styles/feed.css';
import { DATA_HISTORY_URL, h, hrefOf, type Child, type FeedFilter, type View, type ViewContext, type VNode } from '../contract';
import { kit } from '../i18n/kit';
import { feedWords } from '../i18n/site-feed';
import { appString } from '../i18n/strings';
import { chip, feedTone, icon, lineBadges, operatorChip, severityMark, timeEl, typeChip, vh } from '../ui/atoms';
import { feedItems, type FeedItem } from '../ui/feedItems';
import { feedMatches, feedRows, type FeedRow } from '../ui/feedView';
import * as labels from '../ui/labels';
import { attribution } from './now';

/** The chips in screen order with the app's words: Alle / Störungen / Geplant / Aufzüge. */
const CHIPS: readonly { filter: FeedFilter; label: string }[] = [
  { filter: 'ALL', label: 'feed_filter_all' },
  { filter: 'DISRUPTIONS', label: 'feed_filter_disruptions' },
  { filter: 'PLANNED', label: 'feed_filter_planned' },
  { filter: 'FACILITIES', label: 'feed_filter_lifts' },
];

/** The filter shown: the route's, else the stored setting. */
export function feedFilterOf(ctx: ViewContext): FeedFilter {
  return ctx.route.name === 'feed' && ctx.route.filter ? ctx.route.filter : ctx.settings.feedFilter;
}

export const feedView: View = (state, ctx) => {
  const lang = ctx.lang;
  const filter = feedFilterOf(ctx);
  const rows = feedRows(state.events.filter((e) => feedMatches(filter, e)));
  const items = feedItems(rows, { now: ctx.now, lang, lastVisitAt: state.lastVisitAt });
  return h('div', { key: 'feed', class: 'page page--feed' },
    h('h1', { key: 'h1', class: 'feed__title', tabindex: '-1' }, appString(lang, 'nav_feed')),
    h('div', { key: 'chips', class: 'feed__chips', role: 'group', 'aria-label': feedWords(lang, 'filters') },
      CHIPS.map((c) => chip({
        key: c.filter,
        text: appString(lang, c.label),
        selected: c.filter === filter,
        onclick: () => choose(ctx, c.filter),
      }))),
    items.length
      ? h('div', { key: 'list', class: 'feed__list' }, items.map((it) => item(it, ctx)))
      : h('p', { key: 'empty', class: 'feed__empty' }, appString(lang, 'feed_empty')),
    h('p', { key: 'older', class: 'feed__older' },
      h('a', { href: DATA_HISTORY_URL, target: '_blank', rel: 'noopener noreferrer' },
        feedWords(lang, 'older'), ' ', icon('external'), vh(`(${kit(lang, 'ui.external')})`))),
    attribution(ctx),
  );
};

/** A chip stores the choice; a route that names a filter follows it, so that the address stays true. */
function choose(ctx: ViewContext, f: FeedFilter): void {
  ctx.setSetting('feedFilter', f);
  if (ctx.route.name === 'feed' && ctx.route.filter != null && ctx.route.filter !== f) ctx.navigate({ name: 'feed', filter: f });
}

function item(it: FeedItem, ctx: ViewContext): VNode {
  switch (it.kind) {
    case 'day': return h('h2', { key: it.key, class: 'feed-day' }, h('span', { class: 'feed-day__label' }, it.label));
    case 'catchUp': return h('h3', { key: it.key, class: 'feed-catchup tnum' }, it.label);
    case 'visit': return h('p', { key: it.key, class: 'feed-visit' }, h('span', { class: 'feed-visit__label' }, it.label));
    case 'row': return row(it, ctx);
  }
}

/**
 * One feed row: time, a node on the rail, the event chip, line badges, headline, and a second line for what changed
 * or when it ended. Lift entries are quiet: smaller, no accent. A row of one incident opens its detail.
 */
function row(it: Extract<FeedItem, { kind: 'row' }>, ctx: ViewContext): VNode {
  const r: FeedRow = it.row;
  const lang = ctx.lang;
  const tone = it.quiet ? 'quiet' : feedTone(r.type);
  const badges: Child = r.lines.length
    ? lineBadges(r.lines.map((name) => ({ id: null, name, type: null })), r.operator ?? 'WL', lang, 'sm')
    : r.operator === 'OEBB' ? operatorChip('OEBB', lang, 'sm') : null;
  const body: Child[] = [
    h('span', { class: 'feed-row__time tnum' }, it.time != null ? timeEl(r.at, it.time) : null),
    h('span', { class: `feed-row__rail feed-row__rail--${tone}`, 'aria-hidden': 'true' }, h('span', { class: 'feed-row__node' })),
    h('span', { class: 'feed-row__body' },
      h('span', { class: 'feed-row__top' },
        typeChip(r.type, lang, { quiet: it.quiet }),
        badges,
        r.severity != null && !it.quiet ? h('span', { class: 'feed-row__sev' }, severityMark(r.severity, lang, 'sm')) : null),
      h('span', { class: 'feed-row__headline', lang: it.headline === r.title ? 'de' : undefined }, it.headline),
      it.detail != null ? h('span', { class: 'feed-row__detail tnum' }, it.detail) : null,
      !it.quiet && r.type === 'ENDED' && r.evidence != null
        ? h('span', { class: 'feed-row__evidence' }, labels.evidence(r.evidence, lang))
        : null),
  ];
  const cls = `feed-row${it.quiet ? ' feed-row--quiet' : ''}${it.inCatchUp ? ' feed-row--catchup' : ''}`;
  if (r.incidentId != null) return h('a', { key: it.key, class: `${cls} feed-row--link`, href: hrefOf({ name: 'incident', id: r.incidentId }) }, body);
  return h('div', { key: it.key, class: cls }, body);
}
