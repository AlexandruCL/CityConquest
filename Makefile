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
# `make down-bots`. Straight to Kafka until the gateway lands; BOTS_SINK=ws uses /play.
N ?= 500
BOTS_SINK ?= kafka
BOTS_SCENARIO ?= walk
.PHONY: up-bots down-bots
up-bots:
	[ -f .env ] || cp .env.example .env
	docker compose --profile w3 up -d --build --wait
	docker compose --profile bots run -d --build --name cc-bot-swarm bot-swarm --bots $(N) --sink $(BOTS_SINK) --scenario $(BOTS_SCENARIO) --team all --duration-s 0

down-bots:
	docker rm -f cc-bot-swarm
