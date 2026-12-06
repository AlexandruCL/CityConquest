# Week 4: what Alex runs and checks

Everything left for Alex after the Week 4 build (6 December 2026), with the exact commands. Run the commands in Git Bash from `D:\CityConquest` unless a step says otherwise.

## 1. Merge order

Merge in this order. After each merge, the next branch needs a rebase on `main` (they all add rows to `alex/GLOSSARY.md`; #38 and #39 both change `docker-compose.yml` and the agent's `RuleLoop.java`). Ask Claude to do the rebase if it does not go through cleanly.

1. #37: W1 and W2 items (ledger proposal types, match start and stop, case hexes, the revert alert)
2. #38: agent (live capture holds, reply schema fix, demo fallback, demo script)
3. #39: W4 (console recap and Agent views, proposal fields, zone overrides, final report, walkthrough)
4. #40: mobile (trace on the handshake, clearer app texts, phone setup)
5. #41: `alex/docs` for Week 4

Before merging, tell Ionut and Abud what changed in `ledger/`, `gateway/` and `fairplay/`; each file is listed under Changes in `alex/GLOSSARY.md`, section "Week 4: W1 and W2 items".

## 2. Tunnels and where their addresses appear

One command opens all four quick tunnels (ledger 8081, gateway 8082, query 8085, and Expo's Metro server 8088 for the iPhone):

```bash
sh alex/demo/tunnels.sh
```

The script waits until cloudflared reports each address, then prints them and writes them to `mobile/.env.demo`. Example of what it prints:

```
Tunnels (also in mobile/.env.demo; logs in /tmp/cc-tunnels):
  ledger   https://wool-para-main-consulting.trycloudflare.com
  gateway  wss://explained-xhtml-agency-fig.trycloudflare.com/play
  query    https://missouri-matt-hundred-networking.trycloudflare.com
  metro    https://carries-accurately-tex-voluntary.trycloudflare.com   (Expo Go on mobile data)
```

Where else the address shows: if you run `cloudflared tunnel --url http://localhost:8081` by hand, it prints a box a few seconds after start, "Your quick Tunnel has been created! Visit it at (it may take some time to be reachable): https://<four-words>.trycloudflare.com". The same line is in the script's logs, `/tmp/cc-tunnels/<port>.log` (Git Bash's `/tmp`).

Rules: the addresses change at every start, so build the APK after the tunnels are up and rebuild it if you restart them. The tunnels stay up while the script's window is open; Ctrl+C there, or `taskkill //IM cloudflared.exe //F`, closes them. Check from a phone on mobile data (Wi-Fi off) that `<ledger address>/actuator/health` answers `{"status":"UP",...}`.

## 3. The Android APK

Build it from `D:\CityConquest` (the worktree's longer path broke the native build: "Filename longer than 260 characters"). With the tunnels up:

```bash
cd /d/CityConquest
git switch w5/week-4-mobile        # or: git switch main && git pull, once #40 is merged
cd mobile
npm ci                             # only if node_modules is older than the branch
set -a; . ./.env.demo; set +a
cd android && ./gradlew assembleRelease -PreactNativeArchitectures=arm64-v8a
```

The APK is `mobile/android/app/build/outputs/apk/release/app-release.apk`. Install it with `adb install -r app/build/outputs/apk/release/app-release.apk` (phone on USB, USB debugging on) or copy the file to the phone and open it. For campus Wi-Fi instead of tunnels, write the laptop's LAN address into `mobile/.env.demo` (route 1 of `alex/demo/phone-setup.md`) and build the same way.

`mobile/.env.demo` is ignored by git only once #40 is merged; until then do not commit it.

## 4. The iPhone on mobile data (fourth tunnel)

With the tunnels up, in a second Git Bash window:

```bash
cd /d/CityConquest/mobile
set -a; . ./.env.demo; set +a
EXPO_PACKAGER_PROXY_URL=<metro address from step 2> npx expo start --port 8088
```

`EXPO_PACKAGER_PROXY_URL` makes Metro give Expo Go the tunnel's address instead of the laptop's. Metro runs on 8088 because the ledger already uses 8081. Open the app in Expo Go by scanning the QR code; if that fails, type `exps://<metro address without https://>` in Expo Go. Checked on the laptop on 6 December: through the tunnel Metro serves the manifest (its bundle address is the tunnel's `https://` address) and the 5.9 MB bundle with the three service addresses in it. Not checked: an iPhone actually opening it.

## 5. OpenAPI and AsyncAPI lint (WK4-9)

The check is Redocly's linter on every contract file. It downloads `@redocly/cli` from npm the first time (Claude's session was not allowed to download it):

```bash
cd /d/CityConquest
for f in contracts/openapi/*.yaml contracts/asyncapi/*.yaml; do
  echo "== $f"; npx -y @redocly/cli@latest lint "$f"
done 2>&1 | tee lint.txt
grep -E "^== |error|warning" lint.txt
```

Run it after #37 to #39 are merged, so it sees the Week 4 versions. What to do with the result: errors in `agent.yaml`, `query.yaml`, `arena-query.yaml`, `ledger.yaml` (the parts Alex wrote: proposal types, matches) and `play.yaml` (`CAPTURE_REVERTED`) are Alex's; give the output to Claude to fix. Errors elsewhere go to their owner in `contracts/README.md`: W2 for `play.yaml`'s other parts and the missing `fairplay.yaml` and gateway REST file, W3 for `engine.yaml`, W1 for the rest of `ledger.yaml`. Paste the summary line of each file into the WK4-9 row of `alex/GLOSSARY.md`. Delete `lint.txt` afterwards.

## 6. Click-throughs

Claude had no browser, so these were checked by tests and by calling every endpoint through the console's own proxy, not by clicking. Do them once on the full stack with the seeded night loaded (`alex/docs/city_conquest_demo_run.md`, part 5). Each line: what to click, what you should see.

**Console, http://localhost:5173**

1. Top right, Moderator access, token `dev-moderator`, Connect. The sidebar footer turns to "Connected".
2. **Agent**: the empty state says "No run yet…". Pick a UTC day with cases and click Dry run: the text "Running the agent on <day>…" appears, then the summary line (for example "51 cases, 6 proposals, 5 unclear, 0 skipped"), the Clusters table, Proposals, Skipped and Model calls; open one "Reply". Click Load saved run: "Saved live run run_38f21ffa-…, day 2026-12-05, COMPLETED" and its tables. Stop the agent (`docker compose stop agent`), click Dry run: a red error line; start it again (`docker compose --profile w5 up -d agent`).
3. **Match recap**: day 2026-12-05, Show recap: standings per team (points and hexes held), top players, the most contested hex, approvals by type. Pick 2025-01-01: "No captures on this day.", "No hex changed owner on this day.", "No proposal was approved on this day."
4. **Moderation**, Proposals tab, status All: each row shows the type in bold, the id, "Created …", the rationale and a Details cell: "SUSPEND_24H for night_0001, …", "Pattern TRANSIT_PASSENGER", "Hold night_0001 for 10 min", "TELEPORT accuracyGateM to 30 in old_town", "Mask 30 hexes, reason TRANSIT", "Weight 0.5 on 30 hexes until …" (the night of 5 December gave 30 each, the cap). Click a case id in Evidence: the Case evidence box opens. On a PENDING row click Approve: "Decision submitted to the ledger…", and after a moment the row shows APPLIED.
5. **Moderation**, Suspicion cases: change the day, Apply filters, click a case: evidence with feature summary.
6. **Operations**, Dead letters: rows from `*.dlt` topics (for example `presence.pings.v1.cc-fairplay.dlt`); open Payload.
7. **Operations**, Match control: sign out, sign in with `dev-admin`. Match ID `demo-1`, Start match: "Match demo-1 is running since …". Start match again: a message that the id exists already. Stop match: "Match demo-1 stopped at …". Signed in as `dev-moderator`: the start is refused.
8. **Live map**: after approving a mask and a weight, a masked hex is drawn grey; click it and the details say State "Masked"; a reweighted hex's details say Weight 0.5.
9. Narrow the browser to phone width: the sidebar becomes a 3-by-2 grid of buttons and the tables scroll sideways. Tab through one view with the keyboard: every button gets a visible focus ring.

**Slides**, https://docs.google.com/presentation/d/1TECJt-6_l12-7bhBrWdEj1tEEc5YiYJzDKjCgBbmDaU/edit: open in presentation mode and check each of the 5 slides for text that runs out of its box or overlaps (the build checked sizes, nobody has looked at them rendered yet).

## 7. Phone checks (WK4-13)

- **WK4-13.a** Real-phone walk: walking into a hex fills the ring (`alex/week_2/phone-tests.md`).
- **WK4-13.b** Outdoor GPS test with Abud: note the distance at which the hex changes and the accuracy the phone reports, in `alex/GLOSSARY.md`.
- **WK4-13.c** Both phones join on campus Wi-Fi and on mobile data.
- The phone's trace in the gateway: after the phone sent a few positions, `docker compose logs presence-gateway | grep <first 8 hex digits of a trace>`, or open a position on `presence.pings.v1` in Redpanda Console and read its `traceparent` header.
- **WK4-6.c**: look at the app and write the redesign changes you want; Claude builds them.
- **WK4-13.d** After the freeze: two full rehearsals with `alex/demo/demo-script.md`, the compliance matrix check (`alex/w4/final-report.md`), the fix list.

## 8. Clean-up

- Delete the stray logs `D:\m.log` and `D:\a.log` (Claude's, harmless).
- `docker compose --profile w2 --profile w3 --profile w4 --profile w5 down` when you are done for the day; `make down-bots` first if bots run.
