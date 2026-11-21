package cityconquest.engine.hex;

/** A message about one player. The hex mailbox keeps only the newest queued one per player. */
public interface PlayerKeyed {
    String playerKey();
}
