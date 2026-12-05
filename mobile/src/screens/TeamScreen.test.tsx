import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { TeamScreen } from './TeamScreen';
import { fetchDominance, fetchTeamRanks } from '../api';

// useFocusEffect needs a NavigationContainer; the mock runs the callback on mount instead.
jest.mock('@react-navigation/native', () => ({ useFocusEffect: (cb: () => void) => require('react').useEffect(cb, [cb]) }));
jest.mock('../api', () => ({ fetchTeamRanks: jest.fn(), fetchDominance: jest.fn() }));

const ranks = fetchTeamRanks as jest.Mock;
const dominance = fetchDominance as jest.Mock;
const player = { playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' as const };
const show = () => act(async () => { await render(<TeamScreen player={player} alerts={[]} />); });

beforeEach(() => {
  jest.clearAllMocks();
  ranks.mockResolvedValue([]);
  dominance.mockResolvedValue([]);
});

test('showsPointsInRankOrder', async () => {
  ranks.mockResolvedValue([
    { rank: 2, id: 'RED', score: 40 },
    { rank: 1, id: 'BLUE', score: 90 },
    { rank: 3, id: 'GREEN', score: 10 },
  ]);
  await show();
  const text = screen.getAllByText(/^(RED|BLUE|GREEN) \d+$/).map((n) => n.props.children.join(''));
  expect(text).toEqual(['BLUE 90', 'RED 40', 'GREEN 10']);
});

test('emptyPointsShowsNoPointsYet', async () => {
  await show();
  expect(screen.getByText(/^No points yet/)).toBeTruthy();
});

test('topHexesAreMyTeamsTopFive', async () => {
  const row = (h3: string, blue: number) => ({ h3, timeShare: { BLUE: blue, RED: 0.99 }, captures: 0, visits: 0 });
  dominance.mockResolvedValue([
    row('8900000000a1f', 0.1), row('8900000000a2f', 0.5), row('8900000000a3f', 0.57),
    row('8900000000a4f', 0.2), row('8900000000a5f', 0.3), row('8900000000a6f', 0.05),
    row('8900000000a7f', 0),
  ]);
  await show();
  const shown = screen.getAllByText(/^…00a\d\s+\d+%$/).map((n) => n.props.children);
  expect(shown).toEqual(['…00a3  57%', '…00a2  50%', '…00a5  30%', '…00a4  20%', '…00a1  10%']);
});

test('dominanceErrorShowsRetryAndPointsStillShow', async () => {
  ranks.mockResolvedValue([{ rank: 1, id: 'BLUE', score: 90 }]);
  dominance.mockRejectedValueOnce(new Error('HTTP 500'));
  await show();
  expect(screen.getByText('BLUE 90')).toBeTruthy();
  expect(screen.getByText(/^Could not reach the server/)).toBeTruthy();
  dominance.mockResolvedValue([{ h3: '89000000abcdf', timeShare: { BLUE: 0.57 }, captures: 0, visits: 0 }]);
  await act(async () => { fireEvent.press(screen.getByText('Retry')); });
  expect(dominance).toHaveBeenCalledTimes(2);
  expect(screen.getByText(/^…abcd\s+57%$/)).toBeTruthy();
});

test('retryIsAButtonWithBorder', async () => {
  dominance.mockRejectedValueOnce(new Error('HTTP 500'));
  await show();
  expect(screen.getByRole('button', { name: 'Retry' })).toHaveStyle({ borderWidth: 1, borderColor: '#1F2937' });
});

test('decimalPointsShowAtMostTwoDecimals', async () => {
  ranks.mockResolvedValue([{ rank: 1, id: 'BLUE', score: 718.2500000001 }, { rank: 2, id: 'RED', score: 593 }]);
  await show();
  expect(screen.getByText(/^BLUE 718\.25$/)).toBeTruthy();
  expect(screen.getByText(/^RED 593$/)).toBeTruthy();
});

test('loadingNamesTheSection', async () => {
  ranks.mockReturnValue(new Promise(() => {}));
  dominance.mockReturnValue(new Promise(() => {}));
  await show();
  expect(screen.getByText('Loading points…')).toBeTruthy();
  expect(screen.getByText('Loading top hexes…')).toBeTruthy();
});
