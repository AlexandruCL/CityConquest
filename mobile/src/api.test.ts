import { fetchHexes } from './api';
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
