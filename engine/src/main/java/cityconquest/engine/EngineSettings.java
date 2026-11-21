package cityconquest.engine;

import java.time.Duration;

import cityconquest.engine.hex.Rules;
import com.typesafe.config.Config;

/** The {@code engine} block of application.conf; every value has an environment override there. */
public record EngineSettings(String kafkaBootstrap, String pingsOffsetReset, int httpPort, Duration tickInterval, Rules rules) {

    public static EngineSettings from(Config root) {
        Config c = root.getConfig("engine");
        return new EngineSettings(
                c.getString("kafka.bootstrap"),
                c.getString("kafka.pings-offset-reset"),
                c.getInt("http.port"),
                c.getDuration("tick-interval"),
                Rules.from(c.getConfig("rules")));
    }
}
