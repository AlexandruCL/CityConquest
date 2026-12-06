import { connectGateway, newTraceparent } from './gateway';
import type { Fix } from './types';

class FakeWebSocket {
  static instances: FakeWebSocket[] = [];
  readyState = 0;
  sent: string[] = [];
  onopen: (() => unknown) | null = null;
  onclose: ((e?: { code?: number }) => void) | null = null;
  onerror: (() => void) | null = null;
  onmessage: ((e: { data: string }) => void) | null = null;
  constructor(public url: string, public protocols?: unknown, public options?: { headers?: Record<string, string> }) {
    FakeWebSocket.instances.push(this);
  }
  send(data: string) {
    this.sent.push(data);
  }
  close() {
    this.readyState = 3;
  }
  async open() {
    this.readyState = 1;
    await this.onopen?.();
  }
  receive(frame: unknown) {
    this.onmessage?.({ data: typeof frame === 'string' ? frame : JSON.stringify(frame) });
  }
  drop(code?: number) {
    this.readyState = 3;
    this.onclose?.({ code });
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

function setup({ stored = 0, random = () => 0.5 }: { stored?: number; random?: () => number } = {}) {
  const handlers = { onStatus: jest.fn(), onHexProgress: jest.fn(), onAlert: jest.fn() };
  const saveDeviceSeq = jest.fn().mockResolvedValue(undefined);
  const net = { cb: (_s: { isConnected?: boolean }) => {}, removed: false };
  const gw = connectGateway('ws://test/play', 'pl_0417', handlers, {
    WebSocketImpl: FakeWebSocket as unknown as typeof WebSocket,
    random,
    loadDeviceSeq: jest.fn().mockResolvedValue(stored),
    saveDeviceSeq,
    addNetworkListener: (cb) => {
      net.cb = cb;
      return { remove: () => void (net.removed = true) };
    },
  });
  const ws = () => FakeWebSocket.instances[FakeWebSocket.instances.length - 1];
  const welcomed = async (lastDeviceSeq?: number) => {
    await ws().open();
    ws().receive({ type: 'welcome', playerId: 'pl_0417', ...(lastDeviceSeq === undefined ? {} : { lastDeviceSeq }) });
  };
  return { handlers, gw, ws, welcomed, saveDeviceSeq, net };
}

const sentOf = (w: FakeWebSocket) => w.sent.map((s) => JSON.parse(s));
const positions = (w: FakeWebSocket) => sentOf(w).filter((f) => f.type === 'position');

beforeEach(() => {
  FakeWebSocket.instances = [];
  jest.useFakeTimers();
  jest.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(() => {
  jest.useRealTimers();
  jest.restoreAllMocks();
});

test('sendsHelloOnOpen', async () => {
  const { ws } = setup();
  await ws().open();
  expect(sentOf(ws())).toEqual([{ type: 'hello', playerId: 'pl_0417', lastDeviceSeq: 0 }]);
});

test('reportsConnectedAfterWelcome', async () => {
  const { handlers, ws } = setup();
  await ws().open();
  expect(handlers.onStatus.mock.calls).toEqual([['connecting']]);
  ws().receive({ type: 'welcome', playerId: 'pl_0417' });
  expect(handlers.onStatus).toHaveBeenLastCalledWith('connected');
});

test('positionFrameHasTheSeamFieldsAndRisingDeviceSeq', async () => {
  const { gw, ws, welcomed } = setup();
  await welcomed();
  gw.sendPosition(FIX);
  gw.sendPosition({ ...FIX, mockFlag: true });
  const [p1, p2] = positions(ws());
  expect(Object.keys(p1).sort()).toEqual(
    ['accuracyM', 'deviceSeq', 'deviceTs', 'lat', 'lon', 'mockFlag', 'speedKmh', 'steps', 'type'].sort(),
  );
  expect(p1).toMatchObject({ type: 'position', deviceSeq: 1, lat: FIX.lat, lon: FIX.lon, accuracyM: 8.5, speedKmh: 4.2, steps: 0, mockFlag: false });
  expect(new Date(p1.deviceTs).toISOString()).toBe(p1.deviceTs);
  expect(p2.deviceSeq).toBe(2);
  expect(p2.mockFlag).toBe(true);
});

test('sendsNothingBeforeWelcome', async () => {
  const { gw, ws } = setup();
  gw.sendPosition(FIX);
  await ws().open();
  gw.sendPosition(FIX);
  expect(ws().sent).toHaveLength(1); // only hello
});

test('dropsPositionsWhileDisconnectedAndKeepsDeviceSeq', async () => {
  const { gw, ws, welcomed } = setup();
  await welcomed();
  gw.sendPosition(FIX);
  ws().drop();
  gw.sendPosition(FIX); // dropped, not queued
  jest.advanceTimersByTime(5000);
  const second = ws();
  expect(FakeWebSocket.instances).toHaveLength(2);
  gw.sendPosition(FIX); // reconnected but not welcomed yet
  await second.open();
  second.receive({ type: 'welcome', playerId: 'pl_0417' });
  gw.sendPosition(FIX);
  expect(positions(second)).toHaveLength(1);
  expect(positions(second)[0].deviceSeq).toBe(2);
});

test('reconnectsAfterTheJitteredDelay', async () => {
  const { handlers, ws } = setup(); // random 0.5, attempt 0: 1500 ms
  await ws().open();
  ws().drop();
  expect(handlers.onStatus).toHaveBeenLastCalledWith('disconnected');
  jest.advanceTimersByTime(1499);
  expect(FakeWebSocket.instances).toHaveLength(1);
  jest.advanceTimersByTime(1);
  expect(FakeWebSocket.instances).toHaveLength(2);
});

test('closeStopsReconnecting', async () => {
  const { gw, ws, net } = setup();
  await ws().open();
  ws().drop();
  gw.close();
  expect(net.removed).toBe(true);
  jest.advanceTimersByTime(20000);
  expect(FakeWebSocket.instances).toHaveLength(1);
});

test('passesHexProgressToTheHandler', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  ws().receive(PROGRESS);
  expect(handlers.onHexProgress).toHaveBeenCalledWith(PROGRESS);
});

test('ignoresAFrameThatIsNotJson', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  expect(() => ws().receive('not json {')).not.toThrow();
  expect(handlers.onHexProgress).not.toHaveBeenCalled();
});

test('ignoresAnUnknownFrameType', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  handlers.onStatus.mockClear();
  expect(() => ws().receive({ type: 'surprise' })).not.toThrow();
  expect(handlers.onHexProgress).not.toHaveBeenCalled();
  expect(handlers.onStatus).not.toHaveBeenCalled();
});

test('negativeOrMissingSpeedBecomesZero', async () => {
  const { gw, ws, welcomed } = setup();
  await welcomed();
  gw.sendPosition({ ...FIX, speedKmh: -3 });
  gw.sendPosition({ ...FIX, speedKmh: undefined } as unknown as Fix);
  gw.sendPosition({ ...FIX, speedKmh: 4.2 });
  expect(positions(ws()).map((f) => f.speedKmh)).toEqual([0, 0, 4.2]);
});

test('helloCarriesStoredDeviceSeq', async () => {
  const { ws } = setup({ stored: 5 });
  await ws().open();
  expect(sentOf(ws())).toEqual([{ type: 'hello', playerId: 'pl_0417', lastDeviceSeq: 5 }]);
});

test('resumesAboveWelcomeLastDeviceSeq', async () => {
  const { gw, ws, welcomed } = setup({ stored: 0 });
  await welcomed(7);
  gw.sendPosition(FIX);
  expect(positions(ws())[0].deviceSeq).toBe(8);
});

test('resumesAboveStoredWhenServerIsBehind', async () => {
  const { gw, ws, welcomed } = setup({ stored: 10 });
  await welcomed(3);
  gw.sendPosition(FIX);
  expect(positions(ws())[0].deviceSeq).toBe(11);
});

test('savesEachSentDeviceSeq', async () => {
  const { gw, welcomed, saveDeviceSeq } = setup();
  await welcomed();
  gw.sendPosition(FIX);
  gw.sendPosition(FIX);
  expect(saveDeviceSeq.mock.calls).toEqual([[1], [2]]);
});

test('firstRetryIsBetweenOneAndTwoSeconds', () => {
  for (const [random, delay] of [[0, 1000], [0.999, 1999]]) {
    FakeWebSocket.instances = [];
    const { ws } = setup({ random: () => random });
    ws().drop();
    jest.advanceTimersByTime(delay - 1);
    expect(FakeWebSocket.instances).toHaveLength(1);
    jest.advanceTimersByTime(1);
    expect(FakeWebSocket.instances).toHaveLength(2);
  }
});

test('windowGrowsHalfASecondPerFailure', () => {
  const { ws } = setup({ random: () => 0.999 });
  for (let i = 0; i < 4; i++) {
    ws().drop();
    jest.advanceTimersByTime(30000);
  }
  const before = FakeWebSocket.instances.length;
  ws().drop(); // n = 4: round(1000 x (1 + 0.999 x 3)) = 3997
  jest.advanceTimersByTime(3996);
  expect(FakeWebSocket.instances).toHaveLength(before);
  jest.advanceTimersByTime(1);
  expect(FakeWebSocket.instances).toHaveLength(before + 1);
});

test('windowIsCappedAtThirtySeconds', () => {
  const { ws } = setup({ random: () => 0.999 });
  // push the attempt counter to 100 with drops; each drop schedules a try that is cleared by the next drop
  for (let i = 0; i < 100; i++) {
    ws().drop();
    jest.advanceTimersByTime(30000);
  }
  const before = FakeWebSocket.instances.length;
  ws().drop(); // n = 100: round(1000 x (1 + 0.999 x 29)) = 29971
  jest.advanceTimersByTime(29970);
  expect(FakeWebSocket.instances).toHaveLength(before);
  jest.advanceTimersByTime(1);
  expect(FakeWebSocket.instances).toHaveLength(before + 1);
});

test('attemptResetsAfterWelcome', async () => {
  const { ws, welcomed } = setup({ random: () => 0.999 });
  ws().drop(); // attempt 0: 1999
  jest.advanceTimersByTime(1999);
  ws().drop(); // attempt 1: 2499
  jest.advanceTimersByTime(2499);
  expect(FakeWebSocket.instances).toHaveLength(3);
  await welcomed();
  ws().drop(); // back to attempt 0
  jest.advanceTimersByTime(1998);
  expect(FakeWebSocket.instances).toHaveLength(3);
  jest.advanceTimersByTime(1);
  expect(FakeWebSocket.instances).toHaveLength(4);
});

test('close4000Reconnects', async () => {
  const { handlers, ws } = setup();
  await ws().open();
  ws().drop(4000); // server replaced this connection
  expect(handlers.onStatus).toHaveBeenLastCalledWith('disconnected');
  jest.advanceTimersByTime(1500);
  expect(FakeWebSocket.instances).toHaveLength(2);
});

test('statusGoesDisconnectedThenConnected', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  ws().drop();
  jest.advanceTimersByTime(500);
  await welcomed();
  expect(handlers.onStatus.mock.calls.map((c) => c[0])).toEqual(['connecting', 'connected', 'disconnected', 'connected']);
});

test('networkLossDisconnectsAtOnce', async () => {
  const { handlers, ws, welcomed, net } = setup();
  await welcomed();
  net.cb({ isConnected: false });
  expect(handlers.onStatus).toHaveBeenLastCalledWith('disconnected');
  expect(ws().readyState).toBe(3);
  expect(jest.getTimerCount()).toBe(1);
  jest.advanceTimersByTime(1500);
  expect(FakeWebSocket.instances).toHaveLength(2);
});

test('lateCloseAfterNetworkLossDoesNotRetryTwice', async () => {
  const { handlers, ws, welcomed, net } = setup();
  await welcomed();
  const first = ws();
  net.cb({ isConnected: false });
  first.drop();
  expect(jest.getTimerCount()).toBe(1);
  expect(handlers.onStatus.mock.calls.filter((c) => c[0] === 'disconnected')).toHaveLength(1);
  jest.advanceTimersByTime(60000);
  expect(FakeWebSocket.instances).toHaveLength(2);
});

test('positionCarriesSteps', async () => {
  const { gw, ws, welcomed } = setup();
  await welcomed();
  gw.sendPosition(FIX, 7);
  gw.sendPosition(FIX, 3.9);
  gw.sendPosition(FIX, -2);
  gw.sendPosition(FIX, NaN);
  gw.sendPosition(FIX);
  expect(positions(ws()).map((p) => p.steps)).toEqual([7, 3, 0, 0, 0]);
});

test('alertFrameGoesToOnAlert', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  const reverted = { type: 'alert', kind: 'CAPTURE_REVERTED', h3: '891ec2a1d23ffff', owner: 'RED', ownerVersion: 3 };
  const sanctioned = { type: 'alert', kind: 'SANCTIONED', level: 'WARN', endsAt: null };
  ws().receive(reverted);
  ws().receive(sanctioned);
  expect(handlers.onAlert.mock.calls).toEqual([[reverted], [sanctioned]]);
});

test('unknownAlertKindIsIgnored', async () => {
  const { handlers, ws, welcomed } = setup();
  await welcomed();
  expect(() => ws().receive({ type: 'alert', kind: 'SOMETHING_NEW' })).not.toThrow();
  expect(handlers.onAlert).not.toHaveBeenCalled();
});

test('handshakeCarriesTraceparent', async () => {
  const { ws } = setup({ random: Math.random });
  const first = ws().options?.headers?.traceparent;
  expect(first).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);
  expect(first).not.toMatch(/^00-0{32}-/);
  ws().drop(); // a reconnect is a new handshake with a new trace
  jest.runOnlyPendingTimers();
  const second = ws().options?.headers?.traceparent;
  expect(FakeWebSocket.instances).toHaveLength(2);
  expect(second).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);
  expect(second).not.toBe(first);
});

test('an all-zero random still gives a valid traceparent', () => {
  expect(newTraceparent(() => 0)).toMatch(/^00-0{31}1-0{15}1-01$/);
});
