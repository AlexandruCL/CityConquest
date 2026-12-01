package cityconquest.bots;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.uber.h3core.H3Core;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Places from OpenStreetMap (© OpenStreetMap contributors, ODbL 1.0), bundled as GeoJSON; each file names its Overpass
 * query and data date in {@code source}.
 * <ul>
 *   <li>{@code osm/timisoara-center.geojson}: 40 named walkable streets of central Timișoara, the old town (Cetate)
 *       and around it;</li>
 *   <li>{@code osm/timisoara-tram.geojson}: 16 tram corridors, tram tracks joined where exactly two meet, one track
 *       per double line, each at least 900 m;</li>
 *   <li>{@code osm/timisoara-dorms.geojson}: the 49 student dormitories, as points.</li>
 * </ul>
 */
public final class OsmPaths {
    public static final String BUNDLED = "osm/timisoara-center.geojson";
    public static final String TRAM = "osm/timisoara-tram.geojson";
    public static final String DORMS = "osm/timisoara-dorms.geojson";

    public record Way(long osmWayId, String name, List<LatLon> points) {}

    private OsmPaths() {}

    /** The central streets. */
    public static List<Way> bundled() {
        return ways(BUNDLED);
    }

    /** The tram corridors (design §3.10: "speed 20–60 km/h along tram or bus corridors"). */
    public static List<Way> tram() {
        return ways(TRAM);
    }

    /** The student dormitories. */
    public static List<LatLon> dorms() {
        List<LatLon> out = new ArrayList<>();
        for (JsonNode f : read(DORMS).path("features")) {
            JsonNode g = f.path("geometry");
            if ("Point".equals(g.path("type").asString())) {
                out.add(new LatLon(g.path("coordinates").get(1).doubleValue(), g.path("coordinates").get(0).doubleValue()));
            }
        }
        return List.copyOf(out);
    }

    /**
     * The {@code n} resolution-9 cells "near the student dorms" (design §3.10, dominance): the cell with the most
     * dormitories (in the UPT and UVT student complex) and the dormitory cells nearest to it. Deterministic.
     */
    public static List<String> dormCells(H3Core h3, int n) {
        Map<String, Integer> counts = new HashMap<>();
        for (LatLon d : dorms()) counts.merge(h3.latLngToCellAddress(d.lat(), d.lon(), 9), 1, Integer::sum);
        String top = counts.entrySet().stream()
                .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .orElseThrow().getKey();
        LatLon anchor = centre(h3, top);
        List<String> ranked = counts.keySet().stream()
                .sorted(Comparator.<String>comparingDouble(c -> centre(h3, c).distanceTo(anchor))
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
        if (ranked.size() < n) throw new IllegalStateException("only " + ranked.size() + " dorm cells, need " + n);
        return ranked.subList(0, n);
    }

    static LatLon centre(H3Core h3, String cell) {
        var c = h3.cellToLatLng(cell);
        return new LatLon(c.lat, c.lng);
    }

    private static List<Way> ways(String resource) {
        return parse(read(resource));
    }

    private static JsonNode read(String resource) {
        try (InputStream in = OsmPaths.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing resource " + resource);
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<Way> parse(JsonNode collection) {
        List<Way> ways = new ArrayList<>();
        for (JsonNode f : collection.path("features")) {
            JsonNode g = f.path("geometry");
            JsonNode type = g.get("type");
            if (type == null || !"LineString".equals(type.stringValue())) continue;
            List<LatLon> points = new ArrayList<>();
            for (JsonNode c : g.path("coordinates")) points.add(new LatLon(c.get(1).doubleValue(), c.get(0).doubleValue()));
            if (points.size() >= 2) {
                JsonNode props = f.path("properties");
                JsonNode name = props.get("name");
                long id = props.has("osmWayId") ? props.path("osmWayId").longValue() : props.path("osmWayIds").path(0).longValue();
                ways.add(new Way(id, name == null ? "" : name.stringValue(), points));
            }
        }
        return List.copyOf(ways);
    }
}
