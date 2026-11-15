package cityconquest.ledger.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads fixtures from contracts/fixtures/ (Maven runs with ledger/ as the working directory). */
public final class Fixtures {
    private static final Path ROOT = Path.of("..", "contracts", "fixtures");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Fixtures() {}

    /** Finds the one file named "*__{name}.json" under any topic folder, e.g. read("capture-completed-first"). */
    public static JsonNode read(String name) {
        try (Stream<Path> files = Files.walk(ROOT)) {
            Path file = files.filter(p -> p.getFileName().toString().endsWith("__" + name + ".json"))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("no fixture " + name));
            return JSON.readTree(Files.readString(file));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
