import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { JoinScreen } from './JoinScreen';
import { ApiError, fetchMe, joinPlayer } from '../api';
import { loadPlayer } from '../storage';

jest.mock('../config', () => ({
  config: { gatewayWsUrl: 'ws://10.0.2.2:8082/play', queryUrl: 'http://10.0.2.2:8085', ledgerUrl: 'http://10.0.2.2:8081' },
}));
jest.mock('../api', () => ({
  ...jest.requireActual('../api'),
  joinPlayer: jest.fn(),
  fetchMe: jest.fn(),
}));

const joinMock = joinPlayer as jest.Mock;
const meMock = fetchMe as jest.Mock;
const onJoined = jest.fn();

beforeEach(async () => {
  jest.clearAllMocks();
  await AsyncStorage.clear();
});

const submit = async (handle = 'alex1') => {
  await render(<JoinScreen onJoined={onJoined} />);
  await fireEvent.changeText(screen.getByPlaceholderText(/Handle/), handle);
  await act(async () => {
    await fireEvent.press(screen.getByText('Join'));
  });
};

test('joinSavesPlayerAndContinues', async () => {
  joinMock.mockImplementation(async (p) => p);
  await render(<JoinScreen onJoined={onJoined} />);
  await fireEvent.changeText(screen.getByPlaceholderText(/Handle/), 'alex1');
  await fireEvent.press(screen.getByText('BLUE'));
  await act(async () => {
    await fireEvent.press(screen.getByText('Join'));
  });
  const sent = joinMock.mock.calls[0][0];
  expect(sent).toMatchObject({ handle: 'alex1', teamId: 'BLUE' });
  expect(await loadPlayer()).toEqual(sent);
  expect(onJoined).toHaveBeenCalledWith(sent);
});

test('shortHandleShowsHandleRule', async () => {
  joinMock.mockRejectedValue(new ApiError(400, 'bad'));
  await submit('ab');
  expect(screen.getByText('Handle must be 3 to 20 characters.')).toBeTruthy();
  expect(onJoined).not.toHaveBeenCalled();
  expect(await loadPlayer()).toBeNull();
});

test('takenHandleShowsTryAnother', async () => {
  joinMock.mockRejectedValue(new ApiError(409, 'taken'));
  meMock.mockRejectedValue(new ApiError(404, 'none'));
  await submit();
  expect(screen.getByText('That handle is taken. Try another.')).toBeTruthy();
  expect(onJoined).not.toHaveBeenCalled();
});

test('alreadyJoinedContinuesWithMe', async () => {
  const me = { playerId: 'pl_server', handle: 'alex1', teamId: 'GREEN' };
  joinMock.mockRejectedValue(new ApiError(409, 'exists'));
  meMock.mockResolvedValue({ player: me, sanctions: [] });
  await submit();
  expect(meMock).toHaveBeenCalledWith(joinMock.mock.calls[0][0].playerId);
  expect(await loadPlayer()).toEqual(me);
  expect(onJoined).toHaveBeenCalledWith(me);
  expect(screen.queryByText('That handle is taken. Try another.')).toBeNull();
});

test('serverDownShowsTryAgain', async () => {
  joinMock.mockRejectedValue(new TypeError('Network request failed'));
  await submit();
  expect(screen.getByText('Could not reach the server. Try again.')).toBeTruthy();
  expect(onJoined).not.toHaveBeenCalled();
});

test('buttonDisabledWhileJoining', async () => {
  let release!: (p: unknown) => void;
  joinMock.mockReturnValue(new Promise((r) => (release = r)));
  await render(<JoinScreen onJoined={onJoined} />);
  await fireEvent.changeText(screen.getByPlaceholderText(/Handle/), 'alex1');
  void fireEvent.press(screen.getByText('Join'));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Join' })).toBeDisabled());
  await act(async () => release({ playerId: 'p', handle: 'alex1', teamId: 'RED' }));
});
