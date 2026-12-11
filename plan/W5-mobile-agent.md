# W5 Mobile + Agent

**Owner:** Alex
**Primary services:** React Native app, `fair-play steward` agent, match recap
**Secondary duty:** LLM provider chain, demo fallback

Extracted from [IMPLEMENTATION_PLAN.md](../IMPLEMENTATION_PLAN.md). Scope, definition of done, risks and the full cut line live there; if the two disagree, the main plan wins.

## Day 1-2: contracts and stub

- Contracts workshop (everyone, about 4 hours).
- Contracts you co-own: MCP tool schemas (with W4); `proposal.events.v1` and proposal payloads (with W1 and W4); OpenAPI draft for the agent.
- **No service stub.** You build against other people's stubs: the W2 gateway echo, the W4 canned hex endpoint, and your own mock MCP server.

## Weekly tasks

| Week | Tasks | Done when |
|---|---|---|
| **1** | Expo project, location permission, map with `react-native-maps` polygons, `h3-js` cells around you, position sending every 2 s over the WebSocket, capture ring screen. Pick the agent framework skeleton (Spring AI `ChatClient`) with a mock MCP server. | On the Android emulator, a scripted GPS route into a hex fills the ring (via the stub or real gateway). |
| **2** | Team screen (points, top hexes, alerts), profile screen, safety screen at >20 km/h, offline "disconnected" banner, reconnect with jitter backoff and `deviceSeq` resume, pedometer steps with positions; join screen (handle, team) and tab navigation; the map follows the player. Agent v0: rule-only loop (gather, pre-group in Java, validate, act) calling MCP tools; `dedupe_key`, run lease, `agentdb` runs and steps. | App survives airplane-mode toggle; on a real phone, walking into a hex fills the ring (moved from Week 1); rule-only agent files proposals against seeded cases. |
| **3** | Agent LLM path: Spring AI diagnose step returning structured JSON per cluster, Java validator (two independent signals or score of at least 0.95, no duplicates, no repeats of rejections within 14 days), max 8 proposals; provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1; trace logging. Mobile: "capture reversed" banner, sanction/warning on profile; the client reconnect policy W2's H7 needs; Retry look on Team and Profile, the mock sends `contested`. Carried from Week 2: on a real phone, walking into a hex fills the ring; outdoor GPS test with W2. | Agent run on a seeded night produces the proposals from the PDF sample (§3.10); a simulated 429 falls back and finishes (H15). |
| **4** | **Cut line item:** match recap from computed stats. Live capture-hold trigger from `SuspicionRaised`. Agent dry-run endpoint; recorded agent run as demo fallback; mobile polish; build a demo APK/Expo link; write demo script slides. | Live demo with phones works on campus Wi-Fi and mobile data. |
| **4, everyone** | Day 4: freeze features. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. | Demo ran twice without intervention. |

## Hazard tests you own

H15 (Week 3).

> Timing conflict in the source plan: your Week 3 "done when" needs an agent run on a "seeded night", but W3's seeding task is in Week 4. Agree with W3 who seeds what, and when.
>
> Resolved by W3 (Week 2): the seeded night is `bot-swarm --scenario night`, delivered in Week 2; you run the agent on it in Week 3. Start it with `make up-bots N=1800 BOTS_SCENARIO=night` (at least 85 bots; player IDs `night_…`; the counts of §3.10), stop it with `make down-bots`, and load its labels with `make load-labels`. Patterns and counts are in `bots/README.md`. A run covers only its own length, so the design's 7-day dominance row needs a long run.

> From W3 (Week 3): for the demo's 2,000 bots pass `--ramp-s 60` (for example `make up-bots N=2000 BOTS_SINK=ws BOTS_ARGS="--ramp-s 60 --ws-url ws://presence-gateway:8082/play"`): 2,000 joins in the same second sent game-ledger out of memory. `--chaos v2` adds the design's chaos scenario.

## Dependencies

**You need:**

| What | From | Fallback / due |
|---|---|---|
| Hexes on the phone | W4 `arena-query` | W4 canned hex endpoint (Day 3) |
| WebSocket to send positions to | W2 gateway | W2 stub gateway |
| MCP server | W4 `arena-mcp` | your mock MCP server built from the tool schemas |
| Cases to propose against | W2 detector, W4 | seeded cases (W4) |
| Seeded night for the agent run | W3 | Week 4 |

**Others need from you** (partly derived from the weekly tasks):

| What | Who | By when |
|---|---|---|
| Agent proposals arriving in the moderation queue | W4 console, W1 ledger | Week 3 checkpoint |
| Demo APK/Expo link, demo script slides, recorded agent run | everyone | Week 4 |

> From W1 (Week 4), on `main` since PR #43: new for the app are `DELETE /v1/players/me` (for a "Delete account" button), `status` `SUSPENDED` on `GET /v1/players/me`, and a 503 with `Retry-After` on join, which means try again. For the demo's 2,000 bots keep `--ramp-s 60`: the ledger now survives a burst, but most of the bots do not get in. The agent's LLM keys stay in `.env` and reach its container as files in `/run/secrets`; this was not tested with real keys, so try one run before the rehearsal. Start the stack with `make up` once after you pull: passwords and LLM keys now reach the containers as Docker secrets, and `make up` adds the keys missing from your `.env`. With a plain `docker compose up`, a missing key stops its container.

> From W3 (Week 4), on branch `w3/week-4`: the bot race of the demo script (1:30–2:00) is `make up-city` (1,600 walkers through the gateway, `--ramp-s 60`) then `make up-race` (400 bots of all teams converge on Piața Victoriei), `make down-bots` to stop. Tuned for a 32 GB demo machine: the whole stack with 2,000 bots and the dashboard peaked at 5.2 GB and 4.8 of 8 cores; Docker Desktop needs at least 8 GB. `--ramp-s 60` is no longer needed for the ledger (bots retry their join). A gateway kill brings all 2,000 back in about 13 s. `make up-obs` opens the capture dashboard (Grafana, http://localhost:3000) for the "tick p99 stays low; double-capture counter 0" moment. When the agent's capture hold or a suspension lands, zone-engine stops counting that player at once. Details: `fabi/load-report.md`.

## Shared duties

- Outdoor GPS test on campus with W2 (hysteresis tuning, risk 6): Week 2.
- OpenAPI for the agent (W4 reviews): Weeks 1-4.
- Daily standup, Friday integration demo, review of the final report.

## Cut line items that touch you

- Match recap (cut item 2).
- Live capture-hold trigger (cut item 5, last to go).

