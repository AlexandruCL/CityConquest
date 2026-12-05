package cityconquest.gateway;

import java.util.Map;

/** Settings from the environment; every value has a default for local runs. */
public record GatewaySettings(int port, String kafkaBootstrap, String ledgerUrl, double ratePerSecond, double rateBurst,
                              Hysteresis.Settings hysteresis, boolean stubEcho, int instances, int fanoutRing,
                              int writeQueueBytes, Auth auth, double admissionPerSecond) {

    /** {@code AUTH=dev}: the player is who {@code hello} says. {@code AUTH=oidc}: the handshake's Keycloak token. */
    public record Auth(String mode, String issuer, String jwkSetUri) {
        public static final Auth DEV = new Auth("dev", "", "");

        public boolean oidc() {
            return mode.equals("oidc");
        }
    }

    public static GatewaySettings fromEnv(Map<String, String> env) {
        return new GatewaySettings(
                Integer.parseInt(env.getOrDefault("GATEWAY_PORT", "8082")),
                env.getOrDefault("KAFKA_BOOTSTRAP", "127.0.0.1:19092"),
                env.getOrDefault("LEDGER_URL", ""),
                Double.parseDouble(env.getOrDefault("GATEWAY_RATE_PER_S", "1")),
                Double.parseDouble(env.getOrDefault("GATEWAY_RATE_BURST", "5")),
                new Hysteresis.Settings(
                        Double.parseDouble(env.getOrDefault("GATEWAY_HYSTERESIS_M", "15")),
                        Integer.parseInt(env.getOrDefault("GATEWAY_HYSTERESIS_FIXES", "2"))),
                Boolean.parseBoolean(env.getOrDefault("GATEWAY_STUB_ECHO", "false")),
                Integer.parseInt(env.getOrDefault("GATEWAY_INSTANCES",
                        String.valueOf(Math.max(1, Runtime.getRuntime().availableProcessors())))),
                Integer.parseInt(env.getOrDefault("GATEWAY_FANOUT_RING", "1")),
                Integer.parseInt(env.getOrDefault("GATEWAY_WRITE_QUEUE_BYTES", "32768")),
                auth(env),
                Double.parseDouble(env.getOrDefault("GATEWAY_ADMISSION_PER_S", "200")));
    }

    static Auth auth(Map<String, String> env) {
        String mode = env.getOrDefault("AUTH", "dev");
        if (!mode.equals("dev") && !mode.equals("oidc")) throw new IllegalArgumentException("AUTH must be dev or oidc");
        if (mode.equals("dev")) return Auth.DEV;
        String issuer = env.getOrDefault("OIDC_ISSUER", "");
        String jwks = env.getOrDefault("OIDC_JWK_SET_URI", "");
        if (issuer.isBlank() || jwks.isBlank()) throw new IllegalArgumentException("AUTH=oidc needs OIDC_ISSUER and OIDC_JWK_SET_URI");
        return new Auth(mode, issuer, jwks);
    }
}
