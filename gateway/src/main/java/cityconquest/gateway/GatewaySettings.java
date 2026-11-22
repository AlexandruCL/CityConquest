package cityconquest.gateway;

import java.util.Map;

/** Settings from the environment; every value has a default for local runs. */
public record GatewaySettings(int port, String kafkaBootstrap, String ledgerUrl, double ratePerSecond, double rateBurst,
                              Hysteresis.Settings hysteresis, boolean stubEcho, int instances) {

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
                Boolean.parseBoolean(env.getOrDefault("GATEWAY_STUB_ECHO", "true")),
                Integer.parseInt(env.getOrDefault("GATEWAY_INSTANCES",
                        String.valueOf(Math.max(1, Runtime.getRuntime().availableProcessors())))));
    }
}
