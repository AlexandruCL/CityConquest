import { noticeFor } from './notice';

const NOW = new Date('2026-12-04T10:00:00Z');
const REVERTED = { type: 'alert', kind: 'CAPTURE_REVERTED', h3: '891ec2a1d23ffff', owner: 'RED' } as const;

test('captureReversedTextUsesHexTail', () => {
  expect(noticeFor(REVERTED, NOW)?.text).toBe('Capture reversed: hex …1d23');
});

test('captureReversedShowsFourSeconds', () => {
  expect(noticeFor(REVERTED, NOW)?.ms).toBe(4000);
});

const at = (h: number, m: number) => {
  const d = new Date(2026, 11, 4, h, m); // local, as the notice formats local time
  return d.toISOString();
};

test('warnNoticeText', () => {
  expect(noticeFor({ type: 'alert', kind: 'SANCTIONED', level: 'WARN', endsAt: null }, NOW)?.text).toBe('You received a warning. Play fair.');
});

test('suspensionNoticeShowsEndTime', () => {
  const endsAt = at(9, 5);
  expect(noticeFor({ type: 'alert', kind: 'SANCTIONED', level: 'SUSPEND_24H', endsAt }, NOW)?.text).toBe('You are suspended until 4 Dec 09:05.');
  expect(noticeFor({ type: 'alert', kind: 'SANCTIONED', level: 'SUSPEND_7D', endsAt }, NOW)?.text).toBe('You are suspended until 4 Dec 09:05.');
});

test('sanctionNoticeShowsSixSeconds', () => {
  const endsAt = at(9, 5);
  expect(noticeFor({ type: 'alert', kind: 'SANCTIONED', level: 'WARN', endsAt: null }, NOW)?.ms).toBe(6000);
  expect(noticeFor({ type: 'alert', kind: 'SANCTIONED', level: 'SUSPEND_7D', endsAt }, NOW)?.ms).toBe(6000);
});
