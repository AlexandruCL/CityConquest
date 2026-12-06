package cityconquest.bots;

/** Where bots send positions: the /play WebSocket, or presence.pings.v1 directly while the gateway is not there. */
public interface PositionSink extends AutoCloseable {

    /** One bot's link. Used by one virtual thread only. */
    interface Link extends AutoCloseable {
        void send(Frames.Fix fix) throws Exception;

        /** Sends {@code text} as it is: chaos mode's poison messages. */
        void sendRaw(String text) throws Exception;

        @Override
        void close();
    }

    Link open(String playerId, String team) throws Exception;

    @Override
    default void close() {}
}
