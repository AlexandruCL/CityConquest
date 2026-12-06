# Five-minute demo script

The design's demo (§4.6), as the team runs it on the demo machine. Each step says who does it, which screen the audience sees, and the fallback if it fails. Owners follow the lanes (W1 Ionut, W2 Abud, W3 Fabi, W4 and W5 Alex); the team confirms who speaks at the first rehearsal. The Kafka records to open at each step are in `alex/w4/redpanda-walkthrough.md`.

## Screens

Three windows on the projector, switched with Alt+Tab:

1. **Console**, http://localhost:5173, signed in with `dev-moderator` (match control needs `dev-admin`).
2. **Redpanda Console**, http://localhost:8080, one tab per topic as the walkthrough lists.
3. **Phone mirror**: the Android phone's screen on the projector, so the room sees the capture ring (the mirroring tool is chosen at the first rehearsal; none is installed yet).

## Before the room fills (about 20 minutes)

1. `make up`, then `docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --wait`.
2. `make load-zones`.
3. Agent on recorded replies against the real MCP server, trigger on: `AGENT_TRIGGER_ENABLED=true LLM_MODE=recorded STEWARD_MCP_URL=http://arena-mcp:8090 MCP_AUTH_TOKEN=dev-mcp-proposer docker compose --profile w5 up -d --force-recreate --no-deps --wait agent`. For a live model, `LLM_MODE=live` with the keys in `.env`.
4. Seed the night: `make up-bots N=100 BOTS_SCENARIO=night` for at least 12 minutes, then `make down-bots` and `make load-labels`. The night's cases are on today's UTC day.
5. Both phones joined, on different teams, standing outside the demo hex (`alex/demo/phone-setup.md`).
6. Console: Moderation, Proposals tab open; Agent view with today's UTC day.

## The five minutes

| Time | Who | What happens | Screen | If it fails |
|---|---|---|---|---|
| 0:00 to 0:30 | Alex | Problem and architecture: one writer (the ledger), five concurrency models | Architecture slide | None needed |
| 0:30 to 1:30 | Two team members with phones; Ionut narrates | They walk into the hex together. The capture ring fills on the phone; the hex flips colour on the console's Live map; Redpanda shows the position, the progress, `CaptureCompleted`, `HexCaptured`, the new `HexOwner` | Phone mirror, then Console Live map, then Redpanda | No GPS indoors: a bot in that hex (`--scenario hex`) shows the same flow |
| 1:30 to 2:00 | Fabi | Restart the engine during a capture: `docker compose restart zone-engine`. The ledger rejects the stale capture, the engine re-syncs, the next capture is clean | Redpanda `game.events.v1`: `CaptureRejected` `STALE`, then `HexCaptured` | Point at the recorded rejection from the rehearsal |
| 2:00 to 3:15 | Abud | The bot race (bot count set at rehearsal, Q13): bots converge on Piața Victoriei (`--scenario hex`); kill the gateway with `docker compose kill presence-gateway`, then `docker compose --profile w2 up -d presence-gateway`; the reconnect wave recovers. Alex approves a sanction on a contributor in the console; the capture is rejected or reverted, the phones near it show "Capture reversed" | Console Live map and Operations; Redpanda `game.events.v1`; phone mirror | Keep the gateway kill, skip the sanction timing and show the revert from the seeded night |
| 3:15 to 4:00 | Alex | MCP: list the tools (11, six propose), `list_suspicion_cases` for today, `propose_case_dismissal`. The proposal appears PENDING in the moderation queue | Terminal (MCP calls), then Console Moderation, Proposals | The proposal from the rehearsal is already in the queue |
| 4:00 to 4:45 | Alex | The steward on the seeded night: a dry run from the console's Agent view shows its clusters and proposals (sanction of the seven teleporters, two dismissals, rule, mask, weight). Then the real run, and the moderator approves the suspension; the cheater bots stop capturing | Console Agent view, then Moderation | `make demo-agent DAY=<day>` (recorded, no network); if the agent is down, Agent view, "Load saved run" |
| 4:45 to 5:00 | Alex | Compliance slide: every requirement mapped (`alex/w4/final-report.md`) | Compliance slide | None needed |

## Lines that must stay true

- Say "the agent only proposes; a moderator approves and the ledger applies". The live capture hold is the one automatic action, and the ledger caps it at 10 minutes once an hour per player.
- Numbers on screen come from the run in the room. Do not quote a number that the stack did not show.
- If a step falls back, say so in one sentence and move on.

## After each rehearsal

Write the fix list in `alex/GLOSSARY.md` (Blocked, with the owner) and the time each step took.
