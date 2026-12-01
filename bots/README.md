# bot-swarm (W3)

Simulated players, one virtual thread per bot (design §3.2), each sending a position every 2 s like the app (§3.12).

Each bot first joins its team through the ledger, with `POST /v1/players` and the dev token `Bearer dev-<playerId>` (§3.3: "join team, profile"). A rerun counts as already joined; the ledger keeps the team of the first join. `--join false` skips this.

- `--sink ws` (default): the `/play` WebSocket. Each bot sends `hello`, waits for `welcome`, then sends `position` frames (`contracts/play-draft.md`). It works against W2's gateway and W5's mock (`cd mobile; npm run mock`).
- `--sink kafka`: writes `presence.pings.v1` directly, as the gateway does (`contracts/schemas/PlayerPosition.schema.json`).
- `--scenario hex` (default): every bot stays inside one cell. The default cell is Piața Victoriei, the design's hot hex (§3.6, H6).
- `--scenario walk`: bots walk named streets of central Timișoara.
- `--scenario night`: the design's seeded night (§3.10), see below.

`deviceSeq` starts at the run's start time in milliseconds, so a rerun is never taken for a replay (the engine drops anything not newer, §3.4).

`--help` lists every option. The run ends with one JSON line of counters.

```powershell
# design 3.13: 500 walking bots of all teams in the background, 5% labelled cheaters, until make down-bots
make up-bots N=500

# 50 bots of team BLUE in one hex, straight to Kafka, for 30 s
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 50 --sink kafka --duration-s 30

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

## Chaos mode v1

- `--chaos-dup-pct P`: P% of positions are sent twice, with the same `deviceSeq`.
- `--chaos-replay-s S` (with `--chaos-replay-every-s E`, default 120): every E seconds each bot sends its last S seconds of positions again, oldest first, as a phone that comes back online. On `/play` it first closes its socket and connects again with a new `hello`.

The gateway and the engine drop anything whose `deviceSeq` is not newer (H5); the engine counts them in `pingsStale`. Chaos mode v2 (10% duplicates, a poison message a minute) and the H5 test are Week 3.

## Places

From OpenStreetMap (© OpenStreetMap contributors, ODbL 1.0), in `src/main/resources/osm/`, each file naming its Overpass query and data date:

- `timisoara-center.geojson`: 40 named walkable streets of central Timișoara and the old town.
- `timisoara-tram.geojson`: 16 tram corridors, tram tracks joined where exactly two meet, one track per double line, each at least 900 m.
- `timisoara-dorms.geojson`: the 49 student dormitories. The night's 8 dominance hexes are the resolution-9 cell with the most dormitories (the UPT and UVT student complex) and the 7 dormitory cells nearest to it.
