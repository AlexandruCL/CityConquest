# Prompt: Alex's Week 3 (W5 Mobile + Agent, CityConquest)

**Status: prompt completed and checked against `IMPLEMENTATION_PLAN.md` on Day 1, Wednesday 2 December 2026. Approved by Alex on Day 1, with the team's agreement to the cross-lane asks (section 1). Merged to `main` through its own PR (branch `w5/week-3-prompt`). Implementation not started.**

You are implementing Alex's part of Week 3 (Day 1 to Day 3, Wednesday 2 to Friday 4 December 2026) in this repository. Follow the checklist in section 3 in order, except where it says agent tasks run in parallel. Tick a box only after its verify command has run and passed.

Goal from the plan: *Every hazard H1 to H15 has a passing test, and the agent proposes sanctions that a moderator approves in the console.*

Done when, for this lane: *Agent run on a seeded night produces the proposals from the PDF sample (§3.10); a simulated 429 falls back and finishes (H15).*

Words used in this file:

- **Alex** is the owner. Their lane is **W5 Mobile + Agent**: the React Native app, the `fair-play steward` agent and the match recap, with the LLM provider chain and the demo fallback as the secondary duty.
- **Day n** is a working day of this block. Day 1 is Wednesday 2 December 2026, Day 3 is Friday 4 December 2026. The plan's Week 3 is Monday 30 November to Friday 4 December; Alex runs this block on its last three days (see section 1).
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `D:\CityConquest\C-CityConquest-design.pdf`. Read it with `pdftotext -raw C-CityConquest-design.pdf <scratch file>`.
- **The mobile worktree** is `D:\CityConquest-w5-mobile`, a `git worktree` of this repository with branch `w5/week-3-mobile` checked out (created in WK3-0).
- IDs: `WK3-4` is a task, `WK3-4.a` a subtask, `WK3-4.a.1` an agent task.

## 0. Ground rules

- **Alex takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Alex, with your recommendation. Nothing uses the recommendation until Alex answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask.
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **The block ends on Day 3 (Friday 4 December).** Each task carries its day budget. When a task has used its budget and is not done, stop and tell Alex: carrying on, cutting (the cut order in section 1) or moving it is their decision.
- **Contract first.** `contracts/` holds the schemas, fixtures, topic table, OpenAPI files and tool schemas. It is not frozen yet (`contracts/README.md`, "Status: DRAFT, not frozen", checked Day 1): the files this prompt writes there are drafts for the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Alex, who takes it to the team.
- **Nobody waits for another person's service.** When another lane's service has not landed, work against its fixtures (`make replay-fixtures`), its stub or a mock built from the contract.
- **No service except `game-ledger` writes `gamedb`.** The agent writes only `agentdb`. The one W5 write outside it is `make load-zones` (WK3-5), into W4's `arena_read.false_positive_zone`, agreed by Capa and Ionut (W3 D1).
- **Week 3 is Week 3.** These belong to Week 4 and are not built now: match recap; the live capture-hold trigger from `SuspicionRaised` (`propose_capture_hold`, the `cc-agent-trigger` mini-run); the agent dry-run polish; the recorded agent run as the demo fallback (not the same thing as `LLM_MODE=recorded` below); mobile polish beyond WK3-10; demo APK or Expo link; demo script slides. Not in any week yet: Keycloak PKCE in the app, the Keycloak token in the `/play` handshake, client credentials for the agent, a `traceparent` header on the `/play` handshake, the 04:00 schedule, the morning report in the moderation queue.
- Auth: the app and the agent stay on `AUTH=dev` (Alex, W3 D1). The app sends `Authorization: Bearer dev-<playerId>`; the agent sends `MCP_AUTH_TOKEN` (`dev-mcp-proposer` for `arena-mcp`).
- No library beyond the design's stack without Alex's approval. Approved: everything approved in Weeks 1 and 2 (`alex/GLOSSARY.md`, Decisions). Nothing new this block: the provider chain uses the Spring AI OpenAI starter already in `agent/pom.xml`, JSON logs use logback's own `JsonEncoder`, test stubs use the JDK `com.sun.net.httpserver.HttpServer`.
- Nothing is installed on this machine by an agent. `npm ci` in the mobile worktree is part of WK3-0. Ollama is not installed and is not needed (Alex, W3 D1). If a tool is missing, stop and tell Alex.
- No secrets in git, in a container image or in an app bundle. `.env` stays out of git; `.env.example` is committed with key names and empty values only. LLM keys live only in `.env` and reach only the `agent` container.
- Work on two branches, both created from `origin/main` once the prompt PR is merged (`810ab20` before it, on Day 1): `w5/week-3-agent` holds `alex/` (prompt, glossary), the plan updates, the `contracts/README.md` lines, the agent track and the session's own tasks; `w5/week-3-mobile` (in the mobile worktree) holds the mobile track and its contract drafts. PR order: `w5/week-3-agent` first, then `w5/week-3-mobile` rebased on `main` after the first is merged (the session resolves the `alex/GLOSSARY.md` conflict by keeping both sets of lines). Open a PR only after its verify commands pass and CI is green. Alex merges; this session never merges into `main`. `main` is the team's: a broken `main` blocks five people.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Mobile: a check that needs a real phone, GPS or a mobile network is Alex's. Do not mark it done from an emulator or a unit test. Service addresses come from app config, never from a hard-coded host. No emulator and no `adb` until Alex says so (Week 2 decision, still in force).
- Agent: the agent only proposes. A moderator approves and the ledger applies. LLM provider keys live in `.env` on the service side. Tests and day-to-day runs use the mock MCP server and recorded model replies (`LLM_MODE=recorded`); a live LLM call runs only in WK3-6.b, when Alex says go.
- Service lane: `agent` and `agent-mock-mcp` run under `docker compose --profile w5` with a healthcheck inside 300 MB each (design §3.13).
- Write in `alex/` only. Other members' folders are read-only.
- **Keep `alex/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Alex a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.

## 1. Current state (checked on Day 1, Wednesday 2 December 2026)

- **Week 2 left:** every ID done (PR #20, merged 26 November) except Alex's own WK2-11.a (real-phone walk) and WK2-11.b (outdoor GPS test with Abud), carried into this block as WK3-11.a and WK3-11.b; and the workshop items in Blocked. Two small follow-ups carried in by Alex: Retry on Team and Profile has no button look; the mock never sends `contested: true` (WK3-10).
- **`main`:** `810ab20` ("Merge pull request #26 from AlexandruCL/abud"). No open PRs. The last `build` runs on `main` are green (`810ab20`, `cbc1109`).
- **Merged from other lanes since Week 2:** W1 Keycloak realm, contract drafts (#21), token checks, `PlayerJoined`, proposals with approve and reject, sanctions, team points (#22, #23, #24); W3 start-up re-sync, `CaptureRejected`/`CaptureReverted` handling, labelled cheaters, the seeded night, chaos v1 (#25); W2 gateway fan-out (`hexProgress`, `hexCaptured`, `alert` SANCTIONED), `fairplay-detector` with real `SuspicionRaised` and `zone`, `AUTH=oidc` on `/play` (#26).
- **Pushed, not merged:** Abud's Week 3 on branch `abud` (`469042e`, CI green): admission control 200 sockets/s with HTTP 503 at the handshake, the client reconnect policy uniform(1, min(30, 2 + n/2)) s, `/play` AsyncAPI 1.0.0, rule changes per zone from applied `DETECTOR_RULE` proposals, `traceparent` on pings and signals. Nothing in this block needs it merged; WK3-7 follows its policy.
- **What exists that this block builds on:**
  - `agent/` (`fairplay-steward`, 8091): `RunController` (`POST /v1/runs {dryRun, day}`, `GET /v1/runs/{id}`, lease, 409, 502), `RuleLoop` (gather 4 reads in parallel with the 20 s deadline, `group`, `validate`, `act` for `propose_sanction` and `propose_case_dismissal`, `X-Agent-Run-Id` through `McpSyncHttpClientRequestCustomizer` and a transport context), `AgentStore` (JdbcClient on `agentdb`), `CannedChatModel` (`LLM_MODE=canned` only), Flyway `V1__agent.sql` (`agent_run`, `agent_step` with `kind` check `GATHER`, `GROUP`, `VALIDATE`, `ACT`, `REPORT`, `proposal_link`, `agent_lease`). `spring.ai.openai.chat.temperature: 0.1` is set, no OpenAI model is built (`spring.ai.model.chat: none`). Tests: `RuleLoopTest` (10), `LlmModeTest` (1), `AgentRunIT` (11), `AgentDbIT` (6); `AgentRunIT` and `AgentDbIT` use Testcontainers Postgres, so `./mvnw -B verify` in `agent/` needs Docker.
  - `agent-mock-mcp/` (8090): the 11 tools from `canned/<tool>.json`. Canned zones are `tram_line_1` `[SPEED]` and `old_town` `[ACCURACY, TELEPORT]` (not the detector's names); three canned cases; dominance with no hex above 0.9; `list_proposals` entries carry only `proposalId`, `status`, `outcome`. `MockMcpIT` (4).
  - `mobile/`: Expo SDK 58. `src/gateway.ts` (`connectGateway(url, playerId, handlers, deps)`, `BACKOFF_BASE_MS` 1000, `BACKOFF_CAP_MS` 30000, full jitter, `expo-network` listener; frames other than `welcome` and `hexProgress` are logged and ignored), `App.tsx` (tabs Map, Team, Profile; alert state for Team), `src/screens/ProfileScreen.tsx` ("Sanctions and warnings: None"), `src/screens/TeamScreen.tsx`, `src/components/Banner.tsx`, `src/api.ts` (`fetchMe` maps `id`, `handle`, `teamId`); `dev/mock-gateway.mjs` (ledger stand-in on 8081, `/play` on 8082, query routes on 8085, `contested: false` always, one team per mock process from `MOCK_TEAM`). 90 Jest tests, 14 mock tests.
  - Real services: ledger `POST /v1/proposals`, approve, reject on `main` (Ionut's Hand-offs, W2 D1); `PlayerSanctioned` on `game.events.v1`; `arena-mcp` registers `propose_sanction` and `propose_case_dismissal` only, off until `LEDGER_PROPOSALS_ENABLED=true`; `arena-query` `GET /v1/proposals` returns each proposal as its `ProposalCreated` body merged with its latest state (`proposalType`, `status`, `dedupeKey`, `caseIds`, `playerIds`, `pattern`, `level`, `occurredAt`); `get_known_false_positive_zones` reads `arena_read.false_positive_zone` (`zone` text, `rules` jsonb array), which nothing fills: it returns `{"zones": []}`; `fairplay-detector` (profile `w2`, 8084) emits cases with `zone` `old_town` or `tram_corridor` and `features`, but no hexes; the gateway sends `alert` SANCTIONED (fields `level`, `sanctionVersion`, `endsAt`) and `hexCaptured`, and nothing for `CaptureReverted`; the ledger's `Player` has `sanctionVersion` and no list of sanctions; W4's console (`arena-console`, profile `w4`, `127.0.0.1:5173`) has a moderation view (`web/src/Panels.tsx`).
- **Does not exist yet, and who adds it:** the provider chain and `LLM_MODE` `recorded`/`live`/`rule-only` (WK3-1); pre-group by pattern and location, the diagnose step (WK3-2); the Week 3 validator, the mask, rule and weight actions, `tools/list` check, skip reasons (WK3-3); `V2__trace.sql`, `GET /v1/runs/{id}/trace`, JSON logs, `traceparent` (WK3-4); `scripts/load-zones.sh`, `make load-zones` (WK3-5); the W2 reconnect policy in the app (WK3-7); `alert` `CAPTURE_REVERTED` and the notice banner (WK3-8); `sanctions` on `/v1/players/me` and its Profile section (WK3-9); Retry look and mock contested (WK3-10).
- **"You need" this week, from the lane file:**
  - MCP server: **landed**, `arena-mcp` with the 5 read tools, `propose_sanction` and `propose_case_dismissal`; proposals reach the ledger once `LEDGER_PROPOSALS_ENABLED=true` (W1's endpoint is on `main`). The other propose tools are W4's Week 4. Fallback for them: the mock MCP.
  - Cases: **landed**, W2's detector (Abud's Hand-offs: "Real `SuspicionRaised` on `fairplay.signals.v1`"). On the night scenario: 7 teleporters `[MOCK_FLAG, TELEPORT]` at 0.94; 23 tram riders `[SPEED, STEPS]` at 0.76 in `tram_corridor`; 18 multipath `[ACCURACY]` at 0.3, 16 in `old_town` and 2 outside it; 0 cases for mixed, dominance and honest bots (Abud's WK2-e2e).
  - Seeded night: **landed**, W3 (Fabi's Hand-offs): `make up-bots N=<n> BOTS_SCENARIO=night` (at least 85 bots), `make down-bots`, `make load-labels`.
  - Known false-positive zones: **not landed.** W4 has not filled them (Abud asked Capa to seed `old_town` → `[ACCURACY]`, `tram_corridor` → `[SPEED, STEPS]`). Answer: WK3-5, with Capa's and Ionut's agreement.
- **Messages from other lanes to W5 (their glossaries):** Abud, Week 2: teleporters are exactly `[MOCK_FLAG, TELEPORT]` at 0.94, so the sanction rides on the two hits; treat `SPEED`+`STEPS` like `SPEED` (WARN outside a zone, dismissable inside one); `/play` has `hexCaptured` and `alert` (SANCTIONED), unknown frames are ignored; send the Keycloak token in the handshake under `AUTH=oidc` (not this block). Abud, Week 3 (branch `abud`): reconnect with uniform(1, min(30, 2 + n/2)) s; an optional handshake `traceparent` (not this block); `propose_detector_rule` now has a consumer, parameter names in `fairplay/README.md`, example `TELEPORT`/`accuracyGateM`/30/`old_town`. Fabi: the seeded night is ready (above); a run covers only its own length, so the design's 7-day dominance row needs a long run. Ionut: `POST /v1/proposals`, approve and reject are on `main`; `LEDGER_PROPOSALS_ENABLED=true` turns them on in `arena-mcp`.
- **The contract:** draft, not frozen. This block reads `contracts/mcp/tools.json`, `contracts/openapi/{agent,ledger}.yaml`, `contracts/schemas/{PlayAlert,PlayHexCaptured,ProposalEvent}.schema.json`, `contracts/play-draft.md`, `contracts/topics.md`, `fairplay/README.md` (case fields, zones, rule parameters). It writes `contracts/mcp/tools.json` (optional `hexes` on a case), `contracts/openapi/agent.yaml` (0.3.0-draft), `contracts/README.md` (open points), `contracts/schemas/PlayAlert.schema.json` (kind `CAPTURE_REVERTED`, W5 draft for W2), `contracts/openapi/ledger.yaml` (optional `sanctions` on `Player`, W5 draft for W1), `contracts/play-draft.md` (mock notes).
- **Toolchain on this machine:** JDK 25.0.5 (`java -version`); Node v26.7.0 (`node -v`; CI uses Node 24); GNU make 4.4.1; `gh` logged in; `pdftotext`; Docker Compose v5.8.1. **Docker Desktop is stopped** (`docker info` cannot reach `dockerDesktopLinuxEngine`): Alex starts it before WK3-0's agent baseline. `adb` present, no device attached. Ollama not installed. No LLM key in `.env` (8 lines, none for a provider).
- **Verify targets used below:** `npm run typecheck`, `npm test`, `npm run test:mock` in `mobile/`; `./mvnw -B verify` in `agent/` and `agent-mock-mcp/`; `make up`, `make up-bots`, `make down-bots`, `make load-labels`, `make replay-fixtures TOPIC=<topic>`; `docker compose ... config`. All exist. `make load-zones` is created by WK3-5.
- **Devices and networks:** Alex's iPhone and a teammate's Android phone, on the same Wi-Fi as the laptop (WK3-11.a); campus outdoors with Abud (WK3-11.b). AVD `cityconquest` exists but is not used without Alex's go.

### Values the plan and the design leave open

Alex's decisions (all Day 1, Wednesday 2 December):

| Decision | Value |
|---|---|
| Block dates | Day 1 Wednesday 2 December to Day 3 Friday 4 December 2026 |
| Carry-over | WK2-11.a and WK2-11.b become Alex's own WK3-11.a and WK3-11.b; the Retry look and mock `contested` follow-ups are done this block (WK3-10). The plan row and the lane file are updated |
| Provider chain | All four links built (Gemini → Groq → GitHub Models → Ollama → rule-only). A provider whose key or base URL is empty in `.env` is skipped. Tests use recorded replies and stub HTTP servers only; one live run, on the seeded night, when Alex says go and has put keys in `.env` |
| Diagnose | No LLM tool calling. The model gets one cluster at a time and may ask for movement of up to 6 players per run; Java calls `get_player_movement_summary` and asks once more. Pattern names come from a fixed Java list (`TELEPORT_MOCK`, `SPEED_CAPTURE`, `TRANSIT_PASSENGER`, `OLD_TOWN_MULTIPATH`, `DOMINANCE`, `MIXED`) and build the `dedupe_key`; `SPEED`+`STEPS` is grouped like `SPEED` |
| Fallback (H15) | Next provider on HTTP 429, a 5xx, a 30 s timeout, a connection error, or a reply that fails the JSON schema after one retry. A provider that gave 429 is skipped for the rest of the run. All failed → the remaining clusters take the rule-only verdicts. The run records the provider of each cluster |
| Actions | All five of the design's agent actions for these patterns: sanction, dismissal, detector rule, hex mask, hex weight. The agent reads `tools/list` before acting; a tool the server does not offer puts that proposal in `skipped` with reason `tool not offered`, and the run completes |
| Hex mask input | No MCP tool returns the hexes behind a case. W5 drafts an optional `hexes` on a `list_suspicion_cases` case and asks W2 (through the plan) to emit it; until a case carries `hexes`, a mask goes to `skipped` with reason `no hexes` |
| Known false-positive zones | Alex asks Capa and Ionut; with their agreement W5 adds `scripts/load-zones.sh` and `make load-zones`, built like `make load-labels`, upserting `old_town` → `["ACCURACY"]` and `tram_corridor` → `["SPEED", "STEPS"]` into `arena_read.false_positive_zone` |
| Duplicates and repeats | Duplicate: a `PENDING` or `APPROVED` proposal from `list_proposals` with the same `dedupeKey`, or covering any of the same case IDs. Repeat: a `REJECTED` proposal from the last 14 days with the same type and the same `pattern` (dismissal, rule, mask, weight) or any of the same players (sanction). Both go to `skipped` with reason `duplicate` or `repeat` |
| Sanction level | Java sets it by pattern: `TELEPORT_MOCK` → `SUSPEND_24H`, `SPEED_CAPTURE` → `WARN`. The model may only lower it to `WARN`. No escalation for prior sanctions. At most 10 players per `propose_sanction`; at most 8 proposals per run |
| Trace | Every step and every model call in `agent_step` (provider, model, prompt, reply, tokens, latency, error); `GET /v1/runs/{id}/trace` out of `planned`; `agent.yaml` 0.3.0-draft; JSON logs with `runId` in the MDC through logback's `JsonEncoder`, as W2 |
| `LLM_MODE` | `recorded` (default, replaces `canned`; replies from `recorded/<PATTERN>.json`), `live` (the chain), `rule-only` (Java verdicts, no model). Compose keeps `recorded` unless `.env` sets it |
| Capture reversed | Abud is asked for `alert` kind `CAPTURE_REVERTED` (`h3`, restored `owner`, `ownerVersion`) from `CaptureReverted`, to the sockets following the hex. W5 drafts it in `PlayAlert.schema.json`; the mock sends it; the app shows a 4 s notice "Capture reversed: hex …abcd" |
| Sanctions on the profile | Ionut is asked for `sanctions` on `GET /v1/players/me` (active plus the last 30 days: `level`, `startsAt`, `endsAt`, `proposalId`); W5 drafts it in `ledger.yaml`; `SHADOW_FLAG` is never listed to the player. The Profile shows them or "None"; an `alert` SANCTIONED shows a notice and reloads the Profile. The mock serves the field until W1 lands it |
| Reconnect | Abud's policy replaces full jitter: delay uniform in [1, min(30, 2 + n/2)] s, n = failures in a row (0 after a `welcome`); a 503 at the handshake is a failure like any other |
| Keycloak | Nothing this block: app and agent on `AUTH=dev`; PKCE comes back in Week 4 planning |
| Process | Two branches, `w5/week-3-agent` (with `alex/`, plan, README lines; PR first) and `w5/week-3-mobile` (PR second, rebased on `main`); subagents `alex-mobile` (Sonnet 5.5, medium), `alex-agent` (Opus 5.5, high), `alex-tests` (Sonnet 5.5, medium) reused with Week 3 documents; the two tracks run in parallel |
| Seeded-night pass | The detector's actual clusters, not the sample's exact counts: one `SUSPEND_24H` sanction for the 7 teleporters; a `TRANSIT_PASSENGER` dismissal for the tram riders; an `OLD_TOWN_MULTIPATH` dismissal for the multipath cases in `old_town`; multipath cases outside `old_town` unclear; mask, rule and weight in `skipped` (`tool not offered` on `arena-mcp`); a weight only if some hex shows a team above 0.90. On the mock, all five action types appear. One recorded run and one live run |
| Mock follow-ups | Retry on Team and Profile: `Pressable`, 1 px border `#1F2937`, radius 6, padding 8 vertical and 16 horizontal, text 14, `accessibilityRole="button"`. Mock: `contested: true` while players of two or more teams stand in the cell |
| Budgets | As "Plan coverage" (5.50 agent-days; the agent track's 3.50 is 0.5 over the block); when late, apply the cut order |
| Cut order if late | 1) the mask, rule and weight actions (keep sanction and dismissal); 2) the GitHub Models and Ollama links (keep Gemini → Groq → rule-only); 3) the capture-reversed notice |
| Plan update | `IMPLEMENTATION_PLAN.md` and `plan/W5-mobile-agent.md` gain the Week 3 additions; the case-hexes request to W2 goes into the plan (section 2 dependency map) and a "From W5 (Week 3)" note in `plan/W2-edge-fairplay.md`. Alex told the team |
| Team agreement (Alex, W3 D1) | Capa and Ionut agree to `make load-zones` writing `arena_read.false_positive_zone` and the `Makefile` target; Abud agrees to emit `alert` `CAPTURE_REVERTED` and case `hexes`; Ionut agrees to implement `sanctions` on `GET /v1/players/me`, without `SHADOW_FLAG`. Until each lands, the agent and the app use the mock and the W5 drafts |
| Prompt PR | The prompt, glossary, plan updates and `alex/docs/` go to `main` first on branch `w5/week-3-prompt`; the two implementation branches start from `main` after it is merged |

Smaller values this prompt fixes so that no agent has to guess. They are not in the plan or the design. **Alex confirms them by approving this prompt**; an agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Mobile worktree | `git worktree add D:\CityConquest-w5-mobile -b w5/week-3-mobile origin/main`; `npm ci` in its `mobile/`; mobile agent tasks run with that folder as their working directory |
| Provider config (`.env.example` key names, empty values; `.env` holds the values) | `GEMINI_API_KEY`, `GEMINI_MODEL`; `GROQ_API_KEY`, `GROQ_MODEL`; `GITHUB_MODELS_TOKEN`, `GITHUB_MODELS_MODEL`; `OLLAMA_BASE_URL`, `OLLAMA_MODEL`. Defaults in `application.yml`: `GROQ_MODEL` `openai/gpt-oss-120b` (design §1.5), `GITHUB_MODELS_MODEL` `openai/gpt-4o-mini` (design §1.5); `GEMINI_MODEL` and `OLLAMA_MODEL` have no default (Blocked rows: Alex reads the Gemini Flash ID from the live model list once the key exists, and the Ollama tag if he installs it). A provider with an empty key (Ollama: empty base URL) or empty model is skipped |
| Provider endpoints | Gemini base `https://generativelanguage.googleapis.com`, completions path `/v1beta/openai/chat/completions`; Groq base `https://api.groq.com/openai`, path `/v1/chat/completions`; GitHub Models base `https://models.github.ai`, path `/inference/chat/completions`; Ollama base `${OLLAMA_BASE_URL}`, path `/v1/chat/completions`. Each base URL is also a property (`agent.llm.<provider>.base-url`) so tests point it at a stub |
| Provider calls | One `OpenAiChatModel` per provider built in code from the Spring AI OpenAI starter's API (no auto-configured model: `spring.ai.model.chat: none` stays); temperature 0.1; max output tokens 1024; timeout 30 s per call; JSON reply through Spring AI structured output into the `Diagnosis` record |
| `LLM_MODE` | `recorded` (default), `live`, `rule-only`; any other value fails start-up with "LLM_MODE must be recorded, live or rule-only"; `canned` and `CannedChatModel` are removed |
| Recorded replies | `agent/src/main/resources/recorded/<PATTERN>.json`, one per pattern except `MIXED`; a `RecordedChatModel` reads the pattern from the cluster JSON in the prompt, returns that file and fills `evidenceIds` with every evidence ID of the cluster. Files: `TELEPORT_MOCK` (`LIKELY_CHEATING`, `SANCTION`), `SPEED_CAPTURE` (`UNCLEAR`, `NONE`), `TRANSIT_PASSENGER` (`LIKELY_FALSE_POSITIVE`, `DISMISS_AND_MASK`), `OLD_TOWN_MULTIPATH` (`LIKELY_FALSE_POSITIVE`, `DISMISS_AND_RULE`), `DOMINANCE` (`LIKELY_FALSE_POSITIVE`, `WEIGHT`); `level` null, `needMovementFor` empty, one-sentence `rationale` each |
| Rule-only verdicts | `TELEPORT_MOCK` → `LIKELY_CHEATING`/`SANCTION`; `SPEED_CAPTURE` → `LIKELY_CHEATING`/`SANCTION`; `TRANSIT_PASSENGER` and `OLD_TOWN_MULTIPATH` → `LIKELY_FALSE_POSITIVE`/`DISMISS`; `DOMINANCE` and `MIXED` → `UNCLEAR`/`NONE`. Rationale "Rule-only: <pattern> on <n> cases, rule hits <list>, scores <min>–<max>." (sanction) or "Rule-only: <rule hits> inside known false-positive zone <zone>." (dismissal), as Week 2 |
| Pre-group (in this order, first match wins; zone rules from `get_known_false_positive_zones`) | `TELEPORT_MOCK`: hits contain `TELEPORT` and `MOCK_FLAG`. `TRANSIT_PASSENGER`: hits contain `SPEED`, all hits in {`SPEED`, `STEPS`}, the case's `zone` is known and its rules contain every hit. `SPEED_CAPTURE`: hits contain `SPEED`, all hits in {`SPEED`, `STEPS`}. `OLD_TOWN_MULTIPATH`: hits contain `ACCURACY`, the case's `zone` is known and its rules contain every hit. `MIXED`: anything else. A cluster is pattern + zone (null for none), in first-case order. `DOMINANCE`: one cluster of the hexes from `get_hex_dominance` where one team's `timeShare` is above 0.90, at most 30 |
| Allowed actions (input field `allowedActions`) | `TELEPORT_MOCK`, `SPEED_CAPTURE`: `SANCTION`, `NONE`. `TRANSIT_PASSENGER`: `DISMISS`, `DISMISS_AND_MASK`, `NONE`. `OLD_TOWN_MULTIPATH`: `DISMISS`, `DISMISS_AND_RULE`, `NONE`. `DOMINANCE`: `WEIGHT`, `NONE`. `MIXED` is never sent to a model: unclear |
| Verdict needed per action | `SANCTION` needs `LIKELY_CHEATING`; `DISMISS`, `DISMISS_AND_MASK`, `DISMISS_AND_RULE` need `LIKELY_FALSE_POSITIVE`; `WEIGHT` takes any verdict but `UNCLEAR`; `UNCLEAR` or `NONE` → the cluster's cases are unclear |
| Model input (user message, JSON) | `{ "pattern", "zone", "zoneRules", "allowedActions", "caseCount", "cases": [ { "caseId", "playerId", "ruleHits", "modelScore", "featureSummary", "evidenceIds" } ] (first 50), "hexes": [ { "h3", "timeShare" } ] (DOMINANCE only), "movementBudget", "movement": { "<playerId>": <summary> } (second ask only) }` |
| Model reply (`Diagnosis` record, JSON schema) | `pattern` (string), `verdict` (`LIKELY_CHEATING`, `LIKELY_FALSE_POSITIVE`, `UNCLEAR`), `action` (one of `allowedActions`), `level` (`WARN` or null), `evidenceIds` (strings), `needMovementFor` (player IDs, at most `movementBudget`), `rationale` (at most 500 characters) |
| System prompt | `agent/src/main/resources/prompts/diagnose.txt`, exactly: "You triage fair-play suspicion cases for CityConquest moderators. You get one cluster of cases as JSON. Answer with JSON only, matching the schema. verdict is LIKELY_CHEATING, LIKELY_FALSE_POSITIVE or UNCLEAR. action is one of allowedActions. evidenceIds holds only IDs from the input. level is WARN or null; set WARN only to lower a sanction. needMovementFor lists player IDs from the input whose movement you need before deciding, at most movementBudget; leave it empty when you can decide. rationale is one or two sentences a moderator can check against the evidence. When unsure, answer UNCLEAR with action NONE." |
| Extra reads | `get_player_movement_summary {playerId, days: 7}` for the first `needMovementFor` IDs, at most 6 per run in total; then one second ask with `movement` filled and `movementBudget` 0; a second reply's `needMovementFor` is ignored |
| Validator (Java, after the model) | Reply schema valid; `action` in `allowedActions`; verdict fits the action; every reply `evidenceId` is an evidence ID of the cluster's cases; cases without `evidenceIds` dropped from any proposal; a sanction keeps cases with at least 2 rule hits or `modelScore` at least 0.95 (Week 2); `level` is the pattern's or `WARN`; duplicate and repeat as decided; any failure → the cluster's cases are unclear, the reason in the `VALIDATE` step |
| Proposal order and cap | Sanctions in cluster order, then dismissals, then rules, masks, weights; at most 8 proposals; the rest unclear (cases) or `skipped` with reason `over limit` (rule, mask, weight) |
| Tool arguments | Sanction: `playerIds` (the cases' players, at most 10 per call, more → batches), `level`, `caseIds`, `rationale`. Dismissal: `caseIds` (at most 50 per call), `pattern` (the pattern name), `rationale`. Rule: `rule` `TELEPORT`, `parameter` `accuracyGateM`, `newValue` 30, `zone` the cluster's zone, `evidence` the case IDs. Mask: `hexes` the union of the cases' `hexes` (at most 30), `reason` `TRANSIT`, `evidence` the case IDs. Weight: `hexes` the cluster's hexes, `weight` 0.5, `until` `2027-02-01T00:00:00Z` (season `S1` end, ledger `V4__week2.sql`; property `agent.season-end`), `evidence` the hex IDs. Every call carries the model's (or rule-only) `rationale` where the tool takes one |
| `dedupe_key` | `<action>:<pattern>[@<zone>]:<day>[#<batch>]`, action `sanction`, `dismiss`, `rule`, `mask`, `weight`; `@<zone>` when the cluster has a zone; `#2`, `#3` for the second and later batches. Examples: `sanction:TELEPORT_MOCK:2026-12-09`, `dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-09`. Week 2 keys (`sanction:MOCK_FLAG+TELEPORT:…`) are not migrated |
| Run JSON (Week 2 fields kept) | `proposals[]` gains `args` (the tool arguments sent, without `rationale`), `rationale`, `provider`; `skipped` becomes `[ { "dedupeKey", "reason" } ]` with reason `linked`, `duplicate`, `repeat`, `tool not offered`, `no hexes`, `over limit`; new `clusters: [ { "pattern", "zone", "caseIds", "verdict", "action", "provider" } ]` with `provider` one of `gemini`, `groq`, `github`, `ollama`, `recorded`, `rule-only`; new `traceId`; `summary` keeps "<n> cases, <p> proposals, <u> unclear, <s> skipped" |
| Mock MCP canned (Week 3) | `get_known_false_positive_zones`: `old_town` `["ACCURACY"]`, `tram_corridor` `["SPEED", "STEPS"]`. `list_suspicion_cases` gains `case_0193c8d4`, player `pl_0581`, `["SPEED", "STEPS"]`, 0.76, "31 km/h along the tram line, no steps", evidence `pos_93001`, `pos_93002`, `zone` `tram_corridor`, `hexes` `891ec2a1d2bffff`, `891ec2a1d2fffff`. `get_hex_dominance`: `891ec2a1d23ffff` `timeShare` `BLUE` 0.96, `RED` 0.03, `GREEN` 0.01. `list_proposals`: the two entries gain `proposalType` `SANCTION`, `dedupeKey` `sanction:TELEPORT_MOCK:2026-11-01` and `sanction:SPEED_CAPTURE:2026-11-01`, `caseIds` `case_0193b001` and `case_0193b002`, `playerIds` `pl_9001` and `pl_9002`, `occurredAt` `2026-11-01T04:00:00Z` (no overlap with the canned cases) |
| Expected run on the mock (`recorded`, day `2026-12-09`, empty `proposal_link`) | 4 cases; proposals `sanction:TELEPORT_MOCK:2026-12-09` (`case_0193c8a1`, `pl_0417`, `SUSPEND_24H`), `dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-09` (`case_0193c8d4`), `mask:TRANSIT_PASSENGER@tram_corridor:2026-12-09` (the two hexes, `TRANSIT`), `dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-09` (`case_0193c8c2`), `rule:OLD_TOWN_MULTIPATH@old_town:2026-12-09` (`TELEPORT`, `accuracyGateM`, 30, `old_town`), `weight:DOMINANCE:2026-12-09` (`891ec2a1d23ffff`, 0.5); unclear `case_0193c8b7` (`SPEED_CAPTURE`, recorded `UNCLEAR`); summary "4 cases, 6 proposals, 1 unclear, 0 skipped". A second run: 0 proposals, 6 skipped (`linked`) |
| `agent_step` (`V2__trace.sql`) | Adds `provider text`, `model text`, `latency_ms int`, `tokens_in int`, `tokens_out int`, `error text`; `kind` check adds `DIAGNOSE`. One `DIAGNOSE` step per model call (also for a failed one, with `error`), `input` the messages, `output` the raw reply. `agent_run` adds `trace_id text` |
| `GET /v1/runs/{id}/trace` | 200 `{ "runId", "traceId", "steps": [ { "seq", "kind", "tool", "provider", "model", "input", "output", "latencyMs", "tokensIn", "tokensOut", "error", "at" } ] }` in `seq` order; 404 `application/problem+json` "Run <id> not found" |
| Trace IDs | One W3C trace ID per run (32 lowercase hex, random), stored in `agent_run.trace_id`; every MCP request carries `traceparent: 00-<traceId>-<16 hex, new per request>-01` next to `X-Agent-Run-Id`; MDC keys `runId` and `traceId` while a run is active |
| JSON logs | `agent/src/main/resources/logback-spring.xml`: one console appender with `ch.qos.logback.classic.encoder.JsonEncoder`, MDC included; no other appender |
| Compose `agent` block | `LLM_MODE: ${LLM_MODE:-recorded}` replaces `LLM_MODE: canned`; adds the eight provider keys as `${NAME:-}`; the rest unchanged |
| `make load-zones` | `scripts/load-zones.sh` runs `docker compose exec -T readdb psql -U cc -d readdb -v ON_ERROR_STOP=1` with `INSERT INTO arena_read.false_positive_zone(zone, rules) VALUES ('old_town', '["ACCURACY"]'), ('tram_corridor', '["SPEED","STEPS"]') ON CONFLICT (zone) DO UPDATE SET rules = excluded.rules`; it does not create the table (arena-query's Flyway owns it); Makefile target `load-zones` next to `load-labels`, added to `.PHONY` |
| Seeded-night run | `.env`: `LEDGER_PROPOSALS_ENABLED=true`, `ARENA_MCP_PORT=8092`, `STEWARD_MCP_URL=http://arena-mcp:8090`, `MCP_AUTH_TOKEN=dev-mcp-proposer`. `make up`; `docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --build --wait`; `make load-zones`; `make up-bots N=100 BOTS_SCENARIO=night`; 10 minutes; `make down-bots`; `make load-labels`; day = that UTC date |
| Reconnect constants | `RECONNECT_MIN_S = 1`, `RECONNECT_CAP_S = 30` in `src/gateway.ts` (replace `BACKOFF_BASE_MS`, `BACKOFF_CAP_MS`); delay ms = `Math.round(1000 × (1 + random() × (min(30, 2 + n / 2) − 1)))`, n = the attempt counter (0 at the first loss after a `welcome`, +1 per scheduled try) |
| `PlayAlert` draft (W5 for W2) | `kind` enum adds `CAPTURE_REVERTED`; new optional properties `h3` (H3 pattern), `owner` (`RED`, `BLUE`, `GREEN` or null: the owner the ledger restored), `ownerVersion` (integer ≥ 0); description: "kind CAPTURE_REVERTED (W5 draft for W2): sent from CaptureReverted on game.events.v1 to the sockets that follow the hex"; one new example |
| `ledger.yaml` draft (W5 for W1) | `Player` gains optional `sanctions`: array of `{ level: WARN \| SUSPEND_24H \| SUSPEND_7D, startsAt: date-time, endsAt: date-time or null (WARN), proposalId: string }`, active ones plus those that ended in the last 30 days, newest `startsAt` first; `SHADOW_FLAG` never listed; description marks it "W5 draft for W1, not implemented" |
| App types (`src/types.ts`) | `PlayAlert = { type: 'alert'; kind: 'SANCTIONED' \| 'CAPTURE_REVERTED'; level?: string; endsAt?: string \| null; h3?: string; owner?: TeamId \| null }`; `Sanction = { level: 'WARN' \| 'SUSPEND_24H' \| 'SUSPEND_7D'; startsAt: string; endsAt: string \| null; proposalId: string }` |
| Gateway handler | `GatewayHandlers` gains `onAlert(frame: PlayAlert)`; an `alert` frame of another `kind` is logged and ignored; `hexCaptured` stays ignored |
| Notice | `src/components/Notice.tsx`: top, full width, background `#B45309`, white text 14, `accessibilityRole="alert"`, the same padding as `Banner`; rendered by `App.tsx` over the tabs; a new notice replaces the shown one; hidden while the red `Banner` shows |
| Notice texts and times | `CAPTURE_REVERTED`: "Capture reversed: hex …<4 characters as `hexTail`>", 4000 ms. `SANCTIONED` `WARN`: "You received a warning. Play fair.", 6000 ms. `SANCTIONED` `SUSPEND_24H` or `SUSPEND_7D`: "You are suspended until <d MMM HH:MM>.", 6000 ms. Dates local, `d MMM` as `4 Dec`, time `HH:MM` 24 h |
| Profile "Sanctions and warnings" | Its own section with Loading, "Could not load." + Retry, from `fetchMe`'s `sanctions` (missing → "None"; empty → "None"); one row each: `WARN` "Warning  <d MMM of startsAt>"; `SUSPEND_24H`/`SUSPEND_7D` with `endsAt` in the future "Suspended until <d MMM HH:MM>"; ended "Suspended 24 h  <d MMM of startsAt>" or "Suspended 7 days  <d MMM of startsAt>". An `alert` SANCTIONED makes `App.tsx` bump a `sanctionsKey` prop; `ProfileScreen` reloads "You" and "Sanctions and warnings" when it changes |
| Mock additions (`mobile/dev/mock-gateway.mjs`) | `GET /v1/players/me` returns `sanctions` (default `[]`). Dev routes on 8085, no auth, JSON body: `POST /dev/revert {"h3"}` → the cell's owner goes back to the owner before its last mock capture (or `baseOwner`), version +1, `alert` `CAPTURE_REVERTED` to every socket whose cell is that hex or one of its 6 neighbours, 204; `POST /dev/sanction {"playerId", "level"}` → adds a sanction (`startsAt` now, `endsAt` now + 24 h / 7 d / null, `proposalId` `prop_mock_<n>`), `alert` SANCTIONED to that player's sockets, 204; 400 problem+json for a bad body, 404 for an unknown player. A socket's team is its joined player's `teamId`, else `MOCK_TEAM`; a cell is `contested: true` while sockets of two or more teams are in it; progress goes to the leading team only while not contested. Startup line unchanged |
| Retry look | Team and Profile Retry: `Pressable`, `borderWidth` 1, `borderColor` `#1F2937`, `borderRadius` 6, `paddingVertical` 8, `paddingHorizontal` 16, `minHeight` 44, text 14, `alignSelf: 'flex-start'`, `accessibilityRole="button"` |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 3, Week 3: goal, the W5 row | All |
| `IMPLEMENTATION_PLAN.md` | Section 2 (dependency map), section 4 (structured logs, OpenAPI), section 5, section 6 (risk "LLM quota", cut line), section 8 (W2 `fairplay.signals.v1` fields, known noisy zones) | WK3-1 to WK3-6, WK3-last |
| `plan/W5-mobile-agent.md` | Whole file | All |
| `alex/GLOSSARY.md` | Whole file | All |
| `alex/week_2/week_2_prompt.md` | Section 1 values tables | WK3-1 to WK3-3 (Week 2 agent values), WK3-7 to WK3-10 (app values) |
| The design | §1.5 (free LLMs), §3.4 ("capture reversed"), §3.6 H15, §3.7 (agent tables), §3.8 (agent endpoints), §3.9, §3.10, §3.12, §3.13, §3.14, §3.15 | WK3-1 to WK3-9 |
| `abud/GLOSSARY.md`, `fabi/GLOSSARY.md`, `ionut/GLOSSARY.md` | Hand-offs, Messages, Changes, Open | WK3-0, WK3-5, WK3-6, WK3-last |
| `git show origin/abud:abud/GLOSSARY.md`, `git show origin/abud:contracts/asyncapi/play.yaml` | Week 3 rows and messages to Alex; the reconnect policy | WK3-7 |
| `fairplay/README.md` | Case fields, zones, rule parameters | WK3-2, WK3-3 |
| `contracts/mcp/tools.json`, `contracts/openapi/agent.yaml`, `contracts/schemas/ProposalEvent.schema.json`, `contracts/topics.md`, `contracts/README.md` | Whole files | WK3-1 to WK3-4 |
| `contracts/play-draft.md`, `contracts/schemas/Play*.schema.json`, `contracts/asyncapi/play.yaml` | Whole files | WK3-7, WK3-8, WK3-10 |
| `contracts/openapi/ledger.yaml` | `/v1/players/me`, `Player` | WK3-9 |
| `mcp/src/main/java/cityconquest/mcp/ProposalService.java`, `McpTools.java`, `McpSecurity.java` | Whole files (read only) | WK3-3 (guards, tool registration) |
| `query/src/main/java/cityconquest/query/ReadModels.java`, `query/src/main/resources/db/V1__arena_read.sql` | `PROPOSALS`, `DOMINANCE`; `false_positive_zone` (read only) | WK3-3, WK3-5 |
| `docker-compose.yml`, `Makefile`, `.env.example`, `bots/load-labels.sh`, `bots/README.md` | `readdb`, `arena-mcp`, `arena-console`, `agent` blocks; `up-bots`, `load-labels`; the night scenario | WK3-1, WK3-5, WK3-6 |
| Library docs | Spring AI 2.0 (OpenAI chat model built in code, base URL and completions path, `ChatClient` structured output), Spring Boot 4.1 (Flyway, logging), logback `JsonEncoder`, Google Gemini OpenAI compatibility, Groq OpenAI compatibility, GitHub Models inference REST API, Ollama OpenAI compatibility; React Native `Pressable`, Jest fake timers | as named |

## 3. Checklist

### Plan coverage

| Plan line (section 3 row; sections 2, 4, 5; hazard tests; "Done when") | Days | Subtasks |
|---|---|---|
| §3 W5 Week 3: "Agent LLM path: Spring AI diagnose step returning structured JSON per cluster" | 1.00 | WK3-2.a, WK3-2.b |
| §3 W5 Week 3: "Java validator (two independent signals or score of at least 0.95, no duplicates, no repeats of rejections within 14 days), max 8 proposals" | 0.50 | WK3-3.a, WK3-3.b |
| §3 W5 Week 3: "provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1" | 0.75 | WK3-1.a, WK3-1.b |
| §3 W5 Week 3: "trace logging" | 0.50 | WK3-4.a, WK3-4.b |
| §3 W5 Week 3: "Mobile: "capture reversed" banner" | 0.25 | WK3-8.a, WK3-8.b |
| §3 W5 Week 3: "sanction/warning on profile" | 0.50 | WK3-9.a, WK3-9.b |
| Hazard H15 (Week 3): "dedupe_key; provider chain; run lease. Two concurrent runs → one; simulated 429 → fallback finishes" (lease and `dedupe_key` proven in WK2-9) | inside WK3-1 | WK3-1.b |
| "Done when": Agent run on a seeded night produces the proposals from the PDF sample (§3.10) | 0.75 | WK3-5.a, WK3-6.a, WK3-6.b |
| "Done when": a simulated 429 falls back and finishes (H15) | inside WK3-1 | WK3-1.b |
| Lane file "Others need from you": agent proposals arriving in the moderation queue (W4 console, W1 ledger), Week 3 checkpoint | inside WK3-6 | WK3-6.a, WK3-11.c |
| Week 3 goal: "the agent proposes sanctions that a moderator approves in the console" | Alex | WK3-11.c |
| §4 Structured JSON logs with `traceparent`, each owner for their service, Week 3 | inside WK3-4 | WK3-4.a |
| §4 OpenAPI for the agent (W4 reviews), Weeks 1-4 | inside WK3-4 | WK3-4.a |
| §5 Definition of done for `agent`: runs under `make up` (profile `w5`) with a healthcheck within §3.13; unit and Testcontainers tests in CI; OpenAPI; its hazard test (H15); consumers idempotent | inside WK3-last | WK3-last |
| Added by Alex (plan updated Day 1): the client reconnect policy W2's H7 needs | 0.25 | WK3-7.a, WK3-7.b |
| Added by Alex (plan updated Day 1): Retry look on Team and Profile; the mock sends `contested` | 0.25 | WK3-10.a, WK3-10.b |
| Added by Alex (plan updated Day 1): case hexes requested from W2 for the hex mask | inside WK3-0, WK3-2 | WK3-0, WK3-2.a |
| Carried from Week 2 (plan updated Day 1): on a real phone, walking into a hex fills the ring; outdoor GPS test with W2 (risk 6) | Alex | WK3-11.a, WK3-11.b |
| Preflight and hand-over | 0.50 | WK3-0, WK3-last |

Total: 5.50 agent-days of tasks in a 3-day block: the agent track (WK3-1 to WK3-6, 3.50 d) and the mobile track (WK3-7 to WK3-10, 1.50 d) run in parallel; the session's own work is 0.50 d. The agent track is 0.50 d over the block (Alex accepted it, W3 D1); when it runs late, apply the cut order.

Not in this block, by the plan: match recap, live capture-hold trigger, agent dry-run polish, the recorded run as demo fallback, mobile polish beyond WK3-10, demo APK or Expo link, demo slides (Week 4).

Order: WK3-0 first. Then two tracks in parallel. Agent track (this folder, `w5/week-3-agent`), one after another because they share `RuleLoop` and the agent build: WK3-1 → WK3-2 → WK3-3 → WK3-4 → WK3-5 → WK3-6; it comes first in any conflict, because W4's console and W1's ledger wait on its proposals for the Week 3 checkpoint. Mobile track (the mobile worktree, `w5/week-3-mobile`), one after another because they share `PlayScreen.tsx`, `App.tsx` and the mock: WK3-7 → WK3-8 → WK3-9 → WK3-10. `alex-tests` runs each tests subtask right after its build subtask, in its track. WK3-last after both tracks. Day plan: Day 1 WK3-0, WK3-1, WK3-7, WK3-8; Day 2 WK3-2, WK3-3, WK3-9, WK3-10; Day 3 WK3-4, WK3-5, WK3-6, WK3-last, and Alex's checks (WK3-11).

The two tracks share no file, no branch and no build output folder (`agent/target`, `agent-mock-mcp/target` here against `mobile/node_modules`, `mobile/.expo` in the mobile worktree). No seam between them.

### 3.1 Subagents

Alex asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Alex, re-runs the checks, writes the glossary and does the first and last tasks. It does not implement the agent tasks itself.

Subagents for this block, in `.claude/agents/`:

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `alex-mobile` | Expo app screens, gateway client, mock gateway, the two mobile contract drafts | Sonnet 5.5, medium effort | reused from Weeks 1 and 2, documents updated |
| `alex-agent` | Spring Boot and Spring AI agent, provider chain, mock MCP canned data, agentdb, `tools.json` and `agent.yaml` drafts, compose `agent` block | Opus 5.5, high effort | reused from Weeks 1 and 2, documents updated |
| `alex-tests` | Jest tests of the app, JUnit tests of the agent and mock MCP | Sonnet 5.5, medium effort | reused from Weeks 1 and 2, documents updated |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK3-1.a.1 | `alex-agent` | Provider chain, `LLM_MODE`, recorded replies | `agent/src/main/**`, `.env.example` (eight key names), the `agent` block of `docker-compose.yml` | after WK3-0, parallel with WK3-7.a.1 |
| WK3-1.b.1 | `alex-tests` | Chain and H15 tests | `agent/src/test/**` | after WK3-1.a.1 |
| WK3-2.a.1 | `alex-agent` | Pre-group, diagnose, extra reads, canned data, `hexes` draft | `agent/src/main/**`, `agent-mock-mcp/src/main/resources/canned/*.json`, `contracts/mcp/tools.json` | after WK3-1.b.1 |
| WK3-2.b.1 | `alex-tests` | Pre-group and diagnose tests | `agent/src/test/**`, `agent-mock-mcp/src/test/**` | after WK3-2.a.1 |
| WK3-3.a.1 | `alex-agent` | Validator, five actions, skip reasons | `agent/src/main/**` | after WK3-2.b.1 |
| WK3-3.b.1 | `alex-tests` | Validator and action tests | `agent/src/test/**` | after WK3-3.a.1 |
| WK3-4.a.1 | `alex-agent` | `V2__trace.sql`, `/trace`, `traceparent`, JSON logs, `agent.yaml` 0.3.0-draft | `agent/src/main/**`, `contracts/openapi/agent.yaml` | after WK3-3.b.1 |
| WK3-4.b.1 | `alex-tests` | Trace tests | `agent/src/test/**` | after WK3-4.a.1 |
| WK3-7.a.1 | `alex-mobile` | W2 reconnect policy | `mobile/src/gateway.ts` | after WK3-0 (mobile worktree) |
| WK3-7.b.1 | `alex-tests` | Reconnect tests | `mobile/src/gateway.test.ts` | after WK3-7.a.1 |
| WK3-8.a.1 | `alex-mobile` | `CAPTURE_REVERTED` draft, mock revert, notice | `contracts/schemas/PlayAlert.schema.json`, `contracts/play-draft.md`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `mobile/src/types.ts`, `mobile/src/gateway.ts`, `mobile/src/notice.ts`, `mobile/src/components/Notice.tsx`, `mobile/src/screens/PlayScreen.tsx`, `mobile/App.tsx` | after WK3-7.b.1 |
| WK3-8.b.1 | `alex-tests` | Notice and alert tests | `mobile/src/gateway.test.ts`, `mobile/src/notice.test.ts`, `mobile/src/screens/PlayScreen.test.tsx` | after WK3-8.a.1 |
| WK3-9.a.1 | `alex-mobile` | `sanctions` draft, mock sanctions, Profile section, sanction notice | `contracts/openapi/ledger.yaml`, `contracts/play-draft.md`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `mobile/src/types.ts`, `mobile/src/api.ts`, `mobile/src/notice.ts`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/App.tsx` | after WK3-8.b.1 |
| WK3-9.b.1 | `alex-tests` | Profile and sanction tests | `mobile/src/api.test.ts`, `mobile/src/notice.test.ts`, `mobile/src/screens/ProfileScreen.test.tsx` | after WK3-9.a.1 |
| WK3-10.a.1 | `alex-mobile` | Retry look, mock contested | `mobile/src/screens/TeamScreen.tsx`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `contracts/play-draft.md` | after WK3-9.b.1 |
| WK3-10.b.1 | `alex-tests` | Retry tests | `mobile/src/screens/TeamScreen.test.tsx`, `mobile/src/screens/ProfileScreen.test.tsx` | after WK3-10.a.1 |

`alex-tests` has two tracks of work; it never runs two tasks at once. When a mobile tests task and an agent tests task are both ready, the agent one goes first (the checkpoint waits on it).

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus its working directory (this folder for the agent track, `D:\CityConquest-w5-mobile` for the mobile track). The subagent's own file holds its scope, documents and rules.
- If the Agent tool does not list one of these subagents, stop and ask Alex to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Alex. A new subagent is their decision.
- One agent task per track runs at a time. If a task turns out to need a file outside its list, the agent stops and reports.
- Each agent commits only its own files (`git add <paths>`), never `git add -A`, on its track's branch.
- Re-run each verify command yourself before you tick the box, and for a rule that matters check that the test fails when the rule is broken, then restore the code. Agent reports are evidence, not proof.
- Each value an agent set that its task did not give gets a Changes line in the glossary.
- When an agent lists a Blocked question, ask Alex, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.

### WK3-0 Preflight (0.25 d, first, this session)

- [ ] `git status`, `git branch --show-current`, `git pull`. List local changes; do not touch them. Check that the prompt PR (branch `w5/week-3-prompt`: this prompt, `alex/GLOSSARY.md`, the plan updates, `alex/docs/`) is merged; if not, stop and ask Alex. Create `w5/week-3-agent` from `origin/main`.
- [ ] `git worktree add D:\CityConquest-w5-mobile -b w5/week-3-mobile origin/main`; `npm ci` in its `mobile/`.
- [ ] Toolchain: `java -version` (25.0.5), `node -v` (v26.7.0), `make --version` (4.4.1), `gh auth status`, `docker compose version` (v5.8.1 or later), `docker info` (answers once Alex has started Docker Desktop). If one fails, stop and tell Alex.
- [ ] Baseline before any change, summary lines recorded: in the mobile worktree `npm run typecheck`, `npm test` (90), `npm run test:mock` (14); `./mvnw -B verify` in `agent/` (Surefire 11, Failsafe 17) and `agent-mock-mcp/` (4); `make up` and its health column.
- [ ] Re-check section 1: the other members' `GLOSSARY.md` files (Hand-offs, Changes) and `origin/abud`, new files on `main`, the state of `contracts/`. If a contract this prompt relies on has changed, stop and ask Alex.
- [ ] `contracts/README.md`, "Open for the workshop", three lines: "`hexes` on a suspicion case (W5 draft; W2 emits the res-9 cells of the case's evidence, at most 30; W4 projects and serves); the agent's hex mask needs it"; "`alert` kind `CAPTURE_REVERTED` on `/play` (W5 draft in `PlayAlert.schema.json`; W2 sends it from `CaptureReverted`)"; "`sanctions` on `GET /v1/players/me` (W5 draft in `ledger.yaml`; W1 implements; `SHADOW_FLAG` is never listed)".
- [ ] Commit `contracts/README.md` on `w5/week-3-agent`.
- [ ] The cross-lane asks are agreed (Alex, W3 D1: Capa and Ionut to `make load-zones`; Abud to `CAPTURE_REVERTED` and case `hexes`; Ionut to `sanctions`). Re-check their glossaries for when each lands; until then the mock and the drafts stand in.
- Done when: the baseline is recorded, anything that differs from section 1 is listed, failures that were already there are listed, not fixed silently, and the commit is on `w5/week-3-agent`.

### WK3-1 Provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1 (0.75 d, Day 1, branch `w5/week-3-agent`)

#### WK3-1.a The agent can call a model through the chain, and falls back

**WK3-1.a.1** Provider chain. Subagent: `alex-agent`. Files: `agent/src/main/**`, `.env.example` (the eight provider key names only), the `agent` block of `docker-compose.yml`.

- [ ] `LLM_MODE` `recorded` (default), `live`, `rule-only`, refusal text as section 1. `CannedChatModel` and the `canned` mode removed; `RecordedChatModel` and the five `recorded/<PATTERN>.json` files as section 1 ("Recorded replies").
- [ ] `ProviderChain`: the four providers in order with the config, endpoints and call settings of section 1 ("Provider config", "Provider endpoints", "Provider calls"); a provider with an empty key, base URL or model is skipped and logged once at start-up ("LLM provider <name> skipped: <key> is empty").
- [ ] `diagnose(cluster)` returns the `Diagnosis` and the provider that answered. Fallback exactly as section 1 ("Fallback (H15)"): 429, 5xx, 30 s timeout, connection error, or schema failure after one retry on the same provider → next provider; a 429 marks the provider skipped for the rest of the run (state per run, not global); all failed → the rule-only verdict of section 1, provider `rule-only`.
- [ ] Every model call, answered or failed, is recorded as a step through the existing `step(...)` path (`kind` stays `GROUP` in this task; WK3-4 adds `DIAGNOSE` and the columns) with provider, model, latency and error in `output`.
- [ ] `.env.example` gains the eight key names with empty values; compose `agent` block as section 1 ("Compose `agent` block").
- [ ] Until WK3-2 the loop still uses the Week 2 grouping; the chain is called from `RuleLoop` only when `LLM_MODE` is not `rule-only`, once per Week 2 group, and its verdict is recorded, not acted on.
- Verify: `cd agent && ./mvnw -B verify`. Then with `agent-mock-mcp` and the agent jars running (`LLM_MODE=recorded`): `curl -s -X POST localhost:8091/v1/runs -H 'Content-Type: application/json' -d '{"dryRun":true,"day":"2026-12-09"}'`. Paste the summary line and the response.
- Done when: `BUILD SUCCESS`; the response is 201 with the Week 2 proposals and the recorded verdicts in the steps; start-up with `LLM_MODE=canned` fails with the section 1 text.

#### WK3-1.b The chain and H15 are proved by tests

**WK3-1.b.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`.

- [ ] `ProviderChainTest` (stub providers on JDK `HttpServer`, base URLs set by property): `firstProviderAnswers`, `rateLimitedProviderFallsBackToNext`, `rateLimitedProviderIsSkippedForRestOfRun`, `serverErrorFallsBack`, `timeoutFallsBack` (stub sleeps past a test timeout set by property `agent.llm.timeout`, default `30s`), `badJsonIsRetriedOnceThenFallsBack`, `providerWithoutKeyIsSkipped`, `allProvidersFailGivesRuleOnly`, `requestCarriesTemperaturePointOneAndModel`.
- [ ] `AgentRunIT`: `runFinishesWhenFirstProviderGives429` (`LLM_MODE=live`, provider 1 answers 429, provider 2 answers a valid `Diagnosis`; run `COMPLETED`, the steps name provider 2). `LlmModeTest`: `recordedIsDefault`, `unknownModeFailsStart`.
- Verify: `cd agent && ./mvnw -B verify`. Paste the Surefire and Failsafe lines.
- Done when: all pass; with the 429 branch made to throw instead of falling back, `rateLimitedProviderFallsBackToNext` and `runFinishesWhenFirstProviderGives429` fail (session checks, then restores).

### WK3-2 Agent LLM path: Spring AI diagnose step returning structured JSON per cluster (1.00 d, Day 2, branch `w5/week-3-agent`)

#### WK3-2.a Cases are pre-grouped by pattern and location and diagnosed per cluster

**WK3-2.a.1** Pre-group and diagnose. Subagent: `alex-agent`. Files: `agent/src/main/**`, `agent-mock-mcp/src/main/resources/canned/*.json`, `contracts/mcp/tools.json`.

- [ ] `tools.json`: `list_suspicion_cases` output case item gains optional `hexes` (`type: array`, items H3 strings `^[0-9a-f]{15}$`, `maxItems: 30`, description "Res-9 cells of the case's evidence; absent when the detector does not send them (W5 draft, W2 emits)"). Not added to `required`.
- [ ] Pre-group as section 1 ("Pre-group"), replacing the Week 2 `group`. `RuleLoop.Case` gains `featureSummary`, `evidenceIds`, `hexes`; `DOMINANCE` from the `get_hex_dominance` gather output.
- [ ] Diagnose step: one model call per cluster except `MIXED`, through WK3-1's chain; input, reply, system prompt and extra reads exactly as section 1 ("Model input", "Model reply", "System prompt", "Extra reads"). In `rule-only` mode the verdicts of section 1 replace the call.
- [ ] Run JSON gains `clusters` as section 1 ("Run JSON"); `act` still files only sanctions and dismissals (WK3-3 adds the rest and the new validator); the Week 2 validator stays in front of `act` in this task.
- [ ] Mock MCP canned files as section 1 ("Mock MCP canned (Week 3)"); the canned output still validates against the tool's output schema.
- Verify: `cd agent-mock-mcp && ./mvnw -B verify` and `cd agent && ./mvnw -B verify`; then the mock MCP and the agent (`LLM_MODE=recorded`): `POST /v1/runs {"dryRun":true,"day":"2026-12-09"}`. Paste the summary lines and the `clusters` array.
- Done when: both `BUILD SUCCESS`; `clusters` lists `TELEPORT_MOCK`, `SPEED_CAPTURE`, `TRANSIT_PASSENGER@tram_corridor`, `OLD_TOWN_MULTIPATH@old_town`, `DOMINANCE` with the recorded verdicts and provider `recorded`; the session validates the canned output against `tools.json` with `jsonschema`.

#### WK3-2.b Pre-group and diagnose are proved by tests

**WK3-2.b.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`, `agent-mock-mcp/src/test/**`.

- [ ] `PreGroupTest`: `teleportWithMockIsTeleportMock`, `teleportWithMockInsideAZoneIsStillTeleportMock`, `speedAndStepsInTramCorridorIsTransit`, `speedAndStepsOutsideEveryZoneIsSpeedCapture`, `speedInZoneWhoseRulesLackSpeedIsSpeedCapture`, `accuracyInOldTownIsMultipath`, `accuracyOutsideEveryZoneIsMixed`, `clusterKeyIncludesZone`, `dominanceAboveNinetyPercentIsOneCluster`, `dominanceAtNinetyPercentIsNoCluster`.
- [ ] `DiagnoseTest` (fake chain): `oneModelCallPerClusterExceptMixed`, `movementRequestsAreCappedAtSixPerRun`, `secondAskCarriesMovementAndZeroBudget`, `secondReplyMovementRequestIsIgnored`, `recordedModelFillsClusterEvidence`, `ruleOnlyModeMakesNoModelCall`.
- [ ] `MockMcpIT`: existing cases updated to the Week 3 canned data.
- Verify: `cd agent && ./mvnw -B verify` and `cd agent-mock-mcp && ./mvnw -B verify`. Paste the lines.
- Done when: all pass; with the zone check removed from `TRANSIT_PASSENGER`, `speedAndStepsOutsideEveryZoneIsSpeedCapture` fails (session checks, then restores).

### WK3-3 Java validator (two independent signals or score of at least 0.95, no duplicates, no repeats of rejections within 14 days), max 8 proposals (0.50 d, Day 2, branch `w5/week-3-agent`)

#### WK3-3.a Only valid proposals are filed, of every action type the server offers

**WK3-3.a.1** Validator and actions. Subagent: `alex-agent`. Files: `agent/src/main/**`.

- [ ] Validator exactly as section 1 ("Validator", "Verdict needed per action", "Sanction level", "Duplicates and repeats"); duplicates and repeats read the `list_proposals` gather output (`proposalType`, `status`, `dedupeKey`, `caseIds`, `playerIds`, `pattern`, `occurredAt`); repeat only when `occurredAt` is within 14 days before the run's `day`.
- [ ] Act: `tools/list` once per non-dry run before the first propose call; the five actions with the tool arguments, order, cap and `dedupe_key` of section 1; a sanction above 10 players split into batches; `DISMISS_AND_MASK` and `DISMISS_AND_RULE` file the dismissal and then the mask or rule; a mask with no case `hexes` → `skipped` `no hexes`; a tool not in `tools/list` → `skipped` `tool not offered`; a key already in `proposal_link` → `skipped` `linked`. A dry run calls `tools/list` too and reports the same `skipped`, but calls no propose tool.
- [ ] Run JSON exactly as section 1 ("Run JSON"); `contracts/openapi/agent.yaml` is updated in WK3-4.
- Verify: `cd agent && ./mvnw -B verify`; then the mock MCP and the agent (`LLM_MODE=recorded`, `agentdb` empty of links for `2026-12-09`): `POST /v1/runs {"dryRun":false,"day":"2026-12-09"}` twice. Paste the line and both responses.
- Done when: `BUILD SUCCESS`; the first response is the "Expected run on the mock" row of section 1, the second has 0 proposals and 6 `linked`.

#### WK3-3.b The validator and actions are proved by tests

**WK3-3.b.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`.

- [ ] `ValidatorTest`: `sanctionNeedsTwoHitsOrScore95`, `teleportMockAtScore094WithTwoHitsIsSanctioned`, `actionOutsideAllowedActionsIsUnclear`, `sanctionWithFalsePositiveVerdictIsUnclear`, `unknownEvidenceIdIsUnclear`, `modelCannotRaiseLevel`, `modelMayLowerToWarn`, `openProposalWithSameKeyIsDuplicate`, `openProposalWithSameCaseIsDuplicate`, `rejectedDismissalSamePatternWithin14DaysIsRepeat`, `rejectedSanctionSamePlayerWithin14DaysIsRepeat`, `rejectionOlderThan14DaysIsNotRepeat`, `atMostEightProposals`, `elevenPlayersGiveTwoSanctionBatches`.
- [ ] `AgentRunIT` (stub MCP serves the Week 3 canned answers and `tools/list`): `mockRunGivesAllFiveActions`, `toolNotOfferedIsSkipped` (stub without `propose_hex_weight`), `maskWithoutHexesIsSkipped`, `dryRunListsSkippedButProposesNothing`; Week 2 cases updated to the new JSON.
- Verify: `cd agent && ./mvnw -B verify`. Paste the Surefire and Failsafe lines.
- Done when: all pass; with the 14-day window check removed, `rejectionOlderThan14DaysIsNotRepeat` fails, and with the evidence check removed, `unknownEvidenceIdIsUnclear` fails (session checks, then restores).

### WK3-4 Trace logging (0.50 d, Day 3, branch `w5/week-3-agent`)

#### WK3-4.a Every step and model call is stored, served and logged with run and trace IDs

**WK3-4.a.1** Trace. Subagent: `alex-agent`. Files: `agent/src/main/**`, `contracts/openapi/agent.yaml`.

- [ ] `V2__trace.sql` as section 1 ("`agent_step`"); model calls recorded as `DIAGNOSE` steps with the new columns.
- [ ] `GET /v1/runs/{id}/trace` as section 1; `traceparent` and MDC as section 1 ("Trace IDs"); `logback-spring.xml` as section 1 ("JSON logs").
- [ ] `agent.yaml`: version `0.3.0-draft`; `/v1/runs/{id}/trace` out of `planned` with its schema; the `Run` schema gains `clusters`, `traceId`, `skipped` objects, `Proposal.args`, `Proposal.rationale`, `Proposal.provider`.
- Verify: `cd agent && ./mvnw -B verify`; `python -c "import yaml;d=yaml.safe_load(open('contracts/openapi/agent.yaml'));print(d['openapi'],d['info']['version'],sorted(d['paths']['/v1/runs/{id}/trace']['get']['responses']))"`; `docker compose config -q && docker compose --profile w5 up -d --build --wait`; `curl -s -X POST localhost:8091/v1/runs -H 'Content-Type: application/json' -d '{"dryRun":true,"day":"2026-12-09"}'`, then `curl -s localhost:8091/v1/runs/<runId>/trace`; `docker compose logs agent --tail 3`; `docker stats --no-stream agent agent-mock-mcp`.
- Done when: `BUILD SUCCESS`; `3.1.0 0.3.0-draft ['200', '404']`; both services `(healthy)`; the trace lists `GATHER`, `GROUP`, `DIAGNOSE`, `VALIDATE`, `ACT`, `REPORT` steps in `seq` order with provider `recorded` on the `DIAGNOSE` steps; each log line parses as JSON and the run's lines carry `runId` and `traceId`; each container under 300 MiB.

#### WK3-4.b The trace is proved by tests

**WK3-4.b.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`.

- [ ] `AgentDbIT`: `traceListsStepsInSeqOrder`, `diagnoseStepCarriesProviderModelAndLatency`, `failedModelCallIsADiagnoseStepWithError`, `unknownRunTraceIs404`. `AgentRunIT`: `mcpRequestsCarryTraceparentOfTheRun` (stub records headers; same trace ID on every request of a run, a new span ID each).
- Verify: `cd agent && ./mvnw -B verify`. Paste the Failsafe line.
- Done when: all pass.

### WK3-5 Known false-positive zones for the real server (0.25 d, Day 3, branch `w5/week-3-agent`)

This session's own task (no subagent: one script and one Makefile target). Capa and Ionut agreed (Alex, W3 D1).

#### WK3-5.a `arena-mcp` returns the detector's zones

- [ ] `scripts/load-zones.sh` and the `load-zones` target as section 1 ("`make load-zones`").
- Verify: `make up && docker compose --profile w4 up -d --wait && make load-zones && make load-zones`; then `docker compose exec -T readdb psql -U cc -d readdb -c "select zone, rules from arena_read.false_positive_zone order by zone"`; then `get_known_false_positive_zones` through `arena-mcp` (`curl` `tools/call` with `Authorization: Bearer dev-mcp`).
- Done when: two rows after two loads (`old_town` `["ACCURACY"]`, `tram_corridor` `["SPEED", "STEPS"]`); the tool answers both zones; a Changes line names `Makefile` and the W4 table.

### WK3-6 Agent run on the seeded night (0.50 d, Day 3, branch `w5/week-3-agent`)

This session's own task, with Alex for the live run.

#### WK3-6.a A recorded run on the seeded night files the expected proposals into the moderation queue

- [ ] The run setup of section 1 ("Seeded-night run"); `curl -s ':8085/v1/cases?day=<day>&minScore=0&limit=200'` lists the night's cases before the run.
- [ ] `LLM_MODE=recorded`: `POST /v1/runs {"dryRun":true,"day":"<day>"}`, then `{"dryRun":false,"day":"<day>"}`.
- Verify: paste both responses, `curl -s ':8085/v1/proposals?status=PENDING&sinceDays=1&limit=200'`, and a screenshot of the console's moderation view (`http://127.0.0.1:5173`).
- Done when: as the "Seeded-night pass" row of section 1: one `SUSPEND_24H` sanction for the 7 teleporters (`night_000{1..7}`), a `TRANSIT_PASSENGER` dismissal for the tram cases in `tram_corridor`, an `OLD_TOWN_MULTIPATH` dismissal for the multipath cases in `old_town`, multipath cases without `zone` unclear, mask, rule and weight in `skipped` with `tool not offered`; the three proposals `PENDING` in `arena-query` and in the console. Any count that differs from Abud's WK2-e2e is listed with the case IDs, not adjusted.

#### WK3-6.b A live run uses the provider chain

Alex's go is needed (keys in `.env`; at least `GROQ_API_KEY`, and `GEMINI_API_KEY` with `GEMINI_MODEL` once the Blocked row is answered).

- [ ] `LLM_MODE=live`, agent restarted: `POST /v1/runs {"dryRun":true,"day":"<day>"}` (the recorded run already linked the keys).
- Verify: paste the response and `GET /v1/runs/<runId>/trace` `DIAGNOSE` steps (provider, model, latency, tokens; prompts and replies as stored).
- Done when: the run is `COMPLETED`; every cluster names a live provider or `rule-only`; the proposals it would file are the same as WK3-6.a's or each difference is listed with the model's rationale.

### WK3-7 Client reconnect policy for W2's H7 (0.25 d, Day 1, branch `w5/week-3-mobile`)

#### WK3-7.a The app reconnects as the gateway expects

**WK3-7.a.1** Reconnect policy. Subagent: `alex-mobile`. Files: `mobile/src/gateway.ts`.

- [ ] Delay and constants exactly as section 1 ("Reconnect constants"); `BACKOFF_BASE_MS` and `BACKOFF_CAP_MS` removed; the attempt counter, its reset on `welcome`, the network listener and the rest of `connectGateway` unchanged.
- Verify: `cd mobile && npm run typecheck && npm test` (mobile worktree). Paste the summary lines.
- Done when: typecheck exit 0; tests pass except the Week 2 backoff cases, which WK3-7.b rewrites (listed by name in the report).

#### WK3-7.b The policy is proved by tests

**WK3-7.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/gateway.test.ts`.

- [ ] `backoffDoublesUpToCapWithJitter` replaced by `firstRetryIsBetweenOneAndTwoSeconds` (random 0 → 1000 ms, 0.999 → 1998 ms), `windowGrowsHalfASecondPerFailure` (n = 4 with random 0.999 → 3996 ms), `windowIsCappedAtThirtySeconds` (n = 100, random 0.999 → 29971 ms), `attemptResetsAfterWelcome` kept.
- Verify: `cd mobile && npx jest src/gateway.test.ts`. Paste the summary line.
- Done when: all pass; with the cap removed, `windowIsCappedAtThirtySeconds` fails (session checks, then restores).

### WK3-8 Mobile: "capture reversed" banner (0.25 d, Day 1, branch `w5/week-3-mobile`; third to cut)

#### WK3-8.a A reversed capture shows a short notice

**WK3-8.a.1** Capture reversed. Subagent: `alex-mobile`. Files: `contracts/schemas/PlayAlert.schema.json`, `contracts/play-draft.md`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `mobile/src/types.ts`, `mobile/src/gateway.ts`, `mobile/src/notice.ts`, `mobile/src/components/Notice.tsx`, `mobile/src/screens/PlayScreen.tsx`, `mobile/App.tsx`.

- [ ] `PlayAlert.schema.json` draft as section 1; `play-draft.md` mock section lists `POST /dev/revert`.
- [ ] Mock `POST /dev/revert` as section 1 ("Mock additions"); test `revertSendsCaptureReversedToFollowersOnly` in `mock-gateway.test.mjs`.
- [ ] `types.ts` `PlayAlert` as section 1; `gateway.ts` `onAlert` as section 1 ("Gateway handler"); `PlayScreen` passes alerts up through a new `onAlert` prop; `App.tsx` holds the notice state.
- [ ] `notice.ts`: `noticeFor(alert: PlayAlert, now: Date): { text: string; ms: number } | null`, pure, texts and times as section 1 ("Notice texts and times"; `SANCTIONED` returns null until WK3-9); `Notice.tsx` as section 1 ("Notice").
- Verify: `cd mobile && npm run typecheck && npm test && npm run test:mock`. Paste the summary lines.
- Done when: typecheck exit 0; tests pass; `pass 15`, `fail 0` on the mock tests.

#### WK3-8.b The notice is proved by tests

**WK3-8.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/gateway.test.ts`, `mobile/src/notice.test.ts`, `mobile/src/screens/PlayScreen.test.tsx`.

- [ ] `gateway.test.ts`: `alertFrameGoesToOnAlert`, `unknownAlertKindIsIgnored`. `notice.test.ts`: `captureReversedTextUsesHexTail`, `captureReversedShowsFourSeconds`. `PlayScreen.test.tsx`: `alertFramesArePassedUp`.
- Verify: `cd mobile && npx jest src/gateway.test.ts src/notice.test.ts src/screens/PlayScreen.test.tsx`. Paste the summary line.
- Done when: all pass.

### WK3-9 Mobile: sanction/warning on profile (0.50 d, Day 2, branch `w5/week-3-mobile`)

#### WK3-9.a The Profile lists the player's sanctions and a new one shows a notice

**WK3-9.a.1** Sanctions. Subagent: `alex-mobile`. Files: `contracts/openapi/ledger.yaml`, `contracts/play-draft.md`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `mobile/src/types.ts`, `mobile/src/api.ts`, `mobile/src/notice.ts`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/App.tsx`.

- [ ] `ledger.yaml` draft as section 1; `play-draft.md` mock section lists `POST /dev/sanction` and the `sanctions` field.
- [ ] Mock: `sanctions` on `/v1/players/me`, `POST /dev/sanction` as section 1; tests `sanctionShowsOnMeAndAlertsThePlayer`, `sanctionForUnknownPlayerGives404`.
- [ ] `types.ts` `Sanction` as section 1; `fetchMe` returns `{ player, sanctions }` (`sanctions` `[]` when the field is missing); existing callers updated.
- [ ] `noticeFor` handles `SANCTIONED` as section 1; `App.tsx` bumps `sanctionsKey` on it; `ProfileScreen` "Sanctions and warnings" section and reload as section 1 ("Profile "Sanctions and warnings"").
- Verify: `cd mobile && npm run typecheck && npm test && npm run test:mock`. Paste the summary lines.
- Done when: typecheck exit 0; tests pass; `pass 17`, `fail 0`.

#### WK3-9.b Sanctions are proved by tests

**WK3-9.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/api.test.ts`, `mobile/src/notice.test.ts`, `mobile/src/screens/ProfileScreen.test.tsx`.

- [ ] `api.test.ts`: `meReturnsSanctions`, `meWithoutSanctionsFieldGivesEmptyList`. `notice.test.ts`: `warnNoticeText`, `suspensionNoticeShowsEndTime`, `sanctionNoticeShowsSixSeconds`. `ProfileScreen.test.tsx`: `noSanctionsShowsNone`, `warningRowShowsDate`, `activeSuspensionShowsUntil`, `endedSuspensionShowsLengthAndDate`, `sanctionsKeyChangeReloadsProfile`; `sanctionsShowNone` updated.
- Verify: `cd mobile && npx jest src/api.test.ts src/notice.test.ts src/screens/ProfileScreen.test.tsx`. Paste the summary line.
- Done when: all pass; with the `endsAt` future check removed, `endedSuspensionShowsLengthAndDate` fails (session checks, then restores).

### WK3-10 Retry look and mock contested (0.25 d, Day 2, branch `w5/week-3-mobile`)

#### WK3-10.a Retry looks like a button; the mock marks contested cells

**WK3-10.a.1** Follow-ups. Subagent: `alex-mobile`. Files: `mobile/src/screens/TeamScreen.tsx`, `mobile/src/screens/ProfileScreen.tsx`, `mobile/dev/mock-gateway.mjs`, `mobile/dev/mock-gateway.test.mjs`, `contracts/play-draft.md`.

- [ ] Retry on Team and Profile as section 1 ("Retry look").
- [ ] Mock contested and team per socket as section 1 ("Mock additions"); tests `twoTeamsInOneCellAreContested`, `oneTeamIsNotContested`; `play-draft.md` notes it.
- Verify: `cd mobile && npm run typecheck && npm test && npm run test:mock`. Paste the summary lines.
- Done when: typecheck exit 0; tests pass; `pass 19`, `fail 0`.

#### WK3-10.b Retry is proved by tests

**WK3-10.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/screens/TeamScreen.test.tsx`, `mobile/src/screens/ProfileScreen.test.tsx`.

- [ ] `retryIsAButtonWithBorder` in both files (role `button`, `borderWidth` 1, `borderColor` `#1F2937`).
- Verify: `cd mobile && npx jest src/screens/TeamScreen.test.tsx src/screens/ProfileScreen.test.tsx`. Paste the summary line.
- Done when: all pass.

### WK3-11 Alex's own checks

#### WK3-11.a Real phone: walking into a hex fills the ring (carried from WK2-11.a)

Alex's own. Do not mark it done. Steps: `alex/week_2/phone-tests.md`, with the mobile branch's app (the reconnect policy and notices included).

#### WK3-11.b Outdoor GPS test with Abud (carried from WK2-11.b; hysteresis tuning, risk 6)

Alex's own, with Abud. Do not mark it done. Record what changing hex felt like (about 15 m past the border after 2 fixes, Abud's decision 6) and the phones' reported accuracy, in the glossary.

#### WK3-11.c A moderator approves the agent's sanction in the console

Alex's own (the Week 3 checkpoint, with W1 and W4). Do not mark it done. After WK3-6.a: open the console's moderation view, approve the `SUSPEND_24H` proposal as `dev-moderator`; check `GET :8081/v1/players/me` with `Bearer dev-night_0001` shows `sanctionVersion` 1 and `proposal.events.v1` has `ProposalApplied` (Redpanda Console). Reject one dismissal; a second agent run the next day lists it as `repeat`.

### WK3-last Integrate and hand over (0.25 d, last, this session)

- [ ] `w5/week-3-agent` rebased on the latest `origin/main`: `./mvnw -B verify` in `agent/` and `agent-mock-mcp/`; `make down && make up` green; `--profile w5` healthy. In the mobile worktree, `w5/week-3-mobile` rebased on the latest `origin/main`: `npm run typecheck && npm test && npm run test:mock`.
- [ ] The row's "Done when", as far as this machine allows: H15 (`runFinishesWhenFirstProviderGives429`, and a `rule-only` run with every provider key empty and `LLM_MODE=live`); the seeded-night run (WK3-6.a, and WK3-6.b if Alex gave the go); the mock run of section 1.
- [ ] Definition of done for `agent` (§5), each with its evidence in the glossary: `make up` + `--profile w5` with a healthcheck under 300 MiB; unit and Testcontainers tests in CI; OpenAPI `agent.yaml` 0.3.0-draft; H15 test listed; idempotent by `dedupe_key`; writes only `agentdb`.
- [ ] Push `w5/week-3-agent` and open its PR to `main`; after Alex merges it, rebase `w5/week-3-mobile` on `main`, resolve `alex/GLOSSARY.md` by keeping both sets of lines, push and open its PR. Each PR lists what was verified and what is waiting for Alex (WK3-11) and for W1, W2, W4 (`sanctions`, `CAPTURE_REVERTED`, case `hexes`, zones, the mask, rule and weight tools).
- [ ] `git worktree remove D:\CityConquest-w5-mobile` after the mobile PR is open (the branch stays).
- [ ] Glossary complete: every ID of this prompt is under Done or Blocked, and Hand-offs lists what other lanes can now use.
- [ ] Alex's checks, listed and not claimed: WK3-11.a on the iPhone and the Android phone; WK3-11.b with Abud; WK3-11.c in the console; the Friday demo with the other lanes.
- Done when: every box is ticked or listed as Alex's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `<ID> done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known on Day 1: the Gemini Flash model ID (`GEMINI_MODEL`, from the live model list once Alex has a key); the Ollama model tag (only if Alex installs Ollama); W2 emitting case `hexes` and `CAPTURE_REVERTED`; W1 implementing `sanctions`; W4's mask, rule and weight tools (Week 4); the contracts workshop (WK1-1.c); the MCP spec version (WK1-7).
- **Not finished on Day 3:** each ID, what is left, and its place in the cut order (mask, rule and weight actions; GitHub Models and Ollama links; capture-reversed notice).
- **Checks for Alex:** what you could not run here.
- **For the Friday demo:** what the other lanes should know before integrating.

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 3

- A run on the seeded night, against `arena-mcp`, files one `SUSPEND_24H` sanction and the zone dismissals into the moderation queue, lists the rest as unclear or skipped with a reason, and stores every step and model call in `agentdb`, served by `GET /v1/runs/{id}/trace`.
- With the first provider answering 429, a run falls back and completes (H15); with no provider at all, it completes on rule-only verdicts.
- The validator refuses a sanction without two signals or a 0.95 score, a duplicate of an open proposal, a repeat of a rejection within 14 days, evidence the cases do not hold, and more than 8 proposals.
- The app reconnects with W2's policy, shows "Capture reversed" and sanction notices from `alert` frames, and lists sanctions and warnings on the Profile (from the mock until W1 lands `sanctions`).
- The `hexes`, `CAPTURE_REVERTED` and `sanctions` drafts, `agent.yaml` 0.3.0-draft and `make load-zones` are on the PRs and in Hand-offs.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `alex/GLOSSARY.md` matches the state of the branches.
