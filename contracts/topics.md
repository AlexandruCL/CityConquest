# Topics (DRAFT, not frozen)

Source: design section 3.5.

| Topic | Messages | Producer | Key | Partitions / retention | Consumer groups (parallelism) |
|---|---|---|---|---|---|
| `presence.pings.v1` | PlayerPosition (h3, lat, lon, accuracy, speed, deviceSeq, mockFlag, steps; the design sample's playerId, deviceTs, serverTs; interim team, sanctionVersion: `schemas/PlayerPosition.schema.json`) | gateway | playerId | 24 / 6 h | cc-zone-engine (Pekko stream, 24), cc-fairplay (Kafka Streams, 2 threads x 12 tasks), cc-query-live (2) |
| `hex.progress.v1` | HexProgress (h3, owner, progress per team, contested; W3 draft adds region, ownerVersion, presence per team, version, occurredAt: `schemas/HexProgress.schema.json`) | zone engine | region | 12 / 1 h | cc-gateway-fanout (Vert.x), cc-query-tiles (3) |
| `game.commands.v1` | CaptureCompleted, ResyncHex, AwardTeamPoints | zone engine, ledger | region (AwardTeamPoints: `points`) | 12 / 3 d | cc-ledger (12 platform threads) |
| `game.events.v1` | HexCaptured, CaptureRejected, CaptureReverted, TeamPointsAwarded, PlayerJoined, PlayerSanctioned, CaptureHoldApplied, HexWeightChanged, HexMasked, BonusEventScheduled | ledger (outbox) | region (player events: playerId; TeamPointsAwarded: team) | 12 / 30 d | cc-zone-engine, cc-gateway-notify, cc-query-game (4), cc-agent-outcomes |
| `hex.owners.v1` | HexOwner (latest owner, version, weight, masked) | ledger | h3 | 12 / compacted | cc-zone-engine (bootstrap), cc-query-tiles |
| `fairplay.signals.v1` | SuspicionRaised (playerId, ruleHits, modelScore, window features, evidence position IDs) | fairplay | playerId | 6 / 30 d | cc-query-cases (2), cc-agent-trigger (1) |
| `proposal.events.v1` | ProposalCreated, Approved, Rejected, Applied, Expired | ledger | proposalId | 3 / 90 d | cc-query-proposals, cc-agent-outcomes |
| Kafka Streams internal | cc-fairplay-*-changelog, *-repartition | fairplay | playerId | 12 / compacted | fairplay only |
| `<topic>.<group>.dlt` | dead letters | error handlers | original key | 3 / 14 d | cc-query-dlq, owner on replay |

zone-engine's own groups and dead letters (W3 draft): `cc-zone-engine` reads `presence.pings.v1` from the latest offset. `cc-zone-engine-bootstrap` reads all of `hex.owners.v1` and `game.events.v1` on every start and commits nothing; the design's "cc-zone-engine (bootstrap)". The engine reads positions only once that read has reached the end the two topics had at start (at most 60 s), so every hex starts from the ledger's newest owner. From `game.events.v1` the engine uses `PlayerJoined` (team), `PlayerSanctioned` (sanction version), `CaptureRejected` (`h3`, `captureId`, `currentOwnerVersion`: the hex drops that pending capture and waits for `hex.owners.v1` to bring that version, design 3.4 step 3) and `CaptureReverted` (only the hex, `h3` else `aggregateId`: its progress is cleared, 3.4 step 4; W1 defines the message in Week 3). Records it cannot parse go to `presence.pings.v1.cc-zone-engine.dlt`, `hex.owners.v1.cc-zone-engine.dlt` and `game.events.v1.cc-zone-engine.dlt`.

presence-gateway's dead letters (W2 draft): frames it refuses go to `presence.pings.dlt` (3 partitions, 14 days, already in `init-topics.sh`), key = playerId (none before `hello`), value = the frame as received, with the Spring Kafka headers `kafka_dlt-original-topic` (`presence.pings.v1`) and `kafka_dlt-exception-message` (the reason), so arena-query's dead-letter view shows them.

## Region key

`region` is the H3 resolution-6 parent of the hex (about 36 km2): `h3ToParent(h3, 6)`.
It is the Kafka key of `game.commands.v1` and of the hex events on `game.events.v1`, so one ledger thread orders all captures of neighbouring hexes.
Player events on `game.events.v1` (`PlayerJoined`, `PlayerSanctioned`, `CaptureHoldApplied`) are keyed by `playerId`. `TeamPointsAwarded` is keyed by team. `AwardTeamPoints` on `game.commands.v1` has the fixed key `points`. `proposal.events.v1` is keyed by `proposalId`. `hex.owners.v1` is keyed by `h3`.

## Week 2 messages (W1 drafts)

Every event also carries `eventId` and `ledgerTs`. Schemas: `schemas/AwardTeamPoints`, `TeamPointsAwarded`, `PlayerJoined`, `PlayerSanctioned`, `CaptureHoldApplied`, `ProposalEvent` (the four proposal events, told apart by `type`).

| Message | Topic | Key | `aggregateId` | `aggregateVersion` |
|---|---|---|---|---|
| `AwardTeamPoints` | `game.commands.v1` | `points` | none (command; `commandId` `pts-<seasonId>-<minute>`) | none |
| `TeamPointsAwarded` | `game.events.v1` | team | team | whole minutes since the Unix epoch |
| `PlayerJoined` | `game.events.v1` | `playerId` | `playerId` | 0 |
| `PlayerSanctioned` | `game.events.v1` | `playerId` | `playerId` | the new `sanctionVersion` |
| `CaptureHoldApplied` | `game.events.v1` | `playerId` | `playerId` | the hold's start in epoch seconds |
| `ProposalCreated`, `ProposalApproved`, `ProposalApplied`, `ProposalRejected` | `proposal.events.v1` | `proposalId` | `proposalId` | the proposal's `version` after the change |

The ledger relay sends `HexOwner` to `hex.owners.v1`, every type that starts with `Proposal` to `proposal.events.v1`, and every other type to `game.events.v1`.

Open for the workshop: `ResyncHex`.
