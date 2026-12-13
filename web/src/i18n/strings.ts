// The app's own wording (website.md 5.11): both strings.xml files of the Android app are read at build time and
// parsed once, so the site says exactly what the app says. Site-only words go through defineStrings.
import type { Lang } from '../contract';
import enXml from '../../../android/app/src/main/res/values/strings.xml?raw';
import deXml from '../../../android/app/src/main/res/values-de/strings.xml?raw';

export type StringArg = string | number;

/** One parsed strings.xml: plain strings, plurals by quantity, and the ids marked translatable="false". */
export interface StringTable {
  readonly strings: ReadonlyMap<string, string>;
  readonly plurals: ReadonlyMap<string, Readonly<Record<string, string>>>;
  readonly untranslatable: ReadonlySet<string>;
}

const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };

/** XML entities of the text content. */
function decodeEntities(s: string): string {
  return s.replace(/&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);/g, (m, e: string) => {
    if (e[0] === '#') {
      const cp = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
      return Number.isFinite(cp) ? String.fromCodePoint(cp) : m;
    }
    return ENTITIES[e] ?? m;
  });
}

/**
 * Android's resource text rules, as aapt applies them after XML parsing: double quotes keep whitespace and are
 * dropped, outside quotes runs of whitespace become one space, and backslash escapes (\' \" \n \t \\ \@ \? \uXXXX).
 */
export function androidText(raw: string): string {
  const s = raw.trim();
  let out = '';
  let quoted = false;
  let space = false;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]!;
    if (ch === '\\' && i + 1 < s.length) {
      const n = s[++i]!;
      space = false;
      if (n === 'n') out += '\n';
      else if (n === 't') out += '\t';
      else if (n === 'u' && /^[0-9a-fA-F]{4}$/.test(s.slice(i + 1, i + 5))) {
        out += String.fromCharCode(parseInt(s.slice(i + 1, i + 5), 16));
        i += 4;
      } else out += n;
      continue;
    }
    if (ch === '"') {
      quoted = !quoted;
      space = false;
      continue;
    }
    if (!quoted && /\s/.test(ch)) {
      if (!space) out += ' ';
      space = true;
      continue;
    }
    space = false;
    out += ch;
  }
  return out;
}

/** The text of an element body: inner tags dropped (as textContent), entities decoded, Android's rules applied. */
function textOfXml(body: string): string {
  return androidText(decodeEntities(body.replace(/<[^>]*>/g, '')));
}

function attr(attrs: string, name: string): string | null {
  const m = new RegExp(`\\b${name}\\s*=\\s*"([^"]*)"`).exec(attrs) ?? new RegExp(`\\b${name}\\s*=\\s*'([^']*)'`).exec(attrs);
  return m ? decodeEntities(m[1]!) : null;
}

/** Parses one strings.xml: `<string>` and `<plurals>` with their `<item quantity>`. Comments are ignored. */
export function parseStringsXml(xml: string): StringTable {
  const src = xml.replace(/<!--[\s\S]*?-->/g, '');
  const strings = new Map<string, string>();
  const plurals = new Map<string, Record<string, string>>();
  const untranslatable = new Set<string>();
  for (const m of src.matchAll(/<string(\s[^>]*?)?(?:\/>|>([\s\S]*?)<\/string>)/g)) {
    const attrs = m[1] ?? '';
    const name = attr(attrs, 'name');
    if (name == null) continue;
    strings.set(name, textOfXml(m[2] ?? ''));
    if (attr(attrs, 'translatable') === 'false') untranslatable.add(name);
  }
  for (const m of src.matchAll(/<plurals(\s[^>]*)?>([\s\S]*?)<\/plurals>/g)) {
    const name = attr(m[1] ?? '', 'name');
    if (name == null) continue;
    const forms: Record<string, string> = {};
    for (const item of m[2]!.matchAll(/<item(\s[^>]*)?>([\s\S]*?)<\/item>/g)) {
      const q = attr(item[1] ?? '', 'quantity');
      if (q != null) forms[q] = textOfXml(item[2]!);
    }
    plurals.set(name, forms);
  }
  return { strings, plurals, untranslatable };
}

/** The two string files of the app, English (the default resources) and German. */
export const APP_STRINGS: { readonly en: StringTable; readonly de: StringTable } = {
  en: parseStringsXml(enXml),
  de: parseStringsXml(deXml),
};

const PLACEHOLDER = /%(?:(\d+)\$)?([-#+ 0,(]*)(\d+)?(?:\.(\d+))?([sdfx%n])/g;

/**
 * Java's String.format for the patterns the string files use (%1$s, %2$d, %d, %%). Like Android's
 * getString(id) without arguments, a pattern without arguments is returned as it is.
 */
export function formatPattern(pattern: string, args: readonly StringArg[]): string {
  if (args.length === 0) return pattern;
  let next = 0;
  return pattern.replace(PLACEHOLDER, (m, index: string | undefined, flags: string, width: string | undefined, prec: string | undefined, conv: string) => {
    if (conv === '%') return '%';
    if (conv === 'n') return '\n';
    const i = index ? Number(index) - 1 : next++;
    const a = args[i];
    if (a === undefined) return missing(`argument ${i + 1} of "${pattern}"`, m);
    let s: string;
    switch (conv) {
      case 'd': s = String(Math.trunc(Number(a))); break;
      case 'x': s = Math.trunc(Number(a)).toString(16); break;
      case 'f': s = Number(a).toFixed(prec ? Number(prec) : 6); break;
      default: s = String(a);
    }
    const w = width ? Number(width) : 0;
    if (s.length < w) {
      if (flags.includes('-')) s = s.padEnd(w);
      else if (flags.includes('0') && conv !== 's') s = s.startsWith('-') ? '-' + s.slice(1).padStart(w - 1, '0') : s.padStart(w, '0');
      else s = s.padStart(w);
    }
    return s;
  });
}

const warned = new Set<string>();

/** Unknown ids and arguments throw in tests; elsewhere they show as they are, with one warning in development. */
function missing(what: string, fallback: string): string {
  if (import.meta.env.MODE === 'test') throw new Error(`no app string: ${what}`);
  if (import.meta.env.DEV && !warned.has(what)) {
    warned.add(what);
    console.warn(`no app string: ${what}`);
  }
  return fallback;
}

function table(lang: Lang): StringTable {
  return lang === 'de' ? APP_STRINGS.de : APP_STRINGS.en;
}

/** True when the app has a string or plurals resource with this id. */
export function hasAppString(id: string): boolean {
  return APP_STRINGS.en.strings.has(id) || APP_STRINGS.en.plurals.has(id);
}

/** A string of the app's strings.xml in [lang]; German falls back to English as Android does (untranslatable ids). */
export function appString(lang: Lang, id: string, ...args: StringArg[]): string {
  const pattern = table(lang).strings.get(id) ?? APP_STRINGS.en.strings.get(id);
  if (pattern === undefined) return missing(id, id);
  return formatPattern(pattern, args);
}

/** A plurals resource: "one" for exactly 1 (German and English), else "other". Without arguments the count is the argument. */
export function appPlural(lang: Lang, id: string, count: number, ...args: StringArg[]): string {
  const forms = table(lang).plurals.get(id) ?? APP_STRINGS.en.plurals.get(id);
  if (forms === undefined) return missing(id, id);
  const pattern = (count === 1 ? forms['one'] : undefined) ?? forms['other'];
  if (pattern === undefined) return missing(`${id}/other`, id);
  return formatPattern(pattern, args.length ? args : [count]);
}

/**
 * A table of site-only words in both languages; a key missing in either language is a type error.
 * Placeholders are "{1}", "{2}" and so on.
 */
export function defineStrings<K extends string>(t: { de: Record<K, string>; en: Record<K, string> }):
  (lang: Lang, key: K, ...args: StringArg[]) => string {
  return (lang, key, ...args) => {
    const pattern = (lang === 'de' ? t.de : t.en)[key];
    if (pattern === undefined) return missing(`site word ${key}`, key);
    return pattern.replace(/\{(\d+)\}/g, (m, n: string) => {
      const a = args[Number(n) - 1];
      return a === undefined ? missing(`argument ${n} of site word ${key}`, m) : String(a);
    });
  };
}

/** The language: the setting, or automatic from navigator.language ("de*" gives German, everything else English). */
export function resolveLang(setting: 'auto' | Lang, navigatorLanguage: string | undefined): Lang {
  if (setting === 'de' || setting === 'en') return setting;
  return (navigatorLanguage ?? '').trim().toLowerCase().startsWith('de') ? 'de' : 'en';
}
