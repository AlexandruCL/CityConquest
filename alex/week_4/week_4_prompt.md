# Prompt: Alex's Week 4 (W5 Mobile + Agent, W4 Read side + Console, and the W1 and W2 items Alex takes, CityConquest)

**Status: written and answered on Saturday 5 December 2026. Alex answered every section 2 question in the session that wrote this file; the answers are in section 2 and in `alex/GLOSSARY.md` (Decisions). Implementation starts in a new session, because the subagent files change in WK4-0 and the Agent tool loads them only at session start. Merged to `main` through its own PR (branch `w5/week-4-prompt`) before WK4-0.**

You are implementing Alex's part of Week 4 in this repository: the W5 lane; every W4 item still open since Alex took the lane over from Capa (`alex/week_3/w4_takeover_prompt.md`); and four items Alex takes from W1 and W2 this week (Q12). Follow the checklist in section 4 in order, except where it says tracks run in parallel. Tick a box only after its verify command has run and passed.

Goal from the plan: *Five-minute demo (§4.6) runs twice in a row on the demo machine.*

Done when, for these lanes:

- W5: *Live demo with phones works on campus Wi-Fi and mobile data.*
- W4: *OpenAPI validates for every HTTP service.*
- W1 items Alex takes: *Moderator approvals of every proposal type take effect.*
- Everyone: *Freeze features, then two full rehearsals, compliance matrix check (§5 of the PDF), fix list. Demo ran twice without intervention.*

Words used in this file:

- **Alex** is the owner. Their lanes are **W5 Mobile + Agent** (the React Native app, the `fair-play steward` agent, the match recap; the LLM provider chain and the demo fallback as the secondary duty) and **W4 Read side + Console** (`arena-query`, the web console, `arena-mcp`; OpenAPI and AsyncAPI quality and the final report as the secondary duties).
- **No dates.** The team is ahead of the plan (Alex, Q1). The block has no day budgets: build everything, then freeze, then test the whole demo. "The freeze" below means the point Alex calls when every build task is merged.
- **The design** is `C-CityConquest-design.pdf`, gitignored, at `D:\CityConquest\C-CityConquest-design.pdf`. Read it with `pdftotext -raw C-CityConquest-design.pdf <scratch file>`.
- **The mobile worktree** is `D:\CityConquest-w5-mobile`, a `git worktree` with branch `w5/week-4-mobile` (created in WK4-0).
- IDs: `WK4-4` is a task, `WK4-4.a` a subtask, `WK4-4.a.1` an agent task.

## 0. Ground rules

The Week 3 ground rules (`alex/week_3/week_3_prompt.md`, section 0) apply, with these changes:

- **Alex takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the code does not settle a choice, stop that item and ask Alex with your recommendation. Carry on with items that do not depend on the answer.
- **Build everything** (Alex, Q16). There is no cut order. The plan's cut line applies only if something is blocked, and then Alex decides.
- **Write in** `alex/`, the W5 folders (`agent/`, `agent-mock-mcp/`, `mobile/`), the W4 folders (`query/`, `web/`, `mcp/`) and their contract files (`openapi/{agent,query}.yaml`, `asyncapi/arena-query.yaml`, `mcp/tools.json`).
- **The W1 and W2 items Alex takes (Q12)** also allow writes in `ledger/`, `gateway/`, `fairplay/` and the contract files those items name, for those items only. Before the first commit in each folder, Alex tells its owner (Ionut for `ledger/`, Abud for `gateway/` and `fairplay/`) what will change, so their own Week 4 work does not collide. Each file touched there gets a Changes line in `alex/GLOSSARY.md`. Everything else in those folders, and every other member's folder, stays read-only.
- **No service except `game-ledger` writes `gamedb`.** The agent writes only `agentdb`; `arena-query` only `readdb` and Redis; `arena-mcp` only Redis.
- **Libraries and tools approved this block:** `spring-kafka` in `agent/` (Q3; versions from the Spring Boot parent); `cloudflared` for the mobile-data run (Q7), **installed by the session**, which Alex asked for; `npx @redocly/cli lint` (takeover Q4). Nothing else without Alex's approval.
- **No secrets in git, in an image or in an app bundle.** LLM keys stay in `.env`. The release APK's config holds only service URLs.
- **Branches**, all from `origin/main` once the prompt PR is merged: `w5/week-4-agent` (agent, `alex/`, plan lines), `w4-week-4` (query, web, mcp, the final report; `w4/…` names are refused while Capa's branch `w4` exists), `w5/week-4-mobile` (in the mobile worktree), `w5/week-4-w1-w2` (the Q12 items in `ledger/`, `gateway/`, `fairplay/`). PR order: `w5/week-4-w1-w2` first (the others test against it), then agent, then W4, then mobile, each rebased on `main` after the one before is merged. Alex merges; the session never merges into `main`.
- Commit messages: one imperative sentence, as in `git log`.
- Keep `alex/GLOSSARY.md` current: W5 rows in the main tables, W4 rows under "W4 takeover", W1 and W2 rows under a new "Week 4: W1 and W2 items" heading. Done, Changes, Decisions, Blocked and Hand-offs lines go in the same commit as the work.
- No claim without output. For a failing test, find the cause first.

## 1. Current state (checked on Saturday 5 December 2026)

- **`main`:** `ad3130b` ("Merge pull request #35 from AlexandruCL/abud"). No open PRs.
- **Who finished Week 3:**
  - **Alex (W5):** done, PRs #27, #28, #29, #32. Seeded-night run (WK3-6.a), live run on Gemini and Groq (WK3-6.b), moderator approval in the console (WK3-11.c). Still open: WK3-11.a (real-phone walk) and WK3-11.b (outdoor GPS test with Abud).
  - **Alex (W4 takeover):** W4T-0 to W4T-4 done, PR #30. W4T-5 (console polish), W4T-6 (OpenAPI), W4T-7 (Redpanda walkthrough) and W4T-8 (final report) moved into this block (takeover Q8).
  - **Ionut (W1):** done, PRs #31 and #33. Fencing, revert saga, H2, H3, H9, H11, `sanctions` on `GET /v1/players/me`, `CaptureReverted`, `HexMasked`, `HexWeightChanged`; hex weight is a decimal from 0.25 to 3 with `until`; the `dedupeKey` pattern is `[A-Za-z0-9._:@#-]{1,200}`. The hand-offs Alex wrote for W1's Week 4 are in `plan/W1-ledger.md` (#34); this block builds the proposal types and match control from them (Q12).
  - **Abud (W2):** done, PR #35, merged today. Details below.
  - **Fabi (W3):** behind. `fabi/GLOSSARY.md` "Resume here" still lists the whole Week 3 list as to do (H6 hot hex, H1, H5, chaos v2, 2,000 bots, Gatling, jqwik, JSON logs). No takeover (Q13).
- **Abud's Week 3, read for what it leaves to W5 and W4** (`abud/GLOSSARY.md`, Week 3 rows, "Messages to send", "Open"; `fairplay/README.md`; `contracts/README.md`):
  - To W5: (1) reconnect with uniform(1, min(30, 2 + n/2)) s: **already done** in WK3-7. (2) Optional `traceparent` header on the `/play` handshake, to follow a phone's frames in the logs: **this block** (Q10, WK4-6). (3) `propose_detector_rule` now has a consumer: the detector applies an approved `DETECTOR_RULE` per zone, reading `rule`, `parameter`, `newValue`, `zone` from the `ProposalApplied` `outcome`. The agent already files `TELEPORT`/`accuracyGateM`/30/`old_town` and `arena-mcp`'s tool is built; the ledger type is built in WK4-14, and WK4-8.b checks it end to end on `GET :8084/v1/rules`.
  - To W4: (1) `get_known_false_positive_zones` can show the detector's current overrides from `GET :8084/v1/rules` (`overrides`): **this block** (Q11, WK4-8.c). (2) `traceparent` Kafka headers on pings and signals; `arena-query` may continue them: **not built** (Q11). (3) `/play` AsyncAPI is now 1.0.0: reviewed in WK4-9. (4) Three DLTs from Week 2 (`presence.pings.v1.cc-fairplay.dlt`, `hex.progress.v1.cc-gateway-fanout.dlt`, `game.events.v1.cc-gateway-notify.dlt`): `arena-query` reads every topic ending in `.dlt`, so they should already show in the console's Dead letters view; WK4-9 checks it.
  - Open in Abud's glossary that touches W4/W5: two old-town multipath bots fell outside the 1 km `old_town` circle, so their cases have no `zone` and the agent leaves them unclear. The zone shape is W2's; the final report notes it (Q11). The outdoor GPS test with W5 is still not done (WK4-13.b).
  - **Not done by W2, though asked in Week 3:** case `hexes` on `SuspicionRaised` (grep of `fairplay/src/main`: none) and `alert` kind `CAPTURE_REVERTED` on `/play` (grep of `gateway/src/main`: none). Alex builds both this block (Q12, WK4-15). Still W2's and not taken: `fairplay.yaml` and the gateway's REST OpenAPI (listed in WK4-9), H12, precision and recall for the report, the classifier decision.
- **What exists that this block builds on:**
  - `agent/`: `POST /v1/runs {dryRun, day}`, `GET /v1/runs/{id}`, `GET /v1/runs/{id}/trace`; provider chain; pre-group, diagnose, validator, the five actions; `agent.yaml` 0.3.0-draft. No Kafka client in `agent/pom.xml`. Known bug: Gemini answers `level` as `""`, which fails the reply check twice and falls to the next provider (`ProviderChain.schemaError`, line 220; glossary Blocked row).
  - `mcp/`: 11 tools; `propose_capture_hold` live; `propose_detector_rule`, `propose_hex_mask`, `propose_hex_weight` registered only when their type is in `LEDGER_PROPOSAL_TYPES` (compose default `SANCTION,CASE_DISMISSAL,CAPTURE_HOLD`). `ProposalService` line 150 still rewrites `@` to `.` and `#` to `-`, which W1's #33 made unnecessary; `RuleLoop` line 554 reads the rewritten form.
  - `query/`: `proposal_view`, case `hexes` (kept and served when present), `query.yaml` 0.2.0, detector quality, dominance.
  - `web/`: moderation queue with approve, reject, evidence and detector quality per proposal; match control behind `VITE_LEDGER_MATCH_CONTROL`; nginx proxies `/api/` and `/ledger/`, not the agent.
  - `ledger/`: proposal types `SANCTION`, `CASE_DISMISSAL`, `CAPTURE_HOLD` (`ProposalController`, check constraint in `V4__week2.sql`); `HexService.setMasked` and `setWeight(h3s, BigDecimal, Instant, proposalId)` exist; `/v1/matches/{id}/start` and `/stop` are `planned` in `ledger.yaml`.
  - `gateway/`: reads `game.events.v1` as `cc-gateway-notify` and sends `alert` SANCTIONED; nothing for `CaptureReverted`.
  - `fairplay/`: `SuspicionRaised` with `zone`, `features`, evidence `pos_<playerId>_<deviceSeq>`; no `hexes`.
  - `mobile/`: reconnect policy, notices, Profile sanctions (the real ledger now serves the same `sanctions` field), mock gateway; `mobile/android/` exists (prebuilt).
- **Subagents** (`.claude/agents/`): `alex-agent`, `alex-mobile`, `alex-tests`, written for Week 3 (their scope and documents name Week 3 files and forbid the Week 4 items). WK4-0 updates them.
- **Toolchain:** re-checked in WK4-0 (Week 3 values: JDK 25.0.5, Node v26.7.0, make 4.4.1, `gh`, Docker Compose v5.8.1, `adb`, AVD `cityconquest`).

## 2. Alex's answers (Saturday 5 December 2026)

| # | Question | Answer |
|---|---|---|
| Q1 | Block dates | No dates: "we are finishing before time so we all finalize and then fully test". Build everything, freeze when Alex calls it, then the two rehearsals |
| Q2 | Who does the W4 Java work? | Reuse the subagents: `alex-agent` takes the Java work in `agent/`, `agent-mock-mcp/`, `query/`, `mcp/`, and the Q12 items in `ledger/`, `gateway/`, `fairplay/`; `alex-tests` their tests; `alex-mobile` the app. The session does `web/`, scripts, docs and coordination. The work starts in a new session |
| Q3 | Live capture-hold trigger | Add `spring-kafka` to `agent/`; consumer group `cc-agent-trigger` on `fairplay.signals.v1`; values in section 3 |
| Q4 | Agent dry run | A console "Agent" panel in `web/` behind nginx `/agent/` |
| Q5 | Demo fallback | `make demo-agent` with recorded replies, plus one saved live run in `alex/demo/agent-run/`, loadable from the console panel |
| Q6 | Match recap | In the web console, not the app: a "Match recap" panel; values in section 3 |
| Q7 | Mobile data | Cloudflare quick tunnel; the session installs `cloudflared` ("you install cloudflared") |
| Q8 | Demo build | Local Android release APK from `mobile/android`, and Expo Go on the LAN for the iPhone |
| Q9 | Mobile polish | Both: the demo moments (join, ring filling, capture, the two notices, Team, Profile, with their empty, loading and error states), and afterwards Alex looks at the app and lists the redesign adjustments they want (WK4-6.c) |
| Q10 | Handshake `traceparent` | Yes |
| Q11 | Abud's W4 suggestions | (a) Yes: `detectorOverrides` on `get_known_false_positive_zones`, agent skips a rule already in force. (b) `arena-query` does not continue `traceparent`. (c) The old-town circle is W2's; noted in the final report |
| Q12 | W1 and W2 items still missing | Alex builds them this block: W2's case `hexes` and `alert` `CAPTURE_REVERTED`; W1's proposal types `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT` applied end to end and match start and stop |
| Q13 | Fabi is behind | No takeover. The demo uses the seeded night as it is; the bot count for the demo machine is set at rehearsal; the final report lists W3's missing numbers under W3 |
| Q14 | Keycloak PKCE, token on `/play`, agent client credentials | Not built. App and agent stay on `AUTH=dev`; the final report lists it |
| Q15 | Demo script and slides | `alex/demo/demo-script.md` and a Google Slides deck built from it |
| Q16 | Cut order | None: build everything |

## 3. Values this file fixes

Alex confirms them by approving this file. An agent that finds one wrong stops and reports.

| Value | Setting |
|---|---|
| Gemini empty level | `ProviderChain.schemaError` reads `level` `""` as null before the check; test `emptyLevelIsReadAsNull` |
| `dedupeKey` rewrite | `arena-mcp` sends the caller's key unchanged; the rewrite in `ProposalService` and its test go. The agent keeps reading both forms (`RuleLoop` line 554), because proposals filed before today carry the rewritten key |
| Capture-hold trigger | `spring-kafka` consumer, group `cc-agent-trigger`, topic `fairplay.signals.v1`, on only when `AGENT_TRIGGER_ENABLED=true` (compose default `false`). A `SuspicionRaised` whose `ruleHits` contain `TELEPORT` and `MOCK_FLAG` starts a mini-run with no model: one `propose_capture_hold` with `playerId`, `minutes` 10, `caseId`, rationale "Rule-only: TELEPORT and MOCK_FLAG on <caseId>.", `dedupeKey` `hold:TELEPORT_MOCK:<UTC day>:<playerId>`. A key already in `proposal_link` → no call. Stored as an `agent_run` with new column `trigger` (`MANUAL` for `POST /v1/runs`, `SIGNAL` here; `V3__trigger.sql`). It does not take the run lease, so it never blocks a manual run. Bad records are logged and skipped (the agent owns no DLT) |
| Console "Agent" panel | nginx `location /agent/` → `http://agent:8091/`. Panel: a day field (default today UTC), "Dry run" button → `POST /agent/v1/runs {"dryRun":true,"day"}`; shows `summary`, `clusters`, `proposals`, `skipped`, and the `DIAGNOSE` steps of `GET /agent/v1/runs/{id}/trace`; "Load saved run" reads `alex/demo/agent-run/run.json` and `trace.json`, served by the console as static files; empty, loading and error states |
| `make demo-agent` | `make demo-agent DAY=<day>`: restarts `agent` with `LLM_MODE=recorded`, `STEWARD_MCP_URL=http://arena-mcp:8090`, `MCP_AUTH_TOKEN=dev-mcp-proposer`, then `POST /v1/runs {"dryRun":true,"day":"$(DAY)"}` and prints the summary |
| Match recap (console) | Proposed shape, Alex confirms it when WK4-5 starts: panel "Match recap" for a chosen UTC day: per team points and hexes held at the end of the day; top 5 players by captures; the hex with the most ownership changes; proposals approved that day by type. From one new `GET /v1/stats/recap?day=YYYY-MM-DD` in `arena-query`, `query.yaml` 0.3.0 |
| Handshake `traceparent` | The app sends `traceparent: 00-<32 hex>-<16 hex>-01`, new per handshake, through React Native's `WebSocket(url, protocols, { headers })`; the mock logs it |
| Zone overrides | `get_known_false_positive_zones` output gains optional `detectorOverrides` (`{ "<zone or *>": { "<parameter>": number } }`) from `GET ${FAIRPLAY_URL}/v1/rules` `overrides` (`FAIRPLAY_URL` default `http://fairplay-detector:8084` on `arena-mcp`; absent when the detector does not answer within 2 s). The agent skips a rule proposal whose parameter already has that value in that zone, reason `already applied` |
| Proposal types (W1 item) | As `plan/W1-ledger.md` (#34): `DETECTOR_RULE` (`rule`, `parameter`, `newValue`, `zone` or null, `rationale`, `caseIds`; on apply, the four fields go into the `ProposalApplied` `outcome`), `HEX_MASK` (`hexes` at most 30, `reason` `TRANSIT`/`UNSAFE`/`PRIVATE`, `caseIds`; apply calls `HexService.setMasked`), `HEX_WEIGHT` (`hexes` at most 30, `weight` 0.25 to 3, `until`, `evidence`; apply calls `HexService.setWeight`). Moderator approval required for all three. A new Flyway migration widens the type check; `ProposalEvent.schema.json` and `ledger.yaml` list them; compose default `LEDGER_PROPOSAL_TYPES` becomes all six |
| Match start and stop (W1 item) | `POST /v1/matches/{id}/start` and `/stop` from `ledger.yaml`'s `planned` entries, ADMIN only; the request and event shapes are not written anywhere yet: the session drafts them from `ledger.yaml` and the design §3.8 and asks Alex before building. Console match control turns on (`LEDGER_MATCH_CONTROL_ENABLED=true` default) when it lands |
| Case `hexes` (W2 item) | `fairplay-detector` adds `hexes` to `SuspicionRaised`: the distinct res-9 cells of the case's evidence positions, at most 30, most recent first; the field already exists in `tools.json` and `arena-query` |
| `alert` `CAPTURE_REVERTED` (W2 item) | The gateway reads `CaptureReverted` on `game.events.v1` (`cc-gateway-notify`) and sends `{type:"alert", kind:"CAPTURE_REVERTED", h3, owner: ownerTeam, ownerVersion}` to every socket whose cell is that hex or one of its 6 neighbours, as the W5 draft in `PlayAlert.schema.json` and the mock already do |
| Moderation queue fields | As the takeover's section 3: rule `rule`, `parameter`, `newValue`, `zone`; mask hex count and `reason`; weight hex count, `weight`, `until`; hold player and minutes; every row type, created time, rationale, evidence, detector quality |
| OpenAPI check | `npx @redocly/cli lint` on every file in `contracts/openapi/` and `contracts/asyncapi/`. W4's, W5's and the Q12 items' errors fixed; other errors listed to their owner |
| Mobile data | `cloudflared tunnel --url http://localhost:<port>` for 8081, 8082, 8085; the three `https://…trycloudflare.com` URLs (`wss://` for the gateway) go in `mobile/.env.demo`; quick-tunnel URLs change at each start, so the APK for the mobile-data run is built after the tunnels are up |
| Demo APK | `cd mobile/android && ./gradlew assembleRelease` with the debug keystore; config from `mobile/.env.demo`; the APK file stays out of git |
| Final report | `alex/w4/final-report.md`: each row of the design's Phase 5 compliance matrix with where it is met, its evidence (test, verify output, PR) and its status; W2's precision and recall and W3's load numbers quoted from their glossaries, or listed as missing; Keycloak in the app (Q14) and the old-town circle (Q11) noted |
| Redpanda walkthrough | `alex/w4/redpanda-walkthrough.md`: for each Kafka moment of the demo script, the topic, the key, the record to open, in order |
| Demo script and slides | `alex/demo/demo-script.md` (the §4.6 minutes, who does what, which screen); a Google Slides deck built from it through the Google Slides connector, its link in the glossary |

## 4. Checklist

Order: WK4-0 first. Then four tracks in parallel:

- **W1/W2 items** (`w5/week-4-w1-w2`): WK4-14, WK4-15. First, because WK4-8.b and the demo test against them.
- **Agent** (`w5/week-4-agent`): WK4-1.a, WK4-2, WK4-4.
- **W4** (`w4-week-4`): WK4-1.b, WK4-3, WK4-5, WK4-8, WK4-9.
- **Mobile** (mobile worktree): WK4-6, WK4-7.

`alex-agent` runs one task at a time across the Java tracks; when two are ready, W1/W2 items go first. `alex-tests` runs each tests subtask right after its build subtask. Docs (WK4-10, WK4-11, WK4-12) once the build tasks are merged. Then the freeze, Alex's checks (WK4-13) and WK4-last.

### WK4-0 Preflight (this session)

- [ ] `git status`, `git pull`; the prompt PR is merged; create the four branches and the mobile worktree; `npm ci` in its `mobile/`.
- [ ] Update the three subagent files for Week 4: documents (this prompt instead of the Week 3 one; plan Week 4; `plan/W1-ledger.md`, `plan/W2-edge-fairplay.md`, `fairplay/README.md`, `gateway/README.md`), scope (`alex-agent`: add `query/**`, `mcp/**` and, for WK4-14 and WK4-15 only, the `ledger/`, `gateway/`, `fairplay/` files those tasks list; `alex-tests`: their `src/test/**`), approved libraries (`spring-kafka`), and remove the "Week 3 is Week 3" exclusions. Commit them on `w5/week-4-agent`. **Then Alex restarts the session** before the first agent task (the Agent tool loads subagent files at start).
- [ ] Install `cloudflared` (Alex's go, Q7), with `winget install --id Cloudflare.cloudflared`; `cloudflared --version`.
- [ ] Toolchain as Week 3, and `docker info`. If one fails, stop and tell Alex.
- [ ] Baseline, summary lines recorded: `./mvnw -B verify` in `agent/`, `agent-mock-mcp/`, `query/`, `mcp/`, `ledger/`, `gateway/`, `fairplay/`; `npm test` and `npm run build` in `web/`; `npm run typecheck`, `npm test`, `npm run test:mock` in the mobile worktree; `make up` and every profile healthy.
- [ ] Re-check section 1 against the other glossaries and `git log origin/main`. Anything new since `ad3130b` is listed; if Ionut or Abud started one of the Q12 items, stop that item and ask Alex.
- [ ] Notes in `plan/W1-ledger.md` and `plan/W2-edge-fairplay.md` ("From W5/W4 (Week 4): Alex builds …" with the Q12 items) and `contracts/README.md`. Alex tells Ionut and Abud.
- Done when: baseline recorded, differences listed, subagent files and notes committed, session restarted.

### WK4-1 Week 3 leftovers

- [ ] **WK4-1.a.1** (`alex-agent`, `agent/src/main/**`): the Gemini empty level, as section 3. **WK4-1.a.2** (`alex-tests`): `emptyLevelIsReadAsNull`. Verify: `cd agent && ./mvnw -B verify`.
- [ ] **WK4-1.b.1** (`alex-agent`, `mcp/src/main/**`) and **WK4-1.b.2** (`alex-tests`): the `dedupeKey` rewrite removed, as section 3. Verify: `cd mcp && ./mvnw -B verify`; one `propose_case_dismissal` with key `dismiss:X@old_town:2026-12-05` on the running stack, and `GET :8085/v1/proposals` shows the key unchanged.

### WK4-2 Live capture-hold trigger (agent track)

- [ ] **WK4-2.a.1** (`alex-agent`): the trigger as section 3, `V3__trigger.sql`, compose env `AGENT_TRIGGER_ENABLED` and the Kafka bootstrap on the `agent` block; `agent.yaml` 0.4.0-draft with `trigger` on `Run`.
- [ ] **WK4-2.b.1** (`alex-tests`): `teleportMockSignalGivesOneHold`; `secondSignalSamePlayerSameDayGivesNone`; `speedSignalGivesNone`; `triggerOffGivesNone`; `triggerDoesNotTakeTheLease`. Testcontainers Redpanda, as the other lanes do.
- Verify: `cd agent && ./mvnw -B verify`; on the stack with `AGENT_TRIGGER_ENABLED=true`, `make up-bots N=100 BOTS_SCENARIO=night`, then `GET :8085/v1/proposals?status=APPLIED` lists a `CAPTURE_HOLD` for each of `night_0001` to `night_0007` within a minute of their cases.

### WK4-3 Agent dry run from the console (W4 track, this session)

- [ ] nginx `/agent/` and the panel as section 3; a `vitest` test for each state and for "Load saved run".
- Verify: `npm test`, `npm run build` in `web/`; on the stack, a click-through of the panel element by element (day field, Dry run, result, trace, Load saved run).

### WK4-4 Recorded agent run as demo fallback (agent track)

- [ ] **WK4-4.a** (session): `make demo-agent` as section 3.
- [ ] **WK4-4.b** (session, with Alex for the keys): one live dry run on the seeded night; its run JSON and trace saved as `alex/demo/agent-run/run.json` and `trace.json`.
- Verify: `make demo-agent DAY=<seeded day>` with every provider key empty: the run is `COMPLETED` with the Week 3 seeded-night proposals; the panel loads the saved run.

### WK4-5 Match recap in the console (W4 track)

- [ ] Alex confirms the proposed shape of section 3 ("Match recap (console)") before the build.
- [ ] **WK4-5.a.1** (`alex-agent`, `query/`) and **WK4-5.a.2** (`alex-tests`): `GET /v1/stats/recap`, `query.yaml` 0.3.0; an IT on fixture events checks each number.
- [ ] **WK4-5.b** (session, `web/`): the "Match recap" panel with its states and a `vitest` per state.
- Verify: `./mvnw -B verify` in `query/`; `npm test`, `npm run build` in `web/`; the panel on the seeded night, each number checked against `readdb` with one SQL query.

### WK4-6 Mobile polish and the handshake `traceparent` (mobile track)

- [ ] **WK4-6.a.1** (`alex-mobile`): the Q9 demo moments, each fix named in the report; the handshake `traceparent` as section 3.
- [ ] **WK4-6.b.1** (`alex-tests`): `handshakeCarriesTraceparent`, plus one test per fix that changes behaviour.
- [ ] **WK4-6.c** Alex reviews the app on a phone and lists the redesign adjustments they want; each becomes a WK4-6.c.n task for `alex-mobile` and `alex-tests`, built the same way. Nothing is redesigned before that list.
- Verify: `npm run typecheck && npm test && npm run test:mock`; on the real gateway (`--profile w2`), `docker compose logs presence-gateway` shows the phone's `traceparent`.

### WK4-7 Demo build and mobile data (mobile track, with Alex)

- [ ] The APK and the Expo Go route as section 3, with the steps in `alex/demo/phone-setup.md`.
- [ ] The three tunnels as section 3; `curl https://<ledger tunnel>/actuator/health` from outside the LAN (a phone on mobile data, or Alex's check).
- Verify: the APK installs on the Android phone and joins; the iPhone joins through Expo Go. The mobile-data run itself is Alex's (WK4-13.c).

### WK4-8 W4: proposal types in the console, zone overrides, match control (W4 track)

- [ ] **WK4-8.a** (session, `web/`): moderation queue fields as section 3, a `vitest` per proposal type.
- [ ] **WK4-8.b** (session, after WK4-14 is merged): compose `LEDGER_PROPOSAL_TYPES` all six; `tools/list` shows 6 propose tools; on the seeded night, approve the agent's `DETECTOR_RULE` in the console and check `GET :8084/v1/rules` shows `{"old_town":{"accuracyGateM":30.0}}`; approve a mask and a weight (filed by hand through `arena-mcp` if the night gives none) and check `hex.owners.v1` and the console map.
- [ ] **WK4-8.c.1** (`alex-agent`, `mcp/` and `agent/`) and **WK4-8.c.2** (`alex-tests`): zone overrides as section 3; `tools.json` updated.
- [ ] **WK4-8.d** (session): match control on, after WK4-14's match endpoints are merged; click-through of start and stop.
- Verify: `./mvnw -B verify` in `mcp/` and `agent/`; `npm test` in `web/`; the console click-through.

### WK4-9 W4: OpenAPI and AsyncAPI for every service (W4 track)

- [ ] Lint every file as section 3; fix W4's, W5's and the Q12 items' own; list the rest per owner in `contracts/README.md` (W2: `fairplay.yaml`, gateway REST; W3: anything the lint finds in `engine.yaml`; W1: what remains after WK4-14).
- [ ] Review `asyncapi/play.yaml` 1.0.0 (Abud; add `CAPTURE_REVERTED` from WK4-15) and `asyncapi/arena-query.yaml`; findings to the owner.
- [ ] The three W2 DLTs show in the console's Dead letters view (one poison record on each through `rpk`).
- Verify: the lint summary per file, pasted.

### WK4-10 Redpanda Console walkthrough (after the build tasks)

- [ ] `alex/w4/redpanda-walkthrough.md` as section 3, walked once on the running stack.

### WK4-11 Final report and compliance slide (after the build tasks)

- [ ] `alex/w4/final-report.md` as section 3; one compliance slide from it in the WK4-12 deck; sent to all lanes for review.

### WK4-12 Demo script and slides (after the build tasks)

- [ ] `alex/demo/demo-script.md` and the Google Slides deck as section 3, built on the design's §4.6 and the moments the other lanes give.

### WK4-13 Alex's own checks (do not mark done)

- **WK4-13.a** Real-phone walk: walking into a hex fills the ring (carried WK3-11.a; steps in `alex/week_2/phone-tests.md`).
- **WK4-13.b** Outdoor GPS test with Abud (carried WK3-11.b; hysteresis, risk 6). Record the hex change distance and the reported accuracy in the glossary.
- **WK4-13.c** The demo on campus Wi-Fi and on mobile data, both phones (the W5 done-when).
- **WK4-13.d** After the freeze: two full rehearsals, the compliance matrix check, the fix list.

### WK4-14 W1 items: proposal types and match start and stop (W1/W2 track, first)

- [ ] **WK4-14.a.1** (`alex-agent`, `ledger/src/main/**`, `contracts/openapi/ledger.yaml`, `contracts/schemas/ProposalEvent.schema.json`, `contracts/fixtures/proposal.events.v1/`): the three types as section 3, with the new Flyway migration.
- [ ] **WK4-14.a.2** (`alex-tests`, `ledger/src/test/**`): per type, created → approved → applied with its effect (`outcome` fields for the rule; `HexMasked` then `HexOwner` for the mask; `HexWeightChanged` then `HexOwner` with the weight for the weight); out-of-bounds bodies refused (400); a player token refused (403).
- [ ] **WK4-14.b** (session): the match start and stop draft of section 3 put to Alex. After Alex answers, **WK4-14.b.1** (`alex-agent`) and **WK4-14.b.2** (`alex-tests`) build and test them; `ledger.yaml` drops their `planned` mark.
- Verify: `cd ledger && ./mvnw -B verify`; `make replay-fixtures TOPIC=proposal.events.v1`.

### WK4-15 W2 items: case `hexes` and `alert` `CAPTURE_REVERTED` (W1/W2 track)

- [ ] **WK4-15.a.1** (`alex-agent`, `fairplay/src/main/**`, `fairplay/README.md`) and **WK4-15.a.2** (`alex-tests`, `fairplay/src/test/**`): `hexes` as section 3; `DetectorTopologyTest.caseCarriesTheHexesOfItsEvidence`, `hexesAreCappedAtThirty`.
- [ ] **WK4-15.b.1** (`alex-agent`, `gateway/src/main/**`, `gateway/README.md`, `contracts/asyncapi/play.yaml`) and **WK4-15.b.2** (`alex-tests`, `gateway/src/test/**`): the alert as section 3; `GatewayIT.captureRevertedAlertsFollowersOfTheHexOnly`.
- Verify: `./mvnw -B verify` in `fairplay/` and `gateway/`; on the stack, a seeded night then an approved sanction: `GET :8085/v1/cases/{id}` shows `hexes`; the agent's run files a `HEX_MASK` instead of skipping it with `no hexes`; the app on the real gateway shows "Capture reversed".

### WK4-last Integrate and hand over (before the freeze)

- [ ] Each branch rebased on `origin/main`; every verify command above re-run; `make down && make up` and all profiles healthy, each container inside its §3.13 budget.
- [ ] PRs in the order of section 0, each listing what was verified and what waits on Alex (WK4-13) or on another lane.
- [ ] `git worktree remove D:\CityConquest-w5-mobile` after the mobile PR is open.
- [ ] Glossary complete: every ID under Done or Blocked, with the reason.

## 5. Report

After each ID, one line in the glossary's Done table: `<ID> done | verify: <command> → <summary line> | commit: <sha>`. At the end of the block:

- **Blocked:** the question and your recommendation, one line each.
- **Waiting on other lanes:** W2 (`fairplay.yaml`, gateway REST, precision and recall, H12, the classifier decision), W3 (load report numbers, Week 3 hazard tests), and anything Ionut or Abud asked to change in the Q12 items.
- **Checks for Alex:** WK4-6.c, WK4-13, and anything this machine could not run.

## 6. Exit for Week 4

- The agent runs on the seeded night from the console (dry run) and from `make demo-agent` with no network; a saved live run is there if all else fails.
- With the trigger on, a teleport-mock case gets a capture hold within a minute, once per player per day.
- Every propose tool is offered, approved in the console, and takes effect: the detector applies the rule, the map shows the mask and the weight.
- A suspicion case carries its `hexes`; a reverted capture shows "Capture reversed" on a phone on the real gateway.
- The console shows the match recap and starts and stops a match.
- Every OpenAPI and AsyncAPI file lints, or each error is listed with its owner.
- The final report, the compliance slide, the Redpanda walkthrough, the demo script and the Google Slides deck exist and are reviewed by the team.
- Both phones join the demo on campus Wi-Fi and on mobile data (Alex's check).
- `alex/GLOSSARY.md` matches the state of the branches.
