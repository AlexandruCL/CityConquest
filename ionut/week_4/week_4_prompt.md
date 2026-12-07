# Prompt: Ionut's Week 4 (W1 Ledger, CityConquest)

**Status: written on Day 1 (Monday 7 December 2026). Approved by Ionut on Day 1.**

You are implementing Ionut's part of Week 4 in this repository. Follow the checklist in section 3 in order. Tick a box only after its verify command has run and passed.

Goal from the plan: *Five-minute demo (§4.6) runs twice in a row on the demo machine.*

Done when, for this lane: *Moderator approvals of every proposal type take effect.*

Words used in this file:

- **Ionut** is the owner. His lane is **W1 Ledger**: the `game-ledger` service, plus docker compose, Keycloak and CI as secondary duty.
- **Day 1** is Monday 7 December 2026, the first day of the plan's Week 4. A block is implemented as soon as its prompt is approved. The team's feature freeze is the plan's Day 4 (Thursday 10 December).
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `C:\Users\Ionut\Desktop\sem1_an4\cebp\C-CityConquest-design.pdf`. Read it with `pdftotext -raw <pdf> <scratch file>`; page rendering is not installed.
- IDs: `WK4-4` is a task, `WK4-4.a` a subtask, `WK4-4.a.1` an agent task. Alex's Week 4 prompt uses the same numbers for other tasks; in this file and in `ionut/GLOSSARY.md` they are Ionut's.
- **Dev mode** is `AUTH=dev`, with bearer tokens `dev-<id>`. **OIDC mode** is `AUTH=oidc`, with JWTs from Keycloak.
- **Fenced**: a contributor whose part in a capture does not count.
- **DLT**: dead-letter topic, where a service puts records it cannot process.
- **The burst**: 2,000 `POST /v1/players` calls started in the same second.

## 0. Ground rules

- **Ionut takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Ionut, with your recommendation. Nothing uses the recommendation until Ionut answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask. Four known differences are recorded:
  - The plan says "raw positions retention 6 h **job**". The ledger stores no positions, so the broker does it through topic settings. There is no job.
  - The design gives every DLT 14 days. The four DLTs that hold raw position frames get 6 h (Day 1 decision), because §3.14 promises "raw positions 6 h".
  - `POST /v1/proposals/{id}/release` is not in the design's API outline (§3.8). It is built because §3.4 and §3.9 call a hold "reversible".
  - The design raises `owner_version` "by 1 per capture". Since Week 3 it also moves on mask, weight and refusal; here it also moves when an expired weight is reset.
- **Do not rebuild what Alex built.** The proposal types `DETECTOR_RULE`, `HEX_MASK`, `HEX_WEIGHT` and match start and stop are on `main` (PR #37). This block only checks them on the stack (WK4-last).
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **Task budgets are sizes, not dates.** When a task turns out clearly larger than its size, stop and tell Ionut. Carrying on or cutting is his decision. Suggested cut order, first to go first: the weight reset of WK4-6, the hold release of WK4-5, the Keycloak secrets of WK4-8.
- **Contract first.** `contracts/` is still "DRAFT, not frozen" (checked Day 1). The files this prompt writes there are drafts. After a freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Another lane's file under `contracts/` (`asyncapi/`, `mcp/`, `openapi/` other than `ledger.yaml`, `play-draft.md`, the `Play*` schemas, `HexProgress`, `PlayerPosition`) is read-only.
- **Only `game-ledger` writes `gamedb`.** `gamedb` sits on `ledger-net`, which only the ledger joins.
- **No code in other lanes.** `engine/`, `gateway/`, `fairplay/`, `query/`, `mcp/`, `agent/`, `web/`, `mobile/` and `bots/` are read-only. What they should change goes into Hand-offs.
- **`make up` stays one command** and works on an old `.env` and on existing volumes. `.env.example` keeps `AUTH=dev`. No new compose service.
- **Never delete Ionut's volumes.** `docker compose down -v` runs only on a separate project that this block created (`docker compose -p cc-w1wk4 ...`), or when Ionut says so.
- **Never print a secret.** `.env` may hold real LLM keys. Check a secret by its length or by whether the service works.
- No new library. Approved so far: Spring Boot 4.1 (Web MVC, JDBC, Validation, Actuator), Spring for Apache Kafka, PostgreSQL JDBC driver, Flyway, the OAuth2 resource-server starter, JUnit 5, AssertJ, Testcontainers (PostgreSQL, Redpanda), `spring-security-test`, Nimbus JOSE (through the starter).
- Nothing is installed on this machine by an agent. If a tool is missing, stop and tell Ionut.
- Branch: `w1/week-4`, created from `origin/main` at `db0930c` on Day 1, with no upstream set. One PR at the end, after every verify command passes. Ionut merges. This session never merges into `main` and never merges a PR.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Of the members' folders, write in `ionut/` only. The others are read-only.
- **Keep `ionut/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Ionut a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work. Week 4 rows use the day `W4 D1`, `W4 D2` and so on.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.
- **New tests share one database with the old ones.** `@BeforeEach` truncates only `capture`, `hex`, `domain_event`, `processed_command`. Players, sanctions, holds and proposals stay between test classes. New tests use their own player IDs and never join, sanction, hold or delete `pl_0417` and `pl_1102`.
- **The 117 existing integration tests (ITs) and 2 unit tests stay green and unchanged.** `RevertSagaIT` and `OutboxRelayIT` each gain one case. If an existing case has to change, stop and ask.

## 1. Current state (checked on Day 1, Monday 7 December 2026)

- `main` is at `db0930c` ("Merge pull request #41 ..."), in sync with `origin`; CI `build` is green on it. Merged since Ionut's Week 3 PR #31: #33 and #34 (W1), #35 (W2 Week 3), #36 to #41 (Alex's Week 4).
- **Not merged:** Fabi's `w3/week-3` (pushed on Day 1, 9 commits, no PR yet). It touches the `Makefile` (`BOTS_ARGS`), `contracts/README.md`, `contracts/topics.md` and `plan/W1-ledger.md`. WK4-0 picks it up if it has reached `main` by then.
- Local clean-up on Day 1 (Ionut's request): the three merged `w1/*` branches are deleted locally and on `origin`; `*/target` and the stopped containers are removed. The volumes `gamedb-data`, `readdb-data` and `redpanda-data` are kept.

### What is left of the plan's W1 Week 4 row

| Plan item | State on Day 1 | Here |
|---|---|---|
| Proposal types for mask, weight, rule change | Done by Alex: `V7__week4.sql`, `Week4ProposalsIT` (6), `MatchesIT` (4) | WK4-last checks them |
| Remaining sanction levels | All four are recorded and fence older captures. A suspension has no lasting effect (below) | WK4-3 |
| `capture_hold` hardening | 1 to 10 minutes, one per player per hour, row lock and dedupe exist. Nothing can end a hold early | WK4-5 |
| GDPR: account delete | Not built | WK4-4 |
| GDPR: raw positions 6 h | Set, but not effective (below) | WK4-7 |
| Bug fixes | Join burst, expired weights, lock order, `ProposalExpired` | WK4-2, WK4-6 |
| Compose healthchecks | Every long-running service has one. `redpanda-init` and `bot-swarm` are one-off runs | WK4-8 checks them |
| Docker secrets | Not built: passwords and keys are environment variables | WK4-8 |
| README for ledger | Not written | WK4-9 |

### Facts found on Day 1

- **A suspended player can capture again within seconds.**
  - `CaptureService` fences a contributor only when the stored `sanction_version` is newer than the engine's value.
  - zone-engine drops the player's presence once on `PlayerSanctioned`. Their next position adds them again with the new version (`HexManager.onSanctioned`, then the ping handler). `onSanctioned` is the same on `w3/week-3`.
  - The ledger never changes `player.status`, so it is always `ACTIVE`.
- **Raw positions can outlive 6 h.**
  - `presence.pings.v1` has `retention.ms` 6 h, but the broker deletes only closed log segments, and `segment.ms` defaults to 14 days.
  - Measured on a throwaway `redpanda:v26.2.7` with three records and a retention of 20 s. With the default `segment.ms` they were still there after 90 s. With `segment.ms` 20 s they were gone at the first check, after 30 s. Altering `segment.ms` on the existing topic then removed them too.
  - The broker's minimum for `segment.ms` is 10 minutes (`log_segment_ms_min`); the measurement lowered it.
  - `init-topics.sh` skips topics that exist, so a changed setting never reaches an existing volume.
  - Four DLTs hold raw position frames and are set to 14 days: `presence.pings.dlt`, `presence.pings.v1.cc-zone-engine.dlt`, `presence.pings.v1.cc-fairplay.dlt`, `presence.pings.v1.cc-query.dlt`.
- **The burst stops the ledger** (Fabi, `fabi/GLOSSARY.md` on `w3/week-3`, row WK3-2000-burst).
  - `OutOfMemoryError: Java heap space` at 445 of 450 MiB; 544 of 2,000 joined.
  - The outbox relay waited on Hikari's `getConnection`, and 4 of 547 events were published until a restart.
  - Virtual threads take every request at once. The pool has Hikari's default of 10 connections, shared by HTTP, the 12 listener threads, the relay and the points job.
  - What exactly fills the heap is not known yet. WK4-2 measures it before the fix.
  - The design (§1.3) names this pitfall of virtual threads and the fix: "add a semaphore bulkhead".
  - The bots' join call times out after 5 s and treats 409 as already joined (`bots/.../LedgerJoin.java`). Any other answer counts as `joinFailures` and is not tried again: the bot plays on without a player row.
  - With `BOTS_SINK=ws` the gateway also calls `GET /v1/players/me` for each bot, with a 2 s timeout.
- **Account delete:**
  - `sanction` and `capture_hold` have foreign keys to `player`, so deleting the row fails for a player who has either.
  - `capture.contributors` holds player IDs.
  - Every `PlayerJoined` row in `domain_event` keeps the handle, and nothing purges that table.
  - No other backend service reads the handle. zone-engine, the gateway and arena-query ignore event types they do not know on `game.events.v1`.
- **`proposal.events.v1` is stricter.** arena-query dead-letters an unknown `Proposal*` type. It knows `ProposalExpired`. So a hold release must not add a new `Proposal*` type.
- **Expired weights:** after `until`, `PointsService` counts the hex as 1, but `hex.weight` and `HexOwner.weight` keep the old value.
- **Lock order:** `HexService` locks hexes in h3 order, `RevertSaga` in `engine_ts` order. A sanction approval and a mask or weight approval on the same hexes can deadlock.
- **Secrets**, tested on Day 1 with a throwaway Compose project:
  - `secrets: X: { environment: X }` reads `.env` and puts the value in `/run/secrets/X`. No file has to be written on the host.
  - `postgres:17` accepts it through `POSTGRES_PASSWORD_FILE`. An empty value works.
  - A variable that is **not set at all** stops the container ("environment variable ... required by secret ... is not set"), while `docker compose config -q` still passes.
  - Ionut's own `.env` has 3 lines and lacks 13 of the keys in `.env.example`, so this case is real.
  - `game-ledger`, `arena-query` and `agent` are Spring Boot services that read their secrets as `${NAME}` properties. None of them sets `spring.config.import` today. Reading them from a configuration tree was not tested yet.
- **The project subagents** `.claude/agents/ionut-{infra,ledger,tests}.md` (local, gitignored) still forbid Week 4 work and point to the Week 3 prompt. The Agent tool loads them when a session starts.

### Ionut's decisions (Day 1)

| Decision | Value |
|---|---|
| Suspension | The ledger fences a contributor who has an active `SUSPEND_24H` or `SUSPEND_7D` at the capture's `engineTs`. `GET /v1/players/me` shows `status` `SUSPENDED` while one is active. `WARN` and `SHADOW_FLAG` stay records with no lasting game effect. W3 gets a hand-off; W1 does not edit the engine |
| Account delete | `DELETE /v1/players/me` anonymises: the handle is replaced everywhere in `gamedb` and freed for others, the status becomes `DELETED`, `PlayerDeleted` is sent. Captures stay under the pseudonymous ID. The same login cannot join again, so a delete cannot wipe a suspension |
| `capture_hold` hardening | A moderator can end a running hold at once (`CaptureHoldReleased`), plus concurrency and edge tests of the existing limits |
| Retention | `presence.pings.v1` and the four DLTs with raw position frames: 6 h with a 10-minute segment roll, applied to existing volumes too |
| Docker secrets | Every service that uses a password or key: `gamedb`, `readdb`, Keycloak, the agent's LLM keys. Compose and `Makefile` only. `make up` adds missing keys to `.env` |
| Bug fixes | Reset expired hex weights; lock the saga's hexes in the same order as masks. `ProposalExpired` after 7 days `PENDING` is in by the Week 2 decision |
| Join burst | Keep 450 MB. Limit how many requests run at once; the rest wait. The relay gets its own database connection. Pass: the burst gives no out-of-memory error, no restart, and every event is published |

Recorded earlier and still in force: `player.id` is the token subject; delivery is at least once and consumers dedupe; all four levels fence captures built with an older `sanctionVersion`; a hold never reverts an accepted capture; the session never merges into `main`.

### Smaller values this prompt fixes

They are not in the plan or the design. **Ionut confirms them by approving this prompt.** An agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Request limit | A servlet filter in `ledger/.../http/RequestLimitFilter.java`, after `TraceparentFilter` and before Security, on `/v1/**` and `/internal/**` only, so health checks never wait. A fair `Semaphore` with 8 permits (`ledger.http.max-concurrent`). A request waits at most 4 s (`ledger.http.max-wait-ms`), then gets 503 problem+json with `Retry-After: 1` and changes nothing. 4 s is below the bots' 5 s timeout, so a bot gets a clear answer. The gateway's `/me` lookup gives up after 2 s; a shorter wait would not help it and would refuse more joins. The permit is released in a `finally` |
| Connection pool | `maximum-pool-size` 24, `minimum-idle` 5. 8 requests, 12 listener threads, the points lock and the minute job make 22. The low idle count keeps the cached test contexts under PostgreSQL's default of 100 connections |
| Relay connection | `OutboxRelay` opens one connection of its own, outside the pool, and uses it for the advisory lock and for its queries and updates. A lost connection is replaced on a later poll, as today |
| Suspension query | In the capture transaction, after the `FOR SHARE` lock on the player rows: `SELECT DISTINCT player_id FROM sanction WHERE player_id = ANY(:ids) AND level IN ('SUSPEND_24H','SUSPEND_7D') AND starts_at <= :engineTs AND ends_at > :engineTs`. A match is fenced like a held player. With nobody left, the existing `SANCTIONED` refusal applies |
| `status` on `/me` | `SUSPENDED` when such a row is active now, else the stored status. It is computed on read, so no job ends a suspension. The endpoint still answers 200 to a suspended player, because the gateway and the app's Profile call it |
| `player.status` | V8 adds `CHECK (status IN ('ACTIVE','DELETED'))`. `SUSPENDED` is never stored |
| Delete | Role `PLAYER`, 204 with no body. One transaction: lock the player row; set `handle` to `deleted_` plus 12 random hex characters (20 characters, the maximum) and `status` to `DELETED`; raise `sanction_version` by 1, so that no two events share a version; write the same new handle into the player's `PlayerJoined` payloads in `domain_event`; append `PlayerDeleted`. Never joined or already deleted: 404 |
| After a delete | `GET /me` gives 404. `POST /v1/players` gives 409 with detail "the account of player <id> was deleted". A new `SANCTION` or `CAPTURE_HOLD` naming the player gives 400, as for an unknown player. A proposal already `PENDING` can still be decided. A contributor with status `DELETED` is always fenced. Sanction and hold rows stay |
| What a delete does not reach | `PlayerJoined` records already on `game.events.v1` keep the handle until the topic's retention (30 days) removes them. The Keycloak user stays. Both go into the README |
| Release | `POST /v1/proposals/{id}/release`, `MODERATOR` or `ADMIN`. One transaction: lock the player row, as hold creation does, then set the hold's `until` to now. 200 with `proposalId`, `playerId`, `until`. Unknown ID: 404. Not a `CAPTURE_HOLD`, already over or already released: 409. The proposal stays `APPLIED`. The hold still counts for "one per hour". One INFO line names the caller |
| Minute job | `housekeeping/`, every minute at second 30 UTC, switched by `ledger.housekeeping.enabled`, off in the shared test setup. No leader lock: each step takes its rows with `FOR UPDATE SKIP LOCKED`, at most 100 proposals and 100 hexes per run, hexes in h3 order. One step failing does not stop the other |
| `ProposalExpired` | A `PENDING` proposal with `created_at` more than 7 days ago becomes `EXPIRED`, version + 1, `decided_by` stays null. The event has the common proposal fields only. Approve or reject afterwards gives 409, as for any decided proposal |
| Weight reset | A hex with `bonus_until` more than 5 minutes ago gets weight 1 and `bonus_until` null, `owner_version` + 1, then `HexWeightChanged` (`weight` 1, `until` null, `proposalId` null) and `HexOwner`. If the weight is already 1, only `bonus_until` is cleared and nothing is sent. The 5 minutes let the last bonus minute be awarded first |
| Saga lock order | `RevertSaga`, after it has locked the capture rows and before the first change: `SELECT h3 FROM hex WHERE h3 = ANY(:h3s) ORDER BY h3 FOR UPDATE`. The order of the events does not change |
| V8 | `V8__week4_w1.sql`: the status check; a partial index on `domain_event (aggregate_id) WHERE type = 'PlayerJoined'`; an index on `proposal (created_at) WHERE status = 'PENDING'`; an index on `hex (bonus_until) WHERE bonus_until IS NOT NULL` |
| Topic settings | `retention.ms=21600000` and `segment.ms=600000` on the five topics. A record is gone after 6 h plus at most about 10 minutes. For a topic that exists, `init-topics.sh` sets the settings listed for it again with `rpk topic alter-config`. This applies to every topic in the file |
| Secret names | Each secret has the name of its `.env` key: `GAMEDB_PASSWORD`, `READDB_PASSWORD`, `KEYCLOAK_ADMIN_PASSWORD`, `KEYCLOAK_DEV_PASSWORD`, `CC_AGENT_CLIENT_SECRET`, `GEMINI_API_KEY`, `GROQ_API_KEY`, `GITHUB_MODELS_TOKEN`. Each service mounts only the ones it uses, and the plain variable is removed from its `environment` |
| How each service reads them | PostgreSQL: `POSTGRES_PASSWORD_FILE`. Spring services: `SPRING_CONFIG_IMPORT: optional:configtree:/run/secrets/`, so that `${GAMEDB_PASSWORD}` resolves with no code change. Keycloak: its entrypoint becomes a `bash -c` that exports the three values from `/run/secrets` and then `exec`s `kc.sh start-dev --import-realm`. Check the official docs first; if Keycloak can read these values from files itself, stop and report |
| Not a secret | `MCP_AUTH_TOKEN` stays a variable: it holds a dev token, and `make demo-agent` sets it on the command line |
| Missing `.env` keys | `make up`, `make up-bots` and `make demo-agent` append every key of `.env.example` that `.env` lacks, with the example's value. Existing lines are never changed, and a last line without a newline is handled |
| Fixture names | `game.events.v1/pl_0555__player-deleted.json`, `game.events.v1/pl_1102__capture-hold-released.json`, `proposal.events.v1/prop_a1b2c3d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d__proposal-expired.json`. `Fixtures.read` takes the first file ending in `__<name>.json`, so each name must be unique |
| Subagent files | WK4-0 updates `.claude/agents/ionut-*.md`: they point to this prompt, the "Week 3 is Week 3" rule is replaced by "Alex's proposal types and match control are done; no new library", `ionut-ledger` may write `ledger/README.md` and the root `README.md`, and the design sections match section 2 |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 3, Week 4 goal and the W1 row; sections 4, 5, 6 | All |
| `plan/W1-ledger.md` | Whole file, including the notes from other lanes | All |
| `ionut/GLOSSARY.md` | Whole file | All |
| `ionut/week_3/week_3_prompt.md` | Section 1 "Smaller values" and the seam | WK4-3, WK4-6 |
| `alex/GLOSSARY.md` | "Week 4: W1 and W2 items" | WK4-0, WK4-last |
| `abud/GLOSSARY.md`, `fabi/GLOSSARY.md` (on `w3/week-3` until merged) | Rows naming W1 or Ionut; Fabi's WK3-2000, WK3-2000-burst and decision 48 | WK4-0, WK4-2 |
| `contracts/` | Whole folder | WK4-1, WK4-7, WK4-9 |
| `docker-compose.yml`, `Makefile`, `.env.example`, `infra/`, `.github/workflows/build.yml`, `README.md` | Whole | WK4-7, WK4-8, WK4-9 |
| The code under `ledger/` | Whole | All ledger tasks |
| `agent/src/main/resources/application.yml`, `query/src/main/resources/application.yml` | How they read passwords and keys | WK4-8 |
| `bots/src/main/java/cityconquest/bots/LedgerJoin.java`, `bots/README.md` | Join behaviour and the bot options | WK4-2, WK4-last |
| `gateway/README.md`, `fairplay/README.md`, `engine/README.md` | Layout of a service README | WK4-9 |
| The design | §1.3 (virtual threads), §3.4, §3.5, §3.7, §3.8, §3.9 (approvers), §3.13, §3.14 | All |
| Official documentation: Spring Boot 4.1 (configuration trees), Docker Compose (secrets), the `postgres` image, Keycloak 26, Redpanda (topic properties), HikariCP, PostgreSQL 17 | The facts named in section 1 | WK4-2, WK4-6, WK4-7, WK4-8 |

## 3. Checklist

### Plan coverage

| Plan line | Days | Subtasks |
|---|---|---|
| Contract drafts for the new Week 4 messages and settings | 0.25 | WK4-1 |
| "bug fixes": the join burst | 0.75 | WK4-2 |
| "Remaining sanction levels ... applied end to end" | 0.50 | WK4-3 |
| "GDPR: account delete" | 0.75 | WK4-4 |
| "`capture_hold` hardening" | 0.50 | WK4-5 |
| "bug fixes": `ProposalExpired`, expired weights, lock order | 0.50 | WK4-6 |
| "raw positions retention 6 h job (coordinate with W2)" | 0.25 | WK4-7 |
| "compose healthchecks and Docker secrets" | 0.50 | WK4-8 |
| "README for ledger"; section 5: hazard tests listed in the README; section 4: OpenAPI | 0.50 | WK4-9 |
| "proposal types (mask, weight, rule change)" and "Moderator approvals of every proposal type take effect" | in WK4-last | WK4-last |
| "Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check, fix list" | team | Ionut's checks in WK4-last |

Total: 4.5 days of tasks.

Order: WK4-0, then WK4-1 to WK4-9 in number order, then WK4-last. The burst comes right after the contracts because it can stop the demo. Agent tasks never run in parallel: there is one working tree and one `ledger/target`.

### Seam: Week 4 messages, endpoints and settings (input of WK4-1 and every later task)

Every event also carries `eventId` (a UUID) and `ledgerTs` (UTC), added by `OutboxWriter`. Timestamps are UTC strings ending in `Z`.

`PlayerDeleted` on `game.events.v1`, key = `playerId`. `aggregateVersion` is the player's `sanctionVersion` after the delete, which raises it by 1. It never carries a handle:

```json
{ "type": "PlayerDeleted", "eventId": "<uuid>",
  "aggregateId": "pl_0555", "aggregateVersion": 1,
  "playerId": "pl_0555", "deletedAt": "2026-12-10T11:00:00.000Z",
  "ledgerTs": "2026-12-10T11:00:00.010Z" }
```

`CaptureHoldReleased` on `game.events.v1`, key = `playerId`. `aggregateVersion` is the release time in epoch seconds, and at least the hold's start + 1, so it is always newer than its `CaptureHoldApplied`:

```json
{ "type": "CaptureHoldReleased", "eventId": "<uuid>",
  "aggregateId": "pl_1102", "aggregateVersion": 1796896980,
  "playerId": "pl_1102", "proposalId": "prop_<uuid>",
  "startsAt": "2026-12-10T10:00:00.000Z", "releasedAt": "2026-12-10T10:03:00.000Z", "releasedBy": "moderator",
  "ledgerTs": "2026-12-10T10:03:00.010Z" }
```

`ProposalExpired` on `proposal.events.v1`, key = `proposalId`:

```json
{ "type": "ProposalExpired", "eventId": "<uuid>",
  "aggregateId": "prop_<uuid>", "aggregateVersion": 2,
  "proposalId": "prop_<uuid>", "proposalType": "SANCTION", "status": "EXPIRED",
  "occurredAt": "2026-12-10T12:00:30.000Z", "ledgerTs": "2026-12-10T12:00:30.010Z" }
```

`HexWeightChanged`: `until` may now be `null`, only when an expired weight goes back to 1.

HTTP:

```http
DELETE /v1/players/me                      role PLAYER
204 | 401 | 403 | 404 (never joined, or already deleted)

POST /v1/proposals/prop_<uuid>/release     role MODERATOR or ADMIN
200 { "proposalId": "prop_<uuid>", "playerId": "pl_1102", "until": "2026-12-10T10:03:00Z" }
401 | 403 | 404 | 409 (not a running capture hold)

GET /v1/players/me                         "status": "ACTIVE" or "SUSPENDED"

any /v1 or /internal path                  503 with Retry-After: 1 after 4 s of waiting
```

Settings seam: WK4-1.b.1 adds these to `ledger/src/main/resources/application.yml`, and no later agent edits that file:

- `spring.datasource.hikari.maximum-pool-size: 24` and `spring.datasource.hikari.minimum-idle: 5`
- `ledger.http.max-concurrent: ${HTTP_MAX_CONCURRENT:8}` and `ledger.http.max-wait-ms: 4000`
- `ledger.housekeeping.enabled: ${HOUSEKEEPING_ENABLED:true}`

No agent edits `ledger/pom.xml` in this block.

### 3.1 Subagents

Ionut asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Ionut, re-runs the checks, writes the glossary and does WK4-0 and WK4-last. It does not implement the agent tasks itself.

All three subagents are reused from Week 3 and run on Sonnet 5.5. Java paths are under `ledger/src/main/java/cityconquest/ledger/` for `ionut-ledger` and `ledger/src/test/java/cityconquest/ledger/` for `ionut-tests`.

| Agent task | Subagent | What | Files it alone may edit |
|---|---|---|---|
| WK4-1.a.1 | `ionut-infra` | Contract drafts and fixtures | `contracts/schemas/{PlayerDeleted,CaptureHoldReleased,ProposalEvent,HexWeightChanged}.schema.json`, the three files of "Fixture names", `contracts/topics.md`, `contracts/README.md` |
| WK4-1.b.1 | `ionut-ledger` | V8 and settings | `ledger/src/main/resources/db/migration/V8__week4_w1.sql`, `ledger/src/main/resources/application.yml` |
| WK4-2.a.1 | `ionut-tests` | The burst as a failing test | `http/JoinBurstIT.java` |
| WK4-2.a.2 | `ionut-ledger` | Request limit and relay connection | `http/**`, `outbox/OutboxRelay.java` |
| WK4-2.a.3 | `ionut-tests` | Relay with a full pool | `outbox/OutboxRelayIT.java` (add one case) |
| WK4-3.a.1 | `ionut-ledger` | Suspension fence and `/me` status | `capture/CaptureService.java`, `player/PlayerController.java` |
| WK4-3.a.2 | `ionut-tests` | Suspension tests | `capture/SuspensionIT.java` |
| WK4-4.a.1 | `ionut-ledger` | Account delete | `player/**`, `capture/CaptureService.java` (the `DELETED` fence), `proposal/ProposalController.java` (the player checks in create), `auth/SecurityConfig.java` (one matcher) |
| WK4-4.a.2 | `ionut-tests` | Account delete tests | `player/AccountDeleteIT.java` |
| WK4-5.a.1 | `ionut-ledger` | Hold release | `proposal/**`, `auth/SecurityConfig.java` (one matcher) |
| WK4-5.a.2 | `ionut-tests` | Hold tests | `proposal/HoldReleaseIT.java` |
| WK4-6.a.1 | `ionut-ledger` | Minute job and saga lock order | `housekeeping/**`, `hex/HexService.java`, `capture/RevertSaga.java` (the one lock query) |
| WK4-6.a.2 | `ionut-tests` | Their tests | `housekeeping/HousekeepingIT.java`, `capture/RevertSagaIT.java` (add one case), `support/LedgerIntegrationTest.java` (switch the job off, nothing else) |
| WK4-7.a.1 | `ionut-infra` | Position retention | `infra/redpanda/init-topics.sh`, `contracts/topics.md` |
| WK4-8.a.1 | `ionut-infra` | Docker secrets | `docker-compose.yml`, `Makefile`, `.env.example` |
| WK4-9.a.1 | `ionut-infra` | OpenAPI | `contracts/openapi/ledger.yaml` |
| WK4-9.b.1 | `ionut-ledger` | Ledger README | `ledger/README.md`, `README.md` (the link in "A service's own notes" and the `.env` sentence under "Run it") |

Rules for this session:

- Give each agent its task block from this file word for word, plus the seam and the "Smaller values" rows it needs.
- If the Agent tool does not list one of these subagents, or it still carries the Week 3 rule, stop and ask Ionut to restart the session. Do not replace it with a general agent.
- One agent task runs at a time, in the order of the table. If a task needs a file outside its list, the agent stops and reports.
- If a test finds a bug in the ledger, `ionut-tests` stops and reports. The fix goes to `ionut-ledger` as a new agent task with the failing test named. Ionut is told.
- Re-run each verify command yourself before you tick the box. Where a task names a rule to break, break it, see the test fail, then restore the code. Agent reports are evidence, not proof.
- When an agent lists a Blocked question, ask Ionut, record the answer in the glossary, and send it back. Tasks that do not depend on it carry on.

### WK4-0 Preflight (first, this session)

- [ ] `git status`, `git branch --show-current` (expect `w1/week-4`, no upstream), `git fetch origin`. The expected local changes are `ionut/week_4/week_4_prompt.md` and the Week 4 rows in `ionut/GLOSSARY.md`; commit those two files as the branch's first commit. If `origin/main` moved past `db0930c`, merge it and re-check section 1. Do not touch any other local change.
- [ ] Toolchain: `java -version` reports 25, `make --version` runs, `docker info` answers, `docker compose version` runs, `gh auth status` is logged in. If one fails, stop and tell Ionut.
- [ ] Baseline: `cd ledger && ./mvnw -B verify` gives 2 unit tests and 117 ITs, no failures. `make up` gives every service healthy. Record both.
- [ ] Re-check section 1: new commits, rows naming W1 in the other glossaries, whether `contracts/` was frozen.
- [ ] Update the three subagent files as in the "Subagent files" row and show Ionut the diff. **Then Ionut restarts the session** before the first agent task.
- Done when: the baseline is recorded, the subagent files are current in a new session, and anything that differs from section 1 is listed.

### WK4-1 Contracts, schema and settings (0.25 d)

#### WK4-1.a The Week 4 messages are on paper

**WK4-1.a.1** Contract drafts and fixtures. Subagent: `ionut-infra`.

- [ ] Two new schemas from the seam, in the style of `CaptureHoldApplied.schema.json`. No `additionalProperties: false`.
- [ ] `ProposalEvent`: type `ProposalExpired` and status `EXPIRED`, with the description updated. `HexWeightChanged`: `until` may be `null`, with the description updated.
- [ ] The three fixtures of the "Fixture names" row. Check each against its schema with the checker approach of Weeks 2 and 3 (short Python script, no validator library), and say so in your report.
- [ ] `topics.md`: the two new events with their key; the weight paragraph says that an expired weight is reset. `README.md`: layout lines; the open points that PR #33 and PR #37 settled are marked done. Status stays "DRAFT, not frozen".
- Verify: every schema and fixture parses. Print the fixture counts: `game.events.v1` goes from 10 to 12, `proposal.events.v1` from 7 to 8. Paste the checker output. Then `cd engine && ./mvnw -B verify`: `JsonTest.readsTheLedgerEventFixtures` reads the whole `game.events.v1` folder. **If it fails, stop and ask Ionut.**
- Done when: all files parse, each fixture matches its schema, and the engine build result is reported.

#### WK4-1.b The database and settings are ready

**WK4-1.b.1** V8 and settings. Subagent: `ionut-ledger`.

- [ ] `V8__week4_w1.sql` as in the "V8" row and `application.yml` as in the settings seam.
- Verify: `cd ledger && ./mvnw -B verify` (117 ITs). Then `make up`, and `flyway_schema_history` shows version 8 with `success` true on the existing volume.
- Done when: both pass.

### WK4-2 The join burst (0.75 d)

#### WK4-2.a 2,000 players can join in the same second

**WK4-2.a.1** The burst as a failing test. Subagent: `ionut-tests`.

- [ ] `JoinBurstIT.twoThousandJoinsInOneSecondKeepTheLedgerAlive`. It runs the built jar as a child JVM, set up as in `OutboxCrashIT`, but with its own database `burstdb`, its own consumer group and the relay on. The heap is `-Xmx315m`: 70% of 450 MiB, as in the image. The child is stopped in a `finally`.
  - It starts 2,000 joins together, each followed by one `GET /v1/players/me`, as with bots behind the gateway. A 503 or a timeout is tried again after 1 s, for at most 60 s. A 409 "has already joined" counts as joined.
  - The child gets `POINTS_ENABLED=false` and `HOUSEKEEPING_ENABLED=false`.
  - It logs the highest count of `pg_stat_activity` during the burst. At 90 or more of PostgreSQL's 100 connections, stop and report.
  - Pass: all 2,000 are joined; the child is still the same process and its log has no `OutOfMemoryError`; readiness answers `UP` during the burst; all 2,000 `PlayerJoined` are on the topic, with `published_at` set, within 60 s of the last join.
- [ ] Run it on the code **before** the fix and report what fails. During the burst, take `jcmd <pid> GC.class_histogram` of the child and report the five largest classes.
- **If the test passes before the fix, stop and report.** The cause is then not reproduced here. Ionut decides whether to reproduce it with the bots on the stack or to test something else.
- Done when: the test fails for the reported reason (out of memory, or events not published), and the histogram is in the report. The failing test is not committed on its own: it goes in with the fix.

**WK4-2.a.2** Request limit and relay connection. Subagent: `ionut-ledger`. Input: the failing test and the histogram.

- [ ] `RequestLimitFilter` and the relay's own connection, as in the "Request limit" and "Relay connection" rows.
- [ ] If the histogram shows that waiting requests themselves fill the heap (Tomcat's buffers rather than work in progress), stop and report, with `server.tomcat.max-connections` as the likely addition.
- Verify: `cd ledger && ./mvnw -B -Dit.test='JoinBurstIT,OutboxRelayIT,OutboxCrashIT' verify`. Paste the summary (8 tests) and the burst's time.
- Done when: they pass. If `JoinBurstIT` takes more than 2 minutes, stop and ask Ionut (Week 3 rule).

**WK4-2.a.3** Relay with a full pool. Subagent: `ionut-tests`.

- [ ] `OutboxRelayIT.publishesWhileEveryPoolConnectionIsTaken`: the test holds every pool connection it can get, inserts an event over its own connection, and sees it published within 5 s. The connections go back in a `finally`.
- Verify: `cd ledger && ./mvnw -B verify` (117 + 2 = 119 ITs).
- Done when: the build passes. This session has also seen `JoinBurstIT` fail without the fix, and `publishesWhileEveryPoolConnectionIsTaken` fail with the relay back on the pool, then restored the code.

### WK4-3 Suspensions take effect (0.50 d)

#### WK4-3.a A suspended player cannot capture until the suspension ends

**WK4-3.a.1** Suspension fence and status. Subagent: `ionut-ledger`.

- [ ] As in the "Suspension query" and "`status` on `/me`" rows. Version fencing and hold fencing do not change. The answer of `POST /v1/players` does not change.
- Verify: `cd ledger && ./mvnw -B verify` (119 ITs).
- Done when: the build passes.

**WK4-3.a.2** Suspension tests. Subagent: `ionut-tests`.

- [ ] `SuspensionIT`, cases by name:
  - `suspendedContributorWithTheCurrentVersionIsDropped`: two contributors; the capture is accepted with the other one.
  - `loneSuspendedContributorIsRejectedAsSanctioned`: the existing refusal with `fencedPlayers`, for both suspension levels.
  - `suspensionThatEndedBeforeEngineTsDoesNotFence`: `ends_at` is exclusive.
  - `warnAndShadowFlagDoNotFenceTheCurrentVersion`.
  - `meShowsSuspendedWhileActiveAndActiveAfterwards`.
  - `meShowsActiveForWarnAndShadowFlag`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=SuspensionIT verify` (6 tests).
- Done when: six tests pass. This session has also seen the first one fail with the suspension query removed, then restored it.

### WK4-4 Account delete (0.75 d)

#### WK4-4.a A player can delete their account

**WK4-4.a.1** Account delete. Subagent: `ionut-ledger`.

- [ ] As in the "Delete" and "After a delete" rows and the seam. The player row is locked before anything else, the same order as captures and sanctions.
- [ ] No log line contains the old handle.
- Verify: `cd ledger && ./mvnw -B verify` (125 ITs).
- Done when: the build passes.

**WK4-4.a.2** Account delete tests. Subagent: `ionut-tests`.

- [ ] `AccountDeleteIT`, cases by name:
  - `deleteReplacesTheHandleAndEmitsPlayerDeleted`: the row, the event's fields and key, no handle in the event.
  - `deleteScrubsTheStoredPlayerJoined`: the old handle is nowhere in `player` or `domain_event`.
  - `meAndASecondDeleteReturn404`.
  - `deletedPlayerCannotJoinAgain`: 409, also for a player who was suspended.
  - `freedHandleCanBeTakenByAnotherPlayer`.
  - `deletedContributorIsFenced`.
  - `deletedPlayerCannotBeProposedAgainst`: 400 for `SANCTION` and `CAPTURE_HOLD`.
  - `deleteNeedsAPlayerToken`: 401 without a token, 403 for `dev-moderator`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=AccountDeleteIT verify` (8 tests).
- Done when: eight tests pass. This session has also seen `deleteScrubsTheStoredPlayerJoined` fail with the `domain_event` update removed, then restored it.

### WK4-5 Capture hold hardening (0.50 d)

#### WK4-5.a A wrong hold can be lifted, and the limits hold under concurrency

**WK4-5.a.1** Hold release. Subagent: `ionut-ledger`.

- [ ] As in the "Release" row and the seam. Hold creation does not change.
- Verify: `cd ledger && ./mvnw -B verify` (133 ITs).
- Done when: the build passes.

**WK4-5.a.2** Hold tests. Subagent: `ionut-tests`.

- [ ] `HoldReleaseIT`, cases by name:
  - `releaseEndsTheHoldAndEmitsCaptureHoldReleased`: also checks that the proposal stays `APPLIED`.
  - `captureDuringTheHoldIsFencedAndAfterReleaseCounts`: decided by `engineTs`.
  - `secondReleaseReturns409`.
  - `finishedHoldAndOtherProposalTypesReturn409`.
  - `unknownProposalReturns404`.
  - `releaseNeedsAModerator`: 403 for a player and for `dev-mcp-proposer`.
  - `releaseDoesNotResetTheHourLimit`: a second hold within the hour is still 409.
  - `twentyConcurrentHoldsOfOnePlayerApplyOne`: different `dedupeKey`s; one 201 and nineteen 409.
- Verify: `cd ledger && ./mvnw -B -Dit.test=HoldReleaseIT verify` (8 tests).
- Done when: eight tests pass. This session has also run the concurrency test with `FOR UPDATE` removed from hold creation, then restored it. If it still passes without the lock, report that to Ionut: the test is weaker than it looks.

### WK4-6 Expiry job and lock order (0.50 d)

#### WK4-6.a Old proposals and expired weights are closed, and approvals do not deadlock

**WK4-6.a.1** Minute job and saga lock order. Subagent: `ionut-ledger`.

- [ ] As in the "Minute job", "`ProposalExpired`", "Weight reset" and "Saga lock order" rows. Each step is a public method that takes `Instant now`, so tests call it directly. The job sets one `traceparent` per run, as `PointsJob` does.
- Verify: `cd ledger && HOUSEKEEPING_ENABLED=false ./mvnw -B verify` (141 ITs). The variable keeps the job out of the old tests until WK4-6.a.2 switches it off in the shared setup.
- Done when: the build passes.

**WK4-6.a.2** Their tests. Subagent: `ionut-tests`.

- [ ] `support/LedgerIntegrationTest` sets `ledger.housekeeping.enabled` to `false`, next to the points setting.
- [ ] `HousekeepingIT`, cases by name:
  - `pendingProposalOlderThanSevenDaysExpires`: the event has the fixture's shape.
  - `youngerAndDecidedProposalsStay`.
  - `approveAfterExpiryReturns409`.
  - `expiredWeightGoesBackToOneWithItsEvents`.
  - `weightWithinFiveMinutesOfUntilStays`.
  - `expiredWeightOfOneOnlyClearsUntil`: no event, same `owner_version`.
- [ ] `RevertSagaIT.sagaAndMaskOnTheSameHexesDoNotDeadlock`: captures whose `engine_ts` order is the reverse of their h3 order. A sanction approval and a mask of the same hexes run together, 50 rounds, and both succeed every time.
- Verify: `cd ledger && ./mvnw -B verify` (141 + 7 = 148 ITs).
- Done when: the build passes. This session has also run the deadlock test without the new lock query, then restored it. If it does not fail then, report that to Ionut.

### WK4-7 Raw positions are gone after 6 h (0.25 d)

#### WK4-7.a The broker deletes positions on new and existing volumes

**WK4-7.a.1** Position retention. Subagent: `ionut-infra`.

- [ ] `init-topics.sh` and `topics.md` as in the "Topic settings" row.
- Verify, on the existing volumes:
  - `make up` twice, rc 0 both times.
  - `rpk topic describe <topic> -c` shows `retention.ms` 21600000 and `segment.ms` 600000 on all five topics.
  - The other topics keep their partitions, retention and `cleanup.policy`.
- Verify, on a throwaway topic that is deleted afterwards: `retention.ms=60000` and `segment.ms=600000`, three records, and no new ones. After 12 minutes the log start offset is 3.
- Done when: both checks pass. WK4-last writes the hand-offs to W2, W3 and W4.

### WK4-8 Docker secrets and healthchecks (0.50 d)

#### WK4-8.a No password or key is a container variable

**WK4-8.a.1** Docker secrets. Subagent: `ionut-infra`.

- [ ] Compose and `Makefile` as in the rows "Secret names", "How each service reads them", "Not a secret" and "Missing `.env` keys". `.env.example` gets a comment that these keys become Docker secrets.
- [ ] If a service needs a code change to read its secret, stop and report.
- Verify:
  - CI's check: `docker compose --env-file .env.example config -q`.
  - `make up` with Ionut's 3-line `.env` (copy it to the scratchpad first): the missing keys are added, the 3 lines are unchanged, every service is healthy. A second `make up` changes nothing in `.env`.
  - `ARENA_MCP_PORT=8092 docker compose --profile auth --profile w2 --profile w3 --profile w4 --profile w5 up -d --build --wait`: every service healthy. This also covers "compose healthchecks".
  - `docker inspect` of each container: no name of the "Secret names" row in `Config.Env`. Print names only, never values.
  - Keycloak issues a `cc-dev` token for `player1`. The agent completes a dry run (`POST :8091/v1/runs` with `dryRun` true) in `recorded` mode.
- If the machine runs low on memory with every profile up, as in Week 3, check the profiles one after the other and say so.
- Done when: every check passes.

### WK4-9 OpenAPI and the ledger README (0.50 d)

#### WK4-9.a The new endpoints are documented

**WK4-9.a.1** OpenAPI. Subagent: `ionut-infra`.

- [ ] `ledger.yaml` 0.3.0-draft: `DELETE /v1/players/me`; `POST /v1/proposals/{id}/release`; `status` as the enum `ACTIVE`, `SUSPENDED` on `PlayerMe`; the 409 after a delete; one shared 503 response with `Retry-After` on every operation.
- Verify: the file parses, 9 paths, no `planned` tag, every `$ref` resolves, every operation has `responses`.
- Done when: that output is pasted, and the responses match the tests by reading.

#### WK4-9.b A teammate can run and understand the ledger from its README

**WK4-9.b.1** Ledger README. Subagent: `ionut-ledger`. Plain English, about as long as the other service READMEs:

- [ ] What the service does, and that only it writes `gamedb`.
- [ ] Run and test commands. Every environment variable with its default, and which ones are Docker secrets.
- [ ] Endpoints with the role each needs. Topics in and out with their keys.
- [ ] How a capture is decided: dedupe, fencing (version, hold, suspension, deleted), version check, revert saga.
- [ ] Sanction levels and proposal types: what each one does when approved.
- [ ] Background work: relay, points job, minute job.
- [ ] Limits: 8 requests at once, a 4 s wait, then 503; the measured burst.
- [ ] Hazard tests H2, H3, H9, H11 with their class and how to run one.
- [ ] Privacy: what is stored, what a delete does and does not reach, how long positions live on the broker.
- Verify: every command in the README has been run as written, and every class, path and variable it names exists.
- Done when: that list is in the report, and the root `README.md` links to the file.

### WK4-last Integrate and hand over (last, this session)

- [ ] Merge `origin/main` if it moved. Then `cd ledger && ./mvnw -B verify`: 2 unit tests and 148 ITs. `make down && make up` are green.
- [ ] **Proposal checkpoint, the plan's "Done when".** Dev mode on the running stack, with fresh player IDs `ck4_<HHMM>_*` and hexes that `GET /internal/hexes` shows at version 0. `dev-mcp-proposer` files one of each, and `dev-moderator` approves those that need approval:

  | Type | Seen afterwards |
  |---|---|
  | `SANCTION` `WARN`, `SHADOW_FLAG`, `SUSPEND_24H`, `SUSPEND_7D` (four players) | `PlayerSanctioned` each. A capture with the **new** `sanctionVersion` is accepted for `WARN` and `SHADOW_FLAG` and refused `SANCTIONED` for the two suspensions. `/me` shows `SUSPENDED` for those two |
  | `CASE_DISMISSAL` | `ProposalApplied` with `dismissedCases` |
  | `CAPTURE_HOLD` | Applied at once. A capture is refused, a moderator releases the hold, the next capture counts |
  | `DETECTOR_RULE` | `GET :8084/v1/rules` shows the override (profile `w2`) |
  | `HEX_MASK` | `HexMasked`, and a capture of that hex is refused |
  | `HEX_WEIGHT` | `HexWeightChanged`, and `GET /internal/hexes` shows the weight |

  Afterwards, set the detector rule back with a second `DETECTOR_RULE` proposal that carries the default value.
- [ ] Consumer check, on a separate project with empty volumes: `make down`, then every profile up with `COMPOSE_PROJECT_NAME=cc-w1wk4`.
  - `make replay-fixtures TOPIC=game.events.v1`, then the same for `proposal.events.v1`, with the same project name.
  - Pass: every service is still healthy and running, and every `*.dlt` topic is empty. If a service fails, stop and ask Ionut: the code is another lane's.
  - Then `docker compose -p cc-w1wk4 down -v` with the same profiles, and `make up` again.
- [ ] Delete checkpoint: join, `DELETE /v1/players/me` gives 204, `/me` gives 404, a join gives 409, and `PlayerDeleted` is on `game.events.v1`.
- [ ] Burst checkpoint on the stack, with profile `w2` up: `make up-bots N=2000 BOTS_SINK=ws` without a ramp. `game-ledger` keeps its `StartedAt` and stays healthy, its log has no `OutOfMemoryError`, and unpublished `domain_event` rows return to 0. Record the bots' `joinFailures`: it is not part of the pass rule, because the bots do not retry a join. Then `make down-bots`. If this machine cannot carry 2,000 bots, say so and list the check for the demo machine.
- [ ] Push `w1/week-4` and open its PR. It lists what was verified, the new endpoints and events, V8, the five topics whose retention changes, and that the first `make up` adds missing keys to `.env`.
- [ ] Glossary complete. Every ID is under Done or Blocked. Blocked rows of Weeks 1 to 3 that are settled are closed. Hand-offs lists:
  - **W3:**
    - A suspended player's positions still count as presence in the engine, so a hex can look contested. Each capture completed by suspended players alone is refused and raises `owner_version`.
    - `PlayerSanctioned` carries `level` and `endsAt`, so the engine can ignore the player until then. The same goes for `PlayerDeleted`.
    - The burst fix, with its measured result. A join that waited 4 s now gets 503 with `Retry-After: 1`. `LedgerJoin` should try again on a 503 or a timeout; today it counts a failure and the bot plays without a player row.
    - `presence.pings.v1.cc-zone-engine.dlt` now keeps 6 h.
  - **W2:**
    - `presence.pings.dlt` and `presence.pings.v1.cc-fairplay.dlt` now keep 6 h.
    - The gateway sends the `SANCTIONED` alert for `SHADOW_FLAG` too. The app shows nothing for it, but the frame reaches the phone. It should not be sent.
    - On `PlayerDeleted`, close the player's socket.
    - To check: whether the compacted changelog of `player-windows` keeps old positions, since its segments may also roll late.
  - **W4:**
    - `arena_read.fact` keeps one res-9 cell per position for 8 days, and up to 8 KB of every dead letter for 14 days, raw position frames included. The design says raw positions 6 h and daily aggregates 30 days.
    - `presence.pings.v1.cc-query.dlt` now keeps 6 h.
    - New: the release endpoint (a console button), `ProposalExpired` and `SUSPENDED`.
    - In the root README, the lines on `LEDGER_PROPOSAL_TYPES` and match control are out of date.
    - The final report can gain rows for privacy and secrets.
  - **W5:**
    - `DELETE /v1/players/me`, for a "Delete account" button; `status` `SUSPENDED`; a 503 with `Retry-After` on join means try again.
    - The LLM keys reach the agent as Docker secrets. `.env` stays the place to set them.
- [ ] Ionut's checks, listed and not claimed:
  - Tell Abud, Fabi and Alex about the hand-offs.
  - `make up` on the demo machine, with its existing `.env` and volumes, before the rehearsals.
  - The team's freeze, two rehearsals, compliance matrix check and fix list.
- Done when: every box is ticked or listed as Ionut's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `WK4-n done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known at Day 1:
  - Resource servers in other lanes: issuer and JWKS URI apart (carried from Week 2). In compose the gateway has both; `arena-query` and `arena-mcp` have only the issuer.
  - The contracts workshop and freeze (carried from Week 1). Recommendation: mark `contracts/` v1 at the team's feature freeze.
  - The old fixtures' region `861ec2a17ffffff` is not the true parent of `891ec2a1d23ffff` (carried from Week 3). Recommendation: leave it for after the demo.
- **Not finished:** each ID, what is left, and its place in the cut order.
- **Checks for Ionut:** what you could not run here.
- **For the other lanes:** the hand-offs above, one line each.

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 4

- A moderator's approval of every proposal type and every sanction level takes effect on the running stack.
- A suspended player's captures do not count until the suspension ends, whatever version the engine sends.
- A player can delete their account. The handle is gone from `gamedb`, and the same login cannot join again.
- A moderator can end a capture hold early. Twenty concurrent holds of one player give one.
- 2,000 joins in the same second leave the ledger running within 450 MB, with every event published.
- Proposals pending for more than 7 days expire, expired weights go back to 1, and a sanction and a mask approved together do not deadlock.
- Raw positions leave the broker after 6 h plus at most about 10 minutes, on new and existing volumes.
- Compose sets no password or LLM key as a container variable, and `make up` is still one command.
- `ledger/README.md` exists and lists H2, H3, H9 and H11; `ledger.yaml` matches the endpoints.
- The 117 ITs from before this block pass unchanged. CI is green on the PR.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `ionut/GLOSSARY.md` matches the state of the branch.
