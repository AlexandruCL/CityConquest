import { act, fireEvent, render, screen } from '@testing-library/react-native';
import * as Location from 'expo-location';
import App from '../../App';
import { PlayScreen } from './PlayScreen';
import { fetchHexes } from '../api';
import { connectGateway } from '../gateway';

// Jest does not load mobile/.env, so config gets the .env.example values.
jest.mock('../config', () => ({
  config: { gatewayWsUrl: 'ws://10.0.2.2:8082/play', queryUrl: 'http://10.0.2.2:8085', ledgerUrl: 'http://10.0.2.2:8081' },
}));
jest.mock('expo-location', () => ({
  Accuracy: { High: 5 },
  requestForegroundPermissionsAsync: jest.fn(),
  getForegroundPermissionsAsync: jest.fn(),
  watchPositionAsync: jest.fn(),
}));
jest.mock('react-native-maps', () => {
  const { View } = require('react-native');
  return { __esModule: true, default: (p: any) => <View testID="map">{p.children}</View>, Polygon: () => null };
});
jest.mock('../api', () => ({ fetchHexes: jest.fn() }));
jest.mock('../gateway', () => ({ connectGateway: jest.fn() }));

const location = Location as jest.Mocked<typeof Location>;
const fetchHexesMock = fetchHexes as jest.Mock;
const connectMock = connectGateway as jest.Mock;
let onFix: (loc: unknown) => void;

beforeEach(() => {
  jest.clearAllMocks();
  connectMock.mockReturnValue({ sendPosition: jest.fn(), close: jest.fn() });
  fetchHexesMock.mockResolvedValue([]);
  location.watchPositionAsync.mockImplementation((async (_o: unknown, cb: (loc: unknown) => void) => {
    onFix = cb;
    return { remove: jest.fn() };
  }) as never);
});

const firstFix = () =>
  act(async () => {
    onFix({ coords: { latitude: 45.75372, longitude: 21.22571, accuracy: 8, speed: 1 }, mocked: false });
  });

test('refusedPermissionShowsThePermissionScreenAndNoMap', async () => {
  let answer!: (r: never) => void;
  location.requestForegroundPermissionsAsync.mockReturnValue(new Promise((r) => (answer = r)));
  await render(<App />);
  expect(screen.getByText('Checking location permission')).toBeTruthy();
  await act(async () => answer({ granted: false } as never));
  expect(await screen.findByText('CityConquest needs your location to play')).toBeTruthy();
  expect(screen.getByText('Open settings')).toBeTruthy();
  expect(screen.queryByTestId('map')).toBeNull();
});

test('showsFindingYourLocationBeforeTheFirstFix', async () => {
  await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} />);
  expect(screen.getByText('Finding your location')).toBeTruthy();
  expect(screen.queryByTestId('map')).toBeNull();
  await firstFix();
  expect(screen.queryByText('Finding your location')).toBeNull();
  expect(screen.getByTestId('map')).toBeTruthy();
});

test('failedHexFetchShowsRetryAndRetryFetchesAgain', async () => {
  fetchHexesMock.mockRejectedValueOnce(new Error('HTTP 500'));
  await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} />);
  await firstFix();
  expect(await screen.findByText('Could not load hexes')).toBeTruthy();
  expect(fetchHexesMock).toHaveBeenCalledTimes(1);
  await act(async () => {
    fireEvent.press(screen.getByText('Retry'));
  });
  expect(fetchHexesMock).toHaveBeenCalledTimes(2);
  expect(screen.queryByText('Could not load hexes')).toBeNull();
});

test('showsBannerWhileDisconnectedAndConnectedLabelWhenConnected', async () => {
  await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} />);
  await firstFix();
  const status = (s: string) => act(async () => connectMock.mock.calls[0][2].onStatus(s));
  const banner = () => screen.queryByText(/Disconnected\. Reconnecting/);
  await status('connecting');
  expect(banner()).toBeNull();
  expect(screen.queryByText('connected')).toBeNull();
  await status('disconnected');
  expect(banner()).toBeTruthy();
  expect(screen.queryByText('connected')).toBeNull();
  await status('connected');
  expect(banner()).toBeNull();
  expect(screen.getByText('connected')).toBeTruthy();
});
