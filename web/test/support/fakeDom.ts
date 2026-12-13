// A small DOM for tests in Node, enough for render() and for checking what views produce: elements (also in the
// SVG namespace), text nodes, child operations, attributes, style through setProperty, focus, events, and simple
// selectors (tag, #id, .class, [attr], [attr=value], [attr^=value], [attr*=value], descendant and child
// combinators). Canvases have no context, elements have no size and there is no layout.

const HTML_NS = 'http://www.w3.org/1999/xhtml';

type Listener = (ev: FakeEvent) => void;

export interface FakeEvent {
  type: string;
  target: FakeNode | null;
  currentTarget: FakeNode | null;
  defaultPrevented: boolean;
  bubbles: boolean;
  key?: string;
  preventDefault(): void;
  stopPropagation(): void;
  [extra: string]: unknown;
}

export function fakeEvent(type: string, extra: Record<string, unknown> = {}): FakeEvent {
  let stopped = false;
  const ev: FakeEvent = {
    type,
    target: null,
    currentTarget: null,
    defaultPrevented: false,
    bubbles: true,
    preventDefault() { ev.defaultPrevented = true; },
    stopPropagation() { stopped = true; },
    ...extra,
  };
  Object.defineProperty(ev, 'stopped', { get: () => stopped });
  return ev;
}

class FakeNode {
  parentNode: FakeNode | null = null;
  readonly childNodes: FakeNode[] = [];
  private listeners = new Map<string, Listener[]>();
  [prop: string]: unknown;

  constructor(readonly nodeType: number, readonly nodeName: string, public ownerDocument: FakeDocument | null) {}

  get firstChild(): FakeNode | null { return this.childNodes[0] ?? null; }
  get lastChild(): FakeNode | null { return this.childNodes[this.childNodes.length - 1] ?? null; }
  get nextSibling(): FakeNode | null {
    const p = this.parentNode;
    return p ? p.childNodes[p.childNodes.indexOf(this) + 1] ?? null : null;
  }
  get previousSibling(): FakeNode | null {
    const p = this.parentNode;
    return p ? p.childNodes[p.childNodes.indexOf(this) - 1] ?? null : null;
  }
  get parentElement(): FakeElement | null { return this.parentNode instanceof FakeElement ? this.parentNode : null; }
  get isConnected(): boolean {
    let n: FakeNode | null = this;
    while (n.parentNode) n = n.parentNode;
    return n instanceof FakeDocument;
  }

  hasChildNodes(): boolean { return this.childNodes.length > 0; }

  contains(other: FakeNode | null): boolean {
    for (let n = other; n; n = n.parentNode) if (n === this) return true;
    return false;
  }

  appendChild<T extends FakeNode>(child: T): T { return this.insertBefore(child, null); }

  insertBefore<T extends FakeNode>(child: T, ref: FakeNode | null): T {
    if (child === ref) return child;
    if (child.contains(this)) throw new Error('HierarchyRequestError');
    child.detach();
    const i = ref ? this.childNodes.indexOf(ref) : this.childNodes.length;
    if (i < 0) throw new Error('NotFoundError: reference is not a child');
    this.childNodes.splice(i, 0, child);
    child.parentNode = this;
    child.adopt(this.ownerDocument ?? (this instanceof FakeDocument ? this : null));
    return child;
  }

  removeChild<T extends FakeNode>(child: T): T {
    if (child.parentNode !== this) throw new Error('NotFoundError: not a child');
    child.detach();
    return child;
  }

  replaceChild<T extends FakeNode>(child: FakeNode, old: T): T {
    this.insertBefore(child, old);
    return this.removeChild(old);
  }

  remove(): void { this.detach(); }

  /** Takes the node out of its parent; like a browser, focus inside it is lost. */
  protected detach(): void {
    const p = this.parentNode;
    if (!p) return;
    const doc = this.ownerDocument;
    if (doc && doc.focused && this.contains(doc.focused)) doc.focused = null;
    p.childNodes.splice(p.childNodes.indexOf(this), 1);
    this.parentNode = null;
  }

  private adopt(doc: FakeDocument | null): void {
    if (!doc || this.ownerDocument === doc) return;
    this.ownerDocument = doc;
    for (const c of this.childNodes) c.adopt(doc);
  }

  get textContent(): string {
    return this.childNodes.map((c) => (c.nodeType === 3 ? (c as FakeText).data : c.nodeType === 1 ? c.textContent : '')).join('');
  }
  set textContent(v: string) {
    for (const c of [...this.childNodes]) this.removeChild(c);
    if (v) this.appendChild(new FakeText(String(v), this.ownerDocument));
  }

  addEventListener(type: string, fn: Listener): void {
    const list = this.listeners.get(type) ?? [];
    if (!list.includes(fn)) list.push(fn);
    this.listeners.set(type, list);
  }
  removeEventListener(type: string, fn: Listener): void {
    const list = this.listeners.get(type);
    if (list) this.listeners.set(type, list.filter((f) => f !== fn));
  }
  /** Calls `on<type>` and the listeners of the target, then of each ancestor while the event bubbles. */
  dispatchEvent(ev: FakeEvent): boolean {
    ev.target ??= this;
    for (let n: FakeNode | null = this; n; n = n.parentNode) {
      ev.currentTarget = n;
      const prop = n[`on${ev.type}`];
      if (typeof prop === 'function') prop.call(n, ev);
      for (const fn of [...(n.listeners.get(ev.type) ?? [])]) fn.call(n, ev);
      if ((ev as unknown as { stopped: boolean }).stopped || !ev.bubbles) break;
    }
    return !ev.defaultPrevented;
  }
}

class FakeText extends FakeNode {
  constructor(public data: string, doc: FakeDocument | null) { super(3, '#text', doc); }
  get nodeValue(): string { return this.data; }
  set nodeValue(v: string) { this.data = v; }
  override get textContent(): string { return this.data; }
  override set textContent(v: string) { this.data = v; }
}

class FakeStyle {
  private readonly props = new Map<string, string>();
  setProperty(name: string, value: string | null): void {
    if (value == null || value === '') this.props.delete(name);
    else this.props.set(name, String(value));
  }
  removeProperty(name: string): string {
    const old = this.props.get(name) ?? '';
    this.props.delete(name);
    return old;
  }
  getPropertyValue(name: string): string { return this.props.get(name) ?? ''; }
  get length(): number { return this.props.size; }
  get cssText(): string { return [...this.props].map(([k, v]) => `${k}: ${v};`).join(' '); }
}

class FakeElement extends FakeNode {
  readonly localName: string;
  readonly tagName: string;
  readonly style = new FakeStyle();
  private readonly attrs = new Map<string, string>();

  constructor(readonly namespaceURI: string, name: string, doc: FakeDocument | null) {
    const html = namespaceURI === HTML_NS;
    super(1, html ? name.toUpperCase() : name, doc);
    this.localName = html ? name.toLowerCase() : name;
    this.tagName = html ? name.toUpperCase() : name;
  }

  private norm(name: string): string { return this.namespaceURI === HTML_NS ? name.toLowerCase() : name; }

  getAttribute(name: string): string | null { return this.attrs.get(this.norm(name)) ?? null; }
  setAttribute(name: string, value: string): void {
    if (!/^[^\s"'>/=]+$/.test(name)) throw new Error(`InvalidCharacterError: ${name}`);
    this.attrs.set(this.norm(name), String(value));
  }
  removeAttribute(name: string): void { this.attrs.delete(this.norm(name)); }
  hasAttribute(name: string): boolean { return this.attrs.has(this.norm(name)); }
  getAttributeNames(): string[] { return [...this.attrs.keys()]; }
  get attributes(): { name: string; value: string }[] { return [...this.attrs].map(([name, value]) => ({ name, value })); }

  get id(): string { return this.getAttribute('id') ?? ''; }
  set id(v: string) { this.setAttribute('id', v); }
  get className(): string { return this.getAttribute('class') ?? ''; }
  set className(v: string) { this.setAttribute('class', v); }
  get classList(): { contains(c: string): boolean; readonly length: number; [Symbol.iterator](): Iterator<string> } {
    const list = this.className.split(/\s+/).filter(Boolean);
    return { contains: (c) => list.includes(c), length: list.length, [Symbol.iterator]: () => list[Symbol.iterator]() };
  }
  get children(): FakeElement[] { return this.childNodes.filter((c): c is FakeElement => c instanceof FakeElement); }

  focus(): void { if (this.isConnected && this.ownerDocument) this.ownerDocument.focused = this; }
  blur(): void { if (this.ownerDocument?.focused === this) this.ownerDocument.focused = null; }
  click(): void { this.dispatchEvent(fakeEvent('click')); }

  get clientWidth(): number { return 0; }
  get clientHeight(): number { return 0; }
  getBoundingClientRect(): { x: number; y: number; top: number; left: number; right: number; bottom: number; width: number; height: number } {
    return { x: 0, y: 0, top: 0, left: 0, right: 0, bottom: 0, width: 0, height: 0 };
  }
  getContext(): null { return null; }
  scrollIntoView(): void {}

  matches(selector: string): boolean { return parseSelector(selector).some((s) => matchComplex(this, s)); }
  closest(selector: string): FakeElement | null {
    for (let n: FakeNode | null = this; n; n = n.parentNode) if (n instanceof FakeElement && n.matches(selector)) return n;
    return null;
  }
  querySelectorAll(selector: string): FakeElement[] {
    const list = parseSelector(selector);
    return descendants(this).filter((e) => list.some((s) => matchComplex(e, s)));
  }
  querySelector(selector: string): FakeElement | null { return this.querySelectorAll(selector)[0] ?? null; }
  getElementsByTagName(tag: string): FakeElement[] {
    return descendants(this).filter((e) => tag === '*' || e.localName === this.norm(tag));
  }
}

class FakeDocument extends FakeNode {
  focused: FakeElement | null = null;
  title = '';
  readonly defaultView = null;
  readonly documentElement: FakeElement;
  readonly head: FakeElement;
  readonly body: FakeElement;

  constructor() {
    super(9, '#document', null);
    this.documentElement = this.createElement('html');
    this.head = this.createElement('head');
    this.body = this.createElement('body');
    this.appendChild(this.documentElement);
    this.documentElement.appendChild(this.head);
    this.documentElement.appendChild(this.body);
  }

  get activeElement(): FakeElement | null { return this.focused ?? this.body; }

  createElement(tag: string): FakeElement { return new FakeElement(HTML_NS, tag, this); }
  createElementNS(ns: string | null, tag: string): FakeElement { return new FakeElement(ns ?? HTML_NS, tag, this); }
  createTextNode(data: string): FakeText { return new FakeText(String(data), this); }
  getElementById(id: string): FakeElement | null { return descendants(this.documentElement, true).find((e) => e.id === id) ?? null; }
  querySelectorAll(selector: string): FakeElement[] {
    const list = parseSelector(selector);
    return descendants(this.documentElement, true).filter((e) => list.some((s) => matchComplex(e, s)));
  }
  querySelector(selector: string): FakeElement | null { return this.querySelectorAll(selector)[0] ?? null; }
}

function descendants(root: FakeNode, self = false): FakeElement[] {
  const out: FakeElement[] = [];
  const walk = (n: FakeNode): void => {
    for (const c of n.childNodes) {
      if (c instanceof FakeElement) {
        out.push(c);
        walk(c);
      }
    }
  };
  if (self && root instanceof FakeElement) out.push(root);
  walk(root);
  return out;
}

// ---------- selectors ----------

interface Compound { tag: string | null; id: string | null; classes: string[]; attrs: { name: string; op: string | null; value: string }[] }
interface Complex { parts: Compound[]; combinators: (' ' | '>')[] }

function parseSelector(text: string): Complex[] {
  return splitTop(text, ',').map((s) => parseComplex(s.trim()));
}

function splitTop(s: string, sep: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let quote: string | null = null;
  let cur = '';
  for (const ch of s) {
    if (quote) {
      if (ch === quote) quote = null;
    } else if (ch === '"' || ch === "'") quote = ch;
    else if (ch === '[') depth++;
    else if (ch === ']') depth--;
    else if (ch === sep && depth === 0) {
      out.push(cur);
      cur = '';
      continue;
    }
    cur += ch;
  }
  out.push(cur);
  return out;
}

function parseComplex(s: string): Complex {
  const parts: Compound[] = [];
  const combinators: (' ' | '>')[] = [];
  let i = 0;
  let pending: ' ' | '>' | null = null;
  while (i < s.length) {
    const ch = s[i]!;
    if (ch === ' ' || ch === '>') {
      if (ch === '>') pending = '>';
      else pending ??= ' ';
      i++;
      continue;
    }
    if (parts.length) combinators.push(pending ?? ' ');
    pending = null;
    const c: Compound = { tag: null, id: null, classes: [], attrs: [] };
    const tag = /^[a-zA-Z*][a-zA-Z0-9-]*/.exec(s.slice(i));
    if (tag) {
      if (tag[0] !== '*') c.tag = tag[0];
      i += tag[0].length;
    }
    for (;;) {
      const rest = s.slice(i);
      let m: RegExpExecArray | null;
      if ((m = /^#([\w-]+)/.exec(rest))) c.id = m[1]!;
      else if ((m = /^\.([\w-]+)/.exec(rest))) c.classes.push(m[1]!);
      else if ((m = /^\[\s*([^\s~^*$|=\]]+)\s*(?:([~^*$|]?=)\s*(?:"([^"]*)"|'([^']*)'|([^\]\s]*)))?\s*\]/.exec(rest))) {
        c.attrs.push({ name: m[1]!, op: m[2] ?? null, value: m[3] ?? m[4] ?? m[5] ?? '' });
      } else break;
      i += m[0].length;
    }
    if (!tag && !c.id && !c.classes.length && !c.attrs.length) throw new Error(`unsupported selector: ${s}`);
    parts.push(c);
  }
  return { parts, combinators };
}

function matchCompound(e: FakeElement, c: Compound): boolean {
  if (c.tag && e.localName.toLowerCase() !== c.tag.toLowerCase()) return false;
  if (c.id && e.id !== c.id) return false;
  for (const cl of c.classes) if (!e.classList.contains(cl)) return false;
  for (const a of c.attrs) {
    const v = e.getAttribute(a.name);
    if (v == null) return false;
    switch (a.op) {
      case null: break;
      case '=': if (v !== a.value) return false; break;
      case '~=': if (!v.split(/\s+/).includes(a.value)) return false; break;
      case '^=': if (!v.startsWith(a.value)) return false; break;
      case '$=': if (!v.endsWith(a.value)) return false; break;
      case '*=': if (!v.includes(a.value)) return false; break;
      case '|=': if (v !== a.value && !v.startsWith(a.value + '-')) return false; break;
    }
  }
  return true;
}

function matchComplex(e: FakeElement, s: Complex): boolean {
  const match = (el: FakeElement, i: number): boolean => {
    if (!matchCompound(el, s.parts[i]!)) return false;
    if (i === 0) return true;
    const comb = s.combinators[i - 1];
    if (comb === '>') return el.parentElement != null && match(el.parentElement, i - 1);
    for (let p = el.parentElement; p; p = p.parentElement) if (match(p, i - 1)) return true;
    return false;
  };
  return match(e, s.parts.length - 1);
}

// ---------- public ----------

/** A fresh document with html, head and an empty body. */
export function fakeDocument(): Document {
  return new FakeDocument() as unknown as Document;
}

/** A compact description of a subtree for messages: `<div class="a">text<span>x</span></div>`. Never parsed. */
export function describe(node: Node): string {
  const n = node as unknown as FakeNode;
  if (n.nodeType === 3) return (n as FakeText).data;
  if (!(n instanceof FakeElement)) return n.childNodes.map((c) => describe(c as unknown as Node)).join('');
  const attrs = n.attributes.map((a) => ` ${a.name}="${a.value}"`).join('');
  return `<${n.localName}${attrs}>${n.childNodes.map((c) => describe(c as unknown as Node)).join('')}</${n.localName}>`;
}
