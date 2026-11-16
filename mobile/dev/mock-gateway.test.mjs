import { test, after, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import WebSocket from 'ws';
import { start } from './mock-gateway.mjs';

const free = () => new Promise((r) => { const s = net.createServer().listen(0, () => { const p = s.address().port; s.close(() => r(p)); }); });
const playPort = await free(), queryPort = await free();
const close = start({ playPort, queryPort, tickMs: 20, team: 'BLUE' });
after(close);
const open = [];
afterEach(() => { open.splice(0).forEach((w) => w.terminate()); });

const pos = (lon, seq = 1) => JSON.stringify({ type: 'position', deviceSeq: seq, lat: 45.75372, lon, accuracyM: 8, speedKmh: 4, steps: 0, mockFlag: false, deviceTs: new Date().toISOString() });
const FAR = 21.23571; // a different cell from 21.22571
const bbox = '21.220,45.750,21.232,45.757';
const hexes = (q) => fetch(`http://127.0.0.1:${queryPort}/v1/hexes?${q}`);

async function connect(hello = true) {
  const ws = new WebSocket(`ws://127.0.0.1:${playPort}`);
  open.push(ws);
  const frames = [], waiters = [];
  ws.on('message', (d) => { frames.push(JSON.parse(d)); waiters.splice(0).forEach((w) => w()); });
  await new Promise((r) => ws.on('open', r));
  // consumes frames in order until one matches; earlier frames are dropped
  const next = async (pred) => {
    for (;;) {
      while (frames.length) { const f = frames.shift(); if (pred(f)) return f; }
      await Promise.race([new Promise((r) => waiters.push(r)), new Promise((_, j) => setTimeout(() => j(new Error('timeout')), 2000))]);
    }
  };
  if (hello) ws.send(JSON.stringify({ type: 'hello', playerId: 'pl_1', lastDeviceSeq: 0 }));
  return { ws, next };
}
const isHex = (f) => f.type === 'hexProgress';

test('helloGetsWelcome', async () => {
  const c = await connect();
  assert.deepEqual(await c.next((f) => f.type === 'welcome'), { type: 'welcome', playerId: 'pl_1' });
  c.ws.close();
});

test('tenTicksInOneCellCaptureIt', async () => {
  const c = await connect();
  c.ws.send(pos(21.22571));
  const seen = [];
  for (let i = 0; i < 10; i++) seen.push((await c.next(isHex)).progress.BLUE);
  assert.deepEqual(seen, [10, 20, 30, 40, 50, 60, 70, 80, 90, 0]);
  const last = await c.next(isHex);
  assert.equal(last.owner, 'BLUE');
  assert.equal(last.presence.BLUE, 1);
  assert.equal(last.presence.RED, 0);
  c.ws.close();
});

test('leavingTheCellResetsProgress', async () => {
  const c = await connect();
  c.ws.send(pos(21.22571, 1));
  for (let i = 0; i < 3; i++) await c.next(isHex);
  c.ws.send(pos(FAR, 2));
  const f = await c.next((f) => isHex(f) && f.progress.BLUE === 10);
  assert.ok(f.h3);
  c.ws.close();
});

test('hexesReturnsCapturedCellWithNewOwner', async () => {
  const before = await (await hexes(`bbox=${bbox}&res=9`)).json();
  assert.ok(before.length > 0);
  const c = await connect();
  c.ws.send(pos(21.22571));
  const f = await c.next(isHex);
  const prev = before.find((h) => h.h3 === f.h3);
  for (let i = 0; i < 9; i++) await c.next(isHex);
  const now = (await (await hexes(`bbox=${bbox}&res=9`)).json()).find((h) => h.h3 === f.h3);
  assert.equal(now.ownerTeam, 'BLUE');
  assert.equal(now.ownerVersion, prev.ownerVersion + 1);
  c.ws.close();
});

test('hexesWithoutBboxReturns400', async () => {
  assert.equal((await hexes('res=9')).status, 400);
  assert.equal((await hexes(`bbox=${bbox}&res=8`)).status, 400);
  assert.equal((await hexes('bbox=0,0,5,5&res=9')).status, 400);
  assert.equal((await fetch(`http://127.0.0.1:${queryPort}/health`)).status, 200);
});

test('malformedFrameIsIgnoredAndSocketStaysOpen', async () => {
  const c = await connect();
  await c.next((f) => f.type === 'welcome');
  c.ws.send('not json');
  c.ws.send(JSON.stringify({ type: 'bogus' }));
  const early = await connect(false); // position before hello
  early.ws.send(pos(21.22571));
  assert.equal(c.ws.readyState, WebSocket.OPEN);
  c.ws.send(pos(21.22571));
  assert.equal((await c.next(isHex)).progress.BLUE, 10);
  c.ws.close(); early.ws.close();
});
