# game-ledger (W1)

The one writer of the game database. It decides which captures count, owns players, proposals, sanctions and team points, and tells everybody else through events (design §3.4, §3.5, §3.7, §3.8). Only `game-ledger` writes `gamedb`: the database sits on `ledger-net`, which no other service joins. Spring Boot 4.1 on Java 25, JDBC with `JdbcClient`, Flyway (`src/main/resources/db/migration/`), Spring for Apache Kafka, PostgreSQL 17. HTTP on 8081, on virtual threads (design §1.3). Logs are one ECS JSON object a line, with the `traceparent` that came in on the request or the Kafka record.

Details are in `contracts/`: events in [topics.md](../contracts/topics.md) and `contracts/schemas/`, HTTP in [openapi/ledger.yaml](../contracts/openapi/ledger.yaml).

## Run and test

From the repository root, in Git Bash or on Linux. Docker must be running; `make up` copies `.env.example` to `.env` the first time and adds any key that `.env` lacks.

```bash
make up
curl -fsS http://127.0.0.1:8081/actuator/health/readiness
curl -fsS http://127.0.0.1:8081/internal/hexes/891e1928ecfffff -H "Authorization: Bearer dev-moderator"
curl -fsS -X POST http://127.0.0.1:8081/v1/players -H "Authorization: Bearer dev-readme_demo" -H "Content-Type: application/json" -d '{"handle":"readme_demo","teamId":"RED"}'
```

The last call joins a player; a second run answers 409. Tests need JDK 25 and Docker (the integration tests start PostgreSQL and Redpanda with Testcontainers):

```bash
cd ledger && ./mvnw -B verify
```

Unit tests (`*Test`) run in Surefire, integration tests (`*IT`) in Failsafe. `OutboxCrashIT` and `JoinBurstIT` start the built jar `target/game-ledger.jar`, so run them through `verify`, not `failsafe:integration-test` alone.

## Environment

| Variable | Default | Meaning |
|---|---|---|
| `GAMEDB_URL` | none; compose sets `jdbc:postgresql://gamedb:5432/gamedb` | JDBC URL |
| `GAMEDB_USER` | none; compose sets `ledger` | database user |
| `GAMEDB_PASSWORD` | `dev` in `.env.example` | **Docker secret** (the only one this service uses) |
| `KAFKA_BOOTSTRAP` | none; compose sets `redpanda:9092` | broker |
| `AUTH` | `dev` | `dev`: token `dev-<id>` acts as `<id>`; `oidc`: Keycloak JWTs |
| `OIDC_ISSUER`, `OIDC_JWK_SET_URI` | compose: `http://localhost:8180/realms/cityconquest`, `http://keycloak:8080/realms/cityconquest/protocol/openid-connect/certs` | both needed when `AUTH=oidc` |
| `POINTS_ENABLED` | `true` | the points job |
| `RELAY_ENABLED` | `true` | the outbox relay |
| `HOUSEKEEPING_ENABLED` | `true` | the minute job |
| `HTTP_MAX_CONCURRENT` | `8` | requests that run at once (see Limits) |

`docker-compose.yml` passes `GAMEDB_*`, `KAFKA_BOOTSTRAP`, `AUTH`, `OIDC_*` and `POINTS_ENABLED` to the container; `RELAY_ENABLED`, `HOUSEKEEPING_ENABLED` and `HTTP_MAX_CONCURRENT` keep their defaults there and are for local runs and tests. The poll interval (200 ms), batch size (100) and wait (4 s) are fixed in `application.yml`.

`GAMEDB_PASSWORD` is a Docker secret: the container gets it as the file `/run/secrets/GAMEDB_PASSWORD` and no plain variable; `SPRING_CONFIG_IMPORT=optional:configtree:/run/secrets/` lets `${GAMEDB_PASSWORD}` resolve from that file. `gamedb` reads the same secret through `POSTGRES_PASSWORD_FILE`. The value is still set in `.env`. The other secrets (`READDB_PASSWORD`, Keycloak, the agent's keys) belong to other services.

## Endpoints

| Endpoint | Needs | What it does |
|---|---|---|
| `POST /v1/players` | `PLAYER` | Join a team; the player ID is the token subject. 409 for a taken handle, an earlier join or a deleted account |
| `GET /v1/players/me` | `PLAYER` | Profile and visible sanctions; `status` `SUSPENDED` while a suspension runs. 404 once deleted |
| `DELETE /v1/players/me` | `PLAYER` | Delete the account (see Privacy). 204 |
| `POST /v1/proposals` | scope `mcp:propose` | Create a proposal. Duplicate `dedupeKey`: 200 with the first one |
| `POST /v1/proposals/{id}/approve`, `/reject` | `MODERATOR` or `ADMIN` | Decide a `PENDING` proposal. 409 if it is not `PENDING` |
| `POST /v1/proposals/{id}/release` | `MODERATOR` or `ADMIN` | End a running capture hold now. 409 if it is not running |
| `POST /v1/matches/{id}/start`, `/stop` | `ADMIN` | Start or stop a match. A record only; captures and points do not depend on it |
| `GET /internal/hexes/{h3}` | any signed-in caller | Owner, version, weight and mask of a hex |
| `GET /actuator/health/**` | no token | Liveness and readiness |

In dev mode `dev-moderator` and `dev-admin` carry those roles, `dev-mcp-proposer` carries `mcp:propose`, and any other `dev-<id>` is a `PLAYER`. Errors are `application/problem+json`.

## Topics

| Direction | Topic | Key | What |
|---|---|---|---|
| in | `game.commands.v1`, group `cc-ledger`, 12 listener threads | region (`AwardTeamPoints`: `points`) | `CaptureCompleted`, `ResyncHex`, `AwardTeamPoints`. A failing record is tried again after 1, 2 and 4 s, then goes to `game.commands.v1.cc-ledger.dlt`. The offset is committed after the database transaction |
| out | `game.events.v1` | region for `HexCaptured`, `CaptureRejected`, `CaptureReverted`, `HexMasked`, `HexWeightChanged`; playerId for `PlayerJoined`, `PlayerSanctioned`, `CaptureHoldApplied`, `CaptureHoldReleased`, `PlayerDeleted`; team for `TeamPointsAwarded`; match ID for `MatchStarted`, `MatchStopped` | what happened to hexes, players, points and matches |
| out | `hex.owners.v1` | h3 | `HexOwner`: the latest owner, version, weight and mask |
| out | `proposal.events.v1` | proposalId | `ProposalCreated`, `ProposalApproved`, `ProposalRejected`, `ProposalApplied`, `ProposalExpired` |
| out | `game.commands.v1` | `points` | `AwardTeamPoints` from the points job, read back by the ledger itself |

## How a capture is decided

`CaptureService.capture` runs one transaction per `CaptureCompleted`:

1. **Dedupe.** The `commandId` goes into `processed_command`; one already there ends the call, so a re-sent command does nothing (H9).
2. **Fencing.** The contributors' player rows are locked, then each contributor is dropped if the player has a higher `sanction_version` than the command carries, a `capture_hold` that covers the command's `engineTs`, an active `SUSPEND_24H` or `SUSPEND_7D` at `engineTs`, or the status `DELETED`. If nobody is left, the answer is `CaptureRejected` `SANCTIONED` with `fencedPlayers`; the owner stays, `owner_version` goes up by 1 and a `HexOwner` follows.
3. **Version check.** The hex flips only if its `owner_version` equals the command's `seenOwnerVersion` and it is not masked. Otherwise `CaptureRejected` `STALE` with `currentOwnerVersion` (H2). On success: `owner_version` + 1, a `capture` row `ACCEPTED` with the remaining contributors, `HexCaptured` and `HexOwner`.
4. **Revert saga.** Approving a `SANCTION` finds the `ACCEPTED` captures with `engine_ts` at or after the sanction's start that name a sanctioned player. A capture stays if another contributor has an unchanged `sanction_version` and no hold at its `engineTs`. Any other is marked `REVERTED`, with `CaptureReverted`. If the hex is still at that capture's version, its previous owner comes back (`owner_version` + 1, `HexOwner`); if it has moved on, nothing is restored. Capture rows are locked first, then the hexes in h3 order. A hold never reverts an accepted capture.

## Sanctions and proposals

A `SANCTION` names 1 to 10 players. Approving it raises each player's `sanction_version` by 1 at every level, writes a `sanction` row and `PlayerSanctioned`, and runs the revert saga.

| Level | Effect |
|---|---|
| `WARN` | A record; listed on `/me` for 30 days. No lasting game effect |
| `SHADOW_FLAG` | A record the player never sees. No lasting game effect |
| `SUSPEND_24H`, `SUSPEND_7D` | As above, plus the player's contributions are fenced for 24 hours or 7 days, and `/me` shows `SUSPENDED` |

| Proposal type | When approved |
|---|---|
| `SANCTION` | As above |
| `CASE_DISMISSAL` | Nothing changes; the outcome lists the dismissed cases |
| `CAPTURE_HOLD` | Needs no approval: it is `APPLIED` at once (`decided_by` `ledger:auto`). 1 to 10 minutes; one per player per 60 minutes. Fences the player's contributions while it runs; a moderator can end it early with `release` |
| `DETECTOR_RULE` | Nothing in the ledger changes; `ProposalApplied` carries `rule`, `parameter`, `newValue`, `zone`, which fairplay-detector reads |
| `HEX_MASK` | Masks 1 to 30 hexes (`TRANSIT`, `UNSAFE` or `PRIVATE`): they refuse captures and give no points. `owner_version` + 1, `HexMasked`, `HexOwner` |
| `HEX_WEIGHT` | Sets weight 0.25 to 3 on 1 to 30 hexes until a future time; after that points count it as 1. 409 if the time has passed by approval |

A `PENDING` proposal older than 7 days becomes `EXPIRED` (`ProposalExpired`).

## Background work

- **Outbox relay** (`outbox/OutboxRelay`). Every event is first written to `domain_event` in the transaction that caused it. The relay thread polls every 200 ms, sends up to 100 rows in `seq` order, waits for the broker's answer, then sets `published_at`. It uses a database connection of its own, outside the pool, and an advisory lock, so one instance publishes at a time. Delivery is at least once; a crash between send and update sends that row again, so consumers dedupe on `eventId` (H11).
- **Points job** (`points/PointsJob`). At second 1 of every minute (UTC) the lock holder sends `AwardTeamPoints` for the minute that ended, if exactly one `season` covers it. The ledger then writes one `team_points` row and one `TeamPointsAwarded` per team: the sum of the weights of the team's unmasked hexes (weight 1 once a bonus has ended).
- **Minute job** (`housekeeping/HousekeepingJob`). At second 30 of every minute (UTC): expire old `PENDING` proposals, then give hexes whose bonus ended more than 5 minutes ago weight 1 (`owner_version` + 1, `HexWeightChanged`, `HexOwner`). At most 100 of each a run. No leader lock: each step takes its rows with `FOR UPDATE SKIP LOCKED`. One step failing does not stop the other.

## Limits

`RequestLimitFilter` lets 8 requests run at once on `/v1/**` and `/internal/**`. The rest wait at most 4 s (`ledger.http.max-wait-ms`), then get 503 `application/problem+json` with `Retry-After: 1` and change nothing. Health checks do not wait for a slot. Tomcat keeps at most 500 connections open (`server.tomcat.max-connections`); further clients wait to be accepted, health checks included. The container has 450 MB (the JVM takes 70%), and the connection pool is 24.

Measured burst, 2,000 joins in the same second, without the connection cap and with the heap a 450 MB container gives (about 330 MB): before the limit, 8 of 9 runs ended in `OutOfMemoryError`. After it, in 8 of 8 runs all 2,000 joined and all their events were published; the burst took 8 to 11 s, the last event came 16 to 19 s after the last join, and the live heap stayed at or below 261 MB. This was measured with `JoinBurstIT`'s setup (the built jar in one child JVM, PostgreSQL and Redpanda from Testcontainers), which tries a failed join again.

On the compose stack, 2,000 bots over `/play` with no ramp (7 December 2026, one run each): without the cap the ledger survived, but only by moving 235 MB into swap. With the cap it peaked at 353 of 450 MB with no swap, no `OutOfMemoryError` and no restart, and every event was published. Only 601 of the 2,000 bots joined, because bot-swarm does not retry a join: 500 in the first 4 s, then none for 27 s. Spread the arrivals (`--ramp-s 60`) when every bot has to join.

## Hazard tests

All are integration tests in `src/test/java/cityconquest/ledger/`.

| Hazard | Class and method | What it shows |
|---|---|---|
| H2 | `hazard/H2StaleCaptureIT.ledgerNeverAcceptsTwoCapturesForOneVersion` | A restarted engine resends old captures; exactly one per owner version is accepted, the rest are `STALE` |
| H3 | `hazard/H3SanctionRaceIT.sanctionedContributorNeverCounts` | 1,000 races of a sanction approval against a capture; a sanctioned contributor never counts |
| H9 | `hazard/H9DuplicateCommandsIT.duplicatesGiveTheSamePointsAsACleanRun` | Duplicated captures and awards end in the same state as a clean run |
| H11 | `outbox/OutboxCrashIT.killAfterCommitPublishesEveryEventOnce`, `killWhilePublishingLosesNothing` | Killed after commit: every event reaches the topic exactly once. Killed during publishing: none is lost, and at most one batch (100) is sent twice |

Run one (the unit tests still run):

```bash
cd ledger && ./mvnw -B verify -Dit.test=H2StaleCaptureIT
```

## Privacy

- **Stored in `gamedb`.** For a player: the ID (the login's subject), the handle (3 to 20 characters), the team, a status, the sanction version and the join time. Also: captures (contributor IDs), sanctions, holds, proposals with their rationale text and case IDs, and every event in `domain_event`, which no job prunes. No positions, coordinates, devices, e-mail addresses or real names.
- **Positions** are never read or stored by the ledger. They live on the broker only: `presence.pings.v1` and the four dead-letter topics with raw frames (`presence.pings.dlt`, `presence.pings.v1.cc-zone-engine.dlt`, `presence.pings.v1.cc-fairplay.dlt`, `presence.pings.v1.cc-query.dlt`) keep a record for 6 hours plus at most about 10 minutes (`infra/redpanda/init-topics.sh`, re-applied on every `make up`).
- **What `DELETE /v1/players/me` does.** In one transaction it replaces the handle by `deleted_` and 12 random hex characters, in `player` and in the player's `PlayerJoined` rows of `domain_event`; the old handle is free for others; the status becomes `DELETED`; `PlayerDeleted` is sent. `/me` then gives 404 and the same login cannot join again, so a delete cannot wipe a suspension. Captures, sanctions, holds and proposals stay under the player ID; a deleted player's contributions are always fenced.
- **What it does not reach.** `PlayerJoined` records already on `game.events.v1` keep the handle until the topic's 30-day retention removes them. The Keycloak user stays. Copies other services made of `PlayerJoined` are theirs to remove; `PlayerDeleted` is the signal.
