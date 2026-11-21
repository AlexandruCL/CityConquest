package cityconquest.bots;

/** How one bot moves. Not shared between threads: each bot owns its movement. */
public interface Movement {
    /** Advances {@code seconds} and returns the new position. */
    LatLon next(double seconds);

    /** The current position. */
    LatLon position();

    /** Speed over the last step, in km/h. */
    double speedKmh();

    /** Metres walked so far, for the pedometer. */
    double walkedM();
}
