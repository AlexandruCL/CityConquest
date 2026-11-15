# Glossary: Ionut (W1, Ledger)

Day 1: Monday 16 November 2026 (Day 0 is Sunday 15 November 2026, when the Week 1 prompt was written)

## Done
| ID | What | Verify summary | Commit | Day |
|---|---|---|---|---|
| WK1-0 | Preflight | `java -version` → 25.0.5 (with `JAVA_HOME` set to JDK 25); `make --version` → 4.4.1; `docker info` → 29.9.2; `docker compose version` → v5.6.1. `main` in sync with `origin`, no `contracts/`, no other glossary, no build or test script (baseline) | `6848c03` | 0 |
| WK1-2.a | Contract drafts: four schemas, `topics.md`, `keycloak-roles.md`, `README.md` (DRAFT, not frozen) | `python -c "import json,glob; ..."` → `4 schemas parse` | `c023db2` | 0 |
| WK1-1.a | Compose base: Redpanda `v26.2.7`, Console `v3.14.0`, `gamedb`, `readdb` (+ `agentdb`), Redis, nine topics | `docker compose down -v; docker compose up -d --wait` twice → rc=0, rc=0; five services `healthy`, `redpanda-init` `Exited (0)`; `rpk topic list` → 9 topics, partitions 24/3/12/12/12/12/6/3/3 as specified; `hex.owners.v1` `cleanup.policy=compact` | `94fbd58` | 0 |
| WK1-1.b | Makefile `up`, `down` | With no `.env`: `make down; make up` → rc=0, `.env` equals `.env.example`, five services `healthy`, `redpanda-init` `Exited (0)`; `make up` on the running stack → rc=0 | `fb3d891` | 0 |
| WK1-3.a | CI workflow `build` (push and pull_request, JDK 25 Temurin, compose config, `./mvnw -B verify` per Maven folder) | `gh run list --workflow build.yml --limit 1` → `completed success ... w1/infra push 43661158755 21s`. The first run (43661076233) failed: `cache: maven` needs a `pom.xml`; fixed in `30fc420` | `ec0ee3a`, `30fc420` | 0 |
| WK1-2.b | Five fixtures, `scripts/replay-fixtures.sh`, `make replay-fixtures` | From `down -v`: `make up && make replay-fixtures TOPIC=game.commands.v1 && rpk topic consume game.commands.v1 -n 2` → two `CaptureCompleted` lines with key `861ec2a17ffffff` (`...-000001` then `...-000002`); a missing topic folder → rc=2; every fixture has exactly its schema's fields (checked by script) | `dc7823c` | 0 |
| WK1-4.a | Ledger stub: Maven project (Spring Boot 4.1.2, Java 25), `CommandListener` (group `cc-ledger`, 12 platform threads), image, `game-ledger` compose service | `./mvnw -B -q verify` → rc=0 (no tests yet); from `down -v`: `make up` → rc=0 twice, `game-ledger` `healthy`; replay of `game.commands.v1` → two `HexCaptured` on `game.events.v1` with key `861ec2a17ffffff`, `ownerVersion` 1 | `89e14df` | 0 |
| WK1-5.a | Flyway `V1__schema.sql` (twelve §3.7 tables) and `V2__seed_teams.sql` | From `down -v`: `make up` → rc=0; `\dt` → 13 tables (12 + `flyway_schema_history`); `select id, colour from team` → `BLUE #1E88E5`, `GREEN #43A047`, `RED #E53935`; `./mvnw -B -q verify` → rc=0 | `377a239` | 0 |
| WK1-6.a | Capture transaction (`CaptureService`), `OutboxWriter`, listener with retry 1 s, 2 s, 4 s and dead-letter topic | `./mvnw -B -q verify` → rc=0; `grep -n KafkaTemplate .../CommandListener.java` → no match; from `down -v`, fixtures replayed twice: `hex` BLUE version 1, one `capture` `ACCEPTED`, `domain_event` = `HexCaptured`, `HexOwner`, `CaptureRejected` (`STALE`, 1), `processed_command` = 2 | `281cb8a` | 0 |
| WK1-6.b | `CaptureFlowIT` (six cases) and the shared Testcontainers setup in `support/` | `./mvnw -B -Dit.test=CaptureFlowIT verify` → `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS`. Mutation check: with step 1 (dedup insert) removed → `Tests run: 6, Failures: 1`, failing case `duplicateCommandIsIgnored`; code restored | `044e220` | 0 |
| WK1-7.a.1 | Outbox relay (`OutboxRelay`: advisory lock, 200 ms poll, 100 rows, `acks=all`, idempotent producer, own thread) | `./mvnw -B verify` → `Tests run: 6, Failures: 0` (`CaptureFlowIT`), `BUILD SUCCESS`; from `down -v`, replay: `game.events.v1` → `HexCaptured`, `CaptureRejected` (key `861ec2a17ffffff`); `hex.owners.v1` → `HexOwner` (key `891ec2a1d23ffff`); second replay: `capture` 1, `domain_event` 3, unpublished 0, 3 messages on the two topics | `2c87aeb` | 0 |
| WK1-7.a.2 | `OutboxRelayIT` (four cases) | `./mvnw -B -Dit.test=OutboxRelayIT verify` → `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (133 s; the 250-row case takes 5.8 s) | `a2a28d3` | 0 |
| WK1-8.a.1 | `POST /v1/players`, `GET /v1/players/me`, dev bearer identity, problem+json errors | Session's check with curl on the running stack: 200 (me), 404 (no row), 401 (no header), 401 (`Bearer abc`), 409 (second join), 400 (team `PINK`), 200 (readiness, no header). The agent's `./mvnw -B verify` → `Tests run: 10, Failures: 0`, `BUILD SUCCESS`; the session re-ran the build with WK1-8.a.2 | `65e5ce9` | 0 |
| WK1-8.a.2 | `PlayersIT` (nine cases, real HTTP on a random port) | `./mvnw -B -Dit.test=PlayersIT verify` → `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS`. Mutation check: with the `dev-` prefix check removed → `Tests run: 9, Failures: 3, Errors: 1`, among them `tokenWithoutDevPrefixReturns401`; code restored | `d41b695` | 0 |
| WK1-9.a | OpenAPI 3.1 draft for the ledger: the two player paths in full, six §3.8 paths tagged `planned` | `python -c "import yaml; ..."` → `3.1.0 8 paths`; responses compared by reading with `PlayerController`, `DevAuthInterceptor` and `PlayersIT`: POST 201, 400, 401, 409; GET 200, 401, 404 | `63e509f` | 0 |
| WK1-last | Integration and checkpoint on `w1/ledger` (it already contains `w1/infra`, `w1/contracts` and `origin/main`, so no throwaway branch was needed) | `./mvnw -B verify` → `Tests run: 19, Failures: 0, Errors: 0, Skipped: 0` (6 + 4 + 9), `BUILD SUCCESS`; `make up` → rc=0, six services `healthy`, `redpanda-init` `Exited (0)`; replay of `game.commands.v1` → `game.events.v1`: `HexCaptured`, `CaptureRejected` (`STALE`), key `861ec2a17ffffff`; `hex.owners.v1`: `HexOwner` BLUE version 1, key `891ec2a1d23ffff`; second replay, 8 s later: `capture` 1, `domain_event` 3, unpublished 0, 4 commands consumed (lag 0), 2 + 1 messages on the two topics. **`docker compose down -v` was not run** (see Changes) | "Record the Week 1 checkpoint" on `w1/ledger` | 0 |

## Changes
Anything that differs from the plan, the design or the contract, and any file outside this lane that was touched.
| Day | ID | What changed | Files | Why |
|---|---|---|---|---|
| 0 | - | Owner of W1 set to Ionut | `IMPLEMENTATION_PLAN.md`, `plan/W1-ledger.md` | Ionut took the ledger lane |
| 0 | WK1-0 | The session installed Temurin JDK 25.0.5 and GNU make 4.4.1 (`ezwinports.make`) with winget and started Docker Desktop. JDK 17 stays installed. The prompt said no agent installs anything | machine only | Ionut asked for it (see Decisions) |
| 0 | WK1-0 | Shells of the running session still see JDK 17; ledger commands set `JAVA_HOME` to `C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot`. A new session sees 25 by default | none | The machine `JAVA_HOME` and `PATH` changed after the session started |
| 0 | WK1-0 | Branch `w1/base` added under `w1/infra` and `w1/contracts`; it holds `ionut/` and `.gitattributes` | `ionut/**`, `.gitattributes` | The glossary must exist on every branch (see Decisions) |
| 0 | WK1-0 | `.gitattributes` forces LF for `*.sh`, `mvnw`, `Dockerfile`, `Makefile`, `*.yml`, `*.json`, `*.sql` | `.gitattributes` | `core.autocrlf=true` here would break the scripts in Docker and CI |
| 0 | WK1-2.a | Schemas go beyond the seam: H3 fields (`h3`, `region`, `aggregateId`) must match `^[0-9a-f]{15}$`; timestamps must end in `Z`; versions and `weight` are integers ≥ 0; `eventId` has format `uuid` | `contracts/schemas/**` | The agent added them; Ionut kept the pattern (see Decisions). To be shown at the workshop |
| 0 | WK1-1.a | Compose details the prompt did not list: Redpanda runs with `--mode=dev-container --overprovisioned --node-id=0`; its healthcheck greps `Healthy:.*true` from `rpk cluster health`; Console has a healthcheck on `/admin/health` and waits for `redpanda-init` to complete (so a repeated `up --wait` returns 0); topics have replication factor 1 | `docker-compose.yml`, `infra/redpanda/init-topics.sh` | Needed for "every service healthy" and for `make up` on a running stack |
| 0 | WK1-1.a | Named volumes `redpanda-data`, `gamedb-data`, `readdb-data`; Redis has none | `docker-compose.yml` | The prompt's `down` keeps volumes and the checkpoint starts from `down -v` |
| 0 | WK1-2.b | Fixture values the prompt left open: hand-made UUIDs as `eventId`; the stale command's `engineTs` is `2026-12-09T18:03:31.004Z`; `ledgerTs` values `...30.120Z` and `...31.120Z`; contributors `pl_0417`, `pl_1102` | `contracts/fixtures/**` | Needed to write the files; to be shown at the workshop |
| 0 | WK1-2.b | Redpanda auto-creates a topic on produce, so a misspelt fixture folder name creates a new topic instead of failing; a folder that does not exist fails | `scripts/replay-fixtures.sh` | Found while testing the failure exit |
| 0 | WK1-4.a | Boot's `spring.threads.virtual.enabled` also moves Kafka listener containers to virtual threads (seen in `spring-boot-kafka-4.1.2`), so `CommandListener` defines its own `kafkaListenerContainerFactory` with a platform-thread executor; `spring.kafka.listener.*` no longer applies | `ledger/src/main/java/cityconquest/ledger/kafka/CommandListener.java` | The prompt asks for 12 platform threads |
| 0 | WK1-4.a | Stub details the prompt did not list: `auto-offset-reset: earliest`; the ledger waits for `redpanda-init`; the healthcheck uses bash `/dev/tcp` because `eclipse-temurin:25-jre` has no curl or wget; JVM `-XX:MaxRAMPercentage=70`; Actuator exposes only `health` | `ledger/**`, `docker-compose.yml` | Needed to make the service start and report healthy |
| 0 | WK1-5.a | Schema choices §3.7 and the prompt leave open: every column NOT NULL except `hex.owner_team`, `hex.bonus_until`, `hex.captured_at`, `capture.from_team`, `sanction.ends_at`, `proposal.decided_by`, `domain_event.published_at`; `hex.weight` is `integer`; `team_points.minute` is `timestamptz`, `points` `bigint`; `capture_hold` primary key (`player_id`, `until`); only the two listed foreign keys; no check on `player.status` or `proposal.status`; index name `domain_event_unpublished` | `ledger/src/main/resources/db/migration/V1__schema.sql` | Needed to write the tables; open to review |
| 0 | WK1-6.a | Capture details the prompt did not list: `OutboxWriter` adds `eventId` and `ledgerTs` to payloads that have a `type`; `ledgerTs` has nanosecond precision (the seam shows milliseconds); `capture.contributors` stores the command's contributor objects; ack mode `RECORD` with `commitRecovered`; retries block the partition for about 7 s; `kafka/KafkaConfig.java` holds the container factory and error handler | `ledger/src/main/java/cityconquest/ledger/**` | Needed to build the path; open to review |
| 0 | WK1-8.a.2 | The session started Docker Desktop again (the daemon was down after a restart) | machine only | Testcontainers needs it; allowed by the Day 0 decision |
| 0 | WK1-9.a | OpenAPI details the prompt did not list: 400 also covers a malformed body (not tested by `PlayersIT`); `Player.status` is a plain string, `id` and `teamId` have no format; "not blank" is written as `pattern: '\S'`; `devBearer` is the global security, so the planned paths, `/internal/hexes/{h3}` included, inherit it | `contracts/openapi/ledger.yaml` | Needed to write the file; open to review |
| 0 | WK1-last | The checkpoint did not start from `docker compose down -v`: the permission check of the session refused the volume delete. It ran on the existing volumes, which held no command, no event, no `hex`, `capture`, `domain_event` or `processed_command` row before the replay (only one `player` row from the WK1-8 curl check). The from-empty-volumes run is left to Ionut | none | The session may not delete volumes without Ionut |
| 0 | WK1-7.a | Relay details the prompt did not list: the payload is sent as PostgreSQL's `payload::text` (keys reordered, spaces after `:` and `,`); 10 s wait for the broker acknowledgement; the lock connection comes from the shared pool and is checked with `SELECT 1` each poll; the relay has its own producer, set up in code; delivery is at-least-once (a crash between acknowledgement and `published_at` re-sends one row) | `ledger/src/main/java/cityconquest/ledger/outbox/OutboxRelay.java` | Needed to build the relay; consumers must dedupe on `eventId` |

## Decisions
The owner's answers only.
| Day | Decision | Reason |
|---|---|---|
| 0 | Day 1 is Monday 16 November 2026; the contracts workshop has not been held | Start of Week 1 |
| 0 | Ionut installs JDK 25 and GNU make and starts Docker himself; the preflight stops if one is missing | The design requires Java 25; the plan's command is `make up`; no agent installs anything |
| 0 | Each service folder is its own Maven project with the wrapper; CI is one GitHub Actions workflow; base package `cityconquest.ledger` | Spring, Vert.x and Pekko owners never share a parent pom. Team to be told at the workshop |
| 0 | Subagents `ionut-infra`, `ionut-ledger`, `ionut-tests`, all on Sonnet 5.5 | Narrow agent tasks with settled values |
| 0 | Branches `w1/infra`, `w1/contracts`, `w1/ledger`; PRs; Ionut merges | `main` is the team's |
| 0 | Hex rows are created on first capture with `owner_version` 0 | No city boundary needed now. W3 must agree |
| 0 | Team IDs `RED`, `BLUE`, `GREEN`; colours `#E53935`, `#1E88E5`, `#43A047` | The design names only Blue and Red |
| 0 | Outbox relay polls every 200 ms, at most 100 events per pass, in `seq` order | Headroom under the design's "typically within 500 ms" |
| 0 | With `AUTH=dev`: `Authorization: Bearer dev-<playerId>`; `player.id` is the token subject | Week 2 changes only the token parsing |
| 0 | Week 1 day budgets and order as in the prompt's "Plan coverage"; capture path before the players endpoints | The checkpoint depends on the capture path |
| 0 | Ionut builds `make replay-fixtures`, in the Makefile | It sits beside `make up`; the plan names no owner |
| 0 | Drafts of `HexCaptured`, `CaptureRejected`, `HexOwner` carry `eventId`, `aggregateId`, `aggregateVersion` | The design: events carry aggregateId + version. The team freezes them |
| 0 | The session may install the toolchain the prompt needs (JDK 25, make) and start Docker. The library rule is unchanged | Ionut: "install anything needed" |
| 0 | `ionut/` is committed once on `w1/base`, cut from `main`; `w1/infra` and `w1/contracts` start from it. The two modified plan files stay uncommitted | The glossary is on every branch; `main` is untouched |
| 0 | `.gitattributes` is added, and scripts get the exec bit with `git update-index --chmod=+x` | Scripts must run in Docker and on Ubuntu CI |
| 0 | After opening a PR the session merges that branch locally into the next branch and carries on. It never merges into `main` and never merges a PR | Ionut reviews and merges in order, without blocking the work |
| 0 | Schema drafts keep the 15-hex-character pattern on H3 fields and allow extra fields (no `additionalProperties: false`) | A wrong ID is caught early; a lane can add a field without breaking validating consumers |
| 0 | `season` and `bonus_event` both have `id`, `starts_at`, `ends_at`, `hexes` (jsonb) | The §3.7 row "season, bonus_event" is read literally |

## Blocked
| Since day | ID | Question | Recommendation | Waiting on |
|---|---|---|---|---|
| 0 | WK1-2 | Which fields does `ResyncHex` carry? | `type`, `commandId`, `h3`, `region` | Workshop, with W3 |
| 0 | WK1-2 | What do `proposal.events.v1` and the proposal payloads look like? | Draft at the workshop from the design §3.9 | Workshop, with W4 and W5 |
| 0 | WK1-8 | Handle rules: length and uniqueness? | 3 to 20 characters, unique | Ionut |
| 0 | WK1-8 | Does `POST /v1/players` emit `PlayerJoined` in Week 1? | No; Week 2, when W4's player read models exist | Ionut |

## Hand-offs
What other lanes can use now: endpoints, topics, scripts, env vars.
| Day | Name | Where | Used by |
|---|---|---|---|
| 0 | `make up`, `make down` | `Makefile`; needs Docker and GNU make; creates `.env` from `.env.example` | all lanes |
| 0 | Topics, created by `redpanda-init` | `presence.pings.v1` (24), `presence.pings.dlt` (3), `hex.progress.v1` (12), `game.commands.v1` (12), `game.events.v1` (12), `hex.owners.v1` (12, compacted), `fairplay.signals.v1` (6), `proposal.events.v1` (3), `game.commands.v1.cc-ledger.dlt` (3) | all lanes |
| 0 | Host ports on `127.0.0.1` | Kafka `19092` (inside compose: `redpanda:9092`), Redpanda Console `8080`, `readdb` `5433` (user `cc`, databases `readdb`, `agentdb`), Redis `6379` | all lanes |
| 0 | Env vars in `.env` | `GAMEDB_PASSWORD`, `READDB_PASSWORD`, `AUTH=dev` | all lanes |
| 0 | CI | `.github/workflows/build.yml`: runs `./mvnw -B verify` in every top-level folder with a `pom.xml` (Maven lanes need the wrapper committed with the exec bit) | all lanes |
| 0 | `make replay-fixtures [TOPIC=<topic>]` | `scripts/replay-fixtures.sh`; publishes `contracts/fixtures/<topic>/<key>__<name>.json` to `<topic>` with key `<key>`, in name order | all lanes |
| 0 | Contract drafts (not frozen) | `contracts/schemas/` (`CaptureCompleted`, `HexCaptured`, `CaptureRejected`, `HexOwner`), `contracts/topics.md`, `contracts/keycloak-roles.md`, `contracts/fixtures/` | all lanes |
| 0 | Ledger stub (no checks, no database), on `main` since PR 3 (`b1bfefb`) | `game-ledger` under `make up`, `http://127.0.0.1:8081/actuator/health`; every `CaptureCompleted` on `game.commands.v1` gives one `HexCaptured` on `game.events.v1`, key = region | W3, W4 |
| 0 | Real ledger (branch `w1/ledger`, not on `main` yet) | `CaptureCompleted` on `game.commands.v1` → `HexCaptured` or `CaptureRejected` (`STALE`) on `game.events.v1` (key = region) and `HexOwner` on `hex.owners.v1` (key = h3); duplicates by `commandId` are ignored; bad messages go to `game.commands.v1.cc-ledger.dlt`; delivery is at-least-once, dedupe on `eventId` | W3, W4 |
| 0 | Players endpoints (branch `w1/ledger`, not on `main` yet) | `POST /v1/players` (`{handle, teamId}` → 201, 400, 401, 409), `GET /v1/players/me` (200, 401, 404) on `http://127.0.0.1:8081`; errors are `application/problem+json`; described in `contracts/openapi/ledger.yaml` | W4, W5 |
| 0 | Dev bearer format, until Keycloak in Week 2 | `Authorization: Bearer dev-<playerId>`; the caller is `<playerId>`; checked on `/v1/**` only | all lanes |
