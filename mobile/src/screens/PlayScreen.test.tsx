import { AppState } from 'react-native';
import { cellToLatLng, gridDisk } from 'h3-js';
import { act, fireEvent, render, screen } from '@testing-library/react-native';
import * as Location from 'expo-location';
import App from '../../App';
import { PlayScreen } from './PlayScreen';
import { fetchHexes } from '../api';
import { boundaryOf, cellOf, cellsAround } from '../hexes';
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
const mockAnimateCamera = jest.fn();
const mockPolygonMountFills: string[] = [];
jest.mock('react-native-maps', () => {
  const React = require('react');
  const { View } = require('react-native');
  const MapView = React.forwardRef((p: any, ref: any) => {
    React.useImperativeHandle(ref, () => ({ animateCamera: mockAnimateCamera }));
    return (
      <View testID="map" onPanDrag={p.onPanDrag}>
        {p.children}
      </View>
    );
  });
  const Polygon = (p: any) => {
    React.useEffect(() => void mockPolygonMountFills.push(p.fillColor), []);
    return <View testID="polygon" coordinates={p.coordinates} />;
  };
  return { __esModule: true, default: MapView, Polygon };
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
  expect(await screen.findByText(/^Could not load hexes/)).toBeTruthy();
  expect(fetchHexesMock).toHaveBeenCalledTimes(1);
  await act(async () => {
    fireEvent.press(screen.getByText('Retry'));
  });
  expect(fetchHexesMock).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/^Could not load hexes/)).toBeNull();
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

test('safetyOverlayShowsAndPositionsContinue', async () => {
  jest.useFakeTimers();
  const realState = AppState.currentState;
  (AppState as { currentState: unknown }).currentState = 'active'; // the Jest AppState mock makes it a function, so no send timer would start
  try {
    const sendPosition = jest.fn();
    connectMock.mockReturnValue({ sendPosition, close: jest.fn() });
    await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} />);
    const fast = (t: number) =>
      act(async () => {
        onFix({ coords: { latitude: 45.75372, longitude: 21.22571, accuracy: 8, speed: 10 }, mocked: false, timestamp: t }); // 36 km/h
      });
    await fast(0);
    expect(screen.queryByText('Captures paused. Look up.')).toBeNull();
    await fast(2000);
    expect(screen.getByText('Captures paused. Look up.')).toBeTruthy();
    expect(screen.getByText('You are moving faster than 20 km/h.')).toBeTruthy();
    expect(screen.getByText('Captures paused. Look up.').parent?.props.accessibilityRole).toBe('alert'); // a plain View is not an accessible element, so getByRole skips it
    expect(screen.getByTestId('map')).toBeTruthy();
    await act(async () => {
      jest.advanceTimersByTime(4000);
    });
    expect(sendPosition).toHaveBeenCalled();
    expect(sendPosition.mock.calls[0][0]).toMatchObject({ lat: 45.75372, lon: 21.22571 });
  } finally {
    jest.useRealTimers();
    (AppState as { currentState: unknown }).currentState = realState;
  }
});

const player = { playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' } as const;
const fixAt = (latitude: number, longitude: number) =>
  act(async () => {
    onFix({ coords: { latitude, longitude, accuracy: 8, speed: 1 }, mocked: false });
  });
const centre = (latitude: number, longitude: number) => [{ center: { latitude, longitude } }, { duration: 500 }];

test('cameraFollowsEachFix', async () => {
  await render(<PlayScreen player={player} />);
  await fixAt(45.75372, 21.22571);
  expect(mockAnimateCamera).toHaveBeenCalledTimes(1);
  expect(mockAnimateCamera).toHaveBeenLastCalledWith(...centre(45.75372, 21.22571));
  await fixAt(45.75380, 21.22580);
  expect(mockAnimateCamera).toHaveBeenCalledTimes(2);
  expect(mockAnimateCamera).toHaveBeenLastCalledWith(...centre(45.7538, 21.2258));
});

test('dragStopsFollowingAndShowsRecentre', async () => {
  await render(<PlayScreen player={player} />);
  await fixAt(45.75372, 21.22571);
  expect(screen.queryByRole('button', { name: 'Re-centre' })).toBeNull();
  await act(async () => {
    fireEvent(screen.getByTestId('map'), 'panDrag');
  });
  expect(screen.getByRole('button', { name: 'Re-centre' })).toBeTruthy();
  mockAnimateCamera.mockClear();
  await fixAt(45.7538, 21.2258);
  expect(mockAnimateCamera).not.toHaveBeenCalled();
});

test('recentreResumesFollowing', async () => {
  await render(<PlayScreen player={player} />);
  await fixAt(45.75372, 21.22571);
  await act(async () => {
    fireEvent(screen.getByTestId('map'), 'panDrag');
  });
  await fixAt(45.7538, 21.2258);
  mockAnimateCamera.mockClear();
  await act(async () => {
    fireEvent.press(screen.getByRole('button', { name: 'Re-centre' }));
  });
  expect(mockAnimateCamera).toHaveBeenCalledTimes(1);
  expect(mockAnimateCamera).toHaveBeenLastCalledWith(...centre(45.7538, 21.2258));
  expect(screen.queryByRole('button', { name: 'Re-centre' })).toBeNull();
  await fixAt(45.75390, 21.22590);
  expect(mockAnimateCamera).toHaveBeenCalledTimes(2);
});

// react-native-maps Android re-adds a moved polygon from its cached first-mount options, so a kept cell must never change position.
test('keptCellsKeepTheirRenderOrderWhenTheCellChanges', async () => {
  const [lat1, lon1] = [45.75372, 21.22571];
  const first = cellOf(lat1, lon1);
  const next = gridDisk(first, 1).find((c) => c !== first)!;
  const [lat2, lon2] = cellToLatLng(next);
  const id = (coords: unknown) => JSON.stringify(coords);
  const byBoundary = new Map([...cellsAround(first), ...cellsAround(next)].map((c) => [id(boundaryOf(c)), c]));
  const order = () => screen.getAllByTestId('polygon').map((p) => byBoundary.get(id(p.props.coordinates))!);

  await render(<PlayScreen player={player} />);
  await fixAt(lat1, lon1);
  const before = order();
  await fixAt(lat2, lon2);
  const after = order();

  const kept = before.filter((c) => after.includes(c));
  expect(kept.length).toBeGreaterThan(0);
  expect(kept.length).toBeLessThan(before.length);
  expect(after.filter((c) => before.includes(c))).toEqual(kept);
});

test('watchAsksForEveryFixWithoutADistanceFilter', async () => {
  await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} />);
  expect(location.watchPositionAsync.mock.calls[0][0]).toMatchObject({ timeInterval: 2000, distanceInterval: 0 });
});

test('aPolygonWhoseFillChangesMountsAgainWithTheNewFill', async () => {
  const cell = cellOf(45.75372, 21.22571);
  fetchHexesMock.mockResolvedValue([{ h3: cell, ownerTeam: 'RED', ownerVersion: 1, weight: 1, masked: false }]);
  await render(<PlayScreen player={player} />);
  await firstFix();
  expect(mockPolygonMountFills.some((f) => f !== 'transparent')).toBe(true);
});

test('alertFramesArePassedUp', async () => {
  const onAlert = jest.fn();
  await render(<PlayScreen player={{ playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }} onAlert={onAlert} />);
  await firstFix();
  const frame = { type: 'alert', kind: 'CAPTURE_REVERTED', h3: '891ec2a1d23ffff', owner: 'RED' };
  await act(async () => connectMock.mock.calls[0][2].onAlert(frame));
  expect(onAlert).toHaveBeenCalledWith(frame);
});
