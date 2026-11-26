# Phone tests for Week 2 (WK2-11)

These checks need real phones and real GPS, so the emulator could not cover them. Write each result in `alex/GLOSSARY.md` (Done for a pass, Changes for anything odd), with the phone model and the date.

Phones: Alex's iPhone and the teammate's Android phone. Both on the same Wi-Fi as the laptop.

## Before you start

1. Start Docker Desktop. Make sure no other project holds ports 8081, 8082, 8085 or 8086 (`netstat -ano | findstr LISTENING`).
2. `make up`
3. `docker compose -f docker-compose.yml -f docker-compose.lan.yml --profile w2 --profile w3 --profile w4 up -d --wait`. This opens the ledger (8081), gateway (8082) and query service (8085) to the Wi-Fi. Use it on a trusted network only.
4. Find the laptop's LAN address with `ipconfig` (the Wi-Fi adapter's IPv4 address).
5. Write `mobile/.env` with that address:
   ```
   EXPO_PUBLIC_GATEWAY_WS_URL=ws://<ip>:8082/play
   EXPO_PUBLIC_QUERY_URL=http://<ip>:8085
   EXPO_PUBLIC_LEDGER_URL=http://<ip>:8081
   ```
6. `cd mobile && npx expo start --port 8086`. Allow the Windows firewall prompt for private networks.
7. Open the project in Expo Go on each phone (scan the QR code).

When you finish, put `mobile/.env` back to the emulator values (`10.0.2.2`) and run plain `make up` again so the ports go back to `127.0.0.1`.

## WK2-11.a: the walk (Alex, both phones)

For each phone:

1. **Join.** Use a new handle on each phone and pick a team. The Map tab opens. Force-close and reopen the app: the join screen does not come back.
2. **Location.** Allow location. The dot sits where you are, and the label says "connected".
3. **Walk into a hex.** Walk until you cross into the next cell. The thick border moves to the new cell after about 15 m inside it (two positions in a row, the gateway's hysteresis). Stand still: the ring fills.
4. **Map follow.** The map keeps the dot on screen while you walk. Drag the map: "Re-centre" appears and the map stops following. Tap it: the map jumps back to you.
5. **Steps.** Walk 20 or 30 steps. On the iPhone, iOS asks for motion access the first time. "Step counter off" should not show while the sensor works. To confirm steps reach the gateway, read the last pings:
   `docker compose exec redpanda rpk topic consume presence.pings.v1 -o -5 -n 5`
   and check that `steps` is above 0 on some of them.
6. **Airplane mode.** Turn it on for 20 seconds. The red banner "Disconnected. Reconnecting…" shows within about 3 seconds, and the cell colours stay. Turn it off: the banner goes within 30 seconds. Run the consume command above: `deviceSeq` keeps rising after the gap.
7. **Restart.** Force-close and reopen the app. Run the consume command: `deviceSeq` carries on above the last value and does not restart at 1.
8. **Team and Profile.** The Team tab shows the three teams (or "No points yet" while W1's team points have not landed) and your top hexes. The Profile tab shows your handle, team, rank and "Sanctions and warnings: None".

Not tested on a phone yet, and worth watching:

- The 50 m location fix (`distanceInterval: 0`). On the emulator, small moves never reached the app before it. On a phone, the dot and the ring should react to every few metres of walking.
- The safety overlay. It shows above 20 km/h. A short bike ride or a car passenger seat is the only honest test. Do not test it while driving.
- iOS reports speed as -1 when it has none. The overlay then computes speed from the fixes, which was checked on the emulator only.

## WK2-11.b: the outdoor GPS test (Alex with Abud)

Same setup as above, outdoors on campus, with Abud tuning the gateway's hysteresis (risk 6 in the plan).

1. Walk across three or four cell borders at a normal pace, then back.
2. At each border, note how far past it the cell changed. The target is about 15 m after two positions, per Abud's decision 6.
3. Note the accuracy each phone reports. It is in the pings as `accuracyM` (consume command above).
4. Note any cell that flips back and forth while you stand near a border.

Write the distances, the accuracies and any flicker in the glossary. Abud needs them to decide whether the hysteresis values stay.
