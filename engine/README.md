# zone-engine (W3)

Turns positions into captures. One Pekko Typed `HexActor` per active resolution-9 hex runs the capture tug-of-war every second (design §3.1, §3.2).

| Direction | Topic | Key | What the engine does with it |
|---|---|---|---|
| in | `presence.pings.v1`, group `cc-zone-engine`, from the latest offset | playerId | Positions (`contracts/schemas/PlayerPosition.schema.json`). Needs `playerId` and `h3` (res 9). Drops a `deviceSeq` that is not newer than the last (§3.4, H5). A position above 20 km/h does not count (§1). |
| in | `game.events.v1`, group `cc-zone-engine-bootstrap`, from the start on every boot | region / playerId | `PlayerJoined` gives the player's team (§3.7). `PlayerSanctioned` raises their sanction version and drops their presence (§3.4). Until W1 emits `PlayerJoined`, the ping's interim `team` is used. |
| in | `hex.owners.v1`, same group | h3 | Owner, version and `masked` per hex. A newer version ends a pending capture and resets the rope. A masked hex never counts (§3.12). |
| out | `hex.progress.v1`, after a tick that changed the hex | region | `contracts/schemas/HexProgress.schema.json`; the phone's capture ring (§3.4: about one update per second). |
| out | `game.commands.v1`, `CaptureCompleted` | region | `contracts/schemas/CaptureCompleted.schema.json` (§3.4 step 1). |
| out | `<topic>.cc-zone-engine.dlt` | original key | Records it cannot parse, with Spring Kafka DLT headers so arena-query's dead-letter view shows them. |

HTTP on 8083 (§3.8, `contracts/openapi/engine.yaml`): `GET /health`, `GET /v1/stats` (active hexes, tick p99 and counters), `GET /v1/hexes/{h3}/live` (presence and progress).

## Tug-of-war v1 (`HexState`)

Each tick:

1. A player counts for 10 ticks after their last position (positions come every 2 s).
2. Masked hex: nothing moves.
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
