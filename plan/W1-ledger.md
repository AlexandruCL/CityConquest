# W1 Ledger

**Owner:** Ionut
**Primary service:** `game-ledger` (captures, fencing, points, sanctions, proposals, outbox)
**Secondary duty:** docker compose base, Keycloak, CI

Extracted from [IMPLEMENTATION_PLAN.md](../IMPLEMENTATION_PLAN.md). Scope, definition of done, risks and the full cut line live there; if the two disagree, the main plan wins.

## Day 1-2: contracts and stub

- **Lead the contracts workshop** (everyone, about 4 hours).
- Contracts you own: `CaptureCompleted`, `ResyncHex`, `game.commands.v1`, `game.events.v1`, `hex.owners.v1`, region key (with W3); `proposal.events.v1` and proposal payloads (with W4/W5); Keycloak roles; OpenAPI draft for the ledger.
- **Stub:** ledger accepts any `CaptureCompleted` and emits `HexCaptured` (no checks yet).

## Weekly tasks

| Week | Tasks | Done when |
|---|---|---|
| **1** | Day 1-2: contracts workshop lead; repo layout, `make up`, compose (Redpanda, gamedb, readdb, Redis), CI build. Day 3-5: Flyway schema for §3.7 tables; `POST /v1/players`, `GET /v1/players/me`; `game.commands.v1` listener (12 threads, keyed by region); `CaptureCompleted` to `UPDATE hex ... owner_version` check; outbox table and relay publishing `game.events.v1` and compacted `hex.owners.v1`; `processed_command` dedup. | A fixture `CaptureCompleted` produces `HexCaptured` in Redpanda Console; duplicate is ignored. |
| **2** | Team points minute job (`AwardTeamPoints`); `TeamPointsAwarded` events; `sanctionVersion` on players; `POST /v1/proposals`, approve/reject with CAS (PENDING to APPROVED); sanction insert + `PlayerSanctioned` event; `capture_hold` auto-approve within bounds; Keycloak realm (PLAYER, MODERATOR, ADMIN) and token validation on all endpoints. | Approving a proposal creates sanctions and bumps `sanction_version`; Keycloak tokens work. |
| **3** | Fencing by `sanctionVersion` and the revert saga (recompute without sanctioned players, `CaptureReverted`); `ResyncHex`; `GET /internal/hexes/{h3}`; `HexMasked`, `HexWeightChanged` events; `OutboxCrashIT` (kill after commit, every event published once); H2, H3, H9, H11 tests. | H2, H3, H9, H11 tests green. |
| **4** | Remaining sanction levels and proposal types (`propose_hex_mask`, `propose_hex_weight`, rule change) applied end to end; `capture_hold` hardening; GDPR: account delete, raw positions retention 6 h job (coordinate with W2); bug fixes; compose healthchecks and Docker secrets; README for ledger. | Moderator approvals of every proposal type take effect. |
| **4, everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

## Hazard tests you own

H2, H3, H9, H11 (Week 3).

## Dependencies

**You need:**

| What | From | Fallback / due |
|---|---|---|
| Capture commands | W3 engine | fixtures in `game.commands.v1` |

**Others need from you** (partly derived from the weekly tasks):

| What | Who | By when |
|---|---|---|
| `make up` (Redpanda, Postgres x2, Redis) | everyone | Day 2 |
| Ledger stub emitting `HexCaptured` | W3, W4 | Week 1 |
| Proposals for the moderation queue | W4 | Week 2 (W4 seeds proposals until then) |
| Keycloak realm and token validation | everyone | Week 2 (services use `AUTH=dev` until then) |

> From W3 (Week 2), for the Week 3 revert saga: zone-engine already reads `CaptureRejected` (`h3`, `captureId`, `currentOwnerVersion`) and a draft `CaptureReverted` (only `h3`, else `aggregateId`; it clears that hex's progress), as `contracts/topics.md` describes. Publish the owner the saga restores on `hex.owners.v1` with a new `owner_version`: the engine follows that record. The engine's `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`, so if unmasking a hex keeps its `owner_version`, a team's next capture of it repeats a `commandId` that `processed_command` already holds and is ignored. Bump the version on unmask, or tell W3 to add something to the id.

## Shared duties

- `make up`, compose, CI: Day 2, then maintenance.
- Keycloak realm: Week 2.
- Structured JSON logs with `traceparent` in the ledger: Week 3.
- OpenAPI for the ledger (W4 reviews): Weeks 1-4.
- Daily standup, Friday integration demo, review of the final report.

## Cut line items that touch you

- Proposal types for mask, weight and detector rule (cut item 4; keep sanction and dismissal).
