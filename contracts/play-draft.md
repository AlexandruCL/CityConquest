# /play frames and GET /v1/hexes

Status: DRAFT by W5, for W2 and W4 at the workshop.

The mock in `mobile/dev/` serves exactly this: `/play` on 8082 and `/v1/hexes` on 8085, the design's ports for the gateway and the query service. It also stands in for the ledger on 8081 and serves three more query routes on 8085:

- Ledger (8081), bearer `dev-<playerId>` required (401 without): `POST /v1/players` body `{handle, teamId}` gives 201 with the ledger `Player`, 409 for a taken handle (compared without case) or a caller who already joined, 400 for a handle outside 3 to 20 characters or an unknown team; `GET /v1/players/me` gives 200 or 404. Errors are `application/problem+json` with `status`, `title` and `detail`.
- Query (8085): `GET /v1/leaderboards/teams` (RED 120, BLUE 90, GREEN 30), `GET /v1/leaderboards/players` (the joined players, score 0), `GET /v1/stats/dominance` (the cells the mock owns, `timeShare` 1 for the owner).
- Dev (8085, no auth): `POST /dev/revert {"h3"}` sets the cell's owner back to the owner before its last mock capture (or the base owner), raises the version by 1, and sends `alert` `CAPTURE_REVERTED` to every socket in that hex or its 6 neighbours; 204, or 400 for a bad body.
- Dev (8085, no auth): `POST /dev/sanction {"playerId", "level"}` adds a sanction to a joined player (`startsAt` now, `endsAt` now + 24 h for `SUSPEND_24H`, + 7 d for `SUSPEND_7D`, null for `WARN`, `proposalId` `prop_mock_<n>`) and sends `alert` `SANCTIONED` (`level`, `endsAt`) to that player's sockets; 204, 400 for a bad body or level, 404 for an unknown player.
- `GET /v1/players/me` also returns `sanctions` (newest first, `[]` by default), the W5 draft in `ledger.yaml` until W1 implements it.
- Resume rule: `welcome` carries `lastDeviceSeq` = the later of the last `deviceSeq` the mock accepted for the player and `hello.lastDeviceSeq`, plus `sessionId` `mock-<n>`. A position at or below that point is dropped and logged.

## WS /play

Schemas: `schemas/PlayHello.schema.json`, `PlayPosition`, `PlayWelcome`, `PlayHexProgress`.

Client to server:

```json
{ "type": "hello", "playerId": "pl_0417", "lastDeviceSeq": 0 }
```

```json
{ "type": "position", "deviceSeq": 1, "lat": 45.75372, "lon": 21.22571,
  "accuracyM": 8.5, "speedKmh": 4.2, "steps": 0, "mockFlag": false,
  "deviceTs": "2026-11-16T10:00:00.000Z" }
```

Server to client:

```json
{ "type": "welcome", "playerId": "pl_0417" }
```

```json
{ "type": "hexProgress", "h3": "891ec2a1d23ffff", "owner": "RED", "contested": true,
  "progress": { "RED": 0, "BLUE": 40, "GREEN": 0 },
  "presence": { "RED": 1, "BLUE": 2, "GREEN": 0 } }
```

Rules:

- `hello` is the first frame after the socket opens; `lastDeviceSeq` is 0 in Week 1.
- `owner` is `RED`, `BLUE`, `GREEN` or `null`.
- `progress` values are integers from 0 to 100. `presence` values are integers of at least 0.
- `contested` is true when a team other than the owner has progress above 0.
- The mock (`mobile/dev/mock-gateway.mjs`) sets `contested` true while players of two or more teams stand in the cell, takes each socket's team from its joined player (else `MOCK_TEAM`), and sends progress only while the cell is not contested.
- `deviceTs` is a `date-time` string ending in `Z`.
- The client sends no cell: the server computes it (design section 3.12).
- Extra fields are allowed.

## GET /v1/hexes

`GET /v1/hexes?bbox=<minLon>,<minLat>,<maxLon>,<maxLat>&res=9` returns 200 with a JSON array of `HexOwner` objects (`schemas/HexOwner.schema.json`), one per resolution-9 cell whose centre lies in the box:

```json
[ { "h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 1, "weight": 1, "masked": false } ]
```

A missing or malformed `bbox`, or `res` other than 9, gives 400. The mock also gives 400 for more than 400 cells in the bbox.

## What presence-gateway does (W2, Week 1)

The real gateway (`gateway/`, port 8082) serves the frames above; the AsyncAPI draft is `asyncapi/play.yaml`.

- `welcome` also carries `lastDeviceSeq` and `sessionId` (`schemas/PlayWelcome.schema.json`). `lastDeviceSeq` is the resume point: the later of the gateway's last accepted `deviceSeq` for the player and the `hello`'s `lastDeviceSeq`. A position at or below it is dropped as a replay, so a client that restarts its counter must continue above `welcome.lastDeviceSeq`.
- Before `welcome` the gateway asks the ledger for the player's team (`GET /v1/players/me`, dev token); positions sent before `welcome` are dropped.
- A first frame other than `hello` closes the socket with 1008. After `welcome`, a frame that is not JSON, has no `type`, has an unexpected `type` or fails the `position` checks goes to `presence.pings.dlt` with the reason; the socket stays open.
- A second socket that says `hello` for the same player replaces the first, which is closed with 4000.
- Rate limit per socket: 5 frames at once, then 1 per second (`GATEWAY_RATE_*`); extra frames are dropped. Frames over 4 KB close the socket.
- Week 1 stub: after each position the gateway answers a `hexProgress` for the player's cell with `owner` null, no progress, the player present and `"stub": true`. Off by default since Week 2 (`GATEWAY_STUB_ECHO=true` turns it on).

## Week 2: fan-out and new frames (W2, DRAFT)

The gateway sends zone-engine's `hex.progress.v1` for the player's cell and the 6 around it, as `hexProgress` (`schemas/PlayHexProgress.schema.json`), with two optional extra fields: `ownerVersion` and `version` (the engine's). A client that keeps the highest `version` per hex can drop older frames. A slow socket gets the latest frame per hex, not every one.

Two new server frames, from `game.events.v1`:

```json
{ "type": "hexCaptured", "h3": "891ec2a1d23ffff", "owner": "BLUE", "fromTeam": null, "ownerVersion": 1 }
```

```json
{ "type": "alert", "kind": "SANCTIONED", "level": "SUSPEND_24H", "sanctionVersion": 2, "endsAt": "2026-12-11T09:00:00.000Z" }
```

- `hexCaptured` goes to the sockets around the hex; `owner` is the new owner (`toTeam` of `HexCaptured`).
- `alert` goes to the sanctioned player's socket only; `endsAt` is null for `WARN`.
- `alert` kind `CAPTURE_REVERTED` (W5 draft for W2) goes to the sockets that follow the hex: `{ "type": "alert", "kind": "CAPTURE_REVERTED", "h3": "891ec2a1d23ffff", "owner": "RED", "ownerVersion": 3 }`; `owner` is the restored owner or null.
- Clients ignore frame types they do not know.

## Auth (Week 2)

Under `AUTH=oidc` the WebSocket handshake carries the Keycloak access token: `Authorization: Bearer <token>`, or `?access_token=<token>` where the client cannot set headers (browsers). The socket closes with 1008 when the token is missing, invalid or expired, or when `hello.playerId` is not the token's `sub`. Frames sent before the token is checked (a few ms) are dropped, so a client sends `hello` after the socket is open, as now. Under `AUTH=dev` nothing changes.
