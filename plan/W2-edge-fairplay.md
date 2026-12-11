# W2 Edge + Fair-play

**Owner:** Abud
**Primary services:** `presence-gateway` (Vert.x, H3, hysteresis), `fairplay-detector` (Kafka Streams, ONNX)
**Secondary duty:** offline classifier notebook

Extracted from [IMPLEMENTATION_PLAN.md](../IMPLEMENTATION_PLAN.md). Scope, definition of done, risks and the full cut line live there; if the two disagree, the main plan wins.

## Day 1-2: contracts and stub

- Contracts workshop (everyone, about 4 hours).
- Contracts you own: `PlayerPosition` frame and `presence.pings.v1`; `HexProgress` and `hex.progress.v1` (with W3); `SuspicionRaised` and `fairplay.signals.v1`; OpenAPI draft for fairplay; AsyncAPI for the `/play` WebSocket.
- **Stub:** gateway echoes a fake hex update to connected sockets.

## Weekly tasks

| Week | Tasks | Done when |
|---|---|---|
| **1** | Vert.x 5 `/play` WebSocket (hello/resume with `deviceSeq`), H3 mapping with `com.uber:h3`, rate limit, publish `presence.pings.v1` keyed by player; malformed frames to `presence.pings.dlt`. Hysteresis (15 m or 2 consecutive positions). **Spike:** Kafka Streams with `TopologyTestDriver` (one windowed speed feature). | Fake client sends positions and they appear on the topic; border-jitter unit test passes. |
| **2** | Gateway fan-out: subscribe to `hex.progress.v1` / `game.events.v1`, per-connection write queues with conflation (latest per hex). Kafka Streams detector: 30-min per-player windows, features (speed, acceleration, jump distance, accuracy, step vs distance, mock flag), rule hits, `SuspicionRaised` to `fairplay.signals.v1`. Standby replica config. | Teleport bot yields `SuspicionRaised` within seconds; slow-socket test keeps heap flat. |
| **3** | Admission control (token bucket, 200 connects/s), alerts to players on sanction ("warned"); reconnect storm test (H7), slow client test (H8), clock-skew test (H13); poison message to DLT with backoff (H14); AsyncAPI doc finished. Detector: rules table at `GET /v1/rules`, accuracy gate for known noisy zones. | H4, H7, H8, H13, H14 green. |
| **4** | **Cut line item:** train gradient-boosted classifier in the Python notebook on bot labels, export ONNX, run ONNX Runtime in the stream; H12 (kill one Streams instance, detection resumes within 10 s); precision/recall numbers for the report. | Classifier beats rules-only on recall at equal precision, or we drop it and keep rules (decision at Day 3). |
| **4, everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

## Hazard tests you own

H4, H7, H8, H13, H14 (Week 3), H12 (Week 4).

> H4 is in the Week 3 "done when" but no task names it. Checked in the design (§3.6): H4 is GPS jitter at hex borders, prevented by the gateway's hysteresis. Test: a bot standing on a border with 10 m of noise for 10 minutes changes hex at most twice. It is already in Week 1 (`HysteresisTest`). The rule "15 m inside the new cell or 2 consecutive positions" read with "or" fails that test (55 changes), so the gateway requires both: 2 consecutive positions at least 15 m inside the new cell.

> Week 2 status (Abud, 2 December, branch `abud`): both done-when items pass. `FairplayIT` gives a teleport bot's `SuspicionRaised` within seconds, with two instances and standby tasks assigned. `FanOutIT`'s slow-socket test runs 20 stalled sockets through 40 000 records: heap growth under 64 MB, at most 16 frames waiting per socket. Three Week 3 items are done early: the sanction alert to the player (`alert` frame), `GET /v1/rules`, and the slow-client part of H8. The "accuracy gate for known noisy zones" stays with the agent: the detector names the zone (`old_town`, `tram_corridor`) on the case. The outdoor GPS test with W5 has not been done yet. Details: `abud/GLOSSARY.md`.

> Week 3 status (Abud, 2 December, branch `abud`): H4, H7, H8, H13 and H14 are green (`gateway/README.md`, "Hazard tests"). Admission control (200 connects/s) is in. The AsyncAPI for `/play` is 1.0.0. The detector takes rule changes per zone (the accuracy gate for noisy zones) from `FAIRPLAY_RULE_OVERRIDES` and from applied `DETECTOR_RULE` proposals; the ledger side of those is W1's. Logs are JSON, and `traceparent` goes from the WebSocket to the ping and on to `SuspicionRaised`. Alerts on sanction and `GET /v1/rules` were already done in Week 2.

## Dependencies

**You need:**

| What | From | Fallback / due |
|---|---|---|
| Labelled cheat data | W3 bots | fixture traces for cheat patterns |
| `make up` | W1 | Day 2 |

**Others need from you** (partly derived from the weekly tasks):

| What | Who | By when |
|---|---|---|
| Positions on `presence.pings.v1` | W3 engine | Week 1 (fixtures, then bots, until then) |
| Gateway stub echoing hex updates | W3 bots, W5 mobile | Week 1 |
| Suspicion signals for cases | W4 | Week 2 (W4 seeds `suspicion_case` rows until then) |
| Raw positions retention (6 h) | W1 coordinates the GDPR job with you | Week 4 |

> From W3 (Week 2): the labelled cheat data is ready. `make up-bots N=500` makes 5% of the bots cheaters (`TELEPORT_MOCK`, `SPEED_SPOOF`, `MOCK_FLAG`) and writes `bots/labels/labels.csv` (`day,player_id,cheating,pattern`); `BOTS_SCENARIO=night` adds honest patterns that look like cheating (tram riders, old-town multipath, mixed signals). See `bots/README.md`. Chaos mode v1 (`--chaos-dup-pct`, `--chaos-replay-s`) reconnects with a new `hello` (`lastDeviceSeq` 0) before it replays, so the gateway's resume decides what to drop. The engine and bot Dockerfiles run `sh ./mvnw`, which fixes the exit 126.

> From W5 (Week 3): please emit the res-9 cells of a case's evidence as an optional `hexes` array (at most 30) on `SuspicionRaised`; W4 then serves it on `list_suspicion_cases` (W5 draft in `contracts/mcp/tools.json`). The agent's hex mask for tram riders (design §3.10, "mask 18 corridor hexes as TRANSIT") has no other source of hexes. Please also send `alert` kind `CAPTURE_REVERTED` (`h3`, restored `owner`, `ownerVersion`) from `CaptureReverted` to the sockets that follow the hex (W5 draft in `contracts/schemas/PlayAlert.schema.json`). The app reconnects with your Week 3 policy, uniform(1, min(30, 2 + n/2)) s. Details: `alex/week_3/week_3_prompt.md`.

> From W5 and W4 (Week 4): Alex builds the two asks above on branch `w5/week-4-w1-w2`: `hexes` on `SuspicionRaised` (the distinct res-9 cells of the case's evidence positions, at most 30, most recent first) and `alert` kind `CAPTURE_REVERTED` from `CaptureReverted` on `game.events.v1` (`cc-gateway-notify`) to every socket whose cell is that hex or one of its 6 neighbours, with `play.yaml`. Files touched in `fairplay/` and `gateway/` are listed under Changes in `alex/GLOSSARY.md`. Still yours: `fairplay.yaml`, the gateway's REST OpenAPI, H12, precision and recall, the classifier decision. Details: `alex/week_4/week_4_prompt.md` (WK4-15).

> From W3 (Week 3): bots send `steps` since the previous position (W2's Week 2 ask) and a `traceparent` on the `/play` handshake. On `/play` they reconnect with W2's client policy, uniform(1, min(30, 2 + n/2)) s reset by a welcome, so H7 can run with real bots: on the stack, 2,000 bots were all back 14 s after a stopped gateway started again. `--chaos v2` sends 10% duplicates, 60 s replays after a reconnect and one malformed frame a minute from the player `<prefix>_chaos`, for H14 through `/play` (`bots/README.md`).

> From W1 (Week 4), on `main` since PR #43: the gateway also sends the `SANCTIONED` alert for `SHADOW_FLAG`. The app shows nothing, but the frame reaches the phone, so please do not send it. `PlayerDeleted` on `game.events.v1` (from `DELETE /v1/players/me`) is new: close that player's socket. Raw positions stay 6 h on the broker: `presence.pings.dlt` and `presence.pings.v1.cc-fairplay.dlt` go from 14 days to 6 h. To check: whether the compacted changelog of `player-windows` keeps old positions for longer. Start the stack with `make up` once after you pull: passwords and LLM keys now reach the containers as Docker secrets, and `make up` adds the keys missing from your `.env`. With a plain `docker compose up`, a missing key stops its container.

> From W3 (Week 4), on branch `w3/week-4`: the final load tests ran through presence-gateway on the full stack (`fabi/load-report.md`). 2,000 bots: gateway working set flat at 218–224 MiB, largest socket queue 5. Reconnect storm: all 2,000 back 13.3 s after a restart (9.9 s after `/health` `UP`), 1,880 handshakes refused by admission, at most 1.05 CPU cores. Chaos v2 through `/play`: the gateway dropped 29,800 of 29,803 duplicates and replays (7,119 replays, 22,681 rate-limited) and dead-lettered the 3 poison frames; the engine saw no stale position. fairplay-detector's working set reached its 500 MiB limit at 2,000 bots (no kill): worth a look before the demo. The capture dashboard (`make up-obs`) reads `/v1/connections/stats` through json-exporter; adding the gateway's heap there (or a Prometheus endpoint) would show "gateway heap flat" directly.

## Shared duties

- Outdoor GPS test on campus with W5 (hysteresis tuning, risk 6): Week 2.
- Structured JSON logs with `traceparent` in the gateway: Week 3.
- OpenAPI for fairplay and AsyncAPI for the gateway (W4 reviews): Weeks 1-4.
- Daily standup, Friday integration demo, review of the final report.

## Cut line items that touch you

- ONNX classifier (cut item 3; keep rule checks). Decision on Week 4 Day 3.
