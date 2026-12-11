# CityConquest: Implementation Plan (5 people, 4 weeks)

Source: `C-CityConquest-design.pdf` (section numbers like §3.4 refer to it).
The PDF plans 8 weeks. This plan compresses it to **4 weeks** by keeping the MVP scope the PDF defines (§4.4), pulling the stretch items in only where they are cheap, and removing waiting between people (see "How we avoid blocking each other").

> **Status: DRAFT.** Workstreams are labelled **W1 to W5**. W1 is assigned to Ionut, W2 to Abud, W3 to Fabi and W5 to Alex; W4 has no owner in this table yet. Fill the "Owner" line below once we agree.
> The default split follows the PDF's M1 to M5 ownership (§4.1), because it already balances the load and gives each person one primary service.

| Workstream | Owner (TBD) | Primary services | Secondary duty |
|---|---|---|---|
| **W1 Ledger** | Ionut | `game-ledger` (captures, fencing, points, sanctions, proposals, outbox) | docker compose base, Keycloak, CI |
| **W2 Edge + Fair-play** | Abud | `presence-gateway` (Vert.x, H3, hysteresis), `fairplay-detector` (Kafka Streams, ONNX) | offline classifier notebook |
| **W3 Engine + Bots** | Fabi | `zone-engine` (Pekko HexActors), `bot-swarm` with labelled cheaters | load and chaos tests H1 to H15 |
| **W4 Read side + Console** | Capa; from Week 3 Day 1, Alex (takeover, `alex/week_3/w4_takeover_prompt.md`) | `arena-query` (WebFlux, Redis), web console, `arena-mcp` | OpenAPI and AsyncAPI quality |
| **W5 Mobile + Agent** | Alex | React Native app, `fair-play steward` agent, match recap | LLM provider chain, demo fallback |

Per-person views (tasks, contracts, dependencies, hazard tests for one workstream): [W1](plan/W1-ledger.md), [W2](plan/W2-edge-fairplay.md), [W3](plan/W3-engine-bots.md), [W4](plan/W4-readside-console.md), [W5](plan/W5-mobile-agent.md). This file stays the source of truth.

---

## 1. Scope

**Must ship (MVP, §4.4):**
- 3 teams, one capture rule, points per minute.
- Gateway, engine, ledger, read side, mobile app, console.
- Fair-play rule checks (teleport, speed, mock flag, steps vs distance).
- MCP server with 5 read tools and 6 propose tools; the agent with a rule-only fallback and an LLM path.
- Moderation queue: approve/reject proposals, sanctions applied through the ledger.
- 2,000-bot load test with the H1 to H15 hazard tests.

**Included but first to cut if we slip (the "cut line", see section 6):**
ONNX classifier, match recap, bonus events, remaining propose tools (mask, weight, rule), Grafana dashboards.

**Out of scope (PDF stretch):** cluster sharding across 2 nodes, match replay timeline, push alerts, seasons and team abilities.

---

## 2. How we avoid blocking each other

The rule: **nobody waits for another person's service to exist.** Four things make that work.

1. **Contracts on Day 1 to 2, everyone together (about 4 hours).** We freeze v1 of every schema in a `contracts/` folder before anyone builds services:
   - `PlayerPosition` frame and `presence.pings.v1` (W2)
   - `HexProgress` and `hex.progress.v1` (W3 with W2)
   - `CaptureCompleted`, `ResyncHex`, `game.commands.v1`, `game.events.v1`, `hex.owners.v1`, region key (W1 with W3)
   - `SuspicionRaised`, `fairplay.signals.v1` (W2)
   - `proposal.events.v1` and proposal payloads (W1 with W4/W5)
   - OpenAPI drafts for ledger, query, engine, fairplay, agent; AsyncAPI for `/play` WebSocket
   - MCP tool schemas (W4 with W5); Keycloak roles (W1)
   - Changes after freeze go through a short PR labelled `contract-change` that all affected owners approve.
2. **Fixtures instead of dependencies.** `contracts/fixtures/` holds sample JSON for every message. A small `make replay-fixtures` script publishes them to Redpanda. Consumers build and test against fixtures from Day 2; producers are swapped in when ready.
3. **Stubs for the first week.** Each owner ships a stub of their service early, in this order:
   - W1: ledger accepts any `CaptureCompleted` and emits `HexCaptured` (no checks yet).
   - W2: gateway echoes a fake hex update to connected sockets.
   - W4: query serves canned hex states.
   - W3 bots can already drive the stub gateway.
4. **One shared environment from Day 2.** W1 delivers `make up` (Redpanda, Postgres x2, Redis) on Day 2. Keycloak is the only part that can arrive later; until then services accept a dev token flag (`AUTH=dev`).

**Dependency map (who needs what, and the unblock):**

| Needs | From | Unblocked by |
|---|---|---|
| Phone shows hexes | W4 `arena-query` | W4 canned hex endpoint on Day 3 |
| Engine receives positions | W2 gateway | fixtures in `presence.pings.v1`, then bots |
| Ledger receives captures | W3 engine | fixtures in `game.commands.v1` |
| Fair-play needs labelled data | W3 bots | W2 uses fixture traces for cheat patterns until bots exist |
| MCP read tools need cases | W2 detector, W4 query | seeded `suspicion_case` rows (W4) |
| Agent needs MCP | W4 | W5 builds against the MCP tool schema with a mock MCP server |
| Moderation queue needs proposals | W1 | seeded proposals by W4 |
| Agent's hex mask needs the hexes behind a case (added by W5, Week 3) | W2 detector emits `hexes` on `SuspicionRaised`, W4 projects and serves it | W5 draft: optional `hexes` on a `list_suspicion_cases` case (`contracts/mcp/tools.json`); until it lands the agent skips the mask |
| Agent needs the known false-positive zones (added by W5, Week 3) | W4 `arena_read.false_positive_zone` | `make load-zones` (W5; W4 and W1 agreed, Week 3 Day 1): `old_town` → `[ACCURACY]`, `tram_corridor` → `[SPEED, STEPS]` |

---

## 3. Week-by-week plan

Each week ends with a **demo checkpoint**: one thing runs end to end on `make up`, shown to the whole team on Friday.

### Week 1: Foundations and the first vertical slice
**Goal / checkpoint:** *A hex flips on a phone.* Positions go phone to gateway to engine to ledger to query to phone, with simplified logic.

| | Tasks | Done when |
|---|---|---|
| **W1 Ledger** | Day 1-2: contracts workshop lead; repo layout, `make up`, compose (Redpanda, gamedb, readdb, Redis), CI build. Day 3-5: Flyway schema for §3.7 tables; `POST /v1/players`, `GET /v1/players/me`; `game.commands.v1` listener (12 threads, keyed by region); `CaptureCompleted` to `UPDATE hex ... owner_version` check; outbox table and relay publishing `game.events.v1` and compacted `hex.owners.v1`; `processed_command` dedup. | A fixture `CaptureCompleted` produces `HexCaptured` in Redpanda Console; duplicate is ignored. |
| **W2 Edge + Fair-play** | Vert.x 5 `/play` WebSocket (hello/resume with `deviceSeq`), H3 mapping with `com.uber:h3`, rate limit, publish `presence.pings.v1` keyed by player; malformed frames to `presence.pings.dlt`. Hysteresis (15 m or 2 consecutive positions). **Spike:** Kafka Streams with `TopologyTestDriver` (one windowed speed feature). | Fake client sends positions and they appear on the topic; border-jitter unit test passes. |
| **W3 Engine + Bots** | Pekko Typed spike; `HexActor` (presence map, tick every 1 s, tug-of-war v1, deterministic tie-break); consume `presence.pings.v1`, emit `hex.progress.v1` and `CaptureCompleted`; bounded mailbox keeping newest position per player. Bot swarm v0: 50 bots on virtual threads, simple OSM path walk, WebSocket client. | 50 bots in one hex produce one capture command; ActorTestKit tests for tick and tie-break. |
| **W4 Read side + Console** | `arena-query` skeleton: consume `hex.owners.v1` and `hex.progress.v1` into Redis hashes; `GET /v1/hexes?bbox&res=9`; SSE `/v1/stream/console`. Web console: MapLibre with H3 layer coloured by owner. MCP tool list and schemas drafted with W5. | Console shows hexes recolouring from fixtures, then from real events. |
| **W5 Mobile + Agent** | Expo project, location permission, map with `react-native-maps` polygons, `h3-js` cells around you, position sending every 2 s over the WebSocket, capture ring screen. Pick the agent framework skeleton (Spring AI `ChatClient`) with a mock MCP server. | On the Android emulator, a scripted GPS route into a hex fills the ring (via the stub or real gateway). |

### Week 2: Full MVP behaviour
**Goal / checkpoint:** *Teams score points, leaderboards update live, and fair-play flags a cheating bot.* MVP feature-complete by end of week.

| | Tasks | Done when |
|---|---|---|
| **W1 Ledger** | Team points minute job (`AwardTeamPoints`); `TeamPointsAwarded` events; `sanctionVersion` on players; `POST /v1/proposals`, approve/reject with CAS (PENDING to APPROVED); sanction insert + `PlayerSanctioned` event; `capture_hold` auto-approve within bounds; Keycloak realm (PLAYER, MODERATOR, ADMIN) and token validation on all endpoints. | Approving a proposal creates sanctions and bumps `sanction_version`; Keycloak tokens work. |
| **W2 Edge + Fair-play** | Gateway fan-out: subscribe to `hex.progress.v1` / `game.events.v1`, per-connection write queues with conflation (latest per hex). Kafka Streams detector: 30-min per-player windows, features (speed, acceleration, jump distance, accuracy, step vs distance, mock flag), rule hits, `SuspicionRaised` to `fairplay.signals.v1`. Standby replica config. | Teleport bot yields `SuspicionRaised` within seconds; slow-socket test keeps heap flat. |
| **W3 Engine + Bots** | Passivation after 5 min idle; engine re-sync from `hex.owners.v1` on start; handle `CaptureRejected` and `CaptureReverted`; bots to 500 with OSM walking paths, 5% labelled cheaters (teleport, speed, mock flag) with ground-truth labels file; chaos mode v1 (duplicate and replay positions). | 500 bots run for 10 min; cheat labels are written; engine restarts without double capture. |
| **W4 Read side + Console** | Redis sorted sets for team/player leaderboards; `capture_history`, `hex_dominance_daily`; `suspicion_case` and `player_daily` read models from signals and pings; DLQ mirror; `detector_quality` model (precision/recall vs labels); console panels: leaderboards, cases list, DLQ viewer. `arena-mcp` with 5 read tools, OAuth scopes. | Leaderboard and cases visible in console; MCP read tools return real data. |
| **W5 Mobile + Agent** | Team screen (points, top hexes, alerts), profile screen, safety screen at >20 km/h, offline "disconnected" banner, reconnect with jitter backoff and `deviceSeq` resume, pedometer steps with positions; join screen (handle, team) and tab navigation; the map follows the player. Agent v0: rule-only loop (gather, pre-group in Java, validate, act) calling MCP tools; `dedupe_key`, run lease, `agentdb` runs and steps. | App survives airplane-mode toggle; on a real phone, walking into a hex fills the ring (moved from Week 1); rule-only agent files proposals against seeded cases. |

### Week 3: Concurrency hardening, safety, and the agent
**Goal / checkpoint:** *Every hazard H1 to H15 has a passing test, and the agent proposes sanctions that a moderator approves in the console.*

| | Tasks | Done when |
|---|---|---|
| **W1 Ledger** | Fencing by `sanctionVersion` and the revert saga (recompute without sanctioned players, `CaptureReverted`); `ResyncHex`; `GET /internal/hexes/{h3}`; `HexMasked`, `HexWeightChanged` events; `OutboxCrashIT` (kill after commit, every event published once); H2, H3, H9, H11 tests. | H2, H3, H9, H11 tests green. |
| **W2 Edge + Fair-play** | Admission control (token bucket, 200 connects/s), alerts to players on sanction ("warned"); reconnect storm test (H7), slow client test (H8), clock-skew test (H13); poison message to DLT with backoff (H14); AsyncAPI doc finished. Detector: rules table at `GET /v1/rules`, accuracy gate for known noisy zones. | H4, H7, H8, H13, H14 green. |
| **W3 Engine + Bots** | Hot-hex test (400 bots, tick p99 under 20 ms); H1 (500 runs, one owner per completion); H5 (replay 60 s on reconnect); chaos mode v2 (10% duplicates, 1 poison message/min); bot swarm to 2,000; Gatling for HTTP. jqwik property tests on tug-of-war. | H1, H5, H6 green; 2,000 bots connect. |
| **W4 Read side + Console** | Leaderboard rebuild with atomic `RENAME` (H10); proposals inbox and moderation queue (approve/reject buttons, evidence, detector quality next to each proposal); match control (start/stop) UI; `proposal_view`; propose tools in MCP: `propose_sanction`, `propose_case_dismissal` (guards: schema, evidence verified, bounds, at most 10 per run). | A moderator approves a proposal from the console and the ledger applies it. |
| **W5 Mobile + Agent** | Agent LLM path: Spring AI diagnose step returning structured JSON per cluster, Java validator (two independent signals or score of at least 0.95, no duplicates, no repeats of rejections within 14 days), max 8 proposals; provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1; trace logging. Mobile: "capture reversed" banner, sanction/warning on profile; the client reconnect policy W2's H7 needs; Retry look on Team and Profile, the mock sends `contested`. Carried from Week 2: on a real phone, walking into a hex fills the ring; outdoor GPS test with W2. | Agent run on a seeded night produces the proposals from the PDF sample (§3.10); a simulated 429 falls back and finishes (H15). |

### Week 4: Stretch, integration, load, and demo
**Goal / checkpoint:** *Five-minute demo (§4.6) runs twice in a row on the demo machine.*

| | Tasks | Done when |
|---|---|---|
| **W1 Ledger** | Remaining sanction levels and proposal types (`propose_hex_mask`, `propose_hex_weight`, rule change) applied end to end; `capture_hold` hardening; GDPR: account delete, raw positions retention 6 h job (coordinate with W2); bug fixes; compose healthchecks and Docker secrets; README for ledger. | Moderator approvals of every proposal type take effect. |
| **W2 Edge + Fair-play** | **Cut line item:** train gradient-boosted classifier in the Python notebook on bot labels, export ONNX, run ONNX Runtime in the stream; H12 (kill one Streams instance, detection resumes within 10 s); precision/recall numbers for the report. | Classifier beats rules-only on recall at equal precision, or we drop it and keep rules (decision at Day 3). |
| **W3 Engine + Bots** | Final load tests: city load, hot hex, reconnect storm, chaos; capture dashboard numbers (`double_capture_total`, tick p99, consumer lag); Prometheus/Grafana profile; demo data seeding (the "seeded night"); tune bot counts for the demo machine. | Load report with all scenarios passing and screenshots. |
| **W4 Read side + Console** | Remaining propose tools (mask, weight, rule, capture hold) in MCP; `get_hex_dominance`; dominance stats endpoint; console polish; final OpenAPI for all services; Redpanda Console topic walkthrough prepared. | OpenAPI validates for every HTTP service. |
| **W5 Mobile + Agent** | **Cut line item:** match recap from computed stats. Live capture-hold trigger from `SuspicionRaised`. Agent dry-run endpoint; recorded agent run as demo fallback; mobile polish; build a demo APK/Expo link; write demo script slides. | Live demo with phones works on campus Wi-Fi and mobile data. |
| **Everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

> From W1 (Week 4), for everyone: W1's Week 4 is on `main` since PR #43. Start the stack with `make up` once after you pull: passwords and LLM keys now reach the containers as Docker secrets, and `make up` adds the keys missing from your `.env`. With a plain `docker compose up`, a missing key stops its container. What changes for your lane is in your plan, under "From W1 (Week 4)": [W2](plan/W2-edge-fairplay.md), [W3](plan/W3-engine-bots.md), [W4](plan/W4-readside-console.md), [W5](plan/W5-mobile-agent.md).

> From W3 (Week 4), for everyone: the load report is [fabi/load-report.md](fabi/load-report.md). City load, hot hex, reconnect storm and chaos pass with 2,000 bots on the full demo stack, except arena-query's `cc-query-live` lag (W4). New: `make up-obs` (Prometheus and the Grafana capture dashboard, design §3.13 profile `obs`; `.env` gains `GRAFANA_ADMIN_PASSWORD`, which `make` adds), and `make up-city` / `make up-race` for the demo's 2,000 bots. What concerns your lane is in your plan, under "From W3 (Week 4)".

---

## 4. Shared responsibilities (rotate or split)

| Item | Who | When |
|---|---|---|
| Contracts workshop | all | Day 1-2 |
| `make up`, compose, CI | W1 | Day 2, then maintenance |
| Keycloak realm | W1 | Week 2 |
| Structured JSON logs with `traceparent` across gateway, engine, ledger | each owner for their service | Week 3 |
| OpenAPI / AsyncAPI docs | each owner for their service; W4 reviews | Weeks 1-4, final check Week 4 |
| Daily 15-minute standup | all | every day, blockers first |
| Friday integration demo | all | end of each week |
| Final report / compliance slide | W4 writes, all review | Week 4 |
| Outdoor GPS test on campus (hysteresis tuning, risk 6) | W2 + W5 | Week 2 |

---

## 5. Definition of done (per service)

- Runs under `make up` with a healthcheck, within the memory budget in §3.13.
- Unit tests plus its Testcontainers integration test pass in CI.
- HTTP API documented in OpenAPI (gateway WebSocket in AsyncAPI).
- Its hazard tests (H1 to H15) pass and are listed in the README.
- Consumers are idempotent (`commandId`, `deviceSeq`, `version` gates) and failing messages go to a DLT.
- No service except `game-ledger` writes `gamedb`.

---

## 6. Risks and the cut line

| Risk | Mitigation |
|---|---|
| Pekko or Kafka Streams new to the team | Week-1 spikes (W3, W2). Fallback for Pekko: single-thread executor per region. Rules before ML. |
| 4 weeks is half the PDF's plan | Contracts and stubs on Day 1 to 3; MVP feature-complete end of Week 2; no new features after Week 4 Day 4. |
| One person falls behind and blocks others | Stubs and fixtures (section 2); daily standup; the person who finishes early picks up from the "help queue" below. |
| Real phone GPS worse than bots | Outdoor test in Week 2. |
| LLM quota | Provider chain, rule-only mode, recorded run. |
| Laptop memory | 500 bots locally, 2,000 only on the demo machine. |

**Cut line, in order, if we slip (cut from the top first):**
1. Grafana dashboards beyond a minimal one
2. Match recap
3. ONNX classifier (keep rule checks)
4. Propose tools for mask, weight, detector rule (keep sanction and dismissal)
5. Live capture-hold trigger

**Help queue (for whoever finishes early):** extra unit/property tests, OpenAPI examples, README and run instructions, demo seed data, console polish, outdoor test route.

---

## 7. Open points to discuss before assigning names

1. Skills: the PDF assumes one React person (W4 console), one React Native person (W5), one or two with ML (W2 classifier). Who fits where?
2. W1 and W3 carry the most distributed-systems risk (the ledger's fencing/saga and the Pekko engine). Do we want to pair each of them with a backup?
3. Week 1 has the heaviest cross-team coordination; are we fine with a half-day together on Day 1 to 2?
4. Demo machine (32 GB) and phones: who owns them and the campus test?

---

## 8. Notes for W2 and W3 from W4's delivery

Added on Day 4 of Week 1 (Thursday 19 November 2026). W2 and W3 have not started. W4 (Capa) has pushed `arena-query`, `arena-mcp` and the web console on branch `w4` (PR #17, not merged yet), and `arena-query` already consumes topics that W2 and W3 will produce. Build the producers to match the fields below, or change them together with W4 in a PR labelled `contract-change` (section 2). W4's side is written up in `contracts/asyncapi/arena-query.yaml`. A record that fails these checks goes to `<topic>.cc-query.dlt` and shows in the console's Dead letters view.

### W2 Edge + Fair-play

| Item | What W4 expects | What W2 does |
|---|---|---|
| `presence.pings.v1` (group `cc-query-live`) | Required: `playerId`, `deviceSeq` (integer, at least 0), `h3` (resolution 9). Optional: `deviceTs` (ISO-8601), `speedKmh`, `accuracyM`, `distanceM` (0 to 1,000,000), `jump` (boolean), `sessionId`. Deduplicated on `playerId:sessionId:deviceSeq`, with `deviceTs` in place of `sessionId` when it is missing | Use the `/play` names `speedKmh` and `accuracyM` (`contracts/topics.md` says "accuracy, speed"). Send `sessionId` if `deviceSeq` restarts on reconnect. Without `distanceM`, W4 estimates distance from H3 centres; `jump` feeds the jump count of `get_player_movement_summary` |
| `fairplay.signals.v1` `SuspicionRaised` (group `cc-query-cases`) | Required: `caseId`, `playerId`, `ruleHits` (strings, at most 100), `evidenceIds` (strings, at most 200), `modelScore` (0 to 1). Optional: `occurredAt`, `day` (UTC `YYYY-MM-DD`, else taken from `occurredAt`), `featureSummary` (text) or `features` (object, shown as text), `aggregateVersion` (integer; a higher one replaces the case) | Emit `caseId` and `evidenceIds` (neither is named in `contracts/topics.md`). A case with no `evidenceIds` cannot back a proposal: `arena-mcp` refuses it |
| Known noisy zones (W2 Week 3 accuracy gate) | The MCP tool `get_known_false_positive_zones` reads table `arena_read.false_positive_zone` (`zone`, `rules` as a JSON array) in `readdb`. Nothing fills it yet | Agree with W4 who fills it from W2's zone list |
| Detector quality (W4 Week 2) | Precision and recall compare W2's cases with W3's labels: any case for a player on a UTC day counts as a flag | None; the precision and recall W2 reports in Week 4 can come from here |
| `presence.pings.dlt` | `arena-query` reads every topic ending in `.dlt`, so W2's dead letters appear in the console | None |

### W3 Engine + Bots

| Item | What W4 expects | What W3 does |
|---|---|---|
| `hex.progress.v1` (group `cc-query-tiles`) | Required: `h3` (resolution 9), `progress` with `RED`, `BLUE` and `GREEN` numbers from 0 to 100, `contested` (boolean). Optional: `version` (integer; without it the Kafka offset is used, which relies on the region key), `ownerVersion` (integer; when present, the progress is shown only while it equals the hex's current owner version), `occurredAt`. Progress older than 1 hour is hidden, and stored progress is deleted after 1 day | `contracts/schemas/` has no `HexProgress` schema yet (only the `/play` frame). Add it with W2 and W4 and keep these names, or change them through `contract-change` |
| Ground-truth cheat labels (W3 Week 2) | `detector_quality` reads table `arena_read.detector_label` in `readdb`: `day` (UTC date), `player_id`, `cheating` (boolean), one row per player and day | Done in Week 2: `make load-labels` loads W3's `bots/labels/labels.csv` (`day,player_id,cheating,pattern`) into it, replacing rows of the same day and player; arena-query creates the table |
| Demo seed data, the "seeded night" (W3 Week 2; demo tuning Week 4) | The console and `arena-mcp` show only what `arena-query` projected from Kafka | Seed by publishing to the topics (for example with `make replay-fixtures`), not by writing to `readdb`. Labels and noisy zones are the exception: they are `readdb` tables. Done in Week 2 this way: `make up-bots BOTS_SCENARIO=night` publishes positions to `presence.pings.v1` (or through the gateway with `BOTS_SINK=ws`), and only the labels go to `readdb` (`make load-labels`) Demo tuning done in Week 4: `make up-city` and `make up-race` (2,000 bots through the gateway, `fabi/load-report.md`) |
| `GET /v1/hexes` | Returns at most 400 active hexes per viewport, and only hexes that have had an event | None |
