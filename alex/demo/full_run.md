# Full run: how to start CityConquest and show it to the professor

This is the long version: every command, every page to open, what to click, what to say and what you should see. The five-minute version with speaker names is [demo-script.md](demo-script.md). Phones are in [phone-setup.md](phone-setup.md).

Commands are for the macOS Terminal, run from the repository root. On Windows use Git Bash; they are the same.

**The plan:** start everything, let 500 bots play a "seeded night" with 7 labelled cheaters for at least 12 minutes, then walk the professor through one capture, one failure and one cheater, from the first GPS position to the moderator's decision. The bots keep playing during the whole demo, so every screen moves.

| Part | What | Time |
|---|---|---|
| 1 to 3 | Prepare, start, seed the bots, check | Before the professor arrives: at least 30 minutes, more if the images were never built |
| 4 | Open the tabs | 2 minutes |
| 5 | The demo | 20 to 25 minutes with everything; the short path is marked **core** |

## 1. Prepare once (the day before)

1. Docker Desktop running, with 8 GB of memory (Settings, Resources). See "On a 16 GB MacBook Pro" below.
2. Settings in `.env` (git ignores this file). `make env` creates it from `.env.example` if it is missing. These lines must be there:

   ```
   AUTH=dev
   ARENA_MCP_PORT=8092
   LEDGER_PROPOSALS_ENABLED=true
   STEWARD_MCP_URL=http://arena-mcp:8090
   MCP_AUTH_TOKEN=dev-mcp-proposer
   AGENT_TRIGGER_ENABLED=true
   ```

   - `ARENA_MCP_PORT=8092`: the real and the mock MCP server both want port 8090.
   - `LEDGER_PROPOSALS_ENABLED=true`: without it the console has no Approve button. It is read when the console image is built, so set it before step 2.
   - `AGENT_TRIGGER_ENABLED=true`: the agent holds a teleporter's captures within seconds of the case.
   - Leave `LLM_MODE` out. The agent then uses recorded model replies: no network, no quota, the same answers every time.

3. Build the images once, so the demo day only starts them:

   ```bash
   make up
   docker compose --profile w2 --profile w3 --profile w4 --profile w5 --profile bots build
   docker compose --profile obs pull json-exporter cadvisor prometheus grafana
   ```

### On a 16 GB MacBook Pro (M5)

The default path of this guide is sized for this machine. The sizes are the memory limits in `docker-compose.yml`, added up; they are not a measurement on this laptop.

| Part | Most memory it may take |
|---|---|
| The whole stack, profiles `w2` to `w5` | about 5.3 GB, plus Redpanda Console, which has no limit |
| The bots, 100 or 500 | 0.7 GB |
| Prometheus and Grafana (`make up-obs`) | about 0.6 GB |
| **Total** | **about 6.7 GB of Docker's 8 GB** |

- Give Docker 8 GB, not more: macOS and the browser need the other 8.
- **Show Grafana or the Android emulator, not both.** The emulator runs outside Docker and takes memory from macOS. A real phone costs the laptop nothing.
- Use `N=500` bots. In our load test the whole stack with 2,000 bots and Grafana peaked at 5.2 GB, on another machine (Windows, 32 GB), so 500 should fit here. Check it in the rehearsal with `docker stats`.
- **Fall back to `N=100`** if containers restart or the laptop struggles, or if you also run the Android emulator. The 7 cheaters and the story stay the same; only normal walkers are missing.
- Do not run part 9 (2,000 bots) here.
- Stop containers of other projects (`docker ps` lists them) and close heavy programs.
- Plug in the charger, and keep the Mac awake by leaving `caffeinate -d` running in a spare terminal.

The console's map background comes from the internet (OpenFreeMap). The rest of the demo works offline once the images are built.

## 2. Start clean and seed the night

Start from empty databases. This matters after a rehearsal: the agent never files the same proposal twice for one day, so on a used database its run would show 0 proposals.

> `down -v` deletes the local game data (databases, Kafka topics, detector state). That is the point here. Leave `-v` out if you want to keep it.

```bash
make down-bots
docker compose --profile w2 --profile w3 --profile w4 --profile w5 --profile obs --profile bots down -v

make up
docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --build --wait
make load-zones

make up-bots N=500 BOTS_SINK=ws BOTS_SCENARIO=night
sleep 20
make load-labels
```

For Grafana (part 5.12), also run `make up-obs`. Skip it if you will use the Android emulator. If it fails, go on: nothing else depends on it.

What each line does:

| Command | Effect |
|---|---|
| `make up` | Redpanda and its topics, the two PostgreSQL databases, Redis, `game-ledger`, Redpanda Console |
| `docker compose ... up` | Gateway and detector (`w2`), engine (`w3`), query, console and MCP (`w4`), agent (`w5`) |
| `make load-zones` | Tells the read side which zones are known for false alarms: the old town and the tram corridor |
| `make up-obs` | Prometheus and Grafana, optional |
| `make up-bots ...` | 500 bots join through the ledger and connect to the same `/play` WebSocket the phones use |
| `make load-labels` | Loads the truth about each bot (cheater or not), so the console can score the detector |

**Wait at least 12 minutes** before running the agent. Teleporters need a few minutes before their first jump. Seed and present on the same UTC day: in Timișoara the UTC day changes at 02:00 in winter and 03:00 in summer.

### Who the 500 bots are

| Bots | What they do | Cheating? | What should happen |
|---|---|---|---|
| `night_0001` to `night_0007` | Walk, then jump 3 to 8 km with the mock-GPS flag on | Yes | Case, capture hold, then a 24-hour suspension |
| `night_0008` to `night_0030` | Ride a tram at 25 to 45 km/h | No | Case, then dismissed as tram passengers |
| `night_0031` to `night_0048` | Walk the old town with bad GPS between buildings | No | Case, then dismissed as GPS echo |
| `night_0049` to `night_0061` | Mixed signals: an odd jump now and then | No | Left to a human if a case appears |
| `night_0062` to `night_0085` | 24 BLUE bots holding 8 hexes near the student dorms | No | No cheating, but the agent proposes lower points there |
| `night_0086` to `night_0500` | Normal walkers | No | No case |

## 3. Check before the professor arrives

```bash
docker compose ps
DAY=$(date -u +%F)
curl -s localhost:8082/v1/connections/stats
curl -s localhost:8083/v1/stats
curl -s "localhost:8085/v1/cases?day=$DAY&limit=200" -H "Authorization: Bearer dev-moderator" | grep -o '"caseId"' | wc -l
```

- Every service is `healthy`.
- The gateway reports about 500 open connections (100 with the fallback).
- The engine's `capturesAccepted` is above 0 and `doubleCaptures` is 0.
- After 12 minutes there are about 50 cases. Our 5 December night, with 100 bots, had 51. More bots add only normal walkers, so expect a similar number.

Keep this terminal open: `DAY` is used again in part 5. Do **not** run the agent for real yet, only in front of the professor.

## 4. Tabs to open, in this order

| Tab | Address | Prepare |
|---|---|---|
| 1 | http://localhost:5173 | **Moderator access**, token `dev-moderator`, **Connect**. The bottom of the sidebar must say "Connected" |
| 2 | http://localhost:8080 | Redpanda Console, **Topics** |
| 3 | http://localhost:3000 | Only after `make up-obs`: Grafana, dashboard "CityConquest capture" (home page, no login) |
| 4 | http://localhost:8084/v1/rules | The detector's rules |
| 5 | http://localhost:8085/openapi.yaml | The API contract of the query service (the browser may download it) |
| Terminal | repository root | `DAY` set |

Sign in to the console before showing the map. Without a token the map loads once and does not update live.

---

## 5. The demo

### 5.1 The idea (core, 2 minutes)

**Say:** "CityConquest is a territory game on the real streets of Timișoara. The city is cut into hexagons. Three teams walk into a hexagon with their phones and stand there until it turns their colour. The hard parts are many players acting on the same hexagon at the same moment, and players who fake their GPS."

**Say:** "Every service has one job, and they talk through Kafka topics. One service, the ledger, is allowed to change the game's database."

```
phone or bot -> presence-gateway -> zone-engine -> game-ledger -> arena-query -> console and phone
                        |                              ^
                        v                              | approved by a human
                fairplay-detector -> AI agent -> MCP server (proposals)
```

### 5.2 Live map (core): http://localhost:5173, Live map

1. Zoom on the centre. Hexes are coloured by owner: red, blue, green. Grey is unclaimed, a purple border means contested.
2. Watch for a few seconds: hexes change colour without a page reload.
3. Click a moving hex, or choose `891e1928ecfffff` (Piața Victoriei) under **Viewport hex**. On the right: owner, state, weight, progress of each team, **Capture history**.

**Say:** "These are 500 simulated players. They connect to the same WebSocket as a real phone. The browser keeps one event stream open, and when something changes it reloads the current state from the read side."

### 5.3 One capture through Redpanda (core): http://localhost:8080

Redpanda is our Kafka broker. In each topic open **Messages**, set the start offset to **Newest**, expand one record and look at its value, key and headers. Go in this order:

| Open topic | Show | Say |
|---|---|---|
| `presence.pings.v1` | `playerId`, `h3`, `lat`, `lon`, `accuracyM`, `steps`, `mockFlag`; under headers, `traceparent` | "Each player sends a position every 2 seconds. The gateway adds the hexagon. The key is the player, so one player's positions stay in order" |
| `hex.progress.v1` | `progress` per team, `contested` | "The engine runs one actor per hexagon and updates it every second. This fills the ring on the phone" |
| `game.commands.v1` | `CaptureCompleted`, its `commandId` and `seenOwnerVersion` | "This is a command. The engine asks for the capture, it does not decide it" |
| `game.events.v1` | `HexCaptured`, `fromTeam`, `toTeam`, `ownerVersion`, `contributors` | "This is an event. The ledger checked the version, saved the capture and announced it" |
| `hex.owners.v1` | Key is the hexagon, value is the owner | "A compacted topic: Kafka keeps the newest owner per hexagon. After a restart the engine rebuilds its state from here" |

To follow one hexagon, add a JavaScript filter in the Messages view. On `hex.owners.v1`: `return key == "891e1928ecfffff"`. On the three region-keyed topics, the centre is `return key == "861e1928fffffff"`.

Then open **Consumer Groups**: `cc-zone-engine`, `cc-ledger`, `cc-fairplay`, `cc-query-live` and the other `cc-query-*` groups. Point at the lag. **Say:** "Several services read the same positions independently. If one is slow, the others do not wait for it."

### 5.4 Leaderboards: http://localhost:5173, Leaderboards

Show **Teams**, then **Players**. Points arrive once a minute, for every hexagon a team holds.

**Say:** "The rankings sit in Redis sorted sets. If Redis loses them, they are rebuilt from the stored events and swapped in one step, so nobody sees a half-built table."

### 5.5 Break it on purpose (core)

**Restart the engine:**

```bash
docker compose restart zone-engine
sleep 15
curl -s localhost:8083/v1/stats
docker compose exec gamedb psql -U ledger -d gamedb -c "SELECT h3, version, count(*) FROM capture GROUP BY h3, version HAVING count(*) > 1;"
```

Show `bootstrapMs` and `ownersConsumed` (it re-read the owners), `doubleCaptures` 0, and 0 rows from the database.

**Say:** "The engine kept its state in memory and we just killed it. It rebuilt from Kafka. A repeated command has the same ID, so the ledger ignores it. A command based on an old owner version is refused as `STALE`."

You may see a `CaptureRejected` with reason `STALE` on `game.events.v1`. It does not happen on every restart, so do not promise it.

**Kill the gateway:**

```bash
docker compose kill presence-gateway
sleep 5
docker compose --profile w2 up -d --wait presence-gateway
curl -s localhost:8082/v1/connections/stats
```

Run the last line again until the connections are back near 500. Grafana's "Gateway sockets" panel shows the same drop and recovery.

**Say:** "Every client reconnects after a random wait, so they do not all come back in the same instant. With 2,000 bots, our load test had everyone back in 13.3 seconds."

### 5.6 Catching cheaters (core)

1. **http://localhost:8084/v1/rules**: five rules with thresholds and weights: `TELEPORT`, `SPEED`, `MOCK_FLAG`, `ACCURACY`, `STEPS`. `overrides` is empty for now; it changes in step 5.9.
2. **Redpanda, `fairplay.signals.v1`**, filter `return key == "night_0001"`: a `SuspicionRaised` with `ruleHits` (`TELEPORT` and `MOCK_FLAG`), `modelScore` 0.94, `featureSummary` and the evidence IDs.
3. **Console, Moderation, Suspicion cases**: today's date, sorted by score. Click a `night_0001` case: score, summary, evidence.
4. One player's 30-minute window as the detector sees it:

   ```bash
   curl -s localhost:8084/v1/players/night_0001/features
   ```

5. **Console, Moderation, Proposals**, status `APPLIED`: the `CAPTURE HOLD` rows. The agent placed them by itself, right after each case.

**Say:** "The detector finds suspicious behaviour, not guilt. Someone on a tram also moves too fast with no steps. So the next step decides what each case means."

**Console, Operations, Statistics** shows **Precision** and **Recall** against the bots' labels. Expect recall 100% and low precision (about 14% on our 5 December night with 100 bots: 7 real cheaters, 44 innocent players with a case).

**Say:** "Precision is low on purpose. We filled the night with honest players who look like cheaters. The detector misses nobody, and the agent plus the moderator clear the innocent ones."

### 5.7 The MCP server: how the agent reaches the game

List the tools, as the agent does:

```bash
curl -s localhost:8092/mcp -H "Authorization: Bearer dev-mcp" -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' | grep -oE '"name":"(list|get|propose)_[a-z_]+"'
```

11 tools: 5 that read, 6 that propose. None of them applies a sanction.

Now try to propose with a read-only token:

```bash
curl -s localhost:8092/mcp -H "Authorization: Bearer dev-mcp" -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"propose_sanction","arguments":{"playerIds":["night_0001"],"level":"WARN","caseIds":["case_x"],"rationale":"test"}}}'
```

The answer has `"isError":true` and "Insufficient scope".

**Say:** "MCP is the standard way for an AI to use tools. The server checks the caller's permission, checks the evidence really exists, and limits each run to 10 proposals. The AI has no tool that can punish anyone."

### 5.8 The AI steward (core): http://localhost:5173, Agent

1. Today's date, **Dry run**. A dry run files nothing.
2. Show the summary line, then **Clusters**: the cases grouped by pattern, with a verdict and an action each.

   | Pattern | Expected verdict | Expected action |
   |---|---|---|
   | `TELEPORT_MOCK` | Likely cheating | Sanction |
   | `TRANSIT_PASSENGER`, tram corridor | Likely false positive | Dismiss, and mask the tram hexes |
   | `OLD_TOWN_MULTIPATH`, old town | Likely false positive | Dismiss, and tighten the GPS accuracy rule there |
   | `MIXED` | Unclear | None, a human decides |
   | `DOMINANCE` | Depends on the run | Lower weight for hexes one team holds over 90% of the time |

3. Under **Model calls** open a **Reply**: the JSON the model answered.

**Say:** "The model answers one narrow question per group of cases. Java code checks the answer: is the action allowed, does the evidence exist, was this already proposed or rejected. If the model is down or wrong, the agent falls back to fixed rules."

Say honestly that this run replays recorded model replies. **Load saved run** shows a run made with live Gemini on 5 December.

Now file the proposals for real:

```bash
curl -s -X POST localhost:8091/v1/runs -H "Content-Type: application/json" -d "{\"dryRun\":false,\"day\":\"$DAY\"}" | python3 -m json.tool
```

Expect about 6 proposals: one sanction, two dismissals, one rule, one mask, one weight. The counts depend on how long the bots ran.

### 5.9 The human decides (core): Console, Moderation, Proposals

1. Status `PENDING`. The `SANCTION` row reads "SUSPEND_24H for night_0001, ...". Show its rationale, the evidence links and the detector quality next to it.
2. **Approve** it. The message says the decision went to the ledger; a moment later the row is `APPLIED`.
3. **Redpanda, `proposal.events.v1`**: `ProposalCreated`, `ProposalApproved`, `ProposalApplied` under the same key. On `game.events.v1`, `PlayerSanctioned`, one per player.
4. Prove it reached the game:

   ```bash
   curl -s localhost:8081/v1/players/me -H "Authorization: Bearer dev-night_0001"
   curl -s localhost:8083/v1/stats | grep -o '"pingsBarred":[0-9]*'
   ```

   The player is `SUSPENDED`, and `pingsBarred` rises each time you repeat the second command: the cheaters still send positions, the engine ignores them.

5. Approve the `DETECTOR RULE` and reload http://localhost:8084/v1/rules: `overrides` now has `old_town` with `accuracyGateM` 30. The running detector changed its own threshold, with no restart.
6. Approve the `HEX MASK`. On the **Live map** the tram hexes turn dark grey and their details say "Masked".

**Say:** "The agent proposes, a person approves, the ledger applies. The one automatic action is the 10-minute capture hold, and the ledger limits it to once an hour per player."

### 5.10 Phone or emulator (optional, the nicest moment)

For real phones follow [phone-setup.md](phone-setup.md) before the demo. For the Android emulator, with the stack running (on 16 GB, run `make down-obs` first):

```bash
emulator -list-avds
emulator -avd Pixel_API_36 &
cd mobile && npx expo start --android --port 8088
```

Use an emulator name from the first command's list. Port 8088 matters: Expo's default, 8081, belongs to the ledger.

1. Join with a handle and a team. The map opens on the player.
2. In another terminal: `cd mobile && npm run walk`. The emulator moves east for about 20 seconds, fast enough to show the safety screen "Captures paused. Look up.", then stands still in hex `891e1928e03ffff` while the capture ring fills.
3. Select the same hex in the console. Phone and console show the same capture.
4. Turn on airplane mode: the red banner "Disconnected. Reconnecting…" appears. Turn it off: the app comes back by itself.
5. Open **Team** (points, top hexes, alerts) and **Profile** (rank, sanctions).

If the ring does not fill, bots of another team are in that hex. That is the contested case: point at the player counts next to the ring. With 500 bots this is more likely in the centre; for an easy capture use `N=100` or a quieter hex.

**Send the phone a warning.** In Redpanda, `game.events.v1`, find your `PlayerJoined` and copy its `playerId` (it starts with `pl_`):

```bash
P=pl_xxxxxxxxxxxx
curl -s -X POST localhost:8081/v1/proposals -H "Authorization: Bearer dev-mcp-proposer" -H "Content-Type: application/json" \
  -d "{\"type\":\"SANCTION\",\"dedupeKey\":\"demo-$P\",\"playerIds\":[\"$P\"],\"level\":\"WARN\",\"caseIds\":[\"case_demo\"],\"rationale\":\"Demo warning\"}"
```

Approve it in the console with the app open. The phone shows "You received a warning. Play fair." and the Profile lists it.

### 5.11 The rest of the console

- **Match recap**, **Show recap**: standings, top players, the hex that changed hands most, approvals by type.
- **Operations, Dead letters**: messages a service could not read. To create one, send a broken record, then refresh the tab:

  ```bash
  echo 'this is not json' | docker compose exec -T redpanda rpk topic produce presence.pings.v1 -k demo-poison
  ```

  **Say:** "A bad message is set aside and the next one is processed. It does not block the queue." In Redpanda it is in the topics that start with `presence.pings.v1.` and end in `.dlt`.
- **Operations, Match control**: sign out, sign in with `dev-admin`, match ID `demo-1`, **Start match**, **Stop match**. As `dev-moderator` the start is refused: the roles are different. A match ID works once.

### 5.12 Numbers: Grafana, http://localhost:3000 (only after `make up-obs`)

| Panel | Say |
|---|---|
| `double_capture_total` | "It must stay 0. No hexagon was given away twice for the same version" |
| Positions / s | "About 250 a second now: 500 bots, one position every 2 seconds" |
| Hot hex tick p99 | "How long the busiest hexagon takes to update" |
| Consumer lag per group | "Who is behind. This is where we see a slow service" |
| Gateway sockets | "The drop from when we killed the gateway" |

**Say:** "With 2,000 bots on a 32 GB machine: 1,004 positions a second, 610 accepted captures, 0 double captures. The report is in `fabi/load-report.md`."

Name the known limit yourself: at 2,000 bots `arena-query`'s position reader falls behind. The game does not depend on that reader.

### 5.13 Close

**Say:** "Real-time input, one writer for the truth, services that survive a restart, and an AI that can only propose." Then take questions. The requirements, each with its evidence, are in [final-report.md](../w4/final-report.md).

---

## 6. Every localhost address

| Address | What it is | Show it? |
|---|---|---|
| http://localhost:5173 | Web console | Yes, the main screen |
| http://localhost:8080 | Redpanda Console: topics, messages, consumer groups | Yes |
| http://localhost:3000 | Grafana (`make up-obs`) | Yes, at the end |
| http://localhost:9090 | Prometheus, the data behind Grafana | Only if asked |
| http://localhost:8081/actuator/health | `game-ledger` health; its API needs a token | Only if asked |
| http://localhost:8082/v1/connections/stats | `presence-gateway` counters; phones use `ws://localhost:8082/play` | When the gateway is killed |
| http://localhost:8083/v1/stats | `zone-engine` counters | After the engine restart |
| http://localhost:8083/v1/hexes/891e1928ecfffff/live | One hexagon inside the engine | Only if asked about actors |
| http://localhost:8084/v1/rules | `fairplay-detector` rules and overrides | Before and after approving the rule |
| http://localhost:8085/openapi.yaml | `arena-query` API contract | If asked about API documentation |
| http://localhost:8085/v1/leaderboards/teams | The raw JSON behind the leaderboard | Only if asked |
| http://localhost:8092/mcp | `arena-mcp`. Not a page: call it with the curl commands of 5.7 | Through the terminal |
| http://localhost:8090/mcp | The mock MCP server used in development | No |
| http://localhost:8091 | The agent. Not a page: `POST /v1/runs`, `GET /v1/runs/<id>/trace` | Through the console |
| http://localhost:8180 | Keycloak, only with `docker compose --profile auth up -d` | Only if asked about login |

PostgreSQL (5433), Redis (6379) and Kafka (19092) are ports for programs, not pages.

Tokens under `AUTH=dev`: `dev-moderator` (moderate), `dev-admin` (match control), `dev-mcp` (read through MCP), `dev-mcp-proposer` (read and propose), `dev-<playerId>` (act as that player).

## 7. Every Redpanda topic

| Topic | Written by | Read by | Key | What it carries |
|---|---|---|---|---|
| `presence.pings.v1` | gateway | engine, detector, query | player | Positions, kept 6 hours |
| `hex.progress.v1` | engine | gateway, query | region | Capture progress |
| `game.commands.v1` | engine, ledger | ledger | region | Requests: `CaptureCompleted`, `ResyncHex`, `AwardTeamPoints` |
| `game.events.v1` | ledger | engine, gateway, query | region, player or team | Facts: captured, rejected, reverted, joined, sanctioned, points |
| `hex.owners.v1` | ledger | engine, query | hex | Newest owner per hex, compacted |
| `fairplay.signals.v1` | detector | query, agent | player | Suspicion cases |
| `proposal.events.v1` | ledger | query, detector | proposal | Each proposal from created to applied |
| `*.dlt` | whoever failed to read | query | original key | Dead letters |

## 8. If something goes wrong

| Problem | Do this |
|---|---|
| A container is not healthy | `docker compose logs --tail 50 <service>`, then the `up -d --wait` command of part 2 again |
| "port is already allocated" for 8090 | `ARENA_MCP_PORT=8092` is missing in `.env` |
| Containers die one by one | Docker has too little memory: `make down-obs`, close the emulator |
| Map has hexes but no streets | No internet for the map tiles. The game still works |
| Map does not move | Sign in with `dev-moderator`. The sidebar must say "Connected" |
| "Zoom in to show at most 400 active hexes" | Zoom in |
| No Approve button | `LEDGER_PROPOSALS_ENABLED=true` was missing at build time: set it, then `docker compose --profile w4 up -d --build` |
| No cases | The bots ran too briefly, or the console shows another UTC day |
| Agent: 0 proposals, "linked" or "duplicate" under Skipped | It already ran for real today. Use the proposals still `PENDING`, or redo part 2 |
| Agent: "Another run is in progress" | Wait for it to finish, then try again |
| Agent does not answer | `make demo-agent DAY=$DAY`, or **Load saved run** in the console |
| No `CAPTURE HOLD` rows | `AGENT_TRIGGER_ENABLED=true` was missing when the bots started. Skip that point |
| "name cc-bot-swarm is already in use" | `make down-bots`, then start the bots again |
| Bots cannot connect through the gateway | `make down-bots`, then `make up-bots N=500 BOTS_SCENARIO=night`: straight to Kafka. The gateway steps then have no bots to show |

## 9. More bots (32 GB machine only, not the 16 GB MacBook)

After the main demo, with the night bots stopped:

```bash
make down-bots
make up-city
make up-race
```

`up-city` starts 1,600 walkers through the gateway; `up-race` sends 400 bots of all teams to Piața Victoriei. Show that square (`891e1928ecfffff`) on the map and "Hot hex tick p99" in Grafana.

## 10. Stop

```bash
make down-bots
docker compose --profile w2 --profile w3 --profile w4 --profile w5 --profile obs down
```

This keeps the data. To rehearse again on the same day, use part 2, which starts with `down -v`.
