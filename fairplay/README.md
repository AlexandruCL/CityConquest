# fairplay-detector (W2)

Kafka Streams over `presence.pings.v1`. Per player it keeps a 30-minute window and checks five rules. It raises `SuspicionRaised` on `fairplay.signals.v1` (design §3.6, H12).

| | Where | What |
|---|---|---|
| in | `presence.pings.v1` | `PlayerPosition`, key playerId; event time = `serverTs` (§3.4) |
| out | `fairplay.signals.v1` | `SuspicionRaised`, key playerId |
| out | `presence.pings.v1.cc-fairplay.dlt` | records it cannot read, Spring Kafka DLT headers (arena-query's dead-letter view) |
| in | `proposal.events.v1` (global store `rule-proposals`) | applied `DETECTOR_RULE` proposals: rule changes per zone |
| store | `player-windows` (RocksDB + changelog) | one `PlayerWindow` per player |
| HTTP 8084 | `GET /health` | UP while `RUNNING` or `REBALANCING` |
| | `GET /v1/rules` | `defaults` (the thresholds and weights below), `overrides` per zone, `parameters` each rule may change |
| | `GET /v1/players/{id}/features` | the player's window features and today's case, if this instance holds the player (421 with the instance that does) |

## Topology

Processor API, one processor with a key-value store, not windowed DSL aggregates. A window per player is 30 one-minute buckets plus the last good fix. It slides with every position, so a jump across a window border is not missed (the Week 1 spike's tumbling window missed it). One player's positions are keyed to one task, so they arrive in order.

- `application.id` `cc-fairplay`, 2 stream threads, **1 standby replica**: a second instance keeps a warm copy of every store and takes a player over with the window already there.
- At least once, commit every 1 s. A replayed `SuspicionRaised` has the same `aggregateVersion`, so W4 keeps one.
- A new deployment starts at the earliest offset (pings are kept 6 h).
- Every 5 minutes of stream time: a player with no position for 30 minutes loses the window. Today's case is kept until the day ends, so its hits are not lost.

## Failures, clocks, traces (Week 3)

- **H14, poison messages:** a position it cannot read goes to the DLT at once. When handling fails for another reason, the detector tries again after 1 s, 2 s and 4 s (`Backoff`), then sends the record to the DLT with "failed after retries", and the next record goes on. A failed try leaves nothing in the store: each try starts from the stored window.
- **H13, device clocks:** the detector never reads `deviceTs`. Event time and every speed come from the gateway's `serverTs`. Phones 5 minutes ahead and behind get identical features (`DetectorTopologyTest`).
- **Tracing (design §3.13):** a `SuspicionRaised` carries a `traceparent` header. It continues the trace of the ping that raised it, with a new span.
- Logs: one JSON object per line (logback `JsonEncoder`).

## Rule changes per zone (the accuracy gate for noisy zones)

The design's sample run (§3.10) ends with the agent proposing "require accuracy < 30 m for the teleport rule in that zone". A rule parameter can be changed everywhere (`*`) or for one zone:

- `FAIRPLAY_RULE_OVERRIDES`, e.g. `old_town:TELEPORT.accuracyGateM=30;*:SPEED.speedForMs=90000`.
- An applied `propose_detector_rule` proposal on `proposal.events.v1`. The detector reads `type` `ProposalApplied`, `proposalType` `DETECTOR_RULE`, and `rule`, `parameter`, `newValue`, `zone` from `outcome` (else from the event itself). Proposals apply in `ledgerTs` order, on top of the variable. The ledger applies `DETECTOR_RULE` since Week 4 and repeats the four fields in `outcome`.

| Rule | Parameters it may change |
|---|---|
| `TELEPORT` | `teleportM`, `teleportWithinMs`, `accuracyGateM` |
| `SPEED` | `speedKmh`, `speedForMs` |
| `MOCK_FLAG` | `mockPositions` |
| `ACCURACY` | `accuracyGateM`, `accuracyJumps`, `accuracyJumpM` |
| `STEPS` | `stepsMinDistanceM`, `stepLengthM`, `stepsShare` |

A position is checked with the rules of every zone it is in. `accuracyGateM` is the one gate for all rules, so a stricter gate in a zone also stops noisy fixes from moving the player there.

## Rules

A fix with accuracy above 40 m moves nothing. It only counts for ACCURACY.

| Rule | Hits when | Weight |
|---|---|---|
| `TELEPORT` | one step of ≥ 1000 m within ≤ 30 s | 0.8 |
| `MOCK_FLAG` | ≥ 3 positions with `mockFlag` in the window | 0.7 |
| `SPEED` | consecutive steps above 20 km/h for ≥ 60 s (teleports excluded) | 0.6 |
| `STEPS` | over the last 5 minutes, ≥ 300 m moved and steps × 0.75 m < 25 % of it | 0.4 |
| `ACCURACY` | ≥ 3 positions above 40 m accuracy, each ≥ 100 m from the last good fix | 0.3 |

- `modelScore` = 1 − Π(1 − weight), capped at 0.99. A reported speed ≥ 15 km/h below the measured one on fast steps counts as one more weight of 0.5. Examples: TELEPORT + MOCK_FLAG 0.94, speed spoof 0.88, tram rider 0.76.
- Gaps: a step longer than 60 s gives no speed and no distance (the way between is unknown). A step above 250 km/h that is no teleport is a GPS glitch: the fix is skipped.
- `steps` is read as the pedometer count **since the previous position**, as in the design's sample.

## SuspicionRaised

One case per player per UTC day: `caseId` = `case_<yyyymmdd>_<playerId>`. A record goes out only when a rule hits that the case did not have. Fields:

| Field | Notes |
|---|---|
| `ruleHits` | every rule hit today |
| `evidenceIds` | `pos_<playerId>_<deviceSeq>`, at most 200 |
| `modelScore` | as above |
| `occurredAt` | the position's `serverTs` |
| `day` | the UTC day |
| `featureSummary` | e.g. "jump 5.6 km, mock flag on 3 positions" |
| `features` | `positions`, `distanceM`, `maxSpeedKmh`, `maxAccelMs2`, `maxJumpM`, `meanAccuracyM`, `lowAccuracy`, `mockPositions`, `steps`, `stepsPerMetre`, `speedGapKmh`, `teleports` |
| `aggregateVersion` | rises with every record (≥ the position's epoch ms); W4 keeps the highest |
| `zone` | optional, when the player is in a known false-positive zone |
| `hexes` | optional: the distinct `h3` cells (res 9) of the case's evidence positions, most recent first, at most 30; absent while no evidence position had an `h3` (added by Alex for W5, Week 4) |

Zones (Timișoara):
- `old_town` is a 1 km circle around 45.7540, 21.2265 (the bots' old-town box).
- `tram_corridor` is 50 m either side of the OpenStreetMap tram lines in `src/main/resources/zones/tram.geojson` (© OpenStreetMap contributors, ODbL 1.0, copied from `bots/`).

The zone is taken at the last good fix. For a case with SPEED or STEPS, the corridor is checked first. The detector only names the zone: dismissing a case is the agent's call.

## Run

```sh
cd fairplay && ./mvnw -B clean verify   # 19 unit (DetectorTest, DetectorTopologyTest) + 2 IT (Redpanda, two instances)
docker compose --profile w2 up -d       # fairplay-detector on 127.0.0.1:8084
```

| Variable | Default |
|---|---|
| `KAFKA_BOOTSTRAP` | `127.0.0.1:19092` |
| `FAIRPLAY_PORT` | 8084 |
| `FAIRPLAY_STATE_DIR` | `$TMPDIR/cc-fairplay` (compose: volume `fairplay-state`) |
| `FAIRPLAY_THREADS` | 2 |
| `FAIRPLAY_STANDBYS` | 1 |
| `FAIRPLAY_HOST` | `localhost` (compose: `fairplay-detector`), for `application.server` |
| `FAIRPLAY_RULE_OVERRIDES` | empty |
