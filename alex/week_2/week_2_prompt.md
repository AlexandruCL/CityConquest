# Prompt: Alex's Week 2 (W5 Mobile + Agent, CityConquest)

**Status: prompt completed and checked against `IMPLEMENTATION_PLAN.md` on Day 1, Thursday 26 November 2026. Approved by Alex on Day 1; implementation started Day 1.**

You are implementing Alex's part of Week 2 (Day 1 to Day 3, Thursday 26 to Saturday 28 November 2026) in this repository. Follow the checklist in section 3 in order, except where it says agent tasks run in parallel. Tick a box only after its verify command has run and passed.

Goal from the plan: *Teams score points, leaderboards update live, and fair-play flags a cheating bot. MVP feature-complete by end of week.*

Done when, for this lane: *App survives airplane-mode toggle; on a real phone, walking into a hex fills the ring (moved from Week 1); rule-only agent files proposals against seeded cases.*

Words used in this file:

- **Alex** is the owner. Their lane is **W5 Mobile + Agent**: the React Native app, the `fair-play steward` agent and the match recap, with the LLM provider chain and the demo fallback as the secondary duty.
- **Day n** is a working day of this block. Day 1 is Thursday 26 November 2026, Day 3 is Saturday 28 November 2026. The plan's Week 2 is Monday 23 to Friday 27 November; Alex moved this block to finish before Sunday 29 November (see section 1).
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `D:\CityConquest\C-CityConquest-design.pdf`. Read it with `pdftotext -raw C-CityConquest-design.pdf <scratch file>`.
- IDs: `WK2-4` is a task, `WK2-4.a` a subtask, `WK2-4.a.1` an agent task.

## 0. Ground rules

- **Alex takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Alex, with your recommendation. Nothing uses the recommendation until Alex answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask.
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **The block ends on Day 3 (Saturday 28 November).** Each task carries its day budget. When a task has used its budget and is not done, stop and tell Alex: carrying on, cutting (the cut order in section 1) or moving it is their decision.
- **Contract first.** `contracts/` holds the schemas, fixtures, topic table, OpenAPI files and tool schemas. It is not frozen yet (`contracts/README.md`, "Status: DRAFT, not frozen", checked Day 1): the files this prompt writes there are drafts for the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Alex, who takes it to the team.
- **Nobody waits for another person's service.** When another lane's service has not landed, work against its fixtures (`make replay-fixtures`), its stub or a mock built from the contract.
- **No service except `game-ledger` writes `gamedb`.** The agent writes only `agentdb`.
- **Week 2 is Week 2.** These belong to later weeks and are not built now: the LLM diagnose step, the Java validator's 14-day rejection check against ledger outcomes, the provider chain, temperature settings beyond the existing one, trace logging and `GET /v1/runs/{id}/trace` (Week 3); the nightly 04:00 schedule and the `SuspicionRaised` mini-run (`cc-agent-trigger`, live capture hold, Week 4); the "capture reversed" banner and sanctions on the profile (Week 3); match recap, demo APK and slides (Week 4); Keycloak and PKCE in the app.
- Auth: Keycloak has not landed (W1's Week 2 work is not on `main`, checked Day 1). Services run with `AUTH=dev` and `Authorization: Bearer dev-<playerId>`; the agent sends `MCP_AUTH_TOKEN` to the MCP server.
- No library beyond the design's stack without Alex's approval. Approved: everything approved in Week 1 (`alex/GLOSSARY.md`, Decisions, Day 1); and for this block (Alex, W2 D1): `@react-navigation/native` 7.x, `@react-navigation/bottom-tabs` 7.x with their peers `react-native-screens` and `react-native-safe-area-context`, `@react-native-async-storage/async-storage`, `expo-sensors`, each installed with `npx expo install` so the version matches SDK 58; in `agent/`, the Postgres stack the ledger already uses (`spring-boot-starter-jdbc`, `spring-boot-starter-flyway`, `flyway-database-postgresql`, `postgresql`, and in test scope `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-postgresql`, with the versions the Spring Boot parent manages).
- Nothing is installed on this machine by an agent. `npx expo install` and `npm install` inside `mobile/` for approved libraries are part of the tasks. If a tool is missing, stop and tell Alex.
- No secrets in git, in a container image or in an app bundle. `.env` stays out of git; `.env.example` is committed with dev values only.
- Work on branch `w5/week-2`, created from `origin/main` (`0a23e1e` on Day 1). It holds every task of this block, including `alex/`, the plan update and the subagent-independent files. One PR to `main` at the end. Open it only after the verify commands pass and CI is green. Alex merges; this session never merges into `main`. `main` is the team's: a broken `main` blocks five people.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Mobile: a check that needs a real phone, GPS or a mobile network is Alex's. Do not mark it done from an emulator or a unit test. Service addresses come from app config, never from a hard-coded host.
- Agent: the agent only proposes. A moderator approves and the ledger applies. LLM provider keys live in `.env` on the service side; this block has none. Tests and day-to-day runs use the mock MCP server; no LLM is called in this block (rule-only).
- Service lane: `agent` and `agent-mock-mcp` run under `docker compose --profile w5` with a healthcheck inside 300 MB each (design §3.13).
- Write in `alex/` only. Other members' folders are read-only.
- **Keep `alex/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Alex a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.

## 1. Current state (checked on Day 1, Thursday 26 November 2026)

- **Week 1 left:** every ID done except WK1-1.c (the contracts workshop, Alex's own; still in Blocked). All W5 Week 1 work is on `main` through PRs #13 to #16. Carried into this block by Alex: the map follows the player; the drawing glitch (cells with a coloured stroke and no fill after "Retry" plus a cell change, `alex/GLOSSARY.md` Changes WK1-5.a) is found and fixed.
- **`main`:** `0a23e1e` ("added week1_summary"). No open PRs. The last five `build` runs are green, the last on `main` for `0a23e1e`.
- **Merged from other lanes since Week 1:** W4 `arena-query`, web console and `arena-mcp` (#17); W3 `zone-engine` and `bot-swarm` (#18); W2 `presence-gateway` with `/play`, hysteresis and `presence.pings.v1` (#19).
- **What exists that this block builds on:**
  - `mobile/`: Expo SDK 58 app. `App.tsx` (permission gate), `src/screens/PlayScreen.tsx` (map, cells, ring panel), `src/gateway.ts` (`connectGateway`: `hello` with `lastDeviceSeq: 0`, fixed 5 s retry, `deviceSeq` from 1 per call, `steps: 0`), `src/api.ts` (`fetchHexes`, bearer `dev-<playerId>`), `src/config.ts` (reads `EXPO_PUBLIC_GATEWAY_WS_URL`, `EXPO_PUBLIC_QUERY_URL`, `EXPO_PUBLIC_PLAYER_ID`, `EXPO_PUBLIC_TEAM_ID`), `src/hexes.ts`, `src/teams.ts`, `src/types.ts`, `src/components/CaptureRing.tsx`, `src/components/PermissionScreen.tsx`; `dev/mock-gateway.mjs` (`/play` on 8082, `GET /v1/hexes` on 8085), `dev/walk.mjs`. Scripts: `start`, `android`, `typecheck`, `test`, `mock`, `walk`, `test:mock`. 31 Jest tests and 6 mock tests.
  - `agent/` (`fairplay-steward`, port 8091): `RunController` (`POST /v1/runs` dry run only, counts `list_suspicion_cases`; `GET /v1/runs/{id}` from an in-memory map), `CannedChatModel`, `AgentApplication` (W4 added the `McpSyncHttpClientRequestCustomizer` sending `Authorization: Bearer $MCP_AUTH_TOKEN`). Tests: `AgentRunIT` (7, stub MCP server in the test), `LlmModeTest` (1).
  - `agent-mock-mcp/` (port 8090): the 11 tools, answers from `src/main/resources/canned/<tool>.json` whatever the input. `MockMcpIT` (4).
  - Real services: gateway `presence-gateway` (profile `w2`, `127.0.0.1:8082`, `welcome` carries `lastDeviceSeq` and `sessionId`); `arena-query` (profile `w4`, `127.0.0.1:8085`: `GET /v1/hexes`, `/v1/leaderboards/teams`, `/v1/leaderboards/players?limit`, `/v1/stats/dominance?from&to&limit`); `arena-mcp` (profile `w4`, `/mcp` on 8090, `ARENA_MCP_PORT` moves it; propose tools need header `X-Agent-Run-Id` and are off until `LEDGER_PROPOSALS_ENABLED=true`); `game-ledger` (`127.0.0.1:8081`, `POST /v1/players`, `GET /v1/players/me`); `zone-engine` (profile `w3`, `127.0.0.1:8083`).
  - `readdb` (`127.0.0.1:5433`, user `cc`, password `READDB_PASSWORD`) already creates database `agentdb` (`infra/readdb/init/01-agentdb.sql`). Nothing creates tables in it.
  - Every compose port binds `127.0.0.1`.
- **Does not exist yet, and who adds it:** tab navigation, join, team, profile and safety screens (WK2-1, WK2-4, WK2-6, WK2-7); jitter reconnect, banner, persisted `deviceSeq` (WK2-2); pedometer (WK2-3); map follow (WK2-5); the rule-only loop, `agentdb` tables, run lease, `dedupe_key` (WK2-8, WK2-9); `contracts/fixtures/fairplay.signals.v1/` (WK2-8.a); `docker-compose.lan.yml` (WK2-10.a).
- **"You need" this week, from the lane file:**
  - WebSocket: **landed**, W2's real gateway (Abud's Hand-offs: "Real `/play` on 8082", profile `w2`). The mock stays for emulator work.
  - Hexes: **landed**, W4 `arena-query` (`alex/GLOSSARY.md` "From other lanes", Day 4).
  - MCP server: **landed in part**, W4 `arena-mcp` with the 5 read tools plus `propose_sanction` and `propose_case_dismissal`. Proposing fails until W1 lands `POST /v1/proposals` (not on `main`, checked Day 1). Fallback: the mock MCP.
  - Cases: **not landed.** W2's detector is not on `main` and W4 seeded no `suspicion_case` rows. Fallback: the mock MCP's canned cases, and `SuspicionRaised` fixtures written by WK2-8.a.
  - Team points: **not landed.** W1's `TeamPointsAwarded` is not on `main`; `/v1/leaderboards/teams` answers an empty array until it lands.
- **Messages from other lanes to W5 (their glossaries):** Abud: continue `deviceSeq` from `welcome.lastDeviceSeq + 1`; a first frame other than `hello` closes with 1008; a second socket for the player closes the first with 4000. Fabi: the engine is on 8083, so Metro moves off 8083; the engine drops a `deviceSeq` that is not newer, so it keeps rising across app restarts; W3 delivers the seeded-night bot scenario by end of Week 2 for the agent run in Week 3.
- **The contract:** draft, not frozen. This block reads `contracts/mcp/tools.json`, `contracts/openapi/{ledger,query,agent}.yaml`, `contracts/schemas/Play*.schema.json`, `contracts/play-draft.md`, `contracts/topics.md`; it writes `contracts/mcp/tools.json` (optional `zone` on a case), `contracts/fixtures/fairplay.signals.v1/`, `contracts/openapi/agent.yaml`, `contracts/play-draft.md` (mock notes).
- **Toolchain on this machine:** JDK 25.0.5 (`java -version`, default on PATH); Node v26.7.0, npm 12.0.2 (CI uses Node 24); GNU make 4.4.1; `gh` logged in; `pdftotext`; Docker Compose v5.1.0 (supports `!override`); `adb` present, no device attached; AVD `cityconquest` (android-35) from Week 1. **Docker Desktop is stopped** (`docker info` cannot reach `dockerDesktopLinuxEngine`); WSL is installed with `docker-desktop` stopped. Alex starts Docker Desktop before WK2-9 (decision below). `make up` health not recorded on Day 1 for that reason.
- **Verify targets used below:** `npm run typecheck`, `npm test`, `npm run test:mock` in `mobile/`; `./mvnw -B verify` in `agent/` and `agent-mock-mcp/`; `make up`, `make replay-fixtures TOPIC=<topic>`; `docker compose ... config`. All exist.
- **Devices and networks:** AVD `cityconquest` here. Alex's iPhone and a teammate's Android phone for Alex's checks, on the same Wi-Fi as the laptop.

### Values the plan and the design leave open

Alex's decisions (all Day 1, Thursday 26 November):

| Decision | Value |
|---|---|
| Block dates | Day 1 Thursday 26 November to Day 3 Saturday 28 November 2026; Alex finishes before Sunday |
| Scope added to the W5 Week 2 row | The map follows the player; the drawing glitch is fixed; `deviceSeq` keeps rising across reconnects and restarts; a join screen (handle, team). The plan row and the lane file are updated (the team needs to see it) |
| Cut order if late | Team alerts first, then Profile season stats, then the join screen |
| `deviceSeq` | Persisted on the phone with AsyncStorage and resumed from `max(stored + 1, welcome.lastDeviceSeq + 1)` |
| Navigation | `@react-navigation/bottom-tabs` with three tabs: Map, Team, Profile |
| Team screen | Points from `GET /v1/leaderboards/teams` ("No points yet" while empty); your team's top 5 hexes by time share from `GET /v1/stats/dominance` over the last 7 days; alerts built on the phone from `hexProgress` when a hex your team owns turns contested (hexes near you only). Reloads each time the tab opens |
| Profile screen | Handle and team from ledger `GET /v1/players/me`; rank and score from `GET /v1/leaderboards/players`; "Sanctions and warnings: None" until Week 3 |
| Safety screen | Shown after 2 fixes in a row above 20 km/h, hidden after 2 fixes in a row at or below 20 km/h; positions keep being sent |
| Reconnect | Full-jitter backoff: delay random in [0, min(30 000, 1 000 × 2^attempt)] ms, attempt resets on `welcome`; red banner "Disconnected. Reconnecting…"; map keeps its last state; positions dropped while offline |
| Pedometer | `expo-sensors` `Pedometer`; `steps` is the step delta since the last sent position; when refused or unavailable send 0 and show "Step counter off" |
| Map follow | The camera follows each fix until the player drags the map; a "Re-centre" button then turns following back on |
| Agent v0 actions | Group cases by sorted `ruleHits`. `TELEPORT`+`MOCK_FLAG` → `propose_sanction` `SUSPEND_24H`; `SPEED` only, case outside every known false-positive zone → `propose_sanction` `WARN`; case whose `zone` is a known false-positive zone and whose rule hits are all in that zone's rules → `propose_case_dismissal`; anything else → unclear, no proposal |
| Validator | A sanction needs at least 2 rule hits or `modelScore` at least 0.95 on every case it covers; at most 8 proposals per run; a sanction's `playerIds` are exactly its cases' players. A case that fails becomes unclear |
| Case location | `list_suspicion_cases` gains an optional `zone` (string, a zone name from `get_known_false_positive_zones`) per case, as a draft change; a case without `zone` is outside every zone. W2 and W4 must agree (Alex takes it to them) |
| agentdb | Flyway in `agent/` creates `agent_run`, `agent_step`, `proposal_link`, `agent_lease` in `agentdb`; one lease row with a 10-minute expiry, a second concurrent run gets 409; `dedupe_key` is `<action>:<pattern>:<day>`, a key already in `proposal_link` is skipped; `dryRun: false` is accepted, `dryRun: true` runs every step except the propose calls; no 04:00 schedule this block |
| "Seeded cases" for the Done-when | Against the mock MCP's canned cases; `SuspicionRaised` fixtures in `contracts/fixtures/fairplay.signals.v1/` let the read path run on the real `arena-mcp`; real proposing waits on W1 |
| Real-phone walk and outdoor test | Alex's own, with the iPhone and the teammate's Android phone, on the same network as the laptop, with Abud for the outdoor GPS test |
| Phone access to the real services | New W5 file `docker-compose.lan.yml` re-binds 8081, 8082 and 8085 to `0.0.0.0` with `ports: !override`; used only for the phone walk. Ionut's `docker-compose.yml` ports stay as they are |
| Process | One branch `w5/week-2` from `origin/main`, one PR; subagents `alex-mobile` (Sonnet 5.5, medium), `alex-agent` (Opus 5.5, high), `alex-tests` (Sonnet 5.5, medium), reused from Week 1; mobile and agent agent tasks run in parallel; Alex starts Docker Desktop before WK2-9 |

Smaller values this prompt fixes so that no agent has to guess. They are not in the plan or the design. **Alex confirms them by approving this prompt**; an agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Metro port | `8086` (8081 ledger, 8083 engine) |
| New app config key | `EXPO_PUBLIC_LEDGER_URL`, `.env.example` value `http://10.0.2.2:8081`. `EXPO_PUBLIC_PLAYER_ID` and `EXPO_PUBLIC_TEAM_ID` are removed: the join screen replaces them |
| AsyncStorage keys | `cc.player` (JSON `{ "playerId", "handle", "teamId" }`), `cc.deviceSeq` (decimal string of the last sent `deviceSeq`) |
| Generated player ID | `pl_` + 12 lowercase hex characters from `Math.random()`, made once on the join screen (dev auth only; Keycloak replaces it) |
| Join screen texts | Title "Join a team"; handle field placeholder "Handle (3 to 20 characters)"; three team buttons `RED`, `BLUE`, `GREEN` in the team colours; button "Join"; 400 → "Handle must be 3 to 20 characters."; 409 with `GET /v1/players/me` 200 → continue with that player; 409 otherwise → "That handle is taken. Try another."; network error or 5xx → "Could not reach the server. Try again." |
| Tab labels | "Map", "Team", "Profile"; no icons |
| Banner | Top, full width, background `#B91C1C`, white text 14 "Disconnected. Reconnecting…"; replaces the Week 1 "not connected" label; the "connected" label stays |
| Safety overlay | Full screen, background `#111111` at 0.92 opacity, white text: "Captures paused. Look up." (22 bold) and "You are moving faster than 20 km/h." (16) |
| Speed threshold constant | `SAFETY_SPEED_KMH = 20`, `SAFETY_FIXES = 2` in `src/safety.ts` |
| Backoff constants | `BACKOFF_BASE_MS = 1000`, `BACKOFF_CAP_MS = 30000` in `src/gateway.ts` |
| "Step counter off" note | Text 12, under the connection label, white background, shown only when the pedometer is refused or unavailable |
| Pedometer permission texts | `app.json` plugin `expo-sensors` with `motionPermission` "CityConquest counts your steps to check that your moves are real." |
| Re-centre button | Bottom-right, 16 above the ring panel, white, text "Re-centre", shown only while not following; camera move `animateCamera({ center }, { duration: 500 })` |
| Alert text | "Hex …<last 4 characters of the cell before the `f` padding> is under attack", with the time `HH:MM` (local); keep the newest 20, newest first; an alert fires when a frame for a hex your team owns has `contested: true` and the previous frame for that hex did not (or there was none) |
| Top hexes row | "…<same 4 characters>  <share as whole percent>%"; "No hexes held yet" when none; dominance `from` = today − 6 days, `to` = today (UTC dates), `limit` 200 |
| Profile rank | `GET /v1/leaderboards/players?limit=200`, row whose `id` is the player; "Not ranked yet" when absent |
| Load error on Team and Profile | "Could not load. Retry" button; each section fails alone |
| Mock additions (`mobile/dev/mock-gateway.mjs`) | Ledger stand-in on 8081: `POST /v1/players` (201 with the ledger's `Player` shape, 409 for a taken handle, case-insensitive, 400 for a handle outside 3 to 20), `GET /v1/players/me` (200 or 404); on 8085: `GET /v1/leaderboards/teams` (RED 120, BLUE 90, GREEN 30), `GET /v1/leaderboards/players` (the joined players with score 0), `GET /v1/stats/dominance` (the mock's owned cells, `timeShare` 1 for the owner); `welcome.lastDeviceSeq` = max(last accepted for the player, `hello.lastDeviceSeq`); positions at or below it are dropped |
| Agent request | `POST /v1/runs` body `{ "dryRun": boolean, "day": "YYYY-MM-DD" }`; `day` optional, default yesterday in UTC; `dryRun` required |
| Agent responses | 201 run (status `COMPLETED`); 400 bad body or `day`; 409 `application/problem+json` "Another run is in progress"; 502 "MCP server unavailable" (run stored with status `FAILED`, lease released) |
| Run JSON | `runId`, `status` (`RUNNING`, `COMPLETED`, `FAILED`), `dryRun`, `day`, `caseCount`, `proposals` (array of `{ tool, dedupeKey, caseIds, playerIds, level or pattern, proposalId or null }`), `unclear` (case IDs), `skipped` (dedupe keys already linked), `summary` ("<n> cases, <p> proposals, <u> unclear, <s> skipped") |
| Gather | The four reads in parallel on virtual threads with a 20 s total deadline (design §3.10): `list_suspicion_cases {day, minScore: 0, limit: 200}`, `get_known_false_positive_zones {}`, `get_hex_dominance {from: day − 6, to: day}`, `list_proposals {sinceDays: 14}`. Dominance and proposals are stored as steps only in this block |
| Pattern names | Sanction: the sorted rule hits joined with `+` (`MOCK_FLAG+TELEPORT`, `SPEED`); dismissal: `<rule hits>@<zone>` (`ACCURACY@old_town`) |
| `dedupe_key` | `sanction:<pattern>:<day>`, `dismiss:<pattern>:<day>` |
| Rationale text | Sanction: "Rule-only: <pattern> on <n> cases, rule hits <list>, scores <min>–<max>."; dismissal: "Rule-only: <rule hits> inside known false-positive zone <zone>." |
| `X-Agent-Run-Id` | Sent on every MCP request made while a run is active, value the `runId`, through the existing `McpSyncHttpClientRequestCustomizer` and a `ThreadLocal<String>` set by the run |
| Tables | `agent_run(id text pk, day date, dry_run boolean, status text, started_at timestamptz, finished_at timestamptz, case_count int, summary text, result jsonb)`; `agent_step(id bigserial pk, run_id text references agent_run, seq int, kind text, tool text, input jsonb, output jsonb, at timestamptz)` with `kind` one of `GATHER`, `GROUP`, `VALIDATE`, `ACT`, `REPORT`; `proposal_link(dedupe_key text pk, run_id text, tool text, proposal_id text, created_at timestamptz)`; `agent_lease(name text pk, run_id text, expires_at timestamptz)` |
| Lease SQL | `INSERT INTO agent_lease(name, run_id, expires_at) VALUES ('steward', ?, now() + interval '10 minutes') ON CONFLICT (name) DO UPDATE SET run_id = excluded.run_id, expires_at = excluded.expires_at WHERE agent_lease.expires_at < now() RETURNING run_id`; no row → 409; `DELETE FROM agent_lease WHERE name = 'steward' AND run_id = ?` at the end, also on failure |
| Dry run and links | A dry run writes `agent_run` and `agent_step` rows but no `proposal_link` rows; it still reports `skipped` for keys already linked |
| agentdb config | `spring.datasource.url: ${AGENTDB_URL:jdbc:postgresql://localhost:5433/agentdb}`, `username: ${AGENTDB_USER:cc}`, `password: ${READDB_PASSWORD:cc}`; Flyway location `classpath:db/migration`, file `V1__agent.sql` |
| Compose `agent` service | Adds `AGENTDB_URL: jdbc:postgresql://readdb:5432/agentdb`, `READDB_PASSWORD: ${READDB_PASSWORD}`, `depends_on: readdb: condition: service_healthy`; the rest unchanged |
| Mock MCP canned cases | `case_0193c8c2` (`ACCURACY`) gains `"zone": "old_town"`; the other two have no `zone` |
| Expected rule-only run on the mock | 3 cases: `case_0193c8a1` → `propose_sanction` `SUSPEND_24H` (`MOCK_FLAG+TELEPORT`, score 0.97, 2 hits); `case_0193c8c2` → `propose_case_dismissal` `ACCURACY@old_town`; `case_0193c8b7` (`SPEED`, 0.81, 1 hit) → unclear. A second run for the same day: 0 proposals, 2 skipped |
| Fixtures | `contracts/fixtures/fairplay.signals.v1/<playerId>__suspicion-<caseId>.json`, three files, one per canned case, with the fields of `IMPLEMENTATION_PLAN.md` section 8 (`caseId`, `playerId`, `ruleHits`, `evidenceIds`, `modelScore`, `occurredAt` `2026-12-09T03:00:00Z`, `day` `2026-12-09`, `featureSummary`) plus `type` `SuspicionRaised` and the optional `zone` where the canned case has one |
| LAN override | `docker-compose.lan.yml` with `game-ledger`, `presence-gateway`, `arena-query` each `ports: !override` to `0.0.0.0:<port>:<port>` |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 3, Week 2: goal, the W5 row | All |
| `IMPLEMENTATION_PLAN.md` | Section 2 (dependency map), section 4 (outdoor GPS test, OpenAPI), section 5, section 6 (risk "Real phone GPS", cut line), section 8 (W2 `fairplay.signals.v1` fields) | WK2-8, WK2-9, WK2-10, WK2-11, WK2-last |
| `plan/W5-mobile-agent.md` | Whole file | All |
| `alex/GLOSSARY.md` | Whole file | All |
| `alex/week_1/week_1_prompt.md` | Section 1 values tables, the seam | WK2-1 to WK2-7 (existing names and values) |
| The design | §3.4 (consistency), §3.6 H15, §3.7 (agent tables), §3.8 (agent, ledger players, query endpoints), §3.9, §3.10, §3.12, §3.13, §3.14 | WK2-1 to WK2-9 |
| `abud/GLOSSARY.md`, `fabi/GLOSSARY.md`, `ionut/GLOSSARY.md` | Hand-offs, Messages, Changes | WK2-0, WK2-2, WK2-last |
| `contracts/play-draft.md`, `contracts/schemas/Play*.schema.json`, `contracts/asyncapi/play.yaml` | Whole files | WK2-1.a, WK2-2, WK2-3 |
| `contracts/openapi/ledger.yaml` | `/v1/players`, `/v1/players/me`, `JoinRequest`, `Player` | WK2-1, WK2-7 |
| `contracts/openapi/query.yaml` | `/v1/leaderboards/*`, `/v1/stats/dominance`, `Rank`, `Dominance` | WK2-1.a, WK2-6, WK2-7 |
| `contracts/mcp/tools.json`, `contracts/openapi/agent.yaml`, `contracts/topics.md` | Whole files | WK2-8, WK2-9, WK2-10 |
| `mcp/src/main/java/cityconquest/mcp/ProposalService.java`, `McpSecurity.java` | Whole files (read only) | WK2-8 (headers, guards) |
| `ledger/pom.xml` | Postgres, Flyway, Testcontainers dependencies | WK2-9 |
| `docker-compose.yml`, `Makefile`, `scripts/replay-fixtures.sh` | `readdb`, `agent`, `game-ledger`, `presence-gateway`, `arena-query` blocks; `replay-fixtures` | WK2-8.a, WK2-9, WK2-10 |
| Library docs | Expo SDK 58 (`expo-sensors` Pedometer, AsyncStorage), React Navigation 7 bottom tabs, `react-native-maps` (`animateCamera`, `onPanDrag`), Spring Boot 4.1 JDBC and Flyway, Spring AI 2.0 MCP client, Docker Compose merge `!override` | as named |

## 3. Checklist

### Plan coverage

| Plan line (section 3 row; sections 2, 4, 5; hazard tests; "Done when") | Days | Subtasks |
|---|---|---|
| §3 W5 Week 2: "Team screen (points, top hexes, alerts)" | 0.50 | WK2-6.a, WK2-6.b |
| §3 W5 Week 2: "profile screen" | 0.25 | WK2-7.a, WK2-7.b |
| §3 W5 Week 2: "safety screen at >20 km/h" | 0.25 | WK2-4.a, WK2-4.b |
| §3 W5 Week 2: "offline "disconnected" banner, reconnect with jitter backoff and `deviceSeq` resume" | 0.50 | WK2-2.a, WK2-2.b |
| §3 W5 Week 2: "pedometer steps with positions" | 0.25 | WK2-3.a, WK2-3.b |
| §3 W5 Week 2: "Agent v0: rule-only loop (gather, pre-group in Java, validate, act) calling MCP tools" | 1.00 | WK2-8.a, WK2-8.b, WK2-8.c |
| §3 W5 Week 2: "`dedupe_key`, run lease, `agentdb` runs and steps" | 0.50 | WK2-9.a, WK2-9.b |
| Added by Alex (plan updated Day 1): join screen (handle, team) and tab navigation | 0.50 | WK2-1.a, WK2-1.b, WK2-1.c |
| Added by Alex (plan updated Day 1): the map follows the player; the drawing glitch is fixed | 0.50 | WK2-5.a, WK2-5.b |
| §4 Outdoor GPS test on campus with W2 (hysteresis tuning, risk 6), Week 2 | Alex | WK2-11.b |
| §4 OpenAPI for the agent (W4 reviews), Weeks 1-4 | 0.10 | WK2-10.b |
| §5 Definition of done for `agent`: runs under `make up` (profile `w5`) with a healthcheck within §3.13; unit and Testcontainers integration tests in CI; OpenAPI; consumers idempotent (`dedupe_key`) | 0.15 | WK2-9.a, WK2-9.b, WK2-10.b, WK2-10.c |
| Hazard H15 (owned in Week 3): "Two concurrent runs → one" part, which the run lease gives now | inside WK2-9 | WK2-9.b |
| "Done when": App survives airplane-mode toggle | inside WK2-2 | WK2-2.a, WK2-2.b, WK2-last |
| "Done when": on a real phone, walking into a hex fills the ring (moved from Week 1) | Alex | WK2-10.a, WK2-11.a |
| "Done when": rule-only agent files proposals against seeded cases | inside WK2-8/9 | WK2-8.c, WK2-9.b, WK2-last |
| Preflight and hand-over | 0.50 | WK2-0, WK2-last |

Total: 5.00 agent-days of tasks in a 3-day block: the mobile track (WK2-1 to WK2-7, 2.75 d) and the agent track (WK2-8 to WK2-10, 1.75 d) run in parallel; the session's own work is 0.50 d.

Not in this block, by the plan: LLM diagnose step, provider chain, trace logging, H15's simulated 429 (Week 3); "capture reversed" banner, sanctions on the profile (Week 3); match recap, live capture-hold trigger, dry-run polish, recorded run, demo APK, slides (Week 4).

Order: WK2-0 first. Then two tracks in parallel. Mobile track, one after another because they share `PlayScreen.tsx` and `App.tsx`: WK2-1 → WK2-2 → WK2-3 → WK2-4 → WK2-5 → WK2-6 → WK2-7. Agent track: WK2-8 → WK2-9 → WK2-10. `alex-tests` runs each tests subtask right after its build subtask, in its track. WK2-10.a (LAN override) is the session's and can run any time after WK2-0. WK2-last after both tracks. Day plan: Day 1 WK2-0, WK2-1, WK2-2, WK2-8; Day 2 WK2-3 to WK2-5, WK2-9; Day 3 WK2-6, WK2-7, WK2-10, WK2-last, and Alex's checks (WK2-11).

Seam (committed by this session before the agents start, in `mobile/src/types.ts` and `mobile/src/storage.ts`):

```ts
// mobile/src/types.ts (added)
export type Player = { playerId: string; handle: string; teamId: TeamId };
export type GatewayStatus = 'connecting' | 'connected' | 'disconnected';

// mobile/src/storage.ts (new)
import AsyncStorage from '@react-native-async-storage/async-storage';
import type { Player } from './types';
export const PLAYER_KEY = 'cc.player';
export const DEVICE_SEQ_KEY = 'cc.deviceSeq';
export async function loadPlayer(): Promise<Player | null> {
  const raw = await AsyncStorage.getItem(PLAYER_KEY);
  return raw ? (JSON.parse(raw) as Player) : null;
}
export async function savePlayer(p: Player): Promise<void> {
  await AsyncStorage.setItem(PLAYER_KEY, JSON.stringify(p));
}
export async function loadDeviceSeq(): Promise<number> {
  const n = Number(await AsyncStorage.getItem(DEVICE_SEQ_KEY));
  return Number.isInteger(n) && n > 0 ? n : 0;
}
export async function saveDeviceSeq(n: number): Promise<void> {
  await AsyncStorage.setItem(DEVICE_SEQ_KEY, String(n));
}
```

The agent track has no seam with the mobile track.

### 3.1 Subagents

Alex asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Alex, re-runs the checks, writes the glossary and does the first and last tasks. It does not implement the agent tasks itself.

Subagents for this block, in `.claude/agents/`:

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `alex-mobile` | Expo app screens, gateway client, mock gateway | Sonnet 5.5, medium effort | reused from Week 1, documents updated |
| `alex-agent` | Spring Boot and Spring AI agent, mock MCP, agentdb, contract drafts, compose block | Opus 5.5, high effort | reused from Week 1, documents updated |
| `alex-tests` | Jest tests of the app, JUnit tests of the agent and mock MCP | Sonnet 5.5, medium effort | reused from Week 1, documents updated |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK2-1.a.1 | `alex-mobile` | Mock gains ledger and leaderboard routes, `lastDeviceSeq` | `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `contracts/play-draft.md` | after WK2-0, parallel with WK2-8.a.1 |
| WK2-1.b.1 | `alex-mobile` | Libraries, tabs, join screen | `mobile/package*.json`, `mobile/app.json`, `mobile/.env.example`, `mobile/App.tsx`, `mobile/src/config.ts`, `mobile/src/api.ts`, `mobile/src/screens/JoinScreen.tsx`, `mobile/src/screens/TeamScreen.tsx`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/src/screens/PlayScreen.tsx` | after WK2-1.a.1 |
| WK2-1.c.1 | `alex-tests` | Join and tabs tests | `mobile/src/screens/JoinScreen.test.tsx`, `mobile/src/api.test.ts`, `mobile/src/screens/PlayScreen.test.tsx`, `mobile/jest.setup.ts`, `mobile/package.json` (`jest.setupFiles` only) | after WK2-1.b.1 |
| WK2-2.a.1 | `alex-mobile` | Backoff, banner, `deviceSeq` resume | `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/src/components/Banner.tsx` | after WK2-1.c.1 |
| WK2-2.b.1 | `alex-tests` | Gateway client tests | `mobile/src/gateway.test.ts`, `mobile/src/storage.test.ts` | after WK2-2.a.1 |
| WK2-3.a.1 | `alex-mobile` | Pedometer | `mobile/package*.json`, `mobile/app.json`, `mobile/src/steps.ts`, `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx` | after WK2-2.b.1 |
| WK2-3.b.1 | `alex-tests` | Steps tests | `mobile/src/steps.test.ts`, `mobile/src/gateway.test.ts` | after WK2-3.a.1 |
| WK2-4.a.1 | `alex-mobile` | Safety overlay | `mobile/src/safety.ts`, `mobile/src/components/SafetyOverlay.tsx`, `mobile/src/screens/PlayScreen.tsx` | after WK2-3.b.1 |
| WK2-4.b.1 | `alex-tests` | Safety tests | `mobile/src/safety.test.ts`, `mobile/src/screens/PlayScreen.test.tsx` | after WK2-4.a.1 |
| WK2-5.a.1 | `alex-mobile` | Map follow, glitch cause and fix | `mobile/src/screens/PlayScreen.tsx` | after WK2-4.b.1 |
| WK2-5.b.1 | `alex-tests` | Follow tests | `mobile/src/screens/PlayScreen.test.tsx` | after WK2-5.a.1 |
| WK2-6.a.1 | `alex-mobile` | Team screen and alerts | `mobile/src/screens/TeamScreen.tsx`, `mobile/src/alerts.ts`, `mobile/src/api.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/App.tsx` | after WK2-5.b.1 |
| WK2-6.b.1 | `alex-tests` | Team tests | `mobile/src/alerts.test.ts`, `mobile/src/screens/TeamScreen.test.tsx`, `mobile/src/api.test.ts` | after WK2-6.a.1 |
| WK2-7.a.1 | `alex-mobile` | Profile screen | `mobile/src/screens/ProfileScreen.tsx`, `mobile/src/api.ts` | after WK2-6.b.1 |
| WK2-7.b.1 | `alex-tests` | Profile tests | `mobile/src/screens/ProfileScreen.test.tsx`, `mobile/src/api.test.ts` | after WK2-7.a.1 |
| WK2-8.a.1 | `alex-agent` | `zone` draft, canned case, fixtures | `contracts/mcp/tools.json`, `agent-mock-mcp/src/main/resources/canned/list_suspicion_cases.json`, `contracts/fixtures/fairplay.signals.v1/*.json`, `contracts/README.md` | after WK2-0, parallel with the mobile track |
| WK2-8.b.1 | `alex-agent` | Rule-only loop | `agent/src/main/java/cityconquest/agent/*.java`, `agent/src/main/resources/application.yml` | after WK2-8.a.1 |
| WK2-8.c.1 | `alex-tests` | Loop tests | `agent/src/test/**`, `agent-mock-mcp/src/test/**` | after WK2-8.b.1, while the mobile track's `alex-mobile` task runs |
| WK2-9.a.1 | `alex-agent` | agentdb, lease, dedupe | `agent/pom.xml`, `agent/src/main/**` | after WK2-8.c.1, and after Alex started Docker |
| WK2-9.b.1 | `alex-tests` | agentdb and lease tests | `agent/src/test/**` | after WK2-9.a.1 |
| WK2-10.b.1 | `alex-agent` | OpenAPI and compose `agent` block | `contracts/openapi/agent.yaml`, the `agent` block of `docker-compose.yml` | after WK2-9.b.1 |

`alex-tests` has two tracks of work; it never runs two tasks at once. When a mobile tests task and an agent tests task are both ready, the mobile one goes first.

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus the seam above when the task names it. The subagent's own file holds its scope, documents and rules.
- If the Agent tool does not list one of these subagents, stop and ask Alex to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Alex. A new subagent is their decision.
- One agent task per track runs at a time. The two tracks share no file and no build output folder (`mobile/node_modules`, `mobile/.expo` against `agent/target`, `agent-mock-mcp/target`). If a task turns out to need a file outside its list, the agent stops and reports.
- Commits from the two tracks go onto the same branch one after another; an agent commits only its own files (`git add <paths>`), never `git add -A`.
- Re-run each verify command yourself before you tick the box, and for a rule that matters check that the test fails when the rule is broken, then restore the code. Agent reports are evidence, not proof.
- Each value an agent set that its task did not give gets a Changes line in the glossary.
- When an agent lists a Blocked question, ask Alex, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.

### WK2-0 Preflight (0.25 d, first, this session)

- [ ] `git status`, `git branch --show-current`, `git pull`. List local changes; do not touch them. Create `w5/week-2` from `origin/main`.
- [ ] Toolchain: `java -version` (25.0.5), `node -v` (v26.7.0), `make --version` (4.4.1), `gh auth status`, `docker compose version` (v5.1.0 or later), `adb devices` (AVD `cityconquest` booted: `emulator -avd cityconquest`). If one fails, stop and tell Alex.
- [ ] Baseline before any change, summary lines recorded: in `mobile/` `npm ci`, `npm run typecheck`, `npm test` (31 tests), `npm run test:mock` (6); `./mvnw -B verify` in `agent/` (1 + 7) and `agent-mock-mcp/` (4). Once Alex has started Docker: `make up` and its health column.
- [ ] Re-check section 1: the other members' `GLOSSARY.md` files (Hand-offs, Changes), new files on `main`, the state of `contracts/`. If a contract this prompt relies on has changed, stop and ask Alex.
- [ ] Commit the seam (section 3) after WK2-1.b.1 has installed AsyncStorage: the session writes `mobile/src/storage.ts` and the two types right after the install, before WK2-1.c.1.
- [ ] `alex/GLOSSARY.md` holds the decisions of section 1 (written with this prompt).
- Done when: the baseline is recorded, anything that differs from section 1 is listed, and failures that were already there are listed, not fixed silently.

### WK2-1 Join screen and tabs (0.50 d, Day 1, branch `w5/week-2`)

#### WK2-1.a The mock answers the new screens

**WK2-1.a.1** Mock routes. Subagent: `alex-mobile`. Files: `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `contracts/play-draft.md`.

- [ ] Ledger stand-in on 8081 and the new query routes on 8085, exactly as the "Mock additions" row of section 1. Errors as `application/problem+json` with `title` and `detail`. Bearer `dev-<playerId>` required on the ledger routes (401 without).
- [ ] `welcome` carries `lastDeviceSeq` as that row says, plus `sessionId` `mock-<n>`; positions at or below the resume point are dropped and logged.
- [ ] Startup line: `mock gateway: /play on 8082, /v1/hexes on 8085, ledger on 8081`.
- [ ] Tests in `mock-gateway.test.mjs`: `joinCreatesPlayerAndMeReturnsIt`, `takenHandleGives409WithoutCase`, `shortHandleGives400`, `meWithoutBearerGives401`, `welcomeResumesFromHigherOfServerAndHello`, `positionAtOrBelowResumeIsDropped`, `teamsLeaderboardHasThreeTeams`, `dominanceListsOwnedCells`.
- [ ] `contracts/play-draft.md`: the mock section lists the new routes and the resume rule.
- Verify: `cd mobile && npm run test:mock`. Paste the `tests`/`pass`/`fail` lines.
- Done when: `pass 14`, `fail 0`.

#### WK2-1.b The app asks a new player to join and has three tabs

**WK2-1.b.1** Libraries, tabs, join. Subagent: `alex-mobile`. Files: `mobile/package*.json`, `mobile/app.json`, `mobile/.env.example`, `mobile/App.tsx`, `mobile/src/config.ts`, `mobile/src/api.ts`, `mobile/src/screens/JoinScreen.tsx`, `mobile/src/screens/TeamScreen.tsx`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/src/screens/PlayScreen.tsx`.

- [ ] `npx expo install @react-navigation/native @react-navigation/bottom-tabs react-native-screens react-native-safe-area-context @react-native-async-storage/async-storage` (Alex's decision, Day 1). Stop after the install so the session commits the seam; continue once it is on the branch.
- [ ] `config.ts`: adds `ledgerUrl` from `EXPO_PUBLIC_LEDGER_URL`; removes `playerId` and `teamId`. `.env.example` follows section 1.
- [ ] `api.ts`: `joinPlayer(player: Player)` (`POST /v1/players {handle, teamId}` with bearer `dev-<playerId>`) and `fetchMe(playerId)` (`GET /v1/players/me`), 5 s timeout as `fetchHexes`; each throws an `ApiError` carrying the HTTP status.
- [ ] `App.tsx`: after the permission gate, loads `cc.player` with `loadPlayer()`. While loading: "Loading". No player → `JoinScreen`. A player → `NavigationContainer` with a bottom tab navigator, tabs "Map" (`PlayScreen`), "Team" (`TeamScreen` placeholder text "Team"), "Profile" (`ProfileScreen` placeholder text "Profile"); the player is passed as a prop.
- [ ] `JoinScreen`: texts and outcomes exactly as the "Join screen texts" row; on success `savePlayer` then show the tabs. The button is disabled while the request runs.
- [ ] `PlayScreen` takes the player as a prop instead of `config.playerId`/`config.teamId`; nothing else changes in it.
- Verify: `cd mobile && npm run typecheck && npm test`. Paste the summary lines. Then on the AVD with `npm run mock` and Metro on 8086, Expo Go data cleared: join as `alex1` / `BLUE`, see the map tab; restart the app: no join screen. Screenshots.
- Done when: typecheck exit 0; the existing 31 tests pass (updated where they read `config.playerId`); the AVD shows join → map, and the second start skips the join.

#### WK2-1.c Join and tabs are proved by tests

**WK2-1.c.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/screens/JoinScreen.test.tsx`, `mobile/src/api.test.ts`, `mobile/src/screens/PlayScreen.test.tsx`, `mobile/jest.setup.ts`, `mobile/package.json` (`jest.setupFiles` only).

- [ ] `jest.setup.ts` registers the AsyncStorage Jest mock (`@react-native-async-storage/async-storage/jest/async-storage-mock`).
- [ ] `JoinScreen.test.tsx`: `joinSavesPlayerAndContinues`, `shortHandleShowsHandleRule`, `takenHandleShowsTryAnother`, `alreadyJoinedContinuesWithMe`, `serverDownShowsTryAgain`, `buttonDisabledWhileJoining`.
- [ ] `api.test.ts`: `joinSendsHandleTeamAndBearer`, `meReturnsPlayer`, `errorsCarryStatus`.
- [ ] `PlayScreen.test.tsx`: existing cases pass with the player prop.
- Verify: `cd mobile && npm test`. Paste the summary line.
- Done when: all pass; with the 409 → `fetchMe` branch removed, `alreadyJoinedContinuesWithMe` fails (session checks, then restores).

### WK2-2 Reconnect with jitter backoff, banner, `deviceSeq` resume (0.50 d, Day 1, branch `w5/week-2`)

#### WK2-2.a The app reconnects with backoff, shows the banner and resumes `deviceSeq`

**WK2-2.a.1** Gateway client. Subagent: `alex-mobile`. Files: `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/src/components/Banner.tsx`.

- [ ] `connectGateway(url, playerId, handlers, deps)` where `deps` holds `WebSocketImpl`, `random` (default `Math.random`), `loadDeviceSeq`, `saveDeviceSeq` (defaults from `storage.ts`). `handlers.onStatus(status: GatewayStatus)`.
- [ ] On open: `hello` with `lastDeviceSeq` = the stored value. On `welcome`: next `deviceSeq` = `max(stored + 1, welcome.lastDeviceSeq + 1)` (when `lastDeviceSeq` is missing, `stored + 1`); attempt counter reset; status `connected`.
- [ ] Each sent position saves its `deviceSeq` with `saveDeviceSeq`.
- [ ] On close or error: status `disconnected`; next try after `floor(random() × min(BACKOFF_CAP_MS, BACKOFF_BASE_MS × 2^attempt))` ms, attempt + 1. Close code 4000 (replaced by another socket) is handled the same way.
- [ ] Positions while not welcomed are dropped, not queued (as Week 1).
- [ ] `Banner.tsx` as the "Banner" row; `PlayScreen` shows it while the status is `disconnected`, keeps the last hex colours and ring.
- Verify: `cd mobile && npm run typecheck && npm test`. Then on the AVD with the mock: `adb shell cmd connectivity airplane-mode enable` for 20 s, then `disable`: banner within 3 s, colours kept, `hello` again within 30 s of the network returning, `deviceSeq` continues above the last sent value (mock log). Screenshots.
- Done when: typecheck exit 0, tests pass, the airplane-mode run shows the banner and the resume as described.

#### WK2-2.b The client's rules are proved by tests

**WK2-2.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/gateway.test.ts`, `mobile/src/storage.test.ts`.

- [ ] `gateway.test.ts` adds: `helloCarriesStoredDeviceSeq`, `resumesAboveWelcomeLastDeviceSeq`, `resumesAboveStoredWhenServerIsBehind`, `savesEachSentDeviceSeq`, `backoffDoublesUpToCapWithJitter` (fake timers, `random` returning 0.999 then 0.5), `attemptResetsAfterWelcome`, `close4000Reconnects`, `statusGoesDisconnectedThenConnected`. Existing cases updated to the new signature.
- [ ] `storage.test.ts`: `deviceSeqDefaultsToZero`, `deviceSeqRoundTrips`, `playerRoundTrips`.
- Verify: `cd mobile && npx jest src/gateway.test.ts src/storage.test.ts`. Paste the summary line.
- Done when: all pass; with the cap removed `backoffDoublesUpToCapWithJitter` fails, with `max` replaced by the welcome value alone `resumesAboveStoredWhenServerIsBehind` fails (session checks, then restores).

### WK2-3 Pedometer steps with positions (0.25 d, Day 2, branch `w5/week-2`)

#### WK2-3.a Positions carry the steps taken since the last one

**WK2-3.a.1** Pedometer. Subagent: `alex-mobile`. Files: `mobile/package*.json`, `mobile/app.json`, `mobile/src/steps.ts`, `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx`.

- [ ] `npx expo install expo-sensors`; `app.json` plugin as the "Pedometer permission texts" row.
- [ ] `steps.ts`: `startSteps(pedometer = Pedometer)` asks permission and availability; returns `{ available: boolean, take(): number, stop() }`, where `take()` returns the steps counted since the previous `take()` (cumulative count from `watchStepCount` minus the last taken), never negative. Unavailable or refused → `available: false`, `take()` returns 0.
- [ ] `gateway.ts` `sendPosition(fix, steps)` puts `steps` in the frame (integer, at least 0).
- [ ] `PlayScreen` calls `take()` for each position sent and shows "Step counter off" (section 1 row) when `available` is false.
- Verify: `cd mobile && npm run typecheck && npm test`. On the AVD: the note shows (the emulator has no step sensor) and positions carry `steps: 0` (mock log).
- Done when: typecheck exit 0, tests pass, the AVD shows the note.

#### WK2-3.b Steps are proved by tests

**WK2-3.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/steps.test.ts`, `mobile/src/gateway.test.ts`.

- [ ] `steps.test.ts` with a fake pedometer: `takeReturnsDeltaSinceLastTake`, `takeNeverNegative`, `refusedPermissionIsUnavailable`, `noSensorIsUnavailable`, `stopRemovesSubscription`.
- [ ] `gateway.test.ts`: `positionCarriesSteps`.
- Verify: `cd mobile && npx jest src/steps.test.ts src/gateway.test.ts`. Paste the summary line.
- Done when: all pass.

### WK2-4 Safety screen at >20 km/h (0.25 d, Day 2, branch `w5/week-2`)

#### WK2-4.a The overlay shows while moving fast

**WK2-4.a.1** Safety. Subagent: `alex-mobile`. Files: `mobile/src/safety.ts`, `mobile/src/components/SafetyOverlay.tsx`, `mobile/src/screens/PlayScreen.tsx`.

- [ ] `safety.ts`: `nextSafety(state, speedKmh)` pure function with `SAFETY_SPEED_KMH` and `SAFETY_FIXES`: shown after 2 fixes in a row above 20; hidden after 2 fixes in a row at or below 20; a missing or non-finite speed counts as at or below 20.
- [ ] `SafetyOverlay.tsx` as the "Safety overlay" row, `accessibilityRole="alert"`.
- [ ] `PlayScreen` feeds every fix to `nextSafety`, shows the overlay over map and panel; positions keep being sent.
- Verify: `cd mobile && npm run typecheck && npm test`. On the AVD: `npm run walk` with a 30 km/h route is not available, so the session sends two `adb emu geo fix` points 200 m apart 2 s apart, twice, and screenshots the overlay; then two points 2 m apart hide it.
- Done when: typecheck exit 0, tests pass, overlay seen and hidden on the AVD.

#### WK2-4.b Safety is proved by tests

**WK2-4.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/safety.test.ts`, `mobile/src/screens/PlayScreen.test.tsx`.

- [ ] `safety.test.ts`: `oneFastFixDoesNotShow`, `twoFastFixesShow`, `oneSlowFixKeepsItShown`, `twoSlowFixesHide`, `exactlyTwentyCountsAsSlow`, `missingSpeedCountsAsSlow`.
- [ ] `PlayScreen.test.tsx`: `safetyOverlayShowsAndPositionsContinue`.
- Verify: `cd mobile && npx jest src/safety.test.ts src/screens/PlayScreen.test.tsx`. Paste the summary line.
- Done when: all pass; with `>` changed to `>=` `exactlyTwentyCountsAsSlow` fails (session checks, then restores).

### WK2-5 The map follows the player; the drawing glitch is fixed (0.50 d, Day 2, branch `w5/week-2`)

#### WK2-5.a The camera follows, and cells always draw with their fill

**WK2-5.a.1** Follow and glitch. Subagent: `alex-mobile`. Files: `mobile/src/screens/PlayScreen.tsx`.

- [ ] Following on at start. Each fix while following → `animateCamera` (section 1 row). `onPanDrag` → following off and the "Re-centre" button shows; the button → following on and an immediate camera move.
- [ ] Glitch: reproduce on the AVD (mock running, stop the mock, tap "Retry" after starting it again while moving to another cell with `geo fix`). Find the cause in the code before changing anything and write it in the report (file, line, why). Fix the cause in `PlayScreen.tsx`. If the cause is in `react-native-maps` and the fix needs a choice (a library upgrade, a workaround such as remounting polygons), stop and report it as Blocked with a recommendation.
- Verify: `cd mobile && npm run typecheck && npm test`. On the AVD: `npm run walk`: the dot stays on screen for the whole route without panning (screenshots every 8 s); drag the map: the button shows and the camera stops; tap it: back on the dot. The glitch steps repeated 5 times: no cell with stroke and no fill.
- Done when: typecheck exit 0, tests pass, the walk and the 5 glitch runs as described, the cause written down.

#### WK2-5.b Follow is proved by tests

**WK2-5.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/screens/PlayScreen.test.tsx`.

- [ ] The `react-native-maps` mock gains an `animateCamera` spy and fires `onPanDrag`. Cases: `cameraFollowsEachFix`, `dragStopsFollowingAndShowsRecentre`, `recentreResumesFollowing`, and one case named after the glitch cause the report gives, which fails on the old code.
- Verify: `cd mobile && npx jest src/screens/PlayScreen.test.tsx`. Paste the summary line.
- Done when: all pass.

### WK2-6 Team screen (points, top hexes, alerts) (0.50 d, Day 3, branch `w5/week-2`; alerts are first to cut)

#### WK2-6.a The Team tab shows points, top hexes and alerts

**WK2-6.a.1** Team. Subagent: `alex-mobile`. Files: `mobile/src/screens/TeamScreen.tsx`, `mobile/src/alerts.ts`, `mobile/src/api.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/App.tsx`.

- [ ] `api.ts`: `fetchTeamRanks()` (`/v1/leaderboards/teams`), `fetchDominance(from, to)` (`/v1/stats/dominance?from&to&limit=200`), `fetchPlayerRanks()` (`/v1/leaderboards/players?limit=200`), bearer as `fetchHexes`.
- [ ] `alerts.ts`: `nextAlerts(alerts, lastContested, frame, myTeam, now)` pure, rule and text as the "Alert text" row; the alert list lives in `App.tsx` state and `PlayScreen` reports each `hexProgress` frame up.
- [ ] `TeamScreen`: sections "Points" (three rows in rank order, team colour, your team bold; "No points yet" for an empty list), "Top hexes" (row format and empty text as section 1), "Alerts" ("No alerts" when empty). Loads on each tab focus (`useFocusEffect`). Each section shows "Loading", its error and "Retry" alone.
- Verify: `cd mobile && npm run typecheck && npm test`. On the AVD with the mock: the Team tab shows RED 120, BLUE 90, GREEN 30, the top hexes, and an alert after standing in a `BLUE` cell another team contests (mock `MOCK_TEAM=RED` second client by `node` one-liner given in the report).
- Done when: typecheck exit 0, tests pass, the three sections seen on the AVD.

#### WK2-6.b Team is proved by tests

**WK2-6.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/alerts.test.ts`, `mobile/src/screens/TeamScreen.test.tsx`, `mobile/src/api.test.ts`.

- [ ] `alerts.test.ts`: `contestedOwnHexAlertsOnce`, `otherTeamsHexDoesNotAlert`, `uncontestedThenContestedAlertsAgain`, `keepsNewestTwenty`, `textUsesFourCharacters`.
- [ ] `TeamScreen.test.tsx`: `showsPointsInRankOrder`, `emptyPointsShowsNoPointsYet`, `topHexesAreMyTeamsTopFive`, `dominanceErrorShowsRetryAndPointsStillShow`.
- [ ] `api.test.ts`: `dominanceAsksSevenDaysUtc` (fake date).
- Verify: `cd mobile && npx jest src/alerts.test.ts src/screens/TeamScreen.test.tsx src/api.test.ts`. Paste the summary line.
- Done when: all pass.

### WK2-7 Profile screen (0.25 d, Day 3, branch `w5/week-2`; season stats are second to cut)

#### WK2-7.a The Profile tab shows the player

**WK2-7.a.1** Profile. Subagent: `alex-mobile`. Files: `mobile/src/screens/ProfileScreen.tsx`, `mobile/src/api.ts`.

- [ ] Sections: "You" (handle, team in its colour, from `fetchMe`), "Season" (rank and score, or "Not ranked yet"), "Sanctions and warnings" ("None"). Loads on each tab focus; per-section error and "Retry".
- Verify: `cd mobile && npm run typecheck && npm test`. On the AVD with the mock: the three sections. Screenshot.
- Done when: typecheck exit 0, tests pass, the screen seen.

#### WK2-7.b Profile is proved by tests

**WK2-7.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/screens/ProfileScreen.test.tsx`, `mobile/src/api.test.ts`.

- [ ] `showsHandleAndTeam`, `showsRankAndScore`, `absentFromLeaderboardShowsNotRankedYet`, `sanctionsShowNone`, `meErrorShowsRetry`.
- Verify: `cd mobile && npx jest src/screens/ProfileScreen.test.tsx`. Paste the summary line.
- Done when: all pass.

### WK2-8 Agent v0: rule-only loop calling MCP tools (1.00 d, Day 1 to 2, branch `w5/week-2`)

#### WK2-8.a Cases can say where they are, and seeded cases exist

**WK2-8.a.1** Contract draft and fixtures. Subagent: `alex-agent`. Files: `contracts/mcp/tools.json`, `agent-mock-mcp/src/main/resources/canned/list_suspicion_cases.json`, `contracts/fixtures/fairplay.signals.v1/*.json`, `contracts/README.md`.

- [ ] `tools.json`: `list_suspicion_cases` output case item gains optional `zone` (`type: string`, description "Known false-positive zone the case's evidence lies in, by name from get_known_false_positive_zones; absent when none"). Not added to `required`.
- [ ] Canned case and the three fixtures as section 1.
- [ ] `contracts/README.md`: one line in "Open for the workshop": "`zone` on a suspicion case (W5 draft; W2 emits, W4 projects and serves)".
- Verify: `python -c "import json,glob; t=json.load(open('contracts/mcp/tools.json')); [json.load(open(f)) for f in glob.glob('contracts/fixtures/fairplay.signals.v1/*.json')]; print('ok', len(glob.glob('contracts/fixtures/fairplay.signals.v1/*.json')))"` and `cd agent-mock-mcp && ./mvnw -B verify`. Paste both.
- Done when: `ok 3`; `MockMcpIT` 4 pass; the canned output still validates against the tool's output schema (the session checks with `jsonschema`).

#### WK2-8.b A run gathers, groups, validates and proposes

**WK2-8.b.1** Rule-only loop. Subagent: `alex-agent`. Files: `agent/src/main/java/cityconquest/agent/*.java`, `agent/src/main/resources/application.yml`.

- [ ] `RunController`: request, responses and run JSON exactly as section 1 ("Agent request", "Agent responses", "Run JSON"). Run storage stays in memory in this task; WK2-9 moves it to `agentdb`. `dryRun: false` accepted.
- [ ] New class `RuleLoop` with the four steps: gather (section 1 "Gather"; an MCP failure or the 20 s deadline → 502), group (by pattern and zone as "Agent v0 actions"), validate ("Validator"), act (propose calls only when `dryRun` is false; at most 8, sanctions first in case order, then dismissals). Uses the existing `McpSyncClient`.
- [ ] `X-Agent-Run-Id` as section 1, added to W4's customizer bean in `AgentApplication`.
- [ ] Rationale and pattern texts as section 1. `CannedChatModel` and `LLM_MODE` stay as they are; the rule-only loop makes no model call.
- [ ] A propose answer with `isError` (`arena-mcp` answers "Ledger proposal API is disabled" until W1 lands) → the proposal is kept in `proposals` with `proposalId` null and the error text under a field `error`; the run still completes.
- Verify: `cd agent && ./mvnw -B verify`, then with the mock MCP running (`cd agent-mock-mcp && ./mvnw spring-boot:run`) and the agent (`./mvnw spring-boot:run`): `curl -s -X POST localhost:8091/v1/runs -H 'Content-Type: application/json' -d '{"dryRun":false,"day":"2026-12-09"}'`. Paste the summary line and the response.
- Done when: `BUILD SUCCESS`; the response is the "Expected rule-only run on the mock" row (first run).

#### WK2-8.c The loop's rules are proved by tests

**WK2-8.c.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`, `agent-mock-mcp/src/test/**`.

- [ ] `RuleLoopTest` (unit, fake MCP calls): `teleportWithMockFlagIsSuspended`, `speedOnlyBelowThresholdIsUnclear`, `speedOnlyWithScore95IsWarned`, `caseInZoneWithMatchingRulesIsDismissed`, `caseInZoneWithOtherRuleIsNotDismissed`, `caseWithoutZoneIsOutsideEveryZone`, `atMostEightProposals`, `sanctionPlayersAreExactlyCasePlayers`, `dryRunCallsNoProposeTool`, `proposeErrorKeepsProposalWithError`.
- [ ] `AgentRunIT` updated to the new JSON; adds `runOnStubFilesExpectedProposals` (stub server serves the canned cases), `runSendsAgentRunIdHeader`, `gatherDeadlineGives502` (stub sleeps past a test deadline set by property `agent.gather-deadline`, default `20s`).
- Verify: `cd agent && ./mvnw -B verify`. Paste the Surefire and Failsafe lines.
- Done when: all pass; with the ≥ 2 hits check removed `speedOnlyBelowThresholdIsUnclear` fails (session checks, then restores).

### WK2-9 `dedupe_key`, run lease, `agentdb` runs and steps (0.50 d, Day 2, branch `w5/week-2`)

Needs Docker running (Alex starts Docker Desktop).

#### WK2-9.a Runs, steps and links live in agentdb, one run at a time

**WK2-9.a.1** agentdb. Subagent: `alex-agent`. Files: `agent/pom.xml`, `agent/src/main/**`.

- [ ] Dependencies as section 0 (approved list). `application.yml` "agentdb config" row. `V1__agent.sql` with the four tables of section 1.
- [ ] `AgentStore` (JDBC): insert run `RUNNING`, append steps (one per step kind, plus one per MCP call with `tool`, `input`, `output`), finish run with `result` JSON, read run by ID. `GET /v1/runs/{id}` reads from here; the in-memory map is removed.
- [ ] Lease with the SQL of section 1, taken before gather and released in `finally`.
- [ ] `dedupe_key` per proposal; a key already in `proposal_link` → listed in `skipped`, not proposed; a successful propose (non-null `proposalId`) inserts its link; a dry run inserts none.
- Verify: `docker info` answers; `cd agent && ./mvnw -B verify`. Then `make up`, the mock MCP and the agent with `AGENTDB_URL=jdbc:postgresql://localhost:5433/agentdb` and `READDB_PASSWORD` from `.env`: two `POST /v1/runs` for `2026-12-09`; two parallel `POST /v1/runs` (`curl ... & curl ...`). Paste the responses.
- Done when: `BUILD SUCCESS`; the second run shows 0 proposals and 2 skipped; of the two parallel runs one is 201 and one 409.

#### WK2-9.b The lease and dedupe are proved by tests

**WK2-9.b.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`.

- [ ] `AgentDbIT` (Testcontainers Postgres, `@ServiceConnection`, stub MCP server): `runAndStepsAreStored`, `secondRunSkipsLinkedKeys`, `dryRunStoresNoLinks`, `twoConcurrentRunsOneWins` (two threads, a latch in the stub's `list_suspicion_cases`), `expiredLeaseIsTakenOver`, `failedRunReleasesLeaseAndIsStoredFailed`.
- [ ] `AgentRunIT` and `mcpServerDownReturns502AndStoresNoRun` become `mcpServerDownReturns502AndStoresFailedRun`.
- Verify: `cd agent && ./mvnw -B verify`. Paste the Failsafe line.
- Done when: all pass; with the `WHERE agent_lease.expires_at < now()` clause removed `twoConcurrentRunsOneWins` fails (session checks, then restores).

### WK2-10 Phone access, OpenAPI, compose (0.25 d, Day 3, branch `w5/week-2`)

#### WK2-10.a Phones on the laptop's Wi-Fi reach the real services

This session's own task (no subagent: one small file).

- [ ] `docker-compose.lan.yml` as section 1.
- Verify: `docker compose -f docker-compose.yml -f docker-compose.lan.yml --profile w2 --profile w4 config | grep -A3 "published: \"808[125]\""` shows `host_ip: 0.0.0.0` for the three, and plain `docker compose --profile w2 --profile w4 config` still shows `127.0.0.1`.
- Done when: both outputs as described; the run command for the walk is written in the glossary's Hand-offs.

#### WK2-10.b The agent's API and compose block match the code

**WK2-10.b.1** OpenAPI and compose. Subagent: `alex-agent`. Files: `contracts/openapi/agent.yaml`, the `agent` block of `docker-compose.yml`.

- [ ] `agent.yaml`: request with `day`, `dryRun` false allowed, 409, the new `Run` fields; version `0.2.0-draft`; `/trace` stays `planned`.
- [ ] Compose `agent` block as the "Compose `agent` service" row.
- Verify: `python -c "import yaml;d=yaml.safe_load(open('contracts/openapi/agent.yaml'));print(d['openapi'],d['info']['version'],sorted(d['paths']['/v1/runs']['post']['responses']))"`; `docker compose config -q && make up && docker compose --profile w5 up -d --build --wait`; `curl -s -X POST localhost:8091/v1/runs -H 'Content-Type: application/json' -d '{"dryRun":true,"day":"2026-12-09"}'`; `docker stats --no-stream agent agent-mock-mcp`.
- Done when: `3.1.0 0.2.0-draft ['201', '400', '409', '502']`; both services `(healthy)`; the dry run lists 2 proposals with `proposalId` null and creates no link; each container under 300 MiB.

#### WK2-10.c Definition of done for the agent (§5)

This session's own check.

- [ ] Runs under `make up` with profile `w5` and a healthcheck (WK2-10.b); unit and Testcontainers tests pass in CI (WK2-last); OpenAPI updated (WK2-10.b); idempotent by `dedupe_key` (WK2-9); writes only `agentdb`.
- Done when: each line has its evidence in the glossary.

### WK2-11 Alex's own checks

#### WK2-11.a Real phone: walking into a hex fills the ring

Alex's own. Do not mark it done.

- Laptop and phones on the same Wi-Fi. `make up`, then `docker compose -f docker-compose.yml -f docker-compose.lan.yml --profile w2 --profile w3 --profile w4 up -d --wait`; `mobile/.env` with the laptop's LAN address for `EXPO_PUBLIC_GATEWAY_WS_URL` (`ws://<ip>:8082/play`), `EXPO_PUBLIC_QUERY_URL` (`http://<ip>:8085`), `EXPO_PUBLIC_LEDGER_URL` (`http://<ip>:8081`); `npx expo start --port 8086`; open in Expo Go on the iPhone and on the Android phone; allow the Windows firewall prompt for private networks.
- Join on each phone, walk into a hex, watch the ring fill; toggle airplane mode for 20 s: banner, then resume.

#### WK2-11.b Outdoor GPS test with Abud (hysteresis tuning, risk 6)

Alex's own, with Abud (W2). Do not mark it done. Record what changing hex felt like (about 15 m past the border after 2 fixes, per Abud's decision 6) and the phones' reported accuracy, in the glossary.

### WK2-last Integrate and hand over (0.25 d, last, this session)

- [ ] On `w5/week-2` rebased on the latest `origin/main`: `cd mobile && npm run typecheck && npm test && npm run test:mock`; `./mvnw -B verify` in `agent/` and `agent-mock-mcp/`; `make down && make up` green.
- [ ] The row's "Done when", as far as this machine allows: airplane-mode toggle on the AVD with the mock (WK2-2.a) and with the real gateway (`--profile w2`); the rule-only run against the mock MCP for `2026-12-09` (2 proposals, 1 unclear); `make replay-fixtures TOPIC=fairplay.signals.v1` with `--profile w4`, then the agent with `MCP_URL` at `arena-mcp`, `MCP_AUTH_TOKEN=dev-mcp-proposer`: the read path returns the 3 seeded cases and the propose answers carry "Ledger proposal API is disabled" (waits on W1).
- [ ] Push `w5/week-2` and open its PR to `main`. The PR lists what was verified and what is waiting for Alex (WK2-11) and for W1/W2/W4 (`POST /v1/proposals`, `zone` on cases).
- [ ] Glossary complete: every ID of this prompt is under Done or Blocked, and Hand-offs lists what other lanes can now use.
- [ ] Alex's checks, listed and not claimed: WK2-11.a on the iPhone and the Android phone; WK2-11.b with Abud; the Friday demo with the other lanes.
- Done when: every box is ticked or listed as Alex's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `<ID> done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known on Day 1: W1 `POST /v1/proposals` (real proposals); W2 and W4 agreeing to `zone` on a case; the contracts workshop (WK1-1.c); the MCP spec version (WK1-7).
- **Not finished on Day 3:** each ID, what is left, and its place in the cut order (alerts, season stats, join screen).
- **Checks for Alex:** what you could not run here.
- **For the Friday demo:** what the other lanes should know before integrating.

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 2

- The app shows Map, Team and Profile tabs after a join; it survives an airplane-mode toggle with the banner, backoff and a `deviceSeq` that keeps rising; positions carry steps; the safety overlay works at the 20 km/h rule; the map follows the player.
- A rule-only run on the seeded cases files the expected proposals through MCP, stores its run and steps in `agentdb`, skips repeated `dedupe_key`s and refuses a concurrent run with 409.
- `docker-compose.lan.yml`, the `fairplay.signals.v1` fixtures, the `zone` draft and `agent.yaml` 0.2.0-draft are on the PR and in Hand-offs.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `alex/GLOSSARY.md` matches the state of the branch.
