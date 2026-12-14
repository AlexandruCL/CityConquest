# CityConquest demo run

On Windows, run everything below in Git Bash from `D:\CityConquest`. PowerShell handles the quotes in the curl commands differently and they would break. On a MacBook, use Terminal (zsh) from the repository folder and read "On a MacBook" first. Start Docker Desktop first. The full stack needs about 6 GB of RAM.

## On a MacBook

The commands in parts 1 to 5 run unchanged in the macOS Terminal. What differs from the Windows steps:

**Install once** (with [Homebrew](https://brew.sh)):

```bash
brew install --cask docker   # Docker Desktop; skip if it is already installed
brew install node@24         # only for the console, the app and the mock (npm)
brew install --cask temurin@25   # only for ./mvnw verify; the stack builds its Java inside Docker
```

macOS ships GNU Make 3.81, which runs this Makefile. Git comes with the Xcode command line tools (`xcode-select --install`).

**Docker Desktop memory.** In Docker Desktop, Settings, Resources, give it at least 8 GB of memory, or the full stack plus bots gets killed one container at a time. On a 16 GB MacBook keep bots at `N=100`, as in part 5.

**Folder.** Wherever you cloned the repository replaces `/d/CityConquest`, for example:

```bash
cd ~/Projects/CityConquest
```

**Apple Silicon.** All images in `docker-compose.yml` have arm64 builds, so nothing runs under emulation.

**The app (part 6).** The Android emulator from Android Studio runs part 6 as written, `npm run walk` included. If `emulator` or `adb` is not found, add the SDK tools to your PATH (in `~/.zshrc`):

```bash
export PATH="$HOME/Library/Android/sdk/emulator:$HOME/Library/Android/sdk/platform-tools:$PATH"
```

**Real phones (part 7).**

- The laptop's Wi-Fi address is `ipconfig getifaddr en0` (not `ipconfig`). The first time a phone connects, macOS may ask whether Docker may accept incoming connections: allow it.
- Install cloudflared with `brew install cloudflared`, then run `sh alex/demo/tunnels.sh` as on Windows. Stop the tunnels with `pkill cloudflared` instead of `taskkill`. The logs are in `$TMPDIR/cc-tunnels/`, not `/tmp/cc-tunnels/`.
- The Android APK builds from any folder; the 260-character path limit is a Windows problem. Gradle needs JDK 17, so point it at the one inside Android Studio before `./gradlew assembleRelease`:
  ```bash
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  ```

## 0. One-time setup

```bash
cd /d/CityConquest      # on a Mac: cd to your clone, e.g. ~/Projects/CityConquest
cp -n .env.example .env
echo "ARENA_MCP_PORT=8092" >> .env
```

The last line moves arena-mcp off port 8090. Without it, arena-mcp (step 1) and agent-mock-mcp (step 4) both claim 8090 and one of them won't start.

## 1. The city running live (W3 + W1 + W4)

```bash
docker compose --profile w3 --profile w4 up -d --build --wait
make up-bots N=500
```

Then open:

- http://localhost:5173: the console, with the live map, leaderboards and team points (points arrive once a minute)
- http://localhost:8080: the Redpanda console. Under Topics, show `presence.pings.v1`, `game.commands.v1` and `game.events.v1` filling up.

Engine stats (run it twice to show the numbers rising):

```bash
curl -s localhost:8083/v1/stats
```

Leave it running for 10 minutes. That covers the "500 bots run for 10 min" check that nothing proves yet.

## 2. Engine restart without double capture (W3)

```bash
docker compose restart zone-engine
curl -s localhost:8083/v1/stats
```

After the restart, `bootstrapMs` and `ownersConsumed` show the engine re-read the owners before taking positions. Next, check for duplicate captures:

```bash
docker compose exec gamedb psql -U ledger -d gamedb -c "SELECT h3, version, count(*) FROM capture GROUP BY h3, version HAVING count(*) > 1;"
```

It should return 0 rows, meaning no hex was captured twice for the same owner version.

## 3. Labelled cheaters (W3, and W4's detector quality)

```bash
head -5 bots/labels/labels.csv
grep -c ",true," bots/labels/labels.csv
make load-labels
docker compose exec readdb psql -U cc -d readdb -c "SELECT cheating, count(*) FROM arena_read.detector_label GROUP BY cheating;"
```

The cheater count should be about 5% of the bots, each labelled teleport, speed or mock flag.

## 4. Cheat detection live (W2)

Abud's gateway now forwards the real engine's progress to every socket, and his detector watches every player's last 30 minutes for cheating. Start both (profile w2), then send the seeded night through the gateway instead of straight to Kafka:

```bash
docker compose --profile w2 up -d --build --wait
make down-bots
make up-bots N=100 BOTS_SINK=ws BOTS_SCENARIO=night
```

The detector's rules and their weights:

```bash
curl -s localhost:8084/v1/rules
```

After about a minute, the cases it raised on `fairplay.signals.v1` (also visible in the Redpanda console under Topics):

```bash
docker compose exec redpanda rpk topic consume fairplay.signals.v1 -n 5
```

What to point out, from Abud's own night run (100 bots, 3 minutes):

- All 7 teleporters are caught with `[MOCK_FLAG, TELEPORT]` and a score of 0.94.
- Tram riders get `[SPEED, STEPS]` with `zone` `tram_corridor`, and old-town walkers with bad GPS get `[ACCURACY]` with `zone` `old_town`. The detector only names the zone; deciding these are innocent is the agent's job.
- The tricky honest players (MIXED, DOMINANCE) and the plain walkers get no case at all.

One teleporter's features, as the detector sees them:

```bash
P=$(grep TELEPORT_MOCK bots/labels/labels.csv | head -1 | cut -d, -f2); echo $P
curl -s localhost:8084/v1/players/$P/features
```

The gateway's counters. `fanoutIn` and `framesOut` show progress flowing back out to the bots, and `conflated` counts frames replaced by a newer one for the same hex, so a slow phone gets the latest state instead of a backlog:

```bash
curl -s localhost:8082/v1/connections/stats
```

Finally load this run's labels so the console's detector quality compares the cases with the truth. The night run rewrote `labels.csv`, so this replaces the labels from step 3:

```bash
make load-labels
```

In the console (http://localhost:5173), open the cases list and the detector quality panel.

## 5. Moderation: proposals, sanctions and the agent (W1 + W5)

### Ledger flow

A player joins, a proposal is filed, a moderator approves it, and the player's `sanctionVersion` goes from 0 to 1:

```bash
curl -s -X POST localhost:8081/v1/players -H "Authorization: Bearer dev-demo1" -H "Content-Type: application/json" -d '{"handle":"demo1","teamId":"RED"}'

PID=$(curl -s -X POST localhost:8081/v1/proposals -H "Authorization: Bearer dev-mcp-proposer" -H "Content-Type: application/json" \
  -d '{"type":"SANCTION","dedupeKey":"demo-1","playerIds":["demo1"],"level":"WARN","caseIds":[],"rationale":"teleport demo"}' \
  | sed -E 's/.*"proposalId":"([^"]+)".*/\1/'); echo $PID

curl -s -X POST localhost:8081/v1/proposals/$PID/approve -H "Authorization: Bearer dev-moderator"
curl -s localhost:8081/v1/players/me -H "Authorization: Bearer dev-demo1"
```

The last command should show `"sanctionVersion":1`. If you rehearse first, change `demo1` and `demo-1` before the real demo: both must be new each time, or the ledger returns the earlier result.

### Agent on the seeded night

This is the run that worked on 2 December. The agent reads the night's cases through `arena-mcp`, files its proposals into the ledger, and a moderator approves them in the console.

1. In `.env`, set:
   ```
   LEDGER_PROPOSALS_ENABLED=true
   ARENA_MCP_PORT=8092
   STEWARD_MCP_URL=http://arena-mcp:8090
   MCP_AUTH_TOKEN=dev-mcp-proposer
   ```
   Leave `LLM_MODE` unset: the agent then uses its recorded replies, which give the same answer every time.
2. Start everything and seed the night (about 12 minutes; 100 bots fit a 16 GB laptop):
   ```bash
   make up
   docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --build --wait
   make load-zones
   make up-bots N=100 BOTS_SCENARIO=night
   # wait 10 minutes
   make down-bots
   make load-labels
   ```
3. Run the agent for today's UTC date, first as a dry run, then for real:
   ```bash
   DAY=$(date -u +%F)
   curl -s -X POST localhost:8091/v1/runs -H "Content-Type: application/json" -d "{\"dryRun\":true,\"day\":\"$DAY\"}"
   curl -s -X POST localhost:8091/v1/runs -H "Content-Type: application/json" -d "{\"dryRun\":false,\"day\":\"$DAY\"}"
   ```
   Expect about 50 cases and 6 proposals: one `SUSPEND_24H` for `night_0001` to `night_0007`, a tram dismissal, an old-town dismissal, the old-town accuracy rule, a transit mask on the tram hexes and half weight on the hexes one team holds over 90% of the time. (Before PRs #37 and #39 are merged the last three show as `tool not offered`.)
4. Show one run step by step: `curl -s localhost:8091/v1/runs/<runId>/trace`.
5. In the console (part 1), open **Moderation**, then **Proposals**, and approve the `SUSPEND_24H`. Then `curl -s localhost:8081/v1/players/me -H "Authorization: Bearer dev-night_0001"` shows `"sanctionVersion":1`.

Since Week 4 (PRs #37 to #39):

- **Approve the rule, the mask and the weight** in the same Proposals tab. `curl -s localhost:8084/v1/rules` then shows `"old_town":{"accuracyGateM":30.0}` under `overrides`, and the console map shows the masked and reweighted hexes.
- **Live capture holds:** add `AGENT_TRIGGER_ENABLED=true` to `.env` before step 2. Each teleporter gets a 10-minute `CAPTURE_HOLD` within a second of its case, visible as `APPLIED` in the Proposals tab.
- **From the console:** the **Agent** view runs the same dry run with a click and shows the model's answer per cluster; "Load saved run" shows the live run saved in `alex/demo/agent-run/` when the agent cannot run. **Match recap** shows the day's standings, top players, the most contested hex and the approvals. **Operations**, **Match control** starts and stops a match (sign in as `dev-admin`).
- **No network, no keys:** `make demo-agent DAY=$(date -u +%F)` restarts the agent on recorded replies and prints the run's summary.

The five-minute script is `alex/demo/demo-script.md`; what to open in Redpanda at each step is `alex/w4/redpanda-walkthrough.md`.

For a live model instead of the recorded replies, put `GEMINI_API_KEY`, `GEMINI_MODEL=gemini-3.5-flash-lite` and `GROQ_API_KEY` in `.env`, set `LLM_MODE=live`, and restart the agent with `docker compose --profile w5 up -d agent`. The free tiers answer 429 when over their limit; the run still finishes, on the next provider or on the fixed rules.

## 6. Mobile app on the Android emulator (W5)

**On the real stack.** The app needs the gateway (profile w2) and the engine (profile w3) to fill the ring. Both are up after part 5; otherwise:

```bash
docker compose --profile w2 --profile w3 up -d --build --wait
```

Start the emulator (`emulator -avd cityconquest`, or from Android Studio), then:

```bash
cd mobile
npx expo start --android
```

`mobile/.env` already points at the emulator through `10.0.2.2`. In the app:

1. Join with a handle and a team. The map opens.
2. In a second Git Bash window: `cd /d/CityConquest/mobile && npm run walk`. This moves the emulator's GPS about 80 m every 2 seconds, roughly 140 km/h, so the safety screen appears while it moves. It then stands still and the capture ring fills.
3. Open the Team and Profile tabs. The Profile lists the player's sanctions and warnings.
4. In the emulator's quick settings, turn airplane mode on. The red "Disconnected" banner appears; turn it off and the app reconnects within a few seconds.

**On the mock, to show the notices.** Since PR #37 the real gateway sends "capture reversed" to the phones around a reverted hex. The mock sends it on request, which is easier to rehearse. Stop the stack's ledger, gateway and query first, because the mock uses the same ports (8081, 8082, 8085):

```bash
docker compose stop game-ledger presence-gateway arena-query
cd mobile && npm run mock
```

Join and walk as above, then, from another window:

```bash
H=$(node -e "console.log(require('h3-js').latLngToCell(45.75372,21.23471,9))")
curl -X POST localhost:8085/dev/revert -H "Content-Type: application/json" -d "{\"h3\":\"$H\"}"
P=$(curl -s localhost:8085/v1/leaderboards/players | sed -E 's/.*"id":"([^"]+)".*/\1/')
curl -X POST localhost:8085/dev/sanction -H "Content-Type: application/json" -d "{\"playerId\":\"$P\",\"level\":\"WARN\"}"
curl -X POST localhost:8085/dev/sanction -H "Content-Type: application/json" -d "{\"playerId\":\"$P\",\"level\":\"SUSPEND_24H\"}"
```

The orange notice reads "Capture reversed: hex ..." for 4 seconds, then "You received a warning. Play fair." and "You are suspended until ..." for 6 seconds each, and the Profile lists both. Run `npm run walk` and the `node` line from `mobile/`. The mock keeps players in memory: after a mock restart, join again.

## 7. Real phones (Week 4)

`alex/demo/phone-setup.md` has both routes. On campus Wi-Fi, start the stack with `docker-compose.lan.yml` and point the app at the laptop's address. On mobile data, open three Cloudflare quick tunnels (8081, 8082, 8085), put their addresses in `mobile/.env.demo`, then build the release APK from `D:\CityConquest\mobile` (the worktree's longer path breaks the native build). The iPhone uses Expo Go on the Wi-Fi.

## Shutting down

```bash
make down-bots
docker compose --profile w2 --profile w3 --profile w4 --profile w5 down
```

> Part 4 follows Abud's own end-to-end check in `abud/GLOSSARY.md`. Part 5's agent run and console approval, and part 6 on the mock, were run on 2 December 2026; parts 1 to 4 and part 6 on the real stack were put together from the Makefile, the compose file and the code. Rehearse the whole list once before the demo. If `npm run walk` says adb isn't found, add Android SDK platform-tools to your PATH. With 16 GB of RAM, quit other programs before starting the emulator next to the whole stack.
