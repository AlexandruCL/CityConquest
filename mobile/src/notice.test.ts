import { noticeFor } from './notice';

const NOW = new Date('2026-12-04T10:00:00Z');
const REVERTED = { type: 'alert', kind: 'CAPTURE_REVERTED', h3: '891ec2a1d23ffff', owner: 'RED' } as const;

test('captureReversedTextUsesHexTail', () => {
  expect(noticeFor(REVERTED, NOW)?.text).toBe('Capture reversed: hex …1d23');
});

test('captureReversedShowsFourSeconds', () => {
  expect(noticeFor(REVERTED, NOW)?.ms).toBe(4000);
});
