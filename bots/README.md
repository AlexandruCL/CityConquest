# bot-swarm (W3)

Simulated players, one virtual thread per bot (design §3.2), each sending a position every 2 s like the app (§3.12).

Each bot first joins its team through the ledger, with `POST /v1/players` and the dev token `Bearer dev-<playerId>` (§3.3: "join team, profile"). A rerun counts as already joined; the ledger keeps the team of the first join. `--join false` skips this. A join the ledger cannot take now is tried again (Week 4): a 503 (the ledger's bulkhead answers it, with `Retry-After: 1`, to a join that waited 4 s), a 429, 500, 502 or 504, a timeout or a failed connection, after the reconnect policy's wait below and at least `Retry-After`, for up to 5 minutes (or the run's end); the end counters show `joinRetries`, and `joinFailures` only for bots that never got in. Any other answer is final.

- `--sink ws` (default): the `/play` WebSocket. Each bot sends `hello`, waits for `welcome`, then sends `position` frames (`contracts/play-draft.md`). It works against W2's gateway and W5's mock (`cd mobile; npm run mock`).
- `--sink kafka`: writes `presence.pings.v1` directly, as the gateway does (`contracts/schemas/PlayerPosition.schema.json`).
- `--scenario hex` (default): every bot stays inside one cell. The default cell is Piața Victoriei, the design's hot hex (§3.6, H6).
- `--scenario walk`: bots walk named streets of central Timișoara.
- `--scenario night`: the design's seeded night (§3.10), see below.

`deviceSeq` starts at the run's start time in milliseconds, so a rerun is never taken for a replay (the engine drops anything not newer, §3.4). `steps` is the pedometer count since the bot's previous position, as in the design's sample (§3.5, `"steps": 6`) and as fairplay-detector reads it; a walker sends about 3 to 5 every 2 s, a rider or a speed spoofer 0.

Each connection carries a W3C `traceparent` (design §3.15): on `/play` in the handshake, which the gateway continues on each ping; on Kafka as a header on each record, a new span per position, as the gateway writes them.

On `/play`, a bot whose connection is refused (the gateway's admission answers 503 above 200 connections a second) or dropped (the gateway restarts) connects again after uniform(1, min(30, 2 + n/2)) seconds, n being its failures in a row, reset by a `welcome`. That is the gateway's client policy (W2, design §3.6 H7); it brings 2,000 bots back in about 12 s.

`--help` lists every option. The run ends with one JSON line of counters.

```powershell
# design 3.13: 500 walking bots of all teams in the background, 5% labelled cheaters, until make down-bots
make up-bots N=500

# 50 bots of team BLUE in one hex, straight to Kafka, for 30 s
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 50 --sink kafka --duration-s 30

# the demo's 2,000 (Week 4): 1,600 walkers, then 400 converging on Piata Victoriei, all through presence-gateway
make up-city
make up-race
make down-bots

# 20 bots walking, against a /play server on the host's port 8082
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 20 --scenario walk --team all
```

With a local JDK 25: `./mvnw -B package -DskipTests`, then `java --enable-native-access=ALL-UNNAMED -jar target/bot-swarm.jar --help`.

## Labelled cheaters

`--cheaters-pct P` makes `P`% of the bots cheaters (default 5 for `walk`, 0 for `hex`): bot `i` cheats when `floor(i·P/100) > floor((i−1)·P/100)`, so exactly `floor(n·P/100)` of `n`, every 20th for 5%. They take three kinds in turn (§3.2: "teleport, spoofed speed, mock flag"):

| Kind (`pattern`) | What it sends |
|---|---|
| `TELEPORT_MOCK` | Walks 1.5–4 minutes (the first time 30 s–2.5 min), then with the mock flag on jumps 3–8 km in one position (§3.10: "jumps of 3–8 km in under 10 s with mock flag on"), stays 40–90 s with an accuracy of 3–5 m and no speed, jumps back, mock off. |
| `SPEED_SPOOF` | Moves at 25–40 km/h but reports 3.5–5.5 km/h, so the 20 km/h speed lock does not stop it; its pedometer never moves. |
| `MOCK_FLAG` | Walks honestly with the mock-location flag on. |

Who cheats depends only on the options, so a rerun with the same options has the same cheaters.

## Ground-truth labels

With `--labels-file PATH` (in compose `BOTS_LABELS_FILE=/labels/labels.csv`, which is `bots/labels/labels.csv` on the host, gitignored) the run writes CSV with one row per bot and UTC day it covers:

```
day,player_id,cheating,pattern
2026-12-09,bot_0019,false,NONE
2026-12-09,bot_0020,true,TELEPORT_MOCK
```

The file is written when the run starts and rewritten whole when it crosses midnight UTC. `make load-labels` (or `sh bots/load-labels.sh [file]`) puts `day`, `player_id` and `cheating` into readdb's `arena_read.detector_label`, replacing rows of the same day and player; arena-query's `detector_quality` compares the suspicion cases with them (§3.15). arena-query creates that table, so it must have started once (`docker compose --profile w4 up -d --wait`). Each run rewrites the file with its own bots: load it after each run you want counted.

## The seeded night (`--scenario night`)

The patterns of the design's sample run (§3.10), with its counts, for W5's agent and W4's read side:

| Bots | Kind (`pattern`) | Cheating | What they do |
|---|---|---|---|
| 1–7 | `TELEPORT_MOCK` | yes | as above, from central streets |
| 8–30 | `TRANSIT_PASSENGER` | no | ride a tram line at 25–45 km/h, phone honest, no steps |
| 31–48 | `OLD_TOWN_MULTIPATH` | no | walk the old town (Cetate); one position in four is 150–300 m off with an accuracy of 45–80 m |
| 49–61 | `MIXED` | no | walk; about every 5 minutes a 400–900 m jump at 15–30 m accuracy, about every 10 minutes one position with the mock flag |
| 62–85 | `DOMINANCE` | no | 3 BLUE bots in each of 8 hexes near the student dorms, holding them for BLUE |
| 86– | `NONE` | no | walk central streets |

It needs at least 85 bots; the sample had 1,800 (`make up-bots N=1800 BOTS_SCENARIO=night`). Player IDs start with `night_` unless `--prefix` says otherwise, so the night's teams do not clash with earlier `bot_` joins. The sample covers a whole day and the dominance row 7 days; a run covers its own length, so the night is as long as you let it run.

## Chaos mode

- `--chaos-dup-pct P`: P% of positions are sent twice, with the same `deviceSeq`.
- `--chaos-replay-s S` (with `--chaos-replay-every-s E`, default 120): every E seconds each bot sends its last S seconds of positions again, oldest first, as a phone that comes back online. On `/play` it first closes its socket and connects again with a new `hello`. A bot whose connection failed also sends its last S seconds again once it is back.
- `--chaos-poison-per-min N`: N malformed positions a minute from one extra player, `<prefix>_chaos` (three kinds in turn: wrong field types, cut-off JSON, an array). The gateway sends such a frame to `presence.pings.dlt` and keeps the socket; through `--sink kafka` the engine sends it to `presence.pings.v1.cc-zone-engine.dlt` and goes on (H14).
- `--chaos v2`: the design's chaos scenario (§3.15: "10% duplicate positions, replay on reconnect, 1 poison message/min"), the same as `--chaos-dup-pct 10 --chaos-replay-s 60 --chaos-poison-per-min 1`. Options after it override.

The gateway and the engine drop anything whose `deviceSeq` is not newer (H5); the engine counts them in `pingsStale`. `H5ReplayTest` in the engine proves the progress is the same as a clean run's.

```powershell
# chaos v2 on the stack: 500 walkers straight to Kafka
make up-bots N=500 BOTS_ARGS="--chaos v2"
```

## Gatling for HTTP

The design's load tests use the bot swarm for positions and Gatling for HTTP (§3.15). Two simulations, in `src/gatling/java`, behind the Maven profile `gatling` (the normal build does not download Gatling):

| Simulation | What it does | Holds |
|---|---|---|
| `cityconquest.load.EngineHttpSimulation` | 200 users a second for 60 s, each reading zone-engine's `/v1/stats`, the hot hex's `/v1/hexes/{h3}/live` and `/health`: the console and dashboard polling while the bots play | no failed request, p99 under 100 ms |
| `cityconquest.load.PlayerHttpSimulation` | 2,000 phones arriving over 60 s: `POST /v1/players` and `GET /v1/players/me` on game-ledger, then `GET /v1/hexes`, `/v1/leaderboards/teams` and `/v1/leaderboards/players` on arena-query (needs `AUTH=dev`) | no failed request, p95 under 500 ms, p99 under 1 s |

```powershell
cd bots
./mvnw -B -Pgatling test-compile gatling:test "-Dgatling.simulationClass=cityconquest.load.EngineHttpSimulation"
./mvnw -B -Pgatling test-compile gatling:test "-Dgatling.simulationClass=cityconquest.load.PlayerHttpSimulation"
```

`-Dengine=`, `-Dledger=`, `-Dquery=` (or `ENGINE_URL`, `LEDGER_URL`, `QUERY_URL`) point them elsewhere; `-Drate=`, `-Dplayers=`, `-Dseconds=`, `-Dp95=`, `-Dp99=` change the load and the limits. The report is in `target/gatling/`.

## Places

From OpenStreetMap (© OpenStreetMap contributors, ODbL 1.0), in `src/main/resources/osm/`, each file naming its Overpass query and data date:

- `timisoara-center.geojson`: 40 named walkable streets of central Timișoara and the old town.
- `timisoara-tram.geojson`: 16 tram corridors, tram tracks joined where exactly two meet, one track per double line, each at least 900 m.
- `timisoara-dorms.geojson`: the 49 student dormitories. The night's 8 dominance hexes are the resolution-9 cell with the most dormitories (the UPT and UVT student complex) and the 7 dormitory cells nearest to it.
