# Glossary: Abud (W2, Edge + Fair-play)

Abud claimed W2 on Sunday 22 November 2026, after the Week 1 block (Monday 16 to Friday 20 November). The Week 1 work below was done that Sunday on branch `abud`.

The design (`C-CityConquest-design.pdf`, gitignored) is not on this machine; Abud pasted its text into the session the same day and the Week 1 work was checked against it (§n refers to it). The check changed the hysteresis rule (decision 6), the stats path (§3.8) and the compose networks (§3.13), and answered the plan's H4 note.

## Done
| ID | What | Verify summary |
|---|---|---|
| WK1-claim | W2 owner set to Abud in `IMPLEMENTATION_PLAN.md` (status line and table) and `plan/W2-edge-fairplay.md` | — |
| WK1-ws | `presence-gateway` (`gateway/`, Vert.x 5.2.3, port 8082): WS `/play`, `hello` → ledger team lookup → `welcome` with the resume point; second socket of a player replaces the first (4000); non-`hello` first frame closes with 1008; `GET /health`, `GET /v1/connections/stats` (§3.8) | `GatewayIT` 7/7 (Redpanda in Testcontainers) |
| WK1-resume | Resume with `deviceSeq`: `welcome.lastDeviceSeq` = later of the gateway's and the hello's; positions at or below it are dropped | `PlayerStateTest` 4/4, `GatewayIT.aReconnectResumesAndDropsReplayedPositions` |
| WK1-h3 | H3 resolution 9 with `com.uber:h3` 4.5.1 | `PlayerStateTest`, `GatewayIT` |
| WK1-hyst | Hysteresis: new cell after 2 positions in a row at least 15 m inside it (§3.4) | `HysteresisTest` 8/8: **the border-jitter test** (50 fixes alternating 4 m out / 2 m in, cell never changes) and **H4** as §3.6 states it (a bot on a border, 10 m of noise, a fix every 2 s for 10 minutes → at most 2 changes; 0 with the rule). The "or" rule gave 55 changes. Earlier mutation check (count rule set to 1 → 4 of 6 fail) |
| WK1-rate | Token bucket per socket (burst 5, 1/s), 4 KB frame limit | `TokenBucketTest` 3/3, `GatewayIT.aFloodIsRateLimited` |
| WK1-kafka | `presence.pings.v1` keyed by playerId (idempotent, acks=all); malformed frames to `presence.pings.dlt` with Spring Kafka DLT headers | `GatewayIT.positionsFromAFakeClientAppearOnTheTopic`, `GatewayIT.malformedFramesGoToTheDeadLetterTopicAndTheSocketStaysOpen` |
| WK1-stub | Day 1-2 stub: a fake `hexProgress` for the player's cell after each position (`"stub": true`, `GATEWAY_STUB_ECHO`) | `GatewayIT` |
| WK1-frames | Frame checks against `contracts/schemas/Play*.schema.json`; the ping carries every field `PlayerPosition` requires | `PlayFramesTest` 9/9 |
| WK1-spike | Kafka Streams spike (`fairplay/`, Kafka 4.4.0): per-player windowed max speed from `serverTs`, `TopologyTestDriver` | `SpeedFeatureTest` 7/7 |
| WK1-done | Done-when: *fake client sends positions and they appear on the topic; border-jitter unit test passes* | gateway `./mvnw -B clean verify`: 24 unit + 7 IT, `BUILD SUCCESS` (after the design check); fairplay: 7, `BUILD SUCCESS` |
| WK1-e2e | The chain on compose (profiles `w2` + `w3`, project `cc-w2check`, removed afterwards with `down -v`): 50 W3 bots with `--sink ws` → gateway → engine → ledger | bots: 50 joined, 50 connected, 732 positions, 732 `hexProgress` back, 0 failures. Gateway stats: published 732, deadLettered 0, rateLimited 0. Pings carry `team` BLUE from the ledger. `CaptureCompleted cap-891e1928ecfffff-0-BLUE` on `game.commands.v1`, then `HexCaptured` on `game.events.v1`; `presence.pings.dlt` empty |
| WK1-contracts | `asyncapi/play.yaml` (draft); `PlayWelcome` + `lastDeviceSeq`, `sessionId`; `PlayerPosition` + `rawH3`, `distanceM`; gateway notes in `play-draft.md`, `topics.md`, `README.md` | JSON parses; `PlayFramesTest` checks the frames against the schemas' `required` |

## Decisions
From the design where it says; otherwise decided here.

| # | Topic | Value | Source |
|---|---|---|---|
| 1 | Folders | `gateway/` (presence-gateway), `fairplay/` (detector, spike only) | Like W3's `engine/`, `bots/` |
| 2 | Stack | Vert.x 5.2.3 core only (no Spring), plain `kafka-clients` 4.4.0 producer, Jackson 3, `com.uber:h3` 4.5.1, JDK 25 | §3.2 (Vert.x 5, `com.uber:h3`). §3.2 lists `vertx-kafka-client`; the plain producer is the same client underneath and is what W3 uses. `max.block.ms` 2 s bounds a stall of the event loop; Week 2 moves the Kafka consumer side to `vertx-kafka-client` if the fan-out needs it |
| 3 | Team in the ping | From the ledger `GET /v1/players/me` (dev token) once per player before `welcome`; omitted when unknown | `PlayerPosition` interim `team`; the ledger does not emit `PlayerJoined` yet |
| 4 | Resume | `welcome` gains `lastDeviceSeq` (the later of gateway and hello) and `sessionId`; positions at or below it are dropped | Plan: "hello/resume with `deviceSeq`"; the engine drops non-newer `deviceSeq` too |
| 5 | Takeover | A newer `hello` for the same player closes the older socket with 4000 | Reconnect storms (H7, Week 3) |
| 6 | Hysteresis | Switch after 2 positions in a row at least 15 m inside the new cell (distance to the new cell's edges); a shallower position breaks the run; the first position sets the cell. `GATEWAY_HYSTERESIS_FIXES=1` gives the pure 15 m rule | §3.4 says "15 m inside the new cell or on two consecutive positions"; with "or", §3.6 H4 fails (55 changes), so both must hold. **Tell the team** (plan section 3 still says "15 m or 2 consecutive") |
| 7 | Rate limit | Per socket, burst 5, 1 per second; frames over the limit are dropped and counted, not dead-lettered; 4 KB max frame | Plan: "rate limit"; admission control (200 connects/s) is Week 3 |
| 8 | Dead letters | `presence.pings.dlt` (already in `init-topics.sh`), key = playerId, value = raw frame, headers `kafka_dlt-original-topic` and `kafka_dlt-exception-message`. Before `hello`, the socket is also closed (1008) | Plan topic name; headers as W3's engine so arena-query's DLQ view reads them |
| 9 | Extra ping fields | `sessionId` per socket, `rawH3`, `distanceM` (absent on the first position); no `jump` (detector's job) | W4's expectations, `IMPLEMENTATION_PLAN.md` section 8 |
| 10 | Stub | One fake `hexProgress` per accepted position, `owner` null, no progress, player present, `"stub": true` | Plan section 2: "gateway echoes a fake hex update" |
| 11 | Compose | `presence-gateway`, `./gateway`, profile `w2`, 400 MB, networks internal + public, `/health`, port 127.0.0.1:8082, waits for the ledger | §3.13 |
| 12 | Spike feature | Max implied speed per player per tumbling window (30 min in the test), event time = `serverTs`. Week 2 uses sliding windows | Plan: "one windowed speed feature"; §1.1 per-player sliding windows; §3.4 server time authoritative; §3.6 H13 |
| 13 | HTTP paths | `GET /health`, `GET /v1/connections/stats` on 8082; the detector later on 8084 (`GET /v1/players/{id}/features`, `GET /v1/rules`) | §3.8, §3.13 |
| 14 | Auth | `hello.playerId` under `AUTH=dev`; Week 2 reads the access token from the WebSocket handshake | §3.14 |

## Changes outside `gateway/`, `fairplay/`, `abud/`
| File | Change |
|---|---|
| `IMPLEMENTATION_PLAN.md`, `plan/W2-edge-fairplay.md` | W2 owner = Abud; the W2 plan's H4 note answered from the design (§3.6) |
| `docker-compose.yml` | service `presence-gateway` (profile `w2`) |
| `contracts/` | new `asyncapi/play.yaml`; `PlayWelcome` and `PlayerPosition` schemas extended (optional fields only); notes in `play-draft.md`, `topics.md`, `README.md`. All DRAFT |

## Hand-offs
| Name | Where | Used by |
|---|---|---|
| Real `/play` on 8082 | `docker compose --profile w2` | W5 app, W3 bots (`--sink ws --ws-url ws://presence-gateway:8082/play`) |
| Real `presence.pings.v1` with `team`, `sessionId`, `distanceM` | gateway | W3 engine, W4 `cc-query-live` |
| Gateway dead letters in arena-query's DLQ view | `presence.pings.dlt` | W4 |
| `/play` AsyncAPI draft | `contracts/asyncapi/play.yaml` | W4 (review), W5 |

## Messages to send (Abud)
| To | Message |
|---|---|
| Team | Hysteresis: the design's "15 m inside the new cell or 2 consecutive positions" fails its own H4 test, so the gateway needs 2 positions in a row at least 15 m inside (decision 6). For the outdoor test in Week 2: you change hex about 15 m past the border, after 2 fixes (about 4 s) |
| Alex (W5) | 1. The real gateway is on 8082, same frames as your mock. 2. `welcome` now has `lastDeviceSeq`: the app's `deviceSeq` restarts at 1 per screen life, so after a reconnect its positions are dropped until they pass it. Continue from `welcome.lastDeviceSeq + 1` (or keep the counter rising). 3. A first frame other than `hello` closes the socket with 1008; a second socket for the same player closes the first with 4000. 4. Outdoor GPS test for hysteresis tuning in Week 2 |
| Fabi (W3) | 1. `bots/mvnw` and `engine/mvnw` are committed as 100644 and their Dockerfiles run `./mvnw`, so the images fail with exit 126 outside Windows. Use `RUN sh ./mvnw` (as `query/`) or `git update-index --chmod=+x`. I did not change your files. 2. The bots work against the real gateway: 50 bots → 1 capture through `/play`. 3. Pings now carry `team` from the ledger until `PlayerJoined` lands |
| Ionut (W1) | 1. The gateway calls `GET /v1/players/me` with `Bearer dev-<playerId>` for the team; please keep that working until `PlayerJoined` and Keycloak. 2. Compose has a new `presence-gateway` service (profile `w2`) that waits for `game-ledger` |
| Capa (W4) | `presence.pings.v1` from the gateway has `sessionId`, `speedKmh`, `accuracyM`, `distanceM`, no `jump`; dead letters on `presence.pings.dlt` with the DLT headers. AsyncAPI for `/play` is in `contracts/asyncapi/play.yaml` for review |

## Open
- Hysteresis reading (decision 6): confirm with the team; tune on the outdoor test (risk 6).
- The token in the WebSocket handshake (Keycloak, Week 2) vs `hello.playerId`.

## Resume here
- This Mac has JDK 17 and no Maven or `docker compose` plugin; Docker runs on colima. Build in a container from the repo root:
  `docker run --rm --network host -v "$PWD:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=localhost -w /src/gateway eclipse-temurin:25-jdk sh ./mvnw -B clean verify` (`-w /src/fairplay` for the spike).
  Compose through the CLI image: `docker run --rm -i -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:$PWD" -w "$PWD" docker:29-cli docker compose ...`.
- CI needs no change: the build job runs `./mvnw -B verify` in every folder with a `pom.xml`.
- Week 2: gateway fan-out from `hex.progress.v1` / `game.events.v1` with per-connection conflation (replaces the stub); detector with 30-minute windows (hopping, see `fairplay/README.md`), features, rule hits, `SuspicionRaised` (with `caseId` and `evidenceIds`, W4 needs both); standby replicas; outdoor GPS test with W5.
