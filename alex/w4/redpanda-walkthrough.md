# Redpanda Console walkthrough for the demo

What to open in Redpanda Console (http://localhost:8080) at each Kafka moment of the five-minute demo (design §4.6, `alex/demo/demo-script.md`), in demo order. Keys and fields are from `contracts/topics.md` and the schemas in `contracts/schemas/`.

Before the demo: open Topics, sort by name, and keep one browser tab per topic below so each switch is one click. In each tab set "Start offset" to Newest and filter by key where a key is given.

## 0:30 to 1:30: two phones capture a hex

1. `presence.pings.v1`, key = the phone's `playerId`. Open the newest record: a `PlayerPosition` with `h3`, `lat`, `lon`, `accuracyM`, `deviceSeq`, `steps`. Open Headers: `traceparent` is the trace the phone sent on its handshake (only on positions that came through the gateway; bots writing straight to Kafka carry none).
2. `hex.progress.v1`, key = the region (the res-6 parent of the hex, for example `861e1928fffffff`). The `progress` of the walking team rises record by record; `contested` turns true when the second team is in the hex.
3. `game.commands.v1`, same region key. One `CaptureCompleted` with `commandId` `cap-<h3>-<seenOwnerVersion>-<team>`: the engine asks the ledger, it does not write the owner itself.
4. `game.events.v1`, same region key. `HexCaptured` with `fromTeam`, `toTeam`, `ownerVersion` and `contributors` (both phones).
5. `hex.owners.v1`, key = the `h3`. The `HexOwner` with the new `ownerVersion`. This is the record the console map and the engine follow.

## 1:30 to 2:00: engine restart mid-capture

1. `game.events.v1`, region key. `CaptureRejected` with `reason` `STALE` and `currentOwnerVersion`: the ledger refused a capture computed from an old owner.
2. `game.commands.v1`. The `ResyncHex` for that hex (`type`, `commandId`, `h3`, `region`).
3. `game.events.v1`. Then a clean `HexCaptured` with the next `ownerVersion`.

## 2:00 to 3:15: live race with the bots

1. `game.events.v1`, key = the sanctioned `playerId`. `PlayerSanctioned` with `sanctionVersion`, `level`, `proposalId`.
2. `game.events.v1`, region key. Either `CaptureRejected` with `reason` `SANCTIONED` and `fencedPlayers` (the capture arrived after the sanction), or `CaptureReverted` with `captureId`, `revertedTeam`, the restored `ownerTeam` and `restored` true (the capture was accepted just before). The phones near that hex show "Capture reversed".
3. Topics ending in `.dlt` (for example `presence.pings.v1.cc-fairplay.dlt`): any record a consumer could not read, with `kafka_dlt-original-partition` and `-offset` headers. The console's Operations, Dead letters view shows the same records.

## 3:15 to 4:00: MCP propose

1. `proposal.events.v1`, key = the `proposalId` the tool returned. One `ProposalCreated`, `proposalType` `CASE_DISMISSAL`, `status` `PENDING`, `dedupeKey` as the caller sent it (for example `dismiss:OLD_TOWN_MULTIPATH@old_town:<day>`), `agentRunId`. Nothing else follows until a moderator decides.

## 4:00 to 4:45: the agent on the seeded night

1. `fairplay.signals.v1`, key = a cheater's `playerId` (`night_0001` to `night_0007`). `SuspicionRaised` with `ruleHits` `["TELEPORT","MOCK_FLAG"]`, `zone` when the player is in a known zone, `hexes` (the cells of its evidence).
2. With the trigger on: `proposal.events.v1`, the `CAPTURE_HOLD` proposal (`ProposalCreated`, `ProposalApproved` by `ledger:auto`, `ProposalApplied` with `outcome.holdUntil`), and on `game.events.v1`, key = the `playerId`, `CaptureHoldApplied`.
3. `proposal.events.v1`, the steward's proposals, one key each: the `SANCTION` for the seven teleporters, the two `CASE_DISMISSAL`s, `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT`, each `ProposalCreated` `PENDING`.
4. After the moderator approves the sanction in the console: on the sanction's key `ProposalApproved`, then `ProposalApplied` with `outcome.sanctionedPlayers`; on `game.events.v1` one `PlayerSanctioned` per player, then any `CaptureReverted`.
5. After approving the rule: its `ProposalApplied` has `outcome` `rule`, `parameter`, `newValue`, `zone`; fairplay-detector applies it (`GET :8084/v1/rules` shows it under `overrides`).

## If something does not appear

- Nothing on a topic: check the filter (key, Newest) before anything else.
- A record on a `.dlt` topic instead of the topic you expected: open it, the error is in its headers.
- The console map did not change: `hex.owners.v1` is the source; if the `HexOwner` is there, reload the console.
