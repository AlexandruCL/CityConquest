package cityconquest.engine;

import java.time.Duration;

import cityconquest.engine.hex.Rules;
import com.typesafe.config.Config;

/**
 * The {@code engine} block of application.conf; every value has an environment override there.
 *
 * @param bootstrapTimeout longest wait for the start-up read of hex.owners.v1 and game.events.v1 before positions start
 * @param passivateAfter   idle time after which a hex actor stops (design §3.2: 5 minutes); zero never
 */
public record EngineSettings(String kafkaBootstrap, String pingsOffsetReset, int httpPort, Duration tickInterval,
                             Duration bootstrapTimeout, Duration passivateAfter, Rules rules) {

    public static EngineSettings from(Config root) {
        Config c = root.getConfig("engine");
        return new EngineSettings(
                c.getString("kafka.bootstrap"),
                c.getString("kafka.pings-offset-reset"),
                c.getInt("http.port"),
                c.getDuration("tick-interval"),
                c.getDuration("bootstrap-timeout"),
                c.getDuration("passivate-after"),
                Rules.from(c.getConfig("rules")));
    }
}
