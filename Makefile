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
