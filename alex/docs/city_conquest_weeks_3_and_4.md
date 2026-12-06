# CityConquest: what comes next, Weeks 3 and 4

Taken from section 3 of `IMPLEMENTATION_PLAN.md`, the lane plans in `plan/`, and the Week 2 hand-offs in each glossary. If this file and the main plan disagree, the main plan wins.

## Week 3: Concurrency hardening, safety and the agent

**Checkpoint:** every hazard H1 to H15 has a passing test, and the agent proposes sanctions that a moderator approves in the console.

| Person | Lane | Week 3 work | Done when |
|---|---|---|---|
| Ionut (W1) | Ledger + infra | Fencing by `sanctionVersion` and the revert saga (recompute without sanctioned players, emit `CaptureReverted`); `ResyncHex`; `GET /internal/hexes/{h3}`; `HexMasked` and `HexWeightChanged` events; `OutboxCrashIT` (kill after commit, every event published once); JSON logs with `traceparent` | H2, H3, H9, H11 green |
| Abud (W2) | Gateway + fair-play | Admission control (token bucket, 200 connects/s), "warned" alerts to players on sanction, reconnect storm, slow client and clock-skew tests, poison message to DLT with backoff, finished AsyncAPI doc, `GET /v1/rules`, accuracy gate for known noisy zones; JSON logs with `traceparent` | H4, H7, H8, H13, H14 green |
| Fabi (W3) | Engine + bots | Hot-hex test (400 bots in Piața Victoriei, tick p99 under 20 ms); H1 (500 runs, one owner per completion); H5 (replay 60 s on reconnect); chaos mode v2 (10% duplicates, one poison message a minute); 2,000 bots; Gatling for HTTP; jqwik property tests on tug-of-war; JSON logs with `traceparent` | H1, H5, H6 green; 2,000 bots connect |
| Capa (W4), Alex from Week 3 | Read side + console | Leaderboard rebuild with atomic `RENAME`; proposals inbox and moderation queue (approve/reject, evidence, detector quality next to each proposal); match start/stop UI; `proposal_view`; MCP tools `propose_sanction` and `propose_case_dismissal` (schema, verified evidence, bounds, at most 10 per run) | H10 green; a moderator approves a proposal from the console and the ledger applies it |
| Alex (W5) | Mobile + agent | Agent LLM path: Spring AI diagnose step with structured JSON per cluster; Java validator (two independent signals or score at least 0.95, no duplicates, no repeat of a rejection within 14 days), at most 8 proposals; provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1; trace logging. Mobile: "capture reversed" banner, sanction or warning on the profile | The agent run on the seeded night gives the §3.10 sample proposals; a simulated 429 falls back and finishes (H15) |

### Where Week 3 stands (Wednesday 2 December)

From each lane's pull request or branch on that day. A lane's own hazard numbers are its own claim; the checkpoint needs all of H1 to H15.

| Lane | State | What is in it |
|---|---|---|
| W1 (Ionut) | PR #31 open, CI green | Fencing by `sanctionVersion` and the revert saga, `ResyncHex`, `GET /internal/hexes/{h3}`, `HexMasked` and `HexWeightChanged` (no proposal types yet), `sanctions` on `GET /v1/players/me`, ECS JSON logs with `traceparent`. Claims H2, H3, H9, H11 |
| W2 (Abud) | Pushed on branch `abud`, CI green, no PR | Admission control (200 connects/s, 503 at the handshake), reconnect policy, `/play` AsyncAPI 1.0.0, rule changes per zone from applied `DETECTOR_RULE` proposals, `traceparent`. Claims H7, H8, H13, H14 |
| W3 (Fabi) | No Week 3 branch yet | |
| W4 (Alex, took over from Capa) | Merged, PR #30 | The Week 3 list: H10 rebuild, moderation queue with detector quality next to each proposal, `proposal_view`, match control screen (behind a flag, waits for W1's endpoints), `propose_sanction` and `propose_case_dismissal`. Ahead of Week 4: `propose_capture_hold` working against the ledger; `propose_detector_rule`, `propose_hex_mask`, `propose_hex_weight` built but hidden until the ledger accepts their types; case `hexes`; the agent's `dedupeKey` passed to the ledger |
| W5 (Alex) | Merged, PRs #28 and #29 | Provider chain (Gemini, Groq, GitHub Models, Ollama, rule-only), per-cluster diagnose, Java validator, five proposal types, trace, `make load-zones`; app reconnect policy, "capture reversed" and sanction notices, sanctions on the Profile. Claims H15. On the seeded night the agent filed one `SUSPEND_24H` for the 7 teleporters and the two zone dismissals; a moderator approved the sanction in the console and the ledger applied it |

The second half of the checkpoint, "the agent proposes sanctions that a moderator approves in the console", was met on 2 December. Still open from W5: the real-phone walk and the outdoor GPS test.

### Carried over from Week 2

- Abud: `AUTH=oidc` on `/play` is tested only with a key made inside the test, not yet against the compose Keycloak.
- Abud and Alex: the real-phone walk into a hex and the outdoor GPS test on campus.

### Hand-offs between lanes in Week 3

- Ionut to Fabi: publish the owner the revert saga restores on `hex.owners.v1` with a new `owner_version`. On unmask, bump the version, or tell Fabi, because the engine's `commandId` (`cap-<h3>-<version>-<team>`) would repeat and `processed_command` would drop it.
- Ionut: write the `CaptureReverted` schema. The engine reads only `h3` (else `aggregateId`) and clears that hex's progress.
- Capa to Alex: fill the known false-positive zones (or have `get_known_false_positive_zones` read them from config) before the agent run, otherwise a case in `old_town` cannot be dismissed on the real server.
- Capa to Alex: the propose tools in `arena-mcp`, so the agent's proposals reach the moderation queue.
- Abud to Fabi: the bots send `steps` as a running total; the detector reads it as steps since the previous position. Send the difference, or the steps rule cannot tell walkers from cheaters.
- Abud to Alex: teleporters arrive as `[MOCK_FLAG, TELEPORT]` at 0.94, just under the 0.95 bar, so the validator must accept them on the two signals. Treat `SPEED` plus `STEPS` like `SPEED`: warn outside a zone, dismissable inside `tram_corridor`.
- Abud to Alex: the app must send the Keycloak token when it opens the `/play` socket (`Authorization` header or `?access_token=`) once `AUTH=oidc` is on, and ignore the new `hexCaptured` and `alert` frames until it shows them (it already does).
- Fabi to Alex: the seeded night is ready. Run it with `make up-bots N=1800 BOTS_SCENARIO=night`, then `make load-labels`.

## Week 4: Stretch, integration, load and demo

**Checkpoint:** the five-minute demo (§4.6) runs twice in a row on the demo machine.

| Person | Lane | Week 4 work | Done when |
|---|---|---|---|
| Ionut (W1) | Ledger + infra | Remaining sanction levels and proposal types (hex mask, hex weight, rule change) end to end; `capture_hold` hardening; GDPR account delete and the 6 h raw positions retention job (with Abud); bug fixes; compose healthchecks and Docker secrets; ledger README | Moderator approvals of every proposal type take effect |
| Abud (W2) | Gateway + fair-play | Cut line item: gradient-boosted classifier in the Python notebook on bot labels, exported to ONNX and run in the stream; H12 (kill one Streams instance, detection resumes within 10 s); precision and recall numbers for the report | The classifier beats rules-only on recall at equal precision, or it is dropped (decision on Day 3) |
| Fabi (W3) | Engine + bots | Final load tests (city load, hot hex, reconnect storm, chaos); dashboard numbers (`double_capture_total`, tick p99, consumer lag); Prometheus/Grafana profile; tune bot counts for the demo machine | Load report with every scenario passing, with screenshots |
| Capa (W4), Alex from Week 3 | Read side + console | Remaining MCP propose tools (mask, weight, rule, capture hold); `get_hex_dominance` and the dominance stats endpoint; console polish; final OpenAPI for every service; Redpanda Console topic walkthrough; the final report and compliance slide | OpenAPI validates for every HTTP service |
| Alex (W5) | Mobile + agent | Cut line item: match recap from computed stats. Live capture-hold trigger from `SuspicionRaised`; agent dry-run endpoint; recorded agent run as the demo fallback; mobile polish; demo APK or Expo link; demo script slides | Live demo with phones works on campus Wi-Fi and on mobile data |
| Everyone | | Day 4: feature freeze. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. Everyone reviews the final report | The demo ran twice without intervention |

### Cut line, if we slip (cut from the top first)

1. Grafana dashboards beyond a minimal one (Fabi)
2. Match recap (Alex)
3. ONNX classifier, keeping the rule checks (Abud)
4. Propose tools for mask, weight and detector rule, keeping sanction and dismissal (Capa, Ionut)
5. Live capture-hold trigger (Alex)

### Where Week 4 stands (Sunday 6 December)

From the four pull requests Alex opened on 6 December. Alex's own lanes and the W1 and W2 items Alex took over (Q12 of `alex/week_4/week_4_prompt.md`) are built; what is left is checks with phones, the rehearsals and the other lanes' numbers.

| Lane | State | What is in it |
|---|---|---|
| W1 items Alex built | PR #37 | The ledger accepts and applies rule, mask and weight proposals; match start and stop (record only) |
| W2 items Alex built | PR #37 | A case carries the hexes of its evidence; the gateway sends "capture reversed" to the phones around the hex |
| W5 agent (Alex) | PR #38 | Live capture hold within a second of a teleport-and-mock case; the model reply schema fixed so Gemini and Groq answer without errors; `make demo-agent` and a saved live run as the demo fallback; demo script and Google Slides deck |
| W4 (Alex) | PR #39 | Match recap and Agent views in the console; every proposal type's fields in the moderation queue; the detector's rule overrides on the zones tool; dedupe keys sent unchanged; the final report and the Redpanda walkthrough |
| W5 mobile (Alex) | PR #40 | A trace ID on every app connection; clearer loading, empty and error texts; points with at most two decimals; phone setup for Wi-Fi and mobile data |
| W2 (Abud) | Week 3 merged (PR #35) | Still W2's: `fairplay.yaml`, the gateway's REST OpenAPI, H12, precision and recall, the classifier decision |
| W3 (Fabi) | Behind | H1, H5, H6, chaos v2, 2,000 bots, Gatling, load report numbers |

Checked on the stack on the seeded night of 6 December: a capture hold for each of the 7 teleporters, 0.1 to 0.9 s after their case; the agent's rule approved and applied by the detector (`old_town` accuracy gate 30 m); a mask and a weight on the map; the match recap matching the database.

Still for Alex: build the release APK, walk with a real phone, the outdoor GPS test with Abud, both phones on campus Wi-Fi and on mobile data, then the two rehearsals.

> W4: Capa built Weeks 1 and 2. From Week 3, Day 1, Alex owns every open W4 item, because Capa cannot continue (`alex/week_3/w4_takeover_prompt.md`). Of W4's Week 4 list, the capture-hold tool and the three hidden tools are already built; console polish, the OpenAPI check of every service, the Redpanda Console walkthrough and the final report remain.
