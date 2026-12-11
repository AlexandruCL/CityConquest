# CityConquest

A real-time territory game played on the streets of Timișoara. The city is split into H3 hexagons. Players of three teams (RED, BLUE, GREEN) walk into a hex with their phones and stand in it until the capture ring fills; the hex then turns their colour. A fair-play pipeline flags cheaters (teleporting, mock GPS, riding a tram), an AI steward proposes sanctions, and a human moderator approves them in a web console.

The design is `C-CityConquest-design.pdf` (not in git). The build plan is [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md), with one plan per lane in [plan/](plan/).

## Lanes

| Lane | Owner | What it builds | Folders |
|---|---|---|---|
| W1 Ledger + infra | Ionut | `game-ledger`, the one writer of the game database: captures, players, proposals, sanctions, team points; compose, Keycloak, CI | `ledger/`, `infra/` |
| W2 Edge + fair-play | Abud | `presence-gateway` (WebSocket `/play`), `fairplay-detector` (Kafka Streams rules that raise suspicion cases) | `gateway/`, `fairplay/` |
| W3 Engine + bots | Fabi | `zone-engine` (one actor per hex, capture rules), the bot swarm and the seeded night | `engine/`, `bots/` |
| W4 Read side + console | Capa in Weeks 1 and 2, Alex from Week 3 | `arena-query` (read models, leaderboards, SSE), `arena-console` (moderator web console), `arena-mcp` (MCP server for the agent) | `query/`, `web/`, `mcp/` |
| W5 Mobile + agent | Alex | The Expo app, the fair-play steward agent and its mock MCP server | `mobile/`, `agent/`, `agent-mock-mcp/` |

Each person keeps a record of decisions and hand-offs in their own folder (`alex/GLOSSARY.md`, `ionut/GLOSSARY.md`, ...).

## Run it

Needs Docker Desktop, GNU make, Java 25 and Node 24 for local builds. From the repository root:

```bash
make up                                                              # broker, databases, Redis, ledger
docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --build --wait
```

`make up` copies `.env.example` to `.env` the first time, and on an existing `.env` it adds every key the file lacks, with the example's value; lines already there are never changed. Passwords and LLM keys (`GAMEDB_PASSWORD`, `READDB_PASSWORD`, `KEYCLOAK_ADMIN_PASSWORD`, `KEYCLOAK_DEV_PASSWORD`, `CC_AGENT_CLIENT_SECRET`, `GEMINI_API_KEY`, `GROQ_API_KEY`, `GITHUB_MODELS_TOKEN`) are Docker secrets: compose mounts each one as a file in `/run/secrets` for the services that use it, and they read it there, not from their environment. `.env`, which git ignores, is still the one place to set them.

| Profile | Service | Address |
|---|---|---|
| (always) | `game-ledger` | http://127.0.0.1:8081 |
| (always) | Redpanda (Kafka API) | 127.0.0.1:19092 |
| (always) | Redpanda Console | http://127.0.0.1:8080 |
| (always) | `readdb` (PostgreSQL) | 127.0.0.1:5433 |
| (always) | Redis | 127.0.0.1:6379 |
| `auth` | Keycloak | http://127.0.0.1:8180 |
| `w2` | `presence-gateway` | ws://127.0.0.1:8082/play |
| `w2` | `fairplay-detector` | http://127.0.0.1:8084 |
| `w3` | `zone-engine` | http://127.0.0.1:8083 |
| `w4` | `arena-console` | http://127.0.0.1:5173 |
| `w4` | `arena-query` | http://127.0.0.1:8085 |
| `w4` | `arena-mcp` | http://127.0.0.1:8090/mcp, or `ARENA_MCP_PORT` |
| `w5` | `agent` (fair-play steward) | http://127.0.0.1:8091 |
| `w5` | `agent-mock-mcp` | http://127.0.0.1:8090/mcp |

`arena-mcp` and the mock MCP server both default to host port 8090. When you run `w4` and `w5` together, set `ARENA_MCP_PORT=8092` in `.env`.

Local logins use `AUTH=dev`: the bearer token `dev-<id>` acts as that user. `dev-moderator` is a moderator, `dev-mcp` can read through MCP and `dev-mcp-proposer` can also propose.

## Everyday tasks

| Task | How |
|---|---|
| Seed a night of bots with labelled cheaters | `make up-bots N=100 BOTS_SCENARIO=night`, wait, `make down-bots`, then `make load-labels` |
| Load the city with bots | `make up-bots N=2000` straight to Kafka (bots retry a join the ledger answers with 503, so they may all arrive at once), `BOTS_ARGS="--chaos v2"` for the design's chaos scenario; through presence-gateway as in the demo, `make up-city` (1,600 walkers) and `make up-race` (400 bots converge on Piața Victoriei); `make down-bots` stops all of them |
| Watch the capture dashboard | `make up-obs`, then Grafana on http://localhost:3000 ("CityConquest capture": positions/s, lag per group, captures accepted / rejected / reverted, `double_capture_total`, hot hex tick p99, container memory) and Prometheus on http://localhost:9090; `make down-obs`. Results of the final load tests: [fabi/load-report.md](fabi/load-report.md) |
| Load-test HTTP with Gatling | `cd bots && ./mvnw -B -Pgatling test-compile gatling:test -Dgatling.simulationClass=cityconquest.load.EngineHttpSimulation` (or `PlayerHttpSimulation`); see [bots/README.md](bots/README.md) |
| Load the known false-positive zones (`old_town`, `tram_corridor`) | `make load-zones` (after `arena-query` has started once) |
| Replay a topic's contract fixtures | `make replay-fixtures TOPIC=<topic>` |
| Moderate | Open the console, **Moderator access**, token `dev-moderator`, then **Moderation** |
| Run the agent on the real MCP server | In `.env`: `LEDGER_PROPOSALS_ENABLED=true`, `STEWARD_MCP_URL=http://arena-mcp:8090`, `MCP_AUTH_TOKEN=dev-mcp-proposer`; then `POST :8091/v1/runs {"dryRun":false,"day":"<UTC date>"}` |
| Use a live LLM in the agent | `GEMINI_API_KEY`, `GEMINI_MODEL`, `GROQ_API_KEY` and `LLM_MODE=live` in `.env`; without them the agent replays recorded replies |
| Run the app | `cd mobile && npx expo start --android` (emulator) or Expo Go on a phone; `npm run mock` serves a stand-in ledger, gateway and query service |

The full demo, step by step, is in [alex/docs/city_conquest_demo_run.md](alex/docs/city_conquest_demo_run.md).

## Contracts

Everything services exchange is agreed in [contracts/](contracts/) before it is coded: Kafka topics ([topics.md](contracts/topics.md)), event JSON schemas and fixtures, OpenAPI files for the HTTP services ([openapi/](contracts/openapi/)), AsyncAPI for the `/play` socket and the query service's inputs ([asyncapi/](contracts/asyncapi/)), and the MCP tool schemas ([mcp/tools.json](contracts/mcp/tools.json)). The contracts are still drafts; [contracts/README.md](contracts/README.md) lists the open points.

## Verify

Each Java service has its own Maven wrapper. The integration tests start PostgreSQL, Redis or Redpanda with Testcontainers, so Docker must be running.

```bash
cd ledger && ./mvnw -B verify      # likewise in engine/, gateway/, fairplay/, query/, mcp/, agent/, agent-mock-mcp/, bots/
cd web && npm ci && npm test && npm run build
cd mobile && npm ci && npm run typecheck && npm test && npm run test:mock
```

GitHub Actions runs the same checks on every push and pull request ([.github/workflows/build.yml](.github/workflows/build.yml)).

## Where to read more

| Topic | Where |
|---|---|
| Plan, weeks, hazards H1 to H15, cut line | [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md) |
| One lane's plan | [plan/](plan/) |
| A service's own notes | [ledger/](ledger/README.md), [engine/](engine/README.md), [gateway/](gateway/README.md), [fairplay/](fairplay/README.md), [bots/](bots/README.md) |
| Plain-language explainers: technologies, demo run, who did what, Weeks 3 and 4 | [alex/docs/](alex/docs/) |

## Read side, console and MCP (W4)

### Query and SSE

```bash
curl -fsS http://127.0.0.1:8085/openapi.yaml
curl -fsS "http://127.0.0.1:8085/v1/hexes?bbox=21.19,45.72,21.27,45.79&res=9"
curl -N --max-time 18 -H "Authorization: Bearer dev-moderator" -H "Accept: text/event-stream" http://127.0.0.1:8085/v1/stream/console
```

The console stream sends a `refresh` event at once and every 15 seconds; named events carry the changed aggregate's ID. A slow subscriber can miss some and recovers by reloading the HTTP snapshot. The map uses OpenFreeMap with MapLibre and needs network access for the basemap.

### MCP

```bash
curl -fsS http://127.0.0.1:8090/mcp -H "Authorization: Bearer dev-mcp" -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

Read tools need `mcp:read`; propose tools need `mcp:propose` and an `X-Agent-Run-Id` header. The server offers five read tools and these propose tools:

| Tool | Offered |
|---|---|
| `propose_sanction`, `propose_case_dismissal`, `propose_capture_hold` | By default |
| `propose_detector_rule`, `propose_hex_mask`, `propose_hex_weight` | Only when their ledger types are listed in `LEDGER_PROPOSAL_TYPES` (default `SANCTION,CASE_DISMISSAL,CAPTURE_HOLD`); the ledger adds them in Week 4 |

Every propose tool checks the case IDs against `arena-query` before it calls the ledger, enforces its bounds (for example at most 10 players per sanction, 1 to 10 minutes per capture hold), and allows 10 distinct proposals per run. A caller may pass its own `dedupeKey`; the ledger files the proposal under it. Proposals reach the ledger only with `LEDGER_PROPOSALS_ENABLED=true`.

### Projections and replay

PostgreSQL holds deduplicated facts and version-fenced current state; Kafka offsets commit after the database transaction. A malformed record goes to its `<source>.cc-query.dlt` topic. Ownership and progress are mirrored in Redis hashes.

Team rankings sum point awards; player rankings count unreverted capture contributions. Each scoring change bumps a revision in the same transaction. A rebuild computes both sorted sets under temporary Redis keys and swaps them in one Lua script, so a rebuild never drops a live change (hazard H10).

To replay into a fresh read database, stop the query consumers and reset only the W4 consumer groups to the earliest offsets. Kafka retention limits how far back that goes; back up `readdb` to keep older projections.

### Configuration

- `arena-query`: `READDB_URL`, `READDB_USER`, `READDB_PASSWORD`, `KAFKA_BOOTSTRAP`, `REDIS_URL`, `CONSOLE_ORIGINS`.
- `arena-mcp`: `QUERY_URL`, `LEDGER_URL`, `REDIS_URL`, `LEDGER_PROPOSALS_ENABLED`, `LEDGER_PROPOSAL_TYPES`. It forwards the caller's bearer token.
- `arena-console`: `VITE_MAP_STYLE`; the approve and match-control buttons are turned on at build time from `LEDGER_PROPOSALS_ENABLED` and `LEDGER_MATCH_CONTROL_ENABLED`. Match control waits for the ledger's start and stop endpoints.
- With `AUTH=oidc` and `OIDC_ISSUER`, the services accept signed Keycloak tokens and read the `MODERATOR` and `ADMIN` realm roles.
