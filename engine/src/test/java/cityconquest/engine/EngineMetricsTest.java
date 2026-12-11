package cityconquest.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class EngineMetricsTest {
    /** A sample line of the Prometheus text format: name, optional labels, a number. */
    private static final Pattern SAMPLE =
            Pattern.compile("^[a-zA-Z_:][a-zA-Z0-9_:]*(\\{[a-zA-Z_][a-zA-Z0-9_]*=\"[^\"]*\"(,[a-zA-Z_][a-zA-Z0-9_]*=\"[^\"]*\")*})? "
                    + "(-?[0-9.]+(e[-+]?[0-9]+)?|\\+Inf|NaN)$");

    @Test
    void theHotHexIsTheOneWithTheMostPlayersAndHasItsOwnTickP99() {
        EngineMetrics m = new EngineMetrics();
        for (int i = 0; i < 100; i++) {
            m.onTick("891e1928ecfffff", 400, 5_000_000);  // 5 ms
            m.onTick("891e1928ed3ffff", 4, 100_000);      // 0.1 ms
        }
        m.onTick("891e1928ecfffff", 400, 12_000_000);
        EngineMetrics.HotHex hot = m.hotHex();
        assertThat(hot.h3()).isEqualTo("891e1928ecfffff");
        assertThat(hot.present()).isEqualTo(400);
        assertThat(hot.tickP99Ms()).isEqualTo(5.0);

        m.forgetHex("891e1928ecfffff");
        assertThat(m.hotHex().h3()).isEqualTo("891e1928ed3ffff");
        assertThat(m.prometheus()).contains("zone_engine_hot_hex_present{h3=\"891e1928ed3ffff\"} 4\n")
                .contains("zone_engine_ticks_total 201\n");
    }

    @Test
    void thePingLagIsAHistogramInSecondsWithItsP95() {
        EngineMetrics m = new EngineMetrics();
        for (int i = 1; i <= 100; i++) m.pingLag(i * 40L); // 40 ms .. 4 s
        assertThat(m.pingLagP95Ms()).isEqualTo(3800);
        String text = m.prometheus();
        assertThat(text).contains("zone_engine_ping_lag_seconds_bucket{le=\"0.05\"} 1\n")
                .contains("zone_engine_ping_lag_seconds_bucket{le=\"3\"} 75\n")
                .contains("zone_engine_ping_lag_seconds_bucket{le=\"+Inf\"} 100\n")
                .contains("zone_engine_ping_lag_seconds_count 100\n")
                .contains("zone_engine_ping_lag_seconds_sum 202\n")
                .contains("zone_engine_ping_lag_p95_seconds 3.8\n");
    }

    @Test
    void everyLineIsAValidSampleOrComment() {
        EngineMetrics m = new EngineMetrics();
        m.onTick("891e1928ecfffff", 3, 1_234_567);
        m.pingLag(15);
        m.doubleCaptures.set(0);
        List<String> lines = Arrays.asList(m.prometheus().split("\n"));
        assertThat(lines).contains("double_capture_total 0", "# TYPE double_capture_total counter",
                "zone_engine_bootstrap_seconds -1");
        assertThat(lines).filteredOn(l -> !l.startsWith("#")).allSatisfy(l -> assertThat(l).matches(SAMPLE));
        assertThat(lines).anySatisfy(l -> assertThat(l).startsWith("jvm_memory_used_bytes{area=\"heap\"} "));
    }
}
