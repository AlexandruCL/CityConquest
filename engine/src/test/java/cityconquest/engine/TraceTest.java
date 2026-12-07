package cityconquest.engine;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TraceTest {
    static final String PING = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void aChildKeepsTheTraceAndFlagsWithANewSpan() {
        String child = Trace.child(PING);
        assertThat(child).matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01").isNotEqualTo(PING);
        assertThat(Trace.valid(child)).isTrue();
        assertThat(Trace.traceId(child)).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(Trace.child("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00")).endsWith("-00");
    }

    @Test
    void withoutAValidParentAChildStartsANewSampledTrace() {
        for (String bad : new String[] {null, "", "garbage", "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                "00-00000000000000000000000000000000-00f067aa0ba902b7-01", "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01"}) {
            String t = Trace.child(bad);
            assertThat(Trace.valid(t)).as(String.valueOf(bad)).isTrue();
            assertThat(t).endsWith("-01");
        }
        assertThat(Trace.traceId("garbage")).isNull();
    }
}
