package cityconquest.engine.hex;

import static cityconquest.engine.Team.BLUE;
import static cityconquest.engine.Team.RED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.apache.pekko.actor.ActorRef;
import org.apache.pekko.actor.ActorSystem;
import org.apache.pekko.dispatch.Envelope;
import org.apache.pekko.dispatch.MessageQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import scala.Option;

class LatestPositionMailboxTest {

    static ActorSystem system;

    @BeforeAll
    static void start() {
        system = ActorSystem.create("mailbox-test");
    }

    @AfterAll
    static void stop() {
        system.terminate();
    }

    static MessageQueue queue(int capacity) {
        return new LatestPositionMailbox(capacity).create(Option.empty(), Option.empty());
    }

    static void offer(MessageQueue q, Object message) {
        q.enqueue(ActorRef.noSender(), Envelope.apply(message, ActorRef.noSender(), system));
    }

    static List<Object> drain(MessageQueue q) {
        List<Object> out = new ArrayList<>();
        Envelope e;
        while ((e = q.dequeue()) != null) out.add(e.message());
        return out;
    }

    @Test
    void keepsOnlyTheNewestMessagePerPlayerInItsOriginalPlace() {
        MessageQueue q = queue(100);
        offer(q, new HexActor.Position("a", RED, 0));
        offer(q, new HexActor.Position("b", BLUE, 0));
        offer(q, new HexActor.Position("a", RED, 1));
        offer(q, new HexActor.Leave("a"));
        offer(q, new HexActor.Position("b", BLUE, 2));

        assertThat(q.numberOfMessages()).isEqualTo(2);
        assertThat(drain(q)).containsExactly(new HexActor.Leave("a"), new HexActor.Position("b", BLUE, 2));
        assertThat(q.hasMessages()).isFalse();
    }

    @Test
    void neverConflatesOrDropsOtherMessages() {
        MessageQueue q = queue(1);
        offer(q, HexActor.Tick.INSTANCE);
        offer(q, HexActor.Tick.INSTANCE);
        offer(q, new HexActor.OwnerChanged(RED, 1, false));
        offer(q, new HexActor.Position("a", RED, 0));
        offer(q, HexActor.Tick.INSTANCE);

        assertThat(drain(q)).containsExactly(HexActor.Tick.INSTANCE, HexActor.Tick.INSTANCE,
                new HexActor.OwnerChanged(RED, 1, false), new HexActor.Position("a", RED, 0), HexActor.Tick.INSTANCE);
    }

    @Test
    void whenFullTheOldestQueuedPlayerIsDropped() {
        long before = LatestPositionMailbox.DROPPED.get();
        MessageQueue q = queue(2);
        offer(q, new HexActor.Position("a", RED, 0));
        offer(q, HexActor.Tick.INSTANCE);
        offer(q, new HexActor.Position("b", RED, 0));
        offer(q, new HexActor.Position("c", RED, 0));

        assertThat(drain(q)).containsExactly(HexActor.Tick.INSTANCE, new HexActor.Position("b", RED, 0),
                new HexActor.Position("c", RED, 0));
        assertThat(LatestPositionMailbox.DROPPED.get() - before).isEqualTo(1);
    }

    @Test
    void theCountStaysRightAfterDequeue() {
        MessageQueue q = queue(2);
        offer(q, new HexActor.Position("a", RED, 0));
        offer(q, new HexActor.Position("b", RED, 0));
        q.dequeue();
        offer(q, new HexActor.Position("c", RED, 0)); // room again: nothing dropped
        assertThat(drain(q)).hasSize(2);
    }
}
