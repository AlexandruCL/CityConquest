# Glossary: Ionut (W1, Ledger)

Day 1: Monday 16 November 2026 (Day 0 is Sunday 15 November 2026, when the Week 1 prompt was written)

## Done
| ID | What | Verify summary | Commit | Day |
|---|---|---|---|---|
| WK1-0 | Preflight | `java -version` → 25.0.5 (with `JAVA_HOME` set to JDK 25); `make --version` → 4.4.1; `docker info` → 29.9.2; `docker compose version` → v5.6.1. `main` in sync with `origin`, no `contracts/`, no other glossary, no build or test script (baseline) | `6848c03` | 0 |
| WK1-2.a | Contract drafts: four schemas, `topics.md`, `keycloak-roles.md`, `README.md` (DRAFT, not frozen) | `python -c "import json,glob; ..."` → `4 schemas parse` | "Add contract drafts for the workshop" on `w1/contracts` | 0 |

## Changes
Anything that differs from the plan, the design or the contract, and any file outside this lane that was touched.
| Day | ID | What changed | Files | Why |
|---|---|---|---|---|
| 0 | - | Owner of W1 set to Ionut | `IMPLEMENTATION_PLAN.md`, `plan/W1-ledger.md` | Ionut took the ledger lane |
| 0 | WK1-0 | The session installed Temurin JDK 25.0.5 and GNU make 4.4.1 (`ezwinports.make`) with winget and started Docker Desktop. JDK 17 stays installed. The prompt said no agent installs anything | machine only | Ionut asked for it (see Decisions) |
| 0 | WK1-0 | Shells of the running session still see JDK 17; ledger commands set `JAVA_HOME` to `C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot`. A new session sees 25 by default | none | The machine `JAVA_HOME` and `PATH` changed after the session started |
| 0 | WK1-0 | Branch `w1/base` added under `w1/infra` and `w1/contracts`; it holds `ionut/` and `.gitattributes` | `ionut/**`, `.gitattributes` | The glossary must exist on every branch (see Decisions) |
| 0 | WK1-0 | `.gitattributes` forces LF for `*.sh`, `mvnw`, `Dockerfile`, `Makefile`, `*.yml`, `*.json`, `*.sql` | `.gitattributes` | `core.autocrlf=true` here would break the scripts in Docker and CI |
| 0 | WK1-2.a | Schemas go beyond the seam: H3 fields (`h3`, `region`, `aggregateId`) must match `^[0-9a-f]{15}$`; timestamps must end in `Z`; versions and `weight` are integers ≥ 0; `eventId` has format `uuid` | `contracts/schemas/**` | The agent added them; Ionut kept the pattern (see Decisions). To be shown at the workshop |

## Decisions
The owner's answers only.
| Day | Decision | Reason |
|---|---|---|
| 0 | Day 1 is Monday 16 November 2026; the contracts workshop has not been held | Start of Week 1 |
| 0 | Ionut installs JDK 25 and GNU make and starts Docker himself; the preflight stops if one is missing | The design requires Java 25; the plan's command is `make up`; no agent installs anything |
| 0 | Each service folder is its own Maven project with the wrapper; CI is one GitHub Actions workflow; base package `cityconquest.ledger` | Spring, Vert.x and Pekko owners never share a parent pom. Team to be told at the workshop |
| 0 | Subagents `ionut-infra`, `ionut-ledger`, `ionut-tests`, all on Sonnet 5.5 | Narrow agent tasks with settled values |
| 0 | Branches `w1/infra`, `w1/contracts`, `w1/ledger`; PRs; Ionut merges | `main` is the team's |
| 0 | Hex rows are created on first capture with `owner_version` 0 | No city boundary needed now. W3 must agree |
| 0 | Team IDs `RED`, `BLUE`, `GREEN`; colours `#E53935`, `#1E88E5`, `#43A047` | The design names only Blue and Red |
| 0 | Outbox relay polls every 200 ms, at most 100 events per pass, in `seq` order | Headroom under the design's "typically within 500 ms" |
| 0 | With `AUTH=dev`: `Authorization: Bearer dev-<playerId>`; `player.id` is the token subject | Week 2 changes only the token parsing |
| 0 | Week 1 day budgets and order as in the prompt's "Plan coverage"; capture path before the players endpoints | The checkpoint depends on the capture path |
| 0 | Ionut builds `make replay-fixtures`, in the Makefile | It sits beside `make up`; the plan names no owner |
| 0 | Drafts of `HexCaptured`, `CaptureRejected`, `HexOwner` carry `eventId`, `aggregateId`, `aggregateVersion` | The design: events carry aggregateId + version. The team freezes them |
| 0 | The session may install the toolchain the prompt needs (JDK 25, make) and start Docker. The library rule is unchanged | Ionut: "install anything needed" |
| 0 | `ionut/` is committed once on `w1/base`, cut from `main`; `w1/infra` and `w1/contracts` start from it. The two modified plan files stay uncommitted | The glossary is on every branch; `main` is untouched |
| 0 | `.gitattributes` is added, and scripts get the exec bit with `git update-index --chmod=+x` | Scripts must run in Docker and on Ubuntu CI |
| 0 | After opening a PR the session merges that branch locally into the next branch and carries on. It never merges into `main` and never merges a PR | Ionut reviews and merges in order, without blocking the work |
| 0 | Schema drafts keep the 15-hex-character pattern on H3 fields and allow extra fields (no `additionalProperties: false`) | A wrong ID is caught early; a lane can add a field without breaking validating consumers |

## Blocked
| Since day | ID | Question | Recommendation | Waiting on |
|---|---|---|---|---|
| 0 | WK1-2 | Which fields does `ResyncHex` carry? | `type`, `commandId`, `h3`, `region` | Workshop, with W3 |
| 0 | WK1-2 | What do `proposal.events.v1` and the proposal payloads look like? | Draft at the workshop from the design §3.9 | Workshop, with W4 and W5 |
| 0 | WK1-8 | Handle rules: length and uniqueness? | 3 to 20 characters, unique | Ionut |
| 0 | WK1-8 | Does `POST /v1/players` emit `PlayerJoined` in Week 1? | No; Week 2, when W4's player read models exist | Ionut |

## Hand-offs
What other lanes can use now: endpoints, topics, scripts, env vars.
| Day | Name | Where | Used by |
|---|---|---|---|
