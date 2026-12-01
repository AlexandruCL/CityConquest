#!/bin/sh
# Loads the bots' ground-truth labels into readdb's arena_read.detector_label, which arena-query's detector_quality
# compares the suspicion cases with (design 3.15). Rows already there for the same day and player are replaced.
# Usage: sh bots/load-labels.sh [labels.csv]   (default bots/labels/labels.csv, which the bot-swarm service writes)
set -eu
cd "$(dirname "$0")/.."
file=${1:-bots/labels/labels.csv}
[ -f "$file" ] || { echo "no labels file $file: run the bots first" >&2; exit 1; }
exists=$(docker compose exec -T readdb psql -U cc -d readdb -tAc "SELECT to_regclass('arena_read.detector_label') IS NOT NULL")
[ "$exists" = t ] || {
  echo "arena_read.detector_label does not exist yet: arena-query creates it, start it once (docker compose --profile w4 up -d --wait)" >&2
  exit 1
}
docker compose exec -T readdb psql -v ON_ERROR_STOP=1 -U cc -d readdb \
  -c "CREATE TEMP TABLE label_in (day date, player_id text, cheating boolean, pattern text)" \
  -c "\copy label_in FROM pstdin WITH (FORMAT csv, HEADER true)" \
  -c "INSERT INTO arena_read.detector_label (day, player_id, cheating) SELECT day, player_id, cheating FROM label_in ON CONFLICT (day, player_id) DO UPDATE SET cheating = EXCLUDED.cheating" \
  < "$file"
