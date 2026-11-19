package cityconquest.query;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class ConsoleStreamTest {
    @Test
    void connectsWithRefreshAndDeliversChanges() {
        var stream = new ConsoleStream();
        StepVerifier.create(stream.stream())
                .expectNextMatches(event -> "refresh".equals(event.event()))
                .then(() -> stream.publish(change("owner", "cell")))
                .expectNextMatches(event -> "hexes".equals(event.event()) && "cell".equals(event.data().get("id")))
                .thenCancel().verify(Duration.ofSeconds(2));
        StepVerifier.create(stream.stream().take(1))
                .expectNextMatches(event -> "refresh".equals(event.event()))
                .verifyComplete();
    }

    @Test
    void slowSubscriberCanResumeWithoutAnUnboundedBacklog() {
        var stream = new ConsoleStream();
        StepVerifier.create(stream.stream(), 0)
                .then(() -> {
                    for (int i = 0; i < 10_000; i++) stream.publish(change("case", Integer.toString(i)));
                })
                .thenRequest(1).expectNextMatches(event -> event.event().equals("cases") || event.event().equals("refresh"))
                .thenCancel().verify(Duration.ofSeconds(2));
    }

    private ArenaEvent change(String kind, String id) {
        return new ArenaEvent(kind, id, id, 0, Instant.EPOCH, null,
                null, false, false);
    }
}
