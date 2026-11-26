import { ApiError, fetchHexes, fetchMe, joinPlayer } from './api';
import { config } from './config';

// Jest does not load mobile/.env, so config gets the .env.example values.
jest.mock('./config', () => ({
  config: { gatewayWsUrl: 'ws://10.0.2.2:8082/play', queryUrl: 'http://10.0.2.2:8085', ledgerUrl: 'http://10.0.2.2:8081' },
}));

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
  expect(await fetchMe('pl_0417')).toEqual(PLAYER);
  expect(fetchMock.mock.calls[0][0]).toBe(`${config.ledgerUrl}/v1/players/me`);
  expect(fetchMock.mock.calls[0][1].headers.Authorization).toBe('Bearer dev-pl_0417');
});

test('errorsCarryStatus', async () => {
  reply(409, {});
  await expect(joinPlayer(PLAYER)).rejects.toMatchObject({ status: 409 });
  await expect(joinPlayer(PLAYER)).rejects.toBeInstanceOf(ApiError);
  reply(404, {});
  await expect(fetchMe('pl_0417')).rejects.toMatchObject({ status: 404 });
});
