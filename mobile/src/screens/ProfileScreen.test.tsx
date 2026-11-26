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

beforeEach(() => {
  jest.clearAllMocks();
  me.mockResolvedValue(player);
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
  await show();
  expect(screen.getByText('Sanctions and warnings')).toBeTruthy();
  expect(screen.getByText('None')).toBeTruthy();
});

test('meErrorShowsRetry', async () => {
  me.mockRejectedValueOnce(new Error('HTTP 500'));
  ranks.mockResolvedValue([{ rank: 7, id: 'pl_0417', score: 320 }]);
  await show();
  expect(screen.getByText('Could not load.')).toBeTruthy();
  expect(screen.getByText(/^Rank 7\s+Score 320$/)).toBeTruthy();
  await act(async () => { fireEvent.press(screen.getByRole('button', { name: 'Retry' })); });
  expect(me).toHaveBeenCalledTimes(2);
  expect(ranks).toHaveBeenCalledTimes(1);
  expect(screen.getByText('alex1')).toBeTruthy();
});
