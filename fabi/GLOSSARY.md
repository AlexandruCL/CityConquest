# Glossary: Fabi (W3, Engine + Bots)

Fabi claimed W3 on Saturday 21 November 2026, the day after the Week 1 block (Monday 16 to Friday 20 November). The Week 1 work below was done that Saturday and merged into `main` as PR #18 (branch `w3/engine`). Week 2 was done on Tuesday 1 December 2026 on branch `w3/week-2`, from `main` at `0a7885d` (W1 and W5 Week 2 merged); rows marked W2 D1.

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
| WK2-bootstrap | W2 D1. Re-sync from `hex.owners.v1` on start: `StateReader` reads owners and events from the start, positions start only when its position reached the end offsets of start (decision 24); `/health` UP from then; `bootstrapMs` in `/v1/stats` | `KafkaIngestTest` 2/2; `RestartIT.positionsWaitUntilTheOwnersAreReadSoTheFirstCaptureCarriesTheLedgersVersion` (owner RED v5 written before start → first command `cap-<h3>-5-BLUE` from RED). Mutation check: pings started before the read → `KafkaIngestTest` fails |
| WK2-rejected | W2 D1. `CaptureRejected`: the pending capture is dropped, progress cleared, the hex waits for the owner record of the ledger's version (decision 26) | `HexStateTest` +3, `HexActorTest.aRejectedCaptureMakesTheHexWaitForTheLedgersOwner`, `RestartIT.aStaleCaptureIsRejectedAndTheHexWaitsForTheOwnerRecordBeforeCapturingAgain` (nothing for 6 s, then `cap-<h3>-3-BLUE` from GREEN) |
| WK2-reverted | W2 D1. `CaptureReverted`: the hex's progress is cleared (decision 27; W1 builds the message in Week 3) | `HexStateTest.aRevertClearsTheProgressAndLeavesAPendingCaptureToTheLedger`, `HexActorTest.aRevertedCaptureResetsTheProgress...`, `JsonTest.readsRejectedAndRevertedCaptures` |
| WK2-passivate | W2 D1. Passivation after 5 idle minutes with the Idle/Passivate handshake; messages for a stopping hex wait in the manager; every hex watched (decision 28) | `HexActorTest` 13/13 (4 new on passivation). Mutation check: buffering off → `aPositionSentWhileItsHexPassivatesIsNeverLost` fails (40 rounds racing a position with the passivation) |
| WK2-restart | W2 D1. Done-when *engine restarts without double capture* | `RestartIT.aRestartedEngineCapturesNoHexTwice`: after a restart no command for the hex the ledger accepted (10 s, bots still in it), the unanswered one is re-sent only as `cap-<h3>-0-GREEN`. Engine `clean verify`: `Tests run: 62` unit + `5` IT, 0 failures |
| WK2-cheaters | W2 D1. 5% labelled cheaters: `TELEPORT_MOCK`, `SPEED_SPOOF`, `MOCK_FLAG` in turn, every 20th bot (decisions 29–31) | `RosterTest` (500 walkers → 25 cheaters, 9/8/8), `BehaviourTest` (jumps 3–8 km with mock flag, 20 seeds; spoofer at 30 km/h reports 3.5–5.5 and no steps) |
| WK2-labels | W2 D1. Labels file `day,player_id,cheating,pattern`, written at start and at each new UTC day; `make load-labels` → `arena_read.detector_label` (decision 32) | `RosterTest.theLabelsHaveOneRowPerBotAndDay`, `WebSocketSinkTest` (file written by a run) |
| WK2-night | W2 D1. Seeded night `--scenario night` with the §3.10 counts: 7 teleporters, 23 tram riders, 18 old-town multipath, 13 mixed, 8 dorm hexes × 3 BLUE (decisions 33–35) | `RosterTest.theNightHasTheCountsOfTheDesignsSampleRun`, `BehaviourTest` (tram 25–45 km/h, multipath 150–300 m at 45–80 m, 8 dorm cells within 1.5 km of the complex), `WebSocketSinkTest.theSeededNightRunsEveryKindOfBot` (90 bots, 0 failures) |
| WK2-chaos | W2 D1. Chaos mode v1: `--chaos-dup-pct`, `--chaos-replay-s`, `--chaos-replay-every-s`; on `/play` a replay reconnects first (decision 36) | `WebSocketSinkTest.chaosModeSendsDuplicatesAndReplaysTheLastSecondsAfterAReconnect`. Bots `clean verify`: `Tests run: 27` unit + `1` IT, 0 failures |
| WK2-500 | W2 D1. Done-when on compose (project `cc-w3wk2`, profiles `w3` + `w4`, removed afterwards with `down -v`): *500 bots run for 10 min; cheat labels are written; engine restarts without double capture* | `bot-swarm --bots 500 --sink kafka --scenario walk --team all --duration-s 600` through the real ledger: `joined` 500, `positionsSent` 148,219, `sendFailures` 0, `cheaters` 25. `zone-engine` restarted at minutes 3 and 6: start-up read 160 and 167 ms (116 and 197 owners), `/health` UP within 3 s. gamedb: 287 captures of 52 hexes, owner versions up to 21; `(h3, version)` twice: 0 rows; `HexCaptured` per `(aggregate_id, aggregate_version)` twice: 0 rows; no `CaptureRejected`. Tick p99 0.32–0.42 ms. Labels: 500 rows, 25 `true`; `make load-labels` → `COPY 500`, `INSERT 0 500`, a second load keeps 500 rows. After the run 7 idle hexes passivated |
| WK2-night-compose | W2 D1. The night on compose: 120 bots, 90 s | 120 joined, 0 failures, 7 cheaters, labels 120 rows with every pattern; all 8 dorm hexes BLUE in gamedb (7 captured by the dorm bots, the eighth already BLUE and held); tram riders stopped by the speed lock (`pingsTooFast` 1,015); still 0 double captures |
| WK2-chaos-compose | W2 D1. Chaos v1 against the real engine: 50 bots, 75 s, `--chaos-dup-pct 10 --chaos-replay-s 30 --chaos-replay-every-s 30` | 179 duplicates + 1,035 replays sent = 1,214 more `pingsStale` in the engine; 0 dead-lettered |
| WK2-docker | W2 D1. Dockerfiles run `sh ./mvnw`; `mvnw` committed as 100755; engine `EXPOSE 8083` (was 8084) (decision 37) | All six images of profiles `w3`, `w4`, `bots` built with `docker build` |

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
| 24 | Start-up read (W2 D1) | Positions are read only once the read of `hex.owners.v1` and `game.events.v1` reached, on every partition, the end offset of start; at most 60 s (`ENGINE_BOOTSTRAP_TIMEOUT`), then positions start anyway and `CaptureRejected` puts a stale hex right. `/health` is `UP` only from then | Plan: "engine re-sync from `hex.owners.v1` on start"; §3.5 "cc-zone-engine (bootstrap)". The timeout is not in the design |
| 25 | State reader (W2 D1) | One plain Kafka consumer on its own thread (assign, seek to the start, no commits; the group name `cc-zone-engine-bootstrap` stays for naming), not Pekko Connectors: the end is detected by the consumer's position, which compaction gaps and transaction markers cannot fool. Positions stay on Pekko Connectors | Not in the design; §3.2 names Pekko Connectors for the engine, which the hot path keeps |
| 26 | `CaptureRejected` (W2 D1) | Counts only for the hex's pending capture (same `captureId`): drop it, clear the progress, nothing moves until an owner record of at least `currentOwnerVersion` arrives. No re-send: the ledger already has the `commandId`. The hex is not passivated meanwhile | §3.4 step 3: "the engine re-syncs that hex from hex.owners.v1". `ResyncHex` (W1, Week 3) is not needed for it |
| 27 | `CaptureReverted` (W2 D1) | Clears the hex's progress; a pending capture stays pending (the ledger answers it). Reads the hex from `h3`, else `aggregateId` | §3.4 step 4: "the engine resets the hex's progress". W1 has no schema yet (Week 3) |
| 28 | Passivation (W2 D1) | After 5 minutes (`ENGINE_PASSIVATE_AFTER`) with nobody present, no progress, nothing pending or re-syncing: the hex sends `Idle`, the manager answers `Passivate` (after every position routed before), the hex stops if still idle, else answers `StillActive`. Messages for a stopping hex wait in the manager and go to a new actor (new name per incarnation). Every hex is watched | §3.2: "idle hexes passivated after 5 min"; the protocol is not in the design |
| 29 | Who cheats (W2 D1) | Bot `i` when `floor(i·p/100) > floor((i−1)·p/100)`, `--cheaters-pct p`, default 5 for `walk` and 0 for `hex` (the hot-hex scenario stays an honest crowd); kinds in turn `TELEPORT_MOCK`, `SPEED_SPOOF`, `MOCK_FLAG` | §3.2 "5% labelled cheaters (teleport, spoofed speed, mock flag)"; plan: the cheaters are among the 500 walkers. Selection not in the design |
| 30 | Cheat timing (W2 D1) | Teleporter: walks 1.5–4 min (first time 30 s–2.5 min), mock on, jumps 3–8 km within Timișoara and the villages around it (45.68–45.83 N, 21.12–21.34 E), stays 40–90 s at 3–5 m accuracy and speed 0, jumps back, mock off. Mock-flag cheater: honest walk with the flag | §3.10 row 1 and sample ("jumps of 3–8 km in under 10 s with mock flag on"); timing not in the design |
| 31 | Spoofed speed (W2 D1) | Moves at 25–40 km/h, reports 3.5–5.5 km/h, pedometer still. A spoofer reporting its real speed would be stopped by the speed lock and never capture | §3.10 "Impossible walking speed while capturing"; §3.11 steps vs GPS distance |
| 32 | Labels file (W2 D1) | Decision 22, with `pattern` = the bot's kind (`NONE` for plain walkers). Written at start and rewritten whole at each new UTC day; in compose `bots/labels/labels.csv` (gitignored). `make load-labels` upserts `day, player_id, cheating`; it needs arena-query's table and does not create it (Flyway owns that schema) | §3.15; W4's `arena_read.detector_label` |
| 33 | Seeded night (W2 D1) | Counts of the §3.10 sample: bots 1–7 teleport + mock, 8–30 tram riders, 31–48 old-town multipath, 49–61 mixed, 62–85 dorm hexes, the rest walk; at least 85 bots; IDs `night_…`. Only the teleporters cheat: the mixed ("unclear") bots are labelled honest | §3.10 sample run; the truth behind "unclear" is not in the design |
| 34 | Dorm hexes (W2 D1) | The res-9 cell with the most dormitories (OSM `building=dormitory`, the UPT/UVT complex) and the 7 dormitory cells nearest to it; 3 BLUE bots hover in each | §3.10 "8 hexes near the student dorms held by Blue" |
| 35 | Tram corridors (W2 D1) | OSM `railway=tram` ways joined where exactly two meet, one track per double line, at least 900 m: 16 corridors. Riders: 25–45 km/h, honest phone, no steps | §3.10 transit row; §1.6 OSM. Overpass, data of 2026-12-01 |
| 36 | Chaos v1 (W2 D1) | `--chaos-dup-pct` (same `deviceSeq` again), `--chaos-replay-s` and `--chaos-replay-every-s` (last S seconds again, oldest first; on `/play` after a new socket and `hello`). Off by default. v2 (10%, a poison message a minute) is Week 3 | Plan Week 2 "duplicate and replay positions"; §3.6 H5 "replays the last 60 s of positions on reconnect" |
| 37 | Wrapper and port (W2 D1) | Dockerfiles run `sh ./mvnw`, `mvnw` is 100755 in git, the engine image exposes 8083 | Abud's Week 1 message (exit 126 outside Windows); §3.8 |

## Changes outside `engine/`, `bots/`, `fabi/`
| File | Change |
|---|---|
| `IMPLEMENTATION_PLAN.md`, `plan/W3-engine-bots.md` | W3 owner = Fabi; the two open notes of the W3 plan (H6, seeded night) answered from the design |
| `docker-compose.yml` | services `zone-engine` (profile `w3`, port 8083) and `bot-swarm` (profile `bots`) |
| `Makefile` (W1) | `up-bots N=500` and `down-bots` (§3.13) |
| `infra/redpanda/init-topics.sh` (W1) | `presence.pings.v1.cc-zone-engine.dlt`, `hex.owners.v1.cc-zone-engine.dlt`, `game.events.v1.cc-zone-engine.dlt` (3 partitions, 14 days) |
| `contracts/` | new `schemas/HexProgress.schema.json`, `schemas/PlayerPosition.schema.json`, `openapi/engine.yaml`, `fixtures/presence.pings.v1/` (2), `fixtures/hex.progress.v1/` (1); notes in `README.md` and `topics.md`. All DRAFT |
| `contracts/topics.md`, `contracts/README.md` (W2 D1) | The W3 paragraph: the start-up read, `CaptureRejected` and `CaptureReverted` as the engine reads them; "Open for the workshop" gains `CaptureReverted` (W1, Week 3) |
| `contracts/openapi/engine.yaml` (W2 D1) | 0.3.0: `/health` means the start-up read is done; `/v1/stats` gains `bootstrapMs`, `hexesPassivated`, `hexesStoppedUnexpectedly`, `capturesResynced`, `progressResets` |
| `docker-compose.yml` (W2 D1) | `bot-swarm`: `BOTS_LABELS_FILE=/labels/labels.csv` and the volume `./bots/labels:/labels` |
| `Makefile` (W1) (W2 D1) | `load-labels` (`LABELS=` for another file); the `up-bots` comment names the night and the labels |
| `plan/W3-engine-bots.md` (W2 D1) | The seeded-night note says it was delivered |
| `plan/W1-ledger.md`, `plan/W2-edge-fairplay.md`, `plan/W4-readside-console.md`, `plan/W5-mobile-agent.md` (W2 D1) | A "From W3 (Week 2)" note after each lane's dependencies: the Week 2 messages below, where each teammate's own session reads them |
| `IMPLEMENTATION_PLAN.md` (W2 D1) | W4's rows for the labels and the seeded night say what W3 delivered |
| `contracts/README.md` (W2 D1) | "Open for the workshop" gains the unmask and `commandId` point (message 4 to Ionut) |
| `README.md` (W4) (W2 D1) | The zone engine and the bot label import are no longer listed as upstream work |
| Ionut's change to `engine/.../JsonTest.java` (W2 D1) | Reviewed: right. `readsTheLedgerEventFixtures` now also expects `CaptureRejected` from `861ec2a17ffffff__capture-rejected.json` |

## Hand-offs
| Name | Where | Used by |
|---|---|---|
| Real `CaptureCompleted` on `game.commands.v1`, key = region | `zone-engine`, profile `w3` | W1 |
| `hex.progress.v1`, checked against arena-query | `contracts/schemas/HexProgress.schema.json` | W4, W2 (maps 1:1 to the `/play` `hexProgress` frame) |
| `GET /v1/hexes/{h3}/live`, `GET /v1/stats` | `127.0.0.1:8083` | W4 (OpenAPI review), anyone debugging |
| Bots for the gateway: `--sink ws --ws-url ws://<gateway>/play` | `bots/` | W2, W5 |
| Bots straight to Kafka: `make up-bots N=500` | `Makefile` | W2 detector, W4 |
| Engine dead letters show in arena-query's DLQ view | `<topic>.cc-zone-engine.dlt` | W4 |
| Engine reads `CaptureRejected` and `CaptureReverted` (W2 D1) | `game.events.v1`; fields in `contracts/topics.md` | W1 |
| Labelled cheater bots, 5% of `walk` (W2 D1) | `bot-swarm --scenario walk`, `make up-bots N=500` | W2 detector, W4 |
| Ground-truth labels file and `make load-labels` (W2 D1) | `bots/labels/labels.csv`, `arena_read.detector_label` | W4 `detector_quality`, W2 (precision and recall, the notebook's training labels) |
| Seeded night (W2 D1) | `bot-swarm --scenario night`, `make up-bots N=1800 BOTS_SCENARIO=night` | W5 agent (Week 3), W4 |
| Chaos mode v1 (W2 D1) | `--chaos-dup-pct`, `--chaos-replay-s`, `--chaos-replay-every-s` | W2 (gateway resume), anyone testing H5 |

## Messages to send (Fabi), Week 2
| To | Message |
|---|---|
| Ionut (W1) | 1. Your `JsonTest` change was right, thanks; it now also expects `CaptureRejected` from your fixture. 2. The engine handles `CaptureRejected`: it drops that pending capture and waits for the owner record of `currentOwnerVersion`, never re-sending the same `commandId`. 3. For `CaptureReverted` (your Week 3) the engine needs only `h3` (or `aggregateId`) and clears the hex's progress; please publish the restored owner on `hex.owners.v1` with a new `owner_version`, which the engine follows. 4. If unmasking a hex keeps its `owner_version`, a team's capture of it repeats an earlier `commandId` (`cap-<h3>-<version>-<team>`) that `processed_command` already holds: please bump the version on unmask, or tell me and I add something to the id. 5. `make load-labels` added to the Makefile |
| Abud (W2) | 1. Fixed your Week 1 point: both Dockerfiles run `sh ./mvnw` and `mvnw` is 100755. 2. Labelled cheaters (5% of `walk`: teleport + mock flag, spoofed speed with no steps, mock flag) and the labels file are ready for the detector and the notebook; the night adds tram riders and old-town multipath as false positives. 3. Chaos v1 replays reconnect with `hello` `lastDeviceSeq` 0, so your resume decides what to drop |
| Capa (W4) | 1. `make load-labels` loads `bots/labels/labels.csv` into `arena_read.detector_label` (upsert of `day`, `player_id`, `cheating`); arena-query must have started once, the script does not create your table. 2. Your root README still lists "bot label import pipeline" as upstream work. 3. `engine.yaml` 0.3.0 for your OpenAPI review |
| Alex (W5) | The seeded night is ready: `make up-bots N=1800 BOTS_SCENARIO=night` (at least 85), IDs `night_…`, counts of §3.10, labels in `bots/labels/labels.csv`. The dominance row needs 7 days in the design; a run covers its own length |

## Messages from Week 1
Answered since: Ionut's point 2 (`PlayerJoined` and `PlayerSanctioned` on `main` since PR #22).

| To | Message |
|---|---|
| Ionut (W1) | 1. zone-engine sends real `CaptureCompleted`; `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`. 2. Please emit `PlayerJoined` (`playerId` or `aggregateId`, `teamId`) from `POST /v1/players` and `PlayerSanctioned` (`playerId`, `sanctionVersion`) on `game.events.v1`: the engine already reads both (§3.7). 3. I added three engine DLT topics to `init-topics.sh` and `up-bots`/`down-bots` to the Makefile. 4. The fixtures' region `861ec2a17ffffff` is not the res-6 parent of `891ec2a1d23ffff` (it is `861ec2a1fffffff`); the design's own sample has the same slip |
| W2 | `PlayerPosition` draft follows the design sample; the engine needs `playerId`, `h3`, `deviceSeq`, `speedKmh`. `team`/`sanctionVersion` are not needed once W1 emits `PlayerJoined`. Bots can drive your gateway with `--sink ws` |
| Capa (W4) | `hex.progress.v1` schema is in `contracts/schemas/HexProgress.schema.json`; your asyncapi `Progress` can point at it. Labels file format (decision 22), and W3 loads it |
| Alex (W5) | 1. The engine is on 8083 (§3.8), the port your notes use for Metro: move Metro (for example `--port 8086`). 2. The engine drops a `deviceSeq` not newer than the last one (§3.4): keep the app's `deviceSeq` rising across app restarts, not back to 1. 3. Seeded night: W3 delivers the bot scenario by end of Week 2, you run the agent in Week 3 (decision 21) |

## Open
- PR for `w3/week-2`: the branch is pushed; Fabi opens and merges the PR (this session never merges into `main`).
- `CaptureReverted` has no W1 schema yet (Week 3); the engine's reading of it (decision 27) is a draft to confirm with Ionut.
- Unmasking a hex without a new `owner_version` would make a later capture repeat an old `commandId` (message 4 to Ionut).
- The design's dominance row needs 7 days of play; a seeded-night run covers only its own length.

## Resume here
- This machine has no JDK and no Maven. Start Docker Desktop first (`C:\Users\fabia\AppData\Local\Programs\DockerDesktop\Docker Desktop.exe`). Build and test in a container, from the repo root in Git Bash:
  `MSYS_NO_PATHCONV=1 docker run --rm -v "$PWD:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /src/engine eclipse-temurin:25-jdk sh ./mvnw -B clean verify`
  (`-w /src/bots` for the bots). Always `clean`: the editor's Java extension writes into `target/`, and the Docker VM's clock differs from Windows, so without `clean` Maven may say "Nothing to compile" and test old classes. The `cc-m2` volume caches Maven downloads. `make` is not installed either; the Makefile targets are plain `docker compose` lines.
- `docker compose up --build` fails on this machine (the bake builder asks for `--allow=fs.read=...Dockerfile`). Build each image with `docker build -t <project>-<service> -f <dockerfile> <context>` (for example `docker build -t cc-w3wk2-zone-engine engine`), then `docker compose ... up -d --no-build --wait`. Checks run under `COMPOSE_PROJECT_NAME=cc-w3wk2`, removed afterwards with `down -v`.
- CI needs no change: the build job runs `sh ./mvnw -B verify` in every folder with a `pom.xml`.
- Week 3: hot-hex test H6 (400 bots, tick p99 < 20 ms), H1 (500 runs, one owner per completion), H5 (replay 60 s on reconnect; chaos v1 already sends it), chaos v2 (10% duplicates, a poison message a minute), 2,000 bots, Gatling for HTTP, jqwik properties, JSON logs with `traceparent`.
