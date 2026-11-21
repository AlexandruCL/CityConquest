package cityconquest.bots;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Walkable streets from OpenStreetMap, as GeoJSON LineStrings. The bundled file is central Timișoara
 * ({@code osm/timisoara-center.geojson}, © OpenStreetMap contributors, ODbL 1.0).
 */
public final class OsmPaths {
    public static final String BUNDLED = "osm/timisoara-center.geojson";

    public record Way(long osmWayId, String name, List<LatLon> points) {}

    private OsmPaths() {}

    public static List<Way> bundled() {
        try (InputStream in = OsmPaths.class.getClassLoader().getResourceAsStream(BUNDLED)) {
            if (in == null) throw new IllegalStateException("missing resource " + BUNDLED);
            return parse(JsonMapper.builder().build().readTree(in));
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
                ways.add(new Way(props.path("osmWayId").longValue(), name == null ? "" : name.stringValue(), points));
            }
        }
        return List.copyOf(ways);
    }
}
