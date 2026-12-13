// The style sheets have no layout engine in these tests, so the rules that keep words whole, keep the keyboard
// focus in view and keep light-palette text at 4.5:1 are checked as text, and the contrast is computed from the
// light tokens the way the browser mixes them.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { contrast } from '../ui/lineStyle';

const DIR = path.dirname(fileURLToPath(import.meta.url));
const css = (name: string): string => fs.readFileSync(path.join(DIR, name), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

/** The body of the `@media (prefers-color-scheme: light)` block of a sheet, or '' when it has none. */
function lightBlock(sheet: string): string {
  const at = sheet.indexOf('@media (prefers-color-scheme: light)');
  if (at < 0) return '';
  let depth = 0;
  const open = sheet.indexOf('{', at);
  for (let i = open; i < sheet.length; i++) {
    if (sheet[i] === '{') depth++;
    else if (sheet[i] === '}' && --depth === 0) return sheet.slice(open + 1, i);
  }
  return '';
}

/** The declarations of the first rule with exactly this selector, as a map. */
function decls(sheet: string, selector: string): Record<string, string> {
  const esc = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const m = new RegExp(`(?:^|[}\\s])${esc}\\s*\\{([^}]*)\\}`).exec(sheet);
  expect(m, selector).not.toBeNull();
  const out: Record<string, string> = {};
  for (const d of m![1]!.split(';')) {
    const c = d.indexOf(':');
    if (c > 0) out[d.slice(0, c).trim()] = d.slice(c + 1).trim().replace(/\s+/g, ' ');
  }
  return out;
}

const rgb = (h: string): number[] => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));
const hex = (c: number[]): string => '#' + c.map((v) => Math.round(v).toString(16).padStart(2, '0')).join('');
/** color-mix(in srgb, a p, b) and a colour at alpha p over an opaque background are the same sRGB mix. */
const mix = (a: string, b: string, p: number): string => hex(rgb(a).map((v, i) => v * p + rgb(b)[i]! * (1 - p)));

describe('words stay whole', () => {
  it('label/value lists: the label column is never narrower than its longest word', () => {
    const detail = css('detail.css');
    expect(decls(detail, '.page-e .kv__row')['grid-template-columns']).toBe('minmax(auto, 1fr) minmax(0, auto)');
    expect(decls(detail, '.page-e .kv__label')['overflow-wrap']).toBe('break-word');
  });

  it('the source names in Mehr and the "WL" of the top bar never split', () => {
    const more = css('more.css');
    expect(decls(more, '.more .source__head')['grid-template-columns']).toBe('auto minmax(auto, 1fr) minmax(0, auto)');
    expect(decls(more, '.more .source__name')['overflow-wrap']).toBe('break-word');
    expect(decls(css('shell.css'), '.topbar__source').flex).toBe('none');
  });

  it('the detail, report and Mehr column adds no second side margin to the 16 px of the page', () => {
    expect(decls(css('detail.css'), ':is(.detail, .report, .more).page-e').padding).toBe('4px 0 28px');
    expect(decls(css('shell.css'), '.app__main').padding).toMatch(/^10px 16px /);
  });
});

describe('keyboard focus stays in view (WCAG 2.4.11)', () => {
  it('scrolling to a focused element leaves room for the sticky top bar and the fixed navigation', () => {
    const html = decls(css('shell.css'), 'html');
    expect(html['scroll-padding-top']).toBe('calc(6rem + env(safe-area-inset-top))');
    expect(html['scroll-padding-bottom']).toBe('calc(5.5rem + env(safe-area-inset-bottom))');
  });
});

describe('light palette: text at 4.5:1', () => {
  const tokens = decls(lightBlock(css('tokens.css')), ':root');
  const token = (name: string): string => tokens[`--${name}`]!;
  const grounds = ['bg', 'surface', 'surface-high'].map(token);

  it('every feed type chip on its own 16 % tint, on the page, a card and a hovered card', () => {
    expect(decls(lightBlock(css('atoms.css')), '.type-chip').color).toBe('color-mix(in srgb, var(--tone) 80%, var(--text))');
    for (const tone of ['accent', 'warn', 'fresh', 'text-muted', 'accent-2', 'bad']) {
      for (const ground of grounds) {
        const back = mix(token(tone), ground, 0.16);
        const label = mix(token(tone), token('text'), 0.8);
        expect(contrast(label, back), `${tone} on ${ground}`).toBeGreaterThanOrEqual(4.5);
      }
    }
  });

  it('the banner link on the tinted banner', () => {
    expect(decls(lightBlock(css('shell.css')), '.banner__link').color).toBe('var(--text)');
    for (const tone of ['bad', 'warn']) {
      expect(contrast(token('text'), mix(token(tone), token('bg'), 0.12)), tone).toBeGreaterThanOrEqual(4.5);
    }
  });
});
