package cityconquest.ledger.hazard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import cityconquest.ledger.capture.CaptureCommand;
import cityconquest.ledger.capture.CaptureService;
import cityconquest.ledger.hex.Region;
import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.node.ObjectNode;

/**
 * H3: a sanction approval races a capture that names the sanctioned player. 1,000 runs, each with its own player (joined
 * over HTTP) and its own hex. Per run two threads wait on a latch: one approves the PENDING SANCTION over HTTP, the other
 * calls CaptureService.capture with the player as only contributor (sanctionVersion 0, engineTs = latch time + 50 ms).
 * Allowed: refused SANCTIONED; accepted and then REVERTED with a CaptureReverted; or accepted with engine_ts before the
 * sanction's starts_at. Never an ACCEPTED capture naming the player with engine_ts at or after starts_at.
 * Players "h3r_nnnn" and hexes "89fd3..." are private to this class (the fixture players are not touched).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class H3SanctionRaceIT extends LedgerIntegrationTest {
    private static final long SEED = 3L;
    private static final int RUNS = 1000;

    @Value("${local.server.port}") int port;
    @Autowired CaptureService service;

    @Test
    void sanctionedContributorNeverCounts() throws Exception {
        Http http = new Http(port);
        Random random = new Random(SEED); // only decides which of the two threads is submitted first
        Map<String, Integer> outcomes = new TreeMap<>();
        List<String> failures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < RUNS; i++) {
                String player = "h3r_%04d".formatted(i);
                String h3 = HazardSupport.h3("fd3%03x".formatted(i), "000001");
                join(http, player, "h3r-%04d".formatted(i));
                String proposalId = propose(http, player);

                CountDownLatch go = new CountDownLatch(1);
                Instant latch = Instant.now();
                String captureId = "h3-cap-" + i;
                var command = new CaptureCommand(captureId, h3, Region.of(h3), "RED", null, 0L,
                        List.of(new CaptureCommand.Contributor(player, 0)), latch.plusMillis(50).truncatedTo(ChronoUnit.MILLIS).toString());
                java.util.concurrent.Callable<String> approve = () -> {
                    go.await();
                    var r = http.call("POST", "/v1/proposals/" + proposalId + "/approve", "Bearer dev-moderator", null);
                    return r.statusCode() == 200 ? null : "approve " + r.statusCode() + " " + r.body();
                };
                java.util.concurrent.Callable<String> capture = () -> {
                    go.await();
                    service.capture(command);
                    return null;
                };
                boolean approveFirst = random.nextBoolean();
                Future<String> a = pool.submit(approveFirst ? approve : capture);
                Future<String> b = pool.submit(approveFirst ? capture : approve);
                Thread.sleep(5); // both threads are parked on the latch
                go.countDown();
                List<String> errors = new ArrayList<>();
                for (Future<String> f : List.of(a, b)) {
                    try {
                        String e = f.get();
                        if (e != null) {
                            errors.add(e);
                        }
                    } catch (Exception e) {
                        errors.add(String.valueOf(e.getCause()));
                    }
                }
                if (!errors.isEmpty()) {
                    outcomes.merge("ERROR", 1, Integer::sum);
                    failures.add("run " + i + " " + player + ": " + errors);
                    continue;
                }
                String outcome = classify(player, captureId, failures, i);
                outcomes.merge(outcome, 1, Integer::sum);
            }
        } finally {
            pool.shutdownNow();
        }
        System.out.printf("H3 seed=%d runs=%d outcomes=%s%n", SEED, RUNS, outcomes);
        assertThat(failures).as("runs that broke the rule (counts %s)", outcomes).isEmpty();
        assertThat(outcomes.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(RUNS);
    }

    private void join(Http http, String player, String handle) throws Exception {
        var r = http.call("POST", "/v1/players", "Bearer dev-" + player, "{\"handle\":\"" + handle + "\",\"teamId\":\"BLUE\"}");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    }

    private String propose(Http http, String player) throws Exception {
        ObjectNode body = json.createObjectNode();
        body.put("type", "SANCTION");
        body.putArray("playerIds").add(player);
        body.put("level", "SUSPEND_24H");
        body.putArray("caseIds").add("case_" + UUID.randomUUID());
        body.put("rationale", "Teleports with mock location");
        body.put("dedupeKey", "h3-" + player);
        var r = http.call("POST", "/v1/proposals", "Bearer dev-mcp-proposer", body.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return json.readTree(r.body()).path("proposalId").asString();
    }

    /** One of REFUSED_SANCTIONED, ACCEPTED_THEN_REVERTED, STANDS_BEFORE_STARTS_AT; a violation is added to failures. */
    private String classify(String player, String captureId, List<String> failures, int run) {
        OffsetDateTime startsAt = jdbc.sql("SELECT starts_at FROM sanction WHERE player_id = :p").param("p", player)
                .query(OffsetDateTime.class).single();
        var row = jdbc.sql("SELECT status, engine_ts FROM capture WHERE id = :id").param("id", captureId)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getObject(2, OffsetDateTime.class))).list();
        if (row.isEmpty()) {
            List<String> reasons = jdbc.sql("SELECT payload->>'reason' FROM domain_event WHERE type = 'CaptureRejected' AND payload->>'captureId' = :id")
                    .param("id", captureId).query(String.class).list();
            if (reasons.equals(List.of("SANCTIONED"))) {
                return "REFUSED_SANCTIONED";
            }
            failures.add("run " + run + " " + player + ": no capture row and rejections " + reasons);
            return "VIOLATION";
        }
        String status = row.getFirst().getKey();
        OffsetDateTime engineTs = row.getFirst().getValue();
        if (status.equals("REVERTED")) {
            if (count("domain_event WHERE type = 'CaptureReverted' AND payload->>'captureId' = '" + captureId + "'") == 1) {
                return "ACCEPTED_THEN_REVERTED";
            }
            failures.add("run " + run + " " + player + ": REVERTED without exactly one CaptureReverted");
            return "VIOLATION";
        }
        if (engineTs.isBefore(startsAt)) {
            return "STANDS_BEFORE_STARTS_AT";
        }
        failures.add("run " + run + " " + player + ": ACCEPTED capture " + captureId + " with engine_ts " + engineTs
                + " >= sanction starts_at " + startsAt);
        return "VIOLATION";
    }
}
