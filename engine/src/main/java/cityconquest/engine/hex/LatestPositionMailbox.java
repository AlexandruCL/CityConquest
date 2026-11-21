package cityconquest.engine.hex;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.typesafe.config.Config;
import org.apache.pekko.actor.ActorRef;
import org.apache.pekko.actor.ActorSystem;
import org.apache.pekko.dispatch.Envelope;
import org.apache.pekko.dispatch.MailboxType;
import org.apache.pekko.dispatch.MessageQueue;
import org.apache.pekko.dispatch.ProducesMessageQueue;
import org.apache.pekko.dispatch.UnboundedMessageQueueSemantics;
import scala.Option;

/**
 * The hex mailbox: at most one queued message per player, the newest. A {@link PlayerKeyed} message replaces the one
 * already queued for the same player (keeping its place in the queue), so a burst of positions costs one slot per
 * player. When {@code capacity} distinct players are queued, the oldest queued player message is dropped. Other
 * messages (ticks, owner records, queries) are never conflated or dropped.
 *
 * <p>Config: {@code mailbox-type = "cityconquest.engine.hex.LatestPositionMailbox"}, {@code capacity = <int>}.
 */
public final class LatestPositionMailbox implements MailboxType, ProducesMessageQueue<LatestPositionMailbox.Queue> {
    /** Player messages dropped because a mailbox was full, across all hexes. */
    public static final AtomicLong DROPPED = new AtomicLong();

    private final int capacity;

    public LatestPositionMailbox(ActorSystem.Settings settings, Config config) {
        this(config.getInt("capacity"));
    }

    public LatestPositionMailbox(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be at least 1");
        this.capacity = capacity;
    }

    @Override
    public MessageQueue create(Option<ActorRef> owner, Option<ActorSystem> system) {
        return new Queue(capacity);
    }

    public static final class Queue implements MessageQueue, UnboundedMessageQueueSemantics {
        private record PlayerKey(String id) {}

        private final int capacity;
        private final LinkedHashMap<Object, Envelope> queue = new LinkedHashMap<>();
        private int playerMessages;
        private long sequence;

        Queue(int capacity) {
            this.capacity = capacity;
        }

        @Override
        public synchronized void enqueue(ActorRef receiver, Envelope handle) {
            if (!(handle.message() instanceof PlayerKeyed keyed)) {
                queue.put(sequence++, handle);
                return;
            }
            PlayerKey key = new PlayerKey(keyed.playerKey());
            if (queue.containsKey(key)) {
                queue.put(key, handle); // replaces in place
                return;
            }
            if (playerMessages >= capacity) dropOldestPlayerMessage();
            queue.put(key, handle);
            playerMessages++;
        }

        private void dropOldestPlayerMessage() {
            for (Iterator<Map.Entry<Object, Envelope>> it = queue.entrySet().iterator(); it.hasNext(); ) {
                if (it.next().getKey() instanceof PlayerKey) {
                    it.remove();
                    playerMessages--;
                    DROPPED.incrementAndGet();
                    return;
                }
            }
        }

        @Override
        public synchronized Envelope dequeue() {
            Iterator<Map.Entry<Object, Envelope>> it = queue.entrySet().iterator();
            if (!it.hasNext()) return null;
            Map.Entry<Object, Envelope> head = it.next();
            it.remove();
            if (head.getKey() instanceof PlayerKey) playerMessages--;
            return head.getValue();
        }

        @Override
        public synchronized int numberOfMessages() {
            return queue.size();
        }

        @Override
        public synchronized boolean hasMessages() {
            return !queue.isEmpty();
        }

        @Override
        public void cleanUp(ActorRef owner, MessageQueue deadLetters) {
            Envelope e;
            while ((e = dequeue()) != null) deadLetters.enqueue(owner, e);
        }
    }
}
