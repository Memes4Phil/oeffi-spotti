// The art node, the painter and the vehicle choice (website.md 5.10).
import { describe, expect, it } from 'vitest';
import { findAll, h, textOf, type ArtSubject, type LineRef, type VNode } from '../contract';
import { render } from '../ui/dom';
import { fakeDocument } from '../../test/support/fakeDom';
import { artDescription, artNode, drawingFor, vehicleFor } from './index';
import { drawCommands, glowBlur, layout, mountArt } from './paint';
import { piece } from './pieces';
import { renderCommands } from './render';

const line = (name: string, type: string | null = null): LineRef => ({ id: null, name, type });

describe('vehicleFor, as LineStyle.vehicle', () => {
  it('the drawing that fits an incident (LineStyleTest)', () => {
    expect(vehicleFor('WL', 'LINE', [line('31', 'ptTram')])).toBe('bim');
    expect(vehicleFor('WL', 'LINE', [line('U2')])).toBe('ubahn');
    expect(vehicleFor('WL', 'LIFT', [line('U3')])).toBe('ubahn');
    expect(vehicleFor('OEBB', 'RAIL', [])).toBe('sbahn');
    expect(vehicleFor('WL', 'LINE', [line('S45')])).toBe('sbahn');
    expect(vehicleFor('WL', 'LINE', [line('WLB')])).toBe('badner');
    expect(vehicleFor('WL', 'LINE', [line('13A')])).toBe('logo');
    expect(vehicleFor('WL', 'STOP', [])).toBe('logo');
    expect(vehicleFor('OEBB', 'LIFT', [])).toBe('logo');
    expect(vehicleFor('OEBB', 'ESCALATOR', [])).toBe('logo');
    // The first line that names a vehicle decides.
    expect(vehicleFor('WL', 'LINE', [line('13A'), line('18'), line('U6')])).toBe('bim');
  });
});

describe('art descriptions', () => {
  it('are the app art_* strings', () => {
    expect(artDescription('bim', 'de')).toBe('Zeichnung: Straßenbahn');
    expect(artDescription('bim', 'en')).toBe('Drawing: tram');
    for (const s of ['logo', 'bim', 'ubahn', 'sbahn', 'badner', 'allclear'] as ArtSubject[]) {
      expect(artDescription(s, 'de')).toMatch(/^Zeichnung: /);
      expect(artDescription(s, 'en')).toMatch(/^Drawing: /);
    }
  });
});

describe('artNode', () => {
  const stageOf = (n: VNode): VNode => findAll(n, (x) => x.attrs.class === 'art__stage')[0]!;

  it('a decorative card is one image with the description; its stage is opaque and keyed by piece and label', () => {
    const n = artNode({ subject: 'bim', style: 'blocks' }, { lang: 'de', key: 'header' });
    expect(n.tag).toBe('div');
    expect(n.attrs.key).toBe('header');
    expect(n.attrs.role).toBe('img');
    expect(n.attrs['aria-label']).toBe('Zeichnung: Straßenbahn');
    const stage = stageOf(n);
    expect(stage.attrs['data-opaque']).toBe(true);
    expect(stage.attrs.key).toBe('stage:blocks-bim.json|49');
    expect(stage.attrs.style).toEqual({ 'aspect-ratio': '56 / 24' });
    expect(typeof stage.attrs.onmount).toBe('function');
    expect(textOf(n)).toBe('');
  });

  it('a tappable card is a button that says what a tap does', () => {
    const n = artNode({ subject: 'logo', style: 'lines' }, { lang: 'en', key: 'header', onTap: () => {} });
    expect(n.tag).toBe('button');
    expect(n.attrs.type).toBe('button');
    expect(n.attrs['aria-label']).toBe('Drawing: Öffi-Spotti logo, show another drawing');
    expect(typeof n.attrs.onclick).toBe('function');
  });

  it('on an incident the slot shows its own line, or stays blank', () => {
    const on18 = artNode({ subject: 'bim', style: 'blocks' }, { lang: 'de', key: 'detail', lines: [line('18'), line('13A')] });
    expect(stageOf(on18).attrs.key).toBe('stage:blocks-bim.json|18');
    const bus = artNode({ subject: 'bim', style: 'blocks' }, { lang: 'de', key: 'detail', lines: [line('13A')] });
    expect(stageOf(bus).attrs.key).toBe('stage:blocks-bim.json|');
    // The drawn line, on an incident, is the drawn picture.
    expect(drawingFor({ subject: 'bim', style: 'blocks' }, [line('49')])).toBe(drawingFor({ subject: 'bim', style: 'blocks' }));
    expect(drawingFor({ subject: 'bim', style: 'blocks' })).toEqual(renderCommands(piece({ subject: 'bim', style: 'blocks' })));
  });

  it('renders into the page: canvases are aria-hidden, stay across renders, and go with the card', () => {
    const doc = fakeDocument();
    const root = doc.createElement('div');
    doc.body.appendChild(root);
    let taps = 0;
    const view = (subject: ArtSubject, label: string): VNode =>
      h('main', null, h('p', null, label), artNode({ subject, style: 'lines' }, { lang: 'de', key: 'header', onTap: () => taps++ }));
    render(root, view('bim', 'a'));
    const card = root.querySelector('button.art')!;
    const stage = root.querySelector('.art__stage')!;
    const canvases = Array.from(stage.querySelectorAll('canvas'));
    expect(canvases.map((c) => c.getAttribute('class'))).toEqual(['art__glow', 'art__canvas']);
    expect(canvases.every((c) => c.getAttribute('aria-hidden') === 'true')).toBe(true);
    render(root, view('bim', 'b'));
    expect(root.querySelector('.art__stage')).toBe(stage);
    expect(Array.from(stage.querySelectorAll('canvas'))).toEqual(canvases);
    (card as unknown as { click(): void }).click();
    expect(taps).toBe(1);
    // Another piece: the card stays (focus survives), the stage is new, the old canvases are gone.
    render(root, view('ubahn', 'c'));
    expect(root.querySelector('button.art')).toBe(card);
    const next = root.querySelector('.art__stage')!;
    expect(next).not.toBe(stage);
    expect(next.querySelectorAll('canvas')).toHaveLength(2);
    expect(stage.querySelectorAll('canvas')).toHaveLength(0);
  });
});

describe('the painter', () => {
  it('lays the grid out in whole device pixels, centred', () => {
    expect(layout(380, 2, 55, 8)).toEqual({ width: 760, height: 208, cell: 13, ox: 22 });
    expect(layout(380, 1, 56, 12)).toEqual({ width: 380, height: 144, cell: 6, ox: 22 });
    expect(layout(0, 2, 55, 8)).toBeNull();
    expect(layout(10, 1, 56, 12)).toEqual({ width: 10, height: 24, cell: 1, ox: -23 });
  });

  it('the glow blur follows the app: 0.9 cells as an Android blur radius', () => {
    expect(glowBlur(13, 2)).toBeCloseTo((0.57735 * 0.9 * 13 + 0.5) / 2, 9);
    expect(glowBlur(12, 1)).toBeGreaterThan(6);
  });

  /** A 2D context that records what is drawn. */
  function recorder() {
    const ops: { op: string; args: number[]; fill: string; stroke: string; alpha: number; width: number; font: string; text?: string }[] = [];
    const ctx = {
      fillStyle: '', strokeStyle: '', globalAlpha: 1, lineWidth: 1, lineCap: 'butt', font: '', textAlign: 'start', textBaseline: 'alphabetic',
      note(op: string, args: number[], text?: string) {
        ops.push({ op, args, fill: ctx.fillStyle, stroke: ctx.strokeStyle, alpha: ctx.globalAlpha, width: ctx.lineWidth, font: ctx.font, text });
      },
      fillRect(...a: number[]) { ctx.note('fillRect', a); },
      clearRect(...a: number[]) { ctx.note('clearRect', a); },
      beginPath() {},
      moveTo(...a: number[]) { ctx.note('moveTo', a); },
      lineTo(...a: number[]) { ctx.note('lineTo', a); },
      arc(...a: number[]) { ctx.note('arc', a); },
      stroke() { ctx.note('stroke', []); },
      measureText() { return { fontBoundingBoxAscent: 10, fontBoundingBoxDescent: 3 }; },
      fillText(text: string, x: number, y: number) { ctx.note('fillText', [x, y], text); },
    };
    return { ctx, ops };
  }

  it('rounds rectangle edges one by one, so blocks meet without seams', () => {
    const { ctx, ops } = recorder();
    const d = renderCommands(piece({ subject: 'logo', style: 'blocks' }));
    drawCommands(ctx as unknown as CanvasRenderingContext2D, d.commands, 7.3, 3, 0);
    const rects = ops.filter((o) => o.op === 'fillRect');
    expect(rects.length).toBe(d.commands.length);
    for (const r of rects) for (const v of r.args) expect(Number.isInteger(v)).toBe(true);
    // Neighbouring full blocks in one row share their edge exactly.
    const full = d.commands.map((c, i) => [c, rects[i]!] as const).filter(([c]) => c.kind === 'box' && c.w === 1 && c.h === 2);
    const at = new Map(full.map(([c, r]) => [`${c.kind === 'box' ? c.y : 0}:${c.kind === 'box' ? c.x : 0}`, r.args]));
    let pairs = 0;
    for (const [c, r] of full) {
      if (c.kind !== 'box') continue;
      const right = at.get(`${c.y}:${c.x + 1}`);
      if (!right) continue;
      pairs++;
      expect(r.args[0]! + r.args[2]!).toBe(right[0]);
    }
    expect(pairs).toBeGreaterThan(20);
    // Shades keep their alpha; the context is left opaque.
    expect(rects.some((r) => r.alpha === 64 / 255)).toBe(true);
    expect(ctx.globalAlpha).toBe(1);
  });

  it('draws glyphs bold and monospace at 1.6 cells, the font box centred on the cell', () => {
    const { ctx, ops } = recorder();
    drawCommands(ctx as unknown as CanvasRenderingContext2D, [{ kind: 'glyph', cx: 10.5, cy: 13, text: 'S', rgb: 0xc9d6e3, alpha: 255 }], 10, 5, 0);
    const t = ops.find((o) => o.op === 'fillText')!;
    expect(t.text).toBe('S');
    expect(t.args).toEqual([110, 130 + (10 - 3) / 2]);
    expect(t.fill).toBe('#c9d6e3');
    expect(t.font).toMatch(/^bold 16px .*monospace$/);
  });

  it('strokes diagonals and arcs with flat ends at their width', () => {
    const { ctx, ops } = recorder();
    drawCommands(ctx as unknown as CanvasRenderingContext2D, [
      { kind: 'line', x0: 1, y0: 0, x1: 0, y1: 2, width: 0.16, rgb: 0xffffff, alpha: 255 },
      { kind: 'arc', cx: 1, cy: 1.5, radius: 0.5, startDeg: 180, sweepDeg: 90, width: 0.16, rgb: 0xffffff, alpha: 255 },
    ], 10, 0, 0);
    expect(ops.filter((o) => o.op === 'stroke').map((o) => o.width)).toEqual([1.6, 1.6]);
    const arc = ops.find((o) => o.op === 'arc')!;
    expect(arc.args.slice(0, 3)).toEqual([10, 15, 5]);
    expect(arc.args[3]).toBeCloseTo(Math.PI, 9);
    expect(arc.args[4]).toBeCloseTo(1.5 * Math.PI, 9);
    expect(ctx.lineCap).toBe('butt');
  });

  it('mounts two canvases, paints at the stage width and repaints when it changes', () => {
    const doc = fakeDocument();
    let resize: (() => void) | null = null;
    const win = {
      devicePixelRatio: 2,
      ResizeObserver: class {
        constructor(cb: () => void) { resize = cb; }
        observe() {}
        disconnect() { resize = null; }
      },
      addEventListener() {},
      removeEventListener() {},
    };
    Object.defineProperty(doc, 'defaultView', { value: win });
    const painted: ReturnType<typeof recorder>[] = [];
    const create = doc.createElement.bind(doc);
    (doc as unknown as { createElement: (t: string) => Element }).createElement = (tag: string) => {
      const el = create(tag);
      if (tag === 'canvas') {
        const r = recorder();
        painted.push(r);
        Object.assign(el, { getContext: () => r.ctx });
      }
      return el;
    };
    const stage = doc.createElement('div');
    doc.body.appendChild(stage);
    let width = 380;
    Object.defineProperty(stage, 'clientWidth', { get: () => width });
    const drawing = renderCommands(piece({ subject: 'logo', style: 'blocks' }));
    const cleanup = mountArt(stage, drawing);
    const canvases = stage.querySelectorAll('canvas') as unknown as (HTMLCanvasElement & { width: number; height: number })[];
    expect(canvases).toHaveLength(2);
    expect(canvases.map((c) => [c.width, c.height])).toEqual([[760, 208], [760, 208]]);
    expect(canvases[1]!.style.getPropertyValue('width')).toBe('380px');
    expect(stage.style.getPropertyValue('height')).toBe('104px');
    expect(stage.style.getPropertyValue('--art-glow')).toBe(`${glowBlur(13, 2).toFixed(2)}px`);
    expect(painted.every((p) => p.ops.filter((o) => o.op === 'fillRect').length === drawing.commands.length)).toBe(true);
    // The same width paints nothing again; a new width repaints.
    resize!();
    expect(painted[0]!.ops.filter((o) => o.op === 'clearRect')).toHaveLength(1);
    width = 300;
    resize!();
    expect(canvases[0]!.width).toBe(600);
    expect(painted[0]!.ops.filter((o) => o.op === 'clearRect')).toHaveLength(2);
    cleanup();
    expect(resize).toBeNull();
    expect(stage.querySelectorAll('canvas')).toHaveLength(0);
  });
});
