# Prompt: Ionut's Week 2 (W1 Ledger, CityConquest)

**Status: approved by Ionut on Day 1 (Sunday 29 November 2026). Implementation in progress.**

You are implementing Ionut's part of Week 2 in this repository, starting on Day 1 (Sunday 29 November 2026). Follow the checklist in section 3 in order. Tick a box only after its verify command has run and passed.

Goal from the plan: *Teams score points, leaderboards update live, and fair-play flags a cheating bot.* MVP feature-complete by the end of the block.

Done when, for this lane: *Approving a proposal creates sanctions and bumps `sanction_version`; Keycloak tokens work.*

Words used in this file:

- **Ionut** is the owner. His lane is **W1 Ledger**: the `game-ledger` service, plus docker compose, Keycloak and CI as secondary duty.
- **Day 1** is Sunday 29 November 2026. The plan's Week 2 (Monday 23 to Friday 27 November) has passed. Ionut's decision: the block is implemented now, and calendar dates no longer set the order or the end.
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `C:\Users\Ionut\Desktop\sem1_an4\cebp\C-CityConquest-design.pdf`. Read it with `pdftotext -raw <pdf> <scratch file>`; page rendering is not installed.
- IDs: `WK2-4` is a task, `WK2-4.a` a subtask, `WK2-4.a.1` an agent task.
- **Dev mode** is `AUTH=dev`, with bearer tokens `dev-<id>`. **OIDC mode** is `AUTH=oidc`, with JWTs from Keycloak.

## 0. Ground rules

- **Ionut takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Ionut, with your recommendation. Nothing uses the recommendation until Ionut answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask. The one known difference is recorded: `PlayerJoined` is not in the plan's Week 2 row and is built here because of Ionut's Day 0 decision (see "Plan coverage").
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **Task budgets are sizes, not dates.** Each task carries its size in days from the plan's five-day week. When a task turns out clearly larger than its size, stop and tell Ionut. Carrying on, cutting (plan section 6) or moving it to Week 3 is his decision.
- **Contract first.** `contracts/` is still "DRAFT, not frozen" (checked Day 1). The files this prompt writes there are drafts. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Ionut. Another lane's file under `contracts/` (`asyncapi/`, `mcp/`, `openapi/` other than `ledger.yaml`) is read-only.
- **Only `game-ledger` writes `gamedb`.** `gamedb` sits on the `ledger-net` network, which only the ledger joins.
- **Week 2 is Week 2.** These belong to later weeks and are not built now:
  - Week 3: fencing by `sanctionVersion` in the capture transaction; ignoring held players in captures; the revert saga and `CaptureReverted`; `ResyncHex`; `GET /internal/hexes/{h3}`; `HexMasked`, `HexWeightChanged`; `OutboxCrashIT`; H2, H3, H9, H11; JSON logs with `traceparent`.
  - Week 4: proposal types for mask, weight and rule; enforcement of each sanction level (status changes, refusing a suspended player); GDPR; Docker secrets; the ledger README.
  - Not in any W1 row: `POST /v1/matches/{id}/start` and `/stop`, and `ProposalExpired` (see Blocked in section 4).
- **Plain `make up` does not change.** Keycloak runs only with `--profile auth`. `.env.example` keeps `AUTH=dev`.
- No library beyond the design's stack without Ionut's approval. Approved in Week 1: Spring Boot 4.1 (Web MVC, JDBC, Validation, Actuator), Spring for Apache Kafka, PostgreSQL JDBC driver, Flyway, JUnit 5, AssertJ, Testcontainers (PostgreSQL, Redpanda). Approved for this block (Ionut, Day 1):
  - Spring Boot's OAuth2 resource-server starter, which brings in Spring Security. Look up its Boot 4.1 coordinates.
  - `spring-security-test`, in test scope.
  - The Keycloak image `quay.io/keycloak/keycloak` at the current stable tag, under compose profile `auth`.
  - Tests mint their JWTs with Nimbus JOSE, which the resource-server starter already brings in. They serve the JWKS from the JDK's `com.sun.net.httpserver.HttpServer`. No Keycloak container in tests and no `testcontainers-keycloak`. No JPA.
- Nothing is installed on this machine by an agent. If a tool is missing, stop and tell Ionut.
- No secrets in git. `.env` stays out of git. `.env.example` is committed with dev values only. The realm file reads its client secret and user passwords from environment placeholders.
- Branches, in one working tree, one branch checked out at a time:
  - `w1/keycloak` starts from `origin/main` and holds WK2-1.
  - `w1/week-2` starts from `w1/keycloak` after WK2-1's PR is open, and holds WK2-2 to WK2-last.
  - Each branch has one PR. Open a PR only after its verify commands pass. Merge order into `main`: `w1/keycloak`, then `w1/week-2`.
  - Ionut merges. This session never merges into `main` and never merges a PR. After opening the `w1/keycloak` PR it merges that branch locally into `w1/week-2` and carries on (Day 0 decision). `main` is the team's: a broken `main` blocks five people.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Write in `ionut/` only. Other members' folders are read-only.
- **Keep `ionut/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Ionut a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work. Week 2 rows use the day `W2 D1`.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.
- **The 24 existing integration tests stay green, unchanged, in dev mode** (`CaptureFlowIT` 6, `OutboxRelayIT` 4, `PlayersIT` 14). Adding Spring Security must not change what they assert. If one has to change, stop and ask.

## 1. Current state (checked on Day 1, Sunday 29 November 2026)

- `main` is at `fb45980` ("Merge pull request #20 ...") and in sync with `origin` (`github.com/AlexandruCL/CityConquest`). PRs #1 to #20 are merged, and all `w1/*` branches are merged into `main`. The last three `build` runs are green, the last on `main` (run 45885820786).
- **Week 1 left:** every ID is done except WK1-2.c, the contracts workshop (Ionut's own, still in Blocked). `ResyncHex` is still open; it is Week 3.
- **The ledger today** (`ledger/`, Spring Boot 4.1.2, Java 25):
  - `capture/CaptureService.java` and `CaptureCommand.java`: the capture transaction.
  - `kafka/CommandListener.java`: handles `CaptureCompleted`, and logs and skips any other `type`.
  - `kafka/KafkaConfig.java`: 12 platform threads, retry 1 s, 2 s, 4 s, then the DLT.
  - `outbox/OutboxWriter.java` adds `eventId` and `ledgerTs`.
  - `outbox/OutboxRelay.java:172` routes `HexOwner` to `hex.owners.v1` and everything else to `game.events.v1`.
  - `player/PlayerController.java` and `player/ApiExceptionHandler.java`: `POST /v1/players`, `GET /v1/players/me`, errors as problem+json, handles 3 to 20 characters and unique without case.
  - `auth/DevAuthInterceptor.java`: any `dev-<id>` is a player, on `/v1/**` only. Any mode other than `dev` refuses to start.
  - Migrations `V1__schema.sql` (twelve tables), `V2__seed_teams.sql`, `V3__player_handle_unique.sql`.
- **The schema already has the Week 2 tables:** `team_points` (primary key `season_id`, `team_id`, `minute`), `sanction` (`level` limited to the four levels), `capture_hold` (primary key `player_id`, `until`), `season`, `proposal` (`dedupe_key` unique, `version`), `player.sanction_version` (default 0). There is no `season` row. `proposal` has no creation time and `capture_hold` has no start time. WK2-2 adds them.
- **Tests:** 24 integration tests (`CaptureFlowIT` 6, `OutboxRelayIT` 4, `PlayersIT` 14). The shared setup is `support/LedgerIntegrationTest.java` and `support/Fixtures.java`.
- **Compose:** `game-ledger` gets `AUTH: ${AUTH}`. `arena-query` and `arena-mcp` (profile `w4`) already read `AUTH` and `OIDC_ISSUER`. No Keycloak service exists. Host ports in use on `127.0.0.1`: 5173, 5433, 6379, 8080 (Redpanda Console), 8081 to 8085, 8090, 8091, 19092.
- **What other lanes built against W1** (read from their glossaries and code on Day 1):
  - **W4** (`ionut/GLOSSARY.md` "From other lanes"):
    - `arena-mcp` calls `POST /v1/proposals` with the caller's token (`dev-mcp-proposer` in dev mode), `Idempotency-Key` (equal to `dedupeKey`) and `X-Agent-Run-Id`. Body: `type` `SANCTION` or `CASE_DISMISSAL`, `caseIds`, `rationale`, `dedupeKey`, and either `playerIds` with `level` or `pattern`. It expects `proposalId`, `status`, `dedupeKey` and `duplicateOf` back. It stays off until `LEDGER_PROPOSALS_ENABLED=true`.
    - The console posts `/ledger/v1/proposals/{id}/approve` and `/reject` with a moderator token. nginx forwards `/ledger/` to `game-ledger:8081/`.
    - `arena-query` sums `TeamPointsAwarded.points` per team. It dedupes `TeamPointsAwarded` and `PlayerSanctioned` on `type:aggregateId:aggregateVersion`, so each needs its own version.
    - It reads `proposal.events.v1` (`type`, `proposalId`, `aggregateVersion`, optional `occurredAt`, `outcome`; `rationale`, `level`, `caseIds` on `ProposalCreated`).
    - W4's dev tokens: `dev-moderator` is MODERATOR, `dev-admin` is ADMIN, `dev-mcp` has `mcp:read`, `dev-mcp-proposer` has `mcp:read` and `mcp:propose`.
    - In OIDC mode W4 reads roles from `realm_access.roles` and scopes from `scope`. It asked for client scopes `mcp:read` and `mcp:propose` in the realm.
  - **W3** (`fabi/GLOSSARY.md`, `engine/.../kafka/Json.java`): `zone-engine` already reads `PlayerJoined` from `game.events.v1`: the player from `playerId` (else `aggregateId`), the team from `teamId`. It reads `PlayerSanctioned` with `sanctionVersion` and drops that player's presence. W3 asked W1 to emit both.
  - **W2** (`abud/GLOSSARY.md`): the gateway calls `GET /v1/players/me` with `Bearer dev-<playerId>` to learn the team. It must keep working in dev mode.
  - **W5** (`alex/GLOSSARY.md`): the agent's real proposals wait on `POST /v1/proposals`. The app joins with `POST /v1/players`.
- **The project subagents** `.claude/agents/ionut-{infra,ledger,tests}.md` (local, gitignored) still carry Week 1 rules. They forbid "team points, proposals, sanctions, Keycloak", point to the Week 1 prompt and list only the Week 1 libraries. WK2-0 updates them.
- Tools: checked again in WK2-0. In Week 1 they were JDK 25.0.5, GNU make 4.4.1, Docker 29.9.2 with Compose v5.6.1, `gh`, `pdftotext`, `python` with PyYAML.

### Ionut's decisions (Day 1)

| Decision | Value |
|---|---|
| Dates | The block is implemented now, from Day 1 (Sunday 29 November 2026). Budgets are sizes, not dates |
| Branches | `w1/keycloak` (realm, compose service, contracts), then `w1/week-2` (ledger, OpenAPI). One PR each, in that order |
| Libraries | The OAuth2 resource-server starter and `spring-security-test`. Keycloak image under profile `auth`. Tests sign JWTs with an RSA key made in the test; no Keycloak in tests |
| Default auth | `AUTH=dev` stays the default. `AUTH=oidc` with `--profile auth` is opt-in. Dev mode maps W4's dev tokens to the same roles and scopes |
| Points | Each UTC minute, a team scores the sum of `weight` over the unmasked hexes it owns. V4 seeds season `S1`. A minute job, leader by advisory lock, sends `AwardTeamPoints` to `game.commands.v1` with `commandId` `pts-S1-<minute>` and key `points`. The listener dedups it and writes `team_points` and one `TeamPointsAwarded` per team |
| Approve | One transaction: a CAS from `PENDING` to `APPROVED`, then apply, then `APPLIED`. A sanction gives one `sanction` row and one `PlayerSanctioned` per player and bumps `sanction_version`. A dismissal only changes status. Reject is a CAS from `PENDING` to `REJECTED`. A second decision gives 409 |
| Sanctions | All four levels are accepted. `ends_at` is +24 h for `SUSPEND_24H`, +7 d for `SUSPEND_7D`, `null` for `WARN` and `SHADOW_FLAG`. `player.status` does not change. Enforcement is Week 3 and 4 work |
| Capture hold | Within bounds (1 to 10 minutes, at most one per player per hour) it is auto-approved: stored as `APPLIED`, `capture_hold` row, `CaptureHoldApplied`. Outside the bounds it is refused: 400 for minutes, 409 for a second hold within the hour, nothing stored. Captures ignore held players only from Week 3 |

Recorded earlier and still in force (Day 0): `player.id` is the token subject; `PlayerJoined` is emitted from `POST /v1/players` in Week 2; delivery is at least once and consumers dedupe; the session never merges into `main`.

### Smaller values this prompt fixes

They are not in the plan or the design. **Ionut confirms them by approving this prompt.** An agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Keycloak in compose | Service `keycloak`, profile `auth`, networks `internal` and `public`, memory limit 600 MB, host port `127.0.0.1:8180` to container `8080`. Run with `start-dev --import-realm`, health enabled, healthcheck on `/health/ready` (management port 9000). Admin from `KEYCLOAK_ADMIN_PASSWORD` |
| Keycloak hostname and issuer | `KC_HOSTNAME=http://localhost:8180`, so every token carries `iss` `http://localhost:8180/realms/cityconquest`, whether it was asked for from the host or from inside compose. Back-channel requests from containers use `http://keycloak:8080` (look up the Keycloak hostname v2 option that allows that) |
| Ledger OIDC settings | `OIDC_ISSUER` is compared with `iss`. `OIDC_JWK_SET_URI` is where the keys are fetched (in compose `http://keycloak:8080/realms/cityconquest/protocol/openid-connect/certs`). No audience check in Week 2 |
| `.env.example` additions | `KEYCLOAK_ADMIN_PASSWORD=dev`, `KEYCLOAK_DEV_PASSWORD=dev`, `CC_AGENT_CLIENT_SECRET=dev`, `OIDC_ISSUER=http://localhost:8180/realms/cityconquest`, `OIDC_JWK_SET_URI=http://keycloak:8080/realms/cityconquest/protocol/openid-connect/certs`. `AUTH=dev` unchanged. Existing `.env` files (every teammate's dates from Week 1) lack these keys, so compose gives each one the same dev value as a default, for example `${OIDC_ISSUER:-http://localhost:8180/realms/cityconquest}` |
| Realm `cityconquest` | Realm roles `PLAYER`, `MODERATOR`, `ADMIN`. Every new user gets `PLAYER` by default. Client scopes `mcp:read` and `mcp:propose`, each put into the `scope` claim |
| Realm clients | `cc-app`: public, standard flow with PKCE S256, redirect URIs `exp://*` and `cityconquest://*`. `cc-console`: public, PKCE S256, redirect `http://localhost:5173/*`. `cc-agent`: confidential, service account only, default scopes `mcp:read` and `mcp:propose`, secret `${CC_AGENT_CLIENT_SECRET}`. `cc-dev`: public, direct access grants only, for manual checks and scripts |
| Realm dev users | `player1` (`PLAYER`), `moderator1` (`PLAYER`, `MODERATOR`), `admin1` (`PLAYER`, `ADMIN`), each with password `${KEYCLOAK_DEV_PASSWORD}` |
| Identity in OIDC mode | Caller = the JWT `sub`. Roles come from `realm_access.roles` as `ROLE_<role>`. Scopes come from `scope` as `SCOPE_<scope>` |
| Identity in dev mode | `Bearer dev-<id>`, where `<id>` matches `[A-Za-z0-9._:-]{1,180}`; anything else gives 401. `dev-moderator` is caller `moderator` with `ROLE_MODERATOR`. `dev-admin` is `admin` with `ROLE_ADMIN`. `dev-mcp` is `mcp` with `SCOPE_mcp:read`. `dev-mcp-proposer` is `mcp-proposer` with `SCOPE_mcp:read` and `SCOPE_mcp:propose`. Any other `dev-<id>` is `<id>` with `ROLE_PLAYER` |
| Access rules | `/actuator/health/**`: open. `POST /v1/players`, `GET /v1/players/me`: `ROLE_PLAYER`. `POST /v1/proposals`: `SCOPE_mcp:propose`. `POST /v1/proposals/{id}/approve` and `/reject`: `ROLE_MODERATOR` or `ROLE_ADMIN`. Any other path: authenticated. No token or a bad token gives 401; the wrong role or scope gives 403. Both are problem+json. Stateless, CSRF off |
| Unknown `AUTH` | The application refuses to start with "AUTH must be dev or oidc" |
| Season seed | `S1`, `starts_at` `2026-11-01T00:00:00Z`, `ends_at` `2027-02-01T00:00:00Z`, `hexes` `[]` |
| Points job | Runs every minute at second 1 (UTC). It sends the minute that just ended, if a season covers that minute's start; otherwise nothing. Leader lock `pg_try_advisory_lock(hashtext('cc-ledger-points'))` on a connection it keeps open. It remembers the last minute it sent and never sends a minute twice; missed minutes are not filled in. Property `ledger.points.enabled` (default `true`; tests set `false`) switches off only the schedule: the `PointsJob` bean and its `tick(Instant)` still exist, so tests can call them. Compose passes `POINTS_ENABLED: ${POINTS_ENABLED:-true}` |
| Points rows | One `team_points` row and one `TeamPointsAwarded` for each of the three teams every minute, including 0 points |
| `TeamPointsAwarded` versioning | `aggregateId` = team, `aggregateVersion` = whole minutes since the Unix epoch, key = team |
| Player events | Key = `playerId`, `aggregateId` = `playerId`. `PlayerJoined` has `aggregateVersion` 0. `PlayerSanctioned` has `aggregateVersion` = the new `sanction_version`. `CaptureHoldApplied` has `aggregateVersion` = the hold's start in epoch seconds |
| Proposal IDs | `prop_` + a random UUID. Sanction IDs: `san_` + a random UUID |
| Proposal row | `target_ref`: for `SANCTION`, the sorted `playerIds` joined by `,`; for `CASE_DISMISSAL`, the `pattern`; for `CAPTURE_HOLD`, the `playerId`. `payload`: the type's own fields plus `agentRunId` from `X-Agent-Run-Id` when present. `evidence`: `{"caseIds": [...]}`. `version` is 1 at `PENDING`, +1 per transition. `decided_by`: the caller, or `ledger:auto` for a hold. New column `created_at` |
| Proposal validation (400) | `type` is one of `SANCTION`, `CASE_DISMISSAL`, `CAPTURE_HOLD`. `dedupeKey` matches `[A-Za-z0-9._:-]{1,200}`. When `Idempotency-Key` is present it must equal `dedupeKey`. `SANCTION`: 1 to 10 `playerIds`, each an existing player; `level` one of the four; at least 1 `caseIds`; `rationale` not blank, at most 2,000 characters. `CASE_DISMISSAL`: 1 to 50 `caseIds`; `pattern` not blank, at most 200; `rationale` as above. `CAPTURE_HOLD`: `playerId` an existing player; `minutes` 1 to 10; `caseId` not blank; `rationale` optional, stored as empty text |
| Duplicate proposal | A `dedupeKey` that exists already gives 200 with that proposal's `proposalId`, current `status`, `dedupeKey` and `duplicateOf` = its `proposalId`. Nothing new is stored or emitted. A new one gives 201 with `duplicateOf` `null` |
| One hold per hour | A second `CAPTURE_HOLD` for a player whose last hold started less than 60 minutes ago gives 409. The player row is locked `FOR UPDATE` first, so two concurrent holds cannot both pass. New column `capture_hold.starts_at` |
| Decision responses | Approve and reject give 200 with `proposalId`, `status`, `version`. An unknown ID gives 404. A proposal not `PENDING` gives 409 naming its status |
| `ProposalApplied.outcome` | `SANCTION`: `{"sanctionedPlayers": [...]}`. `CASE_DISMISSAL`: `{"dismissedCases": [...]}`. `CAPTURE_HOLD`: `{"holdUntil": "<until>"}` |
| Relay routing | Type `HexOwner` goes to `hex.owners.v1`. A type that starts with `Proposal` goes to `proposal.events.v1`. Every other type goes to `game.events.v1` |
| Fixture file names | `points__award-team-points.json` in `game.commands.v1`; in `game.events.v1`: `pl_0417__player-joined.json`, `pl_0417__player-sanctioned.json`, `BLUE__team-points-awarded.json`, `pl_1102__capture-hold-applied.json`; in `proposal.events.v1`: `<proposalId>__proposal-created.json`, `__proposal-approved.json`, `__proposal-applied.json` |
| Subagent files | WK2-0 updates `.claude/agents/ionut-*.md` for Week 2: documents point to this prompt, the Week 2 scope rule replaces the Week 1 one, the approved libraries above are added. Scope and other rules stay the same |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 2 (contracts, fixtures, shared environment); section 3, Week 2 goal and the W1 row; sections 4, 5, 6 | All |
| `plan/W1-ledger.md` | Whole file | All |
| `ionut/GLOSSARY.md` | Whole file, including "From other lanes" | All |
| `ionut/week_1/week_1_prompt.md` | Section 3, the seam | WK2-1.b, WK2-5, WK2-6 |
| `abud/GLOSSARY.md`, `fabi/GLOSSARY.md`, `alex/GLOSSARY.md` | Hand-offs and the rows that name W1 or Ionut | WK2-0, WK2-last |
| `contracts/` | Whole folder | All |
| `mcp/src/main/java/cityconquest/mcp/ProposalService.java`, `ArenaClients.java`, `McpSecurity.java` | What `arena-mcp` sends to the ledger and its dev tokens | WK2-3, WK2-6 |
| `query/src/main/java/cityconquest/query/QuerySecurity.java`, `ArenaEvent.java` | W4's dev tokens and OIDC claims; what `arena-query` reads from W1's events | WK2-3, WK2-5, WK2-6 |
| `engine/src/main/java/cityconquest/engine/kafka/Json.java` | How the engine parses `PlayerJoined` and `PlayerSanctioned` | WK2-4, WK2-6 |
| `web/src/Panels.tsx`, `web/nginx.conf` | The console's approve and reject calls | WK2-6, WK2-last |
| The code under `ledger/` | Whole | All ledger tasks |
| The design | §3.4 (paths to the writer, saga, capture hold), §3.5 (event catalog), §3.7 (`gamedb` tables), §3.8 (ledger API), §3.9 (propose tools, the sequence, approvers), §3.13 (Keycloak row), §3.14 (security) | All |
| Spring Boot 4.1, Spring Security, Spring for Apache Kafka, Flyway reference documentation | Resource server, JWT decoder, scheduling, starter coordinates | WK2-2 to WK2-6 |
| Keycloak documentation | Container options, hostname v2, health, realm import and its placeholders | WK2-1 |

## 3. Checklist

### Plan coverage

| Plan line | Days | Subtasks |
|---|---|---|
| Section 3, W1 Week 2: "Keycloak realm (PLAYER, MODERATOR, ADMIN)"; section 4 "Keycloak realm, W1, Week 2"; design §3.13 Keycloak row | 0.50 | WK2-1.a |
| Section 2 item 1 (contract drafts); W4's requests in "From other lanes"; the proposal payloads still open from Week 1 | 0.50 | WK2-1.b |
| Section 3, W1 Week 2: "token validation on all endpoints" | 0.75 | WK2-2.a, WK2-3.a |
| Day 0 decision: `PlayerJoined` from `POST /v1/players` in Week 2 (not in the plan's Week 2 row; W3 and W2 depend on it) | 0.25 | WK2-4.a |
| Section 3, W1 Week 2: "Team points minute job (`AwardTeamPoints`); `TeamPointsAwarded` events" | 0.75 | WK2-5.a |
| Section 3, W1 Week 2: "`sanctionVersion` on players; `POST /v1/proposals`, approve/reject with CAS (PENDING to APPROVED); sanction insert + `PlayerSanctioned` event; `capture_hold` auto-approve within bounds" | 1.25 | WK2-6.a |
| Section 4: "OpenAPI / AsyncAPI docs, each owner for their service" | 0.25 | WK2-7.a |
| Section 3, W1 Week 2 "Done when": "Approving a proposal creates sanctions and bumps `sanction_version`; Keycloak tokens work." | in WK2-last | WK2-last |
| Section 5: runs under `make up` with a healthcheck; tests pass in CI; consumers idempotent; failing messages to a DLT | spread | WK2-5.a, WK2-last |

Total: 4.25 days of tasks.

Not in this block: see "Week 2 is Week 2" in section 0.

Order:

- WK2-0, then WK2-1 on `w1/keycloak`, with its PR opened as soon as WK2-1 passes. All five lanes need the realm and the drafts.
- Then on `w1/week-2`: WK2-2, WK2-3, WK2-4, WK2-6, WK2-5, WK2-7, WK2-last. Proposals come before points because W5's agent and W4's console wait on them.
- No agent tasks run in parallel in this block: there is one working tree and one `ledger/target`. Each agent task starts after the one before it has passed its verify command.

### Seam: Week 2 messages (input of WK2-1.b.1, WK2-4 to WK2-7 and the tests)

Every event below also carries `eventId` (a UUID) and `ledgerTs` (UTC), added by `OutboxWriter` as in Week 1. Timestamps are UTC strings ending in `Z`.

`AwardTeamPoints` on `game.commands.v1`, key = `points`:

```json
{ "type": "AwardTeamPoints", "commandId": "pts-S1-2026-12-09T18:04:00Z",
  "seasonId": "S1", "minute": "2026-12-09T18:04:00Z" }
```

`TeamPointsAwarded` on `game.events.v1`, key = team. One per team per minute. `points` is that minute's amount:

```json
{ "type": "TeamPointsAwarded", "eventId": "<uuid>",
  "aggregateId": "BLUE", "aggregateVersion": 29947324,
  "teamId": "BLUE", "seasonId": "S1", "minute": "2026-12-09T18:04:00Z",
  "points": 1, "ledgerTs": "2026-12-09T18:05:01.120Z" }
```

`PlayerJoined` on `game.events.v1`, key = `playerId`:

```json
{ "type": "PlayerJoined", "eventId": "<uuid>",
  "aggregateId": "pl_0417", "aggregateVersion": 0,
  "playerId": "pl_0417", "handle": "ana", "teamId": "BLUE",
  "sanctionVersion": 0, "joinedAt": "2026-12-09T17:00:00.000Z",
  "ledgerTs": "2026-12-09T17:00:00.010Z" }
```

`PlayerSanctioned` on `game.events.v1`, key = `playerId`:

```json
{ "type": "PlayerSanctioned", "eventId": "<uuid>",
  "aggregateId": "pl_0417", "aggregateVersion": 1,
  "playerId": "pl_0417", "sanctionVersion": 1, "level": "SUSPEND_24H",
  "sanctionId": "san_<uuid>", "proposalId": "prop_<uuid>",
  "startsAt": "2026-12-10T09:00:00.000Z", "endsAt": "2026-12-11T09:00:00.000Z",
  "ledgerTs": "2026-12-10T09:00:00.010Z" }
```

`CaptureHoldApplied` on `game.events.v1`, key = `playerId`:

```json
{ "type": "CaptureHoldApplied", "eventId": "<uuid>",
  "aggregateId": "pl_1102", "aggregateVersion": 1796839800,
  "playerId": "pl_1102", "proposalId": "prop_<uuid>", "minutes": 10,
  "startsAt": "2026-12-09T18:10:00.000Z", "until": "2026-12-09T18:20:00.000Z",
  "ledgerTs": "2026-12-09T18:10:00.010Z" }
```

Proposal events on `proposal.events.v1`, key = `proposalId`. All of them carry `type`, `eventId`, `aggregateId` = `proposalId`, `aggregateVersion` = the proposal's `version` after the change, `proposalId`, `proposalType`, `status`, `occurredAt`, `ledgerTs`:

```json
{ "type": "ProposalCreated", "eventId": "<uuid>",
  "aggregateId": "prop_<uuid>", "aggregateVersion": 1, "proposalId": "prop_<uuid>",
  "proposalType": "SANCTION", "status": "PENDING", "dedupeKey": "<dedupeKey>",
  "playerIds": ["pl_0417"], "level": "SUSPEND_24H", "caseIds": ["case_0193c8a1"],
  "rationale": "Teleports with mock location", "agentRunId": "run_<id>",
  "occurredAt": "2026-12-10T04:01:00.000Z", "ledgerTs": "2026-12-10T04:01:00.010Z" }
{ "type": "ProposalApproved", "aggregateVersion": 2, "status": "APPROVED", "decidedBy": "moderator", "...": "common fields" }
{ "type": "ProposalApplied",  "aggregateVersion": 3, "status": "APPLIED", "outcome": {"sanctionedPlayers": ["pl_0417"]}, "...": "common fields" }
{ "type": "ProposalRejected", "aggregateVersion": 2, "status": "REJECTED", "decidedBy": "moderator", "...": "common fields" }
```

`ProposalCreated` carries the fields of its type: `playerIds` and `level` (`SANCTION`), `pattern` (`CASE_DISMISSAL`), `playerId`, `minutes` and `caseIds` (`CAPTURE_HOLD`), and `agentRunId` only when the header was sent. A capture hold emits `ProposalCreated` (version 1), `ProposalApproved` (2, `decidedBy` `ledger:auto`) and `ProposalApplied` (3) in one transaction.

`POST /v1/proposals` (W4's draft, adopted as is):

```http
POST /v1/proposals
Authorization: Bearer dev-mcp-proposer
Idempotency-Key: <dedupeKey>
X-Agent-Run-Id: run_<id>

{ "type": "SANCTION", "playerIds": ["pl_0417"], "level": "SUSPEND_24H",
  "caseIds": ["case_0193c8a1"], "rationale": "Teleports with mock location",
  "dedupeKey": "<dedupeKey>" }

201 { "proposalId": "prop_<uuid>", "status": "PENDING", "dedupeKey": "<dedupeKey>", "duplicateOf": null }
```

`CASE_DISMISSAL` sends `caseIds`, `pattern`, `rationale`, `dedupeKey`. `CAPTURE_HOLD` sends `playerId`, `minutes`, `caseId`, `dedupeKey`, and optionally `rationale`. Its 201 answer has `status` `APPLIED`.

Seam for WK2-3 onwards: WK2-2.a.1 adds these keys to `ledger/src/main/resources/application.yml`, and no later agent edits that file:

- `ledger.auth.issuer: ${OIDC_ISSUER:}`
- `ledger.auth.jwk-set-uri: ${OIDC_JWK_SET_URI:}`
- `ledger.points.enabled: ${POINTS_ENABLED:true}`

WK2-3.a.1 adds the two security dependencies to `ledger/pom.xml` together with the filter chain, because Spring Security on the classpath without the chain locks every endpoint. No other agent edits `ledger/pom.xml`.

### 3.1 Subagents

Ionut asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Ionut, re-runs the checks, writes the glossary and does WK2-0 and WK2-last. It does not implement the agent tasks itself.

Subagents for this block, in `.claude/agents/`:

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `ionut-infra` | Compose, Keycloak realm, contract files and fixtures, OpenAPI | Sonnet 5.5 | reused, updated in WK2-0 |
| `ionut-ledger` | Spring Boot code of `game-ledger` | Sonnet 5.5 | reused, updated in WK2-0 |
| `ionut-tests` | JUnit 5 and Testcontainers tests of `game-ledger` | Sonnet 5.5 | reused, updated in WK2-0 |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK2-1.a.1 | `ionut-infra` | Keycloak realm and compose service | `infra/keycloak/**`, the `keycloak` service block in `docker-compose.yml`, `.env.example` | first, after WK2-0 |
| WK2-1.b.1 | `ionut-infra` | Week 2 contract drafts and fixtures | `contracts/keycloak-roles.md`, `contracts/topics.md`, `contracts/README.md`, the six new files in `contracts/schemas/`, the new fixture files named in section 1 | after WK2-1.a.1 |
| WK2-2.a.1 | `ionut-ledger` | V4 migration and settings | `ledger/src/main/resources/db/migration/V4__week2.sql`, `ledger/src/main/resources/application.yml` | after the `w1/keycloak` PR is open |
| WK2-3.a.1 | `ionut-ledger` | Security for dev and OIDC modes | `ledger/pom.xml`, `ledger/src/main/java/cityconquest/ledger/auth/**`, `ledger/src/main/java/cityconquest/ledger/player/PlayerController.java`, `ledger/src/main/java/cityconquest/ledger/player/ApiExceptionHandler.java`, the `game-ledger` service block in `docker-compose.yml` | after WK2-2.a.1 |
| WK2-3.a.2 | `ionut-tests` | Security tests | `ledger/src/test/java/cityconquest/ledger/auth/**`, `ledger/src/test/java/cityconquest/ledger/support/**` | after WK2-3.a.1 |
| WK2-4.a.1 | `ionut-ledger` | `PlayerJoined` | `ledger/src/main/java/cityconquest/ledger/player/**` | after WK2-3.a.2 |
| WK2-4.a.2 | `ionut-tests` | `PlayerJoined` test | `ledger/src/test/java/cityconquest/ledger/player/PlayersIT.java` (add one case, change none) | after WK2-4.a.1 |
| WK2-6.a.1 | `ionut-ledger` | Proposals, sanctions, capture hold, relay routing | `ledger/src/main/java/cityconquest/ledger/proposal/**`, `ledger/src/main/java/cityconquest/ledger/outbox/OutboxRelay.java` (routing line only) | after WK2-4.a.2 |
| WK2-6.a.2 | `ionut-tests` | Proposal tests and relay routing test | `ledger/src/test/java/cityconquest/ledger/proposal/**`, `ledger/src/test/java/cityconquest/ledger/outbox/OutboxRelayIT.java` (add one case, change none) | after WK2-6.a.1 |
| WK2-5.a.1 | `ionut-ledger` | Points job and `AwardTeamPoints` | `ledger/src/main/java/cityconquest/ledger/points/**`, `ledger/src/main/java/cityconquest/ledger/kafka/CommandListener.java` | after WK2-6.a.2 |
| WK2-5.a.2 | `ionut-tests` | Points tests | `ledger/src/test/java/cityconquest/ledger/points/**` | after WK2-5.a.1 |
| WK2-7.a.1 | `ionut-infra` | OpenAPI for the Week 2 endpoints | `contracts/openapi/ledger.yaml` | after WK2-5.a.2 |

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus the seam above and the "Smaller values" rows the task names.
- If the Agent tool does not list one of these subagents, stop and ask Ionut to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Ionut. A new subagent is his decision.
- One agent task runs at a time. If a task turns out to need a file outside its list, the agent stops and reports.
- Re-run each verify command yourself before you tick the box. For a rule that matters, check that the test fails when the rule is broken, then restore the code. Agent reports are evidence, not proof.
- When an agent lists a Blocked question, ask Ionut, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.

### WK2-0 Preflight (first, this session)

- [ ] `git status`, `git branch --show-current`, `git pull`. List local changes. The expected ones are `ionut/week_2/week_2_prompt.md` and the Week 2 Decisions rows in `ionut/GLOSSARY.md`. Create `w1/keycloak` from `origin/main`, and commit those two files as its first commit, as Week 1 did on `w1/base`. Do not touch any other local change.
- [ ] Toolchain: `java -version` reports 25, `make --version` runs, `docker info` answers, `docker compose version` runs, `gh auth status` is logged in. If one fails, stop and tell Ionut.
- [ ] Baseline on `origin/main`: `cd ledger && ./mvnw -B verify` gives `Tests run: 24, Failures: 0, Errors: 0` (6 + 4 + 14). `make up` gives every service healthy. Record both.
- [ ] Re-check section 1: new commits on `main`, other members' glossaries (Hand-offs, rows naming W1), whether `contracts/` was frozen. If a frozen contract differs from the seam, stop and ask Ionut.
- [ ] Update `.claude/agents/ionut-infra.md`, `ionut-ledger.md`, `ionut-tests.md` as in the "Subagent files" row. Show Ionut the diff of the three files.
- [ ] Add Ionut's Day 1 decisions to `ionut/GLOSSARY.md` Decisions, if they are not there yet.
- Done when: the baseline is recorded, the three subagent files point to this prompt, and anything that differs from section 1 is listed.

### WK2-1 Keycloak realm and contract drafts (1.00 d, branch `w1/keycloak`)

#### WK2-1.a Keycloak starts with the realm and issues tokens

**WK2-1.a.1** Keycloak realm and compose service. Subagent: `ionut-infra`. Files: `infra/keycloak/**`, the `keycloak` service block in `docker-compose.yml`, `.env.example`.

- [ ] `infra/keycloak/cityconquest-realm.json`: realm `cityconquest` with the roles, default role, client scopes, clients and dev users of the "Realm" rows in section 1. Secrets and passwords are environment placeholders (`${CC_AGENT_CLIENT_SECRET}`, `${KEYCLOAK_DEV_PASSWORD}`). Confirm in the Keycloak documentation that realm import resolves these placeholders. If it does not, stop and report.
- [ ] Access tokens carry `realm_access.roles`. A `cc-agent` token carries `mcp:read mcp:propose` in `scope`.
- [ ] `docker-compose.yml`: service `keycloak` as in the "Keycloak in compose" and "Keycloak hostname and issuer" rows. Image pinned to the current stable tag; look it up and record it in your report. The realm file is mounted read-only into the import folder. Check which HTTP client the image has before writing the healthcheck (the ledger uses bash `/dev/tcp`).
- [ ] `.env.example` gains the five keys of the ".env.example additions" row. `AUTH=dev` stays.
- [ ] The `keycloak` service's `environment` passes `KEYCLOAK_ADMIN_PASSWORD`, `KEYCLOAK_DEV_PASSWORD` and `CC_AGENT_CLIENT_SECRET` into the container (import placeholders resolve from the container's environment), each with its dev default, so a Week 1 `.env` still works.
- [ ] Plain `docker compose config` lists no `keycloak` service; `docker compose --profile auth config` does.
- Verify:
  ```sh
  cp -n .env.example .env; docker compose config -q && docker compose --profile auth up -d --wait keycloak && \
  curl -s -d grant_type=password -d client_id=cc-dev -d username=moderator1 -d password=dev \
    http://localhost:8180/realms/cityconquest/protocol/openid-connect/token \
  | python -c "import sys,json,base64; t=json.load(sys.stdin)['access_token'].split('.')[1]; p=json.loads(base64.urlsafe_b64decode(t+'='*(-len(t)%4))); print(p['iss'], sorted(p['realm_access']['roles']))"
  ```
  Then the same check for `cc-agent` with `grant_type=client_credentials`, printing `scope`. Paste both lines.
- Done when: `keycloak` is healthy under `--profile auth`; `iss` is `http://localhost:8180/realms/cityconquest`; `moderator1` has `MODERATOR` and `PLAYER`; the `cc-agent` scope holds `mcp:read` and `mcp:propose`; plain `make up` is unchanged.

#### WK2-1.b The Week 2 messages are on paper

**WK2-1.b.1** Week 2 contract drafts and fixtures. Subagent: `ionut-infra`. Files: `contracts/keycloak-roles.md`, `contracts/topics.md`, `contracts/README.md`, `contracts/schemas/{AwardTeamPoints,TeamPointsAwarded,PlayerJoined,PlayerSanctioned,CaptureHoldApplied,ProposalEvent}.schema.json`, the new fixture files of the "Fixture file names" row.

- [ ] Six schemas, JSON Schema draft 2020-12, written from the seam, in the style of the Week 1 schemas: H3 and ID patterns where they apply, `date-time` strings ending in `Z`, versions as integers ≥ 0, team fields as the enum `RED`, `BLUE`, `GREEN`, `level` as the four levels, no `additionalProperties: false`. `ProposalEvent` covers the four proposal types: `type` is an enum, the common fields are required, the per-type fields are optional.
- [ ] Fixtures, each with exactly the fields its schema requires and allows from the seam:
  - `points__award-team-points.json`: minute `2026-12-09T18:04:00Z`. Replayed after the two capture fixtures, it gives BLUE 1, RED 0, GREEN 0.
  - `BLUE__team-points-awarded.json`: 1 point for that minute.
  - `pl_0417__player-joined.json` and `pl_0417__player-sanctioned.json`.
  - `pl_1102__capture-hold-applied.json`.
  - One proposal (`SANCTION` of `pl_0417`, `SUSPEND_24H`) as `ProposalCreated`, `ProposalApproved` and `ProposalApplied`.
  - Check every fixture against its schema with a short Python script (no validator library is installed), and say so in your report.
- [ ] `contracts/topics.md`: add the new messages to their topics. Write down the keys: `points` for `AwardTeamPoints`, team for `TeamPointsAwarded`, `playerId` for player events, `proposalId` for proposal events.
- [ ] `contracts/keycloak-roles.md`: the realm, roles, client scopes, clients, dev users, the two `AUTH` modes, the issuer and JWKS addresses, and the dev token table of the "Identity in dev mode" row.
- [ ] `contracts/README.md`: the layout lines for the new files. Under "Open for the workshop", the proposal payloads and `PlayerJoined`/`PlayerSanctioned` now have W1 drafts. Status stays "DRAFT, not frozen".
- Verify: `python -c "import json,glob; [json.load(open(f)) for f in glob.glob('contracts/schemas/*.json')+glob.glob('contracts/fixtures/**/*.json', recursive=True)]; print(len(glob.glob('contracts/schemas/*.json')), 'schemas,', len(glob.glob('contracts/fixtures/**/*.json', recursive=True)), 'fixtures parse')"`. Paste the line and the output of your fixture-against-schema check.
- Done when: the six new schemas and the new fixtures parse, and each fixture matches its schema.

- [ ] This session: push `w1/keycloak`, open its PR, and tell Ionut that the realm and drafts are ready for the other lanes. Create `w1/week-2` from it.

### WK2-2 Schema and settings for Week 2 (0.25 d, branch `w1/week-2`)

#### WK2-2.a `gamedb` has the season and the columns proposals need

**WK2-2.a.1** V4 migration and settings. Subagent: `ionut-ledger`. Files: `ledger/src/main/resources/db/migration/V4__week2.sql`, `ledger/src/main/resources/application.yml`.

- [ ] `V4__week2.sql`:
  - Inserts season `S1` as in the "Season seed" row.
  - Adds `proposal.created_at timestamptz NOT NULL DEFAULT now()` and `capture_hold.starts_at timestamptz NOT NULL`.
  - Adds a check on `proposal.status` (`PENDING`, `APPROVED`, `REJECTED`, `APPLIED`, `EXPIRED`) and one on `proposal.type` (`SANCTION`, `CASE_DISMISSAL`, `CAPTURE_HOLD`).
  - Adds an index on `capture_hold (player_id, starts_at)` and the foreign keys `sanction.player_id` and `capture_hold.player_id` to `player`.
- [ ] `application.yml`: the keys of the seam.
- Verify: `cd ledger && ./mvnw -B verify` (all 24 ITs pass), then `make up && docker compose exec -T gamedb psql -U ledger -d gamedb -c 'select id, starts_at, ends_at from season' -c '\d capture_hold'`.
- Done when: V4 applies on start-up, `season` has `S1`, and the 24 ITs pass.

### WK2-3 Token validation on all endpoints (0.75 d, branch `w1/week-2`)

#### WK2-3.a Every endpoint knows the caller and their roles, in both modes

**WK2-3.a.1** Security for dev and OIDC modes. Subagent: `ionut-ledger`. Files: `ledger/pom.xml`, `ledger/src/main/java/cityconquest/ledger/auth/**`, `player/PlayerController.java`, `player/ApiExceptionHandler.java`, the `game-ledger` service block in `docker-compose.yml`.

- [ ] `pom.xml`: the OAuth2 resource-server starter, and `spring-security-test` in test scope, at the versions the Boot parent manages. Look up the Boot 4.1 coordinates and record them.
- [ ] One Spring Security filter chain serves both modes, with the access rules of section 1. `DevAuthInterceptor` is removed. Controllers take the caller from the authentication's name.
- [ ] Dev mode: a bearer token resolver plus an authentication provider that turn `dev-<id>` into an authentication with the authorities of the "Identity in dev mode" row. No JWT decoding in dev mode.
- [ ] OIDC mode: JWT resource server. The keys come from `ledger.auth.jwk-set-uri`. The issuer is checked against `ledger.auth.issuer`, along with the default timestamp checks. Authorities come from `realm_access.roles` and `scope`, as in the "Identity in OIDC mode" row. The caller is `sub`.
- [ ] 401 and 403 are `application/problem+json`, with the same shape as the Week 1 errors. 401 keeps a `WWW-Authenticate: Bearer` header.
- [ ] Any other `ledger.auth.mode` refuses to start with "AUTH must be dev or oidc". OIDC mode with an empty issuer or JWKS URI also refuses to start, naming the missing key.
- [ ] Compose `game-ledger` gains `OIDC_ISSUER`, `OIDC_JWK_SET_URI` (each with the dev default of the ".env.example additions" row) and `POINTS_ENABLED: ${POINTS_ENABLED:-true}`. No `depends_on` on `keycloak`.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary: all 24 existing ITs pass unchanged in dev mode.
- Done when: the build passes and `grep -rn DevAuthInterceptor ledger/src` returns nothing.

**WK2-3.a.2** Security tests. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/auth/**`, `ledger/src/test/java/cityconquest/ledger/support/**`.

- [ ] `support/`: the shared setup sets `ledger.points.enabled=false`. A helper `TestTokens` makes an RSA key, serves its JWKS from a JDK `HttpServer` on a random port, and signs JWTs with chosen `iss`, `sub`, `exp`, `realm_access.roles` and `scope`.
- [ ] `OidcSecurityIT`, the ledger in OIDC mode against `TestTokens`, cases by name:
  - `playerTokenJoinsAndReadsMe`: the caller is the `sub`.
  - `missingTokenReturns401`.
  - `expiredTokenReturns401`.
  - `wrongIssuerReturns401`.
  - `tokenSignedByAnotherKeyReturns401`.
  - `devTokenReturns401InOidcMode`.
  - `playerTokenCannotApprove403`.
  - `moderatorTokenReachesApprove`: anything except 401 or 403 (the endpoint lands in WK2-6, so 404 is fine here).
  - `proposeNeedsProposeScope403`.
  - `errorsAreProblemJson`.
  - `healthNeedsNoToken`.
- [ ] `DevSecurityIT`, dev mode, cases by name:
  - `moderatorDevTokenHasModeratorRole`.
  - `mcpProposerDevTokenHasProposeScope`.
  - `reservedDevTokensAreNotPlayers`: `dev-moderator` on `GET /v1/players/me` gives 403.
  - `invalidDevIdReturns401`: for example `dev-a b` or 181 characters.
  - `unknownAuthModeRefusesToStart`.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary: 24 + 16 ITs pass.
- Done when: the new tests pass. This session checks that `wrongIssuerReturns401` fails when the issuer check is removed, then restores the code.

### WK2-4 `PlayerJoined` (0.25 d, branch `w1/week-2`)

#### WK2-4.a Joining a team is an event the engine can read

**WK2-4.a.1** `PlayerJoined`. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/player/**`.

- [ ] `POST /v1/players` writes `PlayerJoined` through `OutboxWriter` in the same transaction as the insert, as in the seam (key and `aggregateId` = player, `aggregateVersion` 0). A join refused with 400 or 409 writes nothing.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK2-4.a.2** `PlayerJoined` test. Subagent: `ionut-tests`. Files: `PlayersIT.java` (add one case, change none).

- [ ] `joinWritesOnePlayerJoinedAndARefusedJoinWritesNone`: one outbox row of type `PlayerJoined` with the seam's fields and key = player; a second join (409) adds none.
- Verify: `cd ledger && ./mvnw -B -Dit.test=PlayersIT verify`. Paste the summary (15 tests).
- Done when: 15 tests pass.

### WK2-6 Proposals, sanctions and capture hold (1.25 d, branch `w1/week-2`)

#### WK2-6.a A proposal is filed, decided once, and applied

**WK2-6.a.1** Proposals, sanctions, capture hold, relay routing. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/proposal/**`, `ledger/src/main/java/cityconquest/ledger/outbox/OutboxRelay.java` (routing line only).

- [ ] `POST /v1/proposals` with the validation, duplicate rule, row values and responses of section 1. A new proposal gives one `proposal` row and one `ProposalCreated`, in one transaction. A concurrent insert of the same `dedupeKey` ends as a duplicate answer, not a 500.
- [ ] `CAPTURE_HOLD` within bounds, in one transaction:
  1. Lock the player row `FOR UPDATE`.
  2. Check that no hold started in the last 60 minutes.
  3. Insert the proposal as `APPLIED` (version 3, `decided_by` `ledger:auto`).
  4. Insert `capture_hold` (`starts_at` now, `until` now + minutes).
  5. Write `ProposalCreated`, `ProposalApproved`, `ProposalApplied` and `CaptureHoldApplied`.

  The answer is 201 with `status` `APPLIED`. Outside the bounds: 400 or 409, as in section 1, with nothing stored.
- [ ] `POST /v1/proposals/{id}/approve`, in one transaction:
  1. `UPDATE proposal SET status = 'APPROVED', decided_by = ?, version = version + 1 WHERE id = ? AND status = 'PENDING'`. Zero rows: 404 if the ID does not exist, else 409 with its status.
  2. `SANCTION`: for each player in sorted order, `UPDATE player SET sanction_version = sanction_version + 1 ... RETURNING sanction_version`. Then insert `sanction` (`san_<uuid>`, level, `starts_at` now, `ends_at` by level, `proposal_id`) and write `PlayerSanctioned`.
  3. Set `status` `APPLIED`, `version` + 1.
  4. Write `ProposalApproved` and `ProposalApplied` with the outcome of section 1.
- [ ] `POST /v1/proposals/{id}/reject`: a CAS from `PENDING` to `REJECTED`, `version` + 1, `decided_by`, `ProposalRejected`. Same 404 and 409 rules.
- [ ] `OutboxRelay`: the routing of the "Relay routing" row. Nothing else in the relay changes.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK2-6.a.2** Proposal tests and relay routing test. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/proposal/**`, `OutboxRelayIT.java` (add one case, change none).

- [ ] `ProposalsIT`, dev mode, cases by name:
  - `sanctionProposalIsCreatedPending`: 201, one row, one `ProposalCreated` with the seam's fields, `agentRunId` from the header.
  - `sameDedupeKeyReturnsTheExistingProposal`: 200, `duplicateOf` set, no new row or event.
  - `idempotencyKeyMustEqualDedupeKey`: 400.
  - `invalidProposalsReturn400`: one sub-case per validation rule of section 1.
  - `approveAppliesSanctionAndBumpsSanctionVersion`: status `APPLIED`, version 3, one `sanction` row with `ends_at` = `starts_at` + 24 h, `sanction_version` 1, one `PlayerSanctioned` with `aggregateVersion` 1, `ProposalApproved` and `ProposalApplied`.
  - `approveSanctionOfTwoPlayersGivesTwoSanctionsAndTwoEvents`.
  - `secondApproveReturns409AndChangesNothing`.
  - `concurrentApproveAndRejectDecideOnce`: two threads; exactly one gets 200.
  - `rejectSetsRejectedAndAppliesNothing`.
  - `unknownProposalReturns404`.
  - `dismissalApprovalOnlyChangesStatus`: no `sanction` row, outcome `dismissedCases`.
  - `captureHoldWithinBoundsIsApplied`: 201 `APPLIED`, `capture_hold` row, four events.
  - `captureHoldOverTenMinutesReturns400`.
  - `secondCaptureHoldWithinAnHourReturns409`.
  - `concurrentCaptureHoldsForOnePlayerApplyOnce`.
  - `playerCannotApproveAndProposerCannotApprove`: both 403.
  - `moderatorAndAdminCanDecide`.
- [ ] `OutboxRelayIT.routesProposalEventsToProposalTopicKeyedById`: a `ProposalCreated` row lands on `proposal.events.v1` with key = `proposalId`, and not on `game.events.v1`.
- Verify: `cd ledger && ./mvnw -B -Dit.test='ProposalsIT,OutboxRelayIT' verify`. Paste the summary (17 + 5).
- Done when: the tests pass. This session checks that `approveAppliesSanctionAndBumpsSanctionVersion` fails when the `sanction_version` bump is removed, and that `secondApproveReturns409AndChangesNothing` fails when `AND status = 'PENDING'` is removed. It restores the code after each.

### WK2-5 Team points (0.75 d, branch `w1/week-2`)

#### WK2-5.a Each minute, each team scores its held hexes once

**WK2-5.a.1** Points job and `AwardTeamPoints`. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/points/**`, `ledger/src/main/java/cityconquest/ledger/kafka/CommandListener.java`.

- [ ] `PointsJob` as in the "Points job" row. Its logic is in a method `tick(Instant now)`, which the scheduler calls with the current time, so tests can call it with fixed times. It sends with `acks=all` and waits for the acknowledgement. On a failed send it logs and leaves that minute unsent.
- [ ] `CommandListener` passes `AwardTeamPoints` to `PointsService`; other types stay as they are. The same retry and DLT apply.
- [ ] `PointsService`, in one transaction:
  1. The `processed_command` dedup of Week 1.
  2. For each team in `team`: points = `coalesce(sum(weight), 0)` over hexes with `owner_team` = team and `masked = false`.
  3. Insert `team_points` (`ON CONFLICT DO NOTHING`).
  4. Write `TeamPointsAwarded` as in the seam.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK2-5.a.2** Points tests. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/points/**`.

- [ ] `PointsIT`, cases by name:
  - `awardSumsWeightsOfOwnedUnmaskedHexes`: hexes set up with JDBC (BLUE: weight 1, weight 1, one masked; RED: weight 2) give BLUE 2, RED 2, GREEN 0. Three rows and three events, each with `aggregateVersion` = the epoch minute.
  - `duplicateAwardIsIgnored`.
  - `fixtureAwardAfterCaptureFixturesGivesBlueOnePoint`: the `game.commands.v1` fixtures, sent in name order through Kafka.
  - `tickSendsThePreviousMinuteOnce`: `tick` at `18:05:01` sends minute `18:04`; a second `tick` at `18:05:30` sends nothing.
  - `tickOutsideAnySeasonSendsNothing`.
  - `onlyTheLockHolderSendsAwards`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=PointsIT verify`. Paste the summary (6 tests).
- Done when: six tests pass. This session checks that `awardSumsWeightsOfOwnedUnmaskedHexes` fails when `masked = false` is removed, then restores the code.

### WK2-7 OpenAPI for the Week 2 endpoints (0.25 d, branch `w1/week-2`)

#### WK2-7.a The proposal endpoints and both auth modes are documented

**WK2-7.a.1** OpenAPI. Subagent: `ionut-infra`. Files: `contracts/openapi/ledger.yaml`.

- [ ] `POST /v1/proposals`, `POST /v1/proposals/{id}/approve`, `POST /v1/proposals/{id}/reject`: the request (one schema per `type`, with `oneOf` and a discriminator on `type`), the headers `Idempotency-Key` and `X-Agent-Run-Id`, and the responses 200, 201, 400, 401, 403, 404, 409, as built in WK2-6. The tag `planned` is removed from these three.
- [ ] Security schemes: `devBearer` (dev format and the role table) and `oidc` (OpenID Connect discovery at `http://localhost:8180/realms/cityconquest/.well-known/openid-configuration`). The player paths gain 403.
- [ ] `matches/{id}/start`, `/stop` and `GET /internal/hexes/{h3}` stay `planned`.
- Verify: `python -c "import yaml; d=yaml.safe_load(open('contracts/openapi/ledger.yaml')); print(d['openapi'], len(d['paths']), 'paths', [p for p,v in d['paths'].items() if any('planned' in (o.get('tags') or []) for o in v.values() if isinstance(o, dict))])"`.
- Done when: the file parses, three paths are still `planned`, and the responses match `ProposalsIT` and `OidcSecurityIT`.

### WK2-last Integrate and hand over (last, this session)

- [ ] On `w1/week-2` (it contains `w1/keycloak`), merge `origin/main` if it moved. Then `cd ledger && ./mvnw -B verify` (24 + 16 + 1 + 18 + 6 = 65 ITs) and `make down && make up` are green.
- [ ] Points checkpoint, from empty volumes, with the live job off so that only the fixture minute is awarded: `docker compose down -v && POINTS_ENABLED=false make up && make replay-fixtures TOPIC=game.commands.v1`. Then:
  - `game.events.v1` shows `HexCaptured`, `CaptureRejected` and three `TeamPointsAwarded` for minute `2026-12-09T18:04:00Z` (BLUE 1, RED 0, GREEN 0).
  - `select team_id, points from team_points where minute = '2026-12-09T18:04:00Z'` shows three rows.
  - Replayed a second time, nothing new appears.
  - Then `make up` (job on) and, about 70 s later, `select count(*) from team_points where minute > now() - interval '3 minutes'` is 3 or 6: the live job awards each minute once.
- [ ] Proposal checkpoint, dev mode, with `curl` on `127.0.0.1:8081`:
  1. Join `pl_0417` (BLUE) and `pl_1102` (RED). Two `PlayerJoined` appear on `game.events.v1` with key = player.
  2. `dev-mcp-proposer` files a `SANCTION` of `pl_0417`, `SUSPEND_24H`: 201 `PENDING`. The same request again gives 200 with `duplicateOf`.
  3. `dev-pl_0417` approving it gives 403.
  4. `dev-moderator` approving it gives 200 `APPLIED`. `gamedb` then has one `sanction` row and `pl_0417` has `sanction_version` 1. `game.events.v1` has `PlayerSanctioned` (`sanctionVersion` 1). `proposal.events.v1` has `ProposalCreated`, `ProposalApproved`, `ProposalApplied` with key = `proposalId`.
  5. A second approve gives 409.
  6. A `CAPTURE_HOLD` of `pl_1102` for 10 minutes gives 201 `APPLIED` and `CaptureHoldApplied`. A second one gives 409; 11 minutes gives 400.
- [ ] Keycloak checkpoint, OIDC mode:
  1. `docker compose --profile auth up -d --wait keycloak`, then `AUTH=oidc docker compose up -d --wait game-ledger`.
  2. Get tokens with `cc-dev` for `player1` and `moderator1`, and with `cc-agent` client credentials.
  3. `player1` joins (201), and `GET /v1/players/me` returns `id` = their `sub`.
  4. The `cc-agent` token files a `SANCTION` of `player1`'s `sub` (201). `player1` approving it gives 403. `moderator1` approving it gives 200 `APPLIED`, and `player1`'s `sanction_version` is 1.
  5. No token gives 401, and `Bearer dev-pl_0417` gives 401.
  6. Then go back to dev mode with `docker compose up -d --wait game-ledger` and check `GET /v1/players/me` with `dev-pl_0417` (200).
- [ ] Push `w1/week-2` and open its PR, after the `w1/keycloak` PR. The PR lists what was verified and says that it changes the ledger's auth to Spring Security, with no change for dev tokens.
- [ ] Glossary complete. Every ID of this prompt is under Done or Blocked. Hand-offs lists:
  - Keycloak under `--profile auth`, with the issuer, JWKS URI, clients and dev users.
  - The dev role tokens in the ledger.
  - `POST /v1/proposals` (tell W4 that `LEDGER_PROPOSALS_ENABLED=true` can now be set).
  - Approve and reject.
  - `PlayerJoined`, `PlayerSanctioned`, `TeamPointsAwarded`, `CaptureHoldApplied`, and the proposal events on `proposal.events.v1`.
  - The new fixtures.
  - `contracts/openapi/ledger.yaml`.
- [ ] Ionut's checks, listed and not claimed:
  - The console's Approve button, through `/ledger/`, with `--profile w4` and `LEDGER_PROPOSALS_ENABLED=true` on `arena-mcp`.
  - Alex's agent filing a real proposal through `arena-mcp`.
  - The `arena-query` team leaderboard moving with `TeamPointsAwarded` while the engine runs (`--profile w3 --profile w4`).
  - The events in Redpanda Console at `http://localhost:8080`.
- Done when: every box is ticked or listed as Ionut's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `WK2-n done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known at Day 1:
  - `POST /v1/matches/{id}/start` and `/stop`: they are in the design §3.8 and the console calls them, but no W1 plan row has them. Recommendation: take them to the team and build them in Week 4 if the demo needs them. The console keeps `LEDGER_MATCH_CONTROL_ENABLED=false`.
  - `ProposalExpired`: W4 reads it, but the design gives no expiry rule. Recommendation: a `PENDING` proposal older than 7 days expires, in Week 4.
  - `arena-mcp` does not register `propose_capture_hold` yet, so only a direct call files a hold. Recommendation: W4 adds it with the Week 4 propose tools.
  - Resource servers in other lanes: `iss` is `http://localhost:8180/...` while containers fetch keys from `http://keycloak:8080/...`. Recommendation: W4 and W2 set the JWKS URI separately from the issuer, as the ledger does.
  - The contracts workshop and `ResyncHex` (carried from Week 1).
- **Not finished:** each ID, what is left, and its place in the cut order.
- **Checks for Ionut:** what you could not run here.
- **For the other lanes:** what W2, W3, W4 and W5 should know before integrating (Keycloak profile, dev role tokens, the new events and their keys).

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 2

- `docker compose --profile auth up` starts Keycloak with realm `cityconquest`, and its tokens are accepted by the ledger in OIDC mode. Plain `make up` is unchanged and still healthy.
- Every ledger endpoint checks the caller and their role or scope, in dev and OIDC modes, and the 24 Week 1 ITs pass unchanged.
- `POST /v1/proposals`, approve and reject work as W4's `arena-mcp` and console call them. Approving a sanction creates `sanction` rows, bumps `sanction_version` and emits `PlayerSanctioned`.
- A capture hold within bounds is applied at once. Outside the bounds it is refused.
- Every minute in season `S1`, each team gets one `team_points` row and one `TeamPointsAwarded`.
- `POST /v1/players` emits `PlayerJoined`.
- `contracts/` holds the Week 2 schemas, fixtures, realm description and `ledger.yaml`, still marked DRAFT.
- CI is green on both PRs.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `ionut/GLOSSARY.md` matches the state of the branches.
