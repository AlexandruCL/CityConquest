package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.uber.h3core.H3Core;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SubscriptionsTest {
    static Geo geo;
    static String a, b, far;

    @BeforeAll
    static void cells() throws Exception {
        geo = new Geo(H3Core.newInstance());
        a = geo.cell(45.75372, 21.22571);
        b = geo.disk(a, 1).stream().filter(c -> !c.equals(a)).findFirst().orElseThrow();
        far = geo.cell(45.7700, 21.2600);
    }

    @Test
    void aSocketFollowsItsCellAndTheRingAroundIt() {
        var s = new Subscriptions<Object>(geo, 1);
        Object c = new Object();
        s.move(c, null, a);
        assertThat(s.of(a)).containsExactly(c);
        assertThat(s.of(b)).containsExactly(c);
        assertThat(s.of(far)).isEmpty();
        assertThat(s.hexes()).isEqualTo(7);
    }

    @Test
    void movingKeepsTheSharedHexesAndDropsTheRest() {
        var s = new Subscriptions<Object>(geo, 1);
        Object c = new Object();
        s.move(c, null, a);
        s.move(c, a, far);
        assertThat(s.of(a)).isEmpty();
        assertThat(s.of(far)).containsExactly(c);
        s.leave(c, far);
        assertThat(s.hexes()).isZero();
    }

    @Test
    void twoSocketsInOneHexBothFollowIt() {
        var s = new Subscriptions<Object>(geo, 0);
        Object c1 = new Object(), c2 = new Object();
        s.move(c1, null, a);
        s.move(c2, null, a);
        assertThat(s.of(a)).containsExactlyInAnyOrder(c1, c2);
        s.leave(c1, a);
        assertThat(s.of(a)).containsExactly(c2);
    }
}
