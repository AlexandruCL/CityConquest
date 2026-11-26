// Expo inlines EXPO_PUBLIC_* only for literal property access, so each key is read by name.
function need(key: string, value: string | undefined): string {
  if (!value) throw new Error(`Missing app config: ${key}`);
  return value;
}

export const config: { gatewayWsUrl: string; queryUrl: string; ledgerUrl: string } = {
  gatewayWsUrl: need('EXPO_PUBLIC_GATEWAY_WS_URL', process.env.EXPO_PUBLIC_GATEWAY_WS_URL),
  queryUrl: need('EXPO_PUBLIC_QUERY_URL', process.env.EXPO_PUBLIC_QUERY_URL),
  ledgerUrl: need('EXPO_PUBLIC_LEDGER_URL', process.env.EXPO_PUBLIC_LEDGER_URL),
};
