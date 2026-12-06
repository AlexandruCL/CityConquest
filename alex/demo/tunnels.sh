#!/usr/bin/env bash
# Demo on mobile data: opens four Cloudflare quick tunnels (ledger 8081, gateway 8082, query 8085, Expo's Metro 8088),
# writes mobile/.env.demo with their addresses and prints the APK and Expo Go commands.
# Run from Git Bash: sh alex/demo/tunnels.sh. The tunnels run until you close this window or run
# taskkill //IM cloudflared.exe //F. Quick-tunnel addresses change at every start: rebuild the APK each time.
set -eu
cd "$(dirname "$0")/../.."

CF=cloudflared
command -v "$CF" >/dev/null 2>&1 || CF="/c/Program Files (x86)/cloudflared/cloudflared.exe"
[ -x "$CF" ] || command -v "$CF" >/dev/null 2>&1 || { echo "cloudflared not found; install it with winget install --id Cloudflare.cloudflared" >&2; exit 1; }

LOGS="${TMPDIR:-/tmp}/cc-tunnels"
mkdir -p "$LOGS"
for port in 8081 8082 8085 8088; do
  : > "$LOGS/$port.log"
  "$CF" tunnel --url "http://localhost:$port" > "$LOGS/$port.log" 2>&1 &
done

# cloudflared prints the address in a box: "Your quick Tunnel has been created! Visit it at ...: https://<name>.trycloudflare.com"
url() {
  for _ in $(seq 1 60); do
    u=$(grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' "$LOGS/$1.log" | head -1 || true)
    [ -n "$u" ] && { echo "$u"; return; }
    sleep 1
  done
  echo "the tunnel for port $1 did not start; see $LOGS/$1.log" >&2
  exit 1
}
LEDGER=$(url 8081)
GATEWAY=$(url 8082)
QUERY=$(url 8085)
METRO=$(url 8088)

cat > mobile/.env.demo <<EOF
EXPO_PUBLIC_GATEWAY_WS_URL=wss://${GATEWAY#https://}/play
EXPO_PUBLIC_QUERY_URL=$QUERY
EXPO_PUBLIC_LEDGER_URL=$LEDGER
EOF

cat <<EOF

Tunnels (also in mobile/.env.demo; logs in $LOGS):
  ledger   $LEDGER
  gateway  wss://${GATEWAY#https://}/play
  query    $QUERY
  metro    $METRO   (Expo Go on mobile data)

Check from a phone on mobile data: $LEDGER/actuator/health answers {"status":"UP",...}

Android APK (from D:\\CityConquest, which has the short path the native build needs):
  cd mobile && set -a && . ./.env.demo && set +a && cd android && ./gradlew assembleRelease -PreactNativeArchitectures=arm64-v8a
  APK: mobile/android/app/build/outputs/apk/release/app-release.apk

iPhone in Expo Go (second Git Bash window):
  cd mobile && set -a && . ./.env.demo && set +a && EXPO_PACKAGER_PROXY_URL=$METRO npx expo start --port 8088
  In Expo Go, scan the QR code; if it does not open, type the address exps://${METRO#https://}

Press Ctrl+C to close the tunnels.
EOF
wait
