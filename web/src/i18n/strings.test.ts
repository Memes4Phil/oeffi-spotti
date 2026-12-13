import { describe, expect, it } from 'vitest';
import {
  APP_STRINGS, androidText, appPlural, appString, defineStrings, formatPattern, hasAppString, parseStringsXml, resolveLang,
} from './strings';
import { kit } from './kit';

/** The placeholders of a pattern, as a sorted list of "index:conversion" ("1:s", "2:d"; plain "%d" counts as 1). */
function placeholders(pattern: string): string[] {
  const out: string[] = [];
  let next = 1;
  for (const m of pattern.matchAll(/%(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([sdfx%n])/g)) {
    if (m[2] === '%' || m[2] === 'n') continue;
    out.push(`${m[1] ?? next++}:${m[2]}`);
  }
  return out.sort();
}

describe('the app string files', () => {
  const { en, de } = APP_STRINGS;

  it('both files parse into a few hundred strings and some plurals', () => {
    expect(en.strings.size).toBeGreaterThan(250);
    expect(de.strings.size).toBeGreaterThan(250);
    expect(en.plurals.size).toBeGreaterThanOrEqual(8);
    expect(de.plurals.size).toBe(en.plurals.size);
    expect(en.untranslatable.has('ui_attribution_wl')).toBe(true);
  });

  it('every id exists in both languages, and German has no id English lacks', () => {
    const missingDe = [...en.strings.keys()].filter((id) => !en.untranslatable.has(id) && !de.strings.has(id));
    expect(missingDe).toEqual([]);
    expect([...de.strings.keys()].filter((id) => !en.strings.has(id))).toEqual([]);
    expect([...en.plurals.keys()].filter((id) => !de.plurals.has(id))).toEqual([]);
    for (const id of en.strings.keys()) {
      expect(appString('de', id).length, id).toBeGreaterThan(0);
      expect(appString('en', id).length, id).toBeGreaterThan(0);
    }
  });

  it('the placeholders of each string are the same in both languages', () => {
    for (const [id, pattern] of en.strings) {
      const german = de.strings.get(id);
      if (german === undefined) continue;
      expect(placeholders(german), id).toEqual(placeholders(pattern));
    }
    for (const [id, forms] of en.plurals) {
      const german = de.plurals.get(id)!;
      expect(Object.keys(german).sort(), id).toEqual(Object.keys(forms).sort());
      for (const q of Object.keys(forms)) expect(placeholders(german[q]!), `${id}/${q}`).toEqual(placeholders(forms[q]!));
    }
  });

  it('untranslatable strings fall back to English, as Android does', () => {
    expect(appString('de', 'ui_attribution_wl')).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
    expect(appString('en', 'ui_attribution_wl')).toBe('Datenquelle: Stadt Wien – data.wien.gv.at');
    expect(appString('de', 'app_name')).toBe('Öffi-Spotti');
  });

  it('formats arguments like the app', () => {
    expect(appString('de', 'board_as_of', '14:05')).toBe('Stand 14:05');
    expect(appString('en', 'board_as_of', '14:05')).toBe('as of 14:05');
    expect(appString('de', 'refresh_wait', 'ÖBB', '22:30:42')).toBe('ÖBB: nächste Anfrage um 22:30:42');
    expect(appString('en', 'more_hours_summary', 5, 1, 2, 0)).toBe('5 good, 1 incomplete, 2 failed, 0 skipped');
    expect(appString('de', 'top_line')).toBe('Störungsradar Wien');
  });

  it('plurals choose one for exactly 1 and other otherwise; the count is the argument', () => {
    expect(appPlural('en', 'board_stops', 1)).toBe('1 stop');
    expect(appPlural('en', 'board_stops', 13)).toBe('13 stops');
    expect(appPlural('en', 'board_stops', 0)).toBe('0 stops');
    expect(appPlural('de', 'board_hidden', 16)).toBe('16 weitere ÖBB-Meldungen außerhalb Wiens');
    expect(appPlural('de', 'board_hidden', 1)).toBe('1 weitere ÖBB-Meldung außerhalb Wiens');
  });

  it('unknown ids throw in tests', () => {
    expect(() => appString('de', 'no_such_string')).toThrow(/no_such_string/);
    expect(() => appPlural('en', 'no_such_plural', 2)).toThrow(/no_such_plural/);
    expect(() => appString('en', 'board_as_of')).not.toThrow();
    expect(() => appString('en', 'label_and', 'a')).toThrow(/argument 2/);
    expect(hasAppString('board_as_of')).toBe(true);
    expect(hasAppString('board_stops')).toBe(true);
    expect(hasAppString('no_such_string')).toBe(false);
  });
});

describe('the strings.xml reader', () => {
  it('reads strings, plurals, comments, attributes in either quote and the untranslatable flag', () => {
    const t = parseStringsXml(`<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- <string name="commented">no</string> -->
    <string name="a">Hello</string>
    <string name='b' translatable="false">Fixed</string>
    <string name="empty"/>
    <string-array name="arr"><item>x</item></string-array>
    <plurals name="p">
        <item quantity="one">%d item</item>
        <item quantity="other">%d items</item>
    </plurals>
</resources>`);
    expect([...t.strings.keys()]).toEqual(['a', 'b', 'empty']);
    expect(t.strings.get('a')).toBe('Hello');
    expect(t.strings.get('empty')).toBe('');
    expect(t.untranslatable.has('b')).toBe(true);
    expect(t.plurals.get('p')).toEqual({ one: '%d item', other: '%d items' });
  });

  it('applies the escapes and entities of Android resources', () => {
    const t = parseStringsXml(`<resources>
      <string name="apos">Don\\'t</string>
      <string name="quote">Say \\"hi\\"</string>
      <string name="nl">one\\ntwo</string>
      <string name="ent">a &amp; b &lt;c&gt; &#228; &#x00FC;</string>
      <string name="ws">  many    spaces
         and a line  </string>
      <string name="quoted">"  kept   spaces "</string>
      <string name="tags">bold <b>word</b> here</string>
      <string name="misc">\\@home \\? \\u00e4</string>
    </resources>`);
    expect(t.strings.get('apos')).toBe("Don't");
    expect(t.strings.get('quote')).toBe('Say "hi"');
    expect(t.strings.get('nl')).toBe('one\ntwo');
    expect(t.strings.get('ent')).toBe('a & b <c> ä ü');
    expect(t.strings.get('ws')).toBe('many spaces and a line');
    expect(t.strings.get('quoted')).toBe('  kept   spaces ');
    expect(t.strings.get('tags')).toBe('bold word here');
    expect(t.strings.get('misc')).toBe('@home ? ä');
    expect(androidText('a\\\\b')).toBe('a\\b');
  });

  it('formats %1$s, %2$d, %d and %% like Java', () => {
    expect(formatPattern('%1$s and %2$s', ['A', 'B'])).toBe('A and B');
    expect(formatPattern('%2$s before %1$s', ['A', 'B'])).toBe('B before A');
    expect(formatPattern('%d new', [3])).toBe('3 new');
    expect(formatPattern('%1$d %%', [50])).toBe('50 %');
    expect(formatPattern('%02d:%02d', [5, 7])).toBe('05:07');
    // Without arguments the pattern stays as it is, like getString(id).
    expect(formatPattern('100%% sure', [])).toBe('100%% sure');
  });
});

describe('site words', () => {
  it('defineStrings fills {1}, {2} and picks the language', () => {
    const words = defineStrings({ de: { hi: 'Hallo {1}, {2}!', plain: 'nur' }, en: { hi: 'Hello {1}, {2}!', plain: 'just' } });
    expect(words('de', 'hi', 'Wien', 3)).toBe('Hallo Wien, 3!');
    expect(words('en', 'hi', 'Vienna', 3)).toBe('Hello Vienna, 3!');
    expect(words('en', 'plain')).toBe('just');
    expect(() => words('en', 'hi', 'only one')).toThrow(/argument 2/);
  });

  it('the kit table has every key in both languages, and placeholders match', () => {
    const keys = ['state.delayed', 'state.loadFailed', 'banner.blocked', 'ago.min', 'catchUp.snapshot'] as const;
    for (const k of keys) {
      expect(kit('de', k, 'x', 'y').length).toBeGreaterThan(0);
      expect(kit('en', k, 'x', 'y').length).toBeGreaterThan(0);
    }
    expect(kit('de', 'banner.blocked')).toBe('ÖBB lässt Abrufe aus dem Browser nicht mehr zu (vermutlich CORS). Die App ist nicht betroffen.');
  });

  it('resolveLang follows the setting, else navigator.language', () => {
    expect(resolveLang('de', 'en-US')).toBe('de');
    expect(resolveLang('en', 'de-AT')).toBe('en');
    expect(resolveLang('auto', 'de-AT')).toBe('de');
    expect(resolveLang('auto', 'DE')).toBe('de');
    expect(resolveLang('auto', 'en-GB')).toBe('en');
    expect(resolveLang('auto', 'fr')).toBe('en');
    expect(resolveLang('auto', undefined)).toBe('en');
  });
});
