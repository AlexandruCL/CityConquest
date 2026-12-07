#!/bin/sh
# Creates the topics; on the ones that exist, sets their listed settings again.
set -eu
B=redpanda:9092
H6=21600000; M10=600000; D14=1209600000; H1=3600000; D3=259200000; D30=2592000000; D90=7776000000
mk() { # name partitions config...
  n=$1; p=$2; shift 2
  if rpk topic describe "$n" -X brokers=$B >/dev/null 2>&1; then
    c=""; for x in "$@"; do c="$c --set $x"; done
    echo "exists $n"; rpk topic alter-config "$n" -X brokers=$B $c; return
  fi
  c=""; for x in "$@"; do c="$c -c $x"; done
  rpk topic create "$n" -X brokers=$B -p "$p" -r 1 $c
}
# Raw positions (design 3.14): gone after 6 h plus at most about 10 minutes; the broker deletes only closed segments.
mk presence.pings.v1 24 retention.ms=$H6 segment.ms=$M10
mk presence.pings.dlt 3 retention.ms=$H6 segment.ms=$M10
mk hex.progress.v1 12 retention.ms=$H1
mk game.commands.v1 12 retention.ms=$D3
mk game.events.v1 12 retention.ms=$D30
mk hex.owners.v1 12 cleanup.policy=compact
mk fairplay.signals.v1 6 retention.ms=$D30
mk proposal.events.v1 3 retention.ms=$D90
mk game.commands.v1.cc-ledger.dlt 3 retention.ms=$D14
mk presence.pings.v1.cc-zone-engine.dlt 3 retention.ms=$H6 segment.ms=$M10
mk hex.owners.v1.cc-zone-engine.dlt 3 retention.ms=$D14
mk game.events.v1.cc-zone-engine.dlt 3 retention.ms=$D14
mk presence.pings.v1.cc-fairplay.dlt 3 retention.ms=$H6 segment.ms=$M10
mk hex.progress.v1.cc-gateway-fanout.dlt 3 retention.ms=$D14
mk game.events.v1.cc-gateway-notify.dlt 3 retention.ms=$D14
for source in presence.pings.v1 hex.progress.v1 game.events.v1 hex.owners.v1 fairplay.signals.v1 proposal.events.v1; do
  case $source in
    presence.pings.v1) mk "$source.cc-query.dlt" 3 retention.ms=$H6 segment.ms=$M10 ;;
    *) mk "$source.cc-query.dlt" 3 retention.ms=$D14 ;;
  esac
done
