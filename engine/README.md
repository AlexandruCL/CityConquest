# zone-engine (W3)

Turns positions into captures. One Pekko Typed `HexActor` per active resolution-9 hex runs the capture tug-of-war every second (design §3.1, §3.2).

| Direction | Topic | Key | What the engine does with it |
|---|---|---|---|
| in | `presence.pings.v1`, group `cc-zone-engine`, from the latest offset, once the start-up read below is done | playerId | Positions (`contracts/schemas/PlayerPosition.schema.json`). Needs `playerId` and `h3` (res 9). Drops a `deviceSeq` that is not newer than the last (§3.4, H5). A position above 20 km/h does not count (§1). |
| in | `game.events.v1`, group `cc-zone-engine-bootstrap`, from the start on every boot | region / playerId | `PlayerJoined` gives the player's team (§3.7); without one, the ping's interim `team`. `PlayerSanctioned` raises their sanction version and drops their presence (§3.4). Suspended, held and deleted players do not count (Week 4, below). `CaptureRejected` and `CaptureReverted`: see below; with `HexCaptured` they are counted for `/metrics`. |
| in | `hex.owners.v1`, same group | h3 | Owner, version and `masked` per hex. A newer version ends a pending capture and resets the rope. A masked hex never counts (§3.12). |
| out | `hex.progress.v1`, after a tick that changed the hex | region | `contracts/schemas/HexProgress.schema.json`; the phone's capture ring (§3.4: about one update per second). |
| out | `game.commands.v1`, `CaptureCompleted` | region | `contracts/schemas/CaptureCompleted.schema.json` (§3.4 step 1). |
| out | `<topic>.cc-zone-engine.dlt` | original key | Records it cannot parse, with Spring Kafka DLT headers so arena-query's dead-letter view shows them. |

HTTP on 8083 (§3.8, `contracts/openapi/engine.yaml`): `GET /health`, `GET /v1/stats` (active hexes, tick p99 and counters), `GET /v1/hexes/{h3}/live` (presence and progress, and the hex's own tick p99), `GET /metrics` (Prometheus, Week 4).

Logs are JSON, one object a line (logback's `JsonEncoder`, as presence-gateway), with `traceparent` in `mdc` where there is one (design §3.15).

## Start, re-sync and passivation (Week 2)

- **Start-up read.** On every boot one consumer (`StateReader`) reads `hex.owners.v1` and `game.events.v1` from the start, then keeps following them. Positions are read only once its position has reached, on every partition, the end offset the topic had at start (positions, not record offsets, so compaction gaps do not matter). Every hex then starts from the ledger's newest owner record, and every player's team is known. `/health` says `UP` from then on; `bootstrapMs` in `/v1/stats` is how long it took. If the read takes longer than 60 s (`ENGINE_BOOTSTRAP_TIMEOUT`), positions start anyway.
- **`CaptureRejected` (§3.4 step 3).** For the capture the hex is waiting for: the capture is dropped, the progress cleared, and the hex waits until `hex.owners.v1` brings an owner record of at least the ledger's `currentOwnerVersion`. Nothing moves meanwhile. Sending the same command again would not help: the ledger already has that `commandId`. A rejection of any other capture is ignored, so old events read at start do nothing. Counted in `capturesResynced`.
- **`CaptureReverted` (§3.4 step 4).** The hex's progress is cleared; the owner the ledger restores comes on `hex.owners.v1`. Counted in `progressResets`. W1 builds the message in Week 3; the engine needs only `h3` (else `aggregateId`).
- **Restart without double capture.** A restarted engine starts each hex from the ledger's owner, so a hex the ledger gave to a team is not captured again. A capture the old engine sent but the ledger had not answered is sent again with the same `commandId` (`cap-<h3>-<seenOwnerVersion>-<team>`), which the ledger's `processed_command` takes once. A capture made from an old version gets `CaptureRejected` and the hex re-syncs.
- **Passivation (§3.2).** A hex with nobody present, no progress, nothing pending and nothing to re-sync for 5 minutes (`ENGINE_PASSIVATE_AFTER`) tells the manager, which answers `Passivate`. That message comes after every position the manager routed before it, so if a player arrived meanwhile the hex carries on. Otherwise it stops; what arrives for it while it stops waits in the manager and goes to a new actor for the hex, so no position is lost and a hex never has two actors. Counted in `hexesPassivated`. Every hex actor is watched: one that stops for another reason (`hexesStoppedUnexpectedly`) leaves the map and the next position starts a new one.

## Load, hazards and traces (Week 3)

- **Traces (§3.15: "traceparent from the WebSocket frame through the engine and ledger").** The `traceparent` header presence-gateway puts on each ping goes with the position to its hex, which keeps the newest one of each team. A `CaptureCompleted` carries a `traceparent` header that is a new span in the trace of the capturing team's newest ping (a new trace if it had none), and its log line has the same `traceparent`. game-ledger continues that trace on `HexCaptured` or `CaptureRejected`; the engine logs a rejected or reverted capture it reads after start with the ledger's `traceparent`.
- **Hot hex (H6).** Each hex keeps its last 512 tick durations; `/v1/hexes/{h3}/live` gives their p99 as `tickP99Ms` (the design's dashboard number, "tick duration p99 of the hot hex"), `/v1/stats` the p99 over all hexes.
- **Tests.** `H1ContestedCaptureTest` (3 teams × 50 players enter one hex, 500 runs, a model of the ledger's capture rule answering), `H5ReplayTest` (ten minutes of play clean and with duplicates and 60 s replays: every hex's `hex.progress.v1` records and captures are the same), `H6HotHexTest` (2,000 players, 400 in Piața Victoriei, ten times faster than the game: hot hex tick p99 under 20 ms, the 400 other hexes keep their ticks and players) and `TugOfWarPropertyTest` (jqwik, §3.15: random presence sequences against the model ledger; progress stays within 0–100, one owner change per accepted completion, one `commandId` per seen owner version, the same game always gives the same captures).

## Dashboard numbers and barred players (Week 4)

- **`GET /metrics`** (Prometheus text format; profile `obs`, `make up-obs`, design §3.13, §3.15). The headline test's numbers (§3.6):
  - `double_capture_total`;
  - `zone_engine_captures_total{outcome=accepted|rejected|reverted}`;
  - `zone_engine_hot_hex_tick_p99_seconds{h3}` and `zone_engine_hot_hex_present{h3}`: the hex with the most players present now, and the p99 of its last 512 ticks;
  - `zone_engine_ping_lag_seconds`: a histogram of the time from a position's write to `presence.pings.v1` to the engine reading it, the "consumer lag < 3 s at p95" of §3.15;
  - the position counters, active hexes, tick p99 of all hexes, and `jvm_*`.

  `/v1/stats` adds `pingsBarred`, `pingLagP95Ms`, `capturesAccepted`, `capturesRejected`, `capturesReverted` and `doubleCaptures`.
- **Captures counted (`CaptureAudit`).** `HexCaptured`, `CaptureRejected` and `CaptureReverted` from `game.events.v1`, each capture once. A `HexCaptured` that gives its hex an owner version another capture already gave it, or a capture ID the ledger accepted for another version, is a double capture: it is counted in `double_capture_total` and logged as an error. The state reader reads `game.events.v1` from the start on every boot, so the counts cover the topic's 30 days and survive a restart.
- **Barred players (W1's Week 4 ask).** Their positions do not count as presence, so a hex does not look contested by players who cannot capture. The ledger would fence their contributions anyway. Counted in `pingsBarred`:
  - a `SUSPEND_24H` or `SUSPEND_7D` player, until the sanction's `endsAt` (exclusive, as the ledger counts it), even when a ping's interim `sanctionVersion` came first;
  - a held player (`CaptureHoldApplied`, design §3.4: "contributions are ignored for 10 minutes"), until `until` or `CaptureHoldReleased`;
  - a deleted player (`PlayerDeleted`), for good.

  `WARN` and `SHADOW_FLAG` only drop the presence until the player's next position, as before.
- **Load report.** `fabi/load-report.md`: city load, hot hex, reconnect storm and chaos with 2,000 bots on the full stack, with dashboard screenshots.

## Tug-of-war v1 (`HexState`)

Each tick:

1. A player counts for 10 ticks after their last position (positions come every 2 s).
2. Masked hex, or a hex waiting for the ledger's owner after `CaptureRejected`: nothing moves.
3. Empty hex: every team's progress drops by 2.
4. One team leads: the most present players. Tie-break (H1): higher progress, then earlier arrival.
5. The leader moves `min(max(1, advantage) × 10, 25)` points, where advantage is its presence minus the next team's. It first pulls the other teams down; its own progress rises only once theirs is 0. The owner never gains progress, it only defends.
6. A non-owner team reaching 100 sends `CaptureCompleted`. Contributors are its present players, sorted by ID, each with their last known sanction version. The `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`, so a re-send is a ledger duplicate.
7. The hex then waits for the ledger's `hex.owners.v1` record. Without one in 15 ticks, the same command is sent again.

Only one team moves per tick, so two teams never complete together. One player takes a free hex in 10 s, a crowd in 4 s. The design does not set a capture speed; the values are in `src/main/resources/application.conf` (`ENGINE_*` overrides).

The hex mailbox (`LatestPositionMailbox`) keeps only the newest queued position per player (§3.2, H6). Ticks and owner records are never dropped.

## Run

```powershell
docker compose --env-file .env.example --profile w3 up -d --build --wait
curl.exe -s http://127.0.0.1:8083/v1/stats
curl.exe -s http://127.0.0.1:8083/v1/hexes/891e1928ecfffff/live
```

## Verify

Needs JDK 25 and Docker; the integration test starts Redpanda with Testcontainers.

```powershell
cd engine; ./mvnw -B clean verify
```

Without a local JDK, run the build in a container. The Docker socket is for Testcontainers.

```powershell
docker run --rm -v "${PWD}:/src" -v cc-m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock `
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /src/engine eclipse-temurin:25-jdk sh ./mvnw -B clean verify
```

`EngineIT.fiftyBotsInOneHexProduceOneCaptureCommand` is the Week 1 done-when. It runs through `PlayerJoined` as the design does: the positions carry no team.

The Week 3 hazard tests (H1, H5, H6) and the jqwik properties are unit tests (Surefire), so CI runs them on every build; together they take about 90 s.

`BarredPlayersTest` covers suspensions, holds, deletes and the capture counts; `EngineMetricsTest` covers the hot hex, the lag histogram and the text format.

`RestartIT` is the Week 2 done-when, "the engine restarts without double capture": an owner written before the start is in the first capture; after a restart a hex the ledger accepted is not captured again and an unanswered capture keeps its `commandId`; a stale capture is rejected and the hex captures again only after the owner record. `KafkaIngestTest` proves positions wait for the start-up read; `HexActorTest` covers passivation, including a position sent while its hex stops.
