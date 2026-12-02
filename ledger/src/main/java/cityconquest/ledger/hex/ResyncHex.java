package cityconquest.ledger.hex;

import java.util.Objects;
import java.util.regex.Pattern;

/** ResyncHex from game.commands.v1 (contracts/schemas/ResyncHex.schema.json). A bad value throws, so the record goes to retry and the DLT. */
public record ResyncHex(String commandId, String h3, String region) {
    static final Pattern H3 = Pattern.compile("^[0-9a-f]{15}$");

    public ResyncHex {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(h3, "h3");
        Objects.requireNonNull(region, "region");
        if (commandId.isEmpty()) {
            throw new IllegalArgumentException("commandId is empty");
        }
        if (!H3.matcher(h3).matches() || !H3.matcher(region).matches()) {
            throw new IllegalArgumentException("h3 and region must match " + H3.pattern());
        }
    }
}
