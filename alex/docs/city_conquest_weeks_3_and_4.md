# CityConquest: what comes next, Weeks 3 and 4

Taken from section 3 of `IMPLEMENTATION_PLAN.md`, the lane plans in `plan/`, and the Week 2 hand-offs in each glossary. If this file and the main plan disagree, the main plan wins.

## Week 3: Concurrency hardening, safety and the agent

**Checkpoint:** every hazard H1 to H15 has a passing test, and the agent proposes sanctions that a moderator approves in the console.

| Person | Lane | Week 3 work | Done when |
|---|---|---|---|
| Ionut (W1) | Ledger + infra | Fencing by `sanctionVersion` and the revert saga (recompute without sanctioned players, emit `CaptureReverted`); `ResyncHex`; `GET /internal/hexes/{h3}`; `HexMasked` and `HexWeightChanged` events; `OutboxCrashIT` (kill after commit, every event published once); JSON logs with `traceparent` | H2, H3, H9, H11 green |
| Abud (W2) | Gateway + fair-play | Admission control (token bucket, 200 connects/s), "warned" alerts to players on sanction, reconnect storm, slow client and clock-skew tests, poison message to DLT with backoff, finished AsyncAPI doc, `GET /v1/rules`, accuracy gate for known noisy zones; JSON logs with `traceparent` | H4, H7, H8, H13, H14 green |
| Fabi (W3) | Engine + bots | Hot-hex test (400 bots in Piața Victoriei, tick p99 under 20 ms); H1 (500 runs, one owner per completion); H5 (replay 60 s on reconnect); chaos mode v2 (10% duplicates, one poison message a minute); 2,000 bots; Gatling for HTTP; jqwik property tests on tug-of-war; JSON logs with `traceparent` | H1, H5, H6 green; 2,000 bots connect |
| Capa (W4) | Read side + console | Leaderboard rebuild with atomic `RENAME`; proposals inbox and moderation queue (approve/reject, evidence, detector quality next to each proposal); match start/stop UI; `proposal_view`; MCP tools `propose_sanction` and `propose_case_dismissal` (schema, verified evidence, bounds, at most 10 per run) | H10 green; a moderator approves a proposal from the console and the ledger applies it |
| Alex (W5) | Mobile + agent | Agent LLM path: Spring AI diagnose step with structured JSON per cluster; Java validator (two independent signals or score at least 0.95, no duplicates, no repeat of a rejection within 14 days), at most 8 proposals; provider chain Gemini, Groq, GitHub Models, Ollama, rule-only; temperature 0.1; trace logging. Mobile: "capture reversed" banner, sanction or warning on the profile | The agent run on the seeded night gives the §3.10 sample proposals; a simulated 429 falls back and finishes (H15) |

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
| Capa (W4) | Read side + console | Remaining MCP propose tools (mask, weight, rule, capture hold); `get_hex_dominance` and the dominance stats endpoint; console polish; final OpenAPI for every service; Redpanda Console topic walkthrough; the final report and compliance slide | OpenAPI validates for every HTTP service |
| Alex (W5) | Mobile + agent | Cut line item: match recap from computed stats. Live capture-hold trigger from `SuspicionRaised`; agent dry-run endpoint; recorded agent run as the demo fallback; mobile polish; demo APK or Expo link; demo script slides | Live demo with phones works on campus Wi-Fi and on mobile data |
| Everyone | | Day 4: feature freeze. Day 5: two full rehearsals, compliance matrix check (§5 of the PDF), fix list. Everyone reviews the final report | The demo ran twice without intervention |

### Cut line, if we slip (cut from the top first)

1. Grafana dashboards beyond a minimal one (Fabi)
2. Match recap (Alex)
3. ONNX classifier, keeping the rule checks (Abud)
4. Propose tools for mask, weight and detector rule, keeping sanction and dismissal (Capa, Ionut)
5. Live capture-hold trigger (Alex)

> W4's name comes from the notes in section 8 of `IMPLEMENTATION_PLAN.md`; `plan/W4-readside-console.md` still says the owner is to be decided.
