# Prompt: Alex takes over W4 (Read side + Console, CityConquest)

**Status: written on Day 1, Wednesday 2 December 2026. Approved by Alex on Day 1 ("start working on the leftoff from capa"), with every section 2 question answered by its recommendation. Branch `w4/week-3-takeover` starts from `w5/week-3-agent` (PR #28, not merged yet) at Alex's request, so it carries that branch's `tools.json` and glossary; it is rebased on `main` once #28 is merged.**

You are finishing the W4 lane (Read side + Console) in this repository. Capa owned it and cannot continue; Alex takes over every W4 requirement that is still open (Alex, W3 D1). Follow the checklist in section 4 in order. Tick a box only after its verify command has run and passed.

Words used in this file:

- **W4** is the lane in `plan/W4-readside-console.md`: `arena-query` (WebFlux, Redis, `readdb`), the web console (`web/`), `arena-mcp` (`mcp/`), with OpenAPI and AsyncAPI quality as the secondary duty.
- **The Week 3 prompt** is `alex/week_3/week_3_prompt.md`. Its ground rules apply here except where this file says otherwise.
- **The design** is `C-CityConquest-design.pdf` (gitignored, at the repo root): §3.8 (HTTP API outline), §3.9 (MCP server), §3.13, §3.15, the demo script and Phase 5 (compliance matrix).
- IDs: `W4T-3` is a task, `W4T-3.a` a subtask.

## 0. Ground rules

- Alex takes every decision. If this file, the plan, the design, the contract or the code does not settle a choice, stop that item and ask Alex, with a recommendation.
- Write in `alex/`, `query/`, `web/`, `mcp/` and the W4 files of `contracts/` (`openapi/query.yaml`, `asyncapi/arena-query.yaml`, `mcp/tools.json`). These W4 folders are Alex's for this takeover. Every other member's folder stays read-only. A change another lane must make goes to that lane as an ask, through the plan and `contracts/README.md`, never as an edit.
- No service except `game-ledger` writes `gamedb`. `arena-query` writes only `readdb` and Redis; `arena-mcp` writes only Redis (its run budget) and calls the ledger's HTTP API.
- Contract first. `contracts/` is still a draft (`contracts/README.md`, "Status: DRAFT, not frozen"). A W4 contract change is drafted before the code that needs it, in the same branch.
- No new library or tool without Alex's approval (section 2, Q4 for the OpenAPI validator). Nothing is installed by the session.
- Work on branch `w4/week-3-takeover`, created from `w5/week-3-agent` (both edit `contracts/mcp/tools.json` and `alex/GLOSSARY.md`) and rebased on `main` once PR #28 is merged. One PR, opened after its verify commands pass and CI is green. Alex merges.
- Commit messages: one imperative sentence, as in `git log`.
- Keep `alex/GLOSSARY.md` current, as in the Week 3 prompt, under the heading "W4 takeover".
- No claim without output: paste the verify summary line for each box.
- For a failing test, find the cause before fixing.

## 1. Current state (checked on Day 1, Wednesday 2 December 2026)

W4's Week 3 list (plan, section 3), checked against `main` (`8d1655e`):

| Week 3 item | State on `main` |
|---|---|
| Leaderboard rebuild with atomic `RENAME` (H10) | Built: `Rankings.java`; tested in `ProjectionIT` |
| Proposals inbox and moderation queue: approve and reject buttons, evidence, detector quality next to each proposal | Built in `web/src/Panels.tsx`: approve and reject, case evidence, a detector quality section. Not yet checked: whether quality is shown next to each proposal or once per view |
| Match control (start and stop) UI | Built behind `VITE_LEDGER_MATCH_CONTROL`. The ledger's `/v1/matches/{id}/start` and `/stop` are still `planned` in `ledger.yaml` (W1, Week 4 if the team agrees) |
| `proposal_view` | No object with that name. `arena-query` serves proposals from the `PROPOSALS` query over `arena_read.latest` (`ReadModels.java`), and the console stream sends `proposal` events |
| `propose_sanction`, `propose_case_dismissal` with guards | Built in `mcp/` (`ProposalService`), off until `LEDGER_PROPOSALS_ENABLED=true` |

W4's Week 4 list, all open: `propose_detector_rule`, `propose_hex_mask`, `propose_hex_weight`, `propose_capture_hold`; console polish; final OpenAPI for every HTTP service; Redpanda Console topic walkthrough; final report and compliance slide (W4 writes, all review). `get_hex_dominance` and `GET /v1/stats/dominance` are already built.

Asks to W4 from other lanes, open:

- W5 (Week 3): serve `hexes` on a suspicion case (`contracts/mcp/tools.json` draft); W2 emits them, not yet.
- W5 (Week 3): `arena-mcp` stores its own digest as the proposal's `dedupeKey` (`ProposalService.submit`), so `list_proposals` never returns the agent's key.
- W5 (Week 3): `proposalType` names for rule, mask and weight (the agent assumes `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT`).
- W1 (Ionut, W2 D1): "W4 adds `propose_capture_hold` with its Week 4 propose tools".
- W1 (Ionut): `ledger.yaml` has 6 `planned` operations without `responses`, which W4's "OpenAPI validates for every HTTP service" check will hit.

Facts that shape the work:

- The ledger accepts proposal `type` `SANCTION`, `CASE_DISMISSAL`, `CAPTURE_HOLD` only (`ledger/src/main/java/cityconquest/ledger/proposal/ProposalController.java`, check constraint in `V4__week2.sql`). Rule, mask and weight proposals need W1 to add the types and apply them. Abud's branch (`origin/abud`) already reads applied `DETECTOR_RULE` proposals from `proposal.events.v1`, with `rule`, `parameter`, `newValue`, `zone` in `outcome`.
- The ledger's `dedupeKey` pattern is `[A-Za-z0-9._:-]{1,200}`. The agent's keys contain `@` and `#` (`dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-02`, `sanction:…#2`).
- The design's compliance matrix lists OpenAPI for ledger, engine, fairplay, query, agent and the gateway's REST part. `contracts/openapi/` has `agent.yaml`, `engine.yaml`, `ledger.yaml`, `query.yaml`; there is no `fairplay.yaml` and no gateway REST file (W2's).
- No OpenAPI validator is installed (`openapi_spec_validator` is missing; no Node validator in the repo).
- `query.yaml` is at version `0.1.0`.

## 2. Questions for Alex (answer before the items that need them)

Approving this file without comment answers each question with its recommendation.

| # | Question | Recommendation | Needed by |
|---|---|---|---|
| Q1 | The rule, mask and weight tools need ledger types W1 does not have. Who adds them to the ledger? | Ask Ionut (W1 is active). `arena-mcp` builds the three tools now and offers each one in `tools/list` only when its type is listed in a new env `LEDGER_PROPOSAL_TYPES` (default `SANCTION,CASE_DISMISSAL,CAPTURE_HOLD`). Until W1 lands a type, its tool stays hidden, and the agent skips it as `tool not offered`, as today | W4T-4 |
| Q2 | How does the agent's `dedupeKey` reach the ledger, given its `@` and `#`? | Each propose tool gains an optional `dedupeKey` input in `tools.json`; the agent sends its key; `arena-mcp` passes it to the ledger as `Idempotency-Key` and `dedupeKey`, keeping its own digest only for the run budget. Ask W1 to widen the ledger pattern to `[A-Za-z0-9._:@#-]{1,200}`. Until W1 does, `arena-mcp` rewrites `@` to `.` and `#` to `-` before sending, and the agent's prefix match (WK3-3) is updated to read either form | W4T-2 |
| Q3 | What is "console polish"? The plan does not list it | The demo script's console moments only: the moderation queue lists rule, mask, weight and hold proposals with their fields; a new proposal appears without reload (SSE); approve and reject show the ledger's answer; detector quality next to each proposal; empty, loading and error states on every panel. No visual redesign | W4T-5 |
| Q4 | Which OpenAPI validator may the session use? | `npx @redocly/cli lint` (Node is installed; `npx` fetches it into the npm cache, nothing is added to the repo). Alternative: Python `openapi-spec-validator`, which needs a `pip install` by Alex | W4T-6 |
| Q5 | Missing OpenAPI files for fairplay and the gateway's REST part are W2's. Does W4 write them? | No. W4 validates every file, fixes its own (`query.yaml`), and lists each gap to its owner (W2: `fairplay.yaml`, gateway REST; W1: the 6 `planned` ledger operations) in `contracts/README.md` and the plan | W4T-6 |
| Q6 | Where do the walkthrough and the final report live? | `alex/w4/redpanda-walkthrough.md` and `alex/w4/final-report.md` (compliance matrix with evidence per row), reviewed by all before the demo | W4T-7, W4T-8 |
| Q7 | `proposal_view` has no object of that name. Add one? | No new table. Add a SQL view `arena_read.proposal_view` over the existing `PROPOSALS` query so the design's name exists in `readdb`, and point `GET /v1/proposals` at it. Half an hour | W4T-1 |
| Q8 | Budget: the block ends Day 3 (Friday 4 December). This list is about 4.5 days | Day 2 and Day 3: W4T-0 to W4T-4 (the items the agent and the Friday demo need). W4T-5 to W4T-8 move into Week 4 with the rest of W4's Week 4 list. Cut order if late: 1) W4T-7 walkthrough, 2) W4T-5 polish beyond the new proposal types, 3) W4T-4 hidden tools (keep capture hold) | All |

## 3. Values this file fixes

Alex confirms them by approving this file. An item that finds one wrong stops and reports.

| Value | Setting |
|---|---|
| `hexes` on a case | `arena-query` reads an optional `hexes` array from `SuspicionRaised` on `fairplay.signals.v1` (res-9 cells, at most 30, `^[0-9a-f]{15}$`; anything else dropped with a WARN); keeps it in the case's read model; serves it in `GET /v1/cases`, `GET /v1/cases/{id}` and `list_suspicion_cases` only when present. `query.yaml` and `tools.json` say "W2 emits, absent until then" |
| `propose_capture_hold` | Input `playerId`, `minutes` (1 to 10), `caseId`, `rationale`. Guards: schema; `caseId` exists in `arena-query` for that `playerId`; bounds; the run budget of 10. Sent to the ledger as `type` `CAPTURE_HOLD`, which auto-approves within its own bounds (one per player per hour, ledger's rule) |
| `propose_detector_rule` | Input `rule`, `parameter`, `newValue`, `zone` (optional), `evidence` (case IDs, 1 to 50), `rationale` (optional). Bounds per parameter from `fairplay/README.md` on `origin/abud`; a parameter not listed there is refused. Ledger `type` `DETECTOR_RULE`, with the four fields repeated where W2 reads them (`outcome`) |
| `propose_hex_mask` | Input `hexes` (1 to 30), `reason` (`TRANSIT`, `UNSAFE`, `PRIVATE`), `evidence` (case IDs, 1 to 50). Ledger `type` `HEX_MASK` |
| `propose_hex_weight` | Input `hexes` (1 to 30), `weight` (0.25 to 3), `until` (a future date-time, at most the season end), `evidence` (hex IDs or case IDs). Ledger `type` `HEX_WEIGHT` |
| Evidence check | Every case ID is read back from `arena-query` before the ledger is called, as the two existing tools do; an unknown ID refuses the call with `isError` and the IDs |
| `LEDGER_PROPOSAL_TYPES` | Compose env on `arena-mcp`, default `SANCTION,CASE_DISMISSAL,CAPTURE_HOLD`; a tool whose type is not listed is not registered |
| `query.yaml` | Version `0.2.0`; `hexes` on the case schema; every operation with `responses` |
| Moderation queue fields | Rule: `rule`, `parameter`, `newValue`, `zone`. Mask: hex count, `reason`. Weight: hex count, `weight`, `until`. Hold: player, minutes. Every row: type, created time, rationale, evidence links, detector quality |

## 4. Checklist

### W4T-0 Preflight (0.25 d, this session)

- [ ] `git switch -c w4/week-3-takeover` from `w5/week-3-agent` (Alex, W3 D1: do not wait for #28).
- [ ] Baseline, summary lines recorded: `./mvnw -B verify` in `query/` and `mcp/`; `npm test` and `npm run build` in `web/`; `make up` and `docker compose --profile w4 up -d --wait` healthy.
- [ ] `plan/W4-readside-console.md`: owner line "Alex (taking over from Capa, W3 D1)"; `IMPLEMENTATION_PLAN.md` W4 rows note the takeover. Alex tells the team.
- [ ] The asks of Q1, Q2 and Q5 written to `contracts/README.md` "Open for the workshop".
- Done when: baseline recorded, plan and README lines committed.

### W4T-1 Close W4's Week 3 gaps (0.5 d)

- [ ] Detector quality shown next to each proposal row in the moderation queue (not only once per view), if the audit shows it is not.
- [ ] `arena_read.proposal_view` as Q7, with a Flyway migration in `query/`.
- [ ] The Week 3 checkpoint, end to end on the seeded night: a moderator approves the agent's `SUSPEND_24H` proposal in the console, and the ledger applies it (`PlayerSanctioned` on `game.events.v1`, `ProposalApplied` on `proposal.events.v1`). This is also Alex's WK3-11.c.
- Verify: `./mvnw -B verify` in `query/`; `npm test` in `web/`; the checkpoint run with the API answers pasted.

### W4T-2 The agent's asks (0.75 d)

- [ ] `hexes` on a case as section 3, with a fixture `SuspicionRaised` carrying `hexes` in `contracts/fixtures/fairplay.signals.v1/` and an IT that projects and serves it.
- [ ] `dedupeKey` through `arena-mcp` as Q2's answer; `tools.json` drafts updated; the agent change it needs is a W5 task on its own branch.
- Verify: `./mvnw -B verify` in `query/` and `mcp/`; `make replay-fixtures TOPIC=fairplay.signals.v1`, then `GET /v1/cases/{id}` shows `hexes`.

### W4T-3 `propose_capture_hold` (0.5 d)

- [ ] Tool, guards and ledger call as section 3; `tools.json` entry already drafted, checked against the code.
- [ ] Tests: bounds refused, unknown case refused, an accepted hold reaches the ledger as `CAPTURE_HOLD`, the eleventh proposal of a run refused.
- Verify: `./mvnw -B verify` in `mcp/`; a `tools/call` against the running stack with `LEDGER_PROPOSALS_ENABLED=true`, and the ledger's answer.

### W4T-4 Rule, mask and weight tools (1.0 d)

- [ ] The three tools, guards and `LEDGER_PROPOSAL_TYPES` as section 3 and Q1's answer.
- [ ] Tests per tool: bounds, evidence check, hidden while its type is not listed, offered when it is.
- Verify: `./mvnw -B verify` in `mcp/`; `tools/list` with the default env (3 propose tools) and with all types listed (6).

### W4T-5 Console (0.75 d, Week 4 if Q8 is accepted)

- [ ] The moderation queue fields of section 3 and the polish list of Q3's answer.
- Verify: `npm test` and `npm run build` in `web/`; a click-through of the moderation view on the running stack, element by element.

### W4T-6 OpenAPI for every HTTP service (0.5 d, Week 4 if Q8 is accepted)

- [ ] `query.yaml` 0.2.0 as section 3.
- [ ] Every file in `contracts/openapi/` validated with the tool of Q4; W4's own errors fixed; every other gap listed to its owner as Q5's answer.
- Verify: the validator's summary per file.

### W4T-7 Redpanda Console walkthrough (0.25 d, Week 4)

- [ ] `alex/w4/redpanda-walkthrough.md`: for the demo's 0:30 to 1:30 and 3:15 to 4:45 moments, which topic, which key, which record to open, in order.

### W4T-8 Final report and compliance slide (0.5 d, Week 4)

- [ ] `alex/w4/final-report.md`: each row of the design's Phase 5 matrix with where it is met, its evidence (test, verify output, PR) and its status; the three flagged items named. Reviewed by all lanes.

### W4T-last Hand-over (0.25 d)

- [ ] Rebased on `origin/main`; all verify commands above re-run; `make down && make up` and `--profile w4` healthy.
- [ ] PR opened with what was verified and what waits on W1 (types, pattern, `planned` operations) and W2 (`hexes`, `fairplay.yaml`, gateway REST).
- [ ] Glossary "W4 takeover" complete.

## 5. Report

After each ID, one line in the glossary's Done table: `<ID> done | verify: <command> → <summary line> | commit: <sha>`. At the end: Blocked (question and recommendation), not finished (ID, what is left, place in the cut order), checks for Alex.
