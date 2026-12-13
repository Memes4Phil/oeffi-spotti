// render() on the fake DOM (website.md 5.1): keyed reuse, focus and canvases kept, attributes removed, the href
// filter, the SVG namespace, styles through the CSSOM, handlers as properties, onmount and its cleanup.
import { describe, expect, it } from 'vitest';
import { h, type VNode } from '../contract';
import { describe as describeNode, fakeDocument, fakeEvent } from '../../test/support/fakeDom';
import { render, safeUrl, SVG_NS } from './dom';

function setup(): { doc: Document; root: HTMLElement } {
  const doc = fakeDocument();
  const root = doc.createElement('div');
  doc.body.appendChild(root);
  return { doc, root };
}

const list = (keys: string[]): VNode => h('ul', null, keys.map((k) => h('li', { key: k }, k)));

describe('render', () => {
  it('builds elements and text nodes; markup in text stays text', () => {
    const { root } = setup();
    render(root, h('p', { class: 'x', id: 'a' }, 'Hallo ', h('b', null, '<i>Wien</i>'), 7));
    const p = root.querySelector('p')!;
    expect(p.getAttribute('class')).toBe('x');
    expect(p.getAttribute('id')).toBe('a');
    expect(p.textContent).toBe('Hallo <i>Wien</i>7');
    const b = root.querySelector('b')!;
    expect(b.textContent).toBe('<i>Wien</i>');
    expect(b.childNodes.length).toBe(1);
    expect(b.firstChild!.nodeType).toBe(3);
    expect(root.querySelector('i')).toBeNull();
  });

  it('reuses keyed children when they move, and drops the ones that went', () => {
    const { root } = setup();
    render(root, list(['a', 'b', 'c']));
    const [a, b, c] = Array.from(root.querySelectorAll('li'));
    render(root, list(['c', 'a', 'd']));
    const after = Array.from(root.querySelectorAll('li'));
    expect(after.map((n) => n.textContent)).toEqual(['c', 'a', 'd']);
    expect(after[0]).toBe(c);
    expect(after[1]).toBe(a);
    expect(after).not.toContain(b);
    expect(b!.parentNode).toBeNull();
  });

  it('reuses unkeyed children by position among their own tag', () => {
    const { root } = setup();
    render(root, h('div', null, h('span', null, '1'), h('em', null, '2')));
    const span = root.querySelector('span');
    const em = root.querySelector('em');
    render(root, h('div', null, h('span', null, 'one'), 'text', h('em', null, 'two')));
    expect(root.querySelector('span')).toBe(span);
    expect(root.querySelector('em')).toBe(em);
    expect(root.textContent).toBe('onetexttwo');
    // A different tag at the same key is a new element.
    render(root, h('div', null, h('section', { key: 'k' }, 'x')));
    const section = root.querySelector('section');
    render(root, h('div', null, h('article', { key: 'k' }, 'x')));
    expect(root.querySelector('section')).toBeNull();
    expect(root.querySelector('article')).not.toBe(section);
  });

  it('keeps focus on an element that stays in place', () => {
    const { doc, root } = setup();
    const view = (n: number): VNode => h('div', null, h('h1', { key: 'title' }, `Titel ${n}`), h('button', { key: 'go', type: 'button' }, 'Los'), list(Array.from({ length: n }, (_, i) => `r${i}`)));
    render(root, view(2));
    const button = root.querySelector('button')!;
    button.focus();
    expect(doc.activeElement).toBe(button);
    render(root, view(5));
    expect(root.querySelector('button')).toBe(button);
    expect(doc.activeElement).toBe(button);
    expect(root.querySelector('h1')!.textContent).toBe('Titel 5');
  });

  it('never descends into a data-opaque subtree after creation, so a painter keeps its canvases', () => {
    const { doc, root } = setup();
    const view = (label: string): VNode => h('div', null, h('p', null, label), h('div', { key: 'stage', class: 'stage', 'data-opaque': true }));
    render(root, view('a'));
    const stage = root.querySelector('.stage')!;
    const canvas = doc.createElement('canvas');
    stage.appendChild(canvas);
    render(root, view('b'));
    expect(root.querySelector('.stage')).toBe(stage);
    expect(stage.firstChild).toBe(canvas);
    expect(root.querySelector('p')!.textContent).toBe('b');
  });

  it('removes attributes that are gone, and maps booleans and aria values', () => {
    const { root } = setup();
    render(root, h('button', { type: 'button', disabled: true, title: 't', 'aria-expanded': true, hidden: false, 'data-x': '1' }, 'x'));
    const el = root.querySelector('button')!;
    expect(el.getAttribute('disabled')).toBe('');
    expect(el.getAttribute('aria-expanded')).toBe('true');
    expect(el.hasAttribute('hidden')).toBe(false);
    render(root, h('button', { type: 'button', 'aria-expanded': false }, 'x'));
    expect(el.hasAttribute('disabled')).toBe(false);
    expect(el.hasAttribute('title')).toBe(false);
    expect(el.hasAttribute('data-x')).toBe(false);
    expect(el.getAttribute('aria-expanded')).toBe('false');
    render(root, h('button', { type: 'button', 'aria-expanded': null }, 'x'));
    expect(el.hasAttribute('aria-expanded')).toBe(false);
  });

  it('lets through only safe link targets', () => {
    expect(['#/feed', '/oeffi-spotti/icons/a.png', 'https://www.oebb.at/x', 'tel:+4317909100', 'intent://#Intent;end'].every(safeUrl)).toBe(true);
    expect(['javascript:alert(1)', ' JavaScript:alert(1)', 'http://www.oebb.at/x', '//evil.example', 'data:text/html,x', 'mailto:a@b', '/other/', 'relative'].some(safeUrl)).toBe(false);
    const { root } = setup();
    render(root, h('a', { href: 'javascript:alert(1)' }, 'x'));
    const a = root.querySelector('a')!;
    expect(a.hasAttribute('href')).toBe(false);
    render(root, h('a', { href: '#/more' }, 'x'));
    expect(a.getAttribute('href')).toBe('#/more');
    render(root, h('a', { href: 'http://www.oebb.at/x' }, 'x'));
    expect(a.hasAttribute('href')).toBe(false);
    render(root, h('img', { src: 'data:image/png;base64,AAAA', srcset: 'x.png 1x', alt: '' }));
    const img = root.querySelector('img')!;
    expect(img.hasAttribute('src')).toBe(false);
    expect(img.hasAttribute('srcset')).toBe(false);
  });

  it('creates svg and its children in the SVG namespace', () => {
    const { root } = setup();
    render(root, h('div', null, h('svg', { viewBox: '0 0 24 24' }, h('g', null, h('path', { d: 'M0 0L1 1' }))), h('span', null, 'x')));
    const svg = root.querySelector('svg')!;
    expect(svg.namespaceURI).toBe(SVG_NS);
    expect(root.querySelector('path')!.namespaceURI).toBe(SVG_NS);
    expect(svg.getAttribute('viewBox')).toBe('0 0 24 24');
    expect(root.querySelector('span')!.namespaceURI).not.toBe(SVG_NS);
    expect(SVG_NS).toBe(['http:', '', 'www.w3.org', '2000', 'svg'].join('/'));
    // The same element is reused on the next render.
    render(root, h('div', null, h('svg', { viewBox: '0 0 12 12' }, h('g', null, h('path', { d: 'M1 1' }))), h('span', null, 'y')));
    expect(root.querySelector('svg')).toBe(svg);
    expect(svg.getAttribute('viewBox')).toBe('0 0 12 12');
  });

  it('applies style objects through the CSSOM and never as an attribute', () => {
    const { root } = setup();
    render(root, h('span', { style: { '--badge-bg': '#e3000f', aspectRatio: '55 / 16', color: 'red' } }));
    const el = root.querySelector('span')!;
    expect(el.style.getPropertyValue('--badge-bg')).toBe('#e3000f');
    expect(el.style.getPropertyValue('aspect-ratio')).toBe('55 / 16');
    expect(el.hasAttribute('style')).toBe(false);
    render(root, h('span', { style: { color: 'blue' } }));
    expect(el.style.getPropertyValue('--badge-bg')).toBe('');
    expect(el.style.getPropertyValue('color')).toBe('blue');
    render(root, h('span', { style: 'color: green' as unknown as Record<string, string> }));
    expect(el.style.getPropertyValue('color')).toBe('');
    expect(el.hasAttribute('style')).toBe(false);
    render(root, h('span', null));
    expect(el.style.length).toBe(0);
  });

  it('sets handlers as properties, replaces and removes them, and drops string handlers', () => {
    const { root } = setup();
    const seen: string[] = [];
    render(root, h('button', { type: 'button', onclick: () => seen.push('a') }, 'x'));
    const b = root.querySelector('button')!;
    b.dispatchEvent(fakeEvent('click') as unknown as Event);
    render(root, h('button', { type: 'button', onclick: () => seen.push('b') }, 'x'));
    b.dispatchEvent(fakeEvent('click') as unknown as Event);
    render(root, h('button', { type: 'button' }, 'x'));
    b.dispatchEvent(fakeEvent('click') as unknown as Event);
    render(root, h('button', { type: 'button', onclick: 'alert(1)' }, 'x'));
    expect(b.onclick).toBeNull();
    expect(b.hasAttribute('onclick')).toBe(false);
    expect(seen).toEqual(['a', 'b']);
  });

  it('sets the live value of form controls after their children', () => {
    const { root } = setup();
    const view = (v: string): VNode => h('select', { value: v }, h('option', { value: 'de' }, 'Deutsch'), h('option', { value: 'en' }, 'English'));
    render(root, view('en'));
    const sel = root.querySelector('select') as unknown as { value: string };
    expect(sel.value).toBe('en');
    render(root, h('textarea', { value: 'Text', readonly: true }));
    const ta = root.querySelector('textarea') as unknown as { value: string };
    expect(ta.value).toBe('Text');
    expect(root.querySelector('textarea')!.getAttribute('readonly')).toBe('');
  });

  it('calls onmount once after insertion, and its cleanup on removal', () => {
    const { root } = setup();
    const log: string[] = [];
    const mounted = (name: string) => (el: Element): (() => void) => {
      log.push(`mount ${name} ${el.isConnected}`);
      return () => log.push(`cleanup ${name}`);
    };
    const view = (show: boolean, label: string): VNode =>
      h('div', null, label, show ? h('div', { key: 'outer', onmount: mounted('outer') }, h('span', { onmount: mounted('inner') })) : null);
    render(root, view(true, 'a'));
    expect(log).toEqual(['mount inner true', 'mount outer true']);
    render(root, view(true, 'b'));
    expect(log).toHaveLength(2);
    render(root, view(false, 'c'));
    expect(log.slice(2)).toEqual(['cleanup inner', 'cleanup outer']);
  });

  it('renders a whole new tree in place of foreign content', () => {
    const { doc, root } = setup();
    root.appendChild(doc.createTextNode('JavaScript nötig'));
    render(root, h('main', null, 'x'));
    expect(describeNode(root)).toBe('<div><main>x</main></div>');
  });
});
