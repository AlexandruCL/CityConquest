package cityconquest.fairplay;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Named places where honest players trip rules (design §3.10): the old town, where GPS bounces off old buildings, and
 * the tram corridors, where riders move fast without steps. A case carries the zone of the position that raised it
 * ({@code zone} on SuspicionRaised, Alex's draft); the agent dismisses a case when the zone's rules cover its hits.
 * The detector only names the zone, it does not excuse anything.
 */
public final class Zones {
    /** A circle. */
    public record Circle(String name, double lat, double lon, double radiusM) {}

    /** Everything within {@code widthM} of one of the lines. */
    public record Corridor(String name, List<double[][]> lines, double widthM) {}

    public static final Zones NONE = new Zones(List.of(), List.of());

    private final List<Circle> circles;
    private final List<Corridor> corridors;

    public Zones(List<Circle> circles, List<Corridor> corridors) {
        this.circles = List.copyOf(circles);
        this.corridors = List.copyOf(corridors);
    }

    /**
     * Timișoara: {@code old_town} is the bots' old-town box (45.748–45.760, 21.218–21.235) as a 1 km circle;
     * {@code tram_corridor} is 50 m either side of the OpenStreetMap tram lines the bots ride (zones/tram.geojson,
     * © OpenStreetMap contributors, ODbL 1.0).
     */
    public static Zones timisoara() {
        try (InputStream in = Zones.class.getResourceAsStream("/zones/tram.geojson")) {
            if (in == null) throw new IllegalStateException("zones/tram.geojson is missing");
            return new Zones(List.of(new Circle("old_town", 45.7540, 21.2265, 1000)),
                    List.of(new Corridor("tram_corridor", lines(JsonMapper.builder().build().readTree(in)), 50)));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The zone the point is in, or null. Circles first; corridors first for a case of movement rules, so a tram
     * through the old town is in the tram corridor.
     */
    public String of(double lat, double lon, boolean corridorsFirst) {
        String corridor = corridorsFirst ? corridor(lat, lon) : null;
        if (corridor != null) return corridor;
        for (Circle c : circles) {
            if (Geo.metres(lat, lon, c.lat(), c.lon()) <= c.radiusM()) return c.name();
        }
        return corridor(lat, lon);
    }

    /** Every zone the point is in. */
    public List<String> all(double lat, double lon) {
        List<String> out = new ArrayList<>();
        for (Circle c : circles) {
            if (Geo.metres(lat, lon, c.lat(), c.lon()) <= c.radiusM()) out.add(c.name());
        }
        String corridor = corridor(lat, lon);
        if (corridor != null) out.add(corridor);
        return out;
    }

    private String corridor(double lat, double lon) {
        for (Corridor c : corridors) {
            for (double[][] line : c.lines()) {
                for (int i = 1; i < line.length; i++) {
                    if (Geo.toSegmentM(lat, lon, line[i - 1], line[i]) <= c.widthM()) return c.name();
                }
            }
        }
        return null;
    }

    /** The LineStrings of a GeoJSON FeatureCollection, as [lat, lon] points. */
    static List<double[][]> lines(JsonNode geojson) {
        List<double[][]> out = new ArrayList<>();
        for (JsonNode f : geojson.path("features")) {
            JsonNode g = f.path("geometry");
            if (!"LineString".equals(g.path("type").asString(null))) continue;
            JsonNode coords = g.path("coordinates");
            double[][] line = new double[coords.size()][];
            for (int i = 0; i < coords.size(); i++) {
                line[i] = new double[] {coords.get(i).get(1).doubleValue(), coords.get(i).get(0).doubleValue()};
            }
            out.add(line);
        }
        return out;
    }
}
