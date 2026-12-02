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
# into readdb for detector_quality (arena-query must have started once).
N ?= 500
BOTS_SINK ?= kafka
BOTS_SCENARIO ?= walk
LABELS ?= bots/labels/labels.csv
.PHONY: up-bots down-bots load-labels load-zones
up-bots:
	[ -f .env ] || cp .env.example .env
	docker compose --profile w3 up -d --build --wait
	docker compose --profile bots run -d --build --name cc-bot-swarm bot-swarm --bots $(N) --sink $(BOTS_SINK) --scenario $(BOTS_SCENARIO) --team all --duration-s 0

down-bots:
	docker rm -f cc-bot-swarm

load-labels:
	sh bots/load-labels.sh $(LABELS)

# Known false-positive zones for get_known_false_positive_zones (W5, agreed with W1 and W4).
load-zones:
	sh scripts/load-zones.sh
