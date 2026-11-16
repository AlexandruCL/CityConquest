# Prompt: Alex's Week 1 (W5 Mobile + Agent, CityConquest)

**Status: prompt completed and checked against `IMPLEMENTATION_PLAN.md` on Day 1 (Monday 16 November 2026). Implementation not started. Waiting for Alex's approval.**

You are implementing Alex's part of Week 1 (Day 1 to Day 5, Monday 16 to Friday 20 November 2026) in this repository. Follow the checklist in section 3 in order. Tick a box only after its verify command has run and passed.

Goal from the plan: *A hex flips on a phone.* Positions go phone to gateway to engine to ledger to query to phone, with simplified logic.

Done when, for this lane: *On the Android emulator, a scripted GPS route into a hex fills the ring (via the stub or real gateway).*

Words used in this file:

- **Alex** is the owner. Their lane is **W5 Mobile + Agent**: the React Native app, the `fair-play steward` agent and the match recap, plus the LLM provider chain and the demo fallback as secondary duty.
- **Day n** is a working day of Week 1. Day 1 is Monday 16 November 2026.
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `E:\CityConquest\C-CityConquest-design.pdf`. Read it with `pdftotext -raw C-CityConquest-design.pdf <scratch file>`.
- **The mock** is `mobile/dev/mock-gateway.mjs`, Alex's stand-in for the W2 gateway and the W4 hex endpoint.
- **The mock MCP** is `agent-mock-mcp/`, Alex's stand-in for W4's `arena-mcp`.
- IDs: `WK1-4` is a task, `WK1-4.a` a subtask, `WK1-4.a.1` an agent task.

## 0. Ground rules

- **Alex takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Alex, with your recommendation. Nothing uses the recommendation until Alex answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask.
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **The block ends on Day 5.** Each task carries its day budget. When a task has used its budget and is not done, stop and tell Alex: carrying on, cutting (plan section 6) or moving it is their decision. Alex's standing answer for a late week: WK1-8.b and WK1-8.c move to Week 2 first.
- **Contract first.** `contracts/` holds the schemas, fixtures, topic table, OpenAPI files and tool schemas. It is not frozen yet: the files this prompt writes there are drafts for the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Alex, who takes it to the team.
- **Nobody waits for another person's service.** The W2 gateway and the W4 hex endpoint have not landed; the app works against the mock. W4's `arena-mcp` has not landed; the agent works against the mock MCP.
- **No service except `game-ledger` writes `gamedb`.** Nothing in this block opens a database.
- **Week 1 is Week 1.** These belong to later weeks and are not built now: the team, profile and safety screens; the "disconnected" banner; reconnect with jitter backoff and `deviceSeq` resume; pedometer steps; a join screen; Keycloak and PKCE; the rule-only agent loop, `dedupe_key`, the run lease and `agentdb`; the LLM diagnose step, the validator and the provider chain; trace logging; the dry-run endpoint beyond the skeleton; match recap; H15. The real-phone walk is Week 2.
- Until Keycloak lands in Week 2, services run with `AUTH=dev` and `Authorization: Bearer dev-<playerId>`.
- No library beyond the design's stack without Alex's approval. Approved (all Day 1): Expo SDK 58 with `expo-location`, `react-native-maps`, `h3-js` (design); `react-native-svg` 15.x (WK1-6); `jest-expo` and `@testing-library/react-native` (the test tasks); `ws` 8.x as a dev dependency (WK1-3); `expo-dev-client`, used only if Expo Go cannot show the map (WK1-4). For the two Maven projects: Spring Boot 4.1 (Web MVC, Validation, Actuator), Spring AI 2.0 (`ChatClient`, the OpenAI-compatible model starter, the MCP client starter, the MCP server starter), JUnit 5, AssertJ.
- An agent installs nothing on this machine. The one exception is WK1-0, where this session installs the tools Alex listed in section 1. If another tool is missing, stop and tell Alex.
- No secrets in git, in a container image or in an app bundle. `.env` stays out of git; `.env.example` is committed with dev values only. No LLM key exists this week.
- Work on branches, in one working tree, each cut from the one before: `w5/base` from `main` (`alex/`, the two plan files), `w5/contracts` (WK1-1), `w5/mobile` (WK1-2 to WK1-6), `w5/agent` (WK1-7, WK1-8). Open a PR only after its verify commands pass and CI is green. PR order: base, contracts, mobile, agent. Alex merges; this session never merges into `main`. `main` is the team's: a broken `main` blocks five people.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Mobile: a check that needs a real phone, GPS or a mobile network is Alex's. Do not mark it done from an emulator or a unit test. Service addresses come from app config, never from a hard-coded host.
- Agent: the agent only proposes. A moderator approves and the ledger applies. In Week 1 the agent calls no propose tool. LLM provider keys live in `.env` on the service side. Tests and day-to-day runs use the mock MCP and the canned model; a live LLM call runs only when Alex asks for it.
- The two services run under `docker compose --profile w5` with a healthcheck inside 300 MB each (design §3.13).
- Write in `alex/` only. Other members' folders are read-only.
- **Keep `alex/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Alex a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.

## 1. Current state (checked on Day 1, Monday 16 November 2026)

- This is the first W5 block. Nothing is carried over.
- `main` is at `9fe5679` and in sync with `origin`. `gh` is not installed, so open PRs and CI runs were not read; `git log` shows PRs 1 to 8 merged, all from W1.
- Uncommitted in the working tree: `IMPLEMENTATION_PLAN.md` and `plan/W5-mobile-agent.md` (Alex as W5 owner; the real-phone walk moved to Week 2), `alex/`.
- On `main` from W1 (`ionut/GLOSSARY.md`, Hand-offs): `make up` and `make down`; Redpanda with nine topics; `gamedb`, `readdb` (with `agentdb`), Redis; the real ledger on `127.0.0.1:8081` with `POST /v1/players` and `GET /v1/players/me`; `make replay-fixtures`; CI workflow `build`, which runs `./mvnw -B verify` in every top-level folder with a `pom.xml`.
- Not there yet, each created by the task that names it: `mobile/`, `agent/`, `agent-mock-mcp/`, `contracts/mcp/`, `contracts/openapi/agent.yaml`, the `/play` frame schemas, `.claude/agents/` (written with this prompt).
- "You need" items of the lane file for this week:
  - Hexes on the phone, from W4, canned endpoint due Day 3: not landed, W4 has no owner. Fallback: the mock (WK1-3).
  - WebSocket to send positions to, from W2: not landed, W2 has no owner. Fallback: the mock (WK1-3).
  - MCP server, from W4: not landed. Fallback: the mock MCP (WK1-7).
- The contract is a draft (`contracts/README.md`: "DRAFT, not frozen"). The workshop has not been held. This block reads `contracts/schemas/HexOwner.schema.json`, `contracts/topics.md`, `contracts/keycloak-roles.md`, `contracts/openapi/ledger.yaml`. It writes the files of WK1-1 and `contracts/openapi/agent.yaml`. No schema exists for `PlayerPosition`, `HexProgress` or the `/play` frames, and no AsyncAPI file.
- No glossary exists for W2, W3 or W4.
- Tools on this machine: Node 24.11.1, npm 11.6.2, Python 3.11, `pdftotext`, `winget` 1.29, WSL, Android SDK with `adb`, the emulator, platforms `android-36` and `android-37.0`, system images `android-35` and `android-36.1` (`google_apis`, `x86_64`), AVDs `floorwars` and `floorwars35` (not Alex's project; leave them alone). Java is 17.0.20 (the design requires **25**). **Missing: Docker, GNU make, `gh`, JDK 25.** Alex's decision, Day 1: this session installs all four in WK1-0.
- `make up` was not run: no Docker.
- Verify commands use: `npm run typecheck`, `npm test`, `npm run mock`, `npm run walk` (created by WK1-2 and WK1-3); `./mvnw -B verify` (created by WK1-7); `docker compose` and `adb` (after WK1-0).
- Devices: the Android emulator only this week. Alex has an iPhone and a teammate has an Android phone; neither is used before Week 2. No phone network is tested this week.

### Values the plan and the design leave open

Alex's decisions (all Day 1):

| Decision | Value |
|---|---|
| Toolchain | This session installs Temurin JDK 25, GNU make, GitHub CLI and Docker Desktop with winget |
| Devices | Emulator only; this session creates a new AVD |
| Real-phone walk | Moved to Week 2; the plan and the lane file are updated |
| Subagents | `alex-mobile` (Sonnet 5.5, medium effort), `alex-agent` (Opus 5.5, high effort), `alex-tests` (Sonnet 5.5, medium effort). Alex left model and effort to the session and confirms them by approving this prompt |
| Stand-ins | Alex's own mock for `/play` and `/v1/hexes`; frames drafted as in the seam |
| Identity | Player ID and team from app config; no join screen |
| Ring layout | A panel over the map, one screen |
| Agent shape | `agent/` on 8091; standalone `agent-mock-mcp/` on 8090 with the 11 tools; tool schemas drafted in `contracts/mcp/` |
| LLM | Spring AI's OpenAI-compatible starter; canned `ChatModel`; no live call |
| Compose | `agent` and `agent-mock-mcp` under the profile `w5` |
| CI | A `mobile` job in `.github/workflows/build.yml` |
| Libraries | As listed in section 0 |
| Budgets and order | As in "Plan coverage"; WK1-8.b and WK1-8.c are cut first |
| Branches | `w5/base`, `w5/contracts`, `w5/mobile`, `w5/agent` |
| Failure states | As written in WK1-2, WK1-4 and WK1-5 |

Smaller values this prompt fixes so that no agent has to guess. They are not in the plan or the design. **Alex confirms them by approving this prompt**; an agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| AVD | Name `cityconquest`, system image `system-images;android-36.1;google_apis;x86_64`, device `pixel_8` |
| Expo project | Folder `mobile/`, template `blank-typescript`, SDK 58, npm, app name `CityConquest`, slug `cityconquest`, Android package `ro.cityconquest.app`, portrait only |
| App config | `mobile/.env.example`: `EXPO_PUBLIC_GATEWAY_WS_URL=ws://10.0.2.2:8082/play`, `EXPO_PUBLIC_QUERY_URL=http://10.0.2.2:8085`, `EXPO_PUBLIC_PLAYER_ID=pl_0417`, `EXPO_PUBLIC_TEAM_ID=BLUE`. `10.0.2.2` is the emulator's name for the host |
| Mock ports | `/play` on 8082 and `/v1/hexes` on 8085, the design's ports for the gateway and the query service |
| Hex resolution | 9 (design) |
| Cells drawn | `gridDisk(currentCell, 3)`: 37 cells |
| Hex colours | Owner's team colour from `V2__seed_teams.sql` (`#E53935`, `#1E88E5`, `#43A047`) at 35% fill; no owner: no fill, stroke `#9E9E9E`; masked: fill `#9E9E9E` at 35%; the cell you are in: stroke width 3, the others 1 |
| Map start | Centred on the first GPS fix, latitude and longitude delta 0.01; before the first fix a loading line "Finding your location" |
| Position interval | Every 2000 ms (design), only while the app is in the foreground |
| `deviceSeq` | A counter in memory, 1 on app start, plus 1 per frame. Keeping it across restarts is Week 2 work, with resume |
| Position fields | `accuracyM` = `coords.accuracy`; `speedKmh` = `coords.speed` × 3.6, and 0 when the speed is missing or negative; `steps` 0; `mockFlag` = `location.mocked`, false when missing |
| Socket retry | Fixed 5000 ms after a close or an error; positions are not queued |
| Mock capture rule | While the player stays in one cell, the player's team gains 10 progress per tick, tick 1000 ms (`MOCK_TICK_MS`); leaving the cell resets it to 0; at 100 the team owns the cell and progress returns to 0. Team from `MOCK_TEAM`, `BLUE` when unset |
| Mock owners | Until a cell is captured in the mock: `parseInt(h3.slice(8, 12), 16) % 4` gives 0 `RED`, 1 `BLUE`, 2 `GREEN`, 3 no owner. `ownerVersion` 0, `weight` 1, `masked` false |
| Mock bbox limit | More than 400 cells in the bbox gives 400 |
| Ring wording | No frame for your cell yet: "Stand in a hex to capture it". Otherwise "`<TEAM>` leads" (highest progress; on a tie the alphabetically first team), "owner: `<TEAM>`" or "owner: none", and the row "RED n  BLUE n  GREEN n" from `presence` |
| Connection label | "connected" or "not connected", top left |
| Permission screen | "CityConquest needs your location to play" and the button "Open settings" |
| Hex fetch error | The map without colours, the line "Could not load hexes" and the button "Retry" |
| Walk route | Start latitude 45.75372, longitude 21.22571 (the design's sample position); 10 fixes, each 0.00030 degrees of longitude further east, one every 2 s; then 15 fixes at the last point |
| Maven projects | `agent/`: `groupId` `cityconquest`, `artifactId` `fairplay-steward`, package `cityconquest.agent`, port 8091. `agent-mock-mcp/`: `artifactId` `agent-mock-mcp`, package `cityconquest.mockmcp`, port 8090. Both: Java 25, Spring Boot 4.1.2 (the ledger's version), the Maven wrapper |
| Agent auth | No check on the agent's endpoints or on the mock MCP in Week 1. Keycloak and the `mcp:read` and `mcp:propose` scopes are Week 2 work |
| Agent env vars | `MCP_URL` (`http://localhost:8090` when unset), `LLM_MODE` (`canned` when unset; `live` is refused at start-up with "Only LLM_MODE=canned is supported in Week 1") |
| Run in Week 1 | Synchronous; kept in memory; lost on restart |
| MCP read deadline | 20 s (the design's gather deadline) |
| Canned cases | `case_0193c8a1`, `case_0193c8b7`, `case_0193c8c2` (the design's sample IDs), players `pl_0417`, `pl_1102`, `pl_0733` |
| Compose | Services `agent` and `agent-mock-mcp`, profile `w5`, network `internal`, host ports `127.0.0.1:8091` and `127.0.0.1:8090`, `mem_limit: 300m` each, the ledger's `/dev/tcp` healthcheck on `/actuator/health/readiness` |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 3, Week 1: goal, the W5 row | All |
| `IMPLEMENTATION_PLAN.md` | Section 2 (contracts, fixtures, stubs, dependency map); sections 4, 5 and 6 | WK1-1, WK1-3, WK1-7, WK1-8, WK1-last |
| `plan/W5-mobile-agent.md` | Whole file | All |
| `alex/GLOSSARY.md` | Whole file | All |
| `ionut/GLOSSARY.md` | Hand-offs and Changes | WK1-0, WK1-7, WK1-8 |
| The design | §3.2 Components, rows "mobile app", "arena-mcp", "fair-play steward agent" | All |
| The design | §3.4, the consistency table (`deviceSeq`, hysteresis) | WK1-1, WK1-5 |
| The design | §3.5 Event catalog, with the `PlayerPosition` sample | WK1-1, WK1-3, WK1-5 |
| The design | §3.8 HTTP API outline: gateway, `arena-query`, `arena-mcp`, agent | WK1-1, WK1-3, WK1-7, WK1-8 |
| The design | §3.9 MCP server | WK1-1, WK1-7 |
| The design | §3.10 Fair-play steward agent; §1.4 MCP today; §1.5 Free LLMs | WK1-7 |
| The design | §3.12 Mobile app | WK1-2 to WK1-6 |
| The design | §3.13 Docker and local development; §3.14 Security basics | WK1-8 |
| `contracts/README.md`, `contracts/topics.md`, `contracts/keycloak-roles.md` | Whole files | WK1-1 |
| `contracts/schemas/HexOwner.schema.json`, `contracts/openapi/ledger.yaml` | Whole files, as the pattern | WK1-1, WK1-8 |
| `ledger/pom.xml`, `ledger/Dockerfile`, `ledger/src/main/resources/application.yml`, the `game-ledger` block of `docker-compose.yml` | As the pattern | WK1-7, WK1-8 |
| `ledger/src/main/resources/db/migration/V2__seed_teams.sql` | Team colours | WK1-4, WK1-6 |
| `.github/workflows/build.yml` | Whole file | WK1-8 |
| Expo SDK 58 documentation | `create-expo-app`, `expo-location`, environment variables, Expo Go, development builds | WK1-2 to WK1-6 |
| `react-native-maps` and `h3-js` documentation | `MapView`, `Polygon`; `latLngToCell`, `gridDisk`, `cellToBoundary`, `polygonToCells`; `h3-js` on Hermes | WK1-3, WK1-4 |
| `react-native-svg` documentation | `Circle`, stroke dash | WK1-6 |
| Spring AI 2.0 reference documentation | BOM and starter coordinates, `ChatClient`, the OpenAI model starter, the MCP client, the MCP server with `@McpTool` and Streamable HTTP | WK1-7 |

## 3. Checklist

### Plan coverage

| Plan line (section 3 row; sections 2, 4, 5; hazard tests; "Done when") | Days | Subtasks |
|---|---|---|
| Section 4 "Contracts workshop, all, Day 1-2"; lane file "Contracts workshop (everyone, about 4 hours)" | Alex's time, outside the 4.75 | WK1-1.c |
| Section 2 item 1: "MCP tool schemas (W4 with W5)"; "`proposal.events.v1` and proposal payloads (W1 with W4/W5)"; lane file: "Contracts you co-own" | 0.50 | WK1-1.a, WK1-1.b, WK1-1.c |
| Section 3, W5 Week 1: "Expo project, location permission" | 0.50 | WK1-2.a, WK1-2.b |
| Section 2 dependency map: "Phone shows hexes, from W4 `arena-query`, unblocked by W4 canned hex endpoint on Day 3"; lane file "You need": the W2 stub gateway, the W4 canned hex endpoint | 0.50 | WK1-3.a |
| Section 3, W5 Week 1: "map with `react-native-maps` polygons, `h3-js` cells around you" | 0.75 | WK1-4.a, WK1-4.b |
| Section 3, W5 Week 1: "position sending every 2 s over the WebSocket" | 0.50 | WK1-5.a, WK1-5.b |
| Section 3, W5 Week 1: "capture ring screen" | 0.50 | WK1-6.a, WK1-6.b |
| Section 3, W5 Week 1: "Pick the agent framework skeleton (Spring AI `ChatClient`) with a mock MCP server."; dependency map: "Agent needs MCP, from W4, unblocked by: W5 builds against the MCP tool schema with a mock MCP server" | 0.75 | WK1-7.a, WK1-7.b, WK1-7.c |
| Section 2 item 1: "OpenAPI drafts for ... agent"; section 4 "OpenAPI / AsyncAPI docs, each owner for their service" | 0.25 with the two below | WK1-8.a |
| Section 5: "Runs under `make up` with a healthcheck, within the memory budget in §3.13" | in WK1-8 | WK1-8.b |
| Section 5: "Unit tests plus its Testcontainers integration test pass in CI" (the Week 1 skeleton has no store or broker, so its integration tests run in process) | in WK1-8 | WK1-7.b, WK1-7.c, WK1-8.c |
| Section 3, W5 Week 1 "Done when": "On the Android emulator, a scripted GPS route into a hex fills the ring (via the stub or real gateway)." | 0.25 | WK1-last |

WK1-0 takes 0.25 day. Total: 4.75 days of tasks in a 5-day block.

Not in this block, by the plan: everything in the "Week 1 is Week 1" rule of section 0; the outdoor GPS test with W2 (section 4, Week 2); structured JSON logs with `traceparent` (section 4, Week 3; it names gateway, engine and ledger only); H15 (Week 3). Section 5's hazard-test and idempotent-consumer lines do not apply yet: the agent consumes no topic in Week 1. `proposal.events.v1` and the proposal payloads have no draft; they are on the workshop list (WK1-1.c) and are not needed before Week 2.

Order:

- Day 1: WK1-0, then WK1-1, so the drafts exist for the workshop.
- Day 2: WK1-2, WK1-3. Day 2 to 3: WK1-4. Day 3: WK1-5. Day 4: WK1-6.
- Day 4 to 5: WK1-7, WK1-8. Day 5: WK1-last.
- No other lane waits on W5 this week.
- No agent tasks run in parallel in this block: there is one working tree and the branches form one chain.

### Seam (input of WK1-1, WK1-3, WK1-5, WK1-6 and the tests)

The seam reaches the repository through WK1-1 (the contract drafts) and WK1-2.a.1 (`types.ts`), before any task that builds on it starts. `EXPO_PUBLIC_*` keys belong to WK1-2.a.1; no other task adds one.

Frames on `WS /play`, client to server:

```json
{ "type": "hello", "playerId": "pl_0417", "lastDeviceSeq": 0 }
```

```json
{ "type": "position", "deviceSeq": 1, "lat": 45.75372, "lon": 21.22571,
  "accuracyM": 8.5, "speedKmh": 4.2, "steps": 0, "mockFlag": false,
  "deviceTs": "2026-11-16T10:00:00.000Z" }
```

Server to client:

```json
{ "type": "welcome", "playerId": "pl_0417" }
```

```json
{ "type": "hexProgress", "h3": "891ec2a1d23ffff", "owner": "RED", "contested": true,
  "progress": { "RED": 0, "BLUE": 40, "GREEN": 0 },
  "presence": { "RED": 1, "BLUE": 2, "GREEN": 0 } }
```

`hello` is the first frame after the socket opens; `lastDeviceSeq` is 0 in Week 1. `owner` is `RED`, `BLUE`, `GREEN` or `null`. `progress` values are integers from 0 to 100. `presence` values are integers of at least 0. `contested` is true when a team other than the owner has progress above 0. The client sends no cell: the server computes it (design §3.12).

`GET /v1/hexes?bbox=<minLon>,<minLat>,<maxLon>,<maxLat>&res=9` returns 200 with a JSON array of `HexOwner` objects (`contracts/schemas/HexOwner.schema.json`), one per resolution-9 cell whose centre lies in the box:

```json
[ { "h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 1, "weight": 1, "masked": false } ]
```

A missing or malformed `bbox`, or `res` other than 9, gives 400.

TypeScript, in `mobile/src/types.ts` (WK1-2.a.1 writes this file exactly):

```ts
export type TeamId = 'RED' | 'BLUE' | 'GREEN';
export type HexState = { h3: string; ownerTeam: TeamId | null; ownerVersion: number; weight: number; masked: boolean };
export type HexProgress = { type: 'hexProgress'; h3: string; owner: TeamId | null; contested: boolean;
  progress: Record<TeamId, number>; presence: Record<TeamId, number> };
export type Fix = { lat: number; lon: number; accuracyM: number; speedKmh: number; mockFlag: boolean };
```

Module signatures the app tasks and the tests share:

```ts
// mobile/src/config.ts
export const config: { gatewayWsUrl: string; queryUrl: string; playerId: string; teamId: TeamId };
// mobile/src/teams.ts
export const TEAM_COLOURS: Record<TeamId, string>;
// mobile/src/hexes.ts
export function cellOf(lat: number, lon: number): string;                 // resolution 9
export function cellsAround(cell: string): string[];                      // gridDisk(cell, 3)
export function boundaryOf(cell: string): { latitude: number; longitude: number }[];
export function bboxOf(cells: string[]): [number, number, number, number]; // minLon, minLat, maxLon, maxLat
// mobile/src/api.ts
export function fetchHexes(bbox: [number, number, number, number]): Promise<HexState[]>;
// mobile/src/gateway.ts
export type GatewayHandlers = { onStatus(connected: boolean): void; onHexProgress(frame: HexProgress): void };
export function connectGateway(url: string, playerId: string, handlers: GatewayHandlers,
  WebSocketImpl?: typeof WebSocket): { sendPosition(fix: Fix): void; close(): void };
// mobile/src/components/CaptureRing.tsx
export function CaptureRing(props: { cell: string | null; frame: HexProgress | null }): JSX.Element;
```

Agent, `POST /v1/runs` with body `{ "dryRun": true }`, answer 201:

```json
{ "runId": "run_3f2c9a1e-5b7d-4c1a-9e8f-2d6b4a7c0e11", "status": "COMPLETED", "dryRun": true,
  "caseCount": 3, "summary": "CANNED: 3 cases reviewed" }
```

`GET /v1/runs/{id}` returns the same object with 200, or 404. Errors are `application/problem+json`.

The mock MCP's answer to `list_suspicion_cases`:

```json
{ "cases": [ { "caseId": "case_0193c8a1", "playerId": "pl_0417", "day": "2026-12-09",
  "ruleHits": ["TELEPORT", "MOCK_FLAG"], "modelScore": 0.97,
  "featureSummary": "jump 5.2 km in 8 s, mock flag on", "evidenceIds": ["pos_88213", "pos_88214"] } ] }
```

Its answer to each of the six propose tools:

```json
{ "proposalId": "prop_mock_0001", "status": "PENDING", "dedupeKey": "mock:<tool name>", "duplicateOf": null }
```

### 3.1 Subagents

Alex asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Alex, re-runs the checks, writes the glossary and does WK1-0 and WK1-last. It does not implement the agent tasks itself.

Subagents for this block, in `.claude/agents/`:

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `alex-mobile` | The Expo app in TypeScript, the mock, the `/play` and hex drafts, the CI `mobile` job | Sonnet 5.5, medium effort | new |
| `alex-agent` | The two Spring Boot and Spring AI projects, the MCP tool schemas, the agent OpenAPI draft, the compose services | Opus 5.5, high effort | new |
| `alex-tests` | Jest tests of the app; JUnit 5 tests of the two Maven projects | Sonnet 5.5, medium effort | new |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK1-1.a.1 | `alex-mobile` | `/play` frame schemas and the hex list draft | `contracts/schemas/Play*.schema.json`, `contracts/play-draft.md`, `contracts/README.md` | first, after WK1-0 |
| WK1-1.b.1 | `alex-agent` | MCP tool schemas | `contracts/mcp/tools.json` | after WK1-1.a.1 |
| WK1-2.a.1 | `alex-mobile` | Expo project, config, scripts | `mobile/**` except `mobile/dev/**` and `*.test.ts`, `*.test.tsx` | after WK1-1.b.1 |
| WK1-2.b.1 | `alex-mobile` | Location permission and the permission screen | `mobile/App.tsx`, `mobile/src/screens/**`, `mobile/src/components/PermissionScreen.tsx`, `mobile/app.json` | after WK1-2.a.1 |
| WK1-3.a.1 | `alex-mobile` | The mock and the walk script | `mobile/dev/**`, `mobile/package.json`, `mobile/package-lock.json` | after WK1-2.b.1 |
| WK1-4.a.1 | `alex-mobile` | H3 helpers, hex fetch, map with polygons | `mobile/src/hexes.ts`, `mobile/src/api.ts`, `mobile/src/teams.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/package.json`, `mobile/package-lock.json`, `mobile/app.json` | after WK1-3.a.1 |
| WK1-4.b.1 | `alex-tests` | Tests of the H3 helpers and the hex fetch | `mobile/src/hexes.test.ts`, `mobile/src/api.test.ts` | after WK1-4.a.1 |
| WK1-5.a.1 | `alex-mobile` | Gateway client and position sending | `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx` | after WK1-4.b.1 |
| WK1-5.b.1 | `alex-tests` | Tests of the gateway client | `mobile/src/gateway.test.ts` | after WK1-5.a.1 |
| WK1-6.a.1 | `alex-mobile` | Capture ring panel | `mobile/src/components/CaptureRing.tsx`, `mobile/src/screens/PlayScreen.tsx`, `mobile/package.json`, `mobile/package-lock.json` | after WK1-5.b.1 |
| WK1-6.b.1 | `alex-tests` | Tests of the ring and the screen states | `mobile/src/components/CaptureRing.test.tsx`, `mobile/src/screens/PlayScreen.test.tsx` | after WK1-6.a.1 |
| WK1-7.a.1 | `alex-agent` | The mock MCP | `agent-mock-mcp/**` except `agent-mock-mcp/src/test/**` | after WK1-6.b.1 |
| WK1-7.b.1 | `alex-agent` | The agent skeleton | `agent/**` except `agent/src/test/**` | after WK1-7.a.1 |
| WK1-7.c.1 | `alex-tests` | Tests of both Maven projects | `agent/src/test/**`, `agent-mock-mcp/src/test/**` | after WK1-7.b.1 |
| WK1-8.a.1 | `alex-agent` | OpenAPI draft for the agent | `contracts/openapi/agent.yaml` | after WK1-7.c.1 |
| WK1-8.b.1 | `alex-agent` | Images and compose services | `agent/Dockerfile`, `agent/.dockerignore`, `agent-mock-mcp/Dockerfile`, `agent-mock-mcp/.dockerignore`, the `agent` and `agent-mock-mcp` blocks of `docker-compose.yml` | after WK1-8.a.1 |
| WK1-8.c.1 | `alex-mobile` | CI `mobile` job | `.github/workflows/build.yml` | after WK1-8.b.1 |

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus the seam above and the rows of the "Smaller values" table the task uses. The subagent's own file holds its scope, documents and rules.
- If the Agent tool does not list one of these subagents, stop and ask Alex to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Alex. A new subagent is their decision.
- One agent task runs at a time. If a task turns out to need a file outside its list, the agent stops and reports.
- Re-run each verify command yourself before you tick the box, and for a rule that matters check that the test fails when the rule is broken, then restore the code. Agent reports are evidence, not proof.
- Each value an agent set that its task did not give gets a Changes line in the glossary.
- When an agent lists a Blocked question, ask Alex, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.
- Emulator checks are this session's: start the mock and the app, take a screenshot with `adb exec-out screencap -p`, and look at it.

### WK1-0 Preflight (0.25 d, first, this session)

- [ ] `git status`, `git branch --show-current`, `git pull`. List local changes; do not touch them.
- [ ] Install with winget (Alex's decision, Day 1): `EclipseAdoptium.Temurin.25.JDK`, `ezwinports.make`, `GitHub.cli`, `Docker.DockerDesktop`. JDK 17 stays installed. If Docker Desktop asks for a reboot or for a WSL update, stop and tell Alex. `gh auth login` is interactive: ask Alex to run it.
- [ ] Toolchain: `java -version` reports 25 (set `JAVA_HOME` to the JDK 25 folder for this session's commands if the shell still sees 17, as `ionut/GLOSSARY.md` records), `make --version` runs, `gh --version` runs, `docker info` answers, `docker compose version` runs, `node -v` reports 24, `adb version` runs. If one fails, stop and tell Alex.
- [ ] Create the AVD: `avdmanager create avd -n cityconquest -k "system-images;android-36.1;google_apis;x86_64" -d pixel_8`. Start it with `emulator -avd cityconquest`; `adb devices` lists one `emulator-` line. Do not change `floorwars` or `floorwars35`.
- [ ] Baseline before any change, summary lines recorded: `make up` with its health column, `cd ledger && ./mvnw -B verify`, `gh run list --limit 3`, `gh pr list`.
- [ ] Re-check section 1: the other members' `GLOSSARY.md` files (Hand-offs, Changes), new files on `main`, the state of `contracts/`. If a W2 or W4 stub, a `/play` schema or an MCP tool schema has appeared, or the workshop has frozen something that differs from the seam, stop and ask Alex.
- [ ] Create `w5/base` from `main` and commit `alex/`, `IMPLEMENTATION_PLAN.md` and `plan/W5-mobile-agent.md` in one commit. `alex/GLOSSARY.md` holds the Day 1 decisions. Push, open the PR, and tell Alex the team needs to see the Week 1 and Week 2 "Done when" change.
- Done when: the baseline is recorded, the AVD boots, anything that differs from section 1 is listed, and failures that were already there are listed, not fixed silently.

### WK1-1 Contract drafts W5 owns or needs (0.50 d, Day 1, branch `w5/contracts`)

#### WK1-1.a The `/play` frames and the hex list are on paper for the workshop

**WK1-1.a.1** `/play` frame schemas and the hex list draft. Subagent: `alex-mobile`. Files: `contracts/schemas/Play*.schema.json`, `contracts/play-draft.md`, `contracts/README.md`.

- [ ] `contracts/schemas/PlayHello.schema.json`, `PlayPosition.schema.json`, `PlayWelcome.schema.json`, `PlayHexProgress.schema.json`: JSON Schema draft 2020-12, written from the four frames of the seam, in the style of `HexOwner.schema.json`. All fields required. Team values are the enum `RED`, `BLUE`, `GREEN`; `owner` also allows `null`. `progress` values are integers 0 to 100, `presence` values integers of at least 0, `deviceSeq` and `lastDeviceSeq` integers of at least 0, `deviceTs` a `date-time` string ending in `Z`. Extra fields are allowed, as in the W1 schemas. Each schema carries the seam's frame under `examples`.
- [ ] `contracts/play-draft.md`: status line "DRAFT by W5, for W2 and W4 at the workshop"; the four frames and their rules from the seam; the `GET /v1/hexes` request and response from the seam; the statement that the mock in `mobile/dev/` serves exactly this; the open point that the design puts the access token in the WebSocket handshake while `hello` carries `playerId` under `AUTH=dev`.
- [ ] `contracts/README.md`: under "Layout" add lines for `play-draft.md`, the `Play*` schemas and `mcp/tools.json`; under "Open for the workshop" add "the `/play` frames and the `GET /v1/hexes` response (W5 drafts, owned by W2 and W4)" and "the MCP tool schemas (W5 draft, with W4)". Change nothing else in the file.
- [ ] No file goes under `contracts/fixtures/`: `make replay-fixtures` publishes every folder there as a topic.
- Verify: `python -c "import json,glob; fs=glob.glob('contracts/schemas/Play*.json'); [json.load(open(f)) for f in fs]; print(len(fs), 'play schemas parse')"`. Paste the line.
- Done when: four schemas parse and `contracts/play-draft.md` says it is a draft.

#### WK1-1.b The 11 MCP tools have draft schemas

**WK1-1.b.1** MCP tool schemas. Subagent: `alex-agent`. Files: `contracts/mcp/tools.json`.

- [ ] One JSON array in the shape of an MCP `tools/list` result: per tool `name`, `description`, `inputSchema`, `outputSchema`, plus `kind` (`read` or `propose`).
- [ ] The 11 tools of the design §3.9, with these inputs and bounds: `list_suspicion_cases` (`day` date, `minScore` 0 to 1, `limit` 1 to 200); `get_player_movement_summary` (`playerId`, `days` 1 to 7); `get_hex_dominance` (`from`, `to` dates, `region` not required); `get_known_false_positive_zones` (no input); `list_proposals` (`status` not required, `sinceDays` at least 1); `propose_sanction` (`playerIds` 1 to 10, `level` from `WARN`, `SHADOW_FLAG`, `SUSPEND_24H`, `SUSPEND_7D`, `caseIds` at least 1, `rationale`); `propose_case_dismissal` (`caseIds` 1 to 50, `pattern`, `rationale`); `propose_detector_rule` (`rule`, `parameter`, `newValue` number, `zone` not required, `evidence` array of IDs); `propose_hex_mask` (`hexes` 1 to 30, `reason` from `TRANSIT`, `UNSAFE`, `PRIVATE`, `evidence`); `propose_hex_weight` (`hexes` 1 to 30, `weight` 0.25 to 3, `until` date-time, `evidence`); `propose_capture_hold` (`playerId`, `minutes` 1 to 10, `caseId`).
- [ ] Output of `list_suspicion_cases` and of the six propose tools: the two blocks of the seam. Output of the other four read tools: an object with one array property (`days`, `hexes`, `zones`, `proposals`) whose items are objects holding the fields the design's "Output" column names; leave their inner field types open (`"type": "object"`) and say so in the tool's `description`.
- [ ] H3 fields use the pattern `^[0-9a-f]{15}$`, as the W1 schemas do.
- Verify: `python -c "import json; t=json.load(open('contracts/mcp/tools.json')); print(len(t), 'tools', sum(x['kind']=='read' for x in t), 'read', sum(x['kind']=='propose' for x in t), 'propose')"`. Paste the line.
- Done when: the line reads `11 tools 5 read 6 propose`.

- [ ] This session: compare the committed drafts with the seam field by field, then push `w5/contracts` and open its PR.

#### WK1-1.c The workshop (Alex's own. Do not mark it done.)

- [ ] Alex takes these to the team: the four `/play` frames and the `GET /v1/hexes` response (W2 and W4 own them); the token in the handshake against `playerId` in `hello`; the 11 tool schemas (with W4); `proposal.events.v1` and the proposal payloads, which have no draft (with W1 and W4); the missing join screen; the Week 1 and Week 2 "Done when" change; who seeds the Week 3 "seeded night" (the lane file's timing conflict, with W3).
- [ ] After the freeze, this session applies the team's changes to the drafts, the mock and the app. Each change gets a Changes line in the glossary.

### WK1-2 Expo project, location permission (0.50 d, Day 2, branch `w5/mobile`)

#### WK1-2.a The project builds and its checks run

**WK1-2.a.1** Expo project, config, scripts. Subagent: `alex-mobile`. Files: `mobile/**` except `mobile/dev/**` and test files.

- [ ] `npx create-expo-app@latest mobile --template blank-typescript`. Record the Expo SDK version; it must be 58. Set the name, slug, Android package and portrait orientation from the values table in `app.json`.
- [ ] Add `expo-location` with `npx expo install`. Add dev dependencies `jest-expo`, `@testing-library/react-native` and the Jest types with `npx expo install`, and the `jest` block with preset `jest-expo` in `package.json`.
- [ ] Scripts in `package.json`: `typecheck` = `tsc --noEmit`, `test` = `jest`. Keep the template's `start` and `android`.
- [ ] `mobile/.env.example` with the four keys of the values table. `mobile/src/config.ts` reads them from `process.env.EXPO_PUBLIC_*` and throws at start-up, naming the key, when one is missing or `EXPO_PUBLIC_TEAM_ID` is not `RED`, `BLUE` or `GREEN`. No host or port appears anywhere else in `mobile/src`.
- [ ] `mobile/src/types.ts` exactly as in the seam. `mobile/src/teams.ts` with `TEAM_COLOURS` from the values table.
- [ ] Write no tests: they belong to the test tasks. Jest must exit 0 while there are none: set `passWithNoTests` in the `jest` block.
- Verify: `cd mobile && cp -n .env.example .env; npm run typecheck && npm test`. Paste both summary lines.
- Done when: both commands exit 0 and `git status` shows no `mobile/.env` and no `node_modules`.

#### WK1-2.b The app asks for location and handles a refusal

**WK1-2.b.1** Location permission and the permission screen. Subagent: `alex-mobile`. Files: `mobile/App.tsx`, `mobile/src/screens/**`, `mobile/src/components/PermissionScreen.tsx`, `mobile/app.json`.

- [ ] On start the app asks for foreground location only (`requestForegroundPermissionsAsync`). No background permission is declared in `app.json` (design §3.12: nothing in the background).
- [ ] While the answer is pending: the line "Checking location permission".
- [ ] Refused: `PermissionScreen` with the text "CityConquest needs your location to play" and the button "Open settings", which calls `Linking.openSettings()`. No map is rendered. When the app returns to the foreground it checks the permission again and moves on if it was granted.
- [ ] Granted: `PlayScreen`, which in this task shows only the line "Finding your location" until the first fix and then the fix's latitude and longitude as text.
- [ ] The button has a tap target of at least 44 by 44 points and an `accessibilityRole` of `button`.
- Verify: `cd mobile && npm run typecheck && npm test`. Paste both summary lines.
- Done when: both exit 0. This session then checks on the `cityconquest` AVD, with screenshots: the permission dialog appears; after "Don't allow" the permission screen shows and "Open settings" opens the app's settings; after granting, the coordinates set with `adb emu geo fix 21.22571 45.75372` appear.

### WK1-3 Stand-ins for the gateway and the hex endpoint (0.50 d, Day 2, branch `w5/mobile`)

#### WK1-3.a The mock serves `/play` and `/v1/hexes` as the seam says

**WK1-3.a.1** The mock and the walk script. Subagent: `alex-mobile`. Files: `mobile/dev/**`, `mobile/package.json`, `mobile/package-lock.json`.

- [ ] Dev dependency `ws` 8.x. `h3-js` as a dependency, added with `npx expo install h3-js` or `npm install h3-js` (the app uses it from WK1-4).
- [ ] `mobile/dev/mock-gateway.mjs`, Node built-ins plus `ws` and `h3-js` only. It exports `start({ playPort, queryPort, tickMs, team })`, which returns a `close()` function, and starts with ports 8082 and 8085, `MOCK_TICK_MS` and `MOCK_TEAM` when run directly.
- [ ] `WS /play`: after `hello` it answers `welcome` with the same `playerId`. For each `position` it computes the resolution-9 cell. Every tick it applies the mock capture rule of the values table to each connection and sends one `hexProgress` for the connection's current cell, with `presence` 1 for the mock team and 0 for the others, and `contested` as the seam defines it. A frame that is not JSON, has an unknown `type`, or is a `position` before `hello` is logged on one line and ignored; the socket stays open.
- [ ] `GET /v1/hexes` on the query port, as in the seam, with the mock owners rule and the 400 cases of the seam and the values table. A cell captured over `/play` is returned with the new owner and `ownerVersion` 1 higher. `GET /health` returns 200. CORS is not needed.
- [ ] `mobile/dev/walk.mjs`: sends the walk route of the values table with `adb emu geo fix <lon> <lat>`, printing one line per fix; exits non-zero when `adb` fails.
- [ ] Scripts: `mock` = `node dev/mock-gateway.mjs`, `walk` = `node dev/walk.mjs`, `test:mock` = `node --test dev/`.
- [ ] `mobile/dev/mock-gateway.test.mjs`, with `node:test` and a tick of 20 ms on free ports, cases by name: `helloGetsWelcome`, `tenTicksInOneCellCaptureIt`, `leavingTheCellResetsProgress`, `hexesReturnsCapturedCellWithNewOwner`, `hexesWithoutBboxReturns400`, `malformedFrameIsIgnoredAndSocketStaysOpen`.
- Verify: `cd mobile && npm run test:mock`. Paste the summary lines (`pass`, `fail`).
- Done when: six tests pass and `npm run mock` prints both ports.

### WK1-4 Map with polygons and the cells around you (0.75 d, Day 2 to 3, branch `w5/mobile`)

#### WK1-4.a The map shows the 37 cells around you, coloured by owner

**WK1-4.a.1** H3 helpers, hex fetch, map. Subagent: `alex-mobile`. Files: `mobile/src/hexes.ts`, `mobile/src/api.ts`, `mobile/src/teams.ts`, `mobile/src/screens/PlayScreen.tsx`, `mobile/package.json`, `mobile/package-lock.json`, `mobile/app.json`.

- [ ] Add `react-native-maps` with `npx expo install`.
- [ ] `hexes.ts` with the four functions of the seam, on `h3-js`. `boundaryOf` returns the cell's vertices as `{ latitude, longitude }`.
- [ ] First check that `h3-js` loads under Hermes in Expo Go on the AVD (`cellOf` returns a 15-character string on the device). Read the `h3-js` documentation and issue tracker for Hermes before changing anything. If it needs a library or a polyfill that section 0 does not approve, stop and report with your recommendation.
- [ ] `api.ts`: `fetchHexes` calls `config.queryUrl + '/v1/hexes?bbox=...&res=9'` with the header `Authorization: Bearer dev-<playerId>`, a 5 s timeout, and rejects on a status other than 200 or a body that is not an array.
- [ ] `PlayScreen`: a `MapView` filling the screen, centred on the first fix with the deltas of the values table, `showsUserLocation` on. It watches the position with `watchPositionAsync` (high accuracy, `timeInterval` 2000) and keeps the last fix.
- [ ] One `Polygon` per cell of `cellsAround(currentCell)`, coloured by the values table from the fetched `HexState` list. The polygons are recomputed and the hexes fetched again only when the current cell changes.
- [ ] States: before the first fix "Finding your location"; while the first fetch runs the cells are drawn without colours; a failed fetch shows the cells without colours, the line "Could not load hexes" and the button "Retry", which fetches again.
- [ ] If Expo Go on the AVD cannot show the map with SDK 58, stop and report what you saw. The approved way out is `expo-dev-client` with a local Android build; this session confirms with Alex before you switch, because Google Maps then needs an API key.
- Verify: `cd mobile && npm run typecheck && npm test`. Paste both summary lines.
- Done when: both exit 0. This session then checks on the AVD with the mock running, with screenshots: 37 hexagons around the fix set by `adb emu geo fix 21.22571 45.75372`, in three team colours plus cells with no fill; with the mock stopped and the app restarted, "Could not load hexes" and "Retry"; with the mock started again, "Retry" brings the colours.

#### WK1-4.b The H3 helpers and the fetch are proved by tests

**WK1-4.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/hexes.test.ts`, `mobile/src/api.test.ts`.

- [ ] `hexes.test.ts`, cases by name: `cellOfReturnsResolutionNineCell`, `cellsAroundReturns37CellsIncludingTheCentre`, `boundaryOfReturnsSixLatitudeLongitudePairs`, `bboxOfContainsEveryCellCentreInLonLatOrder`, `cellOfIsStableInsideOneCell`.
- [ ] `api.test.ts`, with `fetch` replaced by a Jest mock, cases by name: `fetchHexesBuildsTheBboxAndResQuery`, `fetchHexesSendsTheDevBearer`, `fetchHexesRejectsOnStatus500`, `fetchHexesRejectsWhenTheBodyIsNotAnArray`.
- Verify: `cd mobile && npx jest src/hexes.test.ts src/api.test.ts`. Paste the summary line.
- Done when: nine tests pass.

### WK1-5 Position sending every 2 s over the WebSocket (0.50 d, Day 3, branch `w5/mobile`)

#### WK1-5.a The app sends its position every 2 s and listens for progress

**WK1-5.a.1** Gateway client and position sending. Subagent: `alex-mobile`. Files: `mobile/src/gateway.ts`, `mobile/src/screens/PlayScreen.tsx`.

- [ ] `connectGateway` as in the seam, with the platform `WebSocket` unless one is passed in. On open it sends `hello` with `lastDeviceSeq` 0 and calls `onStatus(true)` when `welcome` arrives. On close or error it calls `onStatus(false)` and opens a new socket after 5000 ms, until `close()` is called.
- [ ] `sendPosition(fix)` sends one `position` frame built from the values table, with the next `deviceSeq` and `deviceTs` = now. While the socket is not open and welcomed it sends nothing and queues nothing; `deviceSeq` does not advance.
- [ ] A `hexProgress` frame goes to `onHexProgress`. A frame that is not JSON or has another `type` is ignored and logged with `console.warn`.
- [ ] `PlayScreen`: one gateway connection for the life of the screen. A timer of 2000 ms calls `sendPosition` with the last fix, and only when there is a fix. The timer runs only while `AppState` is `active`; it is cleared on unmount with the connection.
- [ ] The label "connected" or "not connected" at the top left, above the map, from `onStatus`.
- [ ] A `hexProgress` whose `owner` differs from the stored owner of that cell updates the cell's colour without a new fetch.
- [ ] The client sends no cell and never claims a capture (design §3.14).
- Verify: `cd mobile && npm run typecheck && npm test`. Paste both summary lines.
- Done when: both exit 0. This session then checks on the AVD with the mock running: the mock's log shows one `position` about every 2 s with rising `deviceSeq`; stopping the mock turns the label to "not connected" and starting it again turns it back within 10 s; with the app in the background for 10 s the mock logs no position.

#### WK1-5.b The client's rules are proved by tests

**WK1-5.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/gateway.test.ts`.

- [ ] With a fake `WebSocket` class passed as `WebSocketImpl` and Jest fake timers, cases by name: `sendsHelloOnOpen`, `reportsConnectedAfterWelcome`, `positionFrameHasTheSeamFieldsAndRisingDeviceSeq`, `sendsNothingBeforeWelcome`, `dropsPositionsWhileDisconnectedAndKeepsDeviceSeq`, `reconnectsFiveSecondsAfterClose`, `closeStopsReconnecting`, `passesHexProgressToTheHandler`, `ignoresAFrameThatIsNotJson`, `ignoresAnUnknownFrameType`, `negativeOrMissingSpeedBecomesZero`.
- Verify: `cd mobile && npx jest src/gateway.test.ts`. Paste the summary line.
- Done when: eleven tests pass, and `dropsPositionsWhileDisconnectedAndKeepsDeviceSeq` fails when the open-and-welcomed check in `sendPosition` is removed (this session checks that and restores the code).

### WK1-6 Capture ring screen (0.50 d, Day 4, branch `w5/mobile`)

#### WK1-6.a The panel shows the ring for the hex you are in

**WK1-6.a.1** Capture ring panel. Subagent: `alex-mobile`. Files: `mobile/src/components/CaptureRing.tsx`, `mobile/src/screens/PlayScreen.tsx`, `mobile/package.json`, `mobile/package-lock.json`.

- [ ] Add `react-native-svg` with `npx expo install`.
- [ ] `CaptureRing` as in the seam: a panel across the bottom of the screen, over the map. Left: a ring of 96 points drawn with two SVG circles, the arc filled to the leading team's progress in that team's colour, with the percentage as text in its centre. Right: the lines of the values table's ring wording.
- [ ] `frame` is used only when `frame.h3` equals `cell`; otherwise, and when either is `null`, the ring is empty at 0% and the panel shows "Stand in a hex to capture it".
- [ ] All progress 0: the ring is empty, the text shows "0%", the "leads" line is left out, and the owner and presence lines stay.
- [ ] Text on the panel has a contrast ratio of at least 4.5 to 1 against the panel background. The panel has `accessibilityLabel` "Capture progress" and the percentage is exposed with `accessibilityValue`.
- [ ] `PlayScreen` keeps the last `hexProgress` and passes it with the current cell (`cellOf` of the last fix; `null` before the first fix). The map's bottom padding equals the panel's height so the map's own controls stay visible.
- Verify: `cd mobile && npm run typecheck && npm test`. Paste both summary lines.
- Done when: both exit 0. This session then checks on the AVD with the mock running and a fixed position: screenshots 4 s apart show the percentage rising, and after 10 s the cell under the player takes the mock team's colour.

#### WK1-6.b The ring and the screen states are proved by tests

**WK1-6.b.1** Tests. Subagent: `alex-tests`. Files: `mobile/src/components/CaptureRing.test.tsx`, `mobile/src/screens/PlayScreen.test.tsx`.

- [ ] `CaptureRing.test.tsx`, cases by name: `showsTheLeadingTeamAndItsPercentage`, `showsOwnerNoneForAnUnownedHex`, `showsPresenceCountsForThreeTeams`, `tieGoesToTheAlphabeticallyFirstTeam`, `frameForAnotherCellShowsTheStandInAHexLine`, `nullFrameShowsTheStandInAHexLine`, `zeroProgressLeavesOutTheLeadsLine`.
- [ ] `PlayScreen.test.tsx`, with `expo-location`, `react-native-maps`, `api` and `gateway` mocked, cases by name: `refusedPermissionShowsThePermissionScreenAndNoMap`, `showsFindingYourLocationBeforeTheFirstFix`, `failedHexFetchShowsRetryAndRetryFetchesAgain`, `showsNotConnectedUntilTheGatewayReportsConnected`.
- Verify: `cd mobile && npm test`. Paste the summary line.
- Done when: the whole Jest suite passes with 31 tests (9 + 11 + 7 + 4).

- [ ] This session: push `w5/mobile` and open its PR after WK1-6.b.

### WK1-7 Agent framework skeleton with a mock MCP server (0.75 d, Day 4 to 5, branch `w5/agent`)

#### WK1-7.a The mock MCP serves the 11 tools

**WK1-7.a.1** The mock MCP. Subagent: `alex-agent`. Files: `agent-mock-mcp/**` except `agent-mock-mcp/src/test/**`.

- [ ] Maven project with the values table's coordinates and the Maven wrapper copied from `ledger/` (with the exec bit: `git update-index --chmod=+x agent-mock-mcp/mvnw`). Spring Boot parent 4.1.2. The Spring AI BOM at the latest 2.0.x release; look the version and the starter coordinates up in the Spring AI 2.0 reference and Maven Central, and record them. Dependencies: Web MVC, Actuator, the Spring AI MCP server starter for Web MVC; test scope: Spring Boot test. Surefire runs `*Test`, Failsafe runs `*IT` in `verify`, as in `ledger/pom.xml`. `finalName` `agent-mock-mcp`.
- [ ] `application.yml`: port 8090; Streamable HTTP, stateless, endpoint `POST /mcp` (design §1.4 and §3.8); virtual threads on; Actuator exposes `health` with the readiness and liveness probes.
- [ ] One `@McpTool` method per tool of `contracts/mcp/tools.json`, with the same names and parameters. Each returns the content of `src/main/resources/canned/<tool name>.json`. `list_suspicion_cases` returns three cases with the IDs and players of the values table, in the seam's shape. The six propose tools return the seam's propose answer with their own name in `dedupeKey`. The other four read tools return an object with their array property holding two small items.
- [ ] No guard, no bounds check, no auth: this is a stand-in, and the guards are W4's.
- Verify: `cd agent-mock-mcp && ./mvnw -B -q verify`. Paste the summary line.
- Done when: the build passes and, with `./mvnw spring-boot:run`, `http://127.0.0.1:8090/actuator/health/readiness` answers `UP`.

#### WK1-7.b The agent runs once through MCP and `ChatClient`

**WK1-7.b.1** The agent skeleton. Subagent: `alex-agent`. Files: `agent/**` except `agent/src/test/**`.

- [ ] Maven project with the values table's coordinates, set up like WK1-7.a.1. Dependencies: Web MVC, Validation, Actuator, the Spring AI OpenAI model starter, the Spring AI MCP client starter; test scope: Spring Boot test, the Spring AI MCP server starter for Web MVC. `finalName` `fairplay-steward`. No JDBC, no Kafka: `agentdb` and the triggers are Week 2 work.
- [ ] `application.yml`: port 8091; virtual threads on; Actuator as in the mock; `agent.mcp.url: ${MCP_URL:http://localhost:8090}`; `agent.llm.mode: ${LLM_MODE:canned}`; the MCP client pointed at `agent.mcp.url` over Streamable HTTP with a request timeout of 20 s; temperature 0.1 (design §3.10). The application starts with no LLM key present.
- [ ] `agent.llm.mode` = `canned`: the `ChatModel` bean is a class of yours that answers `CANNED: <n> cases reviewed`, where n is read from the prompt. Any other mode: the application refuses to start with the message of the values table. The provider chain is Week 3 work; build none of it.
- [ ] `POST /v1/runs`, body `{ "dryRun": true }`: calls the MCP tool `list_suspicion_cases` with `day` = yesterday in UTC, `minScore` 0.5, `limit` 200; makes one `ChatClient` call with a prompt that states the number of cases; stores and returns the run of the seam with 201. `dryRun` false or missing gives 400 with the detail "Only dryRun=true is supported in Week 1".
- [ ] `GET /v1/runs/{id}`: 200 with the stored run, 404 for an unknown ID.
- [ ] When the MCP server cannot be reached, times out or returns an error: 502, problem+json, detail "MCP server unavailable". No run is stored.
- [ ] The agent calls no propose tool. Errors are `application/problem+json`, with English texts whatever the `Accept-Language` (`spring.web.locale: en`, `spring.web.locale-resolver: fixed`, as in the ledger).
- Verify: `cd agent && ./mvnw -B -q verify`. Paste the summary line.
- Done when: the build passes and, with the mock MCP and the agent both started by `./mvnw spring-boot:run`, `curl -s -X POST -H "Content-Type: application/json" -d "{\"dryRun\":true}" http://127.0.0.1:8091/v1/runs` returns `"caseCount":3` and `"summary":"CANNED: 3 cases reviewed"`.

#### WK1-7.c Both projects are proved by tests

**WK1-7.c.1** Tests. Subagent: `alex-tests`. Files: `agent/src/test/**`, `agent-mock-mcp/src/test/**`.

- [ ] `agent-mock-mcp`: `MockMcpIT`, on a random port, through a Spring AI MCP client or plain HTTP, cases by name: `toolsListHasTheElevenNamesOfTheContract` (names read from `contracts/mcp/tools.json`), `listSuspicionCasesReturnsThreeCannedCases`, `proposeSanctionReturnsPendingWithItsDedupeKey`, `healthNeedsNoAuthorization`.
- [ ] `agent`: `AgentRunIT`, on a random port, against an MCP server started in the test with one `list_suspicion_cases` tool returning two cases, cases by name: `runCallsListSuspicionCasesAndReturnsACompletedRun` (201, `caseCount` 2, `summary` `CANNED: 2 cases reviewed`), `getReturnsTheStoredRun`, `getUnknownRunReturns404`, `dryRunFalseReturns400`, `missingBodyReturns400`, `mcpServerDownReturns502AndStoresNoRun`, `healthNeedsNoAuthorization`.
- [ ] `agent`: `LlmModeTest`: `anyModeButCannedRefusesToStart`.
- Verify: `cd agent-mock-mcp && ./mvnw -B verify && cd ../agent && ./mvnw -B verify`. Paste both summary lines.
- Done when: four tests pass in the mock and eight in the agent, and `mcpServerDownReturns502AndStoresNoRun` fails when the agent's MCP error handling is removed (this session checks that and restores the code).

### WK1-8 OpenAPI draft, compose services, CI job (0.25 d, Day 5, branch `w5/agent`; 8.b and 8.c are the first to move to Week 2)

#### WK1-8.a The agent's endpoints are documented

**WK1-8.a.1** OpenAPI draft. Subagent: `alex-agent`. Files: `contracts/openapi/agent.yaml`.

- [ ] OpenAPI 3.1, server `http://localhost:8091`, in the style of `contracts/openapi/ledger.yaml`. Paths `POST /v1/runs` and `GET /v1/runs/{id}` with the request, the responses 200, 201, 400, 404, 502 as built in WK1-7, the run schema and the problem+json schema.
- [ ] `GET /v1/runs/{id}/trace` (design §3.8) is listed with a summary and the tag `planned`, without schemas. A note says the endpoints carry no auth until Keycloak in Week 2.
- Verify: `python -c "import yaml; d=yaml.safe_load(open('contracts/openapi/agent.yaml')); print(d['openapi'], len(d['paths']), 'paths')"`. If PyYAML is missing on this machine, say so and report what you checked by reading the file.
- Done when: the line reads `3.1.0 3 paths` and the two built paths match the responses of `AgentRunIT`.

#### WK1-8.b Both services start under the `w5` profile

**WK1-8.b.1** Images and compose services. Subagent: `alex-agent`. Files: the two `Dockerfile` and `.dockerignore` files, the `agent` and `agent-mock-mcp` blocks of `docker-compose.yml`.

- [ ] Each `Dockerfile` follows `ledger/Dockerfile`: build with the wrapper on `eclipse-temurin:25-jdk`, run on `eclipse-temurin:25-jre` with `-XX:MaxRAMPercentage=70`.
- [ ] `docker-compose.yml` gains two service blocks with the values table's settings, both with `profiles: ["w5"]`. `agent` gets `MCP_URL: http://agent-mock-mcp:8090` and `LLM_MODE: canned`, and depends on a healthy `agent-mock-mcp`. Change no other line of the file.
- [ ] Plain `docker compose config --services` lists the same services as before the change.
- Verify: `docker compose config -q && make up && docker compose --profile w5 up -d --build --wait && docker compose --profile w5 ps && curl -s -X POST -H "Content-Type: application/json" -d "{\"dryRun\":true}" http://127.0.0.1:8091/v1/runs`. Paste the health column and the answer.
- Done when: both services are `healthy` and the run returns `"caseCount":3`.

#### WK1-8.c CI checks the app

**WK1-8.c.1** CI `mobile` job. Subagent: `alex-mobile`. Files: `.github/workflows/build.yml`.

- [ ] A second job `mobile` on `ubuntu-latest`: `actions/checkout` and `actions/setup-node` at the major versions current today (look them up), Node 24 with the npm cache keyed on `mobile/package-lock.json`; then in `mobile/`: `npm ci`, `cp .env.example .env`, `npm run typecheck`, `npm test`, `npm run test:mock`. Change nothing in the existing `build` job.
- Verify: after the push, `gh run list --workflow build.yml --limit 1`. Paste the line.
- Done when: the run for `w5/agent` is green, with both jobs and both new Maven folders in the `build` job's log.

### WK1-last Integrate and hand over (0.25 d, last, this session)

- [ ] `w5/agent` already contains `w5/base`, `w5/contracts` and `w5/mobile`; merge the current `origin/main` into a local throwaway branch cut from it. On it: `cd mobile && npm run typecheck && npm test && npm run test:mock`, `./mvnw -B verify` in `agent/`, `agent-mock-mcp/` and `ledger/`, and `make down && make up` are green.
- [ ] The row's "Done when", on that branch, on the `cityconquest` AVD against the mock: start `npm run mock` and the app in Expo Go (`npx expo start --android`), grant the location permission, run `npm run walk`. Screenshots show: the label "connected"; the player's dot moving east across cell borders; the ring at 0% with "Stand in a hex to capture it" or a low percentage while moving; the ring filling to 100% over the 30 s at the last point; the cell under the player taking the `BLUE` colour.
- [ ] The agent skeleton: `docker compose --profile w5 up -d --build --wait`, then the `curl` of WK1-8.b returns `"caseCount":3`. If WK1-8.b was cut, the same with `./mvnw spring-boot:run` in both folders.
- [ ] Push each branch and open its PR, in this order: `w5/base`, `w5/contracts`, `w5/mobile`, `w5/agent`. Each PR lists what was verified and what is waiting for Alex. The `w5/agent` PR names the two files of Ionut's it touches (`docker-compose.yml`, `.github/workflows/build.yml`).
- [ ] Glossary complete: every ID of this prompt is under Done or Blocked, and Hand-offs lists `contracts/play-draft.md` and the `Play*` schemas, `contracts/mcp/tools.json`, `contracts/openapi/agent.yaml`, the mock (`npm run mock`, ports 8082 and 8085), the mock MCP (port 8090, profile `w5`), the agent (port 8091, profile `w5`), the `EXPO_PUBLIC_*` keys.
- [ ] Alex's checks, listed and not claimed: the workshop (WK1-1.c); telling Ionut about the two files; the app on the iPhone in Expo Go on the same Wi-Fi as the laptop, with the laptop's LAN address in `mobile/.env`; the Friday demo with the other lanes ("A hex flips on a phone") on `make up`, against the real gateway and query service if W2 and W4 have landed them; the real-phone walk, which is Week 2.
- Done when: every box is ticked or listed as Alex's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `WK1-n done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known on Day 1:
  - The workshop has not been held; the `/play` frames, the hex list and the tool schemas are W5 drafts of contracts W2 and W4 own.
  - No week of the plan gives W5 a join screen. Recommendation: add it to the W5 Week 2 row.
  - The design puts the access token in the WebSocket handshake; the draft `hello` carries `playerId`. Recommendation: keep it under `AUTH=dev`, change with Keycloak in Week 2.
  - `proposal.events.v1` and the proposal payloads have no draft. Recommendation: draft them at the workshop with W1 and W4 from the design §3.9. Not needed before Week 2.
- **Not finished on Day 5:** each ID, what is left, and its place in the cut line.
- **Checks for Alex:** what you could not run here.
- **For the Friday demo:** what the other lanes should know before integrating.

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 1

- On the Android emulator, a scripted GPS route into a hex fills the ring, against the mock or the real gateway.
- The app asks for foreground location, draws the 37 resolution-9 cells around the player coloured by owner, and sends a position every 2 s over one WebSocket.
- `agent/` answers `POST /v1/runs` through one MCP read tool and one `ChatClient` call, against `agent-mock-mcp/` with the design's 11 tools.
- `contracts/` holds the W5 drafts: the four `/play` schemas, `play-draft.md`, `mcp/tools.json`, `openapi/agent.yaml`, in the state the workshop left them.
- CI is green on the four PRs, with the `mobile` job and the two new Maven folders, or WK1-8.b and WK1-8.c are listed as moved to Week 2.
- No "Others need from you" item of the lane file is due this week.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `alex/GLOSSARY.md` matches the state of the branches.
