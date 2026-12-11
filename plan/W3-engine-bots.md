# W3 Engine + Bots

**Owner:** Fabi
**Primary services:** `zone-engine` (Pekko HexActors), `bot-swarm` with labelled cheaters
**Secondary duty:** load and chaos tests H1 to H15

Extracted from [IMPLEMENTATION_PLAN.md](../IMPLEMENTATION_PLAN.md). Scope, definition of done, risks and the full cut line live there; if the two disagree, the main plan wins.

## Day 1-2: contracts and stub

- Contracts workshop (everyone, about 4 hours).
- Contracts you co-own: `HexProgress` and `hex.progress.v1` (with W2); `CaptureCompleted`, `ResyncHex`, `game.commands.v1`, `game.events.v1`, `hex.owners.v1`, region key (with W1); OpenAPI draft for the engine.
- **No service stub.** Your early deliverable is bots that can drive W2's stub gateway.

## Weekly tasks

| Week | Tasks | Done when |
|---|---|---|
| **1** | Pekko Typed spike; `HexActor` (presence map, tick every 1 s, tug-of-war v1, deterministic tie-break); consume `presence.pings.v1`, emit `hex.progress.v1` and `CaptureCompleted`; bounded mailbox keeping newest position per player. Bot swarm v0: 50 bots on virtual threads, simple OSM path walk, WebSocket client. | 50 bots in one hex produce one capture command; ActorTestKit tests for tick and tie-break. |
| **2** | Passivation after 5 min idle; engine re-sync from `hex.owners.v1` on start; handle `CaptureRejected` and `CaptureReverted`; bots to 500 with OSM walking paths, 5% labelled cheaters (teleport, speed, mock flag) with ground-truth labels file; chaos mode v1 (duplicate and replay positions). | 500 bots run for 10 min; cheat labels are written; engine restarts without double capture. |
| **3** | Hot-hex test (400 bots, tick p99 under 20 ms); H1 (500 runs, one owner per completion); H5 (replay 60 s on reconnect); chaos mode v2 (10% duplicates, 1 poison message/min); bot swarm to 2,000; Gatling for HTTP. jqwik property tests on tug-of-war. | H1, H5, H6 green; 2,000 bots connect. |
| **4** | Final load tests: city load, hot hex, reconnect storm, chaos; capture dashboard numbers (`double_capture_total`, tick p99, consumer lag); Prometheus/Grafana profile; demo data seeding (the "seeded night"); tune bot counts for the demo machine. | Load report with all scenarios passing and screenshots. |
| **4, everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

## Hazard tests you own

H1, H5, H6 (Week 3).

> H6 is in the Week 3 "done when" but no task names it. Checked in the design (§3.6): H6 is the hot hex, 400 players in one hex, which the "hot-hex test" task covers. Prevention: an O(1) presence map, progress computed once per tick from counts, a mailbox that keeps only the newest position per player. Test: 400 bots in Piața Victoriei, tick p99 under 20 ms, other hexes unaffected.
>
> Timing conflict in the source plan: W5 needs the "seeded night" for its Week 3 agent run, but your seeding task is in Week 4. Resolved by the design (§3.10, §4.3): the night is bot play with set patterns, and M5 runs the agent on it. W3 delivers the seeded-night bot scenario by the end of Week 2, with the labelled cheaters, and W5 runs it in Week 3. Week 4 keeps only the demo-machine tuning. Delivered in Week 2: `bot-swarm --scenario night` (`bots/README.md`), with its labels file.
>
> Week 3 delivered on 6 December 2026 (branch `w3/week-3`): H1, H5, H6 and the jqwik properties as engine unit tests, the hot hex's own tick p99 on `/live`, chaos mode v2, 2,000 bots connected through the gateway with W2's reconnect policy, Gatling for HTTP (`bots/`, profile `gatling`) and JSON logs with `traceparent` in the engine. Evidence and numbers: `fabi/GLOSSARY.md`.
>
> Week 4 delivered on 11 December 2026 (branch `w3/week-4`): the load report `fabi/load-report.md` with dashboard screenshots. City load, hot hex, reconnect storm and chaos pass with 2,000 bots on the full demo stack, except arena-query's `cc-query-live` lag (W4's, reported). Also: profile `obs` (`make up-obs`: Prometheus, Grafana dashboard "CityConquest capture", json-exporter for the gateway, cAdvisor); zone-engine `GET /metrics` with `double_capture_total`, captures accepted / rejected / reverted, the hot hex's tick p99 and the ping lag; the demo's bot counts (`make up-city`, `make up-race`). The seeded night was delivered in Week 2.

## Dependencies

**You need:**

| What | From | Fallback / due |
|---|---|---|
| Positions on `presence.pings.v1` | W2 gateway | fixtures, then your own bots |
| `make up` | W1 | Day 2 |

**Others need from you** (partly derived from the weekly tasks):

| What | Who | By when |
|---|---|---|
| Capture commands on `game.commands.v1` | W1 ledger | Week 1 (fixtures until then) |
| Labelled cheater bots and ground-truth labels file | W2 detector, W4 `detector_quality` | Week 2 (W2 uses fixture traces until then) |
| Demo seed data (the "seeded night") | W5 agent, demo | Week 4 |

> From W1 (Week 4), on `main` since PR #43: 2,000 joins in the same second no longer run the ledger out of memory (peak 353 of 450 MB, every event published), but only 601 of the 2,000 bots joined. A join that waited 4 s gets a 503 with `Retry-After: 1`, and at most 500 connections are open. Please make `LedgerJoin` try again on a 503, a timeout or a failed connection; today such a bot plays on without a player row. Keep `--ramp-s 60` in the docs and the demo until it does. Positions of suspended and deleted players still count as presence in zone-engine, so a hex can look contested; the engine can ignore the player until `endsAt` of `PlayerSanctioned`, and for good after `PlayerDeleted`. A capture by suspended players alone is refused and raises `owner_version`. `presence.pings.v1.cc-zone-engine.dlt` goes from 14 days to 6 h. Start the stack with `make up` once after you pull: passwords and LLM keys now reach the containers as Docker secrets, and `make up` adds the keys missing from your `.env`. With a plain `docker compose up`, a missing key stops its container.
>
> Answered by W3 in Week 4: `LedgerJoin` retries a 503, 429, 500, 502, 504, a timeout or a failed connection (2,000 joins in one second: all in, 1,982 retries); zone-engine ignores suspended players until `endsAt`, held players until `until` or the release, and deleted players for good. `--ramp-s 60` stays in the demo targets only to make the arrival smooth. The DLT retention and `make up` need nothing from W3.

## Shared duties

- Structured JSON logs with `traceparent` in the engine: Week 3.
- OpenAPI for the engine (W4 reviews): Weeks 1-4.
- Daily standup, Friday integration demo, review of the final report.

## Cut line items that touch you

- Grafana dashboards beyond a minimal one (cut item 1, first to go).

