import { test, after, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import WebSocket from 'ws';
import { latLngToCell } from 'h3-js';
import { start } from './mock-gateway.mjs';

const free = () => new Promise((r) => { const s = net.createServer().listen(0, () => { const p = s.address().port; s.close(() => r(p)); }); });
const playPort = await free(), queryPort = await free(), ledgerPort = await free();
const close = start({ playPort, queryPort, ledgerPort, tickMs: 20, team: 'BLUE' });
after(close);
const open = [];
afterEach(() => { open.splice(0).forEach((w) => w.terminate()); });

const pos = (lon, seq = 1) => JSON.stringify({ type: 'position', deviceSeq: seq, lat: 45.75372, lon, accuracyM: 8, speedKmh: 4, steps: 0, mockFlag: false, deviceTs: new Date().toISOString() });
const FAR = 21.23571; // a different cell from 21.22571
const bbox = '21.220,45.750,21.232,45.757';
const hexes = (q) => fetch(`http://127.0.0.1:${queryPort}/v1/hexes?${q}`);

let n = 0; // a fresh player per connection: the mock keeps the resume point per player
async function connect(hello = true, id = `pl_${++n}`, lastDeviceSeq = 0) {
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
  if (hello) ws.send(JSON.stringify({ type: 'hello', playerId: id, lastDeviceSeq }));
  return { ws, next, id };
}
const isHex = (f) => f.type === 'hexProgress';

test('helloGetsWelcome', async () => {
  const c = await connect();
  const w = await c.next((f) => f.type === 'welcome');
  assert.match(w.sessionId, /^mock-\d+$/);
  assert.deepEqual({ ...w, sessionId: null }, { type: 'welcome', playerId: c.id, lastDeviceSeq: 0, sessionId: null });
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

const ledgerCall = (path, token, body) => fetch(`http://127.0.0.1:${ledgerPort}${path}`, {
  method: body ? 'POST' : 'GET',
  headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), 'content-type': 'application/json' },
  body: body ? JSON.stringify(body) : undefined,
});

test('joinCreatesPlayerAndMeReturnsIt', async () => {
  const r = await ledgerCall('/v1/players', 'dev-pj1', { handle: 'Runner', teamId: 'RED' });
  assert.equal(r.status, 201);
  const p = await r.json();
  assert.deepEqual({ ...p, joinedAt: null }, { id: 'pj1', handle: 'Runner', teamId: 'RED', status: 'ACTIVE', sanctionVersion: 0, joinedAt: null });
  assert.ok(p.joinedAt);
  assert.deepEqual(await (await ledgerCall('/v1/players/me', 'dev-pj1')).json(), { ...p, sanctions: [] });
  assert.equal((await ledgerCall('/v1/players/me', 'dev-nobody')).status, 404);
});

test('takenHandleGives409WithoutCase', async () => {
  await ledgerCall('/v1/players', 'dev-pt1', { handle: 'Taken1', teamId: 'RED' });
  const r = await ledgerCall('/v1/players', 'dev-pt2', { handle: 'tAKEN1', teamId: 'BLUE' });
  assert.equal(r.status, 409);
  assert.match(r.headers.get('content-type'), /application\/problem\+json/);
  const p = await r.json();
  assert.ok(p.title && p.detail);
});

test('shortHandleGives400', async () => {
  assert.equal((await ledgerCall('/v1/players', 'dev-ps1', { handle: 'ab', teamId: 'RED' })).status, 400);
  assert.equal((await ledgerCall('/v1/players', 'dev-ps1', { handle: 'x'.repeat(21), teamId: 'RED' })).status, 400);
});

test('meWithoutBearerGives401', async () => {
  assert.equal((await ledgerCall('/v1/players/me')).status, 401);
  assert.equal((await ledgerCall('/v1/players', null, { handle: 'Anon', teamId: 'RED' })).status, 401);
});

test('welcomeResumesFromHigherOfServerAndHello', async () => {
  const a = await connect(true, 'pr1');
  await a.next((f) => f.type === 'welcome');
  a.ws.send(pos(21.22571, 7));
  await a.next(isHex);
  const b = await connect(true, 'pr1', 3);
  assert.equal((await b.next((f) => f.type === 'welcome')).lastDeviceSeq, 7);
  const c = await connect(true, 'pr1', 12);
  assert.equal((await c.next((f) => f.type === 'welcome')).lastDeviceSeq, 12);
});

test('positionAtOrBelowResumeIsDropped', async () => {
  const c = await connect(true, 'pd1', 5);
  await c.next((f) => f.type === 'welcome');
  c.ws.send(pos(FAR, 5));
  c.ws.send(pos(FAR, 4));
  c.ws.send(pos(21.22571, 6));
  const f = await c.next(isHex); // a wrongly accepted FAR position would have set the cell first
  assert.equal(f.h3, latLngToCell(45.75372, 21.22571, 9));
  assert.equal(f.progress.BLUE, 10);
});

test('teamsLeaderboardHasThreeTeams', async () => {
  const r = await (await fetch(`http://127.0.0.1:${queryPort}/v1/leaderboards/teams`)).json();
  assert.deepEqual(r.map((x) => [x.rank, x.id, x.score]), [[1, 'RED', 120], [2, 'BLUE', 90], [3, 'GREEN', 30]]);
  const ps = await (await fetch(`http://127.0.0.1:${queryPort}/v1/leaderboards/players`)).json();
  assert.ok(ps.some((x) => x.id === 'pj1') && ps.every((x) => x.score === 0));
});

test('dominanceListsOwnedCells', async () => {
  const c = await connect(true, 'pdom');
  c.ws.send(pos(21.23971));
  const f = await c.next(isHex);
  for (let i = 0; i < 9; i++) await c.next(isHex);
  const row = (await (await fetch(`http://127.0.0.1:${queryPort}/v1/stats/dominance`)).json()).find((x) => x.h3 === f.h3);
  assert.equal(row.timeShare.BLUE, 1);
  assert.equal(row.timeShare.RED, 0);
});

test('revertSendsCaptureReversedToFollowersOnly', async () => {
  const near = await connect(true, 'prev1'), far = await connect(true, 'prev2');
  near.ws.send(pos(21.24571));
  far.ws.send(pos(21.26571));
  const h3 = latLngToCell(45.75372, 21.24571, 9);
  await near.next((f) => isHex(f) && f.h3 === h3);
  const r = await fetch(`http://127.0.0.1:${queryPort}/dev/revert`, { method: 'POST', body: JSON.stringify({ h3 }) });
  assert.equal(r.status, 204);
  const a = await near.next((f) => f.type === 'alert');
  assert.deepEqual(a, { type: 'alert', kind: 'CAPTURE_REVERTED', h3, owner: a.owner, ownerVersion: 1 });
  let ticks = 0; // far keeps getting hexProgress, so a few ticks stand in for "never"
  const f = await far.next((x) => x.type === 'alert' || (isHex(x) && ++ticks === 5));
  assert.equal(f.type, 'hexProgress');
  const bad = await fetch(`http://127.0.0.1:${queryPort}/dev/revert`, { method: 'POST', body: '{"h3":"x"}' });
  assert.equal(bad.status, 400);
  near.ws.close(); far.ws.close();
});

test('sanctionShowsOnMeAndAlertsThePlayer', async () => {
  await ledgerCall('/v1/players', 'dev-psn1', { handle: 'Sanctioned', teamId: 'RED' });
  const c = await connect(true, 'psn1');
  await c.next((f) => f.type === 'welcome');
  const post = (b) => fetch(`http://127.0.0.1:${queryPort}/dev/sanction`, { method: 'POST', body: JSON.stringify(b) });
  assert.equal((await post({ playerId: 'psn1', level: 'SUSPEND_24H' })).status, 204);
  const a = await c.next((f) => f.type === 'alert');
  assert.equal(a.kind, 'SANCTIONED');
  assert.equal(a.level, 'SUSPEND_24H');
  const me = await (await ledgerCall('/v1/players/me', 'dev-psn1')).json();
  assert.equal(me.sanctions.length, 1);
  assert.equal(me.sanctions[0].level, 'SUSPEND_24H');
  assert.equal(me.sanctions[0].endsAt, a.endsAt);
  assert.match(me.sanctions[0].proposalId, /^prop_mock_\d+$/);
  assert.equal((await post({ playerId: 'psn1', level: 'NOPE' })).status, 400);
  c.ws.close();
});

test('sanctionForUnknownPlayerGives404', async () => {
  const r = await fetch(`http://127.0.0.1:${queryPort}/dev/sanction`, { method: 'POST', body: JSON.stringify({ playerId: 'ghost', level: 'WARN' }) });
  assert.equal(r.status, 404);
});

test('twoTeamsInOneCellAreContested', async () => {
  await ledgerCall('/v1/players', 'dev-ct1', { handle: 'ContestRed', teamId: 'RED' });
  await ledgerCall('/v1/players', 'dev-ct2', { handle: 'ContestGreen', teamId: 'GREEN' });
  const a = await connect(true, 'ct1'), b = await connect(true, 'ct2');
  a.ws.send(pos(FAR)); b.ws.send(pos(FAR));
  const f = await a.next((x) => isHex(x) && x.presence.RED === 1 && x.presence.GREEN === 1);
  assert.equal(f.contested, true);
  assert.equal(f.progress.RED, 0);
  a.ws.close(); b.ws.close();
});

test('oneTeamIsNotContested', async () => {
  await ledgerCall('/v1/players', 'dev-nc1', { handle: 'NoContest1', teamId: 'RED' });
  await ledgerCall('/v1/players', 'dev-nc2', { handle: 'NoContest2', teamId: 'RED' });
  const a = await connect(true, 'nc1'), b = await connect(true, 'nc2');
  a.ws.send(pos(21.2457)); b.ws.send(pos(21.2457));
  const f = await a.next((x) => isHex(x) && x.presence.RED === 2);
  assert.equal(f.contested, false);
  a.ws.close(); b.ws.close();
});
