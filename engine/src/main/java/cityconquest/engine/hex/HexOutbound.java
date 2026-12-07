package cityconquest.engine.hex;

/** Where hexes send their output: Kafka in the service, a probe in tests. Called from actor threads. */
public interface HexOutbound {
    /** A record for hex.progress.v1. */
    void progress(HexProgress progress);

    /** A CaptureCompleted command for game.commands.v1. */
    void capture(CaptureCompleted capture);

    /** hex.progress.v1 record (contracts/schemas/HexProgress.schema.json). */
    record HexProgress(HexSnapshot hex, long version, String occurredAt) {}

    /**
     * game.commands.v1 command (contracts/schemas/CaptureCompleted.schema.json); {@code traceparent} goes in the
     * record's header.
     */
    record CaptureCompleted(Capture capture, String engineTs, String traceparent) {
        public CaptureCompleted(Capture capture, String engineTs) {
            this(capture, engineTs, null);
        }
    }
}
