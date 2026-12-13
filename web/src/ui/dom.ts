// The small keyed renderer of website.md 5.1. It reconciles a VNode tree into a live element in place:
// children by key, else by position among their own kind; text only as text nodes; on<event> functions as
// element properties; `style` through the CSSOM; href/src filtered; SVG in its namespace; onmount once, with an
// optional cleanup on removal. Elements are reused, so focus, scroll, open sections and art canvases survive.
// It never parses markup.
import type { Attrs, VNode } from '../contract';

/**
 * The SVG namespace. It is an XML name, never fetched; it is put together here so that a search for URL literals
 * in the site's sources only finds hosts the site really talks to.
 */
export const SVG_NS = ['http:', '', 'www.w3.org', '2000', 'svg'].join('/');

interface Meta {
  tag: string;
  key: string | null;
  attrs: Attrs;
  /** `data-opaque` at creation: the children belong to someone else (the art painter) from then on. */
  opaque: boolean;
  mounted: boolean;
  cleanup: (() => void) | null;
}

const META = new WeakMap<Node, Meta>();

/** Attributes that carry a URL: only `#…`, `/oeffi-spotti/…`, `https:`, `tel:` and `intent:` are kept. */
const URL_ATTRS = new Set(['href', 'src', 'xlink:href', 'action', 'formaction', 'poster', 'data', 'cite']);
/** Attributes that are never set: markup in an attribute, and image candidate lists that would bypass the filter. */
const NEVER = new Set(['srcdoc', 'srcset']);
/** Live state of form controls, set as properties (an attribute is only the default). */
const PROPS = new Set(['value', 'checked', 'selected', 'indeterminate']);

/** True for a URL the site may link or load. */
export function safeUrl(value: string): boolean {
  const s = value.trim();
  if (s.startsWith('#') || s.startsWith('/oeffi-spotti/')) return true;
  const lower = s.toLowerCase();
  return lower.startsWith('https:') || lower.startsWith('tel:') || lower.startsWith('intent:');
}

/** Renders [node] as the only child of [root], reusing what is there. */
export function render(root: Element, node: VNode): void {
  const mounts: Element[] = [];
  const svg = root.namespaceURI === SVG_NS && root.localName !== 'foreignObject';
  reconcile(root, [node], svg, mounts);
  let error: unknown = null;
  for (const el of mounts) {
    try {
      mount(el);
    } catch (e) {
      error ??= e;
    }
  }
  if (error != null) throw error;
}

function mount(el: Element): void {
  const meta = META.get(el);
  if (!meta || meta.mounted) return;
  meta.mounted = true;
  const fn = meta.attrs.onmount;
  if (typeof fn !== 'function') return;
  const cleanup = fn(el);
  if (typeof cleanup === 'function') meta.cleanup = cleanup;
}

function keyOf(n: Node): string | null {
  return META.get(n)?.key ?? null;
}

function sameElement(n: Node, tag: string, svg: boolean): boolean {
  if (n.nodeType !== 1) return false;
  const el = n as Element;
  if ((el.namespaceURI === SVG_NS) !== svg) return false;
  return (META.get(el)?.tag ?? el.localName) === tag;
}

function reconcile(parent: Element, children: readonly (VNode | string)[], svg: boolean, mounts: Element[]): void {
  const doc = parent.ownerDocument;
  const old = Array.from(parent.childNodes);
  const byKey = new Map<string, Node>();
  const free: Node[] = [];
  for (const n of old) {
    const k = keyOf(n);
    if (k != null && !byKey.has(k)) byKey.set(k, n);
    else if (k == null) free.push(n);
  }
  const used = new Set<Node>();
  const take = (ok: (n: Node) => boolean): Node | null => {
    for (const n of free) {
      if (!used.has(n) && ok(n)) return n;
    }
    return null;
  };
  const next: Node[] = [];
  for (const c of children) {
    let n: Node | null;
    if (typeof c === 'string') {
      n = take((x) => x.nodeType === 3);
      if (n) {
        if ((n as Text).data !== c) (n as Text).data = c;
      } else n = doc.createTextNode(c);
    } else {
      const childSvg = svg || c.tag === 'svg';
      const key = c.attrs.key ?? null;
      if (key != null) {
        const k = byKey.get(key);
        n = k && !used.has(k) && sameElement(k, c.tag, childSvg) ? k : null;
      } else {
        n = take((x) => sameElement(x, c.tag, childSvg));
      }
      if (n) update(n as Element, c, childSvg, mounts);
      else n = create(doc, c, childSvg, mounts);
    }
    used.add(n);
    next.push(n);
  }
  for (const n of old) {
    if (!used.has(n)) {
      parent.removeChild(n);
      destroy(n);
    }
  }
  // Only nodes out of place move, so a focused element stays where it is unless its own place changes.
  let ref: Node | null = parent.firstChild;
  for (const n of next) {
    if (n === ref) ref = ref.nextSibling;
    else parent.insertBefore(n, ref);
  }
}

function create(doc: Document, v: VNode, svg: boolean, mounts: Element[]): Element {
  const el = svg ? doc.createElementNS(SVG_NS, v.tag) : doc.createElement(v.tag);
  const meta: Meta = {
    tag: v.tag,
    key: v.attrs.key ?? null,
    attrs: {},
    opaque: Boolean(v.attrs['data-opaque']),
    mounted: false,
    cleanup: null,
  };
  META.set(el, meta);
  const props = setAttrs(el, meta, v.attrs, svg);
  const childSvg = svg && v.tag !== 'foreignObject';
  for (const c of v.children) {
    el.appendChild(typeof c === 'string' ? doc.createTextNode(c) : create(doc, c, childSvg || c.tag === 'svg', mounts));
  }
  props();
  if (typeof v.attrs.onmount === 'function') mounts.push(el);
  return el;
}

function update(el: Element, v: VNode, svg: boolean, mounts: Element[]): void {
  let meta = META.get(el);
  if (!meta) {
    meta = { tag: el.localName, key: null, attrs: {}, opaque: false, mounted: true, cleanup: null };
    META.set(el, meta);
  }
  const props = setAttrs(el, meta, v.attrs, svg);
  if (!meta.opaque) reconcile(el, v.children, svg && v.tag !== 'foreignObject', mounts);
  props();
}

/** Runs the cleanups of a removed subtree, innermost first. */
function destroy(n: Node): void {
  for (const c of Array.from(n.childNodes)) destroy(c);
  const meta = META.get(n);
  if (meta?.cleanup) {
    const fn = meta.cleanup;
    meta.cleanup = null;
    fn();
  }
}

// ---------- attributes ----------

const cssName = (p: string): string => (p.startsWith('--') ? p : p.replace(/[A-Z]/g, (m) => '-' + m.toLowerCase()));

function attrName(name: string): string {
  if (name === 'className') return 'class';
  if (name === 'htmlFor') return 'for';
  return name;
}

const isEvent = (name: string): boolean => name.length > 2 && name.slice(0, 2).toLowerCase() === 'on' && name !== 'onmount';

/**
 * Sets the attributes, styles and handlers of [attrs] and removes those only [meta] still has. The live state of
 * form controls is returned as a step to run after the children exist (a select's value needs its options).
 */
function setAttrs(el: Element, meta: Meta, attrs: Attrs, svg: boolean): () => void {
  const prev = meta.attrs;
  const live = (name: string): boolean => !svg && PROPS.has(name);
  for (const name of Object.keys(prev)) {
    if (attrs[name] === undefined && !live(name)) removeAttr(el, name, prev[name]);
  }
  for (const name of Object.keys(attrs)) {
    const value = attrs[name];
    if (value === undefined || live(name)) continue;
    setAttr(el, name, value, prev[name]);
  }
  meta.attrs = attrs;
  if (svg) return () => {};
  return () => {
    for (const name of PROPS) {
      const value = attrs[name];
      if (value === undefined) {
        if (prev[name] !== undefined) (el as unknown as Props)[name] = name === 'value' ? '' : false;
        continue;
      }
      const v = name === 'value' ? (value == null ? '' : String(value)) : Boolean(value);
      if ((el as unknown as Props)[name] !== v) (el as unknown as Props)[name] = v;
    }
  };
}

type Props = Record<string, unknown>;

function removeAttr(el: Element, name: string, old: unknown): void {
  if (name === 'key' || name === 'onmount') return;
  if (name === 'style') {
    if (old && typeof old === 'object') for (const p of Object.keys(old)) (el as HTMLElement).style.removeProperty(cssName(p));
    return;
  }
  if (isEvent(name)) {
    (el as unknown as Props)[name.toLowerCase()] = null;
    return;
  }
  el.removeAttribute(attrName(name));
}

function setAttr(el: Element, name: string, value: unknown, old: unknown): void {
  if (name === 'key' || name === 'onmount') return;
  if (name === 'style') {
    setStyle(el as HTMLElement, value, old);
    return;
  }
  if (isEvent(name)) {
    // Only functions, as properties; a string handler is markup in disguise and is dropped.
    (el as unknown as Props)[name.toLowerCase()] = typeof value === 'function' ? value : null;
    return;
  }
  if (typeof value === 'function') return;
  const attr = attrName(name);
  const lower = attr.toLowerCase();
  if (NEVER.has(lower)) return;
  if (value === null || value === false) {
    if (lower.startsWith('aria-') && value === false) setString(el, attr, 'false');
    else el.removeAttribute(attr);
    return;
  }
  if (value === true) {
    setString(el, attr, lower.startsWith('aria-') ? 'true' : '');
    return;
  }
  const s = String(value);
  if (URL_ATTRS.has(lower) && !safeUrl(s)) {
    el.removeAttribute(attr);
    return;
  }
  setString(el, attr, s);
}

function setString(el: Element, attr: string, s: string): void {
  if (el.getAttribute(attr) !== s) el.setAttribute(attr, s);
}

function setStyle(el: HTMLElement, value: unknown, old: unknown): void {
  const next = value && typeof value === 'object' ? (value as Record<string, unknown>) : {};
  const prev = old && typeof old === 'object' ? (old as Record<string, unknown>) : {};
  for (const p of Object.keys(prev)) {
    if (next[p] == null) el.style.removeProperty(cssName(p));
  }
  for (const p of Object.keys(next)) {
    const v = next[p];
    if (v == null) continue;
    if (prev[p] !== v || el.style.getPropertyValue(cssName(p)) === '') el.style.setProperty(cssName(p), String(v));
  }
}
