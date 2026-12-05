import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { ProfileScreen } from './ProfileScreen';
import { fetchMe, fetchPlayerRanks } from '../api';
import { TEAM_COLOURS } from '../teams';

// useFocusEffect needs a NavigationContainer; the mock runs the callback on mount instead.
jest.mock('@react-navigation/native', () => ({ useFocusEffect: (cb: () => void) => require('react').useEffect(cb, [cb]) }));
jest.mock('../api', () => ({ fetchMe: jest.fn(), fetchPlayerRanks: jest.fn() }));

const me = fetchMe as jest.Mock;
const ranks = fetchPlayerRanks as jest.Mock;
const player = { playerId: 'pl_0417', handle: 'alex1', teamId: 'RED' as const };
const show = () => act(async () => { await render(<ProfileScreen player={player} />); });
const local = (d: number, h: number, m = 0) => new Date(2026, 11, d, h, m).toISOString();
const DAY = 24 * 3600 * 1000;

beforeEach(() => {
  jest.clearAllMocks();
  me.mockResolvedValue({ player, sanctions: [] });
  ranks.mockResolvedValue([]);
});

test('showsHandleAndTeam', async () => {
  await show();
  expect(screen.getByText('alex1')).toBeTruthy();
  expect(screen.getByText('RED')).toHaveStyle({ color: TEAM_COLOURS.RED });
});

test('showsRankAndScore', async () => {
  ranks.mockResolvedValue([{ rank: 1, id: 'pl_other', score: 99 }, { rank: 7, id: 'pl_0417', score: 320 }]);
  await show();
  expect(screen.getByText(/^Rank 7\s+Score 320$/)).toBeTruthy();
});

test('absentFromLeaderboardShowsNotRankedYet', async () => {
  ranks.mockResolvedValue([{ rank: 1, id: 'pl_other', score: 99 }]);
  await show();
  expect(screen.getByText('Not ranked yet')).toBeTruthy();
});

test('sanctionsShowNone', async () => {
  me.mockResolvedValue({ player, sanctions: [] });
  await show();
  expect(screen.getByText('Sanctions and warnings')).toBeTruthy();
  expect(screen.getByText('None')).toBeTruthy();
});

test('meErrorShowsRetry', async () => {
  me.mockRejectedValueOnce(new Error('HTTP 500'));
  ranks.mockResolvedValue([{ rank: 7, id: 'pl_0417', score: 320 }]);
  await show();
  // "You" and "Sanctions and warnings" share one fetchMe call, so both show the error.
  expect(screen.getAllByText(/^Could not reach the server/)).toHaveLength(2);
  expect(screen.getByText(/^Rank 7\s+Score 320$/)).toBeTruthy();
  await act(async () => { fireEvent.press(screen.getAllByRole('button', { name: 'Retry' })[0]); });
  expect(me).toHaveBeenCalledTimes(2);
  expect(ranks).toHaveBeenCalledTimes(1);
  expect(screen.getByText('alex1')).toBeTruthy();
  expect(screen.getByText('None')).toBeTruthy();
});

test('noSanctionsShowsNone', async () => {
  me.mockResolvedValue({ player, sanctions: [] });
  await show();
  expect(screen.getByText('None')).toBeTruthy();
});

test('warningRowShowsDate', async () => {
  me.mockResolvedValue({ player, sanctions: [{ level: 'WARN', startsAt: local(4, 9), endsAt: null, proposalId: 'p1' }] });
  await show();
  expect(screen.getByText(/^Warning\s+4 Dec$/)).toBeTruthy();
  expect(screen.queryByText('None')).toBeNull();
});

test('activeSuspensionShowsUntil', async () => {
  const startsAt = new Date(Date.now() - 3600_000).toISOString();
  const end = new Date(Date.now() + 2 * DAY);
  me.mockResolvedValue({ player, sanctions: [{ level: 'SUSPEND_24H', startsAt, endsAt: end.toISOString(), proposalId: 'p2' }] });
  await show();
  const mon = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'][end.getMonth()];
  const hhmm = `${String(end.getHours()).padStart(2, '0')}:${String(end.getMinutes()).padStart(2, '0')}`;
  expect(screen.getByText(`Suspended until ${end.getDate()} ${mon} ${hhmm}`)).toBeTruthy();
});

test('endedSuspensionShowsLengthAndDate', async () => {
  me.mockResolvedValue({ player, sanctions: [
    { level: 'SUSPEND_24H', startsAt: local(1, 9), endsAt: local(2, 9), proposalId: 'p3' },
    { level: 'SUSPEND_7D', startsAt: local(3, 9), endsAt: local(10, 9), proposalId: 'p4' },
  ] });
  jest.useFakeTimers({ now: new Date(2027, 0, 1), doNotFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'setImmediate', 'clearImmediate', 'nextTick', 'queueMicrotask', 'performance'] });
  try {
    await show();
  } finally {
    jest.useRealTimers();
  }
  expect(screen.getByText(/^Suspended 24 h\s+1 Dec$/)).toBeTruthy();
  expect(screen.getByText(/^Suspended 7 days\s+3 Dec$/)).toBeTruthy();
  expect(screen.queryByText(/Suspended until/)).toBeNull();
});

test('sanctionsKeyChangeReloadsProfile', async () => {
  const { rerender } = await act(async () => render(<ProfileScreen player={player} sanctionsKey={0} />));
  expect(me).toHaveBeenCalledTimes(1);
  expect(screen.getByText('None')).toBeTruthy();
  me.mockResolvedValue({ player, sanctions: [{ level: 'WARN', startsAt: local(4, 9), endsAt: null, proposalId: 'p1' }] });
  await act(async () => { rerender(<ProfileScreen player={player} sanctionsKey={1} />); });
  expect(me).toHaveBeenCalledTimes(2);
  expect(screen.getByText(/^Warning\s+4 Dec$/)).toBeTruthy();
});

test('retryIsAButtonWithBorder', async () => {
  me.mockRejectedValueOnce(new Error('HTTP 500'));
  await show();
  const buttons = screen.getAllByRole('button', { name: 'Retry' });
  expect(buttons).toHaveLength(2);
  for (const b of buttons) expect(b).toHaveStyle({ borderWidth: 1, borderColor: '#1F2937' });
});

test('decimalScoreShowsAtMostTwoDecimals', async () => {
  ranks.mockResolvedValue([{ rank: 7, id: 'pl_0417', score: 32.10000000004 }]);
  await show();
  expect(screen.getByText('Rank 7  Score 32.1')).toBeTruthy();
});
