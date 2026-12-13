// Whether this run of the snapshot job may send its one request (website.md 1.5, step 2). Pure.
// No request when the previous completed run started less than 4 minutes ago or the newest recorded poll is
// younger than that (spacing), or after k >= 2 recorded failures in a row until min(60, 5 * 2^(k-1)) minutes
// after the last one (backoff: 10, 20, 40, 60, 60 … minutes).

export const MIN_SPACING_MS = 240_000;
const MIN = 60_000;

/** The wait after k consecutive recorded failures; 0 below two. */
export function backoffMs(k) {
  return k < 2 ? 0 : Math.min(60, 5 * 2 ** (k - 1)) * MIN;
}

/**
 * @param log the delivery log as read
 * @param now epoch ms
 * @param prevRunStartedAt start of the previous completed run of the workflow (epoch ms), or null when unknown
 * @returns {{request: true} | {request: false, reason: 'spacing' | 'backoff', until: number}}
 */
export function decide(log, now, prevRunStartedAt) {
  const polls = log.polls;
  const last = polls.length ? polls[polls.length - 1] : null;
  const lastAt = last ? Date.parse(last.at) : null;
  const spacing = [];
  if (prevRunStartedAt != null && Number.isFinite(prevRunStartedAt) && now - prevRunStartedAt < MIN_SPACING_MS) spacing.push(prevRunStartedAt + MIN_SPACING_MS);
  if (lastAt != null && now - lastAt < MIN_SPACING_MS) spacing.push(lastAt + MIN_SPACING_MS);
  if (spacing.length) return { request: false, reason: 'spacing', until: Math.max(...spacing) };
  let k = 0;
  for (let i = polls.length - 1; i >= 0 && polls[i].outcome !== 'OK'; i--) k++;
  if (k >= 2 && now < lastAt + backoffMs(k)) return { request: false, reason: 'backoff', until: lastAt + backoffMs(k) };
  return { request: true };
}
