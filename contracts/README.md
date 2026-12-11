# Contracts

Status: DRAFT, not frozen.

## Layout

- `schemas/<Message>.schema.json`: JSON Schema draft 2020-12, one per message.
- `fixtures/<topic>/<key>__<name>.json`: one message per file; the text before `__` is the Kafka key. Example: `fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-first.json`. The folder is written by a later task (WK1-2.b).
- `topics.md`: topic table and region key definition.
- `keycloak-roles.md`: realm, roles, scopes, clients, dev users, the `AUTH=dev` and `AUTH=oidc` modes, the dev token table (W1 draft).
- `play-draft.md`: the `/play` frames and `GET /v1/hexes`, W5 draft.
- `schemas/Play*.schema.json`: the `/play` frames (four W5 drafts; `PlayHexCaptured` and `PlayAlert` are W2 drafts from Week 2).
- `mcp/tools.json`: the MCP tool schemas, W5 draft.
- `schemas/HexProgress.schema.json`: the `hex.progress.v1` record, W3 draft (co-owned with W2).
- `schemas/PlayerPosition.schema.json`: the `presence.pings.v1` record, W3 draft for W2, who owns it.
- `openapi/engine.yaml`: zone-engine `/health`, `/v1/stats` and `/v1/hexes/{h3}/live` (design 3.8), W3 draft; 0.4.0 (Week 3) adds the hex's own `tickP99Ms` and `ticks` to `/live`; 0.5.0 (Week 4) adds `GET /metrics` for Prometheus (profile `obs`) and six counters to `/v1/stats` (`pingsBarred`, `pingLagP95Ms`, `capturesAccepted`, `capturesRejected`, `capturesReverted`, `doubleCaptures`).
- `openapi/query.yaml`: the implemented arena-query HTTP and SSE API.
- `asyncapi/arena-query.yaml`: arena-query Kafka inputs and draft expectations for upcoming producers.
- `asyncapi/play.yaml`: the `/play` WebSocket as presence-gateway serves it (fan-out, `hexCaptured`, `alert`, `AUTH=oidc` handshake), W2 draft (finished in Week 3).
- `schemas/{AwardTeamPoints,TeamPointsAwarded,PlayerJoined,PlayerSanctioned,CaptureHoldApplied,ProposalEvent}.schema.json`: the Week 2 ledger messages, W1 drafts. Keys and versions are in `topics.md`.
- `fixtures/game.commands.v1/points__award-team-points.json`; `fixtures/game.events.v1/{BLUE__team-points-awarded,pl_0417__player-joined,pl_0417__player-sanctioned,pl_1102__capture-hold-applied}.json`; `fixtures/proposal.events.v1/<proposalId>__proposal-{created,approved,applied}.json` (one `SANCTION` of `pl_0417`).
- `schemas/{CaptureReverted,HexMasked,HexWeightChanged,ResyncHex}.schema.json`: the Week 3 ledger messages, W1 drafts; `CaptureRejected.schema.json` gains reason `SANCTIONED` and `fencedPlayers`.
- `fixtures/game.commands.v1/861ec2a17ffffff__resync-hex.json`; `fixtures/game.events.v1/{861ec2a17ffffff__capture-rejected-sanctioned,861ec2a1fffffff__capture-reverted,861ec2a1fffffff__hex-masked,861ec2a1fffffff__hex-weight-changed}.json`.
- `schemas/{PlayerDeleted,CaptureHoldReleased}.schema.json`: the Week 4 ledger messages, W1 drafts; `ProposalEvent.schema.json` gains type `ProposalExpired` and status `EXPIRED`, and `HexWeightChanged.schema.json` allows `until` to be `null` (an expired weight reset to 1).
- `fixtures/game.events.v1/{pl_0555__player-deleted,pl_1102__capture-hold-released}.json`; `fixtures/proposal.events.v1/prop_a1b2c3d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d__proposal-expired.json`.
- `schemas/PlayWelcome.schema.json` and `schemas/PlayerPosition.schema.json` carry W2's additions: the resume point and `sessionId` in `welcome`; `rawH3` and `distanceM` in the ping.

## Freeze rule

The team freezes v1 at the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve.

## Open for the workshop

- `ResyncHex`: W1 draft in `schemas/ResyncHex.schema.json` and `fixtures/game.commands.v1/861ec2a17ffffff__resync-hex.json` (fields `type`, `commandId`, `h3`, `region`)
- `proposal.events.v1` and the proposal payloads: W1 drafts in `schemas/ProposalEvent.schema.json` and the three fixtures
- the `/play` frames and the `GET /v1/hexes` response (W5 drafts, owned by W2 and W4)
- the MCP tool schemas (W5 draft, with W4)
- `PlayerPosition` (W3 draft, owned by W2): the design's sample fields; `team` and `sanctionVersion` are interim, until the ledger emits `PlayerJoined` and `PlayerSanctioned`. W2 keeps the draft and adds `rawH3` and `distanceM`
- `PlayerJoined` and `PlayerSanctioned` (W1 drafts in `schemas/`): zone-engine reads the player from `playerId` (else `aggregateId`), the team from `teamId`, and `sanctionVersion`; since W3 Week 4 also `level` and `endsAt` (a suspended player does not count as presence until `endsAt`), and `PlayerDeleted`, `CaptureHoldApplied` and `CaptureHoldReleased` (W1 Week 4 drafts: a deleted player never counts again, a held one not until `until` or the release)
- `HexProgress` (W3 draft, with W2 and W4)
- `CaptureReverted` (W1 draft in `schemas/CaptureReverted.schema.json` and `fixtures/game.events.v1/861ec2a1fffffff__capture-reverted.json`; `CaptureRejected` `SANCTIONED` and `fencedPlayers` likewise): zone-engine reads only the hex (`h3`, else `aggregateId`) and clears its progress; the owner the ledger restores comes on `hex.owners.v1`
- Unmasking a hex (W1 draft in `schemas/HexMasked.schema.json`, fixture `861ec2a1fffffff__hex-masked.json`): zone-engine's `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`, so an unmask that keeps `owner_version` would make a team's next capture repeat an id the ledger already processed. The W1 drafts bump `owner_version` on mask, unmask and weight change, and write a `HexOwner` with it. W3 (Week 3): with that bump the next capture's `commandId` is new, so the engine needs no change
- Hex weight (W1 draft in `schemas/HexWeightChanged.schema.json`): settled by Ionut on W3 D1. The ledger follows the design (§3.9, §3.7): `weight` is a decimal from 0.25 to 3 with an `until` instant, and points are decimal. Done (PR #33)
- `zone` on a suspicion case (W5 draft; W2 emits, W4 projects and serves). fairplay-detector emits `old_town` and `tram_corridor` (`fairplay/README.md`); W4's `get_known_false_positive_zones` needs the same names
- `SuspicionRaised` (W2, `fairplay/README.md`): `caseId` `case_<yyyymmdd>_<playerId>`, one case per player per UTC day, re-sent with a higher `aggregateVersion` when a new rule hits; extra fields `features`, `aggregateVersion`, `zone`; evidence IDs `pos_<playerId>_<deviceSeq>`
- `DETECTOR_RULE` proposals (W2 asks W1): `propose_detector_rule` (W5's MCP tool) files `rule`, `parameter`, `newValue`, `zone`; fairplay-detector applies them from `ProposalApplied` on `proposal.events.v1`, reading the four fields from `outcome` (or the event), so the ledger should repeat them there: done (PR #37)
- `traceparent` Kafka header on `presence.pings.v1` and `fairplay.signals.v1` (W3C trace context, design §3.13): engine and query may continue it. zone-engine does since Week 3: each hex keeps the `traceparent` of every team's newest ping, and the `CaptureCompleted` it sends on `game.commands.v1` carries a `traceparent` header in the capturing team's trace (a new span), which the ledger continues; the engine's JSON log lines carry `traceparent` in `mdc`
- `steps` in `PlayerPosition`: the pedometer count since the previous position (the design's sample, `steps: 6`), not a running total. bot-swarm sends the difference since Week 3
- `hexes` on a suspicion case (W5 draft; W2 emits the res-9 cells of the case's evidence, at most 30; W4 projects and serves); the agent's hex mask needs it
- `alert` kind `CAPTURE_REVERTED` on `/play` (W5 draft in `PlayAlert.schema.json`; W2 sends it from `CaptureReverted`). W1's `CaptureReverted` (PR #31) carries `h3`, the restored `ownerTeam` and `ownerVersion`, which is everything the draft's `h3`, `owner` and `ownerVersion` need
- `sanctions` on `GET /v1/players/me`: W1 implements it in PR #31 as `PlayerMe.sanctions` (`Sanction`: `level`, `startsAt`, `endsAt`, `proposalId`; always present, `[]` when none; never `SHADOW_FLAG`), the same fields as the W5 draft. When #31 is merged, W1's `PlayerMe` and `Sanction` replace the draft's `Player.sanctions` and `PlayerSanction` in `ledger.yaml` (the one conflict between #31 and `main`)
- `proposalType` for the rule, mask and weight proposals (W5 asks W1 and W4): the agent assumes `DETECTOR_RULE`, `HEX_MASK` and `HEX_WEIGHT` to find repeats of rejections; `ProposalEvent.schema.json` lists only `SANCTION`, `CASE_DISMISSAL`, `CAPTURE_HOLD`: done (PR #37), it lists all six types
- `dedupeKey` through `arena-mcp`: done (PR #30). Each propose tool takes an optional `dedupeKey`; `arena-mcp` files the proposal under it and keeps its own digest only for the run budget
- Ledger proposal types `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT` (W4 asks W1, Week 4 in PR #31): `arena-mcp` has `propose_detector_rule`, `propose_hex_mask`, `propose_hex_weight` and offers each only when its type is in `LEDGER_PROPOSAL_TYPES`; the ledger has to accept, store and apply them (W2 reads `rule`, `parameter`, `newValue`, `zone` from `outcome` of an applied `DETECTOR_RULE`). PR #31 adds `HexService.setMasked` and `setWeight` with `HexMasked` and `HexWeightChanged`, but no proposal type yet: done (PR #37), the ledger accepts, stores and applies the three types
- `dedupeKey` pattern (W4 asks W1): settled on W3 D1. The pattern is now `[A-Za-z0-9._:@#-]{1,200}` (the `Idempotency-Key` header too), in the follow-up PR to #31, so arena-mcp's rewrite of `@` to `.` and `#` to `-` can go: done (PR #33)
- OpenAPI for every HTTP service (W4 asks W2 and W1): the design lists fairplay and the gateway's REST part, which have no file; `ledger.yaml` has `planned` operations without `responses`: ledger part done (PR #37), every operation has `responses` and none is `planned`; fairplay and the gateway still have no file
- Hex weight (W4 asks W1): settled by Ionut on W3 D1. The ledger follows the design (decimal 0.25 to 3 with `until`, points decimal), in the follow-up PR to #31; `propose_hex_weight` (0.5, `until`) fits as is: done (PR #33)

- Week 4 (Alex builds, `alex/week_4/week_4_prompt.md`): the ledger proposal types `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT` and match start and stop (WK4-14); `hexes` on `SuspicionRaised` and `alert` `CAPTURE_REVERTED` (WK4-15); `arena-mcp` drops the `dedupeKey` rewrite (WK4-1.b); `detectorOverrides` on `get_known_false_positive_zones` (WK4-8.c); `GET /v1/stats/recap` in `query.yaml` 0.3.0 (WK4-5); `trigger` on the agent's `Run` in `agent.yaml` 0.4.0-draft (WK4-2)
