// Port of the app's LineStyleTest, plus every line name of the golden incidents at 4.5:1 and Board.LINE_ORDER.
import { describe, expect, it } from 'vitest';
import type { IncidentJson, LineRef, Operator } from '../contract';
import { golden, trackedScenarios } from '../../test/support/golden';
import { badgeColors, contrast, lineKind, lineOrder, luminance, operatorColors, readable } from './lineStyle';

const line = (name: string, type: string | null = null): LineRef => ({ id: null, name, type });


describe('LineStyle, as the app', () => {
  it('classifies lines by type, then by name', () => {
    expect(lineKind(line('U2'))).toBe('METRO');
    expect(lineKind(line('U6', 'ptMetro'))).toBe('METRO');
    expect(lineKind(line('31', 'ptTram'))).toBe('TRAM');
    expect(lineKind(line('71'))).toBe('TRAM');
    expect(lineKind(line('O'))).toBe('TRAM');
    expect(lineKind(line('13A'))).toBe('BUS');
    expect(lineKind(line('95A', 'ptBusCity'))).toBe('BUS');
    expect(lineKind(line('N25'))).toBe('NIGHT');
    expect(lineKind(line('S45'))).toBe('SBAHN');
    expect(lineKind(line('WLB'))).toBe('BADNER');
    expect(lineKind(line('VAL'))).toBe('OTHER');
    // The source's type wins over the shape of the name.
    expect(lineKind(line('60', 'ptBusCity'))).toBe('BUS');
    expect(lineKind(line('S1', 'ptTrainS'))).toBe('SBAHN');
    expect(lineKind(line(' u4 '))).toBe('METRO');
  });

  it('every badge label keeps a contrast of at least 4.5:1', () => {
    for (const name of ['U1', 'U2', 'U3', 'U4', 'U5', 'U6', 'U9', '1', 'O', '13A', 'N25', 'S45', 'WLB', 'VAL']) {
      const c = badgeColors(line(name));
      expect(contrast(c.background, c.label), name).toBeGreaterThanOrEqual(4.5);
    }
    for (const op of ['WL', 'OEBB'] as Operator[]) {
      const c = operatorColors(op);
      expect(contrast(c.background, c.label), op).toBeGreaterThanOrEqual(4.5);
    }
    // The real line colours stay where they allow a readable label.
    expect(badgeColors(line('U1'))).toEqual({ background: '#e3000f', label: '#ffffff', border: null });
    expect(badgeColors(line('U3')).background).toBe('#ef7c00');
    expect(badgeColors(line('U6')).background).toBe('#9c6a38');
    // Trams: red on white, with a red border.
    expect(badgeColors(line('31'))).toEqual({ background: '#ffffff', label: '#e3000f', border: '#e3000f' });
    // U2's purple takes white only after a slight darkening.
    const u2 = badgeColors(line('U2'));
    expect(u2.label).toBe('#ffffff');
    expect(luminance(parseInt(u2.background.slice(1), 16))).toBeLessThan(luminance(0xa05eb5));
    expect(operatorColors('OEBB').label).toBe('#ffffff');
    expect(operatorColors('WL')).toEqual(badgeColors(line('18')));
  });

  it('readable() darkens only when neither white nor ink reaches 4.5:1', () => {
    expect(readable(0x000000)).toEqual({ background: '#000000', label: '#ffffff', border: null });
    expect(readable(0xffffff)).toEqual({ background: '#ffffff', label: '#0b0f14', border: null });
    const mid = readable(0x808080);
    expect(contrast(mid.background, mid.label)).toBeGreaterThanOrEqual(4.5);
  });

  it('contrast follows WCAG', () => {
    expect(contrast('#000000', '#ffffff')).toBeCloseTo(21, 9);
    expect(contrast('#777777', '#777777')).toBeCloseTo(1, 9);
  });

  it('every line name in the golden incidents, plus U1 to U6, S45 and WLB, is readable', () => {
    const lines = new Map<string, LineRef>();
    const scenarios = trackedScenarios();
    expect(scenarios.length).toBeGreaterThanOrEqual(27);
    for (const s of scenarios) {
      for (const i of golden<IncidentJson[]>(s, 'incidents.json')) for (const l of i.lines) lines.set(`${l.name}|${l.type}`, l);
    }
    expect(lines.size).toBeGreaterThan(30);
    for (const name of ['U1', 'U2', 'U3', 'U4', 'U5', 'U6', 'S45', 'WLB']) lines.set(name, line(name));
    for (const l of lines.values()) {
      const c = badgeColors(l);
      expect(contrast(c.background, c.label), l.name).toBeGreaterThanOrEqual(4.5);
    }
  });
});

describe('Board.LINE_ORDER', () => {
  it('U-Bahn first, then numbered lines by number, letter lines, night lines and the rest', () => {
    const names = ['N25', 'WLB', '13A', 'D', 'U6', '2', 'O', 'U1', '71', '10A', '9', 'N6', 'S45', 'U2', '2A'];
    const sorted = names.map((n) => line(n)).sort(lineOrder).map((l) => l.name);
    expect(sorted).toEqual(['U1', 'U2', 'U6', '2', '2A', '9', '10A', '13A', '71', 'D', 'O', 'N6', 'N25', 'S45', 'WLB']);
    expect(lineOrder(line('18'), line('18'))).toBe(0);
  });
});
