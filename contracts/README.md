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
- `openapi/query.yaml`: the implemented arena-query HTTP and SSE API.
- `asyncapi/arena-query.yaml`: arena-query Kafka inputs and draft expectations for upcoming producers.

## Freeze rule

The team freezes v1 at the workshop. After the freeze, a change goes through a PR labelled `contract-change` that all affected owners approve.

## Open for the workshop

- `ResyncHex`
- `proposal.events.v1`
- the proposal payloads
- the `/play` frames and the `GET /v1/hexes` response (W5 drafts, owned by W2 and W4)
- the MCP tool schemas (W5 draft, with W4)
