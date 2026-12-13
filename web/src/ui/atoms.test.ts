// The atoms: what they say to a screen reader, their classes and colours, and that they render as real elements.
import { describe, expect, it } from 'vitest';
import { findAll, h, textOf, type Freshness, type VNode } from '../contract';
import { fakeDocument } from '../../test/support/fakeDom';
import { render, SVG_NS } from './dom';
import * as A from './atoms';
import { ICON_PATHS, dotShape } from './icons';

const byClass = (n: VNode, cls: string): VNode[] => findAll(n, (x) => String(x.attrs.class ?? '').split(' ').includes(cls));

describe('icons', () => {
  it('are decorative 24 x 24 line drawings unless labelled', () => {
    const plain = A.icon('feed');
    expect(plain.tag).toBe('svg');
    expect(plain.attrs.viewBox).toBe('0 0 24 24');
    expect(plain.attrs['aria-hidden']).toBe('true');
    const labelled = A.icon('refresh', 'Aktualisieren');
    expect(labelled.attrs.role).toBe('img');
    expect(labelled.attrs['aria-label']).toBe('Aktualisieren');
    for (const name of ['now', 'feed', 'report', 'more', 'back', 'refresh', 'chevron', 'copy', 'phone', 'external', 'lift', 'escalator'] as const) {
      const paths = findAll(A.icon(name), (x) => x.tag === 'path');
      expect(paths.length, name).toBe(ICON_PATHS[name].length);
      for (const p of paths) expect(String(p.attrs.d), name).toMatch(/^M[\d.\s A-Z-]+$/);
    }
  });

  it('take the app paths of Icons.kt', () => {
    expect(ICON_PATHS.back[0]!.d).toBe('M19.5 12L5 12M11 6L5 12L11 18');
    expect(ICON_PATHS.chevron[0]!.d).toBe('M6.5 9.5L12 15L17.5 9.5');
    expect(ICON_PATHS.now[0]!.d).toBe('M3.5 12A8.5 8.5 0 1 1 20.5 12A8.5 8.5 0 1 1 3.5 12Z');
    expect(ICON_PATHS.feed[0]).toEqual({ kind: 'line', d: 'M6 4L6 20', width: 1.6 });
  });
});

describe('badges', () => {
  it('a line badge in its own colours; trams carry a border', () => {
    const u1 = A.lineBadge({ id: null, name: 'U1', type: null });
    expect(textOf(u1)).toBe('U1');
    expect(u1.attrs.style).toEqual({ '--badge-bg': '#e3000f', '--badge-fg': '#ffffff' });
    expect(u1.attrs.class).toBe('badge badge--md');
    const tram = A.lineBadge({ id: 118, name: '18', type: 'ptTram' }, 'sm');
    expect(tram.attrs.class).toBe('badge badge--sm badge--bordered');
    expect(tram.attrs.style).toEqual({ '--badge-bg': '#ffffff', '--badge-fg': '#e3000f', '--badge-border': '#e3000f' });
  });

  it('the operator chip stands in when a row names no line', () => {
    const lines = A.lineBadges([{ id: null, name: '13A', type: null }, { id: null, name: 'U2', type: null }], 'WL', 'de');
    expect(byClass(lines, 'badge').map(textOf)).toEqual(['13A', 'U2']);
    const oebb = A.lineBadges([], 'OEBB', 'de');
    expect(textOf(oebb)).toBe('ÖBB');
    // "WL" is read out as "Wiener Linien".
    const wl = A.operatorChip('WL', 'en');
    expect(textOf(wl)).toBe('WLWiener Linien');
    expect(findAll(wl, (x) => x.attrs['aria-hidden'] === 'true').map(textOf)).toEqual(['WL']);
    expect(byClass(wl, 'vh').map(textOf)).toEqual(['Wiener Linien']);
  });
});

describe('severity marks', () => {
  it('shape and colour plus the word, never colour alone', () => {
    for (const [s, de, en] of [['SEVERE', 'Schwer', 'Severe'], ['WARNING', 'Warnung', 'Warning'], ['INFO', 'Hinweis', 'Info']] as const) {
      const de1 = A.severityMark(s, 'de');
      expect(de1.attrs.class).toBe(`sev sev--${s.toLowerCase()}`);
      expect(byClass(de1, 'vh').map(textOf)).toEqual([de]);
      expect(textOf(A.severityMark(s, 'en'))).toBe(en);
      expect(byClass(de1, 'sev__shape')).toHaveLength(1);
      expect(byClass(de1, 'sev__cut')).toHaveLength(1);
    }
    expect(A.severityMark('INFO', 'de', 'sm').attrs.class).toBe('sev sev--info sev--sm');
    expect(A.severityMark('INFO', 'de', 'lg').attrs.class).toBe('sev sev--info sev--lg');
    // The three shapes differ.
    const shapes = (['SEVERE', 'WARNING', 'INFO'] as const).map((s) => byClass(A.severityMark(s, 'de'), 'sev__shape')[0]!.attrs.d);
    expect(new Set(shapes).size).toBe(3);
  });
});

describe('event chips', () => {
  it('carry the app word and its colour group; quiet rows take none', () => {
    expect(textOf(A.typeChip('NEW', 'de'))).toBe('NEU');
    expect(A.typeChip('NEW', 'de').attrs.class).toBe('type-chip type-chip--accent');
    expect(A.typeChip('UPDATED', 'en').attrs.class).toBe('type-chip type-chip--warn');
    expect(A.typeChip('ENDED', 'en').attrs.class).toBe('type-chip type-chip--fresh');
    expect(A.typeChip('BASELINE', 'en').attrs.class).toBe('type-chip type-chip--accent2');
    expect(A.typeChip('SOURCE_DOWN', 'en').attrs.class).toBe('type-chip type-chip--bad');
    expect(A.typeChip('MISSED', 'en').attrs.class).toBe('type-chip type-chip--muted');
    expect(A.typeChip('NEW', 'de', { quiet: true }).attrs.class).toBe('type-chip type-chip--quiet');
  });
});

describe('the freshness dot', () => {
  it('only FRESH is a filled dot', () => {
    const all: Freshness[] = ['FRESH', 'DELAYED', 'STALE', 'PARTIAL', 'REFUSED', 'NO_ANSWER', 'NO_DATA_YET', 'JOB_STOPPED', 'LOAD_FAILED', 'BLOCKED', 'OFF'];
    const shapes = Object.fromEntries(all.map((f) => [f, dotShape(f)]));
    expect(shapes).toEqual({
      FRESH: 'dot', DELAYED: 'ring', STALE: 'ring', PARTIAL: 'ring', NO_DATA_YET: 'faint-ring',
      REFUSED: 'cross', NO_ANSWER: 'cross', JOB_STOPPED: 'cross', LOAD_FAILED: 'cross', BLOCKED: 'cross', OFF: 'dash',
    });
    for (const f of all) {
      const dot = A.freshnessDot(f);
      expect(dot.attrs['aria-hidden']).toBe('true');
      expect(String(dot.attrs.class)).toContain(`fdot--${dotShape(f)}`);
      expect(byClass(dot, 'fdot__fill').length > 0, f).toBe(f === 'FRESH');
    }
  });
});

describe('section headers', () => {
  it('a folding header is a button inside the heading, with aria-expanded and a chevron', () => {
    let toggled = 0;
    const open = A.sectionHeader({ title: 'Störungen', count: 6, accent: 'red', open: true, onToggle: () => toggled++, key: 'h-NOW' });
    expect(open.tag).toBe('h2');
    expect(open.attrs.key).toBe('h-NOW');
    const button = findAll(open, (x) => x.tag === 'button')[0]!;
    expect(button.attrs['aria-expanded']).toBe(true);
    (button.attrs.onclick as () => void)();
    expect(toggled).toBe(1);
    expect(textOf(open)).toBe('Störungen6');
    expect(byClass(open, 'section-header__rule--red')).toHaveLength(1);
    const closed = A.sectionHeader({ title: 'Aufzüge', count: 0, accent: 'cyan', open: false, onToggle: () => {} });
    expect(String(closed.attrs.class)).toContain('section-header--closed');
    expect(findAll(closed, (x) => x.tag === 'button')[0]!.attrs['aria-expanded']).toBe(false);
    const fixed = A.sectionHeader({ title: 'Betroffene Linien', accent: 'steel' });
    expect(findAll(fixed, (x) => x.tag === 'button')).toHaveLength(0);
    expect(byClass(fixed, 'section-header__count')).toHaveLength(0);
    expect(byClass(fixed, 'section-header__chevron')).toHaveLength(0);
  });
});

describe('cards, chips, tags, times', () => {
  it('a card is a link, a button-like element, or plain; with the severity bar class', () => {
    const link = A.card({ key: 'r1', severity: 'WARNING', href: '#/i/x' }, 'Titel');
    expect(link.tag).toBe('a');
    expect(link.attrs.href).toBe('#/i/x');
    expect(link.attrs.class).toBe('card card--warning card--action');
    let runs = 0;
    const button = A.card({ onclick: () => runs++, quiet: true }, 'x');
    expect(button.attrs.role).toBe('button');
    expect(button.attrs.tabindex).toBe('0');
    const key = button.attrs.onkeydown as (e: { key: string; preventDefault(): void }) => void;
    key({ key: 'Enter', preventDefault() {} });
    key({ key: ' ', preventDefault() {} });
    key({ key: 'a', preventDefault() {} });
    expect(runs).toBe(2);
    expect(A.card({}, 'x').attrs.class).toBe('card');
  });

  it('a chip says whether it is selected', () => {
    const c = A.chip({ text: 'Alle', selected: true, onclick: () => {} });
    expect(c.tag).toBe('button');
    expect(c.attrs['aria-pressed']).toBe(true);
    expect(A.chip({ text: 'Geplant' }).attrs['aria-pressed']).toBe(false);
    expect(textOf(c)).toBe('Alle');
  });

  it('tags and times', () => {
    expect(A.tag('berührt Wien', 'accent2').attrs.class).toBe('tag tag--accent2');
    expect(A.tag('Aktiv').attrs.class).toBe('tag');
    const t = A.timeEl(Date.parse('2026-12-12T16:57:38+01:00'), '16:57');
    expect(t.tag).toBe('time');
    expect(t.attrs.datetime).toBe('2026-12-12T15:57:38.000Z');
    expect(textOf(t)).toBe('16:57');
  });
});

describe('atoms in the page', () => {
  it('render as real elements: svg in its namespace, styles through the CSSOM', () => {
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    render(root, h('div', null,
      A.lineBadges([{ id: null, name: 'U6', type: null }], 'WL', 'de'),
      A.severityMark('SEVERE', 'de'),
      A.freshnessDot('FRESH'),
      A.sectionHeader({ title: 'Geplant', count: 2, accent: 'amber', open: true, onToggle: () => {} }),
      A.icon('more')));
    const badge = root.querySelector<HTMLElement>('.badge')!;
    expect(badge.style.getPropertyValue('--badge-bg')).toBe('#9c6a38');
    expect(badge.hasAttribute('style')).toBe(false);
    for (const svg of root.querySelectorAll('svg')) expect(svg.namespaceURI).toBe(SVG_NS);
    expect(root.querySelector('.sev path')!.namespaceURI).toBe(SVG_NS);
    expect(root.querySelector('button.section-header__button')!.getAttribute('aria-expanded')).toBe('true');
    expect(root.querySelector('.vh')!.textContent).toBe('Schwer');
  });
});
