package cityconquest.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;

import com.uber.h3core.H3Core;
import org.junit.jupiter.api.Test;

class H3CellsTest {

    @Test
    void regionOfKnownCellsIsTheirResolution6Parent() {
        // the README's Timișoara cell and region
        assertThat(H3Cells.region("891e1928ecfffff")).isEqualTo("861e1928fffffff");
        // the cell of contracts/fixtures/game.commands.v1; checked with com.uber:h3 4.5.1. The fixture's own
        // "region" (861ec2a17ffffff) is not this cell's parent: reported to W1, the engine always computes it
        assertThat(H3Cells.region("891ec2a1d23ffff")).isEqualTo("861ec2a1fffffff");
    }

    @Test
    void parentMatchesTheReferenceLibraryEverywhere() throws Exception {
        H3Core h3 = H3Core.newInstance();
        Random random = new Random(7);
        for (int i = 0; i < 5_000; i++) {
            double lat = random.nextDouble() * 170 - 85;
            double lng = random.nextDouble() * 360 - 180;
            String cell = h3.latLngToCellAddress(lat, lng, 9);
            assertThat(H3Cells.isGameCell(cell)).as(cell).isTrue();
            assertThat(H3Cells.region(cell)).as(cell).isEqualTo(h3.cellToParentAddress(cell, 6));
            assertThat(H3Cells.parent(cell, 0)).as(cell).isEqualTo(h3.cellToParentAddress(cell, 0));
        }
    }

    @Test
    void onlyResolution9CellsAreGameCells() throws Exception {
        H3Core h3 = H3Core.newInstance();
        assertThat(H3Cells.isGameCell(h3.latLngToCellAddress(45.75, 21.22, 8))).isFalse();
        assertThat(H3Cells.isGameCell(h3.latLngToCellAddress(45.75, 21.22, 10))).isFalse();
        assertThat(H3Cells.isGameCell("891E1928ECFFFFF")).isFalse();
        assertThat(H3Cells.isGameCell("not-a-cell")).isFalse();
        assertThat(H3Cells.isGameCell(null)).isFalse();
        // a directed edge (mode 2) at resolution 9 is not a cell
        String edge = h3.originToDirectedEdges(h3.latLngToCellAddress(45.75, 21.22, 9)).getFirst();
        assertThat(H3Cells.isGameCell(edge)).isFalse();
    }

    @Test
    void aParentMustBeCoarser() {
        assertThatThrownBy(() -> H3Cells.parent("861e1928fffffff", 9)).isInstanceOf(IllegalArgumentException.class);
    }
}
