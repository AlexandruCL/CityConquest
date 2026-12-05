import http from 'node:http';
import { pathToFileURL } from 'node:url';
import { WebSocketServer } from 'ws';
import { gridDisk, isValidCell, latLngToCell, polygonToCells } from 'h3-js';

const TEAMS = ['RED', 'BLUE', 'GREEN'];
const RES = 9;
const MAX_CELLS = 400;
const MAX_AREA_KM2 = 200; // cheap guard before polygonToCells; 400 cells are about 42 km2

const baseOwner = (h3) => ['RED', 'BLUE', 'GREEN', null][parseInt(h3.slice(6, 10), 16) % 4];

export function start({ playPort = 8082, queryPort = 8085, ledgerPort = 8081, tickMs = 1000, team = 'BLUE' } = {}) {
  const captured = new Map(); // h3 -> { team, version, prev }: prev is the owner before the last capture
  const owner = (h3) => (captured.has(h3) ? captured.get(h3).team : baseOwner(h3));
  const conns = new Set();
  const players = new Map(); // id -> Player
  const sanctions = new Map(); // playerId -> Sanction[], newest first
  let proposals = 0;
  const lastSeq = new Map(); // playerId -> resume point: last accepted deviceSeq
  let sessions = 0;

  const wss = new WebSocketServer({ port: playPort });
  wss.on('connection', (ws, req) => {
    console.log(`mock: handshake traceparent=${req.headers.traceparent ?? 'none'}`);
    const c = { ws, playerId: null, cell: null, progress: 0 };
    conns.add(c);
    ws.on('close', () => conns.delete(c));
    ws.on('message', (raw) => {
      let m;
      try { m = JSON.parse(raw.toString()); } catch { return console.log('mock: ignored non-JSON frame'); }
      if (m?.type === 'hello' && typeof m.playerId === 'string') {
        c.playerId = m.playerId;
        const lastDeviceSeq = Math.max(lastSeq.get(m.playerId) ?? 0, Number.isFinite(m.lastDeviceSeq) ? m.lastDeviceSeq : 0);
        lastSeq.set(m.playerId, lastDeviceSeq);
        ws.send(JSON.stringify({ type: 'welcome', playerId: m.playerId, lastDeviceSeq, sessionId: `mock-${++sessions}` }));
      } else if (m?.type === 'position' && c.playerId && Number.isFinite(m.lat) && Number.isFinite(m.lon)) {
        if (!(m.deviceSeq > lastSeq.get(c.playerId))) return console.log(`mock: dropped position deviceSeq=${m.deviceSeq} at or below ${lastSeq.get(c.playerId)}`);
        lastSeq.set(c.playerId, m.deviceSeq);
        const cell = latLngToCell(m.lat, m.lon, RES);
        if (cell !== c.cell) { c.cell = cell; c.progress = 0; }
      } else {
        console.log(`mock: ignored frame type=${m?.type} (hello=${!!c.playerId})`);
      }
    });
  });

  const teamOf = (c) => players.get(c.playerId)?.teamId ?? team;
  const timer = setInterval(() => {
    const live = [...conns].filter((c) => c.cell && c.ws.readyState === 1);
    for (const c of live) {
      const presence = Object.fromEntries(TEAMS.map((t) => [t, live.filter((o) => o.cell === c.cell && teamOf(o) === t).length]));
      const contested = TEAMS.filter((t) => presence[t] > 0).length >= 2;
      const mine = teamOf(c);
      if (!contested) c.progress += 10; // progress goes to the leading team only while not contested
      if (c.progress >= 100) {
        captured.set(c.cell, { team: mine, version: (captured.get(c.cell)?.version ?? 0) + 1, prev: owner(c.cell) });
        c.progress = 0;
      }
      c.ws.send(JSON.stringify({
        type: 'hexProgress', h3: c.cell, owner: owner(c.cell), contested,
        progress: Object.fromEntries(TEAMS.map((t) => [t, t === mine ? c.progress : 0])),
        presence,
      }));
    }
  }, tickMs);

  const send = (res, code, body) => {
    res.writeHead(code, { 'content-type': 'application/json' });
    res.end(JSON.stringify(body));
  };
  const problem = (res, code, title, detail) => {
    res.writeHead(code, { 'content-type': 'application/problem+json' });
    res.end(JSON.stringify({ status: code, title, detail }));
  };

  const ledger = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/health') return send(res, 200, { status: 'UP' });
    if (u.pathname !== '/v1/players' && u.pathname !== '/v1/players/me') return problem(res, 404, 'Not Found', 'no such route');
    const id = /^Bearer dev-(.+)$/.exec(req.headers.authorization ?? '')?.[1];
    if (!id) return problem(res, 401, 'Unauthorized', 'bearer dev-<playerId> required');
    if (u.pathname === '/v1/players/me' && req.method === 'GET') {
      return players.has(id) ? send(res, 200, { ...players.get(id), sanctions: sanctions.get(id) ?? [] }) : problem(res, 404, 'Not Found', 'player has not joined');
    }
    if (u.pathname !== '/v1/players' || req.method !== 'POST') return problem(res, 405, 'Method Not Allowed', req.method);
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => {
      let j;
      try { j = JSON.parse(body); } catch { return problem(res, 400, 'Bad Request', 'malformed body'); }
      const handle = j?.handle;
      if (typeof handle !== 'string' || handle.length < 3 || handle.length > 20) return problem(res, 400, 'Bad Request', 'handle must be 3 to 20 characters');
      if (!TEAMS.includes(j.teamId)) return problem(res, 400, 'Bad Request', 'unknown team');
      if (players.has(id)) return problem(res, 409, 'Conflict', 'already joined');
      if ([...players.values()].some((p) => p.handle.toLowerCase() === handle.toLowerCase())) return problem(res, 409, 'Conflict', 'handle taken');
      const player = { id, handle, teamId: j.teamId, status: 'ACTIVE', sanctionVersion: 0, joinedAt: new Date().toISOString() };
      players.set(id, player);
      send(res, 201, player);
    });
  });
  ledger.listen(ledgerPort);

  const api = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/health') return send(res, 200, { status: 'UP' });
    if (u.pathname === '/dev/revert' && req.method === 'POST') {
      let body = '';
      req.on('data', (d) => { body += d; });
      req.on('end', () => {
        let h3;
        try { h3 = JSON.parse(body)?.h3; } catch { return problem(res, 400, 'Bad Request', 'malformed body'); }
        if (typeof h3 !== 'string' || !isValidCell(h3)) return problem(res, 400, 'Bad Request', 'h3 must be a cell');
        const restored = captured.has(h3) ? captured.get(h3).prev : baseOwner(h3);
        const ownerVersion = (captured.get(h3)?.version ?? 0) + 1;
        captured.set(h3, { team: restored, version: ownerVersion, prev: restored });
        const near = new Set(gridDisk(h3, 1));
        const frame = JSON.stringify({ type: 'alert', kind: 'CAPTURE_REVERTED', h3, owner: restored, ownerVersion });
        for (const c of conns) if (c.cell && near.has(c.cell) && c.ws.readyState === 1) c.ws.send(frame);
        res.writeHead(204).end();
      });
      return;
    }
    if (u.pathname === '/dev/sanction' && req.method === 'POST') {
      let body = '';
      req.on('data', (d) => { body += d; });
      req.on('end', () => {
        let j;
        try { j = JSON.parse(body); } catch { return problem(res, 400, 'Bad Request', 'malformed body'); }
        const hours = { WARN: null, SUSPEND_24H: 24, SUSPEND_7D: 168 }[j?.level];
        if (typeof j?.playerId !== 'string' || hours === undefined) return problem(res, 400, 'Bad Request', 'playerId and level (WARN, SUSPEND_24H, SUSPEND_7D) required');
        if (!players.has(j.playerId)) return problem(res, 404, 'Not Found', 'player has not joined');
        const now = Date.now();
        const endsAt = hours === null ? null : new Date(now + hours * 3600_000).toISOString();
        sanctions.set(j.playerId, [{ level: j.level, startsAt: new Date(now).toISOString(), endsAt, proposalId: `prop_mock_${++proposals}` }, ...(sanctions.get(j.playerId) ?? [])]);
        const frame = JSON.stringify({ type: 'alert', kind: 'SANCTIONED', level: j.level, endsAt });
        for (const c of conns) if (c.playerId === j.playerId && c.ws.readyState === 1) c.ws.send(frame);
        res.writeHead(204).end();
      });
      return;
    }
    if (u.pathname === '/v1/leaderboards/teams') {
      return send(res, 200, [['RED', 120], ['BLUE', 90], ['GREEN', 30]].map(([id, score], i) => ({ rank: i + 1, id, score })));
    }
    if (u.pathname === '/v1/leaderboards/players') {
      return send(res, 200, [...players.keys()].map((id, i) => ({ rank: i + 1, id, score: 0 })));
    }
    if (u.pathname === '/v1/stats/dominance') {
      return send(res, 200, [...captured].map(([h3, v]) => ({
        h3, timeShare: Object.fromEntries(TEAMS.map((t) => [t, t === v.team ? 1 : 0])), captures: v.version, visits: v.version,
      })));
    }
    if (u.pathname !== '/v1/hexes') return send(res, 404, { error: 'not found' });
    const b = (u.searchParams.get('bbox') ?? '').split(',').map(Number);
    const ok = b.length === 4 && b.every(Number.isFinite) && b[0] < b[2] && b[1] < b[3]
      && b[0] >= -180 && b[2] <= 180 && b[1] >= -90 && b[3] <= 90;
    if (!ok || u.searchParams.get('res') !== '9') return send(res, 400, { error: 'bad bbox or res' });
    const [x0, y0, x1, y1] = b;
    const km2 = (x1 - x0) * 111.32 * Math.cos(((y0 + y1) / 2) * Math.PI / 180) * (y1 - y0) * 110.57;
    if (km2 > MAX_AREA_KM2) return send(res, 400, { error: 'bbox too large' });
    const cells = polygonToCells([[y0, x0], [y1, x0], [y1, x1], [y0, x1]], RES);
    if (cells.length > MAX_CELLS) return send(res, 400, { error: 'bbox too large' });
    send(res, 200, cells.map((h3) => ({
      h3, ownerTeam: owner(h3), ownerVersion: captured.get(h3)?.version ?? 0, weight: 1, masked: false,
    })));
  });
  api.listen(queryPort);

  return () => {
    clearInterval(timer);
    for (const c of conns) c.ws.terminate();
    wss.close();
    for (const s of [api, ledger]) { s.close(); s.closeAllConnections(); }
  };
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  const playPort = 8082, queryPort = 8085, ledgerPort = 8081;
  start({ playPort, queryPort, ledgerPort, tickMs: Number(process.env.MOCK_TICK_MS ?? 1000), team: process.env.MOCK_TEAM || 'BLUE' });
  console.log(`mock gateway: /play on ${playPort}, /v1/hexes on ${queryPort}, ledger on ${ledgerPort}`);
}
