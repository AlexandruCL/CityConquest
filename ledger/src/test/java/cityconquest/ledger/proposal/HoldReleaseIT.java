package cityconquest.ledger.proposal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import cityconquest.ledger.capture.CaptureCommand;
import cityconquest.ledger.capture.CaptureService;
import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * POST /v1/proposals/{id}/release and the limits of a capture hold (week_4_prompt.md, "capture_hold hardening" and
 * "Release"). Players are "hrel_*", inserted directly; holds are made over HTTP; captures call CaptureService directly.
 * Hexes are "89fd00005e1*". pl_0417 and pl_1102 are not used.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class HoldReleaseIT extends LedgerIntegrationTest {
    private static final String REGION = "861ec2a17ffffff";
    private static final String PROPOSER = "Bearer dev-mcp-proposer";
    private static final String MODERATOR = "Bearer dev-moderator";

    @Value("${local.server.port}") int port;
    @Autowired CaptureService service;
    private Http http;

    @BeforeEach
    void client() {
        http = new Http(port);
    }

    private record Hold(Instant starts, Instant until) {}

    /** One request of a race; it gets a client of its own, so no two requests share a connection. */
    private interface Call<T> {
        T run(Http client) throws Exception;
    }

    private String newPlayer() {
        String id = "hrel_" + UUID.randomUUID();
        jdbc.sql("INSERT INTO player (id, handle, team_id, sanction_version, joined_at) VALUES (:id, :id, 'BLUE', 1, now())")
                .param("id", id).update();
        return id;
    }

    private ObjectNode holdBody(String player) {
        return json.createObjectNode().put("type", "CAPTURE_HOLD").put("playerId", player).put("minutes", 5)
                .put("caseId", "case_" + UUID.randomUUID()).put("dedupeKey", "hrel-" + UUID.randomUUID());
    }

    private HttpResponse<String> propose(Http client, ObjectNode body) throws Exception {
        return client.call("POST", "/v1/proposals", PROPOSER, body.toString());
    }

    /** Creates a hold of 5 minutes (auto-applied) and returns its proposal ID. */
    private String hold(String player) throws Exception {
        var r = propose(http, holdBody(player));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return json.readTree(r.body()).path("proposalId").asString();
    }

    private HttpResponse<String> release(String token, String proposalId) throws Exception {
        return http.call("POST", "/v1/proposals/" + proposalId + "/release", token, null);
    }

    private Hold holdOf(String proposalId) {
        return jdbc.sql("SELECT starts_at, until FROM capture_hold WHERE proposal_id = :id").param("id", proposalId)
                .query((rs, n) -> new Hold(rs.getObject(1, OffsetDateTime.class).toInstant(),
                        rs.getObject(2, OffsetDateTime.class).toInstant())).single();
    }

    private String proposalState(String id) {
        return jdbc.sql("SELECT type || '/' || status || '/' || version || '/' || coalesce(decided_by, '-') FROM proposal WHERE id = :id")
                .param("id", id).query(String.class).single();
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }

    private long releasedEvents() {
        return count("domain_event WHERE type = 'CaptureHoldReleased'");
    }

    /** Runs the calls on a latch, after every client has opened its connection; the answers come back in call order. */
    private <T> List<T> together(List<Call<T>> calls) throws Exception {
        var pool = Executors.newFixedThreadPool(calls.size());
        var ready = new CountDownLatch(calls.size());
        var go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Call<T> call : calls) {
                futures.add(pool.submit(() -> {
                    var client = new Http(port);
                    client.call("GET", "/actuator/health", null, null); // opens the connection before the start signal
                    ready.countDown();
                    go.await();
                    return call.run(client);
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("all clients ready").isTrue();
            go.countDown();
            List<T> answers = new ArrayList<>();
            for (Future<T> f : futures) {
                answers.add(f.get(90, TimeUnit.SECONDS));
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }

    private CaptureCommand command(String id, String h3, Instant engineTs, String player) {
        long stored = jdbc.sql("SELECT sanction_version FROM player WHERE id = :id").param("id", player).query(Long.class).single();
        return new CaptureCommand(id, h3, REGION, "BLUE", null, 0L, List.of(new CaptureCommand.Contributor(player, stored)),
                engineTs.toString());
    }

    private void assertFenced(String commandId, String player) {
        assertThat(count("capture WHERE id = '" + commandId + "'")).as(commandId).isZero();
        JsonNode r = outbox("CaptureRejected").stream().filter(e -> e.path("captureId").asString().equals(commandId))
                .findFirst().orElseThrow(() -> new AssertionError("no CaptureRejected for " + commandId));
        assertThat(r.path("reason").asString()).isEqualTo("SANCTIONED");
        assertThat(r.path("fencedPlayers").valueStream().map(JsonNode::asString).toList()).containsExactly(player);
    }

    private void assertCounted(String commandId, String player) {
        assertThat(jdbc.sql("SELECT status FROM capture WHERE id = :id").param("id", commandId).query(String.class).list())
                .as(commandId).containsExactly("ACCEPTED");
        var contributors = json.readTree(jdbc.sql("SELECT contributors::text FROM capture WHERE id = :id").param("id", commandId)
                .query(String.class).single());
        assertThat(contributors.valueStream().map(n -> n.path("playerId").asString()).toList()).containsExactly(player);
    }

    @Test
    void releaseEndsTheHoldAndEmitsCaptureHoldReleased() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        Hold before = holdOf(id);
        String stateBefore = proposalState(id);
        JsonNode applied = outbox("CaptureHoldApplied").getFirst();
        assertThat(stateBefore).isEqualTo("CAPTURE_HOLD/APPLIED/3/ledger:auto");

        var r = release(MODERATOR, id);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode answer = json.readTree(r.body());
        assertThat(new TreeSet<>(answer.propertyNames())).containsExactly("playerId", "proposalId", "until");
        assertThat(answer.path("proposalId").asString()).isEqualTo(id);
        assertThat(answer.path("playerId").asString()).isEqualTo(player);
        Instant until = Instant.parse(answer.path("until").asString());

        // the row: still one hold, started when it did, ended at the answer's time, before its planned end
        assertThat(count("capture_hold WHERE player_id = '" + player + "'")).isEqualTo(1);
        Hold after = holdOf(id);
        assertThat(after.starts()).isEqualTo(before.starts());
        assertThat(after.until()).isEqualTo(until).isBefore(before.until()).isAfterOrEqualTo(before.starts());

        // the event
        assertThat(releasedEvents()).isEqualTo(1);
        var row = jdbc.sql("SELECT event_id, aggregate_id, aggregate_version, key, payload::text FROM domain_event WHERE type = 'CaptureHoldReleased'")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)})
                .single();
        JsonNode e = json.readTree(row[4]);
        assertThat(new TreeSet<>(e.propertyNames())).isEqualTo(new TreeSet<>(Fixtures.read("capture-hold-released").propertyNames()));
        assertThat(e.path("type").asString()).isEqualTo("CaptureHoldReleased");
        assertThat(e.path("eventId").asString()).isEqualTo(row[0]);
        assertThat(row[1]).isEqualTo(player);
        assertThat(row[3]).isEqualTo(player);
        assertThat(e.path("aggregateId").asString()).isEqualTo(player);
        assertThat(e.path("playerId").asString()).isEqualTo(player);
        assertThat(e.path("proposalId").asString()).isEqualTo(id);
        assertThat(e.path("startsAt").asString()).isEqualTo(applied.path("startsAt").asString()).endsWith("Z");
        assertThat(e.path("releasedAt").asString()).endsWith("Z");
        assertThat(Instant.parse(e.path("releasedAt").asString())).isEqualTo(until);
        assertThat(e.path("releasedBy").asString()).isEqualTo("moderator");
        assertThat(e.path("ledgerTs").asString()).endsWith("Z");
        assertThat(Instant.parse(e.path("ledgerTs").asString())).isAfterOrEqualTo(until);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(Long.parseLong(row[2])).isGreaterThan(applied.path("aggregateVersion").asLong());

        // the proposal stays APPLIED, as it was, and no event but the new one
        assertThat(proposalState(id)).isEqualTo(stateBefore);
        assertThat(count("domain_event WHERE type LIKE 'Proposal%'")).isEqualTo(3); // Created, Approved, Applied of the hold; nothing new
    }

    @Test
    void captureDuringTheHoldIsFencedAndAfterReleaseCounts() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        // the hold started 10 minutes ago, so there is room between its start and a release that comes at once
        jdbc.sql("UPDATE capture_hold SET starts_at = starts_at - interval '10 minutes' WHERE proposal_id = :id").param("id", id).update();
        Hold hold = holdOf(id);
        Instant planned = hold.until().minusSeconds(1); // inside the planned hold, long after the release

        service.capture(command("hrel-control", "89fd00005e10001", planned, player));
        assertFenced("hrel-control", player); // before the release the hold fences this moment

        var r = release(MODERATOR, id);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        Instant releasedAt = Instant.parse(json.readTree(r.body()).path("until").asString());
        assertThat(releasedAt).isAfter(hold.starts().plusSeconds(60));

        // at the release and later counts, also when it arrives first; during the hold is still fenced; before it counts
        service.capture(command("hrel-at", "89fd00005e10002", releasedAt, player));
        service.capture(command("hrel-during", "89fd00005e10003", releasedAt.minusSeconds(120), player));
        service.capture(command("hrel-after", "89fd00005e10004", planned, player));
        service.capture(command("hrel-before", "89fd00005e10005", hold.starts().minusSeconds(60), player));

        assertCounted("hrel-at", player);
        assertFenced("hrel-during", player);
        assertCounted("hrel-after", player);
        assertCounted("hrel-before", player);
        assertThat(count("capture")).isEqualTo(3);
    }

    @Test
    void secondReleaseReturns409() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        assertThat(release(MODERATOR, id).statusCode()).isEqualTo(200);
        Hold released = holdOf(id);

        assertProblem(release(MODERATOR, id), 409);
        assertThat(holdOf(id)).isEqualTo(released);
        assertThat(releasedEvents()).isEqualTo(1);

        // two releases at the same moment: one wins, and the player row lock makes the other see the finished hold
        String other = hold(newPlayer());
        long events = releasedEvents();
        List<Call<HttpResponse<String>>> calls = List.of(
                c -> c.call("POST", "/v1/proposals/" + other + "/release", MODERATOR, null),
                c -> c.call("POST", "/v1/proposals/" + other + "/release", "Bearer dev-admin", null));
        var answers = together(calls);

        assertThat(answers.stream().map(HttpResponse::statusCode).sorted().toList()).containsExactly(200, 409);
        var winner = answers.stream().filter(a -> a.statusCode() == 200).findFirst().orElseThrow();
        var loser = answers.stream().filter(a -> a.statusCode() == 409).findFirst().orElseThrow();
        assertProblem(loser, 409);
        assertThat(holdOf(other).until()).isEqualTo(Instant.parse(json.readTree(winner.body()).path("until").asString()));
        assertThat(releasedEvents()).isEqualTo(events + 1);
        assertThat(outbox("CaptureHoldReleased").getLast().path("proposalId").asString()).isEqualTo(other);
    }

    @Test
    void finishedHoldAndOtherProposalTypesReturn409() throws Exception {
        String player = newPlayer();
        String finished = hold(player);
        // the hold ended 10 minutes ago
        jdbc.sql("UPDATE capture_hold SET starts_at = starts_at - interval '30 minutes', until = starts_at - interval '10 minutes' WHERE proposal_id = :id")
                .param("id", finished).update();
        Hold hold = holdOf(finished);
        assertThat(hold.until()).isBefore(Instant.now());

        var sanction = json.createObjectNode().put("type", "SANCTION").put("level", "WARN").put("rationale", "Teleports with mock location")
                .put("dedupeKey", "hrel-" + UUID.randomUUID());
        sanction.putArray("playerIds").add(player);
        sanction.putArray("caseIds").add("case_" + UUID.randomUUID());
        var dismissal = json.createObjectNode().put("type", "CASE_DISMISSAL").put("pattern", "jitter at the station")
                .put("rationale", "Not a teleport").put("dedupeKey", "hrel-" + UUID.randomUUID());
        dismissal.putArray("caseIds").add("case_" + UUID.randomUUID());
        List<String> pending = new ArrayList<>();
        for (ObjectNode body : List.of(sanction, dismissal)) {
            var r = propose(http, body);
            assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
            pending.add(json.readTree(r.body()).path("proposalId").asString());
        }
        List<String> all = new ArrayList<>(pending);
        all.add(finished);
        List<String> states = all.stream().map(this::proposalState).toList();
        assertThat(states.subList(0, 2)).containsExactly("SANCTION/PENDING/1/-", "CASE_DISMISSAL/PENDING/1/-");
        long events = count("domain_event");

        for (String id : all) {
            var r = release(MODERATOR, id);
            assertProblem(r, 409);
            assertThat(json.readTree(r.body()).path("detail").asString()).contains(id);
        }

        assertThat(all.stream().map(this::proposalState).toList()).isEqualTo(states);
        assertThat(holdOf(finished)).isEqualTo(hold);
        assertThat(count("sanction WHERE player_id = '" + player + "'")).isZero();
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(releasedEvents()).isZero();
    }

    @Test
    void unknownProposalReturns404() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        Hold hold = holdOf(id);
        long events = count("domain_event");

        for (String unknown : List.of("prop_" + UUID.randomUUID(), "nope")) {
            var r = release(MODERATOR, unknown);
            assertProblem(r, 404);
            assertThat(json.readTree(r.body()).path("detail").asString()).contains(unknown);
        }

        assertThat(holdOf(id)).isEqualTo(hold);
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(releasedEvents()).isZero();
    }

    @Test
    void releaseNeedsAModerator() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        Hold hold = holdOf(id);
        long events = count("domain_event");

        assertProblem(release("Bearer dev-" + player, id), 403);
        assertProblem(release(PROPOSER, id), 403);
        assertProblem(release(null, id), 401);

        assertThat(holdOf(id)).isEqualTo(hold);
        assertThat(count("domain_event")).isEqualTo(events);

        // the same call by an admin works, so the 403 above is about the role
        var r = release("Bearer dev-admin", id);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(outbox("CaptureHoldReleased").getFirst().path("releasedBy").asString()).isEqualTo("admin");
    }

    @Test
    void releaseDoesNotResetTheHourLimit() throws Exception {
        String player = newPlayer();
        String id = hold(player);
        assertThat(release(MODERATOR, id).statusCode()).isEqualTo(200);

        var again = propose(http, holdBody(player));

        assertProblem(again, 409);
        assertThat(json.readTree(again.body()).path("detail").asString()).contains("last 60 minutes");
        assertThat(count("capture_hold WHERE player_id = '" + player + "'")).isEqualTo(1);
        assertThat(count("proposal WHERE target_ref = '" + player + "'")).isEqualTo(1);
        assertThat(count("domain_event WHERE type = 'CaptureHoldApplied'")).isEqualTo(1);
    }

    @Test
    void twentyConcurrentHoldsOfOnePlayerApplyOne() throws Exception {
        // Several rounds, each with a fresh player: without the player row lock the overlap shows within a round or two.
        for (int round = 0; round < 5; round++) {
            String player = newPlayer();
            List<Call<HttpResponse<String>>> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String body = holdBody(player).toString(); // each has its own dedupeKey
                calls.add(c -> c.call("POST", "/v1/proposals", PROPOSER, body));
            }

            var answers = together(calls);

            List<Integer> statuses = answers.stream().map(HttpResponse::statusCode).toList();
            assertThat(statuses).as("round %d: %s", round, answers.stream().map(HttpResponse::body).distinct().toList())
                    .filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).as("round %d", round).filteredOn(s -> s == 409).hasSize(19);
            String created = json.readTree(answers.stream().filter(a -> a.statusCode() == 201).findFirst().orElseThrow().body())
                    .path("proposalId").asString();
            assertThat(jdbc.sql("SELECT proposal_id FROM capture_hold WHERE player_id = :p").param("p", player)
                    .query(String.class).list()).as("round %d capture_hold", round).containsExactly(created);
            assertThat(jdbc.sql("SELECT id FROM proposal WHERE target_ref = :p").param("p", player).query(String.class).list())
                    .as("round %d proposal", round).containsExactly(created);
            assertThat(jdbc.sql("SELECT payload ->> 'proposalId' FROM domain_event WHERE type = 'CaptureHoldApplied' AND key = :p")
                    .param("p", player).query(String.class).list()).as("round %d CaptureHoldApplied", round).containsExactly(created);
        }
    }
}
