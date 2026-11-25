# Week 1 summary: Ionut (W1, Ledger)

Ionut owns the W1 Ledger lane. All Week 1 work landed on Sunday 15 November 2026 and was merged through PRs #1–#8. The Week 1 prompt and decisions were committed the same day.

Sources: `ionut/GLOSSARY.md` and the git log. The test counts are the ones recorded in the glossary.

## 1. Shared infrastructure for the whole team (PR #1)
- **`docker-compose.yml`** brings up the shared environment:
  - **Redpanda**, which runs Kafka, plus its web Console.
  - Two Postgres databases: `gamedb` for the ledger and `readdb`, which also holds `agentdb`.
  - **Redis**.
  - Nine Kafka topics, created at start-up by `redpanda-init`. Examples are `game.commands.v1`, `game.events.v1` and `hex.owners.v1`.
- **Makefile:** `make up` and `make down`. `make up` creates `.env` from `.env.example` if it is missing, and it is safe to run on a stack that is already up.
- **CI** (`.github/workflows/build.yml`): runs `./mvnw verify` with JDK 25 for every Maven project in the repo, on each push and pull request.
- **`.gitattributes`:** forces LF line endings on scripts and config files, so they run in Docker and in Linux CI even though development happens on Windows.

## 2. Contract drafts (PR #2)
- **Four JSON schemas:** `CaptureCompleted` (the command), and `HexCaptured`, `CaptureRejected` and `HexOwner` (the events).
- **Supporting docs:** `topics.md`, `keycloak-roles.md` and a README marking it all DRAFT, not frozen.
- **Five fixture messages**, plus `make replay-fixtures`. This publishes sample messages to a topic, so any lane can test against real-looking data.

## 3. The `game-ledger` service (PRs #3 and #4)
The core of the lane: the Spring Boot 4 / Java 25 service that decides who owns each hex.

1. **Stub first (PR #3).** A plain pass-through that turned every `CaptureCompleted` into a `HexCaptured`, so the other lanes could start using it early.
2. **Database schema.** Flyway `V1` creates 12 tables. `V2` adds the three teams: RED, BLUE and GREEN.
3. **Capture transaction** (`CaptureService`). For each command, in one database transaction:
   - It skips the command if its `commandId` was already processed.
   - It checks the hex version. An out-of-date command gives `CaptureRejected (STALE)`; otherwise the hex changes owner.
   - It writes the resulting events to an **outbox** table.
   - A message that keeps failing is retried after 1 s, 2 s and 4 s, then moved to a dead-letter topic.
4. **Outbox relay** (`OutboxRelay`). Every 200 ms it publishes up to 100 unpublished events to Kafka. A Postgres advisory lock makes sure only one copy of the service publishes. Delivery is at-least-once, so consumers must ignore repeats by `eventId`.
5. **Players API.**
   - `POST /v1/players` joins a team and `GET /v1/players/me` returns the caller.
   - Callers identify themselves with a dev token, `Bearer dev-<playerId>`, until Keycloak arrives in Week 2.
   - Errors use the standard `application/problem+json` format.
6. **OpenAPI draft** (`contracts/openapi/ledger.yaml`): the two player endpoints are fully described, and six future endpoints are marked `planned`.

## 4. Fixes after the main work (PRs #5–#8)
- **Handle rules:** a handle must be 3–20 characters and unique regardless of letter case, so `Ana` and `ana` clash. A taken handle returns 409.
- **Clearer 400 errors:** the message names the field and the rule, for example `handle: size must be between 3 and 20`.
- **Errors always in English,** whatever `Accept-Language` the client sends.
- **Clean-volume checkpoint:** the full end-to-end check was re-run from empty databases and the result recorded.

## Verification
- **Tests:** 23 integration tests pass with Testcontainers: 6 for the capture flow, 4 for the outbox relay and 13 for the players API.
- **Mutation checks:** several were confirmed by deliberately breaking the code and watching the right test fail.
- **End-to-end:** from empty volumes, `make up` followed by a fixture replay produces exactly one `HexCaptured`, one `CaptureRejected (STALE)` and one `HexOwner` (BLUE, version 1). Replaying a second time creates nothing new.

## Still open
- **Contracts workshop and v1 freeze:** Ionut's own task with the team; not held yet.
- **Undecided payloads:** the `ResyncHex` fields and the proposal event payloads wait on that workshop.
- **W4 integration items for Week 2,** added by Alex on 19 November:
  - Give each `TeamPointsAwarded` and `PlayerSanctioned` event its own version number.
  - In dev mode, map the dev tokens to roles (such as `dev-moderator`) the same way W4 does. Today the ledger reads them all as ordinary players.
  - Agree the proposal endpoints with W4 before building them.

---

# Background: the tools behind the infrastructure

Checked against the current `Makefile`, `docker-compose.yml`, `.env.example`, `infra/redpanda/init-topics.sh` and `ledger/Dockerfile`.

## What is a Makefile?

A **Makefile** is a file of named shortcuts for long commands. You run them with the `make` tool. Instead of remembering `docker compose up -d --build --wait`, everyone types `make up`.

Each shortcut is called a **target**. Ours are:

| Command | What it does |
|---|---|
| `make up` | Creates `.env` from `.env.example` if it is missing, then starts the whole stack. `--build` rebuilds the code into images, and `--wait` waits until every service reports healthy. |
| `make down` | Stops and removes the containers. The data is kept, because the volumes survive. |
| `make replay-fixtures TOPIC=...` | Sends the sample messages from `contracts/fixtures/` into a Kafka topic. |
| `make up-bots N=500` / `make down-bots` | Added later by another lane. Starts or stops fake players for load testing. |

Two reasons to use it: every lane, and CI, uses the same commands, and newcomers don't need to learn the Docker flags.

## What is Kafka?

**Kafka** is a message log that services use to talk to each other without calling each other directly.

- A **producer** writes a message to a **topic**, which is a named channel such as `game.commands.v1`.
- A **consumer** reads from that topic. The producer doesn't know who reads, and readers can be added later.
- Messages are **stored** for a set time, called retention. A service that was down can come back and catch up from where it stopped.
- A topic is split into **partitions** so that several workers can read in parallel. Messages with the same **key** always go to the same partition, so they stay in order. The ledger uses the hex's region as the key, which keeps captures for one area in order.
- A **compacted** topic keeps only the latest message per key. `hex.owners.v1` uses this, so it always holds the current owner of every hex.
- A **DLT** (dead-letter topic) is where a message goes after it fails every retry, so it doesn't block the others.

We don't run Apache Kafka itself. We run **Redpanda**, which speaks the same protocol, so Kafka clients work with it unchanged. It is lighter, it is a single program, and it doesn't need ZooKeeper.

In this game, the flow through Kafka is:

```
zone-engine ──CaptureCompleted──▶ game.commands.v1 ──▶ game-ledger
game-ledger ──HexCaptured / CaptureRejected──▶ game.events.v1 ──▶ read side (W4), others
game-ledger ──HexOwner──▶ hex.owners.v1 (compacted: current owner per hex)
```

## What each infrastructure service does

These start with a plain `make up`:

| Service | What it is | Its job here | Where you reach it from your machine |
|---|---|---|---|
| `redpanda` | The Kafka broker | Carries every message between services. Its data lives in the `redpanda-data` volume. | `127.0.0.1:19092` |
| `redpanda-init` | A one-shot container | Runs `init-topics.sh`, which creates the topics with their partition counts and retention. Topics that already exist are skipped. It then exits with code 0, and other services wait for that. | none |
| `redpanda-console` | Web interface for Redpanda | Lets you browse topics, read messages and see consumer lag. | http://127.0.0.1:8080 |
| `gamedb` | Postgres 17 | The ledger's own database, the **source of truth** for hexes, captures, players and the outbox. It is on the private `ledger-net` network with no port opened, so only the ledger can reach it. | not exposed |
| `game-ledger` | **The W1 service**, Spring Boot | Reads commands from Kafka, applies them to `gamedb`, publishes events, and serves `/v1/players`. Built from `ledger/Dockerfile`. | http://127.0.0.1:8081 |
| `readdb` | Postgres 17 | The database for the **read side**: query views that W4 builds from the ledger's events. `infra/readdb/init/01-agentdb.sql` also creates `agentdb` for the agent lane (W5). | `127.0.0.1:5433` |
| `redis` | In-memory key-value store | A fast cache and temporary state for the other lanes, such as leaderboards and rate limits. | `127.0.0.1:6379` |

Other lanes added services that start only with a **profile** flag, so a plain `make up` ignores them:

| Profile | Services | Lane |
|---|---|---|
| `w2` | `presence-gateway`: a WebSocket server that receives phone positions | W2 |
| `w3` | `zone-engine`: turns positions into hex progress and `CaptureCompleted` | W3 |
| `w4` | `arena-query`, `arena-mcp`, `arena-console`: the read API, tools for the AI agent, and a web dashboard | W4 |
| `w5` | `agent`, `agent-mock-mcp`: the AI steward and its mock | W5 |
| `bots` | `bot-swarm`: fake players for load testing | shared |

For example, `docker compose --profile w4 up -d` starts the W4 services as well.

The topic script now creates 18 topics, not the 9 from Week 1. The other lanes later added the extra dead-letter topics for their own services.

## How the Docker setup works

**1. Images and containers.** An image is a packaged program, such as `postgres:17` or `redpandadata/redpanda:v26.2.7`. A container is a running copy of an image. Most services use ready-made images; `game-ledger` is **built from our code**.

**2. The ledger's image** (`ledger/Dockerfile`) is built in two stages:
- **Build stage**, on `eclipse-temurin:25-jdk`. It downloads dependencies first, so Docker can cache that step, then compiles the code into `game-ledger.jar`. Tests are skipped here because CI runs them.
- **Run stage**, on `eclipse-temurin:25-jre`. It copies only the jar into a smaller image without the compiler. `-XX:MaxRAMPercentage=70` limits Java to 70% of the container's memory cap.

**3. Docker Compose** (`docker-compose.yml`) describes all the services together and starts them in one command. The main settings are:

- **`depends_on` and `healthcheck`: start-up order.** Every service has a check that answers "am I ready?":
  - Postgres: `pg_isready`.
  - Redpanda: `rpk cluster health`.
  - The ledger: an HTTP call to `/actuator/health/readiness`, sent with bash `/dev/tcp` because the JRE image has no curl or wget.

  The ledger waits until `gamedb` and `redpanda` are healthy and `redpanda-init` has finished, so it never starts before its topics exist.
- **`volumes`: data that survives.** The named volumes `redpanda-data`, `gamedb-data` and `readdb-data` keep data across `make down` and `make up`. `docker compose down -v` deletes them, which gives a clean start. Redis has no volume, so its data is lost on restart.
- **`networks`: who can talk to whom.**
  - `ledger-net` holds only `gamedb` and `game-ledger`, so no other service can touch the ledger's database.
  - `internal` connects the services to one another.
  - `public` is attached to services meant to be reached from outside the stack.
- **`ports`: access from your machine.** Every port is bound to `127.0.0.1`, so it is reachable only from your own computer, not from the rest of your network.
- **Addresses.** Inside Docker, services find each other by name, for example `redpanda:9092` and `gamedb:5432`. From your machine you use `127.0.0.1` and the published port, for example `127.0.0.1:19092` for Kafka. That is why Redpanda advertises two addresses, `internal` and `external`.
- **`mem_limit`: a memory cap per service**, so the whole stack fits on a laptop. For example, the ledger has 450 MB and `gamedb` has 300 MB.
- **`.env`: shared settings.** It holds `GAMEDB_PASSWORD`, `READDB_PASSWORD` and `AUTH=dev`. Compose fills in `${GAMEDB_PASSWORD}` and the other placeholders from it. `make up` copies it from `.env.example` the first time.

The day-to-day cycle is: `make up`, then work, then `make down`. Run `docker compose down -v` when you want empty databases and empty topics again.
