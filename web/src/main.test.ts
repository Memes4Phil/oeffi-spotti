import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// The lock of "Run checks": at least 60 s between two runs, also across tabs.
// Nothing leaves the test: fetch, the page and the storage are replaced before the page script loads.

const LAST_RUN_KEY = 'oeffiSpotti.phase0.lastRunAt';

function fakeElement() {
  const listeners: Record<string, () => unknown> = {};
  return {
    textContent: '',
    value: '',
    className: '',
    lang: '',
    disabled: false,
    append() {},
    replaceChildren() {},
    select() {},
    addEventListener(type: string, listener: () => unknown) {
      listeners[type] = listener;
    },
    click() {
      listeners.click?.();
    },
  };
}

/** Loads the page script into a stand-in page. Every request takes 10 s and then fails. */
async function loadPage(stored: Record<string, string>) {
  const elements = new Map<string, ReturnType<typeof fakeElement>>();
  const byId = (id: string) => {
    if (!elements.has(id)) elements.set(id, fakeElement());
    return elements.get(id)!;
  };
  vi.stubGlobal('document', {
    title: '',
    documentElement: fakeElement(),
    getElementById: byId,
    createElement: () => fakeElement(),
  });
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => stored[key] ?? null,
    setItem: (key: string, value: string) => {
      stored[key] = value;
    },
  });
  vi.stubGlobal('location', { origin: 'http://localhost' });
  vi.stubGlobal('navigator', { language: 'en', userAgent: 'test' });
  const fetchMock = vi.fn(
    () => new Promise<Response>((_, reject) => setTimeout(() => reject(new Error('no network in tests')), 10_000)),
  );
  vi.stubGlobal('fetch', fetchMock);
  if (globalThis.fetch !== fetchMock) throw new Error('fetch is not replaced: refusing to load the page script');
  await import('./main');
  return { run: byId('run'), fetchMock };
}

describe('the 60-second lock of "Run checks"', () => {
  beforeEach(() => {
    vi.resetModules();
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('counts the minute from the end of a run, not from the click', async () => {
    const stored: Record<string, string> = {};
    const { run, fetchMock } = await loadPage(stored);
    expect(run.disabled).toBe(false);

    const clickedAt = Date.now();
    run.click();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(run.disabled).toBe(true);

    // Three requests of 10 s each: the last one leaves 20 s after the click.
    await vi.advanceTimersByTimeAsync(30_000);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(Number(stored[LAST_RUN_KEY])).toBe(clickedAt + 30_000);

    // 61 s after the click, but only 31 s after the run ended: still locked.
    await vi.advanceTimersByTimeAsync(31_000);
    expect(run.disabled).toBe(true);
    run.click();
    expect(fetchMock).toHaveBeenCalledTimes(3);

    // 61 s after the run ended.
    await vi.advanceTimersByTimeAsync(30_000);
    expect(run.disabled).toBe(false);
    run.click();
    expect(fetchMock).toHaveBeenCalledTimes(4);
    // Let that run end here, while fetch is still replaced.
    await vi.advanceTimersByTimeAsync(30_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
  });

  it('honours a run that another tab stamped after this page was loaded', async () => {
    const stored: Record<string, string> = {};
    const { run, fetchMock } = await loadPage(stored);
    expect(run.disabled).toBe(false);

    stored[LAST_RUN_KEY] = String(Date.now());
    run.click();
    expect(fetchMock).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(run.disabled).toBe(true);

    await vi.advanceTimersByTimeAsync(60_000);
    expect(run.disabled).toBe(false);
  });
});
