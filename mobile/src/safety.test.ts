import { INITIAL_SAFETY, nextSafety, overlaySpeedKmh, SAFETY_SPEED_KMH, type Safety } from './safety';

const FAST = 25;
const SLOW = 5;
const feed = (s: Safety, ...speeds: (number | null | undefined)[]) => speeds.reduce(nextSafety, s);
const SHOWN: Safety = { shown: true, run: 0 };

test('oneFastFixDoesNotShow', () => {
  expect(feed(INITIAL_SAFETY, FAST).shown).toBe(false);
});

test('twoFastFixesShow', () => {
  expect(feed(INITIAL_SAFETY, FAST, FAST).shown).toBe(true);
});

test('oneSlowFixKeepsItShown', () => {
  expect(feed(SHOWN, SLOW).shown).toBe(true);
});

test('twoSlowFixesHide', () => {
  expect(feed(SHOWN, SLOW, SLOW).shown).toBe(false);
});

test('exactlyTwentyCountsAsSlow', () => {
  expect(feed(INITIAL_SAFETY, SAFETY_SPEED_KMH, SAFETY_SPEED_KMH, SAFETY_SPEED_KMH).shown).toBe(false);
  expect(feed(SHOWN, SAFETY_SPEED_KMH, SAFETY_SPEED_KMH).shown).toBe(false);
});

test('missingSpeedCountsAsSlow', () => {
  expect(feed(INITIAL_SAFETY, null, undefined, null).shown).toBe(false);
  expect(feed(SHOWN, null, undefined).shown).toBe(false);
});

test('reportedSpeedWinsWhenAboveZero', () => {
  const prev = { lat: 45.75, lon: 21.22, t: 0 };
  const cur = { lat: 45.7518, lon: 21.22, t: 2000, reportedKmh: 7 };
  expect(overlaySpeedKmh(prev, cur)).toBe(7);
});

test('missingReportedSpeedIsComputedFromFixes', () => {
  const prev = { lat: 45.75, lon: 21.22, t: 0 };
  // 0.0018 degrees of latitude is about 200 m, over 2 s
  const cur = { lat: 45.7518, lon: 21.22, t: 2000, reportedKmh: null };
  expect(overlaySpeedKmh(prev, cur)).toBeCloseTo(360, -1);
});

test('noPreviousFixGivesZero', () => {
  expect(overlaySpeedKmh(null, { lat: 45.75, lon: 21.22, t: 0, reportedKmh: null })).toBe(0);
});
