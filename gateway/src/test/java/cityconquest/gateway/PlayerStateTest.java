package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.uber.h3core.H3Core;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PlayerStateTest {
    static Geo geo;

    final Players players = new Players(new Hysteresis.Settings(15, 2), geo);

    @BeforeAll
    static void h3() throws Exception {
        geo = new Geo(H3Core.newInstance());
    }

    static PlayFrames.Position at(long seq, double lat, double lon) {
        return new PlayFrames.Position(seq, lat, lon, 8, 4, 0, false, Instant.parse("2026-11-16T10:00:00Z"));
    }

    @Test
    void dropsADeviceSeqThatIsNotNewer() {
        PlayerState p = players.of("pl_0417");
        assertThat(p.accept(at(0, 45.75372, 21.22571))).isNotNull();
        assertThat(p.accept(at(0, 45.75372, 21.22571))).isNull();
        assertThat(p.accept(at(2, 45.75372, 21.22571))).isNotNull();
        assertThat(p.accept(at(1, 45.75372, 21.22571))).isNull();
        assertThat(p.lastDeviceSeq()).isEqualTo(2);
    }

    @Test
    void resumesFromTheLaterOfGatewayAndClient() {
        PlayerState p = players.of("pl_0417");
        Object first = new Object(), second = new Object();
        assertThat(p.claim(first, 7)).isNull();
        assertThat(p.accept(at(7, 45.75372, 21.22571))).isNull(); // the client already sent 7 to an earlier gateway
        assertThat(p.accept(at(8, 45.75372, 21.22571))).isNotNull();
        assertThat(p.claim(second, 0)).isSameAs(first);
        assertThat(p.lastDeviceSeq()).isEqualTo(8);
        p.release(first); // the replaced socket closing does not free the player
        assertThat(p.holds(second)).isTrue();
    }

    @Test
    void measuresTheDistanceFromTheLastPosition() {
        PlayerState p = players.of("pl_0417");
        assertThat(p.accept(at(1, 45.75372, 21.22571)).distanceM()).isNull();
        // 0.0009 degrees of latitude is about 100 m
        assertThat(p.accept(at(2, 45.75462, 21.22571)).distanceM()).isBetween(99.0, 101.0);
    }

    @Test
    void carriesTheTeamOnceKnown() {
        PlayerState p = players.of("pl_0417");
        assertThat(p.accept(at(1, 45.75372, 21.22571)).team()).isNull();
        p.membership(new Membership("RED", 3));
        p.membership(null); // a failed lookup keeps what is known
        PlayerState.Accepted a = p.accept(at(2, 45.75372, 21.22571));
        assertThat(a.team()).isEqualTo("RED");
        assertThat(a.sanctionVersion()).isEqualTo(3);
        assertThat(a.h3()).isEqualTo(geo.cell(45.75372, 21.22571));
    }

    @Test
    void theLedgersEventsWinOverTheLookup() {
        PlayerState p = players.of("pl_0417");
        p.joined("GREEN");
        p.sanctioned(2);
        p.membership(new Membership("RED", 1)); // a lookup answered after the events
        assertThat(p.membership()).isEqualTo(new Membership("GREEN", 2));
        p.sanctioned(1); // an older event
        assertThat(p.membership().sanctionVersion()).isEqualTo(2);
        p.sanctioned(3);
        assertThat(p.accept(at(1, 45.75372, 21.22571)).sanctionVersion()).isEqualTo(3);
    }
}
