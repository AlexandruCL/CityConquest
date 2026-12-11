# CityConquest final report: compliance matrix

W4 writes this report and every lane reviews it (`IMPLEMENTATION_PLAN.md` section 4). Each row of the design's Phase 5 compliance matrix says where the requirement is met, the evidence (a test, a verify output, a PR) and its status at the end of Week 4. Status words: **Met**, **Partial** (met in part, the gap is named), **Waiting** (built, the proof is a check still to run), **Missing** (not built; the owner is named).

Evidence that lives in a lane's glossary is cited as `<lane> <ID>` (for example `alex WK4-2`): `alex/GLOSSARY.md`, `ionut/GLOSSARY.md`, `abud/GLOSSARY.md`, `fabi/GLOSSARY.md`.

## Official requirements

| # | Requirement | Where it is met | Evidence | Status |
|---|---|---|---|---|
| 1 | Topic chosen and approved | The design (`C-CityConquest-design.pdf`), pitch §3.1 | Course approval is outside the repository | Met |
| 2 | HTTP APIs documented with OpenAPI (not MCP) | `contracts/openapi/`: `ledger.yaml` 0.2.0-draft, `query.yaml` 0.3.0, `agent.yaml` 0.4.0-draft, `engine.yaml`; the `/play` WebSocket in AsyncAPI (`contracts/asyncapi/play.yaml` 1.1.0) and the read side's Kafka inputs (`arena-query.yaml` 0.2.0) | `query` serves its own file at `GET /openapi.yaml`; lint of every file: waiting (alex Blocked WK4-9) | Partial: `fairplay.yaml` and the gateway's REST part (`GET /v1/connections/stats`) have no file (W2) |
| 3 | At least 3 distinct remote components | game-ledger, zone-engine, presence-gateway, fairplay-detector, arena-query, arena-console, arena-mcp, the agent | `make up` with profiles auth, w2, w3, w4, w5: 15 services `(healthy)` (alex WK4-0) | Met |
| 4 | At most one mobile app, uses location | `mobile/`: one Expo app; the player's location is the game (`expo-location`, cell and hysteresis on the gateway) | `npm test` 114 passed, `test:mock` 19 passed (alex WK4-6.a); the real-phone walk is Alex's check (WK4-13.a) | Waiting: phone walk and outdoor GPS test (WK4-13.a, b) |
| 5 | Broker or streaming platform | Redpanda; Kafka Streams in fairplay-detector | `contracts/topics.md`; `DetectorTopologyTest` | Met |
| 6 | Exactly one service writes the main database | game-ledger writes `gamedb`; the agent writes `agentdb`; arena-query writes `readdb` and Redis; arena-mcp writes Redis; fairplay keeps its RocksDB stores | Each service's datasource config; ground rule of every lane's prompt | Met. The design's note stands: RocksDB, Redis and `readdb` are service-private derived state |
| 7 | Containerised deployment | `docker-compose.yml`, profiles `w2`, `w3`, `w4`, `w5`, `auth`, `bots`, each service with a healthcheck and a memory limit | alex WK4-0: every container inside its limit (keycloak the tightest, 573 of 600 MiB) | Met |
| 8a | Remote MCP server, read and propose-only tools | arena-mcp: 5 read tools and 6 propose tools (`contracts/mcp/tools.json`) | `tools/list` on the stack lists all six propose tools (alex WK4-8.b); `McpProtocolIT`, `ProposalTypesIT` | Met. Risk unchanged: Spring AI 2.0 negotiates MCP `2025-11-25`, not `2026-07-28` (alex Blocked WK1-7) |
| 8b | Agent with a concrete task | The fair-play steward: nightly triage of suspicion cases into sanction, dismissal, rule, mask and weight proposals, and the live capture-hold trigger | Seeded night: `51 cases, 6 proposals, 5 unclear, 0 skipped`; rule, mask, weight and sanction approved and applied (alex WK4-8.b); `CaptureHoldTriggerIT` 5 tests (alex WK4-2) | Met |
| 8c | Free AI; extra AI | Provider chain on free tiers (Gemini first, then Groq; GitHub Models and Ollama when configured), recorded replies as the offline fallback | Live run with no reply errors (alex WK4-4.b); `make demo-agent` with every key empty (alex WK4-4.a) | Partial: the ONNX classifier is W2's cut-line decision, still open; the match recap shows computed stats in the console (Q6) and no model writes recap text |
| Java backend | All runtime services in Java 25 | Every service's `pom.xml` | No runtime service in another language | Met |

## Course focus

| Item | Where | Evidence | Status |
|---|---|---|---|
| Events vs commands | `game.commands.v1` (CaptureCompleted, ResyncHex) vs `game.events.v1` | `contracts/topics.md`; `CaptureFlowIT` | Met |
| Event sourcing and CQRS | CQRS read side (arena-query projections); the ledger's state tables plus the outbox event log | `ProjectionIT` | Partial, as designed: event-sourcing-lite (aggregates are not rebuilt from the log) |
| Outbox | The ledger's transactional outbox (H11) | `OutboxCrashIT`, `OutboxRelayIT` | Met |
| Sagas and process managers | Capture accept, reject, revert; sanction fencing; the revert saga | `RevertSagaIT`, `FencingIT` (W1, PR #31) | Met |
| Idempotent consumers, replay, dead letters | `commandId`, `deviceSeq`, version gates, `dedupeKey`, DLTs and their console view | `H9DuplicateCommandsIT`; `GatewayIT.aReconnectResumesAndDropsReplayedPositions`; three W2 DLTs shown in the console (alex WK4-9) | Met |
| Justified concurrency model per service | Design §3.2 (actors in the engine, Vert.x in the gateway, Kafka Streams in fairplay, platform threads in the ledger, reactive read side) | Design §3.2; `engine/README.md`, `gateway/README.md`, `fairplay/README.md` | Met |
| Race conditions on shared resources | H1, H2, H3 | `H2StaleCaptureIT`, `H3SanctionRaceIT` (W1); `H1ContestedCaptureTest` (W3: 500 runs, 1,378 accepted completions, one owner change each, fabi WK3-H1) | Met |
| Double-processing and ordering | H5, H9, H13; keys per player and region | `H9DuplicateCommandsIT`; H13 in `GatewayIT` and `DetectorTopologyTest`; H5: `H5ReplayTest` (W3: 10% duplicates and 60 s replays give the clean run's progress and captures, 5 seeds, fabi WK3-H5) and chaos v2 on the stack (`fabi/load-report.md`) | Met |
| Optimistic and pessimistic locking | `owner_version`; the proposal CAS | `ProposalsIT.concurrentApproveAndRejectDecideOnce` | Met (optimistic only, by design) |
| Backpressure and rate limiting | H6, H7, H8 | H7: `ReconnectStormIT` (2,000 bots reconnect after a gateway kill); H8: `FanOutIT.slowSocketsKeepTheHeapFlatAndGetTheLatestStateNotABacklog` (W2); H6: `H6HotHexTest` (W3) and on the stack about 500 players in Piața Victoriei, hot hex tick p99 0.6 to 2.3 ms; H7 with real bots on the stack: 2,000 back 13.3 s after a gateway restart (`fabi/load-report.md`) | Met |
| Deadlock and starvation | Hot hex isolation (H6); per-connection conflation (H8); no cross-service locks | H8 as above; H6 as above | Met |
| Consumer parallelism and partitioning | Design §3.5 | `contracts/topics.md` | Met |
| Timeouts and retries | Reconnect backoff (app and `play.yaml`), DLT retry backoff, re-sync, LLM fallback | `gateway.test.ts` reconnect tests; `DetectorTopologyTest` retry test; `ProviderChainTest` | Met |
| Thread safety of shared state | Actor-owned hex state; stream tasks own their store slices | `HexActorTest`; `DetectorTopologyTest` | Met |
| Proof under load | Bot swarm scenarios (design §3.15; demo 2:00 to 3:15) | 500 bots for 10 min with two engine restarts, tick p99 0.32 to 0.42 ms, no double capture (fabi WK2-500); H7 with 2,000 bots (W2); W3's Week 4 load report (`fabi/load-report.md`, screenshots of the capture dashboard): city load, hot hex, reconnect storm and chaos with 2,000 bots on the full demo stack, `double_capture_total` 0 over 610 captures; Gatling for HTTP (fabi WK3-gatling) | Partial: arena-query's `cc-query-live` group falls behind at 2,000 bots (load report finding 1); every other group at 0 lag |

## Numbers quoted from other lanes

- **W2, detector precision and recall:** not reported yet (`abud/GLOSSARY.md`, Week 4 list). W4's own measurement on the seeded night of 2026-12-05 (100 bots, labels from `make load-labels`, `GET /v1/detector/quality`, any case counts as a flag): 7 true positives, 44 false positives, 0 false negatives, 49 true negatives; precision 0.14, recall 1.0. The night is built with honest players whose patterns look like cheating (tram riders, old-town multipath); the agent dismisses those and sanctions the seven teleporters.
- **W3, load:** `fabi/load-report.md` (Week 4, 11 December, updated here by W3). 2,000 bots through the gateway on the full demo stack: 1,004 positions/s, zone-engine lag p95 7 to 13 ms, hot hex (about 500 players) tick p99 0.6 to 2.3 ms, `double_capture_total` 0 over 610 captures, all 2,000 back 13.3 s after a gateway restart, chaos v2 absorbed by the gateway, 2,000 joins in one second all in after retries. H1, H5, H6 and the jqwik properties are engine unit tests (fabi WK3-H1, WK3-H5, WK3-H6, WK3-jqwik); Gatling: fabi WK3-gatling. Open: arena-query's `cc-query-live` lag at 2,000 bots.

## Known gaps, decided

- **Keycloak in the app and the agent (Q14):** not built. The app and the agent run with `AUTH=dev`; the design's token on the `/play` handshake and the agent's client credentials are not in this release.
- **Old-town zone shape (Q11):** fairplay's `old_town` is a 1 km circle. Two of the night's old-town multipath bots walk outside it, so their cases carry no `zone` and the agent leaves them unclear. The zone shape is W2's.
- **Match recap (Q6):** in the console, from computed stats; there is no recap in the app and no model-written text.
- **Match start and stop:** record the match and publish `MatchStarted` and `MatchStopped`; points and captures do not depend on a match (Alex, Week 4).

## Review

Sent to every lane for review. Corrections go in a PR on this file, or as a message to Alex with the row and the evidence.
