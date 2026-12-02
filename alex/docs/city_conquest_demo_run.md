# CityConquest demo run

Run everything below in Git Bash from `D:\CityConquest`. PowerShell handles the quotes in the curl commands differently and they would break. Start Docker Desktop first. The full stack needs about 6 GB of RAM.

## 0. One-time setup

```bash
cd /d/CityConquest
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

### Agent

The rule-only agent runs against the mock MCP server and files proposals:

```bash
docker compose --profile w5 up -d --build --wait
curl -s -X POST localhost:8091/v1/runs -H "Content-Type: application/json" -d '{"dryRun":false,"day":"2026-12-09"}'
```

The reply lists the cases it gathered and the proposals it filed. Say plainly that it uses the mock MCP server: the real path through arena-mcp into the ledger is Week 3 work.

## 6. Mobile app on the Android emulator (W5)

The app needs the gateway (profile w2) and, since Abud turned the gateway's stub echo off, the real engine (profile w3) to fill the ring. Both are already up if you ran the steps above; otherwise:

```bash
docker compose --profile w2 --profile w3 up -d --build --wait
```

Start the Android emulator from Android Studio, then:

```bash
cd mobile
npx expo start --android
```

`mobile/.env` already points at the emulator through `10.0.2.2`. In the app:

1. Join with a handle and a team. The map opens.
2. In a second Git Bash window: `cd /d/CityConquest/mobile && npm run walk`. This moves the emulator's GPS about 80 m every 2 seconds, roughly 140 km/h, so the safety screen appears while it moves. It then stands still and the capture ring fills.
3. Open the Team and Profile tabs.
4. In the emulator's quick settings, turn airplane mode on. The red "Disconnected" banner appears; turn it off and it goes away.

## Shutting down

```bash
make down-bots
docker compose --profile w2 --profile w3 --profile w4 --profile w5 down
```

> Step 4 follows Abud's own end-to-end check in `abud/GLOSSARY.md`, which he ran on compose. I put these commands together from the Makefile, the compose file and the code; I didn't run any of them, because Docker isn't running here. Rehearse the whole list once tonight. If step 6 says adb isn't found, add Android SDK platform-tools to your PATH.
