# CityConquest Week 2 explanation

## 1. The full flow (about 2 minutes)

Use one bot as the example, from its phone position to the points on the leaderboard:

1. **Phone or bot sends a position.** The app (or a bot) sends a GPS position. It goes through the gateway, or straight onto Kafka topic `presence.pings.v1`.
2. **The zone engine decides captures.** The city is cut into H3 hexes, and each hex is a small actor. Once a second, each hex counts which team has the most players inside it. That team's progress rises, rivals' progress falls, and at 100% the engine sends a `CaptureCompleted` command to `game.commands.v1`.
3. **The ledger is the single source of truth.** It checks the command and writes the new owner to Postgres. In the same transaction it writes the resulting event to an outbox table. A relay then publishes it to `game.events.v1` and `hex.owners.v1`.
4. **The read side builds views.** arena-query consumes those events and builds the leaderboards in Redis plus capture history, hex dominance and cases. The web console reads from it and gets live updates through a server-sent event stream.
5. **Points.** Every minute, the ledger awards points to each team for the hexes it holds and emits `TeamPointsAwarded`, so the leaderboard moves.
6. **Fair play and moderation.**
   - Bots include 5% labelled cheaters (teleport, speed spoofing, fake GPS flag), and the labels file is the ground truth.
   - Abud's detector reads every position, keeps each player's last 30 minutes and raises a suspicion case on `fairplay.signals.v1` when a rule hits (teleport, speed, mock GPS flag, bad accuracy, steps against distance), with a score and, if the player is on a tram line or in the old town, a known false-positive zone.
   - The gateway sends the engine's progress back to every phone near the hex, so the capture ring fills from real game state.
   - The AI steward agent reads those cases and proposes sanctions. A human moderator approves them, and the ledger applies them.

**The one sentence to say:** "Services never call each other to change state. They exchange events over Kafka, the ledger is the only writer of ownership and points, and everything else is a view built from its events."

## 2. Why MCP, and how you used it

**What it is:** MCP (Model Context Protocol) is a standard way to expose tools to an AI agent. Each tool has a name, a description and a JSON schema for its inputs.

**Your design:** arena-mcp is the only door the agent has into the system. The agent never touches a database or Kafka directly.

- **5 read tools:** `list_suspicion_cases`, `get_player_movement_summary`, `get_hex_dominance`, `get_known_false_positive_zones`, `list_proposals`. Each one calls arena-query.
- **Propose tools:** `propose_sanction`, `propose_capture_hold` and others. Each one turns into a `POST /v1/proposals` on the ledger.
- **OAuth scopes:** a token with only `mcp:read` can look at data, and proposing needs `mcp:propose`.

**The point to stress:** the agent can only propose, never act. A sanction exists only after a moderator approves it, and the ledger enforces that with a check that only moves a proposal from `PENDING` to `APPROVED` if it's still `PENDING`. So even a wrong or misbehaving AI can't punish a player on its own: there's a human in the loop and least privilege by design.

**The agent itself (v0):** it runs a rule-only loop:

1. Gather: call the MCP read tools.
2. Group the cases in Java.
3. Validate them, dropping known false-positive zones and duplicates.
4. Act: call the propose tools.

Two safeguards:

- Every proposal carries a `dedupe_key`, so running the agent twice doesn't create duplicates.
- A run lease in the database means only one run can happen at a time.

Every run and every step is recorded in agentdb, which gives an audit trail. For the demo it runs against a mock MCP server. The LLM version and the real path into the ledger come in Week 3.

**Why MCP rather than a plain REST client:** the same tools work for any MCP-capable agent or LLM, the tool descriptions double as the LLM's instructions, and access control sits in one place.

## 3. Concurrency: where it shows up and how it's handled

Organise this by layer. Each item is one real problem and the mechanism that solves it.

### Zone engine (Pekko actors)

- **Many players in one hex at the same moment.** Each hex is one actor that processes its messages one at a time, so there are no locks and no race conditions inside a hex. Thousands of hexes run in parallel.
- **A flood of positions.** Each hex has a bounded mailbox that keeps only the newest position per player. A slow hex can't fill up memory, and old positions are useless anyway.
- **Two teams finishing at once.** Only one team can move per tick, with a deterministic tie-break: most players, then higher progress, then whoever arrived first. Two captures in the same tick are impossible, and the same input always gives the same result.
- **Memory with thousands of hexes.** A hex with no activity for 5 minutes is stopped (passivated) and recreated when a player comes back. The manager buffers messages during that switch so none are lost.
- **Restart safety.** On start-up the engine re-reads `hex.owners.v1` before it accepts positions, so it never re-captures a hex it already took. Show `RestartIT` here.

### Ledger (Postgres)

- **The engine sends the same command twice (retry after a timeout).** The `processed_command` table with `ON CONFLICT DO NOTHING` makes each command take effect once (idempotency).
- **A stale capture after a restart or a race.** The ledger uses fencing with an optimistic check: `UPDATE hex ... WHERE owner_version = :seen`. If the version moved on, the capture is rejected with `CaptureRejected`, and the engine re-syncs that hex. This is the single most important concurrency mechanism to explain.
- **Two moderators approve the same proposal.** The `PENDING`-to-`APPROVED` check means exactly one wins and the other gets a 409.
- **Two capture holds for one player at the same time.** `SELECT ... FOR UPDATE` on the player row makes them run one after the other.
- **Several ledger instances running the points job or the outbox relay.** A Postgres advisory lock elects a single leader, so points are never awarded twice.
- **Database and Kafka getting out of step.** The transactional outbox writes the event in the same transaction as the change, so a crash can't produce a change without its event, or the reverse.

### Gateway (Vert.x)

- **A slow phone on a busy hex.** Each socket has a write queue that keeps only the newest frame per hex. A stalled phone holds at most one frame per hex it follows, so memory stays flat, and when it reads again it gets the current state, not a backlog. Abud's `FanOutIT` stalls 20 sockets over 40,000 records and the heap grows under 64 MB.

### Fair-play detector (Kafka Streams)

- **Every position of a player in order, with state that survives a crash.** Pings are keyed by player, so one player's positions always reach the same task, in order. The 30-minute window lives in a local state store backed by a Kafka changelog, and a standby replica keeps a warm copy, so a second instance takes over a player with the window already there.
- **A replayed message.** A repeated `SuspicionRaised` keeps the same `aggregateVersion`, so the read side keeps one.

### Kafka

- Messages are keyed by hex or region, so every message for one hex goes to the same partition and stays in order. Different hexes are processed in parallel.

### Bots

- 500 to 2,000 bots run on Java 25 virtual threads, one cheap thread per bot. That's how one laptop simulates a whole city.

### Agent

- The run lease (one active run, expiring after 10 minutes) and `dedupe_key` cover agent runs that overlap or get retried.

**The one sentence to say:** "Inside a hex we avoid concurrency with actors. Between services we accept it and make every step idempotent and version-checked, so retries, duplicates and restarts can't corrupt the game state."

## Be ready for these questions

- **"What if the engine crashes in the middle of a capture?"** It sends the same `commandId` again after the restart. The ledger's dedup drops the duplicate, and the version check rejects anything stale.
- **"Why not just lock rows?"** One lock per position across thousands of players a second wouldn't scale. Actors serialise the work inside each hex for free.
- **"Can the AI ban someone?"** No. It holds no write access and can only propose; a moderator decides.

> I took the mechanisms from the code. The tie-break order and "only one team moves per tick" are from the comments in `HexState.java`, which I didn't step through line by line. Cases on the live map now come from Abud's real detector (profile w2), not from fixtures.
