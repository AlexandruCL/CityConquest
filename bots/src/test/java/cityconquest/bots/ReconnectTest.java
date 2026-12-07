package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Random;

import org.junit.jupiter.api.Test;

class ReconnectTest {

    @Test
    void theFirstWaitIsOneToTwoSecondsAndTheWindowGrowsHalfASecondPerFailureUpToThirty() {
        Random random = new Random(7);
        for (int i = 0; i < 1000; i++) {
            Reconnect r = new Reconnect(random);
            assertThat(r.next()).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(2));
            r.next();
            r.next();
            r.next();
            assertThat(r.next()).as("fifth failure: n = 4").isBetween(Duration.ofSeconds(1), Duration.ofSeconds(4));
            for (int n = 5; n < 100; n++) r.next();
            assertThat(r.next()).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(30));
        }
        Reconnect high = new Reconnect(new Random(0) {
            @Override
            public double nextDouble() {
                return 0.999999;
            }
        });
        for (int n = 0; n < 4; n++) high.next();
        assertThat(high.next().toMillis()).isEqualTo(4000);
        for (int n = 5; n < 200; n++) high.next();
        assertThat(high.next().toMillis()).as("capped").isEqualTo(30000);
    }

    @Test
    void aWelcomeStartsTheWindowAgain() {
        Reconnect r = new Reconnect(new Random(0) {
            @Override
            public double nextDouble() {
                return 0.999999;
            }
        });
        for (int n = 0; n < 40; n++) r.next();
        r.connected();
        assertThat(r.next().toMillis()).isEqualTo(2000);
    }
}
