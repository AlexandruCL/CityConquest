SHELL := sh
.PHONY: up down

up:
	[ -f .env ] || cp .env.example .env
	docker compose up -d --build --wait

down:
	docker compose down
