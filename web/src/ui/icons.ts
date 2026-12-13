// The icons of the site, 24 x 24, line style: the paths of the app's Icons.kt (now, feed, more, back, chevron,
// lift, escalator, external) and, drawn the same way, the ones only the site needs (report, refresh, copy, phone).
// Plus the severity marks of the app's Common.kt (SeverityMark) and the freshness dot of website.md 5.9.
import type { Freshness, Severity } from '../contract';

/** One path: a stroke ([width] in viewport units, round caps and joins) or a filled shape. */
export interface IconPath { kind: 'line' | 'fill'; d: string; width?: number }

/** A circle as two arcs, as the app's PathBuilder.circle. */
const circle = (cx: number, cy: number, r: number): string =>
  `M${cx - r} ${cy}A${r} ${r} 0 1 1 ${cx + r} ${cy}A${r} ${r} 0 1 1 ${cx - r} ${cy}Z`;

const line = (d: string, width = 2): IconPath => ({ kind: 'line', d, width });
const fill = (d: string): IconPath => ({ kind: 'fill', d });

export const ICON_PATHS = {
  now: [
    line(circle(12, 12, 8.5)),
    line('M12 12L17.6 6.4'),
    line('M12 7.2A4.8 4.8 0 0 0 7.2 12', 1.6),
    fill(circle(12, 12, 2.1)),
  ],
  feed: [
    line('M6 4L6 20', 1.6),
    fill(circle(6, 6.5, 2.2) + circle(6, 12, 2.2) + circle(6, 17.5, 2.2)),
    line('M11 6.5L20 6.5M11 12L18 12M11 17.5L19 17.5'),
  ],
  more: [
    line('M4 7L20 7M4 12L20 12M4 17L20 17'),
    fill(circle(15, 7, 2.4) + circle(8.5, 12, 2.4) + circle(13.5, 17, 2.4)),
  ],
  back: [line('M19.5 12L5 12M11 6L5 12L11 18')],
  chevron: [line('M6.5 9.5L12 15L17.5 9.5')],
  lift: [
    line('M6 3.5L18 3.5L18 20.5L6 20.5Z', 1.8),
    fill('M9 10L12 6.5L15 10ZM9 14L12 17.5L15 14Z'),
  ],
  escalator: [
    line('M3.5 19L8 19L16 7L20.5 7'),
    line('M8 15.5L14 6.5', 1.4),
    fill(circle(16.5, 4, 1.6)),
  ],
  external: [line('M13 4.5L19.5 4.5L19.5 11M19.5 4.5L11 13M17 14L17 19.5L4.5 19.5L4.5 7L10 7', 1.8)],
  // Site only, in the same hand: a speech bubble with an exclamation mark, a circular arrow, two sheets, a handset.
  report: [
    line('M5.5 4.5L18.5 4.5A2 2 0 0 1 20.5 6.5L20.5 14.5A2 2 0 0 1 18.5 16.5L11 16.5L6.5 20L6.5 16.5L5.5 16.5A2 2 0 0 1 3.5 14.5L3.5 6.5A2 2 0 0 1 5.5 4.5Z', 1.8),
    line('M12 7.8L12 11'),
    fill(circle(12, 13.6, 1.15)),
  ],
  refresh: [
    line('M19.5 12A7.5 7.5 0 1 1 17.3 6.7'),
    line('M18.2 2.9L18.2 7.4L13.7 7.4'),
  ],
  copy: [
    line('M9.5 8.5L18 8.5A1.5 1.5 0 0 1 19.5 10L19.5 18.5A1.5 1.5 0 0 1 18 20L9.5 20A1.5 1.5 0 0 1 8 18.5L8 10A1.5 1.5 0 0 1 9.5 8.5Z', 1.8),
    line('M4.5 15.5L4.5 5.5A1.5 1.5 0 0 1 6 4L15.5 4', 1.8),
  ],
  phone: [
    line('M6.8 3.8L9.3 3.6L10.8 7.6L8.9 9.1C9.9 11.4 11.8 13.4 14.6 15L16.3 13.3L20.3 14.8L20.2 17.3C20.1 18.9 18.8 20.2 17.2 20.1C10.3 19.6 4.5 13.8 3.9 6.9C3.8 5.2 5.1 3.9 6.8 3.8Z', 1.8),
  ],
} satisfies Record<string, IconPath[]>;

export type IconId = keyof typeof ICON_PATHS;

/**
 * The severity marks, in a 100 x 100 box: shape and colour, never colour alone. Severe = octagon with a bar
 * ("does not run"), warning = triangle with a stroke and a dot, info = disc with a dot. The cut-outs take the page
 * background, as in the app.
 */
const K = 29.29;
export const SEVERITY_SHAPES: Record<Severity, { shape: string; cut: string }> = {
  SEVERE: {
    shape: `M${K} 0L${100 - K} 0L100 ${K}L100 ${100 - K}L${100 - K} 100L${K} 100L0 ${100 - K}L0 ${K}Z`,
    cut: 'M22 42L78 42L78 58L22 58Z',
  },
  WARNING: {
    shape: 'M50 4L100 94L0 94Z',
    cut: 'M44 36L56 36L56 66L44 66ZM44 72L56 72L56 83L44 83Z',
  },
  INFO: {
    shape: circle(50, 50, 50),
    cut: circle(50, 50, 12),
  },
};

/** The freshness dot (5.9): filled dot only when FRESH, ring when old or incomplete, cross when failing, dash when off. */
export type DotShape = 'dot' | 'ring' | 'faint-ring' | 'cross' | 'dash';
export function dotShape(f: Freshness): DotShape {
  switch (f) {
    case 'FRESH': return 'dot';
    case 'DELAYED':
    case 'STALE':
    case 'PARTIAL': return 'ring';
    case 'NO_DATA_YET': return 'faint-ring';
    case 'REFUSED':
    case 'NO_ANSWER':
    case 'LOAD_FAILED':
    case 'BLOCKED':
    case 'JOB_STOPPED': return 'cross';
    case 'OFF': return 'dash';
  }
}
