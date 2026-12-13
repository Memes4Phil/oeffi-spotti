// The small pieces every page is made of, after the app's Common.kt and FeedScreen.kt: line badges, the operator
// chip, severity marks, event chips, the freshness dot, section headers, cards, filter chips, tags and times.
import '../styles/atoms.css';
import { h, type Child, type FeedType, type Freshness, type Lang, type LineRef, type Operator, type Severity, type VNode } from '../contract';
import { appString } from '../i18n/strings';
import { ICON_PATHS, SEVERITY_SHAPES, dotShape, type IconId } from './icons';
import * as labels from './labels';
import { badgeColors, operatorColors, type BadgeColors } from './lineStyle';

export type Accent = 'red' | 'amber' | 'cyan' | 'steel' | 'mint';
/** The icons; 'lift' and 'escalator' are the station icons of the app's lift and escalator cards. */
export type IconName = IconId;

/** Visually hidden text for screen readers. */
export function vh(text: string): VNode {
  return h('span', { class: 'vh' }, text);
}

/** An icon from icons.ts in the current text colour; decorative unless [label] is given. */
export function icon(name: IconName, label?: string): VNode {
  const paths = ICON_PATHS[name].map((p) =>
    p.kind === 'line'
      ? h('path', { d: p.d, fill: 'none', stroke: 'currentColor', 'stroke-width': String(p.width ?? 2), 'stroke-linecap': 'round', 'stroke-linejoin': 'round' })
      : h('path', { d: p.d, fill: 'currentColor' }),
  );
  const a11y = label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': 'true' };
  return h('svg', { class: `icon icon--${name}`, viewBox: '0 0 24 24', width: '24', height: '24', focusable: 'false', ...a11y }, paths);
}

function badge(content: Child, colors: BadgeColors, size: 'sm' | 'md'): VNode {
  const style: Record<string, string> = { '--badge-bg': colors.background, '--badge-fg': colors.label };
  if (colors.border) style['--badge-border'] = colors.border;
  return h('span', { class: `badge badge--${size}${colors.border ? ' badge--bordered' : ''}`, style }, content);
}

/** A line badge in the line's own colour, label at 4.5:1 or better. */
export function lineBadge(line: LineRef, size: 'sm' | 'md' = 'md'): VNode {
  return badge(line.name, badgeColors(line), size);
}

/** The operator chip: "ÖBB" in ÖBB red, "WL" in the tram style (read out as "Wiener Linien"). */
export function operatorChip(op: Operator, lang: Lang, size: 'sm' | 'md' = 'md'): VNode {
  const short = appString(lang, op === 'OEBB' ? 'source_oebb_short' : 'source_wl_short');
  const full = labels.operator(op, lang);
  const content = short === full ? short : [h('span', { 'aria-hidden': 'true' }, short), vh(full)];
  return badge(content, operatorColors(op), size);
}

/** Line badges that wrap; the operator chip when the row names no line. */
export function lineBadges(lines: readonly LineRef[], operator: Operator, lang: Lang, size: 'sm' | 'md' = 'md'): VNode {
  return h('span', { class: 'badges' }, lines.length ? lines.map((l) => lineBadge(l, size)) : operatorChip(operator, lang, size));
}

/**
 * The severity mark: shape and colour, never colour alone, with the word for screen readers. Sizes as in the app:
 * 'sm' 13 px (line chips, folded rows), 'md' 16 px, 'lg' 17 px (board rows).
 */
export function severityMark(s: Severity, lang: Lang, size: 'sm' | 'md' | 'lg' = 'md'): VNode {
  const shape = SEVERITY_SHAPES[s];
  return h('span', { class: `sev sev--${s.toLowerCase()}${size === 'md' ? '' : ` sev--${size}`}` },
    h('svg', { class: 'sev__svg', viewBox: '0 0 100 100', focusable: 'false', 'aria-hidden': 'true' },
      h('path', { class: 'sev__shape', d: shape.shape }),
      h('path', { class: 'sev__cut', d: shape.cut })),
    vh(labels.severity(s, lang)));
}

/** The colour group of an event chip, as the app's feedColor. */
export function feedTone(t: FeedType): 'accent' | 'warn' | 'fresh' | 'muted' | 'accent2' | 'bad' {
  switch (t) {
    case 'NEW':
    case 'REOPENED': return 'accent';
    case 'UPDATED':
    case 'STARTED': return 'warn';
    case 'ENDED': return 'fresh';
    case 'MISSED': return 'muted';
    case 'BASELINE':
    case 'SOURCE_BACK': return 'accent2';
    case 'SOURCE_DOWN': return 'bad';
  }
}

/** The event chip: NEU, GEÄNDERT, BEENDET …; quiet rows (lifts) take no accent colour. */
export function typeChip(t: FeedType, lang: Lang, o: { quiet?: boolean } = {}): VNode {
  return h('span', { class: `type-chip type-chip--${o.quiet ? 'quiet' : feedTone(t)}` }, labels.feedType(t, lang));
}

/** The freshness dot: a filled dot only when FRESH, a ring when old or incomplete, a cross when failing, a dash when off. */
export function freshnessDot(f: Freshness): VNode {
  const shape = dotShape(f);
  let body: VNode[];
  switch (shape) {
    case 'dot': body = [h('circle', { class: 'fdot__halo', cx: '6', cy: '6', r: '6' }), h('circle', { class: 'fdot__fill', cx: '6', cy: '6', r: '3.72' })]; break;
    case 'ring': body = [h('circle', { class: 'fdot__ring', cx: '6', cy: '6', r: '4.68', 'stroke-width': '2.52', fill: 'none' })]; break;
    case 'faint-ring': body = [h('circle', { class: 'fdot__ring', cx: '6', cy: '6', r: '4.68', 'stroke-width': '1.8', fill: 'none' })]; break;
    case 'cross': body = [h('path', { class: 'fdot__cross', d: 'M2.2 2.2L9.8 9.8M9.8 2.2L2.2 9.8', 'stroke-width': '2.4', 'stroke-linecap': 'round', fill: 'none' })]; break;
    case 'dash': body = [h('path', { class: 'fdot__dash', d: 'M2 6L10 6', 'stroke-width': '2.4', 'stroke-linecap': 'round', fill: 'none' })]; break;
  }
  return h('svg', { class: `fdot fdot--${shape} fdot--${f.toLowerCase()}`, viewBox: '0 0 12 12', width: '12', height: '12', focusable: 'false', 'aria-hidden': 'true' }, body);
}

/**
 * A section header: the title in spaced capitals, the count in a pill, a short rule in one of the art's gradients,
 * and a chevron when it folds. A folding header is a button inside the heading, with aria-expanded.
 */
export function sectionHeader(o: { title: string; count?: number | null; accent: Accent; open?: boolean; onToggle?: () => void; key?: string }): VNode {
  const inner: Child[] = [
    h('span', { class: 'section-header__title' }, o.title),
    o.count != null ? h('span', { class: 'section-header__count' }, String(o.count)) : null,
    o.onToggle ? h('span', { class: 'section-header__chevron' }, icon('chevron')) : null,
  ];
  const rule = h('span', { class: `section-header__rule section-header__rule--${o.accent}`, 'aria-hidden': 'true' });
  const open = o.open ?? true;
  const cls = `section-header${o.onToggle ? ` section-header--toggle${open ? '' : ' section-header--closed'}` : ''}`;
  if (!o.onToggle) {
    return h('h2', { key: o.key, class: cls },
      h('span', { class: 'section-header__static' }, h('span', { class: 'section-header__row' }, inner), rule));
  }
  return h('h2', { key: o.key, class: cls },
    h('button', { type: 'button', class: 'section-header__button', 'aria-expanded': open, onclick: o.onToggle },
      h('span', { class: 'section-header__row' }, inner), rule));
}

/**
 * A surface card with a left bar in the severity colour. With [href] it is a link; with [onclick] a button-like
 * element (Enter and Space work); [quiet] is the smaller lift style without accent.
 */
export function card(o: { key?: string; severity?: Severity | null; quiet?: boolean; href?: string; onclick?: () => void }, ...children: Child[]): VNode {
  const cls = ['card'];
  if (o.severity) cls.push(`card--${o.severity.toLowerCase()}`);
  if (o.quiet) cls.push('card--quiet');
  if (o.href || o.onclick) cls.push('card--action');
  const body = h('div', { class: 'card__body' }, children);
  if (o.href) return h('a', { key: o.key, class: cls.join(' '), href: o.href, onclick: o.onclick }, body);
  if (o.onclick) {
    const run = o.onclick;
    return h('div', {
      key: o.key, class: cls.join(' '), role: 'button', tabindex: '0', onclick: run,
      onkeydown: (ev: KeyboardEvent) => {
        if (ev.key === 'Enter' || ev.key === ' ') {
          ev.preventDefault();
          run();
        }
      },
    }, body);
  }
  return h('div', { key: o.key, class: cls.join(' ') }, body);
}

/** A filter chip: a 48 px target around the app's pill; aria-pressed tells whether it is selected. */
export function chip(o: { text: string; selected?: boolean; onclick?: () => void; key?: string; lang?: Lang }): VNode {
  return h('button', { key: o.key, type: 'button', class: `chip${o.selected ? ' chip--selected' : ''}`, 'aria-pressed': Boolean(o.selected), onclick: o.onclick },
    h('span', { class: 'chip__pill', lang: o.lang }, o.text));
}

/** A small capsule tag ("berührt Wien" in accent2, "Aktiv" muted). */
export function tag(text: string, tone: 'muted' | 'accent2' | 'warn' | 'bad' | 'fresh' = 'muted'): VNode {
  return h('span', { class: tone === 'muted' ? 'tag' : `tag tag--${tone}` }, text);
}

/** A time in tabular digits with its machine-readable instant. */
export function timeEl(ms: number, text: string): VNode {
  return h('time', { datetime: new Date(ms).toISOString() }, text);
}
