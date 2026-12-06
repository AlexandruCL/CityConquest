# Phone setup for the demo

Two routes: campus Wi-Fi (the laptop's LAN address) and mobile data (Cloudflare quick tunnels). The Android phone runs a release APK built on the laptop; the iPhone runs the app in Expo Go. Neither build holds a secret: the app config is three service URLs.

## Route 1: campus Wi-Fi

1. Start the stack with the LAN override, which opens the ledger (8081), gateway (8082) and query service (8085) to the network. Use it on a trusted network only:
   `docker compose -f docker-compose.yml -f docker-compose.lan.yml --profile w2 --profile w3 --profile w4 --profile w5 up -d --wait`
2. Find the laptop's address on the campus network with `ipconfig` (the Wi-Fi adapter's IPv4 address), here `<ip>`.
3. Write `mobile/.env.demo`:
   ```
   EXPO_PUBLIC_GATEWAY_WS_URL=ws://<ip>:8082/play
   EXPO_PUBLIC_QUERY_URL=http://<ip>:8085
   EXPO_PUBLIC_LEDGER_URL=http://<ip>:8081
   ```
4. Android: build and install the APK (below), open it, join.
5. iPhone: from `mobile/`, with the same three variables in the shell, `npx expo start --port 8088` (Metro's default 8081 is the ledger's port); scan the QR code with the camera, open in Expo Go, join. The iPhone and the laptop must be on the same Wi-Fi.

A campus network that isolates clients from each other blocks this route: use route 2.

## Route 2: mobile data

1. Start the stack as usual (`make up` and the profiles); the ports stay on 127.0.0.1.
2. `sh alex/demo/tunnels.sh` opens four Cloudflare quick tunnels (ledger 8081, gateway 8082, query 8085, Expo's Metro server 8088), writes their addresses into `mobile/.env.demo` (the gateway's as `wss://`) and prints them with the commands below. cloudflared also prints each address itself, in a box: "Your quick Tunnel has been created! Visit it at …: https://<four-words>.trycloudflare.com"; the script keeps those logs in `/tmp/cc-tunnels/`.
3. Check from outside the Wi-Fi (a phone on mobile data, browser): `https://<ledger tunnel>/actuator/health` answers `{"status":"UP"...}`.
4. Build the APK only now (below): quick-tunnel addresses change at every start, so an APK built before the tunnels points nowhere.
5. iPhone: in a second window, `cd mobile`, load `.env.demo` into the shell (`set -a; . ./.env.demo; set +a`), then `EXPO_PACKAGER_PROXY_URL=<metro tunnel> npx expo start --port 8088`. The variable makes Metro hand Expo Go the tunnel's address. Scan the QR code in Expo Go; if it does not open, type `exps://<metro tunnel without https://>`. Checked on the laptop: the manifest and the 5.9 MB bundle come through the tunnel; an iPhone opening it is Alex's check.

## The Android release APK

`mobile/android/` is generated (gitignored). Build from `D:\CityConquest`: a longer path such as a worktree's breaks the native build ("Filename longer than 260 characters"). In a fresh checkout, generate it once with `npx expo prebuild --platform android`; the release build is signed with the debug keystore, which is enough to install it from a file.

```
cd mobile
set -a; . ./.env.demo; set +a
cd android && ./gradlew assembleRelease -PreactNativeArchitectures=arm64-v8a
```

The APK is `mobile/android/app/build/outputs/apk/release/app-release.apk`. Copy it to the phone (USB, `adb install -r app-release.apk`, or any file transfer) and install it; Android asks to allow installs from that source once. The APK stays out of git (`mobile/android/` is ignored).

## Before each run

- Location permission "While using the app", precise location on.
- Battery saver off (it slows GPS).
- One phone per team; check on the console's Live map that both players appear after the first steps.
