# W4 Read side + Console

**Owner:** Capa; from Week 3 Day 1 (Wednesday 2 December 2026), Alex takes over every open W4 item (`alex/week_3/w4_takeover_prompt.md`)
**Primary services:** `arena-query` (WebFlux, Redis), web console, `arena-mcp`
**Secondary duty:** OpenAPI and AsyncAPI quality

Extracted from [IMPLEMENTATION_PLAN.md](../IMPLEMENTATION_PLAN.md). Scope, definition of done, risks and the full cut line live there; if the two disagree, the main plan wins.

## Day 1-2: contracts and stub

- Contracts workshop (everyone, about 4 hours).
- Contracts you co-own: `proposal.events.v1` and proposal payloads (with W1 and W5); MCP tool schemas (with W5); OpenAPI draft for query.
- **Stub:** query serves canned hex states. The canned hex endpoint is due **Day 3** because the phone depends on it.

## Weekly tasks

| Week | Tasks | Done when |
|---|---|---|
| **1** | `arena-query` skeleton: consume `hex.owners.v1` and `hex.progress.v1` into Redis hashes; `GET /v1/hexes?bbox&res=9`; SSE `/v1/stream/console`. Web console: MapLibre with H3 layer coloured by owner. MCP tool list and schemas drafted with W5. | Console shows hexes recolouring from fixtures, then from real events. |
| **2** | Redis sorted sets for team/player leaderboards; `capture_history`, `hex_dominance_daily`; `suspicion_case` and `player_daily` read models from signals and pings; DLQ mirror; `detector_quality` model (precision/recall vs labels); console panels: leaderboards, cases list, DLQ viewer. `arena-mcp` with 5 read tools, OAuth scopes. | Leaderboard and cases visible in console; MCP read tools return real data. |
| **3** | Leaderboard rebuild with atomic `RENAME` (H10); proposals inbox and moderation queue (approve/reject buttons, evidence, detector quality next to each proposal); match control (start/stop) UI; `proposal_view`; propose tools in MCP: `propose_sanction`, `propose_case_dismissal` (guards: schema, evidence verified, bounds, at most 10 per run). | A moderator approves a proposal from the console and the ledger applies it. |
| **4** | Remaining propose tools (mask, weight, rule, capture hold) in MCP; `get_hex_dominance`; dominance stats endpoint; console polish; final OpenAPI for all services; Redpanda Console topic walkthrough prepared. | OpenAPI validates for every HTTP service. |
| **4, everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

## Hazard tests you own

H10 (Week 3).

## Dependencies

**You need:**

| What | From | Fallback / due |
|---|---|---|
| Suspicion cases | W2 detector | `suspicion_case` rows you seed yourself |
| Proposals for the moderation queue | W1 ledger | proposals you seed yourself |
| Ground-truth cheat labels for `detector_quality` | W3 bots | Week 2 |
| `make up` | W1 | Day 2 |

**Others need from you** (partly derived from the weekly tasks):

| What | Who | By when |
|---|---|---|
| Canned hex endpoint | W5 mobile | Day 3 |
| MCP tool schemas | W5 agent | Day 1-2 (W5 runs a mock MCP server until the real one exists) |
| `arena-mcp` with 5 read tools | W5 agent | Week 2 |
| Propose tools `propose_sanction`, `propose_case_dismissal` | W5 agent | Week 3 |

> From W3 (Week 2): `make load-labels` (or `sh bots/load-labels.sh [file]`) loads `bots/labels/labels.csv` into `arena_read.detector_label` (`day`, `player_id`, `cheating`), replacing rows of the same day and player. It does not create the table, so arena-query must have started once. Each bot run rewrites the file with its own bots; load it after each run that should count. `contracts/openapi/engine.yaml` 0.3.0 is ready for your review.

> From W3 (Week 3): `contracts/openapi/engine.yaml` 0.4.0 adds the hex's own `tickP99Ms` and `ticks` to `GET :8083/v1/hexes/{h3}/live`, the design's "tick duration p99 of the hot hex" for the console and the Week 4 dashboard. Gatling's `PlayerHttpSimulation` (`bots/`, `-Pgatling`) loads arena-query's `GET /v1/hexes` and both leaderboards with 2,000 arriving players.

> From W1 (Week 4), on `main` since PR #43: new for the console are `POST /v1/proposals/{id}/release` (ends a capture hold early; needs a button), `ProposalExpired` on `proposal.events.v1` and the player `status` `SUSPENDED` (`contracts/openapi/ledger.yaml`). Privacy: `arena_read.fact` keeps one res-9 cell per position for 8 days and up to 8 KB of every dead letter for 14 days, raw position frames included; the design says raw positions 6 h and daily aggregates 30 days. `presence.pings.v1.cc-query.dlt` goes from 14 days to 6 h. With `AUTH=oidc`, arena-query and arena-mcp still need a JWKS URI apart from the issuer (`OIDC_JWK_SET_URI`, as in the ledger and the gateway), because `localhost:8180` is not Keycloak inside a container. In the root README, the lines on `LEDGER_PROPOSAL_TYPES` and match control are out of date. The final report can gain rows for privacy and secrets. Start the stack with `make up` once after you pull: passwords and LLM keys now reach the containers as Docker secrets, and `make up` adds the keys missing from your `.env`. With a plain `docker compose up`, a missing key stops its container.

> From W3 (Week 4), on branch `w3/week-4`: 1. **arena-query's `cc-query-live` cannot keep up with 2,000 bots**: it read about a quarter of the 1,000 positions a second, and its lag grew to about 470,000 records in 13 minutes, about 860,000 by the end; every other group stayed at 0 (`fabi/load-report.md`, finding 1). Reproduce with `make up-city` and the "Consumer lag per group" panel of `make up-obs`. 2. arena-query's working set sat at its 380 MiB limit (no kill). 3. `contracts/openapi/engine.yaml` 0.5.0: `GET /metrics` and six new counters in `/v1/stats`, for your OpenAPI review. 4. I updated the W3 rows of `alex/w4/final-report.md` (H1, H5, H6, proof under load) with the load report's evidence.

## Shared duties

- Review everyone's OpenAPI / AsyncAPI docs: Weeks 1-4, final check Week 4.
- **Write the final report / compliance slide** (all review): Week 4.
- Daily standup, Friday integration demo.

> From W5/W4 takeover (Week 3): W1 is asked for ledger proposal types `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT` and a `dedupeKey` pattern with `@` and `#`; W2 for `fairplay.yaml`, the gateway's REST OpenAPI and case `hexes`. Until each lands, `arena-mcp` hides the tool (`LEDGER_PROPOSAL_TYPES`) or rewrites the key. W1's PR #31 (Week 3) stores the hex weight as an integer 0 to 10; the design and `propose_hex_weight` need a decimal 0.25 to 3 with `until`, asked of W1 for Week 4.

## Cut line items that touch you

- Propose tools for mask, weight and detector rule (cut item 4; keep sanction and dismissal).
