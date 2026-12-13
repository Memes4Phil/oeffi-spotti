// Line badges in the real line colours, port of the app's LineStyle.kt, plus Board.LINE_ORDER.
// Every label keeps a contrast of at least 4.5:1 against its badge: white where white reaches it, otherwise the
// app's near-black, and where neither does the badge is darkened in small steps until white does.
import type { LineRef, Operator } from '../contract';

export type LineKind = 'METRO' | 'TRAM' | 'BUS' | 'NIGHT' | 'SBAHN' | 'BADNER' | 'OTHER';
/** Colours as "#rrggbb"; [border] is set where the badge would vanish on a light surface. */
export interface BadgeColors { background: string; label: string; border: string | null }

export const WHITE = 0xffffff;
export const INK = 0x0b0f14;
export const MIN_CONTRAST = 4.5;

const METRO: Readonly<Record<string, number>> = {
  U1: 0xe3000f,
  U2: 0xa05eb5,
  U3: 0xef7c00,
  U4: 0x00963f,
  U5: 0x008f95,
  U6: 0x9c6a38,
};
export const METRO_OTHER = 0x5a6573;
export const TRAM_RED = 0xe3000f;
export const BUS_BLUE = 0x173f7a;
export const NIGHT_BLUE = 0x0e2550;
export const SBAHN_BLUE = 0x0089c4;
export const BADNER_BLUE = 0x1d4f9c;
export const OEBB_RED = 0xe2002a;
export const OTHER_GREY = 0x3a4654;

const U = /^U[0-9]+$/;
const NIGHT = /^N[0-9]+[A-Z]?$/;
const BUS = /^[0-9]+[A-Z]$/;
const TRAM = /^([0-9]+|[A-Z])$/;
const S = /^S[0-9]+$/;

/** "#rrggbb" of 0xRRGGBB. */
export function hex(rgb: number): string {
  return '#' + (rgb & 0xffffff).toString(16).padStart(6, '0');
}

/** 0xRRGGBB of "#rrggbb". */
export function rgbOf(color: string): number {
  return parseInt(color.replace(/^#/, '').slice(0, 6), 16);
}

/** The source's line type first, then the shape of the name ("U2", "13A", "N25", "71", "O", "S45", "WLB"). */
export function lineKind(line: LineRef): LineKind {
  switch (line.type) {
    case 'ptMetro': return 'METRO';
    case 'ptTram': return 'TRAM';
    case 'ptBusCity': return 'BUS';
    case 'ptBusNight': return 'NIGHT';
    case 'ptTrainS': return 'SBAHN';
  }
  const n = line.name.trim().toUpperCase();
  if (U.test(n)) return 'METRO';
  if (NIGHT.test(n)) return 'NIGHT';
  if (BUS.test(n)) return 'BUS';
  if (n === 'WLB' || n.includes('BADNER')) return 'BADNER';
  if (S.test(n)) return 'SBAHN';
  if (TRAM.test(n)) return 'TRAM';
  if (line.type != null && line.type.toUpperCase().includes('WLB')) return 'BADNER';
  return 'OTHER';
}

const tram = (): BadgeColors => ({ background: hex(WHITE), label: hex(TRAM_RED), border: hex(TRAM_RED) });

export function badgeColors(line: LineRef): BadgeColors {
  switch (lineKind(line)) {
    case 'METRO': return readable(METRO[line.name.trim().toUpperCase()] ?? METRO_OTHER);
    case 'TRAM': return tram();
    case 'BUS': return readable(BUS_BLUE);
    case 'NIGHT': return readable(NIGHT_BLUE);
    case 'SBAHN': return readable(SBAHN_BLUE);
    case 'BADNER': return readable(BADNER_BLUE);
    case 'OTHER': return readable(OTHER_GREY);
  }
}

/** The operator chip: ÖBB in ÖBB red; Wiener Linien in the tram style. */
export function operatorColors(op: Operator): BadgeColors {
  return op === 'OEBB' ? readable(OEBB_RED) : tram();
}

/** A label colour with at least 4.5:1 on [background], darkening the background only if needed. */
export function readable(background: number): BadgeColors {
  let bg = background;
  for (let i = 0; i < 40; i++) {
    if (contrastRgb(WHITE, bg) >= MIN_CONTRAST) return { background: hex(bg), label: hex(WHITE), border: null };
    if (bg === background && contrastRgb(INK, bg) >= MIN_CONTRAST) return { background: hex(bg), label: hex(INK), border: null };
    bg = darken(bg, 0.97);
  }
  return { background: hex(bg), label: hex(WHITE), border: null };
}

function darken(rgb: number, f: number): number {
  const r = Math.trunc(((rgb >> 16) & 0xff) * f);
  const g = Math.trunc(((rgb >> 8) & 0xff) * f);
  const b = Math.trunc((rgb & 0xff) * f);
  return (r << 16) | (g << 8) | b;
}

/** WCAG relative luminance of 0xRRGGBB. */
export function luminance(rgb: number): number {
  const lin = (c: number): number => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * lin((rgb >> 16) & 0xff) + 0.7152 * lin((rgb >> 8) & 0xff) + 0.0722 * lin(rgb & 0xff);
}

function contrastRgb(a: number, b: number): number {
  const la = luminance(a);
  const lb = luminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

/** WCAG contrast ratio of two "#rrggbb" colours, 1 to 21. */
export function contrast(a: string, b: string): number {
  return contrastRgb(rgbOf(a), rgbOf(b));
}

const U_LINE = /^U([0-9]+)$/;
const NUMBERED = /^([0-9]+)([A-Z]?)$/;
const LETTER = /^[A-Z]$/;
const NIGHT_LINE = /^N([0-9]+)$/;

function lineGroup(name: string): number {
  if (U_LINE.test(name)) return 0;
  if (NUMBERED.test(name)) return 1;
  if (LETTER.test(name)) return 2;
  if (NIGHT_LINE.test(name)) return 3;
  return 4;
}

function lineNumber(name: string): number {
  const m = U_LINE.exec(name) ?? NUMBERED.exec(name) ?? NIGHT_LINE.exec(name);
  const n = m ? Number.parseInt(m[1]!, 10) : 0;
  return Number.isFinite(n) && n <= 0x7fffffff ? n : 0;
}

/** Board.LINE_ORDER: U1 to U6, then numbered lines by number, then letter lines, then night lines, then the rest. */
export function lineOrder(a: LineRef, b: LineRef): number {
  const g = lineGroup(a.name) - lineGroup(b.name);
  if (g !== 0) return g;
  const n = lineNumber(a.name) - lineNumber(b.name);
  if (n !== 0) return n;
  return a.name < b.name ? -1 : a.name > b.name ? 1 : 0;
}
