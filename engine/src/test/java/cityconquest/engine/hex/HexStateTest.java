package cityconquest.engine.hex;

import static cityconquest.engine.Team.BLUE;
import static cityconquest.engine.Team.GREEN;
import static cityconquest.engine.Team.RED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import cityconquest.engine.Team;
import org.junit.jupiter.api.Test;

class HexStateTest {
    static final String H3 = "891e1928ecfffff";
    static final String REGION = "861e1928fffffff";
    static final Rules RULES = new Rules(10, 25, 2, 10, 15);

    static HexState free() {
        return new HexState(H3, REGION, null, 0, RULES);
    }

    /** Ticks n times and returns every capture sent. */
    static List<Capture> tick(HexState s, int n) {
        List<Capture> sent = new ArrayList<>();
        for (int i = 0; i < n; i++) s.tick().ifPresent(sent::add);
        return sent;
    }

    @Test
    void aLonePlayerCapturesAFreeHexInTenTicks() {
        HexState s = free();
        s.position("pl_1", BLUE, 3);

        assertThat(tick(s, 9)).isEmpty();
        assertThat(s.snapshot().progress()).containsEntry(BLUE, 90);
        assertThat(s.snapshot().contested()).isTrue();

        Optional<Capture> capture = s.tick();
        assertThat(capture).contains(new Capture("cap-891e1928ecfffff-0-BLUE", H3, REGION, BLUE, null, 0,
                List.of(new Contributor("pl_1", 3))));
        assertThat(s.pending()).isTrue();
    }

    @Test
    void fiftyPlayersOfOneTeamSendExactlyOneCaptureWithAllOfThemSorted() {
        HexState s = free();
        List<String> ids = new ArrayList<>();
        for (int i = 50; i >= 1; i--) ids.add("bot_%04d".formatted(i));
        List<Capture> sent = new ArrayList<>();
        for (int t = 0; t < 14; t++) {          // positions keep coming, as from bots every tick
            ids.forEach(id -> s.position(id, RED, 0));
            s.tick().ifPresent(sent::add);
        }
        assertThat(sent).hasSize(1);
        Capture c = sent.getFirst();
        assertThat(c.toTeam()).isEqualTo(RED);
        assertThat(c.contributors()).hasSize(50);
        assertThat(c.contributors()).extracting(Contributor::playerId).isSorted().startsWith("bot_0001");
    }

    @Test
    void theStepIsTheAdvantageTimesStepPerPlayerCappedAtMaxStep() {
        HexState s = free();
        s.position("r1", RED, 0);
        s.position("r2", RED, 0);
        s.position("b1", BLUE, 0);
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(RED, 10); // advantage 1

        s.position("r3", RED, 0);
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(RED, 30); // advantage 2

        for (int i = 4; i <= 9; i++) s.position("r" + i, RED, 0);
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(RED, 55); // advantage 8, capped at 25
    }

    @Test
    void tieBreakOnEqualPresenceIsTheHigherProgress() {
        HexState s = free();
        s.position("g1", GREEN, 0);
        tick(s, 3); // GREEN 30
        s.position("b1", BLUE, 0);  // BLUE arrives later with as many players
        s.tick();
        assertThat(s.snapshot().progress()).as("higher progress leads: GREEN moves at the minimum step")
                .containsEntry(GREEN, 40).containsEntry(BLUE, 0);
    }

    @Test
    void tieBreakOnEqualPresenceAndProgressIsTheEarlierArrival() {
        HexState s = free();
        s.position("b1", BLUE, 0);  // arrives first
        s.position("r1", RED, 0);
        s.position("b2", BLUE, 0);
        s.position("r2", RED, 0);
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(BLUE, 10).containsEntry(RED, 0);

        HexState other = free();
        other.position("r1", RED, 0); // same players, RED first
        other.position("b1", BLUE, 0);
        other.tick();
        assertThat(other.snapshot().progress()).containsEntry(RED, 10).containsEntry(BLUE, 0);
    }

    @Test
    void arrivalIsKeptWhileThePlayerStaysAndResetWhenTheyComeBack() {
        HexState s = free();
        s.position("r1", RED, 0);
        s.position("b1", BLUE, 0);
        s.position("r1", RED, 0);   // r1's arrival stays first
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(RED, 10);

        HexState t = free();
        t.position("r1", RED, 0);
        t.position("b1", BLUE, 0);
        t.leave("r1");
        t.position("r1", RED, 0);   // came back: now after b1
        t.tick();
        assertThat(t.snapshot().progress()).containsEntry(BLUE, 10).containsEntry(RED, 0);
    }

    @Test
    void threeTeamsOfFiftyCompleteExactlyOnceAndOnlyTheTieBreakWinnerCaptures() {
        HexState s = free();
        List<Capture> sent = new ArrayList<>();
        for (int t = 0; t < 20; t++) {      // capture on tick 10, before the 15-tick re-send
            for (int i = 1; i <= 50; i++) {  // GREEN's players are always enqueued first
                s.position("g" + i, GREEN, 0);
                s.position("r" + i, RED, 0);
                s.position("b" + i, BLUE, 0);
            }
            s.tick().ifPresent(sent::add);
        }
        assertThat(sent).singleElement().satisfies(c -> {
            assertThat(c.toTeam()).isEqualTo(GREEN);
            assertThat(c.contributors()).hasSize(50);
        });
        assertThat(s.snapshot().progress()).containsEntry(RED, 0).containsEntry(BLUE, 0);
    }

    @Test
    void aMaskedHexNeverCounts() {
        HexState s = new HexState(H3, REGION, null, 0, true, RULES);
        s.position("r1", RED, 0);
        assertThat(tick(s, 20)).isEmpty();
        assertThat(s.snapshot().progress().values()).containsOnly(0);

        HexState live = free();
        live.position("r1", RED, 0);
        tick(live, 5);
        assertThat(live.owner(null, 0, true)).isTrue(); // masked by the ledger: progress cleared
        assertThat(live.snapshot().progress().values()).containsOnly(0);
        live.position("r1", RED, 0);
        assertThat(tick(live, 20)).isEmpty();
    }

    @Test
    void theLeaderPullsOtherTeamsDownBeforeItsOwnProgressRises() {
        HexState s = free();
        s.position("b1", BLUE, 0);
        tick(s, 5); // BLUE 50
        s.leave("b1");
        s.position("r1", RED, 0);
        s.position("r2", RED, 0);   // advantage 2: 20 per tick

        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(BLUE, 30).containsEntry(RED, 0);
        s.tick();
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(BLUE, 0).containsEntry(RED, 0);
        s.tick();
        assertThat(s.snapshot().progress()).containsEntry(RED, 20);
    }

    @Test
    void theOwnerDefendsButNeverGainsProgress() {
        HexState s = new HexState(H3, REGION, RED, 4, RULES);
        s.position("b1", BLUE, 0);
        tick(s, 4); // BLUE 40
        s.leave("b1");
        s.position("r1", RED, 0);

        assertThat(tick(s, 10)).isEmpty();
        assertThat(s.snapshot().progress()).containsEntry(BLUE, 0).containsEntry(RED, 0);
        assertThat(s.snapshot().contested()).isFalse();
    }

    @Test
    void aCaptureFromAnOwnedHexCarriesTheOwnerAndItsVersion() {
        HexState s = new HexState(H3, REGION, RED, 41, RULES);
        s.position("pl_0417", BLUE, 0);
        s.position("pl_1102", BLUE, 0);
        List<Capture> sent = tick(s, 5);
        assertThat(sent).singleElement().satisfies(c -> {
            assertThat(c.commandId()).isEqualTo("cap-891e1928ecfffff-41-BLUE");
            assertThat(c.fromTeam()).isEqualTo(RED);
            assertThat(c.seenOwnerVersion()).isEqualTo(41);
        });
    }

    @Test
    void aPendingCaptureFreezesTheHexAndIsResentWithTheSameIdAfterTheTimeout() {
        HexState s = free();
        s.position("pl_1", BLUE, 0);
        Capture first = tick(s, 10).getFirst();

        // the player keeps reporting; nothing new until the pending timeout (15 ticks)
        List<Capture> sent = new ArrayList<>();
        for (int t = 0; t < 14; t++) {
            s.position("pl_1", BLUE, 0);
            s.tick().ifPresent(sent::add);
        }
        assertThat(sent).isEmpty();
        s.position("pl_1", BLUE, 0);
        assertThat(s.tick()).contains(first);
    }

    @Test
    void theOwnerRecordEndsThePendingCaptureAndResetsTheRope() {
        HexState s = free();
        s.position("pl_1", BLUE, 0);
        tick(s, 10);

        assertThat(s.owner(BLUE, 1)).isTrue();
        assertThat(s.pending()).isFalse();
        assertThat(s.snapshot().owner()).isEqualTo(BLUE);
        assertThat(s.snapshot().ownerVersion()).isEqualTo(1);
        assertThat(s.snapshot().progress().values()).containsOnly(0);

        s.position("pl_1", BLUE, 0);
        assertThat(tick(s, 30)).isEmpty(); // BLUE now owns it
    }

    @Test
    void anOlderOrEqualOwnerRecordIsIgnored() {
        HexState s = new HexState(H3, REGION, RED, 5, RULES);
        assertThat(s.owner(BLUE, 5)).isFalse();
        assertThat(s.owner(BLUE, 3)).isFalse();
        assertThat(s.snapshot().owner()).isEqualTo(RED);
    }

    @Test
    void aStaleRejectionDropsThePendingCaptureAndTheHexWaitsForTheLedgersOwner() {
        HexState s = free();
        s.position("pl_1", BLUE, 0);
        Capture stale = tick(s, 10).getFirst();
        assertThat(stale.commandId()).isEqualTo("cap-891e1928ecfffff-0-BLUE");

        // the ledger is at version 2 (the engine missed it, e.g. after a restart): CaptureRejected(STALE)
        assertThat(s.rejected(stale.commandId(), 2)).isTrue();
        assertThat(s.pending()).isFalse();
        assertThat(s.awaitingOwner()).isTrue();
        assertThat(s.snapshot().progress().values()).containsOnly(0);

        // nothing moves until hex.owners.v1 brings version 2; re-sending would hit the ledger's commandId dedup
        List<Capture> sent = new ArrayList<>();
        for (int t = 0; t < 30; t++) {
            s.position("pl_1", BLUE, 0);
            s.tick().ifPresent(sent::add);
        }
        assertThat(sent).isEmpty();
        assertThat(s.snapshot().progress().values()).containsOnly(0);
        assertThat(s.idle()).as("never passivated while out of sync").isFalse();

        assertThat(s.owner(RED, 1)).isTrue();
        assertThat(s.awaitingOwner()).as("version 1 is still older than the ledger's").isTrue();
        assertThat(s.owner(RED, 2)).isTrue();
        assertThat(s.awaitingOwner()).isFalse();

        for (int t = 0; t < 10; t++) {
            s.position("pl_1", BLUE, 0);
            s.tick().ifPresent(sent::add);
        }
        assertThat(sent).singleElement().satisfies(c -> {
            assertThat(c.commandId()).isEqualTo("cap-891e1928ecfffff-2-BLUE");
            assertThat(c.fromTeam()).isEqualTo(RED);
            assertThat(c.seenOwnerVersion()).isEqualTo(2);
        });
    }

    @Test
    void aRejectionCountsOnlyForThePendingCapture() {
        HexState s = free();
        s.position("pl_1", BLUE, 0);
        tick(s, 10);
        assertThat(s.rejected("cap-891e1928ecfffff-0-RED", 3)).isFalse();
        assertThat(s.rejected("cap-another-0-BLUE", 3)).isFalse();
        assertThat(s.pending()).isTrue();
        assertThat(s.awaitingOwner()).isFalse();

        HexState idle = free();
        assertThat(idle.rejected("cap-891e1928ecfffff-0-BLUE", 3)).as("nothing pending: an old event").isFalse();
        assertThat(idle.idle()).isTrue();
    }

    @Test
    void aRejectionAtTheSameVersionWaitsForTheOwnerRecordThatChangesIt() {
        // the ledger refuses a capture of a masked hex with its version unchanged
        HexState s = new HexState(H3, REGION, RED, 4, RULES);
        s.position("b1", BLUE, 0);
        Capture c = tick(s, 10).getFirst();
        assertThat(s.rejected(c.commandId(), 4)).isTrue();
        assertThat(s.owner(RED, 4, false)).as("the same record changes nothing").isFalse();
        assertThat(s.awaitingOwner()).isTrue();

        assertThat(s.owner(RED, 4, true)).isTrue(); // the masked record
        assertThat(s.awaitingOwner()).isFalse();
        s.position("b1", BLUE, 0);
        assertThat(tick(s, 20)).isEmpty();
    }

    @Test
    void aRevertClearsTheProgressAndLeavesAPendingCaptureToTheLedger() {
        HexState s = free();
        s.position("r1", RED, 0);
        tick(s, 4);
        assertThat(s.reverted()).isTrue();
        assertThat(s.snapshot().progress().values()).containsOnly(0);
        assertThat(s.reverted()).as("nothing left to clear").isFalse();

        s.position("r1", RED, 0);
        Capture c = tick(s, 10).getFirst();
        s.reverted();
        assertThat(s.pending()).isTrue();
        s.position("r1", RED, 0);
        assertThat(tick(s, 15)).as("the same command, after the pending timeout").containsExactly(c);
    }

    @Test
    void playersStopCountingAfterThePresenceTtl() {
        HexState s = free();
        s.position("pl_1", GREEN, 0);
        tick(s, 10); // still counted on tick 10 (seen at tick 0)
        assertThat(s.snapshot().presence()).containsEntry(GREEN, 1);
        s.owner(GREEN, 1);
        s.tick();
        assertThat(s.snapshot().presence()).containsEntry(GREEN, 0);
    }

    @Test
    void progressDecaysInAnEmptyHex() {
        HexState s = free();
        s.position("pl_1", RED, 0);
        tick(s, 3); // 30
        s.leave("pl_1");
        tick(s, 5);
        assertThat(s.snapshot().progress()).containsEntry(RED, 20);
        tick(s, 20);
        assertThat(s.snapshot().progress()).containsEntry(RED, 0);
        assertThat(s.idle()).isTrue();
    }

    @Test
    void theSameInputsAlwaysGiveTheSameOutputs() {
        for (long seed = 1; seed <= 20; seed++) {
            assertThat(run(seed)).isEqualTo(run(seed));
        }
    }

    private static List<Object> run(long seed) {
        Random random = new Random(seed);
        HexState s = free();
        List<Object> out = new ArrayList<>();
        for (int t = 0; t < 300; t++) {
            for (int k = 0; k < 6; k++) {
                String id = "p" + random.nextInt(12);
                if (random.nextInt(5) == 0) s.leave(id);
                else s.position(id, Team.values()[random.nextInt(3)], 0);
            }
            if (random.nextInt(40) == 0) s.owner(Team.values()[random.nextInt(3)], t + 1);
            s.tick().ifPresent(out::add);
            out.add(s.snapshot());
        }
        return out;
    }
}
