package cityconquest.engine;

/** The three teams. The declaration order is the order of every per-team JSON object the engine writes. */
public enum Team {
    RED, BLUE, GREEN;

    /** Parses a team ID; null for anything else. */
    public static Team parse(String id) {
        if (id == null) return null;
        return switch (id) {
            case "RED" -> RED;
            case "BLUE" -> BLUE;
            case "GREEN" -> GREEN;
            default -> null;
        };
    }
}
