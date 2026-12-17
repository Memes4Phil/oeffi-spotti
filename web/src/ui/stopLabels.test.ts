import { describe, expect, it } from 'vitest';
import type { IncidentJson } from '../contract';
import { golden } from '../../test/support/golden';
import { loadStopLabels, parseStopLabels, stopLabelsOf } from './stopLabels';

describe('stop labels', () => {
  const small = parseStopLabels('Am Platz;1,2\nÄußere Gasse;3\nBurgtor;4\n\n;9\nkaputt\nZoo;5,x\n');

  it('names each stop once, in the order of the file', () => {
    expect(small.all([5, 2, 1, 1])).toEqual(['Am Platz', 'Zoo']);
    expect(small.short([5, 2, 1])).toBe('Am Platz · Zoo');
  });

  it('cuts a long list in the row only', () => {
    expect(small.short([1, 3, 4])).toBe('Am Platz · Äußere Gasse · Burgtor');
    expect(small.short([1, 3, 4, 5])).toBe('Am Platz · Äußere Gasse · Burgtor · +1');
    expect(small.all([1, 3, 4, 5])).toEqual(['Am Platz', 'Äußere Gasse', 'Burgtor', 'Zoo']);
  });

  it('counts numbers without a name and never hides them', () => {
    expect(small.all([5, 77, 78])).toEqual(['Zoo', '+2']);
    expect(small.short([1, 3, 4, 5, 77])).toBe('Am Platz · Äußere Gasse · Burgtor · +2');
    expect(small.short([77])).toBe(null);
    expect(small.all([77])).toEqual([]);
    expect(stopLabelsOf({}).short([1])).toBe(null);
  });

  it('the packed file names every stop of the recorded answer', async () => {
    const labels = await loadStopLabels();
    const ids = [...new Set(golden<IncidentJson[]>('pc-1657', 'incidents.json').flatMap((i) => i.stops))];
    expect(ids.length).toBeGreaterThan(90);
    expect(ids.filter((id) => !labels.all([id]).length)).toEqual([]);
  });
});
