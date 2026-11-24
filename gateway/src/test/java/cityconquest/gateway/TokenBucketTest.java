package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class TokenBucketTest {
    final AtomicLong now = new AtomicLong();
    final TokenBucket bucket = new TokenBucket(1, 5, now::get);

    int take(int n) {
        int ok = 0;
        for (int i = 0; i < n; i++) if (bucket.tryTake()) ok++;
        return ok;
    }

    @Test
    void aFloodGetsTheBurstThenNothing() {
        assertThat(take(100)).isEqualTo(5);
    }

    @Test
    void refillsAtTheRateUpToTheBurst() {
        take(5);
        now.addAndGet(2_500_000_000L);
        assertThat(take(10)).isEqualTo(2);
        now.addAndGet(60_000_000_000L);
        assertThat(take(10)).isEqualTo(5);
    }

    @Test
    void aPhoneSendingEveryTwoSecondsIsNeverLimited() {
        for (int i = 0; i < 1000; i++) {
            assertThat(bucket.tryTake()).isTrue();
            now.addAndGet(2_000_000_000L);
        }
    }
}
