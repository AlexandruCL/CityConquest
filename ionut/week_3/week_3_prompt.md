# Prompt: Ionut's Week 3 (W1 Ledger, CityConquest)

**Status: approved by Ionut on Day 1 (Wednesday 2 December 2026). Implementation in progress.**

You are implementing Ionut's part of Week 3 in this repository, starting on Day 1 (Wednesday 2 December 2026). Follow the checklist in section 3 in order. Tick a box only after its verify command has run and passed.

Goal from the plan: *Every hazard H1 to H15 has a passing test, and the agent proposes sanctions that a moderator approves in the console.*

Done when, for this lane: *H2, H3, H9, H11 tests green.*

Words used in this file:

- **Ionut** is the owner. His lane is **W1 Ledger**: the `game-ledger` service, plus docker compose, Keycloak and CI as secondary duty.
- **Day 1** is Wednesday 2 December 2026. The plan's Week 3 (Monday 30 November to Friday 4 December) is under way. From Week 2 on, Ionut's decision stands: a block is implemented as soon as its prompt is approved, and calendar dates do not set the order or the end.
- **The design** is `C-CityConquest-design.pdf`. It is gitignored. On this machine it is at `C:\Users\Ionut\Desktop\sem1_an4\cebp\C-CityConquest-design.pdf`. Read it with `pdftotext -raw <pdf> <scratch file>`; page rendering is not installed.
- IDs: `WK3-4` is a task, `WK3-4.a` a subtask, `WK3-4.a.1` an agent task.
- **Dev mode** is `AUTH=dev`, with bearer tokens `dev-<id>`. **OIDC mode** is `AUTH=oidc`, with JWTs from Keycloak.
- **Fenced**: a contributor whose part in a capture does not count, because of a newer sanction or an active capture hold.
- **Region** is the H3 resolution-6 parent of a hex (`contracts/topics.md`).

## 0. Ground rules

- **Ionut takes every decision. You may not guess.** If this prompt, the plan, the design, the contract, a recorded answer or the existing code does not settle a choice, stop that item and ask Ionut, with your recommendation. Nothing uses the recommendation until Ionut answers. Look up facts yourself. Carry on with items that do not depend on the answer.
- **This prompt follows `IMPLEMENTATION_PLAN.md` and the design.** If you find a difference between them and this prompt, stop that item and ask. Three known differences are recorded:
  - `sanctions` on `GET /v1/players/me` is not in the plan's W1 row. It is built here because Ionut agreed to it with Alex (W5) on W3 D1 (`alex/GLOSSARY.md`) and decided it on Day 1.
  - Mask, unmask and weight changes raise `owner_version`. The design does not say so. W3 asked for it, and arena-query drops a `HexOwner` whose version is not newer.
  - A capture whose contributors are all fenced is refused with `CaptureRejected` reason `SANCTIONED`, and its hex's `owner_version` is raised. The design (§3.4 step 4) calls this case a revert. The engine needs an answer to its pending capture and a newer owner record before it moves on (`engine/.../hex/HexState.java`, `rejected` and `owner`).
- **Read only the documents in section 2.** If you need something outside the list, say which file and why before opening it.
- **Task budgets are sizes, not dates.** Each task carries its size in days from the plan's five-day week. When a task turns out clearly larger than its size, stop and tell Ionut. Carrying on, cutting (plan section 6) or moving it to Week 4 is his decision.
- **Contract first.** `contracts/` is still "DRAFT, not frozen" (checked Day 1). The files this prompt writes there are drafts. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve. Do not change a frozen contract without Ionut. Another lane's file under `contracts/` (`asyncapi/`, `mcp/`, `openapi/` other than `ledger.yaml`, `play-draft.md`, the `Play*` schemas, `HexProgress`, `PlayerPosition`) is read-only.
- **Only `game-ledger` writes `gamedb`.** `gamedb` sits on the `ledger-net` network, which only the ledger joins.
- **Week 3 is Week 3.** These belong to Week 4 and are not built now:
  - Proposal types for mask, weight and rule change (`propose_hex_mask`, `propose_hex_weight`, rule). Week 3 builds the ledger operations they will call, not the proposals.
  - Fractional or temporary hex weights (W5's `propose_hex_weight` draft sends 0.25 to 3 with `until`). See Blocked.
  - Enforcement of each sanction level (status changes, refusing a suspended player's requests), `capture_hold` hardening, GDPR (account delete, the 6 h position retention job), Docker secrets, the ledger README.
  - `POST /v1/matches/{id}/start` and `/stop`, and `ProposalExpired` (Blocked since Week 2).
- **Plain `make up` does not change.** `.env.example` keeps `AUTH=dev`. No new compose service.
- No library beyond the design's stack without Ionut's approval. Approved so far: Spring Boot 4.1 (Web MVC, JDBC, Validation, Actuator), Spring for Apache Kafka, PostgreSQL JDBC driver, Flyway, the OAuth2 resource-server starter, JUnit 5, AssertJ, Testcontainers (PostgreSQL, Redpanda), `spring-security-test`, Nimbus JOSE (through the starter). **Nothing new in this block.** JSON logs use Spring Boot's built-in structured logging. `traceparent` is handled by hand, with no tracing library. The region of a hex is computed with bit operations, with no H3 library.
- Nothing is installed on this machine by an agent. If a tool is missing, stop and tell Ionut.
- No secrets in git.
- Branch: `w1/week-3`, created from `origin/main` at `8d1655e` (Day 1, before this prompt was written), with no upstream set. One PR at the end, after every verify command passes. Ionut merges. This session never merges into `main` and never merges a PR. `main` is the team's: a broken `main` blocks five people.
- Commit messages follow the repo's style: one imperative sentence, as in `git log`.
- Write in `ionut/` only. Other members' folders are read-only.
- **Keep `ionut/GLOSSARY.md` current.** Each finished ID gets a Done line, each deviation or file touched outside this lane a Changes line, each answer from Ionut a Decisions line, each new thing another lane can use a Hand-offs line. The line goes in the same commit as the work. Week 3 rows use the day `W3 D1`.
- Before you claim anything done, run its verify command and paste the summary line. No claim without output.
- For a failing test, find the cause first, then fix. Do not patch around a symptom.
- **New tests share one database with the old ones.** `@BeforeEach` truncates only `capture`, `hex`, `domain_event`, `processed_command`. Players, sanctions and holds stay between test classes, and the capture path now reads them. So new tests use their own player IDs. They never join, sanction or hold the fixture players `pl_0417` and `pl_1102`, which `CaptureFlowIT` uses as contributors.
- **The 65 existing integration tests stay green and unchanged** (`DevSecurityIT` 5, `OidcSecurityIT` 11, `CaptureFlowIT` 6, `OutboxRelayIT` 5, `PlayersIT` 15, `ProposalsIT` 17, `PointsIT` 6). Only `PlayersIT` gains cases (WK3-7). If an existing case has to change, stop and ask.

## 1. Current state (checked on Day 1, Wednesday 2 December 2026)

- `main` is at `8d1655e` ("Merge pull request #27 ..."), in sync with `origin` (`github.com/AlexandruCL/CityConquest`). Merged since Week 2: W1 #23 (hand-offs) and #24 (`PointsIT` lock fix), W3 Week 2 (#25), W2 Week 2 (#26), W5's Week 3 prompt (#27).
- Branch cleanup (Day 1, Ionut's request): the eleven merged `w1/*` branches are deleted locally and on `origin`. Local `main` is at `8d1655e`. The `*/target` build outputs are deleted (they come back with `./mvnw`).
- **Week 2 left:** every WK2 ID is done. Still Blocked: the contracts workshop (WK1-2.c), `ResyncHex` fields (answered now by Ionut's Day 1 decision), proposal payloads (W2 drafts on `main`), and the issuer/JWKS split for other lanes' resource servers.
- **The ledger today** (`ledger/`, Spring Boot 4.1.2, Java 25):
  - `capture/CaptureService.java`:
    - The capture transaction: `processed_command` dedup, then `INSERT hex ... ON CONFLICT DO NOTHING`.
    - Then `UPDATE hex ... WHERE owner_version = :seen AND masked = false`. On success it writes `capture` (`contributors` = the command's `[{playerId, sanctionVersion}]` as jsonb), `HexCaptured` (key `cmd.region()`) and `HexOwner` (key h3). On failure it writes `CaptureRejected` `STALE` with `currentOwnerVersion`.
    - It does not read `player`, `sanction` or `capture_hold`.
  - `proposal/ProposalController.java` (369 lines): create, approve, reject. Approve:
    - Takes one `Instant now` (truncated to ms) at the start.
    - For `SANCTION`, it runs `UPDATE player SET sanction_version = sanction_version + 1 ... RETURNING` per player, in sorted order, and inserts `sanction` with `starts_at` = `now`.
  - `kafka/CommandListener.java`: `CaptureCompleted` and `AwardTeamPoints`; anything else is logged and skipped.
  - `outbox/OutboxWriter.append(type, key, aggregateId, aggregateVersion, payload)`.
  - `outbox/OutboxRelay.java`:
    - Advisory-lock leader. Polls every 200 ms, 100 rows. Sends with `send(topic, key, payload)` and waits 10 s for the broker's ack.
    - At-least-once. Has no switch to turn it off.
  - `points/`: the minute job and `PointsService`, which sums `weight` of unmasked owned hexes.
  - `auth/SecurityConfig.java`: one filter chain. Any path not listed needs an authenticated caller, so `/internal/**` already needs a token.
  - `player/PlayerController.java`: `POST /v1/players` and `GET /v1/players/me`. The latter returns `id`, `handle`, `teamId`, `status`, `sanctionVersion`, `joinedAt`.
  - Migrations V1 to V4:
    - `capture` has no `region` column.
    - `hex.weight` is `integer` (default 1).
    - `capture_hold` has `player_id`, `starts_at`, `until`, `proposal_id`.
    - `domain_event` has no `traceparent`.
  - Logs are Spring Boot's plain text.
- **Tests:** 65 integration tests (see section 0), no unit tests. Shared setup is `support/LedgerIntegrationTest.java`:
  - Static PostgreSQL 17 and Redpanda `v26.2.7` containers, package-private.
  - One cached Spring context with a running relay.
  - `ledger.points.enabled=false`.

  Also in `support/`: `Fixtures`, `Http`, `TestTokens`.
- **What other lanes built against W1, or asked of it** (read on Day 1):
  - **W3** (`fabi/GLOSSARY.md` decisions 26, 27; `plan/W1-ledger.md` note; `contracts/topics.md`):
    - zone-engine reads `CaptureRejected` (`h3`, `captureId`, `currentOwnerVersion`). It drops that pending capture and moves nothing until an owner record of at least that version arrives on `hex.owners.v1`. An owner record with an equal version and the same `masked` is ignored.
    - It reads `CaptureReverted` (only `h3`, else `aggregateId`) and clears that hex's progress. A pending capture stays pending.
    - Asked: publish the restored owner on `hex.owners.v1` with a new `owner_version`.
    - Asked: raise `owner_version` on unmask, because the engine's `commandId` is `cap-<h3>-<seenOwnerVersion>-<team>`.
    - The engine computes `region` with the H3 library. The fixtures' `861ec2a17ffffff` is not the true res-6 parent of `891ec2a1d23ffff`; W3 says the true parent is `861ec2a1fffffff`.
    - W3 does not need `ResyncHex`.
  - **W2** (`abud/GLOSSARY.md`, `contracts/asyncapi/play.yaml`):
    - The gateway reads `PlayerJoined` and `PlayerSanctioned`. It sends `alert` SANCTIONED to the player and `hexCaptured` from `HexCaptured`.
    - Under `AUTH=oidc` it calls `/v1/players/me` with the player's own token.
    - Asked by W5 and agreed: an `alert` `CAPTURE_REVERTED` built from `CaptureReverted`, with `h3`, the restored `owner` and `ownerVersion`.
  - **W5** (`alex/week_3/week_3_prompt.md`, `alex/GLOSSARY.md` W3 D1):
    - Asked and agreed by Ionut: `sanctions` on `GET /v1/players/me`. Each entry has `level`, `startsAt`, `endsAt` (null for `WARN`), `proposalId`. List active sanctions plus those that ended in the last 30 days, newest `startsAt` first. Never list `SHADOW_FLAG`.
    - W5 drafts the field in `contracts/openapi/ledger.yaml` (WK3-9.a.1). It is not on `main` on Day 1. Its mock serves the field until W1 lands it.
    - `make load-zones` writes W4's `readdb` table and the `Makefile`; Ionut agreed.
    - `propose_hex_mask` takes 1 to 30 hexes and a `reason` (`TRANSIT`, `UNSAFE`, `PRIVATE`). `propose_hex_weight` takes `weight` 0.25 to 3 and `until` (`contracts/mcp/tools.json`).
  - **W4** (`ionut/GLOSSARY.md` "From other lanes"):
    - arena-query deduplicates `HexCaptured`, `CaptureReverted`, `TeamPointsAwarded` and `PlayerSanctioned` on `type:aggregateId:aggregateVersion`. It reads `captureId` from `CaptureReverted`.
    - Its `hex.owners.v1` projection keeps a record only when its version is higher (`ProjectionStore`: `excluded.version > target.version`).
- **The project subagents** `.claude/agents/ionut-{infra,ledger,tests}.md` (local, gitignored) still carry Week 2 rules: they forbid "fencing by `sanctionVersion` ..., the revert saga and `CaptureReverted`; `ResyncHex`; ..." and point to the Week 2 prompt. WK3-0 updates them.
- Tools: checked again in WK3-0. In Week 2 they were JDK 25.0.5, GNU make 4.4.1, Docker 29.9.3 with Compose v5.7.1, `gh`, `pdftotext`, `python` with PyYAML.

### Ionut's decisions (Day 1)

| Decision | Value |
|---|---|
| Fencing | All four sanction levels fence. A contributor is fenced when their current `sanction_version` is greater than the `sanctionVersion` the engine sent for them |
| Recompute | Fenced contributors are dropped. If at least one contributor remains, the capture is accepted with the remaining ones. If none remains, the capture is refused: `CaptureRejected` reason `SANCTIONED`, the hex's `owner_version` + 1 with the owner unchanged, and a `HexOwner` |
| Unknown contributors | A contributor with no `player` row counts as `sanction_version` 0 and never held. The 65 tests and the fixture replay stay as they are |
| Revert saga | Runs inside the approve transaction of a `SANCTION`. The capture transaction locks its contributors' `player` rows `FOR SHARE` before it touches `hex`, so a capture and a sanction cannot pass each other. For each sanctioned player, approve finds the `ACCEPTED` captures naming them with `engine_ts` ≥ the sanction's `starts_at`. A capture with no clean contributor left becomes `REVERTED`: if it is still the hex's latest capture, the owner goes back to `from_team` with `owner_version` + 1, `CaptureReverted` and `HexOwner`; otherwise only `CaptureReverted`, owner unchanged |
| Capture hold | A hold active at the capture's `engineTs` (`starts_at` ≤ `engineTs` < `until`) fences that player in the capture transaction. A hold never reverts an accepted capture |
| Mask and weight | Week 3 builds the ledger operations (mask, unmask, set weight) with `HexMasked`, `HexWeightChanged` and `HexOwner`, tested directly. Each change raises `owner_version`. A mask keeps the owner. The proposal types are Week 4 |
| Hex weight | An integer from 0 to 10, no `until`. The difference from W5's draft (0.25 to 3 with `until`) is settled with W4 and W5 before Week 4 (Blocked) |
| `OutboxCrashIT` | The built ledger jar runs as a child JVM and is killed with `destroyForcibly`. Case 1, killed after commit and before publish: every event is published exactly once. Case 2, killed while publishing: no event is lost; duplicates (same `eventId`) stay within one batch of 100. No Kafka transactions |
| `ResyncHex` | Minimal: `type`, `commandId`, `h3`, `region` on `game.commands.v1`, key = region, deduplicated by `commandId`. The ledger writes the hex's current `HexOwner` again |
| `GET /internal/hexes/{h3}` | Any authenticated caller, both modes. 200 with `h3`, `ownerTeam`, `ownerVersion`, `weight`, `masked`. An unknown hex gives 200 with the defaults. A malformed H3 gives 400 |
| Hazard test sizes | The design's sizes, in CI: H2 200 contested captures, H3 1,000 runs, H9 10% duplicated commands. If one test takes more than 2 minutes, stop and ask |
| JSON logs | Spring Boot's built-in structured logging. `traceparent` is read from the HTTP header or the Kafka record header, else generated. It is stored on `domain_event` and sent by the relay as a Kafka header |
| `sanctions` on `/v1/players/me` | Built in this block as W5's draft describes. W1 writes the `ledger.yaml` part if W5's draft has not landed |
| Branch | `w1/week-3` from `origin/main` (`8d1655e`), one PR |

Recorded earlier and still in force: `player.id` is the token subject; delivery is at least once and consumers dedupe; the session never merges into `main`; hex rows are created on first touch with `owner_version` 0; team IDs `RED`, `BLUE`, `GREEN`.

### Smaller values this prompt fixes

They are not in the plan or the design. **Ionut confirms them by approving this prompt.** An agent that finds one of them wrong stops and reports.

| Value | Setting |
|---|---|
| Fencing query | In the capture transaction, after the dedup insert and before anything touches `hex`: `SELECT id, sanction_version FROM player WHERE id = ANY(:ids) ORDER BY id FOR SHARE`. Then `SELECT DISTINCT player_id FROM capture_hold WHERE player_id = ANY(:ids) AND starts_at <= :engineTs AND until > :engineTs`. A contributor is fenced when their row's `sanction_version` > the command's value for them, or when a hold matches. Lock order is player rows, then the `hex` row. Approve updates player rows first and `hex` second, so the two cannot deadlock |
| Accepted with fewer contributors | `capture.contributors` stores only the remaining contributors, as the command's objects. `HexCaptured.contributors` lists only their IDs. Nothing records the fenced ones on an accepted capture |
| `SANCTIONED` refusal | One transaction: `processed_command` row; `INSERT hex ... ON CONFLICT DO NOTHING`; `UPDATE hex SET owner_version = owner_version + 1 WHERE h3 = ? RETURNING` (owner, weight, `masked` unchanged); `CaptureRejected` (key `cmd.region()`) with `reason` `SANCTIONED`, `currentOwnerVersion` = the new version and `fencedPlayers` = the fenced IDs, sorted; `HexOwner` with the new version. No `capture` row. The version check is skipped: a refusal does not need it |
| Order of checks | Dedup, then fencing, then the version check. A command that is both stale and fully fenced is answered `SANCTIONED` |
| Revert scan | `SELECT ... FROM capture WHERE status = 'ACCEPTED' AND engine_ts >= :startsAt AND contributors @> jsonb_build_array(jsonb_build_object('playerId', :player)) ORDER BY engine_ts, id FOR UPDATE`. Backed by a GIN index (`jsonb_path_ops`) on `capture.contributors` |
| Clean contributor (revert) | A contributor of the capture other than a player sanctioned by this approval, whose current `sanction_version` equals the value stored on the capture, and with no hold active at `engine_ts`. Players without a row are clean. If one is left, the capture stays `ACCEPTED`, unchanged, and no event is written |
| Revert step | `UPDATE capture SET status = 'REVERTED'`. If `hex.owner_version` = `capture.version`: `UPDATE hex SET owner_team = capture.from_team, owner_version = owner_version + 1, captured_at = null`, then `HexOwner` with the new version. Otherwise the hex is untouched. Then `CaptureReverted`. One approval sanctioning two players reverts a capture at most once |
| Region | `ledger/.../hex/Region.java`: `Region.of(h3)` returns the res-6 parent by bit operations on the 64-bit index: resolution field set to 6, digits 7 to 15 set to 7. It is used for every event key the ledger makes up itself (`CaptureReverted`, `HexMasked`, `HexWeightChanged`). Captures and `ResyncHex` keep the `region` their command carries. A unit test checks `891ec2a1d23ffff` → `861ec2a1fffffff` and one more pair computed with the H3 library's documented example, which the agent looks up and cites |
| `CaptureReverted` | Key = `Region.of(h3)`. `aggregateId` = h3. `aggregateVersion` = the reverted capture's `version` (unique per hex, so W4's dedupe key is unique). Fields of the seam |
| Mask operation | `HexService.setMasked(List<String> h3s, boolean masked, String reason, String proposalId)`. 1 to 30 hexes, each matching `^[0-9a-f]{15}$`. `reason` is one of `TRANSIT`, `UNSAFE`, `PRIVATE` when masking and `null` when unmasking. `proposalId` may be `null`. Per hex, in one transaction for the whole list: create the row if missing. If `masked` already has that value, nothing changes and nothing is written. Otherwise set it, `owner_version` + 1, then `HexMasked` and `HexOwner`. Anything invalid throws `IllegalArgumentException` before any write |
| Weight operation | `HexService.setWeight(List<String> h3s, int weight, String proposalId)`. Same list rules. `weight` 0 to 10. The same weight changes nothing. Otherwise `owner_version` + 1, then `HexWeightChanged` and `HexOwner` |
| Database bounds | V5 adds `CHECK (weight BETWEEN 0 AND 10)` on `hex` |
| `ResyncHex` handling | `processed_command` dedup by `commandId`. If the hex row exists: one `HexOwner` with its current values and current `owner_version` (no bump). If not: nothing is written and one line is logged at INFO |
| `GET /internal/hexes/{h3}` | `h3` must match `^[0-9a-f]{15}$`, else 400 problem+json. Unknown hex: `{"h3": ..., "ownerTeam": null, "ownerVersion": 0, "weight": 1, "masked": false}`. Reads only, so no row is created. In `hex/HexController.java`. No change to `SecurityConfig` |
| `sanctions` on `/me` | `SELECT level, starts_at, ends_at, proposal_id FROM sanction WHERE player_id = ? AND level <> 'SHADOW_FLAG' AND ((ends_at IS NULL AND starts_at > now() - interval '30 days') OR ends_at > now() - interval '30 days') ORDER BY starts_at DESC, id`. A `WARN` (`ends_at` null) is listed for 30 days after `starts_at`. Always present, `[]` when empty. Timestamps as the other fields of `/me` |
| `traceparent` | Format `^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$`. A missing or malformed value is replaced by `00-<32 random hex>-<16 random hex>-01`. The ledger forwards the value unchanged: no new span ID. It is in the MDC under `traceparent` for each HTTP request, each consumed record and each points tick, and is cleared afterwards. `OutboxWriter` stores the current MDC value in `domain_event.traceparent` (null when there is none, as for rows written before V5). The relay adds a `traceparent` header when the column is not null. `PointsJob` sends its tick's value as a header on `AwardTeamPoints` |
| Log format | `logging.structured.format.console: ecs` in `application.yml`. Every log line is one JSON object; the MDC `traceparent` appears in it. Check the ECS key name in the Boot 4.1 docs and record it |
| Relay switch | `ledger.relay.enabled: ${RELAY_ENABLED:true}`. When false, the relay bean exists but never polls. Compose does not set it |
| `OutboxCrashIT` setup | No Spring context in the test JVM. It uses the shared containers (`support/` exposes them through a public accessor) and its own database `crashdb`, created on the shared PostgreSQL. That way the cached contexts' relays never see its rows; advisory locks are per database. Children run `java -jar target/game-ledger-0.1.0-SNAPSHOT.jar`, using the `java` of the test JVM (`ProcessHandle.current().info().command()`), with env `GAMEDB_URL`/`USER`/`PASSWORD` for `crashdb`, `KAFKA_BOOTSTRAP`, `AUTH=dev`, `POINTS_ENABLED=false`, `SERVER_PORT=0`, `SPRING_KAFKA_CONSUMER_GROUP_ID=cc-ledger-crash`, `SPRING_KAFKA_CONSUMER_AUTO_OFFSET_RESET=latest` (so a child never replays the commands earlier test classes left on `game.commands.v1`; `KafkaConfig` uses Boot's consumer factory, so the setting applies) and `RELAY_ENABLED` as each case needs. Events are created with `POST /v1/players` joins, so each gives one `PlayerJoined`. The child's port is read from its log line. Output goes to `target/crash-<n>.log` |
| `OutboxCrashIT` case 1 | `killAfterCommitPublishesEveryEventOnce`: child A (relay off) commits 200 joins and is killed with `destroyForcibly`. 200 `PlayerJoined` rows, 0 published. Child B (relay on) publishes them. Each of the 200 `eventId`s is on `game.events.v1` exactly once, and `published_at` is set on all 200 |
| `OutboxCrashIT` case 2 | `killWhilePublishingLosesNothing`: child A (relay off) commits 1,000 joins and is killed. Child B (relay on) is killed when between 100 and 900 rows are published. Child C (relay on) finishes. Every one of the 1,000 `eventId`s is on the topic at least once, and at most 100 appear twice |
| H2 test | `hazard/H2StaleCaptureIT.ledgerNeverAcceptsTwoCapturesForOneVersion`. 20 hexes, 200 `CaptureCompleted` sent through Kafka: for each hex, rounds of competing commands from two or three teams with the same `seenOwnerVersion`, as a restarted engine resends with an old version, each with its own `commandId`, shuffled within the hex's region key. Then, per hex: the `ACCEPTED` `capture` versions are 1..n with no gap and no repeat, `hex.owner_version` = n, and every other command produced one `CaptureRejected` `STALE` |
| H3 test | `hazard/H3SanctionRaceIT.sanctionedContributorNeverCounts`. 1,000 runs, each with its own player (joined by HTTP) and its own hex. A `SANCTION` proposal is created `PENDING` beforehand. Two threads start on a latch: one approves through HTTP as `dev-moderator`; the other calls `CaptureService.capture` directly with the player as only contributor (`sanctionVersion` 0) and `engineTs` = the latch time + 50 ms. Pass when, in every run, the capture was refused `SANCTIONED` or accepted and then `REVERTED` (with `CaptureReverted`), or `engineTs` < the sanction's `starts_at` and the capture stands. Never an `ACCEPTED` capture naming the player with `engine_ts` ≥ `starts_at`. The test prints how many runs ended each way |
| H9 test | `hazard/H9DuplicateCommandsIT.duplicatesGiveTheSamePointsAsACleanRun`. A fixed list of 300 `CaptureCompleted` over 30 hexes (fixed seed). Run 1 (clean): send them, wait until all are processed, then send `AwardTeamPoints` for 3 minutes and wait. Snapshot `hex`, `team_points`, `capture` and the count of `domain_event` per type. Run 1 starts from the state `@BeforeEach` leaves (`capture`, `hex`, `domain_event`, `processed_command` empty) plus an empty `team_points`. Between the runs, truncate the same five tables. Run 2: the same list with 10% of commands sent again (same `commandId`, later in the same key's order) and each award sent twice. Both snapshots must be equal. Captures are sent before awards because the two use different partitions (Week 2 Changes row) |
| Fixture file names | `game.commands.v1/861ec2a17ffffff__resync-hex.json` (`h3` `891ec2a1d23ffff`, `region` `861ec2a17ffffff` as the capture fixtures). `game.events.v1/861ec2a17ffffff__capture-rejected-sanctioned.json`, `861ec2a1fffffff__capture-reverted.json`, `861ec2a1fffffff__hex-masked.json`, `861ec2a1fffffff__hex-weight-changed.json` |
| Subagent files | WK3-0 updates `.claude/agents/ionut-*.md` for Week 3: documents point to this prompt, the "Week 3 is Week 3" rule replaces the Week 2 one, no new library. Scope and other rules stay the same |

## 2. Documents to read (and only these)

| Doc | Which part | Needed for |
|---|---|---|
| `IMPLEMENTATION_PLAN.md` | Section 2; section 3, Week 3 goal and the W1 row; sections 4, 5, 6 | All |
| `plan/W1-ledger.md` | Whole file, including the "From W3 (Week 2)" note | All |
| `ionut/GLOSSARY.md` | Whole file | All |
| `ionut/week_2/week_2_prompt.md` | Section 1 "Smaller values" and the seam | WK3-1, WK3-3 |
| `abud/GLOSSARY.md`, `fabi/GLOSSARY.md`, `alex/GLOSSARY.md` | Hand-offs, Messages, Decisions and the rows that name W1 or Ionut | WK3-0, WK3-last |
| `alex/week_3/week_3_prompt.md` | Section 1 rows "Capture reversed", "Sanctions on the profile", "`ledger.yaml` draft"; WK3-9 | WK3-7, WK3-10 |
| `contracts/` | Whole folder | All |
| `engine/src/main/java/cityconquest/engine/hex/HexState.java`, `engine/src/main/java/cityconquest/engine/kafka/Json.java` | How the engine reads `CaptureRejected`, `CaptureReverted` and owner records | WK3-1, WK3-2, WK3-3, WK3-6 |
| `engine/src/test/java/cityconquest/engine/kafka/JsonTest.java` | `readsTheLedgerEventFixtures` | WK3-1 |
| `query/src/main/java/cityconquest/query/ArenaEvent.java`, `ProjectionStore.java` | What arena-query reads from `CaptureReverted` and `HexOwner` | WK3-1, WK3-3, WK3-6 |
| The code under `ledger/` | Whole | All ledger tasks |
| The design | §3.4 (paths to the writer, capture steps 1 to 5, consistency table, saga), §3.5 (event catalog), §3.6 (H2, H3, H9, H11), §3.7 (`gamedb`), §3.8 (ledger API), §3.12 (masked hexes), §3.13 (observability, logs) | All |
| Spring Boot 4.1, Spring for Apache Kafka, PostgreSQL reference documentation | Structured logging, record headers, `FOR SHARE`, GIN `jsonb_path_ops`, advisory lock scope | WK3-2 to WK3-9 |

## 3. Checklist

### Plan coverage

| Plan line | Days | Subtasks |
|---|---|---|
| Section 2 item 1 (contract drafts) for the new Week 3 messages; W3's and W5's asks | 0.25 | WK3-1.a |
| Section 3, W1 Week 3: "Fencing by `sanctionVersion`"; Week 2's deferred "captures ignore held players" | 0.50 | WK3-2.a |
| Section 3, W1 Week 3: "the revert saga (recompute without sanctioned players, `CaptureReverted`)" | 1.00 | WK3-1.b, WK3-3.a |
| Section 3, W1 Week 3: "H2, H3, H9 ... tests" | 0.75 | WK3-4.a |
| Section 3, W1 Week 3: "`ResyncHex`; `GET /internal/hexes/{h3}`" | 0.25 | WK3-5.a |
| Section 3, W1 Week 3: "`HexMasked`, `HexWeightChanged` events" | 0.50 | WK3-6.a |
| Day 1 decision: `sanctions` on `GET /v1/players/me` (not in the plan's W1 row; W5 depends on it) | 0.25 | WK3-7.a |
| Section 4: "Structured JSON logs with `traceparent` ... ledger, Week 3" | 0.50 | WK3-8.a |
| Section 3, W1 Week 3: "`OutboxCrashIT` (kill after commit, every event published once)"; H11 | 0.50 | WK3-9.a |
| Section 4: "OpenAPI / AsyncAPI docs, each owner for their service" | 0.25 | WK3-10.a |
| Section 3, W1 Week 3 "Done when": "H2, H3, H9, H11 tests green" | in WK3-last | WK3-last |
| Section 5: hazard tests pass and are listed (README in Week 4); consumers idempotent; failing messages to a DLT | spread | WK3-4, WK3-5, WK3-last |

Total: 4.75 days of tasks.

Not in this block: see "Week 3 is Week 3" in section 0.

Order:

- WK3-0, then on `w1/week-3`: WK3-1, WK3-2, WK3-3, WK3-4, WK3-7, WK3-5, WK3-6, WK3-8, WK3-9, WK3-10, WK3-last.
- Fencing and the saga come first because the hazard tests prove them. `sanctions` comes next because W5's app waits on it.
- No agent tasks run in parallel: there is one working tree and one `ledger/target`. Each agent task starts after the one before it has passed its verify command.

### Seam: Week 3 messages and endpoints (input of WK3-1.a.1 and every later task)

Every event below also carries `eventId` (a UUID) and `ledgerTs` (UTC), added by `OutboxWriter`. Timestamps are UTC strings ending in `Z`.

`CaptureRejected` with reason `SANCTIONED` on `game.events.v1`, key = the command's `region`. The Week 1 fields stay. `reason` gains `SANCTIONED`. `fencedPlayers` is new and present only for `SANCTIONED`:

```json
{ "type": "CaptureRejected", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 2,
  "captureId": "cap-891ec2a1d23ffff-1-RED", "h3": "891ec2a1d23ffff", "region": "861ec2a17ffffff",
  "reason": "SANCTIONED", "currentOwnerVersion": 2, "fencedPlayers": ["pl_0417"],
  "ledgerTs": "2026-12-10T09:00:01.010Z" }
```

`CaptureReverted` on `game.events.v1`, key = `Region.of(h3)`. `ownerTeam` and `ownerVersion` are the hex's values after the revert (restored when `restored` is true, else unchanged). `ownerTeam` may be `null`:

```json
{ "type": "CaptureReverted", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 1,
  "captureId": "cap-891ec2a1d23ffff-0-BLUE", "h3": "891ec2a1d23ffff", "region": "861ec2a1fffffff",
  "revertedTeam": "BLUE", "ownerTeam": null, "ownerVersion": 2, "restored": true,
  "reason": "SANCTIONED", "playerIds": ["pl_0417"], "proposalId": "prop_<uuid>",
  "ledgerTs": "2026-12-10T09:00:00.010Z" }
```

`HexMasked` on `game.events.v1`, key = `Region.of(h3)`. `reason` is `null` when unmasking; `proposalId` may be `null`:

```json
{ "type": "HexMasked", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 3,
  "h3": "891ec2a1d23ffff", "region": "861ec2a1fffffff", "masked": true, "reason": "TRANSIT",
  "ownerTeam": "BLUE", "ownerVersion": 3, "proposalId": null,
  "ledgerTs": "2026-12-10T10:00:00.010Z" }
```

`HexWeightChanged` on `game.events.v1`, key = `Region.of(h3)`:

```json
{ "type": "HexWeightChanged", "eventId": "<uuid>",
  "aggregateId": "891ec2a1d23ffff", "aggregateVersion": 4,
  "h3": "891ec2a1d23ffff", "region": "861ec2a1fffffff", "weight": 2, "previousWeight": 1,
  "ownerTeam": "BLUE", "ownerVersion": 4, "proposalId": null,
  "ledgerTs": "2026-12-10T10:05:00.010Z" }
```

Each of the four is followed in the same transaction by a `HexOwner` on `hex.owners.v1` (key = h3) with the new `ownerVersion`. The exceptions are a `CaptureReverted` with `restored` false and an unchanged mask or weight, which write nothing.

`ResyncHex` on `game.commands.v1`, key = `region`:

```json
{ "type": "ResyncHex", "commandId": "resync-891ec2a1d23ffff-0193c8",
  "h3": "891ec2a1d23ffff", "region": "861ec2a17ffffff" }
```

`GET /internal/hexes/{h3}`, any valid token:

```http
GET /internal/hexes/891ec2a1d23ffff
Authorization: Bearer dev-zone-engine

200 { "h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 4, "weight": 2, "masked": false }
```

`GET /v1/players/me` gains `sanctions` (always present):

```json
{ "id": "pl_0417", "handle": "ana", "teamId": "BLUE", "status": "ACTIVE", "sanctionVersion": 2,
  "joinedAt": "2026-12-09T17:00:00Z",
  "sanctions": [
    { "level": "SUSPEND_24H", "startsAt": "2026-12-10T09:00:00Z", "endsAt": "2026-12-11T09:00:00Z", "proposalId": "prop_<uuid>" },
    { "level": "WARN", "startsAt": "2026-12-09T20:00:00Z", "endsAt": null, "proposalId": "prop_<uuid>" } ] }
```

Settings seam: WK3-1.b.1 adds these keys to `ledger/src/main/resources/application.yml`, and no later agent edits that file:

- `ledger.relay.enabled: ${RELAY_ENABLED:true}`
- `logging.structured.format.console: ecs`

No agent edits `ledger/pom.xml` in this block.

### 3.1 Subagents

Ionut asks you to delegate: each agent task below goes to the project subagent named for it, started with the Agent tool. This session coordinates. It starts the agents, puts their questions to Ionut, re-runs the checks, writes the glossary and does WK3-0 and WK3-last. It does not implement the agent tasks itself.

| Subagent | Kind of work | Model | New or reused |
|---|---|---|---|
| `ionut-infra` | Contract files and fixtures, OpenAPI | Sonnet 5.5 | reused, updated in WK3-0 |
| `ionut-ledger` | Spring Boot code of `game-ledger` | Sonnet 5.5 | reused, updated in WK3-0 |
| `ionut-tests` | JUnit 5 and Testcontainers tests of `game-ledger` | Sonnet 5.5 | reused, updated in WK3-0 |

Agent tasks:

| Agent task | Subagent | What | Files it alone may edit | Runs |
|---|---|---|---|---|
| WK3-1.a.1 | `ionut-infra` | Week 3 contract drafts and fixtures | `contracts/schemas/{CaptureReverted,HexMasked,HexWeightChanged,ResyncHex}.schema.json`, `contracts/schemas/CaptureRejected.schema.json`, `contracts/topics.md`, `contracts/README.md`, the five fixture files of "Fixture file names" | first, after WK3-0 |
| WK3-1.b.1 | `ionut-ledger` | V5 migration, settings, `Region` | `ledger/src/main/resources/db/migration/V5__week3.sql`, `ledger/src/main/resources/application.yml`, `ledger/src/main/java/cityconquest/ledger/hex/Region.java` | after WK3-1.a.1 |
| WK3-2.a.1 | `ionut-ledger` | Fencing and held players in the capture transaction | `ledger/src/main/java/cityconquest/ledger/capture/**` | after WK3-1.b.1 |
| WK3-2.a.2 | `ionut-tests` | Fencing tests | `ledger/src/test/java/cityconquest/ledger/capture/FencingIT.java` | after WK3-2.a.1 |
| WK3-3.a.1 | `ionut-ledger` | Revert saga | `ledger/src/main/java/cityconquest/ledger/capture/**`, `ledger/src/main/java/cityconquest/ledger/proposal/ProposalController.java` (the one call in approve) | after WK3-2.a.2 |
| WK3-3.a.2 | `ionut-tests` | Revert saga tests | `ledger/src/test/java/cityconquest/ledger/capture/RevertSagaIT.java` | after WK3-3.a.1 |
| WK3-4.a.1 | `ionut-tests` | H2, H3, H9 | `ledger/src/test/java/cityconquest/ledger/hazard/**` | after WK3-3.a.2 |
| WK3-7.a.1 | `ionut-ledger` | `sanctions` on `/me` | `ledger/src/main/java/cityconquest/ledger/player/PlayerController.java` | after WK3-4.a.1 |
| WK3-7.a.2 | `ionut-tests` | `sanctions` tests | `PlayersIT.java` (add three cases, change none) | after WK3-7.a.1 |
| WK3-5.a.1 | `ionut-ledger` | `ResyncHex` and `GET /internal/hexes/{h3}` | `ledger/src/main/java/cityconquest/ledger/hex/**`, `ledger/src/main/java/cityconquest/ledger/kafka/CommandListener.java` (one `case`) | after WK3-7.a.2 |
| WK3-5.a.2 | `ionut-tests` | Hex read tests, `Region` unit test | `ledger/src/test/java/cityconquest/ledger/hex/HexReadIT.java`, `ledger/src/test/java/cityconquest/ledger/hex/RegionTest.java` | after WK3-5.a.1 |
| WK3-6.a.1 | `ionut-ledger` | Mask and weight operations | `ledger/src/main/java/cityconquest/ledger/hex/**` | after WK3-5.a.2 |
| WK3-6.a.2 | `ionut-tests` | Mask and weight tests | `ledger/src/test/java/cityconquest/ledger/hex/HexChangesIT.java` | after WK3-6.a.1 |
| WK3-8.a.1 | `ionut-ledger` | `traceparent` and JSON logs | `ledger/src/main/java/cityconquest/ledger/trace/**`, `outbox/OutboxWriter.java`, `outbox/OutboxRelay.java` (the header only), `kafka/CommandListener.java` (the header only), `points/PointsJob.java` (the header only) | after WK3-6.a.2 |
| WK3-8.a.2 | `ionut-tests` | `traceparent` tests | `ledger/src/test/java/cityconquest/ledger/trace/**` | after WK3-8.a.1 |
| WK3-9.a.1 | `ionut-ledger` | Relay switch | `outbox/OutboxRelay.java` (`ledger.relay.enabled` only) | after WK3-8.a.2 |
| WK3-9.a.2 | `ionut-tests` | `OutboxCrashIT` | `ledger/src/test/java/cityconquest/ledger/outbox/OutboxCrashIT.java`, `ledger/src/test/java/cityconquest/ledger/support/**` (a public accessor for the containers, nothing else) | after WK3-9.a.1 |
| WK3-10.a.1 | `ionut-infra` | OpenAPI for the Week 3 endpoints | `contracts/openapi/ledger.yaml` | after WK3-9.a.2 |

Rules for this session:

- Start each agent task with the Agent tool and its subagent's name as the agent type. The prompt you give it is the agent task block from this file, word for word, plus the seam above and the "Smaller values" rows the task names.
- If the Agent tool does not list one of these subagents, stop and ask Ionut to restart the session. Do not replace it with a general agent.
- If the work turns out to need a kind of subagent that does not exist, stop that agent task and ask Ionut. A new subagent is his decision.
- One agent task runs at a time. If a task turns out to need a file outside its list, the agent stops and reports.
- If a hazard test (WK3-4, WK3-9) finds a bug in the ledger, `ionut-tests` stops and reports. The fix goes to `ionut-ledger` as a new agent task with the failing test named. Ionut is told.
- Re-run each verify command yourself before you tick the box. For a rule that matters, check that the test fails when the rule is broken, then restore the code. Agent reports are evidence, not proof.
- When an agent lists a Blocked question, ask Ionut, record the answer in the glossary, and send it back to the agent. The other agent tasks carry on.

### WK3-0 Preflight (first, this session)

- [ ] `git status`, `git branch --show-current` (expect `w1/week-3`, no upstream), `git fetch origin`. List local changes. The expected ones are `ionut/week_3/week_3_prompt.md` and the Week 3 Decisions rows in `ionut/GLOSSARY.md`; commit those two files as the branch's first commit. If `origin/main` moved past `8d1655e`, merge it first and re-check section 1. Do not touch any other local change.
- [ ] Toolchain: `java -version` reports 25, `make --version` runs, `docker info` answers, `docker compose version` runs, `gh auth status` is logged in. If one fails, stop and tell Ionut.
- [ ] Baseline: `cd ledger && ./mvnw -B verify` gives `Tests run: 65, Failures: 0, Errors: 0`. `make up` gives every service healthy. Record both.
- [ ] Re-check section 1: new commits on `main`, the other glossaries (Hand-offs, rows naming W1), whether `contracts/` was frozen, whether W5's `sanctions` draft is in `ledger.yaml` now. If a frozen contract differs from the seam, stop and ask Ionut.
- [ ] Update `.claude/agents/ionut-infra.md`, `ionut-ledger.md`, `ionut-tests.md` as in the "Subagent files" row. Show Ionut the diff of the three files.
- Done when: the baseline is recorded, the three subagent files point to this prompt, and anything that differs from section 1 is listed.

### WK3-1 Contracts, schema and settings for Week 3 (0.25 d + part of the saga, branch `w1/week-3`)

#### WK3-1.a The Week 3 messages are on paper

**WK3-1.a.1** Week 3 contract drafts and fixtures. Subagent: `ionut-infra`. Files: as in the table.

- [ ] Four new schemas (`CaptureReverted`, `HexMasked`, `HexWeightChanged`, `ResyncHex`), JSON Schema draft 2020-12, written from the seam, in the style of the Week 1 and 2 schemas:
  - H3 and ID patterns where they apply; `date-time` strings ending in `Z`; versions as integers ≥ 0.
  - Team fields as the enum `RED`, `BLUE`, `GREEN`, nullable where the seam allows `null`.
  - `weight` and `previousWeight` integers 0 to 10; `reason` of `HexMasked` the enum `TRANSIT`, `UNSAFE`, `PRIVATE` or `null`.
  - No `additionalProperties: false`.
- [ ] `CaptureRejected.schema.json`: `reason` enum gains `SANCTIONED`; optional `fencedPlayers` (array of strings). Nothing else changes.
- [ ] The five fixtures of the "Fixture file names" row, each with exactly the fields its schema requires and allows from the seam. Check every fixture against its schema with the Week 2 checker approach (short Python script, no validator library), and say so in your report.
- [ ] `contracts/topics.md`:
  - Add the new messages to their topics, with keys: the command's `region` for `ResyncHex` and `CaptureRejected`; `Region.of(h3)` for `CaptureReverted`, `HexMasked`, `HexWeightChanged`.
  - State that each change of owner, mask or weight raises `owner_version` and writes `HexOwner`.
  - Leave W3's paragraph as it is.
- [ ] `contracts/README.md`:
  - Layout lines for the new files.
  - Under "Open for the workshop", the lines on `CaptureReverted` and on unmasking now point to the W1 drafts.
  - `ResyncHex` now has a W1 draft.
  - Add a line on the weight difference with W5's `propose_hex_weight`.
  - Status stays "DRAFT, not frozen".
- Verify: `python -c "import json,glob; [json.load(open(f)) for f in glob.glob('contracts/schemas/*.json')+glob.glob('contracts/fixtures/**/*.json', recursive=True)]; print(len(glob.glob('contracts/schemas/*.json')), 'schemas,', len(glob.glob('contracts/fixtures/**/*.json', recursive=True)), 'fixtures parse')"`. Paste the line and your fixture-against-schema output. Then `cd engine && ./mvnw -B verify`: `JsonTest.readsTheLedgerEventFixtures` reads every `game.events.v1` fixture. It is the only test in any lane that reads that folder (checked Day 1). The only other fixture readers are `fairplay`'s `DetectorTopologyTest` (`presence.pings.v1`, `fairplay.signals.v1`) and a comment in `engine`'s `H3CellsTest`. **If it fails, stop and ask Ionut** (in Week 2 he had W1 change that test, with Fabi reviewing).
- Done when: the four new schemas and five fixtures parse, each fixture matches its schema, and the engine build result is reported.

#### WK3-1.b `gamedb` can find captures by player and carry a trace

**WK3-1.b.1** V5 migration, settings, `Region`. Subagent: `ionut-ledger`. Files: as in the table.

- [ ] `V5__week3.sql`:
  - GIN index `capture_contributors` on `capture` using `contributors jsonb_path_ops`.
  - Index on `sanction (player_id, starts_at)`.
  - `domain_event.traceparent text` (nullable).
  - `CHECK (weight BETWEEN 0 AND 10)` on `hex`.
- [ ] `application.yml`: the keys of the settings seam.
- [ ] `hex/Region.java` as in the "Region" row (code only; the test is WK3-5.a.2).
- Verify: `cd ledger && ./mvnw -B verify` (65 ITs pass), then `make up && docker compose exec -T gamedb psql -U ledger -d gamedb -c '\d capture' -c 'select version, success from flyway_schema_history order by installed_rank'` and `docker compose logs game-ledger --tail 3`. The last lines are JSON.
- Done when: V5 applies on start-up, the logs are JSON, and the 65 ITs pass.

### WK3-2 Fencing by `sanctionVersion` and capture holds (0.50 d, branch `w1/week-3`)

#### WK3-2.a A sanctioned or held contributor does not count

**WK3-2.a.1** Fencing. Subagent: `ionut-ledger`. Files: `ledger/src/main/java/cityconquest/ledger/capture/**`.

- [ ] The capture transaction follows the "Fencing query", "Order of checks", "Accepted with fewer contributors" and "`SANCTIONED` refusal" rows, and the Day 1 decisions "Fencing", "Recompute", "Unknown contributors" and "Capture hold".
- [ ] The stale path and its `CaptureRejected` `STALE` are unchanged when nothing is fenced.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary: the 65 ITs pass unchanged.
- Done when: the build passes.

**WK3-2.a.2** Fencing tests. Subagent: `ionut-tests`. Files: `capture/FencingIT.java`.

- [ ] `FencingIT`, cases by name (captures through `CaptureService` or Kafka, players joined and sanctioned through the existing endpoints or JDBC):
  - `newerSanctionVersionDropsThatContributor`: two contributors, one fenced. The capture is `ACCEPTED` and `HexCaptured.contributors` holds only the other.
  - `allContributorsFencedIsRejectedAsSanctionedAndBumpsVersion`: no `capture` row. `CaptureRejected` `SANCTIONED` with `fencedPlayers` and `currentOwnerVersion` = old + 1. `HexOwner` with that version, owner unchanged.
  - `sameSanctionVersionCounts`.
  - `heldContributorIsDropped`.
  - `holdThatEndedBeforeEngineTsDoesNotFence`.
  - `unknownContributorCounts`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=FencingIT verify`. Paste the summary (6 tests).
- Done when: six tests pass. This session checks that `newerSanctionVersionDropsThatContributor` fails when the version comparison is removed, then restores the code.

### WK3-3 Revert saga (1.00 d with WK3-1.b, branch `w1/week-3`)

#### WK3-3.a A capture made with a sanctioned player is taken back

**WK3-3.a.1** Revert saga. Subagent: `ionut-ledger`. Files: `capture/**`, `proposal/ProposalController.java` (the one call).

- [ ] `capture/RevertSaga.java`, called from approve inside its transaction, after the `sanction_version` bumps. It gets the proposal ID, the sanctioned player IDs and `now`. It follows the "Revert saga" decision and the "Revert scan", "Clean contributor (revert)", "Revert step" and "`CaptureReverted`" rows.
- [ ] Approve's answer, its events and their order before the saga are unchanged. The saga's events come after `PlayerSanctioned` and before `ProposalApproved`/`ProposalApplied`. If that order is impossible without changing more of approve, stop and report.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary (65 + 6).
- Done when: the build passes.

**WK3-3.a.2** Revert saga tests. Subagent: `ionut-tests`. Files: `capture/RevertSagaIT.java`.

- [ ] `RevertSagaIT`, cases by name:
  - `sanctionAfterAcceptedCaptureRevertsAndRestoresOwner`: `capture` `REVERTED`, `hex` back to `from_team` with version + 1, `CaptureReverted` with the seam's fields and `restored` true, `HexOwner` with the new version.
  - `cleanContributorLeftKeepsTheCapture`: no event, status `ACCEPTED`.
  - `captureBeforeSanctionStartIsNotReverted`.
  - `revertOfACaptureNoLongerLatestKeepsTheOwner`: `restored` false, no `HexOwner`, `hex` unchanged.
  - `warnAlsoReverts`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=RevertSagaIT verify`. Paste the summary (5 tests).
- Done when: five tests pass. This session checks that `sanctionAfterAcceptedCaptureRevertsAndRestoresOwner` fails when the saga call is removed from approve, then restores the code.

### WK3-4 Hazards H2, H3, H9 (0.75 d, branch `w1/week-3`)

#### WK3-4.a The ledger's hazard tests prove the design's claims

**WK3-4.a.1** H2, H3, H9. Subagent: `ionut-tests`. Files: `ledger/src/test/java/cityconquest/ledger/hazard/**`.

- [ ] `H2StaleCaptureIT`, `H3SanctionRaceIT`, `H9DuplicateCommandsIT` as in the "H2 test", "H3 test" and "H9 test" rows. Fixed seeds; each prints its counts.
- [ ] Each test class runs in under 2 minutes. If one does not, stop and ask Ionut (Day 1 decision).
- Verify: `cd ledger && ./mvnw -B -Dit.test='H2StaleCaptureIT,H3SanctionRaceIT,H9DuplicateCommandsIT' verify`. Paste the summary (3 tests), each test's time, and the H3 counts per outcome.
- Done when: three tests pass. This session checks that `H3SanctionRaceIT` fails when `FOR SHARE` is removed from the fencing query, then restores the code. If it still passes, report it to Ionut with the counts: the race window may be too narrow to show, and the test is then weaker than it looks.

### WK3-7 `sanctions` on `GET /v1/players/me` (0.25 d, branch `w1/week-3`)

#### WK3-7.a The app can list a player's sanctions

**WK3-7.a.1** `sanctions`. Subagent: `ionut-ledger`. Files: `player/PlayerController.java`.

- [ ] `GET /v1/players/me` adds `sanctions` as in the seam and the "`sanctions` on `/me`" row. Nothing else in the answer changes.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK3-7.a.2** `sanctions` tests. Subagent: `ionut-tests`. Files: `PlayersIT.java` (add three cases, change none).

- [ ] `meListsActiveAndRecentSanctionsNewestFirst`, `meNeverListsShadowFlag`, `meDropsSanctionsEndedOverThirtyDaysAgo` (rows set up with JDBC; the last one includes a suspension that ended 31 days ago and a `WARN` that started 31 days ago).
- Verify: `cd ledger && ./mvnw -B -Dit.test=PlayersIT verify`. Paste the summary (18 tests).
- Done when: 18 tests pass.

### WK3-5 `ResyncHex` and `GET /internal/hexes/{h3}` (0.25 d, branch `w1/week-3`)

#### WK3-5.a Any service can re-read a hex's owner

**WK3-5.a.1** `ResyncHex` and the internal read. Subagent: `ionut-ledger`. Files: `hex/**`, `kafka/CommandListener.java` (one `case`).

- [ ] `CommandListener` passes `ResyncHex` to a `hex/` service as in the "`ResyncHex` handling" row; the same retry and DLT apply.
- [ ] `hex/HexController.java`: `GET /internal/hexes/{h3}` as in the seam and the "`GET /internal/hexes/{h3}`" row.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK3-5.a.2** Hex read tests and `Region` unit test. Subagent: `ionut-tests`. Files: `hex/HexReadIT.java`, `hex/RegionTest.java`.

- [ ] `HexReadIT`, cases by name:
  - `resyncRewritesTheCurrentHexOwner`.
  - `duplicateResyncIsIgnored`.
  - `resyncOfUnknownHexWritesNothing`.
  - `internalHexReturnsItsState`.
  - `internalUnknownHexReturnsDefaults`.
  - `internalMalformedH3Returns400`.
  - `internalHexNeedsAToken`: no token gives 401.
- [ ] `RegionTest` (surefire): `parentOfTheFixtureHex` and `parentOfTheLibraryExample`, as in the "Region" row.
- Verify: `cd ledger && ./mvnw -B -Dtest=RegionTest -Dit.test=HexReadIT verify`. Paste both summaries (2 unit, 7 IT).
- Done when: they pass.

### WK3-6 `HexMasked` and `HexWeightChanged` (0.50 d, branch `w1/week-3`)

#### WK3-6.a A masked or reweighted hex is announced with a new owner version

**WK3-6.a.1** Mask and weight operations. Subagent: `ionut-ledger`. Files: `hex/**`.

- [ ] `hex/HexService.java` with `setMasked` and `setWeight` as in the "Mask operation" and "Weight operation" rows and the seam. Public, so Week 4's proposal types can call them. No HTTP endpoint.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK3-6.a.2** Mask and weight tests. Subagent: `ionut-tests`. Files: `hex/HexChangesIT.java`.

- [ ] `HexChangesIT`, cases by name:
  - `maskBumpsVersionKeepsOwnerAndEmitsHexMasked`.
  - `unmaskBumpsVersionAgain`.
  - `maskingAMaskedHexChangesNothing`.
  - `captureOnAMaskedHexIsRejected`.
  - `weightChangeBumpsVersionAndEmitsHexWeightChanged`: also checks that the next points award uses the new weight.
  - `invalidChangesWriteNothing`: one sub-case each for 0 or 31 hexes, a bad H3, weight -1 or 11, an unknown reason.
- Verify: `cd ledger && ./mvnw -B -Dit.test=HexChangesIT verify`. Paste the summary (6 tests).
- Done when: six tests pass.

### WK3-8 JSON logs and `traceparent` (0.50 d, branch `w1/week-3`)

#### WK3-8.a A request's trace can be followed from the log to the event

**WK3-8.a.1** `traceparent`. Subagent: `ionut-ledger`. Files: as in the table.

- [ ] `trace/`: a servlet filter (HTTP) and a record interceptor or listener step (Kafka) that put `traceparent` in the MDC as in the "`traceparent`" row, and clear it afterwards. Add the filter to the Security chain only if a 401 or 403 line must carry it: report which you did.
- [ ] `OutboxWriter` stores it. `OutboxRelay` sends it as a header. `PointsJob` sets one per tick and sends it on `AwardTeamPoints`. Nothing else in those files changes.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK3-8.a.2** `traceparent` tests. Subagent: `ionut-tests`. Files: `trace/**`.

- [ ] `TraceparentIT`, cases by name:
  - `httpTraceparentReachesTheEventAndItsKafkaHeader`: a join with the header gives a `PlayerJoined` row with it and a record with the header.
  - `commandTraceparentReachesTheEvents`: a `CaptureCompleted` with the header gives `HexCaptured` and `HexOwner` with it.
  - `missingTraceparentIsGenerated`.
  - `malformedTraceparentIsReplaced`.
- Verify: `cd ledger && ./mvnw -B -Dit.test=TraceparentIT verify`. Paste the summary (4 tests).
- Done when: four tests pass.

### WK3-9 `OutboxCrashIT` (0.50 d, branch `w1/week-3`)

#### WK3-9.a Killing the ledger after commit loses no event (H11)

**WK3-9.a.1** Relay switch. Subagent: `ionut-ledger`. Files: `outbox/OutboxRelay.java` (`ledger.relay.enabled` only).

- [ ] As in the "Relay switch" row.
- Verify: `cd ledger && ./mvnw -B verify`. Paste the summary.
- Done when: the build passes.

**WK3-9.a.2** `OutboxCrashIT`. Subagent: `ionut-tests`. Files: as in the table.

- [ ] `OutboxCrashIT` as in the "`OutboxCrashIT` setup", "case 1" and "case 2" rows. Every child is killed or stopped in a `finally`, even when the test fails.
- Verify: `cd ledger && ./mvnw -B -Dit.test=OutboxCrashIT verify`. Paste the summary (2 tests), the time, and case 2's count of duplicates.
- Done when: two tests pass. This session checks that case 2 fails when the relay marks rows published before the send (a kill between the two then loses events), then restores the code.

### WK3-10 OpenAPI for the Week 3 endpoints (0.25 d, branch `w1/week-3`)

#### WK3-10.a The internal read and `sanctions` are documented

**WK3-10.a.1** OpenAPI. Subagent: `ionut-infra`. Files: `contracts/openapi/ledger.yaml`.

- [ ] `GET /internal/hexes/{h3}`: 200, 400, 401, the `Hex` schema. The tag `planned` is removed.
- [ ] `Player` gains `sanctions` as in the seam. If W5's draft is on `main`, keep its wording and remove "not implemented"; otherwise write it.
- [ ] An optional `traceparent` header on every operation, in one shared parameter.
- [ ] `matches/{id}/start` and `/stop` stay `planned`.
- Verify: `python -c "import yaml; d=yaml.safe_load(open('contracts/openapi/ledger.yaml')); print(d['openapi'], len(d['paths']), 'paths', [p for p,v in d['paths'].items() if any('planned' in (o.get('tags') or []) for o in v.values() if isinstance(o, dict))])"`, and the Week 2 ref check.
- Done when: the file parses, two paths are still `planned`, refs resolve, and the responses match `HexReadIT` and `PlayersIT`.

### WK3-last Integrate and hand over (last, this session)

- [ ] On `w1/week-3`, merge `origin/main` if it moved. Then `cd ledger && ./mvnw -B verify`: 65 + 6 + 5 + 3 + 3 + 7 + 6 + 4 + 2 = 101 ITs and 2 unit tests. `make down && make up` are green.
- [ ] Hazard checkpoint: paste the summaries of `H2StaleCaptureIT`, `H3SanctionRaceIT`, `H9DuplicateCommandsIT` and `OutboxCrashIT` from the full build, with their times. These four are the plan's "Done when".
- [ ] Saga checkpoint, dev mode, with `curl` on `127.0.0.1:8081` and `rpk`, on the running stack. The volumes keep Week 2's players (`pl_0417`, `pl_1102` were joined and sanctioned there), so this uses fresh IDs: `ck3_<HHMM>_a` and `ck3_<HHMM>_b` and a hex that `GET /internal/hexes` shows at version 0. Each player's starting `sanctionVersion` is read from `/me` (0 for a new player):
  1. Join both players (BLUE).
  2. Send a `CaptureCompleted` for the hex, contributors `_a` only with its current `sanctionVersion`, `seenOwnerVersion` 0, `engineTs` 1 minute in the future. `HexCaptured` appears (version 1).
  3. `dev-mcp-proposer` files a `SANCTION` of `_a`; `dev-moderator` approves it. `CaptureReverted` (`restored` true) and a `HexOwner` with version 2 appear, and the hex's owner is back to `null`.
  4. Send another capture of that hex with `_a` and its old `sanctionVersion`, `seenOwnerVersion` 2. `CaptureRejected` `SANCTIONED`, then `HexOwner` version 3.
  5. The same with `_a` (its new `sanctionVersion`) and `_b`, `seenOwnerVersion` 3: `HexCaptured` with both.
  6. `GET /internal/hexes/<h3>` shows version 4. `GET /v1/players/me` as `_a` lists the `SUSPEND_24H`.
- [ ] Logs: `docker compose logs game-ledger --no-log-prefix --tail 20 | python -c "import sys,json; [json.loads(l) for l in sys.stdin if l.strip()]; print('json ok')"`, and one line of step 3 shows the `traceparent` sent with the approve request.
- [ ] Push `w1/week-3` and open its PR. The PR lists what was verified, the hazard tests, the new events and their keys, and that `owner_version` now also moves on mask, unmask, weight and a `SANCTIONED` refusal.
- [ ] Glossary complete. Every ID of this prompt is under Done or Blocked. Hand-offs lists:
  - `CaptureRejected` `SANCTIONED` and `CaptureReverted` (W3 and W2: fields, keys, the `HexOwner` that follows).
  - `HexMasked`, `HexWeightChanged`, and that every owner, mask or weight change raises `owner_version` (W3, W4).
  - `ResyncHex` and `GET /internal/hexes/{h3}` (W3).
  - `sanctions` on `GET /v1/players/me` (W5: the mock can go).
  - `traceparent` in and out (all lanes).
  - The new fixtures and schemas.
- [ ] Ionut's checks, listed and not claimed:
  - The engine (`--profile w3`) clears a hex's progress on `CaptureReverted` and recovers after `SANCTIONED`.
  - W2's `alert` `CAPTURE_REVERTED` on a phone or the mock once W2 builds it.
  - The W5 app's Profile listing sanctions against the real ledger.
  - The events in Redpanda Console at `http://localhost:8080`.
- Done when: every box is ticked or listed as Ionut's, and the report below is posted.

## 4. Report

After each ID, post one line and add it to the glossary's Done table: `WK3-n done | verify: <command> → <summary line> | commit: <sha>`. End the block with:

- **Blocked:** one line each, the question and your recommendation. Known at Day 1:
  - Hex weight: W5's `propose_hex_weight` sends 0.25 to 3 with `until`; the ledger stores an integer 0 to 10 with no end. Recommendation: settle it with W4 and W5 before the Week 4 proposal types.
  - `POST /v1/matches/{id}/start` and `/stop`, and `ProposalExpired` (carried from Week 2, Week 4).
  - Resource servers in other lanes: issuer and JWKS URI apart (carried from Week 2).
  - The contracts workshop (carried from Week 1).
  - The fixtures' region `861ec2a17ffffff` is not the true parent of `891ec2a1d23ffff`. Recommendation: fix the old fixtures at the workshop; the new ledger-made keys use the true parent.
- **Not finished:** each ID, what is left, and its place in the cut order.
- **Checks for Ionut:** what you could not run here.
- **For the other lanes:** what W2, W3, W4 and W5 should know (new events, keys, the `owner_version` moves, `sanctions`, `traceparent`).

If a test or build cannot run on this machine, say so and list what you verified by reading the code.

## 5. Exit for Week 3

- H2, H3, H9 and H11 (`OutboxCrashIT`) are green in CI.
- A capture never counts a contributor whose sanction or hold the engine did not know about. A capture made only by such players is refused `SANCTIONED`, and the hex gets a new owner version.
- Approving a sanction reverts the captures it should, restores the owner when the capture is still the latest, and emits `CaptureReverted` and `HexOwner`.
- Mask, unmask and weight changes emit their events with a new owner version; points use the new weight.
- `ResyncHex` and `GET /internal/hexes/{h3}` work; `GET /v1/players/me` lists sanctions without `SHADOW_FLAG`.
- Ledger logs are JSON with `traceparent`, which reaches `domain_event` and the Kafka headers.
- The 65 Week 2 ITs pass unchanged (`PlayersIT` gains three cases).
- `contracts/` holds the Week 3 schemas, fixtures and `ledger.yaml`, still marked DRAFT.
- CI is green on the PR.
- Every row of "Plan coverage" is done, or listed as waiting or cut with its reason.
- `ionut/GLOSSARY.md` matches the state of the branch.
