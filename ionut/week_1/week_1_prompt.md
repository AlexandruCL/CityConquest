# Prompt: Ionut's Week 1 (W1 Ledger, CityConquest)

**Status: prompt completed and checked against `IMPLEMENTATION_PLAN.md` on Day 0 (Sunday 15 November 2026). Implementation not started. Waiting for Ionut's approval.**

You are implementing Ionut's part of Week 1 (Day 1 to Day 5, Monday 16 to Friday 20 November 2026) in this repository. Follow the checklist in section 3 in order. Tick a box only after its verify command has run and passed.

Goal from the plan: *A hex flips on a phone.* Positions go phone to gateway to engine to ledger to query to phone, with simplified logic.

Done when, for this lane: *A fixture `CaptureCompleted` produces `HexCaptured` in Redpanda Console; duplicate is ignored.*

Words used in this file:

- **Ionut** is the owner. His lane is **W1 Ledger**: the `game-ledger` service, plus docker compose, Keycloak and CI as secondary duty.
- **Day n** is a working day of Week 1. Day 1 is Monday 16 November 2026.
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `C:\Users\Ionut\Desktop\sem1_an4\cebp\C-CityConquest-design.pdf`. Read it with `pdftotext -raw <pdf> <scratch file>`; page rendering is not installed.
- IDs: `WK1-4` is a task, `WK1-4.a` a subtask, `WK1-4.a.1` an agent task.

## 0. Ground rules

- **Ionut takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Ionut, with your recommendation. Nothing uses the recommendation until Ionut answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask.
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **The block ends on Day 5.** Each task carries its day budget. When a task has used its budget and is not done, stop and tell Ionut: carrying on, cutting (plan section 6) or moving it is his decision.
- **Contract first.** `contracts/` holds the schemas, fixtures and topic table. Until the team freezes v1 at the workshop, the files this prompt writes there are drafts. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Ionut, who takes it to the team. When another lane's service has not landed, work against its fixtures.
- **Only `game-ledger` writes `gamedb`.** `gamedb` sits on the `ledger-net` network, which only the ledger joins.
- **Week 1 is Week 1.** These belong to later weeks and are not built now: the sanction check and `sanctionVersion` fencing, the revert saga and `CaptureReverted`, `ResyncHex` handling, team points, proposals, sanctions, Keycloak, hazard tests H2, H3, H9, H11.
- Until Keycloak lands in Week 2, services run with `AUTH=dev`.
- No library beyond the design's stack without Ionut's approval. Approved: Spring Boot 4.1 (Web MVC, JDBC, Validation, Actuator), Spring for Apache Kafka, PostgreSQL JDBC driver, Flyway, JUnit 5, AssertJ, Testcontainers (PostgreSQL, Redpanda). No JPA: the design says JDBC.
- Nothing is installed on this machine by an agent. If a tool is missing, stop and tell Ionut.
- No secrets in git. `.env` stays out of git; `.env.example` is committed with dev values only.
- Work on branches: `w1/infra` (WK1-1, WK1-3), `w1/contracts` (WK1-2), `w1/ledger` (WK1-4 to WK1-9). One PR per branch, except `w1/ledger`, which gets two: the stub on Day 3, because W3 and W4 need it on `main`, and the rest at the end. Open a PR only after its verify commands pass. Ionut merges. `main` is the team's: a broken `main` blocks five people.
- Branch bases, in one working tree, one branch checked out at a time: `w1/contracts` starts from `main` for WK1-2.a. `w1/infra` starts from `main` for WK1-1 and WK1-3 and is merged first. Then `main` is merged into `w1/contracts` so WK1-2.b has the Makefile. `w1/ledger` starts from `w1/contracts` after WK1-2.b. Merge order into `main`: `w1/infra`, `w1/contracts`, `w1/ledger`.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Write in `ionut/` only. Other members' folders are read-only.
- **Keep `ionut/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Ionut a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.

## 1. Current state (checked on Day 0, Sunday 15 November 2026)

- The repo holds `IMPLEMENTATION_PLAN.md`, `plan/W1-ledger.md` to `plan/W5-mobile-agent.md`, `.gitignore` and `ionut/`. There is no code, no `contracts/`, no compose file, no Makefile, no CI workflow and no `ledger/` folder. Every path named in section 3 is created by the task that names it.
- `main` is at `4029e1b` and in sync with `origin` (`github.com/AlexandruCL/CityConquest`). No open branches.
- The contracts workshop (plan section 2, Day 1-2) has not been held. Ionut leads it.
- No other member's glossary exists, so there are no hand-offs to read.
- This lane's one need from others is capture commands from the W3 engine. It has not landed; its unblock is a fixture in `game.commands.v1`, which WK1-2 writes.
- Tools on this machine: Java 17.0.13 (the design requires **Java 25**), Maven 3.9.14, Docker 29.9.2 with Compose v5.6.1 (**daemon not running**), `gh` 2.103.0, `pdftotext` 4.00. **`make` is not installed.** Ionut installs JDK 25 and GNU make and starts Docker before implementation (his decision, Day 0). WK1-0 checks all three.
- No verify script exists yet. Each verify command below is created by an earlier task in this prompt.

### Values the plan and the design leave open

Ionut's decisions (all Day 0):

| Decision | Value |
|---|---|
| Day 1 | Monday 16 November 2026; workshop not held yet |
| Toolchain | Ionut installs JDK 25 and make, and starts Docker; the preflight stops if one is missing |
| Build layout and CI | Each service folder is its own Maven project with the Maven wrapper; CI is one GitHub Actions workflow; base package `cityconquest.ledger` |
| Subagents | `ionut-infra`, `ionut-ledger`, `ionut-tests`, all on Sonnet 5.5 |
| Git flow | Branches `w1/infra`, `w1/contracts`, `w1/ledger`, PRs, Ionut merges |
| Hex rows | Created on first capture with `owner_version` 0 |
| Teams | IDs `RED`, `BLUE`, `GREEN`; colours `#E53935`, `#1E88E5`, `#43A047` |
| Outbox relay | Poll every 200 ms, at most 100 events per pass, in `seq` order |
| Dev identity | With `AUTH=dev`, `Authorization: Bearer dev-<playerId>`; `player.id` is the token subject |
| Day budgets and order | As in "Plan coverage"; capture path before the players endpoints |
| `make replay-fixtures` | Ionut builds it, in the Makefile |
| Event drafts | `HexCaptured`, `CaptureRejected`, `HexOwner` with the event envelope, as in the seam below |

Smaller values this prompt fixes so that no agent has to guess. They are not in the plan or the design. **Ionut confirms them by approving this prompt**; an agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Host ports, bound to `127.0.0.1` | Redpanda Kafka `19092`, Redpanda Console `8080`, `readdb` `5433`, Redis `6379`, ledger `8081`. `gamedb` has no host port |
| Compose networks | `ledger-net`, `internal`, `public` |
| Database names and users | `gamedb`: database `gamedb`, user `ledger`. `readdb`: databases `readdb` and `agentdb`, user `cc`. Passwords come from `.env`; `.env.example` holds `dev` |
| Fixture files | `contracts/fixtures/<topic>/<key>__<name>.json`, one message per file; the text before `__` is the Kafka key |
| Ledger consumer group | `cc-ledger` (from the design), 12 platform threads |
| Ledger dead-letter topic | `game.commands.v1.cc-ledger.dlt`, 3 partitions, 14 days, after backoff 1 s, 2 s, 4 s (naming and backoff from the design) |
| `capture.id` | The command's `commandId` |
| `capture.from_team` | The command's `fromTeam`; `null` for a hex never captured |
| `capture.version` | The hex's `owner_version` after the capture |
| `player.status` on join | `ACTIVE` |
| `hex.weight` on creation | `1` |
| Outbox rows per accepted capture | Two: `HexCaptured` (key = region) and `HexOwner` (key = h3). The relay sends type `HexOwner` to `hex.owners.v1` and every other type to `game.events.v1` |
| Relay leader lock | `pg_try_advisory_lock(hashtext('cc-ledger-outbox'))` on a connection the relay keeps open |
| Zero rows from the versioned `UPDATE` | `CaptureRejected` with reason `STALE`. A masked hex cannot occur in Week 1; its reason is Week 3 work |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 2 (contracts, fixtures, stubs, shared environment, dependency map) | WK1-1, WK1-2, WK1-4 |
| `IMPLEMENTATION_PLAN.md` | Section 3, Week 1: goal, the W1 row | All |
| `IMPLEMENTATION_PLAN.md` | Sections 4, 5 and 6 | WK1-3, WK1-9, WK1-last |
| `plan/W1-ledger.md` | Whole file | All |
| `ionut/GLOSSARY.md` | Whole file | All |
| The design | §3.4 Single source of truth and consistency | WK1-6, WK1-7 |
| The design | §3.5 Event catalog, with the `CaptureCompleted` sample | WK1-1, WK1-2, WK1-6 |
| The design | §3.7 Data model, `gamedb` tables | WK1-5 |
| The design | §3.8 HTTP API outline, `game-ledger` | WK1-8, WK1-9 |
| The design | §3.13 Docker and local development | WK1-1 |
| The design | §3.14 Security basics, identity and roles | WK1-2, WK1-8 |
| Spring Boot 4.1 reference documentation | Starter names, virtual threads, Kafka listener container, Flyway | WK1-4 to WK1-8 |

## 3. Checklist

### Plan coverage

| Plan line | Days | Subtasks |
|---|---|---|
| Section 3, W1 Week 1: "Day 1-2: contracts workshop lead" and section 4 "Contracts workshop, all, Day 1-2" | 0.50 | Ionut's own; not an agent task. WK1-2 prepares it |
| Section 3, W1 Week 1: "repo layout, `make up`, compose (Redpanda, gamedb, readdb, Redis)"; section 2 item 4: "W1 delivers `make up` (Redpanda, Postgres x2, Redis) on Day 2"; section 4 "`make up`, compose, CI, W1, Day 2" | 0.50 | WK1-1.a, WK1-1.b |
| Section 2 item 1: `CaptureCompleted`, `ResyncHex`, `game.commands.v1`, `game.events.v1`, `hex.owners.v1`, region key (W1 with W3); `proposal.events.v1` and proposal payloads (W1 with W4/W5); Keycloak roles (W1) | 0.50 | WK1-2.a, WK1-2.c |
| Section 2 item 2: "`contracts/fixtures/` holds sample JSON for every message. A small `make replay-fixtures` script publishes them to Redpanda." Dependency map: "Ledger receives captures, from W3 engine, unblocked by fixtures in `game.commands.v1`" | in WK1-2 | WK1-2.b |
| Section 3, W1 Week 1: "CI build" | 0.25 | WK1-3.a |
| Section 2 item 3: "W1: ledger accepts any `CaptureCompleted` and emits `HexCaptured` (no checks yet)." | 0.25 | WK1-4.a |
| Section 3, W1 Week 1: "Flyway schema for §3.7 tables" | 0.50 | WK1-5.a |
| Section 3, W1 Week 1: "`game.commands.v1` listener (12 threads, keyed by region); `CaptureCompleted` to `UPDATE hex ... owner_version` check; ... `processed_command` dedup" | 1.00 | WK1-6.a, WK1-6.b |
| Section 3, W1 Week 1: "outbox table and relay publishing `game.events.v1` and compacted `hex.owners.v1`" | 0.50 | WK1-7.a |
| Section 3, W1 Week 1: "`POST /v1/players`, `GET /v1/players/me`" | 0.50 | WK1-8.a |
| Section 2 item 1: "OpenAPI drafts for ledger"; section 4 "OpenAPI / AsyncAPI docs, each owner for their service" | 0.25 | WK1-9.a |
| Section 3, W1 Week 1 "Done when": "A fixture `CaptureCompleted` produces `HexCaptured` in Redpanda Console; duplicate is ignored." | in WK1-last | WK1-last |
| Section 5: runs under `make up` with a healthcheck; unit tests plus Testcontainers integration test pass in CI; consumers idempotent and failing messages go to a DLT | spread | WK1-4.a, WK1-6.b, WK1-3.a |

Total: 4.75 days of tasks in a 5-day block (0.25 day slack on Day 2).

Not in this block, by the plan: structured JSON logs with `traceparent` (section 4, Week 3) and the ledger README (Week 4). `PlayerJoined` is in the design's event catalog but not in the Week 1 row; it is not built here (see Blocked in section 4).

Order:

- Day 1: WK1-0, then WK1-2.a, so the drafts exist for the workshop.
- Day 1-2: WK1-1.a, WK1-1.b, WK1-3 on `w1/infra`; its PR is merged by the end of Day 2 because all five lanes wait on `make up`. Then WK1-2.b.
- Day 3: WK1-4. The stub PR is merged the same day.
- Day 3-5: WK1-5, WK1-6, WK1-7, WK1-8, WK1-9, then WK1-last.
- No agent tasks run in parallel in this block: there is one working tree and one `ledger/target`. Each agent task starts after the one before it has passed its verify command.

### Seam: contract drafts (input of WK1-2.a.1, WK1-4.a.1, WK1-6.a.1 and the tests)

Region key: the H3 resolution-6 parent of the hex. It is the Kafka key of `game.commands.v1` and of the hex events on `game.events.v1`.

`CaptureCompleted` on `game.commands.v1`, key = region (from the design):

```json
{ "type": "CaptureCompleted", "commandId": "cap-891ec2a1d23ffff-0193c7",
  "h3": "891ec2a1d23ffff", "region": "861ec2a17ffffff", "toTeam": "BLUE",
  "fromTeam": "RED", "seenOwnerVersion": 41,
  "contributors": [ {"playerId": "pl_0417", "sanctionVersion": 0},
                    {"playerId": "pl_1102", "sanctionVersion": 0} ],
  "engineTs": "2026-12-09T18:03:30.004Z" }
```

`HexCaptured` on `game.events.v1`, key = region:

```json
{ "type": "HexCaptured", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 42,
  "captureId": "cap-891ec2a1d23ffff-0193c7",
  "h3": "891ec2a1d23ffff", "region": "861ec2a17ffffff",
  "fromTeam": "RED", "toTeam": "BLUE", "ownerVersion": 42,
  "contributors": ["pl_0417", "pl_1102"],
  "engineTs": "2026-12-09T18:03:30.004Z", "ledgerTs": "2026-12-09T18:03:30.120Z" }
```

`CaptureRejected` on `game.events.v1`, key = region:

```json
{ "type": "CaptureRejected", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 42,
  "captureId": "cap-891ec2a1d23ffff-0193c7",
  "h3": "891ec2a1d23ffff", "region": "861ec2a17ffffff",
  "reason": "STALE", "currentOwnerVersion": 42,
  "ledgerTs": "2026-12-09T18:03:30.120Z" }
```

`HexOwner` on `hex.owners.v1`, key = h3:

```json
{ "h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 42,
  "weight": 1, "masked": false }
```

In `CaptureRejected`, `aggregateVersion` and `currentOwnerVersion` are both the hex's `owner_version` at the time of the rejection. `fromTeam` is `null` for a hex never captured.

Seam for WK1-7 and WK1-8: both build on the schema of WK1-5. Before starting WK1-7, this session adds these keys to `ledger/src/main/resources/application.yml` and commits: `ledger.relay.poll-interval-ms: 200`, `ledger.relay.batch-size: 100`, `ledger.auth.mode: ${AUTH:dev}`. Neither agent edits `application.yml` or `ledger/pom.xml`.

### 3.1 Subagents

Ionut asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Ionut, re-runs the checks, writes the glossary and does WK1-0 and WK1-last. It does not implement the agent tasks itself.

Subagents for this block, in `.claude/agents/`:

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `ionut-infra` | docker compose, Makefile, GitHub Actions, contract files and fixtures | Sonnet 5.5 | new |
| `ionut-ledger` | Spring Boot code of `game-ledger`: Flyway, JDBC, Kafka listener, outbox relay, HTTP endpoints | Sonnet 5.5 | new |
| `ionut-tests` | JUnit 5 and Testcontainers tests of `game-ledger` | Sonnet 5.5 | new |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK1-1.a.1 | `ionut-infra` | Compose base and topics | `docker-compose.yml`, `.env.example`, `.gitignore`, `infra/**` | after WK1-2.a.1 |
| WK1-1.b.1 | `ionut-infra` | Makefile `up`, `down` | `Makefile` | after WK1-1.a.1 |
| WK1-2.a.1 | `ionut-infra` | Contract drafts | `contracts/README.md`, `contracts/topics.md`, `contracts/schemas/**`, `contracts/keycloak-roles.md` | first, after WK1-0 |
| WK1-2.b.1 | `ionut-infra` | Fixtures and `make replay-fixtures` | `contracts/fixtures/**`, `scripts/replay-fixtures.sh`, `Makefile` | after WK1-3.a.1 and the merge of `w1/infra` |
| WK1-3.a.1 | `ionut-infra` | CI workflow | `.github/workflows/build.yml` | after WK1-1.b.1 |
| WK1-4.a.1 | `ionut-ledger` | Ledger project, stub listener, image, compose service | `ledger/**` except `ledger/src/test/**`; the `game-ledger` service block in `docker-compose.yml` | after WK1-2.b.1 |
| WK1-5.a.1 | `ionut-ledger` | Flyway schema and team seed | `ledger/src/main/resources/db/migration/**`, `ledger/pom.xml`, `ledger/src/main/resources/application.yml` | after WK1-4.a.1 |
| WK1-6.a.1 | `ionut-ledger` | Capture transaction and listener | `ledger/src/main/java/cityconquest/ledger/capture/**`, `ledger/src/main/java/cityconquest/ledger/outbox/OutboxWriter.java`, `ledger/src/main/java/cityconquest/ledger/kafka/**` | after WK1-5.a.1 |
| WK1-6.b.1 | `ionut-tests` | Capture flow tests | `ledger/src/test/java/cityconquest/ledger/capture/**`, `ledger/src/test/java/cityconquest/ledger/support/**` | after WK1-6.a.1 |
| WK1-7.a.1 | `ionut-ledger` | Outbox relay | `ledger/src/main/java/cityconquest/ledger/outbox/**` except `OutboxWriter.java` | after WK1-6.b.1 |
| WK1-7.a.2 | `ionut-tests` | Relay tests | `ledger/src/test/java/cityconquest/ledger/outbox/**` | after WK1-7.a.1 |
| WK1-8.a.1 | `ionut-ledger` | Players endpoints and dev identity | `ledger/src/main/java/cityconquest/ledger/player/**`, `ledger/src/main/java/cityconquest/ledger/auth/**` | after WK1-7.a.2 |
| WK1-8.a.2 | `ionut-tests` | Players tests | `ledger/src/test/java/cityconquest/ledger/player/**` | after WK1-8.a.1 |
| WK1-9.a.1 | `ionut-infra` | OpenAPI draft for the ledger | `contracts/openapi/ledger.yaml` | after WK1-8.a.2 |

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus the seam above when the task names it. The subagent's own file holds its scope, documents and rules.
- If the Agent tool does not list one of these subagents, stop and ask Ionut to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Ionut. A new subagent is his decision.
- One agent task runs at a time. If a task turns out to need a file outside its list, the agent stops and reports.
- Re-run each verify command yourself before you tick the box, and for a rule that matters check that the test fails when the rule is broken. Agent reports are evidence, not proof.
- When an agent lists a Blocked question, ask Ionut, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.

### WK1-0 Preflight (first, this session)

- [ ] `git status`, `git branch --show-current`, `git pull`. List local changes; do not touch them.
- [ ] Toolchain: `java -version` reports 25, `make --version` runs, `docker info` answers, `docker compose version` runs. If one fails, stop and tell Ionut. Do not install anything.
- [ ] Baseline: there is no test, lint or build script yet. Record that as the baseline.
- [ ] Re-check section 1: other members' `GLOSSARY.md` files (Hand-offs, Changes), new files on `main`, whether `contracts/` now exists from the workshop. If the workshop has frozen a schema that differs from the seam above, stop and ask Ionut.
- [ ] `ionut/GLOSSARY.md` exists and holds the Day 0 decisions.
- Done when: the toolchain answers are recorded and anything that differs from section 1 is listed.

### WK1-1 Repo layout, compose, `make up` (0.50 d, due end of Day 2, branch `w1/infra`)

#### WK1-1.a The shared environment starts and is healthy

**WK1-1.a.1** Compose base and topics. Subagent: `ionut-infra`. Files: `docker-compose.yml`, `.env.example`, `.gitignore`, `infra/**`.

- [ ] `docker-compose.yml` with services `redpanda`, `redpanda-init`, `redpanda-console`, `gamedb`, `readdb`, `redis`, and networks `ledger-net`, `internal`, `public`.
- [ ] `redpanda`: image `redpandadata/redpanda` pinned to the current stable tag (look it up; record the tag in your report), started with `--smp 1 --memory 1G`, memory limit 1.4 GB, healthcheck `rpk cluster health`, network `internal`, Kafka reachable inside as `redpanda:9092` and from the host as `127.0.0.1:19092`.
- [ ] `redpanda-console`: pinned current stable tag, networks `internal` and `public`, host port `127.0.0.1:8080`.
- [ ] `gamedb`: `postgres:17`, network `ledger-net` only, no host port, memory limit 300 MB, healthcheck `pg_isready`, database `gamedb`, user `ledger`, password `${GAMEDB_PASSWORD}`.
- [ ] `readdb`: `postgres:17`, network `internal`, host port `127.0.0.1:5433`, memory limit 300 MB, healthcheck `pg_isready`, user `cc`, password `${READDB_PASSWORD}`, databases `readdb` and `agentdb` (the second created by `infra/readdb/init/01-agentdb.sql`).
- [ ] `redis`: `redis:7-alpine`, network `internal`, host port `127.0.0.1:6379`, memory limit 128 MB, healthcheck `redis-cli ping`.
- [ ] `redpanda-init` runs once after `redpanda` is healthy and creates these topics with `rpk topic create`, skipping the ones that exist: `presence.pings.v1` (24 partitions, 6 h), `presence.pings.dlt` (3, 14 d), `hex.progress.v1` (12, 1 h), `game.commands.v1` (12, 3 d), `game.events.v1` (12, 30 d), `hex.owners.v1` (12, compacted), `fairplay.signals.v1` (6, 30 d), `proposal.events.v1` (3, 90 d), `game.commands.v1.cc-ledger.dlt` (3, 14 d).
- [ ] `.env.example` with `GAMEDB_PASSWORD=dev`, `READDB_PASSWORD=dev`, `AUTH=dev`. `.gitignore` gains `.env` and `target/`.
- Verify: `cp -n .env.example .env; docker compose config -q && docker compose up -d --wait && docker compose ps && docker compose exec -T redpanda rpk topic list`. Paste the `ps` health column and the topic list.
- Done when: every service is `healthy` (the init container has exited 0) and the nine topics exist with the partition counts above.

#### WK1-1.b One command starts it

**WK1-1.b.1** Makefile. Subagent: `ionut-infra`. Files: `Makefile`.

- [ ] Target `up`: creates `.env` from `.env.example` when `.env` is missing, then `docker compose up -d --build --wait`.
- [ ] Target `down`: `docker compose down`. It keeps volumes.
- [ ] Both targets are `.PHONY`. Recipes use POSIX `sh` only, so they run under Git Bash on Windows and on Linux in CI.
- Verify: `make down && make up && docker compose ps`. Paste the health column.
- Done when: `make up` on a machine with no `.env` ends with every service healthy.

### WK1-2 Contract drafts and fixtures (0.50 d, Day 1-2, branch `w1/contracts`; WK1-2.a before WK1-1, WK1-2.b after `w1/infra` is merged)

#### WK1-2.a The drafts W1 owns are on paper for the workshop

**WK1-2.a.1** Contract drafts. Subagent: `ionut-infra`. Files: `contracts/README.md`, `contracts/topics.md`, `contracts/schemas/**`, `contracts/keycloak-roles.md`.

- [ ] `contracts/schemas/CaptureCompleted.schema.json`, `HexCaptured.schema.json`, `CaptureRejected.schema.json`, `HexOwner.schema.json`: JSON Schema draft 2020-12, written from the four JSON blocks of the seam. All fields required. `fromTeam` allows `null`. Team fields are the enum `RED`, `BLUE`, `GREEN`. `reason` is the enum with the single value `STALE`. Timestamps are `date-time` strings in UTC.
- [ ] `contracts/topics.md`: the topic table of the design §3.5 (topic, messages, producer, key, partitions, retention, consumer groups), plus the region key definition: the H3 resolution-6 parent of the hex.
- [ ] `contracts/keycloak-roles.md`: realm `cityconquest`; roles `PLAYER`, `MODERATOR`, `ADMIN`; until Week 2, `AUTH=dev` with `Authorization: Bearer dev-<playerId>`.
- [ ] `contracts/README.md`: status line "DRAFT, not frozen"; the folder layout; the fixture file naming; the freeze rule from plan section 2 item 1 (changes after the freeze go through a PR labelled `contract-change` that all affected owners approve). It lists as open for the workshop: `ResyncHex`, `proposal.events.v1` and the proposal payloads.
- Verify: `python -c "import json,glob; [json.load(open(f)) for f in glob.glob('contracts/schemas/*.json')]; print(len(glob.glob('contracts/schemas/*.json')), 'schemas parse')"`. Paste the line.
- Done when: four schemas parse and `contracts/README.md` says the folder is a draft.

#### WK1-2.b Fixtures can be replayed into Redpanda

**WK1-2.b.1** Fixtures and `make replay-fixtures`. Subagent: `ionut-infra`. Files: `contracts/fixtures/**`, `scripts/replay-fixtures.sh`, `Makefile`.

- [ ] `contracts/fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-first.json`: the seam's `CaptureCompleted` with `commandId` `cap-891ec2a1d23ffff-000001`, `fromTeam` `null`, `seenOwnerVersion` `0`, `toTeam` `BLUE`. This is the first capture of a hex that has no row yet.
- [ ] `contracts/fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-stale.json`: same hex, `commandId` `cap-891ec2a1d23ffff-000002`, `fromTeam` `null`, `seenOwnerVersion` `0`, `toTeam` `RED`. Replayed after the first, it is stale.
- [ ] `contracts/fixtures/game.events.v1/861ec2a17ffffff__hex-captured.json` and `861ec2a17ffffff__capture-rejected.json`: what the ledger emits for the two commands above (`ownerVersion` 1; rejection with `currentOwnerVersion` 1).
- [ ] `contracts/fixtures/hex.owners.v1/891ec2a1d23ffff__hex-owner.json`: owner `BLUE`, `ownerVersion` 1, `weight` 1, `masked` false.
- [ ] Each fixture has exactly the fields its schema requires, with matching types and enum values. No validator is installed here, so check this by reading both files and say so in your report.
- [ ] `scripts/replay-fixtures.sh`: for each file under `contracts/fixtures/<topic>/`, in name order, publishes the file's content as one message to `<topic>` with the key taken from the file name before `__`, using `docker compose exec -T redpanda rpk topic produce`. JSON is sent on one line. With one argument it replays only that topic's folder; with none, every folder. It prints one line per message and exits non-zero if a produce fails.
- [ ] Makefile target `replay-fixtures` runs the script and passes `TOPIC` through: `make replay-fixtures TOPIC=game.commands.v1` replays one topic, `make replay-fixtures` all of them. `.PHONY`.
- Verify: `make up && make replay-fixtures TOPIC=game.commands.v1 && docker compose exec -T redpanda rpk topic consume game.commands.v1 -n 2 -f '%k %v\n'`. Paste the two lines.
- Done when: the two commands are on `game.commands.v1` with key `861ec2a17ffffff`.

#### WK1-2.c The workshop (Ionut's own; do not mark it done)

- [ ] Ionut leads the workshop and takes these to the team: the four drafts of the seam; team IDs `RED`, `BLUE`, `GREEN`; hex rows created on first capture, so the engine sends `seenOwnerVersion` 0 and `fromTeam` `null` for a hex never captured (W3 must agree); the dev bearer format; the fixture file naming; Maven per service and GitHub Actions; `ResyncHex`, `proposal.events.v1` and proposal payloads, which have no draft yet.
- [ ] After the freeze, this session updates `contracts/README.md` to "v1 frozen on <date>" and applies the team's changes to schemas and fixtures. Each change gets a Changes line in the glossary.

### WK1-3 CI build (0.25 d, Day 2, branch `w1/infra`)

#### WK1-3.a Every push builds

**WK1-3.a.1** CI workflow. Subagent: `ionut-infra`. Files: `.github/workflows/build.yml`.

- [ ] Triggers: `push` and `pull_request`. Runner `ubuntu-latest`. JDK 25 (Temurin) with Maven cache.
- [ ] Step 1: `cp .env.example .env && docker compose config -q`.
- [ ] Step 2: for each top-level folder that holds a `pom.xml`, run `./mvnw -B verify` in it. With no such folder the step prints "no Maven projects yet" and passes.
- [ ] Action versions pinned to a major version tag.
- Verify: after the push, `gh run list --workflow build.yml --limit 1`. Paste the line.
- Done when: the run for the `w1/infra` branch is green.

### WK1-4 Ledger stub (0.25 d, Day 3, branch `w1/ledger`, first PR)

#### WK1-4.a The stub accepts any `CaptureCompleted` and emits `HexCaptured`

**WK1-4.a.1** Ledger project, stub listener, image, compose service. Subagent: `ionut-ledger`. Files: `ledger/**` except `ledger/src/test/**`; the `game-ledger` service block in `docker-compose.yml`.

- [ ] Maven project in `ledger/` with the Maven wrapper, Java 25, Spring Boot 4.1 (latest 4.1.x; record the version), `groupId` `cityconquest`, `artifactId` `game-ledger`, base package `cityconquest.ledger`. Dependencies: Web MVC, JDBC, Validation, Actuator, Spring for Apache Kafka, PostgreSQL driver, Flyway with its PostgreSQL module; test scope: Spring Boot test, Spring Kafka test, Testcontainers for PostgreSQL and Redpanda. Look up the exact Boot 4.1 starter coordinates in the reference documentation. Surefire runs `*Test`, Failsafe runs `*IT` in `verify`.
- [ ] `application.yml`: port 8081; HTTP on virtual threads; datasource and Kafka bootstrap from environment variables `GAMEDB_URL`, `GAMEDB_USER`, `GAMEDB_PASSWORD`, `KAFKA_BOOTSTRAP`; readiness and liveness probes exposed.
- [ ] Listener class `cityconquest.ledger.kafka.CommandListener` on `game.commands.v1`, group `cc-ledger`, concurrency 12 on **platform** threads. Check in the Boot documentation whether enabling virtual threads also moves Kafka listener containers to virtual threads; if it does, set a platform-thread executor on the container factory.
- [ ] Stub behaviour: for each `CaptureCompleted`, send one `HexCaptured` to `game.events.v1` with key = `region`, `ownerVersion` and `aggregateVersion` = `seenOwnerVersion` + 1, `contributors` as the list of player IDs, a new `eventId`. No database access, no checks. Messages of another `type` are logged and skipped.
- [ ] `ledger/Dockerfile`: two stages, build with the wrapper on a JDK 25 image, run on a JRE 25 image.
- [ ] `docker-compose.yml`: service `game-ledger`, build `./ledger`, networks `ledger-net`, `internal`, `public`, host port `127.0.0.1:8081`, memory limit 450 MB, `AUTH` from `.env`, depends on healthy `gamedb` and `redpanda`, healthcheck on `/actuator/health/readiness`. Check which HTTP client the runtime image has before writing the healthcheck command.
- Verify: `cd ledger && ./mvnw -B -q verify && cd .. && docker compose down -v && make up && make replay-fixtures TOPIC=game.commands.v1 && docker compose exec -T redpanda rpk topic consume game.events.v1 -n 2 -f '%k %v\n'`. Paste the two lines. Only the commands topic is replayed, so every message on `game.events.v1` comes from the ledger.
- Done when: `make up` shows `game-ledger` healthy and, starting from empty volumes, each of the two replayed commands yields one `HexCaptured` with key `861ec2a17ffffff`.

- [ ] This session: push `w1/ledger`, open the stub PR, tell Ionut it is the Day 3 hand-off. Add a Hand-offs line when it is merged.

### WK1-5 Flyway schema for §3.7 tables (0.50 d, branch `w1/ledger`)

#### WK1-5.a `gamedb` has the design's tables and three teams

**WK1-5.a.1** Flyway schema and team seed. Subagent: `ionut-ledger`. Files: `ledger/src/main/resources/db/migration/**`, `ledger/pom.xml`, `ledger/src/main/resources/application.yml`.

- [ ] `V1__schema.sql` creates the tables of the design §3.7 with the columns listed there: `team`, `player`, `hex`, `capture`, `team_points`, `sanction`, `capture_hold`, `season`, `bonus_event`, `proposal`, `domain_event` (the outbox), `processed_command`.
- [ ] Types: IDs and enum-like columns are `text`; timestamps `timestamptz`; `contributors`, `payload`, `evidence`, `hexes` are `jsonb`; versions and `seq` are `bigint`; `domain_event.seq` is a `bigserial` primary key.
- [ ] Constraints from the design: `hex.h3` primary key; `player.team_id` and `capture.h3` foreign keys; `proposal.dedupe_key` unique; `processed_command.command_id` primary key; `domain_event.event_id` unique; `team_points` primary key (`season_id`, `team_id`, `minute`); `capture.status` limited to `ACCEPTED`, `REVERTED`; `sanction.level` limited to `WARN`, `SHADOW_FLAG`, `SUSPEND_24H`, `SUSPEND_7D`.
- [ ] Defaults: `hex.owner_version` 0, `hex.weight` 1, `hex.masked` false, `player.sanction_version` 0, `player.status` `ACTIVE`. `hex.owner_team` and `domain_event.published_at` are nullable.
- [ ] Partial index on `domain_event (seq) WHERE published_at IS NULL`.
- [ ] `V2__seed_teams.sql`: `RED` `#E53935`, `BLUE` `#1E88E5`, `GREEN` `#43A047`, with names `Red`, `Blue`, `Green`.
- [ ] Flyway runs at start-up against `gamedb`.
- Verify: `make up && docker compose exec -T gamedb psql -U ledger -d gamedb -c '\dt' -c 'select id, colour from team order by id'`. Paste the table count and the three rows.
- Done when: twelve tables plus Flyway's history table exist and `team` has exactly three rows.

### WK1-6 Command listener and capture transaction (1.00 d, branch `w1/ledger`)

#### WK1-6.a A `CaptureCompleted` is applied once, in one transaction

**WK1-6.a.1** Capture transaction and listener. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/capture/**`, `ledger/src/main/java/cityconquest/ledger/outbox/OutboxWriter.java`, `ledger/src/main/java/cityconquest/ledger/kafka/**`.

- [ ] The listener of WK1-4 stops sending directly. It parses the message and calls the capture service. Offsets are committed only after the transaction commits.
- [ ] The capture service runs these steps in one database transaction, with `JdbcClient`:
  1. `INSERT INTO processed_command (command_id) VALUES (?) ON CONFLICT DO NOTHING`. Zero rows means a duplicate: return without any other write.
  2. `INSERT INTO hex (h3) VALUES (?) ON CONFLICT DO NOTHING` (the row starts with `owner_version` 0).
  3. `UPDATE hex SET owner_team = ?, owner_version = owner_version + 1, captured_at = now() WHERE h3 = ? AND owner_version = ? AND masked = false`, with `seenOwnerVersion`.
  4. One row updated: insert `capture` (`id` = `commandId`, `from_team` = the command's `fromTeam`, `status` `ACCEPTED`, `version` = the new `owner_version`), then write two outbox rows through `OutboxWriter`: `HexCaptured` (key = region) and `HexOwner` (key = h3), both with `aggregate_id` = h3 and `aggregate_version` = the new `owner_version`.
  5. Zero rows updated: write one outbox row `CaptureRejected` with `reason` `STALE`, `aggregate_version` and `currentOwnerVersion` = the hex's current `owner_version`. No `capture` row.
- [ ] `OutboxWriter.append(type, key, aggregateId, aggregateVersion, payload)` inserts into `domain_event` with a new `event_id`, inside the caller's transaction. Payloads follow the seam.
- [ ] No sanction check, no `ResyncHex`, no `AwardTeamPoints`: a message with another `type` is logged and skipped.
- [ ] Error handling: a message that cannot be parsed or fails is retried with backoff 1 s, 2 s, 4 s and then published to `game.commands.v1.cc-ledger.dlt`; consumption continues.
- Verify: `cd ledger && ./mvnw -B -q verify`. Paste the summary line.
- Done when: the build passes and the stub's direct send is gone (`grep -n "KafkaTemplate" ledger/src/main/java/cityconquest/ledger/kafka/CommandListener.java` returns nothing).

#### WK1-6.b The rules are proved by tests

**WK1-6.b.1** Capture flow tests. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/capture/**`, `ledger/src/test/java/cityconquest/ledger/support/**`.

- [ ] `support/`: one shared Testcontainers setup with `postgres:17` and Redpanda, started once per test run, and a helper that reads a fixture from `contracts/fixtures/`.
- [ ] `CaptureFlowIT`, cases by name:
  - `firstCaptureCreatesHexAndWritesHexCapturedAndHexOwner`: the `capture-completed-first` fixture gives hex `owner_team` `BLUE`, `owner_version` 1, one `capture` row `ACCEPTED`, and outbox rows `HexCaptured` and `HexOwner` whose payloads equal the event fixtures apart from `eventId` and `ledgerTs`.
  - `duplicateCommandIsIgnored`: the same command twice gives one `capture` row, `owner_version` 1 and no extra outbox row.
  - `staleVersionIsRejected`: the `capture-completed-stale` fixture after the first gives no second `capture` row, the owner still `BLUE`, and one `CaptureRejected` with `reason` `STALE` and `currentOwnerVersion` 1.
  - `secondCaptureWithSeenVersionOneFlipsOwner`: a command with `seenOwnerVersion` 1 and `toTeam` `RED` gives `owner_version` 2 and `from_team` `BLUE`.
  - `concurrentCapturesOfOneVersionAcceptExactlyOne`: two different commands for the same hex and version, run on two threads, give one `ACCEPTED` capture and one `CaptureRejected`.
  - `malformedMessageGoesToDltAndConsumptionContinues`: a message that is not JSON lands on `game.commands.v1.cc-ledger.dlt`, and a valid command sent after it is applied.
- Verify: `cd ledger && ./mvnw -B -q -Dit.test=CaptureFlowIT verify`. Paste the summary line.
- Done when: six tests pass, and `duplicateCommandIsIgnored` fails when step 1 of the transaction is removed (this session checks that and restores the code).

### WK1-7 Outbox relay (0.50 d, branch `w1/ledger`)

#### WK1-7.a Outbox rows reach Redpanda in order, from one leader

**WK1-7.a.1** Outbox relay. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/outbox/**` except `OutboxWriter.java`.

- [ ] The relay takes `pg_try_advisory_lock(hashtext('cc-ledger-outbox'))` on a connection it keeps open. Without the lock it publishes nothing and tries again on the next poll.
- [ ] Every `ledger.relay.poll-interval-ms` (200) it reads at most `ledger.relay.batch-size` (100) rows `WHERE published_at IS NULL ORDER BY seq`.
- [ ] Each row is sent with its `key` and `payload`: type `HexOwner` to `hex.owners.v1`, every other type to `game.events.v1`. The relay waits for the broker's acknowledgement, then sets `published_at`. Rows go out in `seq` order; on a failed send the pass stops and the row is retried on the next poll.
- [ ] Producer settings: `acks=all`, idempotence on.
- [ ] The relay runs on its own thread, not on a listener thread.
- Verify: `cd ledger && ./mvnw -B -q verify`. Paste the summary line.
- Done when: the build passes.

**WK1-7.a.2** Relay tests. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/outbox/**`.

- [ ] `OutboxRelayIT`, cases by name:
  - `publishesEventsInSeqOrderAndMarksThemPublished`: 250 outbox rows of one key arrive on `game.events.v1` in `seq` order and all get `published_at`.
  - `routesHexOwnerToCompactedTopicKeyedByHex`: a `HexOwner` row lands on `hex.owners.v1` with key = h3 and not on `game.events.v1`.
  - `onlyTheLockHolderPublishes`: with the advisory lock held by another connection, nothing is published; after it is released, the rows are published once.
  - `fixtureCaptureReachesTopicsEndToEnd`: the `capture-completed-first` fixture sent to `game.commands.v1` yields one `HexCaptured` on `game.events.v1` and one `HexOwner` on `hex.owners.v1`; sent again, no further message arrives within 2 s.
- Verify: `cd ledger && ./mvnw -B -q -Dit.test=OutboxRelayIT verify`. Paste the summary line.
- Done when: four tests pass.

### WK1-8 Players endpoints (0.50 d, branch `w1/ledger`)

#### WK1-8.a A player joins a team and reads their profile

**WK1-8.a.1** Players endpoints and dev identity. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/player/**`, `ledger/src/main/java/cityconquest/ledger/auth/**`.

- [ ] `auth/`: with `ledger.auth.mode` = `dev`, a request must carry `Authorization: Bearer dev-<playerId>`; the caller is `<playerId>`. A missing header, another scheme, a token without the `dev-` prefix or an empty ID gives 401. With any other mode the application refuses to start, with the message "Only AUTH=dev is supported until Keycloak lands in Week 2".
- [ ] `POST /v1/players`, body `{ "handle": "...", "teamId": "RED" }`: creates the player with `id` = the caller, `status` `ACTIVE`, `sanction_version` 0, `joined_at` now. Returns 201 with the player. Blank `handle` or a `teamId` that is not a row of `team` gives 400. A caller who already has a player row gives 409.
- [ ] `GET /v1/players/me`: returns 200 with `id`, `handle`, `teamId`, `status`, `sanctionVersion`, `joinedAt`. A caller without a player row gets 404.
- [ ] Errors are returned as `application/problem+json`.
- [ ] The Actuator health endpoints need no `Authorization` header.
- Verify: `cd ledger && ./mvnw -B -q verify`. Paste the summary line.
- Done when: the build passes.

**WK1-8.a.2** Players tests. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/player/**`.

- [ ] `PlayersIT`, cases by name: `joinCreatesPlayerAndReturns201`, `meReturnsTheCallersProfile`, `meWithoutPlayerRowReturns404`, `joinTwiceReturns409`, `joinWithUnknownTeamReturns400`, `joinWithBlankHandleReturns400`, `missingAuthorizationReturns401`, `tokenWithoutDevPrefixReturns401`, `healthNeedsNoAuthorization`.
- Verify: `cd ledger && ./mvnw -B -q -Dit.test=PlayersIT verify`. Paste the summary line.
- Done when: nine tests pass.

### WK1-9 OpenAPI draft for the ledger (0.25 d, branch `w1/ledger`)

#### WK1-9.a The Week 1 endpoints are documented

**WK1-9.a.1** OpenAPI draft. Subagent: `ionut-infra`. Files: `contracts/openapi/ledger.yaml`.

- [ ] OpenAPI 3.1, server `http://localhost:8081`. Paths `POST /v1/players` and `GET /v1/players/me` with the request, the responses 200, 201, 400, 401, 404, 409 as built in WK1-8, the problem+json schema and the bearer security scheme with the dev format described.
- [ ] The other ledger paths of the design §3.8 (`POST /v1/matches/{id}/start`, `POST /v1/matches/{id}/stop`, `POST /v1/proposals`, `POST /v1/proposals/{id}/approve`, `POST /v1/proposals/{id}/reject`, `GET /internal/hexes/{h3}`) are listed with a summary and the tag `planned`, without schemas.
- Verify: `python -c "import yaml; d=yaml.safe_load(open('contracts/openapi/ledger.yaml')); print(d['openapi'], len(d['paths']), 'paths')"`. If PyYAML is missing on this machine, say so and report what you checked by reading the file.
- Done when: the file parses and the two built paths match the responses of `PlayersIT`.

### WK1-last Integrate and hand over (last, this session)

- [ ] `w1/infra`, `w1/contracts` and `w1/ledger` merged into a local throwaway branch; on it `cd ledger && ./mvnw -B verify` and `make down && make up` are green.
- [ ] The checkpoint, on that branch, from empty volumes for both Redpanda and `gamedb`: `docker compose down -v && make up && make replay-fixtures TOPIC=game.commands.v1`. Then `docker compose exec -T redpanda rpk topic consume game.events.v1 -n 2 -f '%k %v\n'` shows one `HexCaptured` and one `CaptureRejected`, and `rpk topic consume hex.owners.v1 -n 1` shows one `HexOwner`. Only the commands topic is replayed, so these messages come from the ledger.
- [ ] Duplicate ignored: `make replay-fixtures TOPIC=game.commands.v1` a second time, wait 2 s, then in `gamedb` `select count(*) from capture` is still 1 and `select count(*) from domain_event` is still 3.
- [ ] Push each branch and open its PR, in this order: `w1/infra`, `w1/contracts`, `w1/ledger` (stub PR on Day 3, final PR at the end). Each PR lists what was verified.
- [ ] Glossary complete: every ID of this prompt is under Done or Blocked, and Hand-offs lists `make up`, `make replay-fixtures`, the topics, the host ports, the stub and then the real ledger, the dev bearer format, `contracts/openapi/ledger.yaml`.
- [ ] Ionut's checks, listed and not claimed: the `HexCaptured` message is visible in Redpanda Console at `http://localhost:8080` under `game.events.v1`; the Friday demo with the other lanes ("A hex flips on a phone") runs on `make up`.
- Done when: every box is ticked or listed as Ionut's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `WK1-n done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known at Day 0:
  - `ResyncHex` has no fields in the design. Recommendation: `type`, `commandId`, `h3`, `region`; agree with W3 at the workshop. Not needed before Week 3.
  - `proposal.events.v1` and the proposal payloads have no draft. Recommendation: draft them at the workshop with W4 and W5 from the design §3.9. Not needed before Week 2.
  - Handle rules (length, uniqueness) are not in the design. Recommendation: 3 to 20 characters, unique. Until Ionut answers, only "not blank" is enforced.
  - `PlayerJoined` is in the design's event catalog but not in the Week 1 plan row. Recommendation: emit it from `POST /v1/players` in Week 2, when W4's player read models exist.
- **Not finished on Day 5:** each ID, what is left, and its place in the cut order.
- **Checks for Ionut:** what you could not run here.
- **For the Friday demo:** what the other lanes should know before integrating.

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 1

- `make up` on a clean machine ends with Redpanda, `gamedb`, `readdb`, Redis and `game-ledger` healthy, and it was on `main` by the end of Day 2.
- `contracts/` holds the four schemas, the topic table, the Keycloak roles and the fixtures, in the state the workshop left them.
- CI is green on `main`.
- A fixture `CaptureCompleted` produces `HexCaptured` in Redpanda Console; a duplicate is ignored.
- `POST /v1/players` and `GET /v1/players/me` work with `AUTH=dev` and are in `contracts/openapi/ledger.yaml`.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `ionut/GLOSSARY.md` matches the state of the branches.
