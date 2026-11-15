#!/bin/sh
# Usage: replay-fixtures.sh [topic]  (no argument = every folder under contracts/fixtures)
set -eu
cd "$(dirname "$0")/.."
root=contracts/fixtures
if [ $# -gt 0 ]; then set -- "$root/$1"; else set -- "$root"/*; fi
for dir in "$@"; do
  [ -d "$dir" ] || { echo "no such topic folder: $dir" >&2; exit 1; }
  topic=$(basename "$dir")
  for f in "$dir"/*.json; do
    [ -f "$f" ] || continue
    name=$(basename "$f")
    key=${name%%__*}
    { sed 's/^[[:space:]]*//' "$f" | tr -d '\r\n'; echo; } | docker compose exec -T redpanda rpk topic produce "$topic" -k "$key" >/dev/null
    echo "$topic key=$key $name"
  done
done
