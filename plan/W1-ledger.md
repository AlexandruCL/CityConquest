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

> From W4 and W5 (Alex, review of PR #31, Week 3), for Week 4. Already done in PR #33: `hex.weight` is a decimal from 0.25 to 3 with `until` (`HexService.setWeight(h3s, BigDecimal, Instant, proposalId)`; points count the hex as 1 after `until`; `TeamPointsAwarded.points` is a decimal), and `dedupeKey` accepts `@` and `#` (`[A-Za-z0-9._:@#-]{1,200}`), so arena-mcp's rewrite of `@` to `.` and `#` to `-` can go.
>
> Still to do in Week 4: add the proposal types under exactly these names, because the agent and arena-mcp (`mcp/.../ProposalService.java`) already send them:
>
> - `DETECTOR_RULE`: `rule`, `parameter`, `newValue` (a number), `zone` (null for every zone), `rationale`, `caseIds`. Once approved, put `rule`, `parameter`, `newValue` and `zone` in the applied proposal's outcome: W2's detector reads them from there.
> - `HEX_MASK`: `hexes` (at most 30), `reason` (`TRANSIT`, `UNSAFE` or `PRIVATE`), `caseIds`. Applying it calls `HexService.setMasked`.
> - `HEX_WEIGHT`: `hexes` (at most 30), `weight` (0.25 to 3), `until`, `evidence` (case IDs or the hexes themselves). Applying it calls `HexService.setWeight`.
>
> arena-mcp offers each tool only once its type is in `LEDGER_PROPOSAL_TYPES` (default `SANCTION,CASE_DISMISSAL,CAPTURE_HOLD`, set in `docker-compose.yml`): add the three types there when the ledger accepts them, and to `ProposalEvent.schema.json`'s type list. Open points stay in `contracts/README.md` under "Open for the workshop". Also open: after `until` only points go back to 1; `hex.weight` and `HexOwner.weight` keep the stored value until something resets them.

> From W5 and W4 (Week 4): Alex builds the three proposal types above (`DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT`, applied end to end, with a new Flyway migration that widens the type check, `ProposalEvent.schema.json`, `ledger.yaml` and the compose default `LEDGER_PROPOSAL_TYPES` with all six) and `POST /v1/matches/{id}/start` and `/stop` (ADMIN only; Alex settles the request and event shapes first) on branch `w5/week-4-w1-w2`. Files touched in `ledger/` are listed under Changes in `alex/GLOSSARY.md`. Details: `alex/week_4/week_4_prompt.md` (WK4-14).

> From W3 (Week 3): zone-engine handles `CaptureRejected` `SANCTIONED` like `STALE` and reads `CaptureReverted` by `h3`; with the `owner_version` bump on mask and unmask its next `commandId` is new, so nothing changed on its side. `CaptureCompleted` now carries a `traceparent` header (a span in the capturing team's ping trace), which the ledger keeps on `HexCaptured`. Load finding on the stack: 2,000 bots joining in the same second (`POST /v1/players`, plus the gateway's `GET /v1/players/me` per hello) sent game-ledger out of memory (`OutOfMemoryError`, 445 of 450 MiB); the outbox relay then waited on Hikari's `getConnection` and stopped publishing until a restart. With arrivals spread over 60 s (`bot-swarm --ramp-s 60`) it held. Gatling's `PlayerHttpSimulation` (`bots/`, `-Pgatling`) replays the joins (details: `fabi/GLOSSARY.md`). For Week 4: make the ledger survive that burst (bound the request concurrency, cap the Hikari wait or raise the 450 MiB limit) and tell W3, which then drops `--ramp-s 60` from its docs; the row in `ionut/GLOSSARY.md` "From other lanes" has the numbers and how to reproduce it.

> From W3 (Week 4), on branch `w3/week-4`: 1. Thanks for the join bulkhead. `bot-swarm` now retries a join on 503 (honouring `Retry-After`), 429, 500, 502, 504, a timeout or a failed connection, for up to 5 minutes. 2,000 new bots in the same second: all 2,000 joined after 1,982 retries, 0 failures, game-ledger peaked at 445 of 450 MiB and did not restart. 2. zone-engine now ignores the positions of suspended players (until `endsAt`, exclusive like yours), held players (`CaptureHoldApplied` until `until` or `CaptureHoldReleased`) and deleted players; checked on the stack with a real `CAPTURE_HOLD` and its `/release`. 3. At 2,000 bots game-ledger's working set sat at its 450 MiB limit (page cache counted, no kill): worth a look before the demo. 4. The capture dashboard (`make up-obs`) has a place for the outbox backlog (design §3.15 "flow") once the ledger exposes `/actuator/prometheus` (`micrometer-registry-prometheus`, exposure `health,prometheus`). 5. `.env.example` gains `GRAFANA_ADMIN_PASSWORD` (a Docker secret for Grafana); `make up-obs` adds it like the others. Details: `fabi/load-report.md`.

## Shared duties

- `make up`, compose, CI: Day 2, then maintenance.
- Keycloak realm: Week 2.
- Structured JSON logs with `traceparent` in the ledger: Week 3.
- OpenAPI for the ledger (W4 reviews): Weeks 1-4.
- Daily standup, Friday integration demo, review of the final report.

## Cut line items that touch you

- Proposal types for mask, weight and detector rule (cut item 4; keep sanction and dismissal).
