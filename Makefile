SHELL := sh
.PHONY: up down

up:
	[ -f .env ] || cp .env.example .env
	docker compose up -d --build --wait

down:
	docker compose down

.PHONY: replay-fixtures
replay-fixtures:
	sh scripts/replay-fixtures.sh $(TOPIC)

# design 3.13: make up-bots N=500. Bots join their team through the ledger, then send positions until
# `make down-bots`. Straight to Kafka by default; BOTS_SINK=ws uses /play. BOTS_SCENARIO=night is the seeded night
# (design 3.10, N of at least 85). The ground-truth labels go to bots/labels/labels.csv; make load-labels puts them
# into readdb for detector_quality (arena-query must have started once). BOTS_ARGS adds bot-swarm options, e.g.
# BOTS_ARGS="--chaos v2" (10% duplicates, 60 s replays, a poison message a minute).
N ?= 500
BOTS_SINK ?= kafka
BOTS_SCENARIO ?= walk
LABELS ?= bots/labels/labels.csv
BOTS_ARGS ?=
.PHONY: up-bots down-bots load-labels load-zones
up-bots:
	[ -f .env ] || cp .env.example .env
	docker compose --profile w3 up -d --build --wait
	docker compose --profile bots run -d --build --name cc-bot-swarm bot-swarm --bots $(N) --sink $(BOTS_SINK) --scenario $(BOTS_SCENARIO) --team all --duration-s 0 $(BOTS_ARGS)

down-bots:
	docker rm -f cc-bot-swarm

load-labels:
	sh bots/load-labels.sh $(LABELS)

# Known false-positive zones for get_known_false_positive_zones (W5, agreed with W1 and W4).
load-zones:
	sh scripts/load-zones.sh

# Demo fallback (Week 4): the agent on recorded replies (no network, no keys) against arena-mcp, then a dry run of
# DAY, e.g. make demo-agent DAY=2026-12-05. A saved live run is in alex/demo/agent-run/ for the console's Agent panel.
.PHONY: demo-agent
demo-agent:
	@[ -n "$(DAY)" ] || { echo "usage: make demo-agent DAY=YYYY-MM-DD" >&2; exit 1; }
	LLM_MODE=recorded STEWARD_MCP_URL=http://arena-mcp:8090 MCP_AUTH_TOKEN=dev-mcp-proposer \
		docker compose --profile w5 up -d --force-recreate --no-deps --wait agent
	@curl -sS -X POST http://localhost:8091/v1/runs -H 'Content-Type: application/json' \
		-d '{"dryRun":true,"day":"$(DAY)"}' | grep -o '"runId":"[^"]*"\|"status":"[^"]*"\|"summary":"[^"]*"'
