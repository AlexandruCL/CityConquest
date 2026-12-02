# Glossary: Abud (W2, Edge + Fair-play)

Abud claimed W2 on Sunday 22 November 2026, after the Week 1 block (Monday 16 to Friday 20 November). The Week 1 work below was done that Sunday on branch `abud`; the Week 2 work on Wednesday 2 December, on the same branch.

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

### Week 2 (Wednesday 2 December 2026, branch `abud`)
| ID | What | Verify summary |
|---|---|---|
| WK2-fanout | Gateway fan-out (`FanOut`): two consumers (`hex.progress.v1` as `cc-gateway-fanout`, `game.events.v1` as `cc-gateway-notify`), each assigns all partitions and starts at the end; `/health` is 503 until both reached it. Sockets follow their cell after hysteresis + the ring of 6 (`Subscriptions`). `hexProgress` (with `ownerVersion`, `version`), new `hexCaptured`, `alert` (SANCTIONED, own socket only). `PlayerJoined`/`PlayerSanctioned` update the team and sanction version in the pings. Unreadable records to `<topic>.<group>.dlt` | `FanOutIT` 5/5: progress reaches the cell and the ring, not a hex 6 away; capture and sanction reach the player, the next ping has `sanctionVersion` 1; a bad record lands on `hex.progress.v1.cc-gateway-fanout.dlt` with the original topic and the reason; `/health` 200. `PlayFramesTest` 12/12 (the engine's contested fixture, the ledger's HexCaptured and PlayerSanctioned fixtures), `PlayerStateTest` 5/5, `SubscriptionsTest` 3/3 |
| WK2-conflation | One `WriteQueue` per socket keeps the latest frame per hex; the event loop drains it while Vert.x's write queue has room (`GATEWAY_WRITE_QUEUE_BYTES` 32 KB, also the kernel send buffer) and waits for the drain handler otherwise | `WriteQueueTest` 2/2 (100 000 offers for 7 hexes hold 7). **Done-when slow-socket test** `FanOutIT.slowSocketsKeepTheHeapFlatAndGetTheLatestStateNotABacklog`: 20 stalled sockets, 40 000 records of about 450 bytes (18 MB, 360 MB as 20 backlogs): heap growth < 64 MB, `maxPending` ≤ 16, `conflated` > 40 000, `slowWaits` > 0; the resumed socket gets the latest `version` of every hex in fewer than 20 000 frames |
| WK2-detector | `fairplay-detector` replaces the spike: Processor API + `player-windows` store (JSON, changelog), 30 one-minute buckets per player sliding with every position, rules TELEPORT, SPEED, MOCK_FLAG, ACCURACY, STEPS, features, `SuspicionRaised` (one case per player per UTC day, new record when a new rule hits, rising `aggregateVersion`, `zone`), DLT, idle expiry on stream time, `/health`, `/v1/rules`, `/v1/players/{id}/features` (8084) | `DetectorTest` 11/11 (walker, teleport+mock 0.94, speed spoof 0.88, tram rider in `tram_corridor` 0.76 on the real OSM line, old-town multipath `ACCURACY` in `old_town`, mock walker, replays, new day, expiry, minute border, 800 m glitch), `DetectorTopologyTest` 4/4 (the contract's position fixture; output has every field of the `fairplay.signals.v1` fixture; DLT headers; expiry) |
| WK2-standby | 2 stream threads, `num.standby.replicas` 1, at least once, commit 1 s | **Done-when** `FairplayIT` 2/2: two instances on Redpanda, standby tasks assigned, a teleport bot (4 positions, mock on) → `SuspicionRaised` with `TELEPORT` and `MOCK_FLAG` in < 10 s (about 2 s) |
| WK2-oidc | `AUTH=oidc` on `/play` (`TokenVerifier`, nimbus-jose-jwt 10.10): token from `Authorization` or `?access_token=`, checked off the event loop; `hello.playerId` must be `sub`; the ledger lookup uses the player's own token | `TokenVerifierTest` 2/2 (wrong issuer, expired, other key, dev token refused), `AuthIT` 4/4 (header, query, wrong player 1008, no/bad token 1008). Not yet run against the compose Keycloak |
| WK2-compose | `fairplay-detector` service (profile `w2`, 500 MB, volume `fairplay-state`, 127.0.0.1:8084); gateway `GATEWAY_STUB_ECHO` false and `AUTH`/`OIDC_*` passed; 3 DLTs in `init-topics.sh` | `up --profile w2 --profile w3 --wait`: 12 healthy |
| WK2-e2e | Night scenario on compose (`cc-w2check`, `down -v` after): 100 bots `--sink ws --scenario night --duration-s 180` | bots: 100 connected, 8 939 positions, 4 311 `hexProgress` back from the real engine through the fan-out (stub off), 0 failures; gateway `deadLettered` 0. Detector vs `bots/labels/labels.csv`: TELEPORT_MOCK 7/7 `[MOCK_FLAG, TELEPORT]` 0.94; TRANSIT_PASSENGER 23/23 `[SPEED, STEPS]` 0.76 in `tram_corridor`; OLD_TOWN_MULTIPATH 18/18 `[ACCURACY]` 0.3 (16 in `old_town`, 2 just outside the circle); MIXED 0/13, DOMINANCE 0/24, NONE 0/15 cases. Before the glitch rule, 2 MIXED had a false `STEPS` |
| WK2-e2e-walk | Walk scenario with cheaters: 60 bots `--scenario walk --cheaters-pct 20 --duration-s 180` through the gateway | bots: 60 connected, 5 374 positions, 3 947 `hexProgress` back, 0 failures. Detector vs labels: TELEPORT_MOCK 4/4 `[MOCK_FLAG, TELEPORT]` 0.94; MOCK_FLAG 4/4 `[MOCK_FLAG]` 0.7; SPEED_SPOOF 4/4 (2 `[SPEED, STEPS]` 0.88, 2 `[STEPS]` 0.7: no 60 s run above 20 km/h in 3 minutes); honest 0/48 cases. Recall 12/12, no false positive. The walk area is the old town, so these cases carry `zone` `old_town`, whose rules (`[ACCURACY]`) do not cover them |
| WK2-done | Done-when: *teleport bot yields `SuspicionRaised` within seconds; slow-socket test keeps heap flat* | gateway `./mvnw -B clean verify`: 35 unit + 16 IT, `BUILD SUCCESS`; fairplay: 15 unit + 2 IT, `BUILD SUCCESS` |

## Decisions
From the design where it says; otherwise decided here.

| # | Topic | Value | Source |
|---|---|---|---|
| 1 | Folders | `gateway/` (presence-gateway), `fairplay/` (fairplay-detector; Week 1 spike only, the service since Week 2) | Like W3's `engine/`, `bots/` |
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
| 15 | Fan-out consumers | Plain `kafka-clients` consumer on a daemon thread per topic (not `vertx-kafka-client`), `assign` all partitions, seek to end; frames pushed into each socket's queue from that thread, written on the socket's event loop | Every gateway must see every record, so no group partitioning; state at connect is W4's `GET /v1/hexes` |
| 16 | Subscriptions | Cell after hysteresis + `gridDisk` ring 1 (7 hexes), moved on every cell change | §3.7 "subscriptions per surrounding hex" |
| 17 | Conflation keys | `p:<h3>` progress, `c:<h3>` capture, `alert:sanction`, `stub:<h3>`; the newest frame replaces a waiting one, order of first arrival kept | §3.7, H8 |
| 18 | Slow sockets | Vert.x write queue and kernel send buffer both 32 KB; above it wait for the drain handler; nothing else is dropped or closed | H8; Week 3 adds the "close after N s full" if the test asks |
| 19 | New frames | `hexCaptured` (from HexCaptured) and `alert` kind SANCTIONED (from PlayerSanctioned); schemas `PlayHexCaptured`, `PlayAlert` | Plan Week 3 "alerts to players on sanction", done early |
| 20 | Membership | `PlayerJoined` and `PlayerSanctioned` win over the ledger lookup; a sanction version never goes down | Plan: the engine already reads them |
| 21 | OIDC | RS256, issuer + JWKS URI separate (compose: issuer `localhost:8180`, keys from `keycloak:8080`), `sub` and `exp` required, no audience, as the ledger; token in header or `access_token` query | §3.14, `contracts/keycloak-roles.md` |
| 22 | Detector shape | Processor API + key-value store instead of windowed DSL: one sliding 30-min window per player made of one-minute buckets, plus the last fix (the spike showed tumbling windows miss border jumps) | §1.1, H12 |
| 23 | Rules | Accuracy gate 40 m; TELEPORT ≥ 1 km in ≤ 30 s; SPEED > 20 km/h for ≥ 60 s; MOCK_FLAG ≥ 3; ACCURACY ≥ 3 bad fixes ≥ 100 m off; STEPS < 25 % of 5-min distance at 0.75 m/step; gaps > 60 s and steps > 250 km/h move nothing | §3.6, §3.10; the 20 km/h is the engine's capture lock |
| 24 | Score | 1 − Π(1 − w), w = TELEPORT .8, MOCK_FLAG .7, SPEED .6, STEPS .4, ACCURACY .3, plus .5 for a reported speed ≥ 15 km/h below the measured one; cap 0.99 | Rules-only until the Week 4 classifier; teleport+mock 0.94 (< 0.95, so Alex's validator needs the 2 hits) |
| 25 | Cases | `case_<yyyymmdd>_<playerId>`, per UTC day; a record only on a new rule; `aggregateVersion` = max(previous + 1, position epoch ms); evidence `pos_<playerId>_<deviceSeq>` ≤ 200 | W4: higher version replaces the case |
| 26 | Zones | `old_town` 1 km circle, `tram_corridor` 50 m around the OSM tram lines (copied from `bots/`); taken at the last good fix; corridor first for SPEED/STEPS cases | Alex's `zone` draft; the bots' areas |
| 27 | Detector offsets | earliest on a new deployment (6 h of pings) | Catches the evening's cheaters after a redeploy |
| 28 | `steps` | Per position (since the previous one) | The design's sample `steps: 6` |

## Changes outside `gateway/`, `fairplay/`, `abud/`
| File | Change |
|---|---|
| `IMPLEMENTATION_PLAN.md`, `plan/W2-edge-fairplay.md` | W2 owner = Abud; the W2 plan's H4 note answered from the design (§3.6) |
| `docker-compose.yml` | service `presence-gateway` (profile `w2`) |
| `contracts/` | new `asyncapi/play.yaml`; `PlayWelcome` and `PlayerPosition` schemas extended (optional fields only); notes in `play-draft.md`, `topics.md`, `README.md`. All DRAFT |
| `docker-compose.yml` (Week 2) | service `fairplay-detector` + volume `fairplay-state`; gateway: `GATEWAY_STUB_ECHO` default false, `AUTH`, `OIDC_ISSUER`, `OIDC_JWK_SET_URI` |
| `infra/redpanda/init-topics.sh` (Week 2) | `presence.pings.v1.cc-fairplay.dlt`, `hex.progress.v1.cc-gateway-fanout.dlt`, `game.events.v1.cc-gateway-notify.dlt` |
| `contracts/` (Week 2) | new `schemas/PlayHexCaptured.schema.json`, `schemas/PlayAlert.schema.json`; `asyncapi/play.yaml` 0.2.0-draft; Week 2 notes in `play-draft.md`, `topics.md`, `README.md` (open points) |
| `plan/W2-edge-fairplay.md` (Week 2) | status note under the H4 note |

## Hand-offs
| Name | Where | Used by |
|---|---|---|
| Real `/play` on 8082 | `docker compose --profile w2` | W5 app, W3 bots (`--sink ws --ws-url ws://presence-gateway:8082/play`) |
| Real `presence.pings.v1` with `team`, `sessionId`, `distanceM` | gateway | W3 engine, W4 `cc-query-live` |
| Gateway dead letters in arena-query's DLQ view | `presence.pings.dlt` | W4 |
| `/play` AsyncAPI draft | `contracts/asyncapi/play.yaml` | W4 (review), W5 |
| Live hex updates on `/play` (`hexProgress`, `hexCaptured`, `alert`) | gateway, Week 2 | W5 app, W3 bots |
| Real `SuspicionRaised` on `fairplay.signals.v1` (with `zone`, `features`, `aggregateVersion`) | `fairplay-detector`, profile `w2` | W4 `cc-query-cases`, W5 agent |
| `AUTH=oidc` on `/play` | gateway | W5 app (send the token in the handshake), W1 (realm) |
| Player features | `GET :8084/v1/players/{id}/features` | W4 `get_player_features`, W5 |

## Messages to send (Abud)
| To | Message |
|---|---|
| Team | Hysteresis: the design's "15 m inside the new cell or 2 consecutive positions" fails its own H4 test, so the gateway needs 2 positions in a row at least 15 m inside (decision 6). For the outdoor test in Week 2: you change hex about 15 m past the border, after 2 fixes (about 4 s) |
| Alex (W5) | 1. The real gateway is on 8082, same frames as your mock. 2. `welcome` now has `lastDeviceSeq`: the app's `deviceSeq` restarts at 1 per screen life, so after a reconnect its positions are dropped until they pass it. Continue from `welcome.lastDeviceSeq + 1` (or keep the counter rising). 3. A first frame other than `hello` closes the socket with 1008; a second socket for the same player closes the first with 4000. 4. Outdoor GPS test for hysteresis tuning in Week 2 |
| Fabi (W3) | 1. `bots/mvnw` and `engine/mvnw` are committed as 100644 and their Dockerfiles run `./mvnw`, so the images fail with exit 126 outside Windows. Use `RUN sh ./mvnw` (as `query/`) or `git update-index --chmod=+x`. I did not change your files. 2. The bots work against the real gateway: 50 bots → 1 capture through `/play`. 3. Pings now carry `team` from the ledger until `PlayerJoined` lands |
| Ionut (W1) | 1. The gateway calls `GET /v1/players/me` with `Bearer dev-<playerId>` for the team; please keep that working until `PlayerJoined` and Keycloak. 2. Compose has a new `presence-gateway` service (profile `w2`) that waits for `game-ledger` |
| Capa (W4) | `presence.pings.v1` from the gateway has `sessionId`, `speedKmh`, `accuracyM`, `distanceM`, no `jump`; dead letters on `presence.pings.dlt` with the DLT headers. AsyncAPI for `/play` is in `contracts/asyncapi/play.yaml` for review |
| Fabi (W3), Week 2 | 1. `steps` in your pings is the running total (`walkedM / 0.75`); the design's sample (`steps: 6`) and the detector read it as steps **since the previous position**. A total makes STEPS blind (honest and cheaters alike look like walkers); please send the difference. 2. The night run is clean: all 7 teleporters caught, no case for MIXED, DOMINANCE or honest walkers; tram riders and old-town walkers get the expected cases with `zone` |
| Alex (W5), Week 2 | 1. Real `SuspicionRaised` on `fairplay.signals.v1` now (profile `w2`): teleporters are exactly `[MOCK_FLAG, TELEPORT]` at 0.94, so your sanction rule hits. 2. Tram riders are `[SPEED, STEPS]` in `tram_corridor`, old-town multipath `[ACCURACY]` in `old_town`: please treat `SPEED`+`STEPS` like `SPEED` (WARN outside a zone, dismissable inside one). 3. `/play` has two new frames, `hexCaptured` and `alert` (SANCTIONED), and `hexProgress` comes from the real engine (stub off); unknown types should be ignored. 4. `AUTH=oidc`: send the Keycloak token in the handshake (`Authorization` or `?access_token=`) |
| Capa (W4), Week 2 | 1. `SuspicionRaised` fields: `fairplay/README.md`; `caseId` per player per UTC day, keep the highest `aggregateVersion`; `features` object for `get_player_features`. 2. Seed the known false-positive zones with the detector's names: `old_town` → `[ACCURACY]`, `tram_corridor` → `[SPEED, STEPS]`. 3. Two new DLTs for your view: `hex.progress.v1.cc-gateway-fanout.dlt`, `game.events.v1.cc-gateway-notify.dlt`, plus `presence.pings.v1.cc-fairplay.dlt` |
| Ionut (W1), Week 2 | The gateway reads `PlayerJoined` and `PlayerSanctioned` (team and sanction version, `alert` to the player); under `AUTH=oidc` it calls `/v1/players/me` with the player's own token |

## Open
- Hysteresis reading (decision 6): confirm with the team; tune on the outdoor test (risk 6).
- Outdoor GPS test with W5 (Week 2 shared duty): not done yet, needs a phone outdoors.
- `AUTH=oidc` against the compose Keycloak: tested with an in-test RSA key only.
- Bots send cumulative `steps` (message to Fabi); STEPS only works for them on SPEED_SPOOF (0 steps).
- Two old-town multipath bots were outside the 1 km `old_town` circle: W4's zone data may need a polygon.

## Resume here
- This Mac has JDK 17 and no Maven or `docker compose` plugin; Docker runs on colima. Build in a container from the repo root:
  `docker run --rm --network host -v "$PWD:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=localhost -w /src/gateway eclipse-temurin:25-jdk sh ./mvnw -B clean verify` (`-w /src/fairplay` for the spike).
  Compose through the CLI image: `docker run --rm -i -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:$PWD" -w "$PWD" docker:29-cli docker compose ...`.
- CI needs no change: the build job runs `./mvnw -B verify` in every folder with a `pom.xml`.
- Week 2 is done (above), except the outdoor GPS test with W5.
- End-to-end check: `cp .env.example .env`, `up -d --build --wait` with `--profile w2 --profile w3`, then `--profile bots run --rm bot-swarm --bots 100 --sink ws --ws-url ws://presence-gateway:8082/play --scenario night --duration-s 180`, read `fairplay.signals.v1` with `rpk topic consume` and compare with `bots/labels/labels.csv`; `down -v` and `rm .env` after.
- Week 3: admission control (200 connects/s), reconnect storm (H7), H8 done for slow clients (add the reconnect part), clock skew (H13), poison message backoff (H14), structured logs with `traceparent`, AsyncAPI finished.
