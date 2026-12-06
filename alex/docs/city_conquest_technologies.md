# CityConquest: the technologies and what each one does here

Each entry says what the tool is in general, then what it does in this project and who uses it. Versions are the ones in `docker-compose.yml`, the `pom.xml` files and the `package.json` files. The last section lists tools the plan names for Weeks 3 and 4 that are not in the code yet.

## Running everything locally

| Technology | What it is | What it does here |
|---|---|---|
| Docker | Packs a program and everything it needs into an image, then runs that image as an isolated container | Every service has a `Dockerfile`. The Java ones build with `eclipse-temurin:25-jdk` and run on the smaller `eclipse-temurin:25-jre`. The web console builds with `node:24` and is served by nginx |
| Docker Compose | Starts several containers from one YAML file, with their network, ports, volumes and start order | `docker-compose.yml` describes the whole game: Redpanda, two PostgreSQL databases, Redis, Keycloak and our nine services. `docker-compose.lan.yml` adds the settings for running on the local network with real phones |
| Make | Runs named shortcuts from a `Makefile` | `make up` starts the stack. `make up-bots`, `make down-bots`, `make load-labels` and `make replay-fixtures` drive the bots and the test data |
| nginx | A small, fast web server | Serves the built web console (`arena-console`) as static files |
| GitHub Actions | Runs scripted checks on every push and pull request | `.github/workflows/build.yml` builds and tests the Java services, type-checks the web and mobile code, and checks that `docker compose config` is valid |

## Messaging and storage

| Technology | What it is | What it does here |
|---|---|---|
| Apache Kafka (the protocol) | A log of messages split into topics. Producers append, consumers read at their own pace, and messages stay after they are read | The backbone between services. Positions go to `presence.pings.v1`, capture commands to `game.commands.v1`, results to `game.events.v1`, current owners to `hex.owners.v1`, capture progress to `hex.progress.v1`, cheat suspicions to `fairplay.signals.v1`, proposals to `proposal.events.v1`. A message that cannot be processed goes to a dead-letter topic ending in `.dlt` |
| Redpanda | A Kafka-compatible broker written in C++. It speaks the Kafka protocol, runs as one container and needs no ZooKeeper | Our Kafka broker (`redpandadata/redpanda:v26.2.7`). `redpanda-init` creates the topics at start. Every service talks to it with normal Kafka clients |
| Redpanda Console | A web UI for a Kafka cluster | Shows topics, messages and consumer groups. Used to check that an event was published and for the topic walkthrough in the demo |
| Compacted topic | A Kafka topic setting that keeps only the latest message per key | `hex.owners.v1` keeps only the latest owner of each hex, so the engine can rebuild its state at start by reading the topic from the beginning |
| PostgreSQL 17 | A relational SQL database | Two instances. `gamedb` is the source of truth (players, hexes, captures, sanctions, proposals, the outbox) and only `game-ledger` writes to it. `readdb` holds the read side's tables (cases, history, detector labels, false-positive zones). The agent keeps its runs, steps and run lease in a third database, `agentdb`, on the `readdb` server |
| Flyway | Applies numbered SQL migration files to a database, in order, once each | Creates and changes the tables of the ledger and the agent at start-up |
| Redis 7 | An in-memory key-value store with hashes, sorted sets and pub/sub | The read side's fast store: hex owners and progress in hashes, team and player leaderboards in sorted sets. `arena-mcp` reads it too |
| Outbox pattern | Write the business change and the event to send in one database transaction, then a relay publishes the event | The ledger stores each event in an outbox table with the capture. A relay then publishes it to Kafka, so an event is never lost or sent for a change that rolled back |

## Backend frameworks (Java 25)

| Technology | What it is | What it does here |
|---|---|---|
| Java 25 | The language and runtime of every backend service | Virtual threads let the bot swarm run hundreds of bots without hundreds of OS threads |
| Maven (with `mvnw`) | Java build tool: dependencies, compile, test, package | Each service has its own `pom.xml` and Maven wrapper, so nobody needs Maven installed |
| Spring Boot 4 | A framework that wires a Java web service together from starters | Used by `game-ledger`, `arena-query`, `arena-mcp`, the agent and the mock MCP server. Actuator gives each one a `/actuator/health` endpoint for the healthchecks |
| Spring Web MVC | Spring's classic, thread-per-request HTTP layer | REST endpoints of the ledger (`/v1/players`, `/v1/proposals`), the agent (`/v1/runs`) and the MCP servers |
| Spring WebFlux and Reactor | Spring's non-blocking HTTP layer, built on reactive streams | `arena-query` uses it to serve many readers at once and to stream live updates to the console over SSE (`/v1/stream/console`) |
| R2DBC | A non-blocking database driver API, the reactive counterpart of JDBC | `arena-query` reads and writes `readdb` without blocking threads |
| Spring for Apache Kafka | Spring's Kafka listeners and templates | The ledger listens to `game.commands.v1` and publishes events; `arena-query` consumes the topics it projects |
| Spring Security (OAuth2 resource server) | Checks the JWT access token on each request | Ledger, query and MCP accept only valid Keycloak tokens and check roles and scopes. `AUTH=dev` turns this off for local work |
| Eclipse Vert.x 5 | A small, event-driven toolkit for network servers | The `presence-gateway`: the `/play` WebSocket that phones and bots connect to. It maps each position to a hex, applies hysteresis and the rate limit, and publishes to `presence.pings.v1`. It also forwards the engine's progress, captures and sanction alerts to the sockets around each hex |
| Apache Pekko (Typed actors) | An actor framework: many small objects, each with a mailbox, processing one message at a time | The `zone-engine`. One `HexActor` per hex keeps who is inside, ticks every second, runs the tug-of-war rules and sends a capture command when a team wins. Actors sleep (passivate) after 5 idle minutes |
| Pekko Streams and Pekko Connectors Kafka | Back-pressured streams, and a Kafka source and sink for them | How the engine reads positions from Kafka and writes progress and commands back |
| Kafka Streams | A library for stateful stream processing on top of Kafka: windows, joins, local state stores | The `fairplay-detector` (port 8084). It keeps a 30-minute window per player in a RocksDB state store backed by a Kafka changelog, with one standby replica. Five rules (teleport, speed, mock flag, accuracy, steps against distance) raise `SuspicionRaised` with a score and a known false-positive zone. `GET /v1/rules` shows the thresholds |
| Jackson | Converts between Java objects and JSON | Reads and writes every JSON message and HTTP body |
| RocksDB | An embedded key-value store on local disk | Kafka Streams keeps the detector's per-player windows in it |
| Uber H3 (`com.uber:h3`) | Splits the earth into hexagons at fixed resolutions | Each playable zone is an H3 cell at resolution 9. The gateway, engine, query service and bots all turn coordinates into cell IDs with it |
| SLF4J and Logback | Logging API and its implementation | Logs of every Java service. The agent writes one JSON object per line with logback's `JsonEncoder`, with the run's `runId` and `traceId` on each line; the ledger writes ECS JSON with `traceparent` (W1, PR #31) |
| W3C Trace Context (`traceparent`) | A standard header that carries one trace ID across services | The agent makes one trace ID per run and sends `traceparent` on every MCP request, so one run can be followed from the agent's log through `arena-mcp` to the ledger |

## Security

| Technology | What it is | What it does here |
|---|---|---|
| Keycloak 26 | An identity server that issues OAuth2 and OpenID Connect tokens | The realm has three roles: PLAYER, MODERATOR and ADMIN (`contracts/keycloak-roles.md`). Services check the tokens it signs |
| OAuth2 and JWT | A standard for handing out access tokens, and the signed token format | A token carries the user and their roles. `arena-mcp` also checks scopes, so the agent can only call the tools it is allowed to. With `AUTH=oidc` the gateway checks the token when a socket opens, using nimbus-jose-jwt, and the player in `hello` must match it |

## The AI steward

| Technology | What it is | What it does here |
|---|---|---|
| Spring AI | Spring's layer over LLM providers: chat models, structured output, tool calling, MCP | The agent (`fairplay-steward`) builds one OpenAI-compatible chat model per provider and asks for a JSON reply that must match the `Diagnosis` record (verdict, action, evidence IDs, rationale) for each cluster of cases. Java then checks the reply before anything is proposed |
| OpenAI-compatible API | The HTTP shape of OpenAI's chat API, which many providers copy | One client covers every provider in the chain: Gemini, Groq, GitHub Models and Ollama. A provider without a key is skipped |
| Gemini (`gemini-3.5-flash-lite`) | Google's LLM, free tier through AI Studio | First provider in the agent's chain. Free tier: over the limit it answers 429, it never bills |
| Groq (`openai/gpt-oss-120b`) | A fast LLM host, free tier | Second provider. Free limit of 8,000 tokens per minute, which is why the agent sends at most 3 evidence IDs per case |
| Provider chain and `LLM_MODE` | The agent's fallback order and its mode switch | `recorded` (default) replays a saved reply per pattern, `live` calls the chain, `rule-only` uses Java verdicts. On a 429, a 5xx, a timeout or an invalid reply the next provider answers; when all fail, the rule-only verdict does (hazard H15) |
| MCP (Model Context Protocol) | A standard way for an AI agent to discover and call tools on a server | `arena-mcp` exposes five read tools and the propose tools: sanction, dismissal and capture hold, plus detector rule, hex mask and hex weight once the ledger accepts those types (`LEDGER_PROPOSAL_TYPES`). The agent is its client and reads `tools/list` before it proposes. Tool schemas live in `contracts/mcp/tools.json` |
| Mock MCP server | A fake MCP server with canned answers | `agent-mock-mcp` lets the agent be built and tested without `arena-mcp` |

## Web console (`web/`)

| Technology | What it is | What it does here |
|---|---|---|
| React 19 | A UI library built from components | The moderator console: live map, leaderboards, cases, dead letters, operations, moderation |
| TypeScript | JavaScript with types, checked before it runs | All web and mobile code |
| Vite | A fast dev server and bundler | Runs the console in development and builds it for nginx |
| MapLibre GL | An open-source map renderer for the browser | Draws the city and the H3 hexes coloured by owner team |
| h3-js | The JavaScript version of H3 | Turns cell IDs into hexagon outlines on the map |
| Server-Sent Events (SSE) | A one-way stream of events from server to browser over plain HTTP | The console's live updates from `arena-query` |
| Vitest and Testing Library | A test runner, and helpers to test components the way a user sees them | The console's unit and component tests |

## Mobile app (`mobile/`)

| Technology | What it is | What it does here |
|---|---|---|
| React Native | Builds native Android and iOS apps with React | The player app |
| Expo | Tooling and native modules on top of React Native; Expo Go runs the app without a native build | Runs the app on the emulator and on phones; builds the demo APK in Week 4 |
| expo-location | GPS access | Reads the player's position and sends it every 2 s over the WebSocket |
| expo-sensors (Pedometer) | Access to the phone's step counter | Sends steps with positions, a signal the detector checks against distance |
| expo-network | Network state events | Drops and reconnects the socket as soon as the phone loses the network |
| react-native-maps | Native Google or Apple maps for React Native | Shows the map, the player and the hex polygons |
| React Navigation | Screen and tab navigation | The join screen and the Play, Team and Profile tabs |
| AsyncStorage | Small key-value storage on the phone | Keeps the player ID and the last `deviceSeq`, so it keeps rising across restarts |
| WebSocket | A two-way, long-lived connection between client and server | Phones and bots send positions to the gateway and receive hex updates on `/play` |
| Jest (`jest-expo`) | A JavaScript test runner | The app's unit and component tests |

## Contracts

| Technology | What it is | What it does here |
|---|---|---|
| OpenAPI | A YAML description of an HTTP API | `contracts/openapi/` describes the HTTP endpoints of each service. W4 reviews them |
| AsyncAPI | The same idea for message-based APIs | `contracts/asyncapi/play.yaml` describes the `/play` WebSocket; `arena-query.yaml` describes the topics the read side consumes |
| JSON Schema and fixtures | Machine-checkable message shapes, and sample messages | `contracts/schemas/` and `contracts/fixtures/` (one folder per topic). `make replay-fixtures` publishes the fixtures so a service can be tested before its producer exists |

## Added in Week 4

| Technology | What it is | What it does here |
|---|---|---|
| Spring for Apache Kafka | Spring's Kafka client: listeners and templates | The agent's live capture-hold trigger reads `fairplay.signals.v1` (group `cc-agent-trigger`) |
| Cloudflare quick tunnels (`cloudflared`) | Gives a local port a public `https://…trycloudflare.com` address, without an account | Lets the phones on mobile data reach the ledger, gateway and query service on the demo laptop (`alex/demo/phone-setup.md`) |

## Testing

| Technology | What it is | What it does here |
|---|---|---|
| JUnit 6 and AssertJ | The Java test framework, and readable assertions | Unit tests in every Java service |
| Testcontainers | Starts real Docker containers from a test | Integration tests run against real PostgreSQL and Redpanda, not mocks |
| Pekko ActorTestKit | Test helpers for actors | Engine tests for the tick, the tie-break and capture rules |
| Kafka Streams `TopologyTestDriver` | Runs a Streams topology in memory, without a broker | Detector tests that feed positions and check the signals |
| Maven Surefire and Failsafe | Run unit tests and integration tests (`*IT`) as separate steps | `mvn verify` runs both |
| Bot swarm (our own) | A Java program that plays as many simulated players | Load and chaos testing; 5% labelled cheaters give ground truth for the detector's precision and recall |

## Planned for Weeks 3 and 4, not in the code yet

| Technology | What it is | What it will do here |
|---|---|---|
| jqwik | Property-based testing for Java: generates many random inputs and checks a rule holds for all | Property tests on the tug-of-war rules (Fabi, Week 3) |
| Gatling | A load-testing tool for HTTP | Load on the HTTP services (Fabi, Week 3) |
| Prometheus and Grafana | Prometheus scrapes and stores metrics; Grafana draws dashboards | Capture numbers, tick p99 and consumer lag for the load report (Fabi, Week 4). A minimal dashboard is first on the cut line |
| ONNX and ONNX Runtime | A portable format for trained ML models, and an engine to run them in Java | A gradient-boosted classifier trained in Python on the bot labels, run inside the detector stream (Abud, Week 4, cut line item) |
| Docker secrets | Passes passwords to containers as files instead of environment variables | Compose hardening (Ionut, Week 4) |
