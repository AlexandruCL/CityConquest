#!/bin/sh
# Loads the detector's known false-positive zones into readdb's arena_read.false_positive_zone, which arena-mcp's
# get_known_false_positive_zones serves to the agent. Rows already there are replaced, so it can run again.
# Usage: sh scripts/load-zones.sh   (arena-query must have started once: its Flyway creates the table)
set -eu
cd "$(dirname "$0")/.."
docker compose exec -T readdb psql -U cc -d readdb -v ON_ERROR_STOP=1 \
  -c "INSERT INTO arena_read.false_positive_zone(zone, rules) VALUES ('old_town', '[\"ACCURACY\"]'), ('tram_corridor', '[\"SPEED\",\"STEPS\"]') ON CONFLICT (zone) DO UPDATE SET rules = excluded.rules"
