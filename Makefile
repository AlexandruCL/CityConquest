SHELL := sh
.PHONY: up down env

# Docker secrets read .env, and a key that is not set at all stops its container. So copy .env.example when there is
# no .env, finish a last line without newline, then append every key of .env.example that .env lacks (a key that is
# present but empty stays as it is). Existing lines are never changed. Prints key names only.
env:
	@[ -f .env ] || cp .env.example .env
	@[ -z "$$(tail -c1 .env)" ] || echo >> .env
	@tr -d '\r' < .env.example | grep '^[A-Za-z_][A-Za-z0-9_]*=' | while IFS= read -r l || [ -n "$$l" ]; do \
		k=$${l%%=*}; grep -Eq "^[[:space:]]*(export[[:space:]]+)?$$k[[:space:]]*=" .env || { printf '%s\n' "$$l" >> .env; echo "make: added $$k to .env"; }; \
	done

up: env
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
up-bots: env
	docker compose --profile w3 up -d --build --wait
	docker compose --profile bots run -d --build --name cc-bot-swarm bot-swarm --bots $(N) --sink $(BOTS_SINK) --scenario $(BOTS_SCENARIO) --team all --duration-s 0 $(BOTS_ARGS)

down-bots:
	-docker rm -f cc-bot-swarm cc-bot-city cc-bot-race

# The demo's bot race (design 4.6, 1:30 to 2:00; counts set for a 32 GB demo machine in fabi/load-report.md): with the
# stack up (w2, w3), make up-city starts 1,600 walkers through presence-gateway, make up-race sends 400 bots of all
# three teams to Piata Victoriei. Two containers, each inside bot-swarm's 700 MB. make down-bots stops both.
.PHONY: up-city up-race
up-city: env
	docker compose --profile bots run -d --name cc-bot-city bot-swarm --prefix city --bots 1600 --scenario walk --team all --sink ws --ws-url ws://presence-gateway:8082/play --ramp-s 60 --duration-s 0 $(BOTS_ARGS)

up-race: env
	docker compose --profile bots run -d --name cc-bot-race bot-swarm --prefix race --bots 400 --scenario hex --team all --sink ws --ws-url ws://presence-gateway:8082/play --ramp-s 10 --duration-s 0 $(BOTS_ARGS)

load-labels:
	sh bots/load-labels.sh $(LABELS)

# design 3.13: make up-obs. Prometheus (http://localhost:9090) and Grafana (http://localhost:3000, dashboard
# "CityConquest capture": positions/s, lag per group, captures accepted / rejected / reverted, double_capture_total,
# tick p99 of the hot hex, gateway sockets and queues, container memory and CPU). Start it next to make up / up-bots.
.PHONY: up-obs down-obs
up-obs: env
	docker compose --profile obs up -d --wait json-exporter cadvisor prometheus grafana

down-obs:
	docker compose --profile obs rm -sf redpanda-obs-init json-exporter cadvisor prometheus grafana

# Known false-positive zones for get_known_false_positive_zones (W5, agreed with W1 and W4).
load-zones:
	sh scripts/load-zones.sh

# Demo fallback (Week 4): the agent on recorded replies (no network, no keys) against arena-mcp, then a dry run of
# DAY, e.g. make demo-agent DAY=2026-12-05. A saved live run is in alex/demo/agent-run/ for the console's Agent panel.
.PHONY: demo-agent
demo-agent: env
	@[ -n "$(DAY)" ] || { echo "usage: make demo-agent DAY=YYYY-MM-DD" >&2; exit 1; }
	LLM_MODE=recorded STEWARD_MCP_URL=http://arena-mcp:8090 MCP_AUTH_TOKEN=dev-mcp-proposer \
		docker compose --profile w5 up -d --force-recreate --no-deps --wait agent
	@curl -sS -X POST http://localhost:8091/v1/runs -H 'Content-Type: application/json' \
		-d '{"dryRun":true,"day":"$(DAY)"}' | grep -o '"runId":"[^"]*"\|"status":"[^"]*"\|"summary":"[^"]*"'
