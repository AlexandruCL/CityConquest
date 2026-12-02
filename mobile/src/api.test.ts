import { createElement } from 'react';
import { render, waitFor } from '@testing-library/react-native';
import { TeamScreen } from './screens/TeamScreen';
import { ApiError, fetchHexes, fetchMe, joinPlayer } from './api';
import { config } from './config';

// Jest does not load mobile/.env, so config gets the .env.example values.
jest.mock('./config', () => ({
  config: { gatewayWsUrl: 'ws://10.0.2.2:8082/play', queryUrl: 'http://10.0.2.2:8085', ledgerUrl: 'http://10.0.2.2:8081' },
}));

jest.mock('@react-navigation/native', () => ({ useFocusEffect: (cb: () => void) => require('react').useEffect(cb, [cb]) }));

const BBOX: [number, number, number, number] = [21.2, 45.7, 21.3, 45.8];
const fetchMock = jest.fn();

beforeEach(() => {
  fetchMock.mockReset();
  globalThis.fetch = fetchMock as unknown as typeof fetch;
});

const reply = (status: number, body: unknown) =>
  fetchMock.mockResolvedValue({ status, json: async () => body });

test('fetchHexesBuildsTheBboxAndResQuery', async () => {
  reply(200, []);
  await fetchHexes(BBOX, 'pl_0417');
  expect(fetchMock.mock.calls[0][0]).toBe(`${config.queryUrl}/v1/hexes?bbox=21.2,45.7,21.3,45.8&res=9`);
});

test('fetchHexesSendsTheDevBearer', async () => {
  reply(200, []);
  await fetchHexes(BBOX, 'pl_0417');
  expect(fetchMock.mock.calls[0][1].headers).toEqual({ Authorization: `Bearer dev-pl_0417` });
});

test('fetchHexesRejectsOnStatus500', async () => {
  reply(500, []);
  await expect(fetchHexes(BBOX, 'pl_0417')).rejects.toThrow('HTTP 500');
});

test('fetchHexesRejectsWhenTheBodyIsNotAnArray', async () => {
  reply(200, { h3: 'x' });
  await expect(fetchHexes(BBOX, 'pl_0417')).rejects.toThrow('not an array');
});

const PLAYER = { playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' as const };

test('joinSendsHandleTeamAndBearer', async () => {
  reply(201, {});
  expect(await joinPlayer(PLAYER)).toEqual(PLAYER);
  const [url, init] = fetchMock.mock.calls[0];
  expect(url).toBe(`${config.ledgerUrl}/v1/players`);
  expect(init.method).toBe('POST');
  expect(init.headers.Authorization).toBe('Bearer dev-pl_0417');
  expect(JSON.parse(init.body)).toEqual({ handle: 'alex1', teamId: 'BLUE' });
});

test('meReturnsPlayer', async () => {
  reply(200, { id: 'pl_0417', handle: 'alex1', teamId: 'BLUE' });
  expect(await fetchMe('pl_0417')).toEqual({ player: PLAYER, sanctions: [] });
  expect(fetchMock.mock.calls[0][0]).toBe(`${config.ledgerUrl}/v1/players/me`);
  expect(fetchMock.mock.calls[0][1].headers.Authorization).toBe('Bearer dev-pl_0417');
});

test('meReturnsSanctions', async () => {
  const sanctions = [
    { level: 'SUSPEND_24H', startsAt: '2026-12-04T08:00:00Z', endsAt: '2026-12-05T08:00:00Z', proposalId: 'prop_1' },
    { level: 'WARN', startsAt: '2026-11-20T08:00:00Z', endsAt: null, proposalId: 'prop_0' },
  ];
  reply(200, { id: 'pl_0417', handle: 'alex1', teamId: 'BLUE', sanctions });
  expect(await fetchMe('pl_0417')).toEqual({ player: PLAYER, sanctions });
});

test('meWithoutSanctionsFieldGivesEmptyList', async () => {
  reply(200, { id: 'pl_0417', handle: 'alex1', teamId: 'BLUE' });
  expect((await fetchMe('pl_0417')).sanctions).toEqual([]);
});

test('errorsCarryStatus', async () => {
  reply(409, {});
  await expect(joinPlayer(PLAYER)).rejects.toMatchObject({ status: 409 });
  await expect(joinPlayer(PLAYER)).rejects.toBeInstanceOf(ApiError);
  reply(404, {});
  await expect(fetchMe('pl_0417')).rejects.toMatchObject({ status: 404 });
});

test('dominanceAsksSevenDaysUtc', async () => {
  // Only Date is faked; 23:30 UTC is already the next day in UTC+2, so a local-date bug would show.
  jest.useFakeTimers({
    now: new Date('2026-11-26T23:30:00Z'),
    doNotFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'setImmediate', 'clearImmediate', 'nextTick', 'queueMicrotask', 'performance', 'requestAnimationFrame', 'cancelAnimationFrame', 'requestIdleCallback', 'cancelIdleCallback', 'hrtime'],
  });
  try {
    reply(200, []);
    await render(createElement(TeamScreen, { player: { playerId: 'pl_0417', handle: 'alex1', teamId: 'BLUE' }, alerts: [] }));
    await waitFor(() => expect(fetchMock.mock.calls.map((c) => c[0])).toContain(`${config.queryUrl}/v1/stats/dominance?from=2026-11-20&to=2026-11-26&limit=200`));
  } finally {
    jest.useRealTimers();
  }
});
