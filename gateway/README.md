# presence-gateway (W2)

Phones and bots connect on WS `/play` (port 8082). The gateway turns their positions into `presence.pings.v1` records (design §3.2, §3.12). Vert.x 5, one event loop per core, `com.uber:h3` for the cells.

| Direction | Where | What |
|---|---|---|
| in | WS `/play` | `hello`, then `position` frames (`contracts/play-draft.md`, `contracts/asyncapi/play.yaml`) |
| out | WS `/play` | `welcome` with the resume point (`lastDeviceSeq`, `sessionId`); `hexProgress`, `hexCaptured` for the player's cell and the ring around it; `alert` when the player is sanctioned, and `alert` `CAPTURE_REVERTED` when a capture of the player's hex or a neighbour is reverted |
| in | `hex.progress.v1` (group `cc-gateway-fanout`) | zone-engine's `HexProgress`, fanned out to the sockets around each hex |
| in | `game.events.v1` (group `cc-gateway-notify`) | `HexCaptured` (fanned out), `PlayerJoined` (team), `PlayerSanctioned` (sanction version, `alert` to the player), `CaptureReverted` (`alert` `CAPTURE_REVERTED` with `h3`, `owner` = `ownerTeam`, `ownerVersion` to the sockets whose cell is the hex or one of its 6 neighbours; added by Alex for W5, Week 4) |
| out | `<topic>.<group>.dlt` | fan-out records it cannot read, with partition and offset headers |
| out | `presence.pings.v1`, key playerId | `PlayerPosition` (`contracts/schemas/PlayerPosition.schema.json`) with the cell after hysteresis, `rawH3`, `distanceM`, `serverTs`, `sessionId`, and the interim `team`/`sanctionVersion` from the ledger |
| out | `presence.pings.dlt` | refused frames as received, reason in `kafka_dlt-exception-message` |
| call | ledger `GET /v1/players/me` | the player's team, once per player, before `welcome`, unless `PlayerJoined` told it already (`LEDGER_URL`; the player's own token: `dev-<playerId>` or the Keycloak token) |

HTTP on the same port (logs: one JSON object a line, with `traceparent` and `playerId` in `mdc`): `GET /health` (503 `STARTING` until the fan-out follows the end of its topics), `GET /v1/connections/stats` (design §3.8; counters: connections, published, dead-lettered, rate-limited, replayed, cell changes, `admissionRejected`, `fanoutIn`, `framesOut`, `conflated`, `slowWaits`, `maxPending`).

## Rules

1. The first frame must be `hello`, or the socket is closed with 1008. A second socket of the same player replaces the first (closed with 4000).
2. `welcome.lastDeviceSeq` is the later of the gateway's last accepted `deviceSeq` and the hello's. A position at or below it is dropped (H5). The gateway keeps this per player across reconnects. It does not survive a gateway restart, so the client's `hello.lastDeviceSeq` matters then.
3. Rate limit per socket: burst 5, then 1 frame per second. A phone sends every 2 s. Frames over 4 KB close the socket.
4. Cell: resolution 9 of `lat`/`lon`. Hysteresis (design §3.4, H4): the player moves to a new cell after 2 positions in a row at least 15 m inside it (`Hysteresis`). The design's "15 m inside or 2 consecutive positions", read with "or", fails its own H4 test (55 changes in 10 minutes), so both must hold.
5. A frame that fails the schema checks (not JSON, no `type`, wrong types, `lat` out of range, `deviceTs` not ending in `Z`, …) goes to `presence.pings.dlt`; the socket stays open.
6. Fan-out (design §3.7, H8): a socket follows its cell after hysteresis and the ring of 6 around it (`GATEWAY_FANOUT_RING`). Each socket has a `WriteQueue` that keeps the **latest frame per hex** (`p:<h3>` for progress, `c:<h3>` for captures, `r:<h3>` for revert alerts, one sanction alert). The event loop writes from it while Vert.x's write queue has room (`GATEWAY_WRITE_QUEUE_BYTES`, also the kernel send buffer) and waits for the drain handler when it has none. A stalled phone holds at most one frame per followed hex: memory stays flat, and when it reads again it gets the latest state, not a backlog.
7. The fan-out consumers start at the end of their topics: hex state at connect comes from `GET /v1/hexes` (W4), live changes from the socket. Two gateways each get every record (their own consumer, no shared group offsets).
8. `AUTH=oidc` (design §3.14): the handshake must carry the Keycloak access token (`Authorization: Bearer …` or `?access_token=…` for clients that cannot set headers). RS256, issuer `OIDC_ISSUER`, keys from `OIDC_JWK_SET_URI`, expiry checked. No or bad token closes the socket with 1008. `hello.playerId` must be the token's `sub` (1008 otherwise). Under `AUTH=dev` (default) the player is who `hello` says.
9. Admission control (H7): 200 new sockets a second for the whole gateway (`GATEWAY_ADMISSION_PER_S`, burst two seconds' worth); the rest get HTTP 503 at the handshake. Clients retry after uniform(1, min(30, 2 + n/2)) s, n = failures in a row (`contracts/asyncapi/play.yaml`).
10. Poison records (H14): a fan-out record that is malformed goes to `<topic>.<group>.dlt` at once; one whose handling fails otherwise is tried again after 1 s, 2 s and 4 s, then dead-lettered, and the follower goes on (`Backoff`). Malformed positions go to `presence.pings.dlt` at once.
11. Clock (H13): `deviceTs` is passed on as sent and never used; `serverTs` is the gateway's.
12. Tracing (design §3.13): the socket continues the handshake's `traceparent` or starts a trace; each ping carries a `traceparent` header with a span of its own, which fairplay-detector continues on `SuspicionRaised`.

| Variable | Default |
|---|---|
| `GATEWAY_PORT` | 8082 |
| `KAFKA_BOOTSTRAP` | 127.0.0.1:19092 |
| `LEDGER_URL` | none (no team in the pings) |
| `GATEWAY_RATE_PER_S`, `GATEWAY_RATE_BURST` | 1, 5 |
| `GATEWAY_HYSTERESIS_M`, `GATEWAY_HYSTERESIS_FIXES` | 15, 2 |
| `GATEWAY_STUB_ECHO` | false (the Week 1 stub `hexProgress` per position, through the same queue) |
| `GATEWAY_FANOUT_RING` | 1 (cell + 6 neighbours) |
| `GATEWAY_WRITE_QUEUE_BYTES` | 32768 |
| `AUTH`, `OIDC_ISSUER`, `OIDC_JWK_SET_URI` | dev; compose passes the Keycloak values of `.env.example` |
| `GATEWAY_ADMISSION_PER_S` | 200 |
| `GATEWAY_INSTANCES` | number of cores |

## Run

```sh
docker compose --env-file .env.example --profile w2 up -d --build --wait
curl -s http://127.0.0.1:8082/v1/connections/stats
```

With the engine and W3's bots on the gateway:

```sh
docker compose --env-file .env.example --profile w2 --profile w3 up -d --build --wait
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 50 --sink ws \
  --ws-url ws://presence-gateway:8082/play --scenario hex --team BLUE --duration-s 30
```

The app (`mobile/.env`): `EXPO_PUBLIC_GATEWAY_WS_URL=ws://<host>:8082/play`.

## Verify

Needs JDK 25 and Docker; the ITs share one Redpanda in Testcontainers (`TestKafka`).

```sh
cd gateway && ./mvnw -B clean verify
```

Without a local JDK 25:

```sh
docker run --rm --network host -v "$PWD:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=localhost -w /src/gateway eclipse-temurin:25-jdk sh ./mvnw -B clean verify
```

`HysteresisTest` is the Week 1 border-jitter test and H4 (§3.6: 10 m of noise on a border for 10 minutes, at most 2 changes). `GatewayIT.positionsFromAFakeClientAppearOnTheTopic` is the Week 1 done-when.

Week 2: `AuthIT` covers `AUTH=oidc` with an in-test RSA key.

Hazard tests (Week 3, design §3.6):

| Hazard | Test | Result |
|---|---|---|
| H4 border jitter | `HysteresisTest` | at most 2 changes in 10 minutes on a border (0 with the rule) |
| H7 reconnect storm | `ReconnectStormIT` | 2,000 bots, gateway killed and restarted on the same port: all back with a welcome in about 12.4 s (< 15 s); worst event-loop lag about 10 ms; admission refused about 2,800 handshakes |
| H8 slow phone network | `FanOutIT.slowSocketsKeepTheHeapFlatAndGetTheLatestStateNotABacklog` | 100 sockets read at 5 KB/s while 40,000 progress records (18 MB) go out: heap growth < 64 MB, ≤ 16 frames waiting per socket, every socket ends on the latest version of each hex in fewer than 2,000 frames |
| H13 device clock skew | `GatewayIT.aDeviceClockFiveMinutesOffChangesNothing` | clocks 5 min ahead and behind: both pings published with the gateway's `serverTs` and the same cell |
| H14 poison message | `GatewayIT.poisonPositionsGoToTheDltWithin10SecondsAndLaterOnesStillFlow`, `BackoffTest`, `FanOutIT.aRecordTheFanOutCannotReadGoesToItsDeadLetterTopic` | 3 malformed positions on the DLT within 10 s, the next position published; retries after 1, 2, 4 s |

The test clients use `-Djdk.httpclient.receiveBufferSize=16384` (failsafe `argLine`), a phone-sized buffer, so a 5 KB/s client is not fed from a large local buffer.
