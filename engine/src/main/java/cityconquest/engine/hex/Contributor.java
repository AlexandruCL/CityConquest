package cityconquest.engine.hex;

/** A player counted in a capture, as in CaptureCompleted.contributors. */
public record Contributor(String playerId, long sanctionVersion) {}
