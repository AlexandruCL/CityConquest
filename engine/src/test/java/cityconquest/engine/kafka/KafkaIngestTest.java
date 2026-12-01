package cityconquest.engine.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/** Positions start only after the start-up read of owners and events (or its timeout). */
class KafkaIngestTest {

    @Test
    void positionsStartOnlyOnceTheStartUpReadHasReachedTheEnd() throws Exception {
        CompletableFuture<Void> caughtUp = new CompletableFuture<>();
        AtomicInteger started = new AtomicInteger();
        CompletableFuture<Void> pings = KafkaIngest.afterBootstrap(caughtUp, Duration.ofSeconds(30), started::incrementAndGet);

        Thread.sleep(300);
        assertThat(started.get()).isZero();
        assertThat(pings).isNotDone();

        caughtUp.complete(null);
        pings.get(5, TimeUnit.SECONDS);
        assertThat(started.get()).isEqualTo(1);
    }

    @Test
    void positionsStartAnywayAfterTheTimeout() throws Exception {
        CompletableFuture<Void> caughtUp = new CompletableFuture<>();
        AtomicInteger started = new AtomicInteger();
        KafkaIngest.afterBootstrap(caughtUp, Duration.ofMillis(100), started::incrementAndGet).get(5, TimeUnit.SECONDS);
        assertThat(started.get()).isEqualTo(1);
        assertThat(caughtUp).as("the reader can still complete its own future later").isNotDone();
        caughtUp.complete(null);
        Thread.sleep(100);
        assertThat(started.get()).as("started once").isEqualTo(1);
    }
}
