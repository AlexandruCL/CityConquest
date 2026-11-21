# Glossary: Fabi (W3, Engine + Bots)

Fabi claimed W3 on Saturday 21 November 2026, the day after the Week 1 block (Monday 16 to Friday 20 November). The Week 1 work below was done that Saturday on branch `w3/week-1`. It is not committed yet.

The design (`C-CityConquest-design.pdf`, gitignored) is on Fabi's desktop: `C:\Users\fabia\Desktop\C-CityConquest-design.pdf`. Read it with `pdftotext -layout`. Fabi asked for every decision to follow the design and for the rest to be decided without asking. §n refers to the design.

## Done
| ID | What | Verify summary |
|---|---|---|
| WK1-claim | W3 owner set to Fabi in `IMPLEMENTATION_PLAN.md` (status line and table) and `plan/W3-engine-bots.md` | — |
| WK1-spike | Pekko Typed spike: Pekko 1.7.1 on JDK 25 with ActorTestKit and manual time (§3.15); a custom mailbox works for typed actors through `MailboxSelector.fromConfig` | `HexActorTest` 7/7 |
| WK1-hex | `HexActor` and the pure `HexState`: presence map, 1 s tick, tug-of-war v1, the H1 tie-break (higher progress, then earlier arrival), speed lock, masked hexes | `HexStateTest` 17/17, `HexActorTest` 7/7 |
| WK1-mailbox | `LatestPositionMailbox`: newest queued position per player (§3.2), capacity 4096 players per hex, ticks and owner records never dropped | `LatestPositionMailboxTest` 4/4 |
| WK1-kafka | Pekko Connectors Kafka: `presence.pings.v1` (`cc-zone-engine`), `hex.owners.v1` and `game.events.v1` (`cc-zone-engine-bootstrap`); emits `hex.progress.v1` and `CaptureCompleted` keyed by region; `deviceSeq` replay guard; unparseable records to `<topic>.cc-zone-engine.dlt` | `JsonTest` 17/17, `EngineIT` 2/2 |
| WK1-http | `GET /health`, `GET /v1/stats` (active hexes, tick p99), `GET /v1/hexes/{h3}/live` on 8083 (§3.8) | `EngineIT` |
| WK1-bots | `bot-swarm` v0: a virtual thread per bot; joins the team through `POST /v1/players`; `/play` WebSocket client and a direct `presence.pings.v1` sink; `hex` scenario (Piața Victoriei) and `walk` scenario (40 OSM streets) | `bots` clean verify: 12 unit tests + `KafkaSinkIT` 1/1 |
| WK1-done | Done-when: *50 bots in one hex produce one capture command* | `EngineIT.fiftyBotsInOneHexProduceOneCaptureCommand`, through `PlayerJoined` with team-less positions. On compose: 50 bots joined BLUE in the ledger, 605 positions, 1 `CaptureCompleted`, then `HexCaptured`, then owner v1, then the rope reset; `tickP99Ms` 12 over 26 ticks |
| WK1-e2e | The chain through W4: two captures show in `arena-query` `GET /v1/hexes`; nothing in any `*.cc-query.dlt` | compose profiles `w3` + `w4`, project `cc-w3check`, removed afterwards |
| WK1-ws | Bots against W5's mock gateway (in a `node:24-alpine` container) | 20 walking bots: 144 positions, 288 `hexProgress` frames back, 14 cells, 0 failures |
| WK1-contracts | Drafts: `HexProgress`, `PlayerPosition` (the §3.5 sample), fixtures for `presence.pings.v1` and `hex.progress.v1`, `openapi/engine.yaml`, topic notes | `FramesTest` checks frames against the schemas' `required` |

## Decisions
From the design where it says; otherwise decided here (Fabi: "I don't care much, just do as much as you can").

| # | Topic | Value | Source |
|---|---|---|---|
| 1 | Capture speed | 10 points per player of advantage per tick, at least 10 and at most 25. One player takes a free hex in 10 s, a crowd in 4 s | Not in the design. Matches W5's mock ring speed |
| 2 | Tie-break | Most present players lead; on a tie, higher progress, then earlier arrival (the team whose first present player came first). Only the leader moves, so two teams never complete in one tick | §3.6 H1: "deterministic tie-break (higher progress, then earlier arrival)" |
| 3 | Rope | The leader pulls other teams down before its own progress rises; the owner only defends | §3.1 "tug-of-war"; §1 "longer and in greater numbers" |
| 4 | Decay | Empty hex: −2 per tick | Not in the design |
| 5 | Presence | Counts 10 ticks after the last position | §3.12: positions every 2 s |
| 6 | Speed lock | A position above 20 km/h does not count | §1 "No captures while moving faster than 20 km/h"; §3.12 safety screen |
| 7 | Masked hexes | Never count; masking clears the progress | §3.12 "Masked hexes ... never count"; §3.4 the ledger checks `masked=false` |
| 8 | Pending capture | The hex waits for the ledger; after 15 s the same command is sent again | §3.4 "nothing is final until the ledger accepts it" |
| 9 | Contributors | Present players of the capturing team, each with their last known sanction version | §3.4 step 1 |
| 10 | Player team and sanction | From `PlayerJoined` and `PlayerSanctioned` on `game.events.v1`. `PlayerSanctioned` drops the player's presence. Until W1 emits `PlayerJoined`, the ping's interim `team` | §3.5 (engine consumes `game.events.v1`), §3.7 (HexActor fed by pings, owners, events), §3.4 ("the engine drops their presence") |
| 11 | Replayed positions | Drop a `deviceSeq` not newer than the player's last | §3.4, H5 |
| 12 | `PlayerPosition` shape | The §3.5 sample (`type`, `playerId`, `deviceSeq`, `h3`, `lat`, `lon`, `accuracyM`, `speedKmh`, `steps`, `mockFlag`, `deviceTs`, `serverTs`); `team` and `sanctionVersion` optional interim | §3.5 sample |
| 13 | `HexProgress` | `h3`, `region`, `owner`, `ownerVersion`, `progress` and `presence` per team, `contested`, `version` (epoch ms), `occurredAt` | §3.5 (h3, owner, progress per team, contested); §3.12 "with rival counts" |
| 14 | `commandId` | `cap-<h3>-<seenOwnerVersion>-<team>`: a re-send or restart hits the ledger's dedup | §3.4 "captureId / commandId unique in processed_command" |
| 15 | Consumer groups | `cc-zone-engine` for pings (latest offset, auto-commit); `cc-zone-engine-bootstrap` for owners and events (from the start every boot, no commits) | §3.5 "cc-zone-engine (bootstrap)" |
| 16 | HTTP | Port 8083, `GET /health`, `GET /v1/stats`, `GET /v1/hexes/{h3}/live` | §3.8, §3.13 |
| 17 | Compose | `zone-engine` 500 MB, network internal; `bot-swarm` profile `bots`, 700 MB, internal + public; `make up-bots N=500` | §3.13 |
| 18 | Stack | Pekko Typed + Pekko Connectors Kafka (no Spring in the engine; the design lists none for it), Pekko 1.7.1 (2.0's Kafka connector is a milestone), Jackson 3, `com.uber:h3` in the bots, JDK HTTP server | §3.2 |
| 19 | Folders | `engine/` and `bots/` | §3.13 (`./engine`, `./bots`) |
| 20 | Bots | A virtual thread per bot, a position every 2 s, join via the ledger, OSM walking paths, default hot hex Piața Victoriei | §3.2, §3.3, §1.6, §3.6 H6 |
| 21 | Seeded night | W3 builds the bot scenario with the §3.10 patterns (teleport + mock flag, tram riders 25–45 km/h, old-town multipath, dominance) by end of Week 2; W5 runs the agent on it in Week 3 | §3.10, §4.3 (M5: "seeded night"). Resolves the plan's timing conflict |
| 22 | Labels file (Week 2) | CSV `day,player_id,cheating,pattern`, one row per bot and UTC day. W3 loads it into `arena_read.detector_label` with `make load-labels` | §3.15; W4's table in `IMPLEMENTATION_PLAN.md` section 8 |
| 23 | H6 | Hot hex: 400 bots in Piața Victoriei, tick p99 < 20 ms (Week 3) | §3.6 |

## Changes outside `engine/`, `bots/`, `fabi/`
| File | Change |
|---|---|
| `IMPLEMENTATION_PLAN.md`, `plan/W3-engine-bots.md` | W3 owner = Fabi; the two open notes of the W3 plan (H6, seeded night) answered from the design |
| `docker-compose.yml` | services `zone-engine` (profile `w3`, port 8083) and `bot-swarm` (profile `bots`) |
| `Makefile` (W1) | `up-bots N=500` and `down-bots` (§3.13) |
| `infra/redpanda/init-topics.sh` (W1) | `presence.pings.v1.cc-zone-engine.dlt`, `hex.owners.v1.cc-zone-engine.dlt`, `game.events.v1.cc-zone-engine.dlt` (3 partitions, 14 days) |
| `contracts/` | new `schemas/HexProgress.schema.json`, `schemas/PlayerPosition.schema.json`, `openapi/engine.yaml`, `fixtures/presence.pings.v1/` (2), `fixtures/hex.progress.v1/` (1); notes in `README.md` and `topics.md`. All DRAFT |

## Hand-offs
| Name | Where | Used by |
|---|---|---|
| Real `CaptureCompleted` on `game.commands.v1`, key = region | `zone-engine`, profile `w3` | W1 |
| `hex.progress.v1`, checked against arena-query | `contracts/schemas/HexProgress.schema.json` | W4, W2 (maps 1:1 to the `/play` `hexProgress` frame) |
| `GET /v1/hexes/{h3}/live`, `GET /v1/stats` | `127.0.0.1:8083` | W4 (OpenAPI review), anyone debugging |
| Bots for the gateway: `--sink ws --ws-url ws://<gateway>/play` | `bots/` | W2, W5 |
| Bots straight to Kafka: `make up-bots N=500` | `Makefile` | W2 detector, W4 |
| Engine dead letters show in arena-query's DLQ view | `<topic>.cc-zone-engine.dlt` | W4 |

## Messages to send (Fabi)
| To | Message |
|---|---|
| Ionut (W1) | 1. zone-engine sends real `CaptureCompleted`; `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`. 2. Please emit `PlayerJoined` (`playerId` or `aggregateId`, `teamId`) from `POST /v1/players` and `PlayerSanctioned` (`playerId`, `sanctionVersion`) on `game.events.v1`: the engine already reads both (§3.7). 3. I added three engine DLT topics to `init-topics.sh` and `up-bots`/`down-bots` to the Makefile. 4. The fixtures' region `861ec2a17ffffff` is not the res-6 parent of `891ec2a1d23ffff` (it is `861ec2a1fffffff`); the design's own sample has the same slip |
| W2 | `PlayerPosition` draft follows the design sample; the engine needs `playerId`, `h3`, `deviceSeq`, `speedKmh`. `team`/`sanctionVersion` are not needed once W1 emits `PlayerJoined`. Bots can drive your gateway with `--sink ws` |
| Capa (W4) | `hex.progress.v1` schema is in `contracts/schemas/HexProgress.schema.json`; your asyncapi `Progress` can point at it. Labels file format (decision 22), and W3 loads it |
| Alex (W5) | 1. The engine is on 8083 (§3.8), the port your notes use for Metro: move Metro (for example `--port 8086`). 2. The engine drops a `deviceSeq` not newer than the last one (§3.4): keep the app's `deviceSeq` rising across app restarts, not back to 1. 3. Seeded night: W3 delivers the bot scenario by end of Week 2, you run the agent in Week 3 (decision 21) |

## Open
- Commit and PR: the work is on local branch `w3/week-1`, nothing committed or pushed.

## Resume here
- This machine has no JDK and no Maven; Docker Desktop is installed (start it first). Build and test in a container, from the repo root in Git Bash:
  `MSYS_NO_PATHCONV=1 docker run --rm -v "$PWD:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /src/engine eclipse-temurin:25-jdk sh ./mvnw -B clean verify`
  (`-w /src/bots` for the bots). Use `clean`: the editor's Java extension writes into `target/`. The `cc-m2` volume caches Maven downloads. `make` is not installed either; the Makefile targets are plain `docker compose` lines.
- CI needs no change: the build job runs `./mvnw -B verify` in every folder with a `pom.xml`.
- Week 2: passivation after 5 idle minutes, positions wait for the bootstrap, `CaptureRejected` re-sync and `CaptureReverted` reset (§3.4 steps 3 and 4), 500 bots with 5% labelled cheaters and the labels file, the seeded-night scenario, chaos mode v1.
