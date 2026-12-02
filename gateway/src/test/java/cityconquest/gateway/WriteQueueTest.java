package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WriteQueueTest {
    final WriteQueue q = new WriteQueue();

    @Test
    void aNewerFrameForTheSameHexReplacesTheWaitingOne() {
        assertThat(q.offer("p:a", "a1")).isFalse();
        assertThat(q.offer("p:b", "b1")).isFalse();
        assertThat(q.offer("p:a", "a2")).isTrue();
        assertThat(q.size()).isEqualTo(2);
        assertThat(q.poll()).isEqualTo("a2");
        assertThat(q.poll()).isEqualTo("b1");
        assertThat(q.poll()).isNull();
    }

    @Test
    void aFloodForSevenHexesNeverHoldsMoreThanSeven() {
        for (int i = 0; i < 100_000; i++) q.offer("p:" + (i % 7), "frame " + i);
        assertThat(q.size()).isEqualTo(7);
        assertThat(q.poll()).isEqualTo("frame 99995"); // hex 0's latest
    }
}
