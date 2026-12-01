# CityConquest W4

Workstream 4 provides the CQRS query service, moderator console, and steward MCP server. The project-wide architecture and ownership are in [the implementation plan](IMPLEMENTATION_PLAN.md). W4's development scope is in [the workstream plan](plan/W4-readside-console.md).

## Run locally

From the repository root, with Docker Desktop running:

```powershell
docker compose --env-file .env.example --profile w4 up -d --build --wait
docker compose --env-file .env.example --profile w4 ps
Start-Process http://127.0.0.1:5173/
```

Compose starts Redpanda, both PostgreSQL databases, Redis, the ledger, and all three W4 components. The W5 mock server defaults to the same host port as arena-mcp. Set `ARENA_MCP_PORT=8092` in the Compose environment when running both profiles. Inside Compose, the real server stays at `http://arena-mcp:8090/mcp`.

| Surface | Address |
| --- | --- |
| Arena console | http://127.0.0.1:5173/ |
| arena-query readiness | http://127.0.0.1:8085/actuator/health/readiness |
| Query OpenAPI 3.1 | http://127.0.0.1:8085/openapi.yaml |
| Kafka input contract | [AsyncAPI 3.0](contracts/asyncapi/arena-query.yaml) |
| Redpanda Console | http://127.0.0.1:8080/overview |
| MCP (stateless Streamable HTTP) | http://127.0.0.1:8090/mcp |

In the console, open **Moderator access** and enter `dev-moderator` for a local session. Data loads from the running services. Fresh local volumes start with no activity. The map uses OpenFreeMap with MapLibre and needs network access for the default basemap.

### Check the query and SSE APIs

```powershell
curl.exe -fsS http://127.0.0.1:8085/openapi.yaml
curl.exe -fsS "http://127.0.0.1:8085/v1/hexes?bbox=21.19,45.72,21.27,45.79&res=9"
curl.exe -N --max-time 18 -H "Authorization: Bearer dev-moderator" -H "Accept: text/event-stream" http://127.0.0.1:8085/v1/stream/console
```

An SSE connection receives a `refresh` event immediately and every 15 seconds. The curl command intentionally times out after 18 seconds. Named live invalidations carry the affected aggregate ID. A slow subscriber can miss intermediate invalidations and recover by reloading the HTTP snapshot.

To publish a capture command on a local development broker, run the following in PowerShell. It uses the existing ledger command fixture with a Timișoara cell. Use fresh development volumes for an unclaimed cell. Replaying an identical command is idempotent.

```powershell
$command = Get-Content -Raw contracts/fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-first.json | ConvertFrom-Json
$command.h3 = '891e1928ecfffff'
$command.region = '861e1928fffffff'
$command.commandId = 'cap-w4-console-smoke'
$command | ConvertTo-Json -Depth 15 -Compress | docker compose --env-file .env.example exec -T redpanda rpk topic produce game.commands.v1 -k $command.region
```

Open that hex in the console to view ownership and capture history. Follow the command and resulting `game.events.v1` and `hex.owners.v1` records in Redpanda Console. The checked-in capture fixture's original hex is outside Timișoara.

### Discover and call MCP tools

```powershell
function Invoke-ArenaMcp($message) {
  $message | ConvertTo-Json -Depth 12 -Compress | curl.exe -fsS http://127.0.0.1:8090/mcp -H "Authorization: Bearer dev-mcp" -H "Content-Type: application/json" -H "Accept: application/json, text/event-stream" --data-binary '@-'
}
Invoke-ArenaMcp @{ jsonrpc = '2.0'; id = 1; method = 'tools/list' }
Invoke-ArenaMcp @{ jsonrpc = '2.0'; id = 2; method = 'tools/call'; params = @{
  name = 'list_suspicion_cases'; arguments = @{
    day = [DateTime]::UtcNow.ToString('yyyy-MM-dd'); minScore = 0.5; limit = 25
  }
} }
```

The tool input and output schemas come from [the shared tool contract](contracts/mcp/tools.json). The five read tools return query data. Lists are bounded to at most 200 results, movement is limited to seven days, and proposal filters cover up to 90 days. The server includes both structured output and JSON text content for compatibility with the current steward client.

To run the existing W5 steward dry-run against arena-mcp alongside its default development services, use the Compose DNS name and configure an MCP bearer token. The W5 mock keeps port 8090 in this example.

```powershell
$env:ARENA_MCP_PORT = '8092'
$env:STEWARD_MCP_URL = 'http://arena-mcp:8090'
$env:MCP_AUTH_TOKEN = 'dev-mcp'
docker compose --env-file .env.example --profile w4 --profile w5 up -d --build --wait
@{dryRun = $true} | ConvertTo-Json -Compress | curl.exe -fsS http://127.0.0.1:8091/v1/runs -H "Content-Type: application/json" --data-binary '@-'
```

The MCP endpoint requires `mcp:read` for read tool execution and `mcp:propose` for proposal execution. The development credentials are `dev-mcp` and `dev-mcp-proposer`. A proposal call also needs `X-Agent-Run-Id`. The two MVP proposal tools verify the case IDs, require evidence IDs, and require sanctions to target exactly the players covered by the cases. Each caller and run can reserve ten distinct proposals, with one slot per deterministic key. The Redis budget expires 24 hours after the last new reservation. A retry sends the same `Idempotency-Key` to the ledger, which must enforce durable deduplication.

## Service interfaces and configuration

- **arena-query** connects to `readdb` with R2DBC. The versioned initial migration creates objects under `arena_read` in existing and new development volumes. `READDB_URL`, `READDB_USER`, and `READDB_PASSWORD` configure that connection. `KAFKA_BOOTSTRAP` and `REDIS_URL` configure the broker and cache. `CONSOLE_ORIGINS` configures browser origins for direct cross-origin calls. The packaged console uses same-origin routes.
- **arena-mcp** uses `QUERY_URL`, `LEDGER_URL`, and `REDIS_URL`. It forwards the caller's bearer token. Start it with `AUTH=oidc` and `OIDC_ISSUER` for signed Keycloak tokens. The query service uses the same issuer and reads `MODERATOR` and `ADMIN` from the token's realm roles. The roles protect console SSE, dead letters, and detector quality. Case, movement, dominance, zone, and proposal reads also support the MCP scopes. Keep `AUTH=dev` on loopback for local development.
- **arena-console** uses `VITE_MAP_STYLE` for the basemap. For local Vite development, `QUERY_PROXY` and `LEDGER_PROXY` control the upstream addresses. `VITE_LEDGER_PROPOSALS` and `VITE_LEDGER_MATCH_CONTROL` enable the corresponding controls at build time. Compose maps those flags from `LEDGER_PROPOSALS_ENABLED` and `LEDGER_MATCH_CONTROL_ENABLED`.

Enable `LEDGER_PROPOSALS_ENABLED=true` after W1 implements and authorizes `POST /v1/proposals`, `POST /v1/proposals/{id}/approve`, and `POST /v1/proposals/{id}/reject` in the deployment. The adapter submits a proposal with `type`, `caseIds`, `rationale`, `dedupeKey` and either `playerIds` plus `level` or `pattern`. It expects `proposalId`, `status`, `dedupeKey` and `duplicateOf` from the ledger. These fields are an integration expectation pending W1 agreement. The ledger holds responsibility for moderation permissions, decisions, and effects. Match controls require corresponding W1 endpoints and `LEDGER_MATCH_CONTROL_ENABLED=true`.

## Projections and replay

PostgreSQL stores deduplicated facts and version-fenced current state. Kafka offsets commit after the database transaction completes. A malformed record goes to its `<source>.cc-query.dlt` topic, and transient storage failures retry. The DLQ projection records the original topic and failure detail when the producer includes Kafka DLT headers. Ownership and progress are mirrored in Redis hashes. PostgreSQL supplies viewport queries and holds the definitive read-side snapshots.

Team rankings sum point award increments, and player rankings count unreverted capture contributions. Each scoring change increments a revision in the same PostgreSQL transaction. A rebuild locks that revision row, computes both sorted sets under temporary Redis keys, then swaps the keys and publishes their revision with one Lua script. A concurrent write resumes after the swap, increments the revision, and immediately becomes visible from PostgreSQL. Reads use Redis when its snapshot revision matches. This prevents a cache rebuild from dropping live changes.

For replay into a fresh read database, stop the query consumers and reset only the W4 consumer groups to earliest available offsets. Keep the authoritative ledger tables and groups intact. Recovery from Kafka is limited by the source topics' retention. Back up the read database to retain older projections. Normal restart uses committed offsets and reuses the existing read database.

Presence stores coarse H3 samples and summary metrics for eight days to serve seven UTC days of movement. When the source supplies no distance, the summary estimates it from successive H3 centers. A visit is an observed transition into a hex, including the first sample per player within the queried period. Jump counts use the explicit flags supplied by the source. Precision and recall use verified labels from `arena_read.detector_label` (UTC `day`, `player_id`, `cheating`), with any projected case for the player-day counting as a flag. Operations shows undefined rates when there is no denominator. `arena_read.false_positive_zone` holds operator-provided zones and associated rules.

## Verify

With Java 25, Node 24 and Docker running:

```powershell
Push-Location query
.\mvnw.cmd -B verify
Pop-Location
Push-Location mcp
.\mvnw.cmd -B verify
Pop-Location
Push-Location web
npm.cmd ci
npm.cmd run build
npm.cmd test
Pop-Location
```

The query integration suite uses PostgreSQL, Redis, and Redpanda in Testcontainers. It exercises H9 idempotency, ledger replay, current projections, poison records, SSE authentication and reconnection, and H10 rebuilds under concurrent writes. The MCP suite uses the real stateless HTTP transport with controlled upstream responses, and verifies proposal guards and retry keys. The console tests exercise API-backed screen states, H3 shapes, SSE updates, case evidence, and the ledger decision requests.

## Upstream dependencies

This checkout contains the ledger capture producer, zone engine, bot swarm with its label import (`make load-labels`), mobile client, steward agent and its mock MCP server. The gateway, fair-play detector, point awards, ledger moderation and match control, and Keycloak realm provisioning are still upstream work. W4's draft consumer fields for those producers are recorded in AsyncAPI. The four additional proposal tools depend on the ledger and future producer contracts. The current W5 steward runs its dry-run flow against its mock by default. The design PDF was unavailable in the workspace during implementation.
