import { connectGateway } from './gateway';
import type { Fix } from './types';

class FakeWebSocket {
  static instances: FakeWebSocket[] = [];
  readyState = 0;
  sent: string[] = [];
  onopen: (() => void) | null = null;
  onclose: (() => void) | null = null;
  onerror: (() => void) | null = null;
  onmessage: ((e: { data: string }) => void) | null = null;
  constructor(public url: string) {
    FakeWebSocket.instances.push(this);
  }
  send(data: string) {
    this.sent.push(data);
  }
  close() {
    this.readyState = 3;
  }
  open() {
    this.readyState = 1;
    this.onopen?.();
  }
  receive(frame: unknown) {
    this.onmessage?.({ data: typeof frame === 'string' ? frame : JSON.stringify(frame) });
  }
  drop() {
    this.readyState = 3;
    this.onclose?.();
  }
}

const FIX: Fix = { lat: 45.75372, lon: 21.22571, accuracyM: 8.5, speedKmh: 4.2, mockFlag: false };
const PROGRESS = {
  type: 'hexProgress',
  h3: '891ec2a1d23ffff',
  owner: 'RED',
  contested: true,
  progress: { RED: 0, BLUE: 40, GREEN: 0 },
  presence: { RED: 1, BLUE: 2, GREEN: 0 },
};

function setup() {
  const handlers = { onStatus: jest.fn(), onHexProgress: jest.fn() };
  const gw = connectGateway('ws://test/play', 'pl_0417', handlers, FakeWebSocket as unknown as typeof WebSocket);
  const ws = () => FakeWebSocket.instances[FakeWebSocket.instances.length - 1];
  const welcomed = () => {
    ws().open();
    ws().receive({ type: 'welcome', playerId: 'pl_0417' });
  };
  return { handlers, gw, ws, welcomed };
}

beforeEach(() => {
  FakeWebSocket.instances = [];
  jest.useFakeTimers();
  jest.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(() => {
  jest.useRealTimers();
  jest.restoreAllMocks();
});

test('sendsHelloOnOpen', () => {
  const { ws } = setup();
  ws().open();
  expect(ws().sent.map((s) => JSON.parse(s))).toEqual([{ type: 'hello', playerId: 'pl_0417', lastDeviceSeq: 0 }]);
});

test('reportsConnectedAfterWelcome', () => {
  const { handlers, ws } = setup();
  ws().open();
  expect(handlers.onStatus).not.toHaveBeenCalled();
  ws().receive({ type: 'welcome', playerId: 'pl_0417' });
  expect(handlers.onStatus).toHaveBeenCalledWith(true);
});

test('positionFrameHasTheSeamFieldsAndRisingDeviceSeq', () => {
  const { gw, ws, welcomed } = setup();
  welcomed();
  gw.sendPosition(FIX);
  gw.sendPosition({ ...FIX, mockFlag: true });
  const [, p1, p2] = ws().sent.map((s) => JSON.parse(s));
  expect(Object.keys(p1).sort()).toEqual(
    ['accuracyM', 'deviceSeq', 'deviceTs', 'lat', 'lon', 'mockFlag', 'speedKmh', 'steps', 'type'].sort(),
  );
  expect(p1).toMatchObject({ type: 'position', deviceSeq: 1, lat: FIX.lat, lon: FIX.lon, accuracyM: 8.5, speedKmh: 4.2, steps: 0, mockFlag: false });
  expect(new Date(p1.deviceTs).toISOString()).toBe(p1.deviceTs);
  expect(p2.deviceSeq).toBe(2);
  expect(p2.mockFlag).toBe(true);
});

test('sendsNothingBeforeWelcome', () => {
  const { gw, ws } = setup();
  gw.sendPosition(FIX);
  ws().open();
  gw.sendPosition(FIX);
  expect(ws().sent).toHaveLength(1); // only hello
});

test('dropsPositionsWhileDisconnectedAndKeepsDeviceSeq', () => {
  const { gw, ws, welcomed } = setup();
  welcomed();
  gw.sendPosition(FIX);
  ws().drop();
  gw.sendPosition(FIX); // dropped, not queued
  jest.advanceTimersByTime(5000);
  const second = ws();
  expect(FakeWebSocket.instances).toHaveLength(2);
  gw.sendPosition(FIX); // reconnected but not welcomed yet
  second.open();
  second.receive({ type: 'welcome', playerId: 'pl_0417' });
  gw.sendPosition(FIX);
  const positions = second.sent.map((s) => JSON.parse(s)).filter((f) => f.type === 'position');
  expect(positions).toHaveLength(1);
  expect(positions[0].deviceSeq).toBe(2);
});

test('reconnectsFiveSecondsAfterClose', () => {
  const { handlers, ws } = setup();
  ws().open();
  ws().drop();
  expect(handlers.onStatus).toHaveBeenLastCalledWith(false);
  jest.advanceTimersByTime(4999);
  expect(FakeWebSocket.instances).toHaveLength(1);
  jest.advanceTimersByTime(1);
  expect(FakeWebSocket.instances).toHaveLength(2);
});

test('closeStopsReconnecting', () => {
  const { gw, ws } = setup();
  ws().open();
  ws().drop();
  gw.close();
  jest.advanceTimersByTime(20000);
  expect(FakeWebSocket.instances).toHaveLength(1);
});

test('passesHexProgressToTheHandler', () => {
  const { handlers, ws, welcomed } = setup();
  welcomed();
  ws().receive(PROGRESS);
  expect(handlers.onHexProgress).toHaveBeenCalledWith(PROGRESS);
});

test('ignoresAFrameThatIsNotJson', () => {
  const { handlers, ws, welcomed } = setup();
  welcomed();
  expect(() => ws().receive('not json {')).not.toThrow();
  expect(handlers.onHexProgress).not.toHaveBeenCalled();
});

test('ignoresAnUnknownFrameType', () => {
  const { handlers, ws, welcomed } = setup();
  welcomed();
  handlers.onStatus.mockClear();
  expect(() => ws().receive({ type: 'surprise' })).not.toThrow();
  expect(handlers.onHexProgress).not.toHaveBeenCalled();
  expect(handlers.onStatus).not.toHaveBeenCalled();
});

test('negativeOrMissingSpeedBecomesZero', () => {
  const { gw, ws, welcomed } = setup();
  welcomed();
  gw.sendPosition({ ...FIX, speedKmh: -3 });
  gw.sendPosition({ ...FIX, speedKmh: undefined } as unknown as Fix);
  gw.sendPosition({ ...FIX, speedKmh: 4.2 });
  const speeds = ws().sent.map((s) => JSON.parse(s)).filter((f) => f.type === 'position').map((f) => f.speedKmh);
  expect(speeds).toEqual([0, 0, 4.2]);
});
