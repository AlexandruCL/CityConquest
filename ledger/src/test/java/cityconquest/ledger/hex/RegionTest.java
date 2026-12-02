package cityconquest.ledger.hex;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RegionTest {
    @Test
    void parentOfTheFixtureHex() {
        assertThat(Region.of("891ec2a1d23ffff")).isEqualTo("861ec2a1fffffff");
    }

    /**
     * From the H3 documentation, https://h3geo.org/docs/api/hierarchy: cellToCenterChild(85283473fffffff, 7) =
     * 872834700ffffff, and cellToChildren(85283473fffffff, 6) lists 862834707ffffff first (the res-6 center child, digit 6
     * = 0). The res-7 center child lies inside the res-6 center child (digit 7 = 0 again), so its res-6 parent is that cell.
     */
    @Test
    void parentOfTheLibraryExample() {
        assertThat(Region.of("872834700ffffff")).isEqualTo("862834707ffffff");
    }
}
