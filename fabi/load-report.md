# Load report (W3, Week 4)

The final load tests of design §3.15 on the full demo stack, with the capture dashboard of §3.6 and §3.15. Run on Friday 11 December 2026 by W3 (Fabi), branch `w3/week-4`, on top of `main` at `b7948a8` (W1's Week 4 merged).

## Summary

| Scenario (§3.15) | Load | Must hold | Result | Status |
|---|---|---|---|---|
| City load | 2,000 bots through presence-gateway, 1 position / 2 s (1,004 positions/s) | consumer lag < 3 s at p95; gateway heap flat | zone-engine read every position within 7–13 ms at p95 (92 ms worst one-minute p95). Group lag 0 records for `cc-zone-engine`, `cc-fairplay`, `cc-ledger`, `cc-gateway-*` and every other `cc-query-*` group. Gateway memory flat at 218–224 MiB of 400 after arrival; largest socket queue 5. **arena-query's `cc-query-live` falls behind**: about 470,000 records after 13 minutes, still rising | Passes for W3, W1 and W2. Fails for W4's `cc-query-live` (finding 1) |
| Hot hex | 400 bots of three teams in Piața Victoriei (`891e1928ecfffff`), 492–513 players present with walkers crossing | tick p99 < 20 ms; `double_capture_total` = 0 | Hot hex tick p99 0.6–2.3 ms over 19 minutes. One spike of 100 ms in the first ticks of the run (see "City load and hot hex"), under 20 ms from 5 s later on. `double_capture_total` 0 over 610 accepted captures; 0 rejected, 0 reverted | Pass |
| Reconnect storm | gateway killed with 2,000 sockets, down 10 s | all back within 15 s | All 2,000 back 13.3 s after the restart was issued (9.9 s after `/health` was `UP`); 1,880 handshakes refused by admission on the way; gateway at most 1.05 CPU cores, the whole stack 3.3 of 8 | Pass |
| Chaos | 300 more bots with `--chaos v2` through `/play` (10% duplicates, last 60 s replayed on each reconnect, 1 poison frame a minute), on top of the 2,000 | progress and points equal a clean run | The gateway dropped 29,800 of the 29,803 duplicates and replays (7,119 as replays, 22,681 rate-limited), and sent the 3 poison frames to `presence.pings.dlt`. zone-engine saw 0 stale positions, so its input was a clean run's; `double_capture_total` stayed 0. Equality of progress is proven by `H5ReplayTest` (engine, 5 seeds), of points by W1's H9 | Pass |

Also tested:

- **Join burst (W1's Week 4 ask).** 2,000 new bots joined in the same second, with no ramp. All 2,000 joined, after 1,982 retries on the ledger's 503, with 0 failures. game-ledger peaked at 445 of its 450 MiB and did not restart. Before the retry, W1 measured 601 of 2,000.
- **Capture hold (W1's Week 4 ask).** One RED bot of six in the hot hex got a 2-minute `CAPTURE_HOLD` through the ledger. The hex's RED presence went from 2 to 1 within 6 s, and the bot's positions counted as `pingsBarred`. After the moderator's `/release`, RED was back to 2.
- **No container was killed or restarted** in any phase (`OOMKilled=false`, restart count 0).

Unit-level evidence of Week 3 stays green: H1 (500 runs, one owner change per completion), H5 (replays equal a clean run), H6 (hot hex, ten times the game's rate) and the jqwik properties. Engine `clean verify`: 85 unit tests + 5 integration tests, 0 failures.

## Setup

- Machine: Windows 11, 8 logical CPUs, 31 GB RAM. Docker Desktop VM with 8 CPUs and 15.2 GiB. This is the class of the design's demo machine (§4.5 risk 7: "2,000 on a 32 GB demo machine").
- Stack: compose project `cc-w3wk4` with the demo's profiles `w2`, `w3`, `w4`, `w5`, plus the new `obs`, 20 containers in all. `ARENA_MCP_PORT=8092`, because `arena-mcp` and `agent-mock-mcp` both publish 8090. The images were built from this branch. The project was removed afterwards with `down -v`.
- Bots: two `bot-swarm` containers through `ws://presence-gateway:8082/play`, `--team all`, both started at once with no ramp:
  - `--prefix city --bots 1600 --scenario walk`;
  - `--prefix hot --bots 400 --scenario hex`.
- Numbers: Prometheus of profile `obs`, read through its API; the engine's `/v1/stats`; the gateway's `/v1/connections/stats`; and the bots' counters.

## Timeline (UTC)

| Time | Phase |
|---|---|
| 20:47:02 | 2,000 bots start; 2,000 sockets at 20:47:55 |
| 20:47–20:58 | City load and hot hex |
| 20:58:51 | Gateway killed (`docker compose kill presence-gateway`) |
| 20:59:02 | Gateway started; all 2,000 back at 20:59:16 |
| 21:01:32–21:05:41 | Chaos: 300 more bots with `--chaos v2` |
| 21:06–21:08 | City and hot bots stopped; join burst: 2,000 new bots, Kafka sink, 90 s |
| 21:08–21:10 | Capture hold on `e2e_0001` and its release |

## City load and hot hex

![City load and hot hex](load-report/1-city-load-hot-hex.png)

- **Arrival.** All 2,000 joined the ledger (2,000 player rows) and connected. The engine dropped 7,104 positions in the first 35 s as `pingsWithoutTeam`: they came before the player's `PlayerJoined` while the ledger's outbox caught up with the burst. From then on it dropped none.
- **Positions.** 1,004 a second written to `presence.pings.v1` and 1,004 a second read by zone-engine.
- **Lag.**
  - zone-engine measures the time from each record's write to its read: p95 7–13 ms over its last 8,192 positions.
  - The dashboard's one-minute p95 comes from a histogram with 50 and 100 ms buckets, so it shows 48 ms at most. Its worst minute was 92 ms.
  - Redpanda's lag in records was 0 for every group but `cc-query-live` (finding 1).
- **Hot hex.**
  - 492–513 players present: the 400 plus walkers crossing the square.
  - Its tick p99 was 0.6–2.3 ms. The p99 of all hexes was 0.17–0.26 ms, with 26–67 active hexes.
  - At 20:47:20 one hex's first ticks took up to 100 ms, while 2,000 players joined and the JVM was still compiling. A hex's p99 over its first few ticks is its slowest tick. From 20:47:25 the hot hex was at 5.6 ms, and under 2.5 ms after the first minute.
- **Captures.** 343 accepted in the first 10 minutes, 610 by the end of the chaos phase. 0 rejected, 0 reverted, `double_capture_total` 0. The engine had sent 611 `CaptureCompleted` by then, re-sends included.
- **Memory, working set at its peak.** Gateway 234 MiB of 400, zone-engine 188 of 500 (heap 14–24 MiB), game-ledger 450 of 450, fairplay-detector 500 of 500, arena-query 380 of 380, Redpanda 896 MiB of 1.4 GB. The working set counts the page cache, so a service at its limit was not short of heap: none was killed. Still, the three at their limit are noted for their owners (finding 2).

## Reconnect storm

![Reconnect storm](load-report/2-reconnect-storm.png)

| After the start command | Gateway sockets | Handshakes refused by admission |
|---|---|---|
| 3.4 s | `/health` `UP` | — |
| 4.0 s | 393 | 0 |
| 5.9 s | 1,074 | 1,449 |
| 7.6 s | 1,477 | 1,842 |
| 9.3 s | 1,794 | 1,880 |
| 10.7 s | 1,972 | 1,880 |
| 13.3 s | 2,000 | 1,880 |

The bots reconnect with W2's policy, uniform(1, min(30, 2 + n/2)) s. Positions dipped to 336 a second and were back at 1,000 within the same 15 s. The gateway peaked at 1.05 CPU cores and the stack at 3.3 of 8 cores, so the CPU was not saturated.

## Chaos

![Chaos](load-report/3-chaos.png)

| Counter | Value |
|---|---|
| Bots: positions / duplicates / replayed / poison sent | 35,680 / 3,634 / 26,169 / 3 (872 reconnects) |
| Gateway: replays dropped / rate-limited / dead-lettered | 7,119 / 22,681 / 3 |
| Gateway published to `presence.pings.v1` during the phase | 285,067 |
| zone-engine: read / stale / dead-lettered | 285,102 / 0 / 0 |
| Captures accepted / `double_capture_total` | +121 / 0 |

On `/play`, chaos is the gateway's to absorb (its `deviceSeq` resume and rate limit), and it absorbed all of it. The engine's own `deviceSeq` guard is shown by Week 3's chaos run straight to Kafka: `pingsStale` equal to duplicates plus replays, 4 poison records in the engine's dead-letter topic (`fabi/GLOSSARY.md`, WK3-chaos-compose).

## Capture dashboard (profile `obs`)

`make up-obs` starts Prometheus (http://localhost:9090) and Grafana (http://localhost:3000; anonymous viewers, admin with `GRAFANA_ADMIN_PASSWORD`). The dashboard "CityConquest capture" is Grafana's home page.

- **Headline test (§3.6).** `double_capture_total`; the hot hex's tick p99 and players; positions/s; ping lag p95; gateway sockets and largest queue; active hexes; captures accepted, rejected and reverted; captures sent; tick p99 of all hexes; engine heap.
- **Flow (§3.15).** Positions written, read, stale, barred and too fast; records behind per consumer group; ping lag p50, p95 and p99; records per topic and dead letters.
- **Game.** Captures per minute by outcome; tick p99; hexes and players; gateway queue, admission, conflation and dead letters.
- **Fair-play.** Signals per minute. Precision and recall stay in the console's detector-quality panel.
- **Memory and CPU.** Every container's working set and CPU, with a filter by compose project; the engine's heap, GC and CPU.

Sources:

| Source | What it gives |
|---|---|
| zone-engine `GET /metrics` (new) | Engine numbers |
| Redpanda `/public_metrics` | Records per topic; lag per group (`redpanda-obs-init` turns on `enable_consumer_group_metrics`) |
| json-exporter | Gateway's `/v1/connections/stats` |
| cAdvisor 0.54.1 | Container memory and CPU (0.52 cannot read Docker Desktop's containerd image store) |

Not shown: the ledger's outbox backlog (§3.15 "flow"), JVM numbers of the Spring services, and the gateway's heap. Those services expose no Prometheus endpoint yet (finding 3).

## Findings for other lanes

1. **W4 (Alex), arena-query `cc-query-live`.** It reads `presence.pings.v1` at about a quarter of the 1,000 positions a second that 2,000 bots send. Its lag grew from 0 to about 470,000 records in 13 minutes and to about 860,000 by the end of the chaos phase. Every other group stayed at 0. The design's "consumer lag < 3 s at p95" fails for this group only. To reproduce: `make up-city` with the stack up; watch "Consumer lag per group" or `rpk group describe cc-query-live`.
2. **W1 (Ionut), W2 (Abud), W4 (Alex), memory.** At 2,000 bots these containers reached their limits, counting page cache, but none was killed:
   - game-ledger 450 of 450 MiB (445 in the join burst);
   - fairplay-detector 500 of 500;
   - arena-query 380 of 380.

   Worth a look before the demo, for example `-XX:MaxRAMPercentage` or a little more room.
3. **W1, W2, W4: metrics for the dashboard.** The ledger's outbox backlog and the Spring services' JVM numbers need `micrometer-registry-prometheus` and `management.endpoints.web.exposure.include: health,prometheus`. Prometheus already has a place for them. The gateway's `/v1/connections/stats` could add its heap.

## Demo machine: bot counts

For the 32 GB demo machine, tuned on this machine of the same class:

| Step | Command | Load |
|---|---|---|
| Stack | `make up`, then profiles `w2 w3 w4 w5`; `make up-obs` for the dashboard | 2.2 GB idle with `obs` |
| Seeded night, before the demo | `make up-bots N=100 BOTS_SCENARIO=night` (W5's demo script) | 100 bots straight to Kafka |
| City | `make up-city`: 1,600 walkers through the gateway, `--ramp-s 60` | 1,000 positions/s once the race is on |
| Bot race (1:30–2:00) | `make up-race`: 400 bots of all teams converge on Piața Victoriei, `--ramp-s 10` | Hot hex about 500 players |
| Kill the gateway | `docker compose kill presence-gateway`, then `docker compose --profile w2 up -d presence-gateway` | All back within about 13 s |
| End | `make down-bots` | Stops all three bot containers |

The whole stack with 2,000 bots and the dashboard peaked at 5.2 GB and 4.8 of 8 CPU cores (on arrival); steady state about 4.2 GB and 3 cores. So 2,000 is the count for the demo, and Docker Desktop needs at least 8 GB.

`--ramp-s 60` is no longer needed for the ledger, since bots retry their join, but it makes the arrival curve smooth to watch. 1,600 bots use about 600 MiB of a bot container's 700 MB, so the 2,000 run as two containers.

## Reproduce

```sh
make up && docker compose --profile w2 --profile w3 --profile w4 --profile w5 up -d --wait   # ARENA_MCP_PORT=8092 in .env
make up-obs
make up-city && make up-race                         # city load + hot hex; open http://localhost:3000
docker compose kill presence-gateway; sleep 10; docker compose --profile w2 up -d presence-gateway   # reconnect storm
docker compose --profile bots run --rm bot-swarm --prefix chaos --bots 300 --scenario walk --team all \
  --sink ws --ws-url ws://presence-gateway:8082/play --duration-s 240 --chaos v2 --chaos-replay-every-s 60
make down-bots
```
