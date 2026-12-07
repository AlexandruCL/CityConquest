package cityconquest.engine.hex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import cityconquest.engine.Team;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * jqwik properties of the tug-of-war (design §3.15: "Random presence sequences: one owner change per completion;
 * progress within 0–100"). Each try is a random game of one hex: nine players of three teams come, stay and go, and
 * a model ledger answers every CaptureCompleted the way game-ledger does (§3.4): a command it has seen is ignored; a
 * capture of the current {@code owner_version} is accepted and the new owner comes on hex.owners.v1 a few ticks
 * later; any other is rejected. The ledger also reverts captures and masks or unmasks the hex now and then.
 */
class TugOfWarPropertyTest {
    static final String H3 = "891e1928ecfffff";
    static final String REGION = "861e1928fffffff";
    static final Rules RULES = new Rules(10, 25, 2, 10, 15);
    static final Team[] TEAMS = Team.values();
    static final int PLAYERS = 9; // player i plays for TEAMS[i % 3]

    /** What happens before one tick. */
    record Step(Set<Integer> present, int ledgerDelay, boolean revert, boolean toggleMask) {}

    @Provide
    Arbitrary<List<Step>> games() {
        Arbitrary<Set<Integer>> present = Arbitraries.integers().between(0, PLAYERS - 1).set().ofMaxSize(PLAYERS);
        Arbitrary<Integer> delay = Arbitraries.integers().between(0, 20);
        Arbitrary<Boolean> rare = Arbitraries.integers().between(0, 49).map(i -> i == 0);
        Arbitrary<Step> step = Combinators.combine(present, delay, rare, rare).as(Step::new);
        // runs of the same presence, so teams hold a hex long enough to take it
        Arbitrary<List<Step>> run = Combinators.combine(step, Arbitraries.integers().between(1, 25))
                .as((s, n) -> java.util.Collections.nCopies(n, s));
        return run.list().ofMinSize(1).ofMaxSize(30).map(runs -> runs.stream().flatMap(List::stream).toList());
    }

    @Property(tries = 500)
    void progressStaysWithinZeroAndAHundredAndOnlyOneTeamHoldsTheRope(@ForAll("games") List<Step> game) {
        new Game(game).play(hex -> {
            Map<Team, Integer> progress = hex.progress();
            assertThat(progress.values()).allSatisfy(p -> assertThat(p).isBetween(0, HexState.FULL));
            assertThat(progress.values().stream().filter(p -> p > 0)).as("teams with progress").hasSizeLessThanOrEqualTo(1);
            HexSnapshot s = hex.snapshot();
            if (s.owner() != null) assertThat(progress.get(s.owner())).as("the owner only defends").isZero();
        });
    }

    @Property(tries = 500)
    void oneOwnerChangePerCompletion(@ForAll("games") List<Step> game) {
        Game g = new Game(game);
        g.play(hex -> {});
        g.drain();
        // every capture the ledger accepted moved the hex's owner exactly once, to that team and the next version
        assertThat(g.ownerChanges).containsExactlyElementsOf(g.ledgerWrites);
        assertThat(g.accepted).allSatisfy(c -> assertThat(g.ledgerWrites)
                .filteredOn(w -> w.version() == c.seenOwnerVersion() + 1)
                .singleElement().satisfies(w -> assertThat(w.owner()).isEqualTo(c.toTeam())));
        // no double flip: from one owner version the hex only ever asks for one capture
        Map<Long, Set<String>> commandsPerVersion = new HashMap<>();
        for (Capture c : g.sent) commandsPerVersion.computeIfAbsent(c.seenOwnerVersion(), v -> new HashSet<>()).add(c.commandId());
        assertThat(commandsPerVersion.values()).allSatisfy(ids -> assertThat(ids).hasSize(1));
        // and the hex ends where the ledger is
        HexSnapshot end = g.hex.snapshot();
        assertThat(end.ownerVersion()).isEqualTo(g.ledgerVersion);
        assertThat(end.owner()).isEqualTo(g.ledgerOwner);
    }

    @Property(tries = 200)
    void theSameGameAlwaysGivesTheSameCaptures(@ForAll("games") List<Step> game) {
        Game a = new Game(game);
        a.play(hex -> {});
        Game b = new Game(game);
        b.play(hex -> {});
        assertThat(b.sent).isEqualTo(a.sent);
        assertThat(b.snapshots).isEqualTo(a.snapshots);
    }

    /** One hex and a model ledger, played tick by tick. */
    static final class Game {
        record Owner(Team owner, long version, boolean masked) {}

        record Delivery(long atTick, Object message) {}

        record Rejected(String captureId, long currentOwnerVersion) {}

        final List<Step> steps;
        final HexState hex = new HexState(H3, REGION, null, 0, RULES);
        final ArrayDeque<Delivery> toHex = new ArrayDeque<>(); // hex.owners.v1 and game.events.v1, in order
        final Set<String> processed = new HashSet<>();
        final List<Capture> sent = new ArrayList<>();
        final List<Capture> accepted = new ArrayList<>();
        final List<Owner> ledgerWrites = new ArrayList<>();
        final List<Owner> ownerChanges = new ArrayList<>();
        final List<HexSnapshot> snapshots = new ArrayList<>();
        Team ledgerOwner;
        long ledgerVersion;
        boolean ledgerMasked;
        Team previousOwner;
        long tick;
        private Owner seen = new Owner(null, 0, false);

        Game(List<Step> steps) {
            this.steps = steps;
        }

        void play(java.util.function.Consumer<HexState> afterTick) {
            for (Step s : steps) {
                deliver();
                for (int p = 0; p < PLAYERS; p++) {
                    if (s.present().contains(p)) hex.position("p" + p, TEAMS[p % 3], 0);
                    else hex.leave("p" + p);
                }
                if (s.revert() && ledgerVersion > 0) revert(s.ledgerDelay());
                if (s.toggleMask()) write(new Owner(ledgerOwner, ledgerVersion + 1, !ledgerMasked), s.ledgerDelay());
                tickOnce(s.ledgerDelay(), afterTick);
            }
        }

        /** Everybody leaves; the ledger's last answers arrive. */
        void drain() {
            for (int p = 0; p < PLAYERS; p++) hex.leave("p" + p);
            for (int i = 0; i < 200; i++) {
                deliver();
                tickOnce(0, h -> {});
            }
        }

        private void tickOnce(int ledgerDelay, java.util.function.Consumer<HexState> afterTick) {
            tick++;
            Optional<Capture> capture = hex.tick();
            capture.ifPresent(c -> {
                sent.add(c);
                ledger(c, ledgerDelay);
            });
            snapshots.add(hex.snapshot());
            afterTick.accept(hex);
        }

        /** game-ledger's capture rule (§3.4 steps 2 and 3), answering after {@code delay} ticks. */
        private void ledger(Capture c, int delay) {
            if (!processed.add(c.commandId())) return; // processed_command
            if (c.seenOwnerVersion() == ledgerVersion && !ledgerMasked) {
                accepted.add(c);
                write(new Owner(c.toTeam(), ledgerVersion + 1, ledgerMasked), delay);
            } else {
                toHex.add(new Delivery(tick + delay, new Rejected(c.commandId(), ledgerVersion)));
            }
        }

        /** A sanction reverts the latest capture (§3.4 step 4): CaptureReverted, then the restored owner. */
        private void revert(int delay) {
            toHex.add(new Delivery(tick + delay, "reverted"));
            write(new Owner(previousOwner, ledgerVersion + 1, ledgerMasked), delay);
        }

        private void write(Owner o, int delay) {
            previousOwner = ledgerOwner;
            ledgerOwner = o.owner();
            ledgerVersion = o.version();
            ledgerMasked = o.masked();
            ledgerWrites.add(o);
            toHex.add(new Delivery(tick + delay, o));
        }

        private void deliver() {
            while (!toHex.isEmpty() && toHex.peekFirst().atTick() <= tick) {
                Object m = toHex.pollFirst().message();
                if (m instanceof Owner o) {
                    hex.owner(o.owner(), o.version(), o.masked());
                    HexSnapshot s = hex.snapshot();
                    Owner now = new Owner(s.owner(), s.ownerVersion(), o.masked());
                    if (now.version() != seen.version()) ownerChanges.add(now);
                    seen = now;
                } else if (m instanceof Rejected r) {
                    hex.rejected(r.captureId(), r.currentOwnerVersion());
                } else {
                    hex.reverted();
                }
            }
        }
    }
}
