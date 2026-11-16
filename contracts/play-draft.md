# /play frames and GET /v1/hexes

Status: DRAFT by W5, for W2 and W4 at the workshop.

The mock in `mobile/dev/` serves exactly this: `/play` on 8082 and `/v1/hexes` on 8085, the design's ports for the gateway and the query service.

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
- `deviceTs` is a `date-time` string ending in `Z`.
- The client sends no cell: the server computes it (design section 3.12).
- Extra fields are allowed.

## GET /v1/hexes

`GET /v1/hexes?bbox=<minLon>,<minLat>,<maxLon>,<maxLat>&res=9` returns 200 with a JSON array of `HexOwner` objects (`schemas/HexOwner.schema.json`), one per resolution-9 cell whose centre lies in the box:

```json
[ { "h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 1, "weight": 1, "masked": false } ]
```

A missing or malformed `bbox`, or `res` other than 9, gives 400. The mock also gives 400 for more than 400 cells in the bbox.

## Open point

The design puts the access token in the WebSocket handshake, while `hello` carries `playerId` under `AUTH=dev`. W2 decides how the two meet once Keycloak lands.
