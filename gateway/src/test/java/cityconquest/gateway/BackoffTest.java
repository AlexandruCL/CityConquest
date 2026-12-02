package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class BackoffTest {
    final List<Long> slept = new ArrayList<>();
    final Backoff backoff = new Backoff(slept::add);

    @Test
    void aPoisonRecordIsTriedAfter1And2And4SecondsThenGivenUp() throws Exception {
        int[] tries = {0};
        RuntimeException failed = backoff.run(() -> {
            tries[0]++;
            throw new IllegalStateException("poison");
        });
        assertThat(tries[0]).isEqualTo(4);
        assertThat(slept).containsExactly(1000L, 2000L, 4000L);
        assertThat(failed).hasMessage("poison");
    }

    @Test
    void aPassingRetryStopsTheBackoff() throws Exception {
        int[] tries = {0};
        assertThat(backoff.run(() -> {
            if (++tries[0] < 3) throw new IllegalStateException("not yet");
        })).isNull();
        assertThat(slept).containsExactly(1000L, 2000L);
    }
}
