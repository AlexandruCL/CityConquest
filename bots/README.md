# bot-swarm (W3)

Simulated players, one virtual thread per bot (design §3.2), each sending a position every 2 s like the app (§3.12).

Each bot first joins its team through the ledger, with `POST /v1/players` and the dev token `Bearer dev-<playerId>` (§3.3: "join team, profile"). A rerun counts as already joined. `--join false` skips this.

- `--sink ws` (default): the `/play` WebSocket. Each bot sends `hello`, waits for `welcome`, then sends `position` frames (`contracts/play-draft.md`). It works against W5's mock (`cd mobile; npm run mock`) and will work against W2's gateway.
- `--sink kafka`: writes `presence.pings.v1` directly, as the gateway will (`contracts/schemas/PlayerPosition.schema.json`). This is how the engine is driven until the gateway lands.
- `--scenario hex` (default): every bot stays inside one cell. The default cell is Piața Victoriei, the design's hot hex (§3.6, H6).
- `--scenario walk`: bots walk named streets of central Timișoara, from `src/main/resources/osm/timisoara-center.geojson` (40 OpenStreetMap ways, © OpenStreetMap contributors, ODbL 1.0).

`deviceSeq` starts at the run's start time in milliseconds, so a rerun is never taken for a replay (the engine drops anything not newer, §3.4).

`--help` lists every option. The run ends with one JSON line of counters.

```powershell
# design 3.13: 500 walking bots of all teams in the background, until make down-bots
make up-bots N=500

# 50 bots of team BLUE in one hex, straight to Kafka, for 30 s
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 50 --sink kafka --duration-s 30

# 20 bots walking, against a /play server on the host's port 8082
docker compose --env-file .env.example --profile bots run --rm bot-swarm --bots 20 --scenario walk --team all
```

With a local JDK 25: `./mvnw -B package -DskipTests`, then `java --enable-native-access=ALL-UNNAMED -jar target/bot-swarm.jar --help`.

Week 1 has no cheaters yet: `mockFlag` is always false. Week 2 adds the 5% labelled cheaters (teleport, spoofed speed, mock flag) and the labels file. It also adds the honest patterns of the design's seeded night (§3.10): tram riders at 25–45 km/h and old-town GPS noise.
