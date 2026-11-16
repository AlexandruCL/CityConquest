# Glossary: Alex (W5, Mobile + Agent)

Week 1 Day 1: Monday 16 November 2026 (read from `ionut/GLOSSARY.md`; the Week 1 prompt was written on Day 1)

The design is at the repo root: `C-CityConquest-design.pdf` (gitignored). Read it with `pdftotext -raw C-CityConquest-design.pdf <scratch file>`.

## Done
| ID | What | Verify summary | Commit | Day |
|---|---|---|---|---|
| WK1-0 | Toolchain, AVD, baseline. `make up` and the Testcontainers baseline wait for the WSL machine | `java -version` → 25.0.5; `make --version` → 4.4.1; `gh --version` → 2.104.0; `node -v` → v24.11.1; `adb devices` → `emulator-5554 device`; `docker info` → 500 (no WSL); ledger `./mvnw -B verify` → `Tests run: 24, Failures: 0, Errors: 24` (no Docker) | `w5/base` | 1 |
| WK1-1.a | `/play` frame schemas and `contracts/play-draft.md` (W5 draft) | `python -c "...glob('contracts/schemas/Play*.json')..."` → `4 play schemas parse`; the session also checked each `examples` entry validates (jsonschema, draft 2020-12) and that progress 101 and a non-`Z` `deviceTs` are rejected | `w5/contracts` | 1 |
| WK1-1.b | 11 MCP tool schemas in `contracts/mcp/tools.json` (W5 draft, with W4) | `python -c "...tools.json..."` → `11 tools 5 read 6 propose`; the session checked every bound of the task, that `limit` 201 is rejected and that the seam's case validates against the `list_suspicion_cases` output | `w5/contracts` | 1 |
| WK1-2.a | Expo project (SDK 58: `expo ~58.0.25`, react-native 0.88.1, react 19.3.0, TypeScript ~6.0.3), `expo-location`, Jest, config, types, team colours | `npm run typecheck` → `tsc --noEmit`, exit 0; `npm test` → `No tests found, exiting with code 0`; `src/types.ts` matches the seam byte for byte; no `mobile/.env` or `node_modules` in `git status` | `w5/mobile` | 1 |
| WK1-2.b | Foreground location permission, "Checking location permission", `PermissionScreen` with "Open settings", `PlayScreen` showing the fix | `npm run typecheck` → exit 0; `npm test` → `No tests found, exiting with code 0`; `npx expo config` lists only `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION`. AVD (screenshots): the dialog appears; "Don't allow" shows the permission screen; "Open settings" opens App info (Expo Go's, the host app); after "While using the app" and `adb emu geo fix 21.22571 45.75372` the screen shows `45.75372, 21.2257083` | `w5/mobile` | 1 |

## Changes
Anything that differs from the plan, the design or the contract, and any file outside this lane that was touched.
| Day | ID | What changed | Files | Why |
|---|---|---|---|---|
| 1 | - | Owner of W5 set to Alex | `IMPLEMENTATION_PLAN.md`, `plan/W5-mobile-agent.md` | Alex took the mobile and agent lane |
| 1 | - | Week 1 "Done when" for W5 now reads "On the Android emulator, a scripted GPS route into a hex fills the ring (via the stub or real gateway)."; the real-phone walk is added to the Week 2 "Done when". **The team needs to see this** | `IMPLEMENTATION_PLAN.md`, `plan/W5-mobile-agent.md` | Alex tests on the emulator only this week (see Decisions) |
| 1 | WK1-0 | The session installed Temurin JDK 25.0.5, GNU make 4.4.1 (`ezwinports.make`), GitHub CLI 2.104.0 and Docker Desktop with winget. JDK 17 stays installed; commands of this session set `JAVA_HOME` to `C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot` | machine only | Alex's Day 1 decision |
| 1 | WK1-0 | Section 1 was wrong about WSL: `wsl -l -v` answers "The Windows Subsystem for Linux is not installed", so the Docker engine never starts (`docker info`: 500 from `dockerDesktopLinuxEngine`). Installing WSL needs administrator rights, which the session could not get | machine only | Found in WK1-0 |
| 1 | WK1-0 | Baseline without Docker: `ledger` `./mvnw -B verify` → `Tests run: 24, Failures: 0, Errors: 24` in Failsafe, every IT with "Could not find a valid Docker environment". Already there, not caused by W5. `make up` not run (no Docker). After Alex ran `gh auth login`: `gh run list --limit 3` shows three green `build` runs, the last on `main` for `9fe5679`; `gh pr list` is empty | none | Recorded, not fixed |
| 1 | WK1-0 | AVD `cityconquest` uses `system-images;android-35;google_apis;x86_64` (device `pixel_8`), not android-36.1. On android-36.1 with emulator 37.2.13 SurfaceFlinger aborts ("Assertion failed: !rcEnc->featureInfo()->hasReadColorBufferDma") in the GPU modes `auto`, `swiftshader_indirect` and `angle_indirect`, and the AVD never finishes booting. On android-35 it boots in about 1 minute and `adb exec-out screencap -p` works | machine only | Alex chose android-35 (see Decisions) |
| 1 | WK1-1.a | Schema values the task did not give: `$id` `https://cityconquest/contracts/schemas/<Name>.schema.json` (as `HexOwner`); `type` fixed with `const`; `h3` pattern `^[0-9a-f]{15}$`; `playerId` a plain string; `lat`, `lon`, `accuracyM`, `speedKmh` numbers without range; `steps` minimum 0; `deviceTs` `format: date-time` plus `pattern: "Z$"`; `progress` and `presence` require all three team keys. `play-draft.md` adds that W2 decides how the token handshake and `hello` meet, and that the mock answers 400 above 400 cells | `contracts/schemas/Play*.schema.json`, `contracts/play-draft.md` | Needed to write the drafts; to be shown at the workshop |
| 1 | WK1-1.a | Five lines added to Ionut's `contracts/README.md` (Layout and "Open for the workshop"), nothing else changed | `contracts/README.md` | Asked by the prompt |
| 1 | WK1-1.b | Tool schema values the task did not give: every `inputSchema` has `additionalProperties: false` (outputs allow extra fields); all inputs required except `region` and `status`; item fields of the four open outputs: `days` (`distance`, `speedPercentiles`, `jumps`, `accuracyProfile`, `priorSanctions`), `hexes` (`h3`, `timeShare`, `captures`, `visits`), `zones` (`zone`, `rules`), `proposals` (`proposalId`, `status`, `outcome`), all required; `status` in and out is a plain string (`propose_capture_hold` is auto-approved, so not always `PENDING`); `region` a plain string; `newValue` a number without bounds (the design says "bounded" without values); ID arrays without `minItems` or pattern; `modelScore` 0 to 1; `duplicateOf` string or null; descriptions written from §3.9 and §3.10 | `contracts/mcp/tools.json` | Needed to write the draft; field names need W4 at the workshop |
| 1 | WK1-2.a | Values the task did not give: `expo-location ~58.0.22`; dev dependencies `jest ^30.5.2`, `jest-expo ^58.0.14`, `@types/jest ^30.0.0`, `@testing-library/react-native`; `package.json` `name` stays `mobile`; the template's `ios` and `web` scripts and its `app.json` extras (`version 1.0.0`, `userInterfaceStyle light`, `ios.supportsTablet`, adaptive icon, `predictiveBackGestureEnabled false`, web favicon) stay; error texts of `config.ts`; `npm audit` warnings not acted on. The template also wrote `mobile/.claude/settings.json` (enables the `expo@claude-plugins-official` plugin), ignored by the root `.gitignore` and left in place | `mobile/**` | Template output and values needed to run |
| 1 | WK1-2.b | Values the task did not give: `app.json` plugin `expo-location` with `isAndroidBackgroundLocationEnabled` and `isIosBackgroundLocationEnabled` false; iOS usage text "CityConquest uses your location to show where you are on the map."; button colour `#1d4ed8`, padding 20, radius 8; the re-check on return uses `getForegroundPermissionsAsync` (never prompts) | `mobile/app.json`, `mobile/App.tsx`, `mobile/src/components/PermissionScreen.tsx` | Needed to build the screen |
| 1 | WK1-2.b | `watchPositionAsync` asks for `Accuracy.High`, brought forward from WK1-4. Without it Android uses a balanced provider, the GPS provider stays `ProviderRequest[OFF]` and the emulator's `geo fix` never reaches the app (measured with `dumpsys location`) | `mobile/src/screens/PlayScreen.tsx` | Found in the AVD check |
| 1 | WK1-2.b | In Expo Go, a grant made in the system settings after "Don't allow" is not seen by the app: with Android reporting `ACCESS_FINE_LOCATION` granted to `host.exp.exponent`, `getForegroundPermissionsAsync` returned `{"granted":false,"status":"denied","canAskAgain":true}` (probe log, since removed). Expo Go keeps its own per-project permission record. The re-check on return to the foreground runs; the move to `PlayScreen` after a settings grant can only be confirmed in a development or standalone build. The session cleared Expo Go's data on the AVD (`pm clear host.exp.exponent`) to test the granted path | none | Expo Go behaviour, not app code |
| 1 | WK1-2.b | Running Metro with `CI=1` turns off file watching: after a code change Metro must be restarted (`--clear`), or the AVD keeps the old bundle | none | Found in the AVD check |

## Decisions
The owner's answers only.
| Day | Decision | Reason |
|---|---|---|
| 1 | The design PDF sits at the repo root | Alex copied it there |
| 1 | The session installs the toolchain: Temurin JDK 25, GNU make, GitHub CLI, Docker Desktop, with winget | Alex: "Session installs all" |
| 1 | Week 1 is tested on the Android emulator only. The session creates a new AVD. Alex has an iPhone and a teammate has an Android phone; both are tested later | Alex: "this week just with the emulator. create a new adb device" |
| 1 | The real-phone walk moves to Week 2, next to the outdoor GPS test with W2 | Follows from the emulator-only week |
| 1 | Three subagents: `alex-mobile`, `alex-agent`, `alex-tests`. Alex left model and effort to the session: `alex-mobile` Sonnet 5.5 at medium effort, `alex-agent` Opus 5.5 at high effort, `alex-tests` Sonnet 5.5 at medium effort. Confirmed when Alex approves the prompt | Alex: "all 3 including the test one, but find the right model and effort for each". The agent work uses Spring AI 2.0 and the 2026-07-28 MCP spec, both new; the app and test tasks have settled values |
| 1 | The app talks to Alex's own mock this week: one Node script serving `WS /play` on 8082 and `GET /v1/hexes` on 8085. Alex drafts the frames (`hello`, `position`, `welcome`, `hexProgress`) and the hex list shape, as in the prompt's seam; they go into `contracts/` as drafts for the workshop | The W2 stub and the W4 canned endpoint have not landed, and W2 and W4 have no owner |
| 1 | Player ID and team come from app config (`EXPO_PUBLIC_PLAYER_ID`, `EXPO_PUBLIC_TEAM_ID`). No join screen in Week 1 | No plan row for W5 names a join screen |
| 1 | The capture ring is a panel over the map, on one screen | Alex picked the panel layout |
| 1 | `agent/` is a Spring Boot 4.1 and Spring AI 2.0 service on 8091. `agent-mock-mcp/` is a standalone Spring AI MCP server on 8090 with the design's 11 tools returning canned JSON. The 11 tool schemas are drafted in `contracts/mcp/` for the workshop with W4 | The mock can be run by hand in Weeks 2 and 3 |
| 1 | The agent uses Spring AI's OpenAI-compatible starter. No live LLM call this week; tests and runs use a canned `ChatModel` | All four providers of the design's chain offer OpenAI-compatible endpoints |
| 1 | `agent` and `agent-mock-mcp` join `docker-compose.yml` under the profile `w5`; plain `make up` is unchanged | The file is Ionut's; the other lanes keep their memory budget |
| 1 | A `mobile` job (typecheck and Jest) is added to `.github/workflows/build.yml` in Alex's PR; Ionut reviews it | CI builds only Maven folders today |
| 1 | Approved libraries beyond the stack: `react-native-svg` 15.x, `jest-expo`, `@testing-library/react-native`, `ws` 8.x, `expo-dev-client` (used only if Expo Go cannot show the map) | All MIT, last releases between 8 October and 12 November 2026 |
| 1 | Day budgets and order as in the prompt's "Plan coverage" (4.75 days). If the week runs late, the compose profile and the CI job (WK1-8.b, WK1-8.c) move to Week 2 first | Alex approved the table |
| 1 | Branches `w5/base`, `w5/contracts`, `w5/mobile`, `w5/agent`; `w5/base` holds `alex/` and the two plan files. PR order: base, contracts, mobile, agent. Alex merges | `main` is the team's |
| 1 | Week 1 failure states: permission refused shows a full screen with an "Open settings" button; a dropped socket shows "not connected" and retries every 5 s, positions are dropped; a failed hex fetch shows the map without colours and a "Retry" button; a bad frame is ignored and logged | Reconnect with jitter and the banner are Week 2 work |
| 1 | WSL is missing on this machine. The session carries on with the implementation here; everything that needs Docker (`make up`, the Testcontainers baseline, WK1-8.b, the compose part of WK1-last) is run later by Alex on another machine that has WSL | Alex: "continue with the implementation and i will resume the work on a different machine that has wsl" |
| 1 | AVD `cityconquest` is recreated on the android-35 image, because android-36.1 does not boot on this machine | Alex picked the recommendation |
| 1 | Of the Expo template's extra files, `mobile/AGENTS.md` is kept and `mobile/LICENSE` (Expo's MIT licence) is deleted | Alex: "keep agents.md only" |

## Blocked
| Since day | ID | Question | Recommendation | Waiting on |
|---|---|---|---|---|
| 1 | WK1-1.c | The contracts workshop and the v1 freeze (Alex's own; not an agent task) | Take the points listed in the prompt's WK1-1.c to the team | Alex, workshop |
| 1 | - | No week of the plan gives W5 a join screen (`POST /v1/players` exists in the ledger) | Add "join screen (handle, team)" to the W5 Week 2 row | Alex, team |
| 1 | - | The design says the WebSocket handshake carries the access token. The draft `hello` frame carries `playerId` instead | Keep `playerId` in `hello` while `AUTH=dev`; move to the token in the handshake with Keycloak in Week 2 | Workshop, with W2 |

## Hand-offs
What other lanes can use now: endpoints, topics, schemas, fixtures, scripts, env vars, builds.
| Day | Name | Where | Used by |
|---|---|---|---|
| 1 | `/play` frame drafts and the `GET /v1/hexes` response, not frozen | `contracts/play-draft.md`, `contracts/schemas/Play{Hello,Position,Welcome,HexProgress}.schema.json` (branch `w5/contracts`) | W2, W4 |
| 1 | MCP tool schema drafts (11 tools), not frozen | `contracts/mcp/tools.json` (branch `w5/contracts`) | W4 |
