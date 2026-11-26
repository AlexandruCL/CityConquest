import { alertText, nextAlerts, type AlertState } from './alerts';
import type { HexProgress, TeamId } from './types';

const frame = (h3: string, owner: TeamId | null, contested: boolean): HexProgress => ({
  type: 'hexProgress', h3, owner, contested,
  progress: { RED: 0, BLUE: 0, GREEN: 0 }, presence: { RED: 0, BLUE: 0, GREEN: 0 },
});
const EMPTY: AlertState = { alerts: [], lastContested: {} };
const NOW = new Date(2026, 10, 26, 9, 5);

test('contestedOwnHexAlertsOnce', () => {
  const s1 = nextAlerts(EMPTY.alerts, EMPTY.lastContested, frame('89abc', 'BLUE', true), 'BLUE', NOW);
  expect(s1.alerts).toEqual([{ h3: '89abc', time: '09:05' }]);
  const s2 = nextAlerts(s1.alerts, s1.lastContested, frame('89abc', 'BLUE', true), 'BLUE', NOW);
  expect(s2.alerts).toHaveLength(1);
});

test('otherTeamsHexDoesNotAlert', () => {
  const s = nextAlerts([], {}, frame('89abc', 'RED', true), 'BLUE', NOW);
  expect(s.alerts).toEqual([]);
});

test('uncontestedThenContestedAlertsAgain', () => {
  let s = nextAlerts([], {}, frame('89abc', 'BLUE', true), 'BLUE', NOW);
  s = nextAlerts(s.alerts, s.lastContested, frame('89abc', 'BLUE', false), 'BLUE', NOW);
  s = nextAlerts(s.alerts, s.lastContested, frame('89abc', 'BLUE', true), 'BLUE', NOW);
  expect(s.alerts).toHaveLength(2);
});

test('keepsNewestTwenty', () => {
  let s = EMPTY;
  for (let i = 0; i < 25; i++) s = nextAlerts(s.alerts, s.lastContested, frame(`8${String(i).padStart(4, '0')}`, 'BLUE', true), 'BLUE', NOW);
  expect(s.alerts).toHaveLength(20);
  expect(s.alerts[0].h3).toBe('80024');
  expect(s.alerts[19].h3).toBe('80005');
});

test('textUsesFourCharacters', () => {
  expect(alertText({ h3: '891e2a3b4c5ffff', time: '09:05' })).toBe('Hex …b4c5 is under attack  09:05');
});
