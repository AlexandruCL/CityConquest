# Contracts

Status: DRAFT, not frozen.

## Layout

- `schemas/<Message>.schema.json`: JSON Schema draft 2020-12, one per message.
- `fixtures/<topic>/<key>__<name>.json`: one message per file; the text before `__` is the Kafka key. Example: `fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-first.json`. The folder is written by a later task (WK1-2.b).
- `topics.md`: topic table and region key definition.
- `keycloak-roles.md`: realm and roles, dev auth.
- `play-draft.md`: the `/play` frames and `GET /v1/hexes`, W5 draft.
- `schemas/Play*.schema.json`: the four `/play` frames.
- `mcp/tools.json`: the MCP tool schemas, W5 draft.
- `schemas/HexProgress.schema.json`: the `hex.progress.v1` record, W3 draft (co-owned with W2).
- `schemas/PlayerPosition.schema.json`: the `presence.pings.v1` record, W3 draft for W2, who owns it.
- `openapi/engine.yaml`: zone-engine `/health`, `/v1/stats` and `/v1/hexes/{h3}/live` (design 3.8), W3 draft.
- `openapi/query.yaml`: the implemented arena-query HTTP and SSE API.
- `asyncapi/arena-query.yaml`: arena-query Kafka inputs and draft expectations for upcoming producers.
- `asyncapi/play.yaml`: the `/play` WebSocket as presence-gateway serves it, W2 draft (finished in Week 3).
- `schemas/PlayWelcome.schema.json` and `schemas/PlayerPosition.schema.json` carry W2's additions: the resume point and `sessionId` in `welcome`; `rawH3` and `distanceM` in the ping.

## Freeze rule

The team freezes v1 at the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve.

## Open for the workshop

- `ResyncHex`
- `proposal.events.v1`
- the proposal payloads
- the `/play` frames and the `GET /v1/hexes` response (W5 drafts, owned by W2 and W4)
- the MCP tool schemas (W5 draft, with W4)
- `PlayerPosition` (W3 draft, owned by W2): the design's sample fields; `team` and `sanctionVersion` are interim, until the ledger emits `PlayerJoined` and `PlayerSanctioned`. W2 keeps the draft and adds `rawH3` and `distanceM`
- `PlayerJoined` and `PlayerSanctioned` (W1): zone-engine reads the player from `playerId` (else `aggregateId`), the team from `teamId`, and `sanctionVersion`
- `HexProgress` (W3 draft, with W2 and W4)
- `zone` on a suspicion case (W5 draft; W2 emits, W4 projects and serves)
