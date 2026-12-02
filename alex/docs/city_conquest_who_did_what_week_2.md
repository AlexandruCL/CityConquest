# CityConquest: who did what, Week 2

| Person | Lane | Done so far |
|---|---|---|
| Ionut (W1) | Ledger + infra | Game ledger (captures with version checks, dedup, outbox), team points every minute, proposals with moderator approval and sanctions, Keycloak roles, make up / compose / CI |
| Abud (W2) | Gateway + fair-play | WebSocket gateway that forwards the engine's live progress, captures and sanction alerts to the sockets around each hex, keeping only the latest frame per hex for a slow phone; Keycloak login on `/play`; fair-play detector (Kafka Streams, 30-minute window per player, five rules: teleport, speed, mock GPS flag, bad accuracy, steps against distance) raising cases with a score and a known false-positive zone. On the seeded night it caught all 7 teleporters and flagged no honest walker |
| Fabi (W3) | Engine + bots | Pekko zone engine (one actor per hex, capture rules, restart re-sync, passivation), swarm of up to 500 bots with 5% labelled cheaters, chaos mode, seeded night |
| Capa (W4) | Read side + console | arena-query (leaderboards, history, cases, dead-letter view, detector quality), web console with the live map, arena-mcp with 5 read tools and OAuth scopes |
| Alex (W5) | Mobile + agent | Expo app (join, map, team and profile screens, safety screen, reconnect, steps) and a rule-only AI steward that proposes sanctions through MCP |

**Still open after Week 2:** a test on a real phone, and the outdoor GPS test.

> The plan's owner table leaves W4 blank; I took "Capa" from the notes in section 8 of `IMPLEMENTATION_PLAN.md`. Check that before you present.
