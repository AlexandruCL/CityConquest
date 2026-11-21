package cityconquest.engine.hex;

import org.apache.pekko.actor.typed.ActorRef;

/** Sends everything a hex publishes to a test probe. */
record ProbeOutbound(ActorRef<Object> probe) implements HexOutbound {
    @Override
    public void progress(HexProgress progress) {
        probe.tell(progress);
    }

    @Override
    public void capture(CaptureCompleted capture) {
        probe.tell(capture);
    }
}
