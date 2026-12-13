// Paints an art drawing on canvas, as the app's ArtView.kt: cell = floor(width x devicePixelRatio / cols) device
// pixels, cell height twice the width, the grid centred, rectangle edges rounded one by one so that a shared edge
// rounds the same way on both sides and blocks meet without seams. A second, blurred canvas behind gives the glow
// (art.css). The canvases are decorative; the card around them carries the description.
import { GLYPH_SIZE, hexOf, type ArtCommand, type ArtDrawing } from './render';

const GLYPH_FONT = 'ui-monospace, "Roboto Mono", "Droid Sans Mono", "Cascadia Mono", Menlo, Consolas, monospace';

/**
 * The glow's blur in CSS pixels for a cell of [cell] device pixels. The app blurs with a radius of 0.9 cells, and
 * Android turns a blur radius into a Gaussian sigma as 0.57735 × radius + 0.5; CSS blur() takes the sigma.
 */
export function glowBlur(cell: number, dpr: number): number {
  return (0.57735 * 0.9 * cell + 0.5) / dpr;
}

/** Grid geometry for a stage [cssWidth] CSS pixels wide: canvas size in device pixels, cell size and left offset. */
export function layout(cssWidth: number, dpr: number, cols: number, rows: number): { width: number; height: number; cell: number; ox: number } | null {
  const width = Math.round(cssWidth * dpr);
  if (!(width > 0) || cols <= 0 || rows <= 0) return null;
  const cell = Math.max(1, Math.floor(width / cols));
  return { width, height: cell * 2 * rows, cell, ox: Math.floor((width - cell * cols) / 2) };
}

/** Draws the commands with one cell width = [s] device pixels, the grid's top-left corner at ([ox], [oy]). */
export function drawCommands(ctx: CanvasRenderingContext2D, commands: readonly ArtCommand[], s: number, ox: number, oy: number): void {
  for (const cmd of commands) {
    ctx.globalAlpha = cmd.alpha / 255;
    const color = hexOf(cmd.rgb);
    switch (cmd.kind) {
      case 'box': {
        const l = Math.round(ox + cmd.x * s);
        const t = Math.round(oy + cmd.y * s);
        const r = Math.round(ox + (cmd.x + cmd.w) * s);
        const b = Math.round(oy + (cmd.y + cmd.h) * s);
        if (r > l && b > t) {
          ctx.fillStyle = color;
          ctx.fillRect(l, t, r - l, b - t);
        }
        break;
      }
      case 'line':
        ctx.strokeStyle = color;
        ctx.lineWidth = cmd.width * s;
        ctx.lineCap = 'butt';
        ctx.beginPath();
        ctx.moveTo(ox + cmd.x0 * s, oy + cmd.y0 * s);
        ctx.lineTo(ox + cmd.x1 * s, oy + cmd.y1 * s);
        ctx.stroke();
        break;
      case 'arc': {
        const rad = Math.PI / 180;
        ctx.strokeStyle = color;
        ctx.lineWidth = cmd.width * s;
        ctx.lineCap = 'butt';
        ctx.beginPath();
        ctx.arc(ox + cmd.cx * s, oy + cmd.cy * s, cmd.radius * s, cmd.startDeg * rad, (cmd.startDeg + cmd.sweepDeg) * rad, false);
        ctx.stroke();
        break;
      }
      case 'glyph': {
        ctx.fillStyle = color;
        ctx.font = `bold ${GLYPH_SIZE * s}px ${GLYPH_FONT}`;
        ctx.textAlign = 'center';
        ctx.textBaseline = 'alphabetic';
        const m = ctx.measureText(cmd.text);
        const ascent = m.fontBoundingBoxAscent;
        const descent = m.fontBoundingBoxDescent;
        const cy = oy + cmd.cy * s;
        if (Number.isFinite(ascent) && Number.isFinite(descent)) {
          // As the app: the font box centred on the cell centre.
          ctx.fillText(cmd.text, ox + cmd.cx * s, cy + (ascent - descent) / 2);
        } else {
          ctx.textBaseline = 'middle';
          ctx.fillText(cmd.text, ox + cmd.cx * s, cy);
        }
        break;
      }
    }
  }
  ctx.globalAlpha = 1;
}

interface ResizeObserverLike { observe(el: Element): void; disconnect(): void }
type ResizeObserverCtor = new (cb: () => void) => ResizeObserverLike;

/**
 * Puts a glow canvas and the art canvas into [stage] and keeps them painted at the stage's width. Returns the
 * cleanup. Without a canvas context (tests) or a width it paints nothing and fails nothing.
 */
export function mountArt(stage: Element, drawing: ArtDrawing, o: { glow?: boolean } = {}): () => void {
  const doc = stage.ownerDocument;
  const win = doc.defaultView;
  const glow = o.glow ?? true;
  const canvases: HTMLCanvasElement[] = [];
  for (const cls of glow ? ['art__glow', 'art__canvas'] : ['art__canvas']) {
    const c = doc.createElement('canvas');
    c.setAttribute('class', cls);
    c.setAttribute('aria-hidden', 'true');
    stage.appendChild(c);
    canvases.push(c);
  }
  let painted = '';
  const paint = (): void => {
    const dpr = win?.devicePixelRatio || 1;
    const g = layout((stage as HTMLElement).clientWidth || 0, dpr, drawing.cols, drawing.rows);
    if (!g) return;
    const sig = `${g.width}x${g.height}@${dpr}`;
    if (sig === painted) return;
    painted = sig;
    for (const c of canvases) {
      const ctx = typeof c.getContext === 'function' ? c.getContext('2d') : null;
      if (!ctx) continue;
      c.width = g.width;
      c.height = g.height;
      c.style.setProperty('width', `${g.width / dpr}px`);
      c.style.setProperty('height', `${g.height / dpr}px`);
      ctx.clearRect(0, 0, g.width, g.height);
      drawCommands(ctx, drawing.commands, g.cell, g.ox, 0);
    }
    const style = (stage as HTMLElement).style;
    style.setProperty('height', `${g.height / dpr}px`);
    style.setProperty('--art-glow', `${glowBlur(g.cell, dpr).toFixed(2)}px`);
  };
  const RO = (win as unknown as { ResizeObserver?: ResizeObserverCtor } | null)?.ResizeObserver
    ?? (globalThis as { ResizeObserver?: ResizeObserverCtor }).ResizeObserver;
  let observer: ResizeObserverLike | null = null;
  const onResize = (): void => paint();
  if (RO) {
    observer = new RO(paint);
    observer.observe(stage);
  } else {
    win?.addEventListener('resize', onResize);
  }
  paint();
  return () => {
    observer?.disconnect();
    win?.removeEventListener('resize', onResize);
    for (const c of canvases) c.remove();
  };
}
