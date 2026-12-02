package cityconquest.ledger.proposal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Proposals over real HTTP in dev mode. The player, proposal and sanction tables are not truncated, so each case uses
 * fresh players and dedupe keys, and reads the outbox by proposalId.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ProposalsIT extends LedgerIntegrationTest {
    private static final String PROPOSER = "dev-mcp-proposer";
    private static final String MODERATOR = "dev-moderator";
    private static final String ADMIN = "dev-admin";

    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();

    // ---- http ----

    /** POST with a bearer token; {@code headers} are name, value pairs. A null body sends none. */
    private HttpResponse<String> post(String path, String token, String body, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            b.header("Content-Type", "application/json");
        }
        for (int i = 0; i < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        b.POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** POST /v1/proposals as the agent, with Idempotency-Key equal to the dedupeKey. */
    private HttpResponse<String> propose(ObjectNode body) throws Exception {
        return post("/v1/proposals", PROPOSER, body.toString(), "Idempotency-Key", body.path("dedupeKey").asString());
    }

    private HttpResponse<String> approve(String id, String token) throws Exception {
        return post("/v1/proposals/" + id + "/approve", token, null);
    }

    private HttpResponse<String> reject(String id, String token) throws Exception {
        return post("/v1/proposals/" + id + "/reject", token, null);
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(r.body()).path("status").asInt()).isEqualTo(status);
    }

    private String created(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        return json.readTree(r.body()).path("proposalId").asString();
    }

    /** Runs the calls at the same moment (all threads wait at a latch) and returns their answers. */
    private List<HttpResponse<String>> race(List<Callable<HttpResponse<String>>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (var call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<HttpResponse<String>> answers = new ArrayList<>();
            for (var f : futures) {
                answers.add(f.get(30, TimeUnit.SECONDS));
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- fixtures: players and request bodies ----

    private String newPlayer() throws Exception {
        String id = "pl_" + UUID.randomUUID();
        String handle = "h" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        var r = post("/v1/players", "dev-" + id, "{\"handle\":\"" + handle + "\",\"teamId\":\"RED\"}");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return id;
    }

    private static String key() {
        return "k-" + UUID.randomUUID();
    }

    private ObjectNode sanction(String level, String... players) {
        ObjectNode b = json.createObjectNode();
        b.put("type", "SANCTION");
        var ids = b.putArray("playerIds");
        for (String p : players) {
            ids.add(p);
        }
        b.put("level", level);
        b.putArray("caseIds").add("case_" + UUID.randomUUID());
        b.put("rationale", "Teleports with mock location");
        b.put("dedupeKey", key());
        return b;
    }

    private ObjectNode dismissal(String... cases) {
        ObjectNode b = json.createObjectNode();
        b.put("type", "CASE_DISMISSAL");
        var ids = b.putArray("caseIds");
        for (String c : cases) {
            ids.add(c);
        }
        b.put("pattern", "teleport-burst");
        b.put("rationale", "Known false positive");
        b.put("dedupeKey", key());
        return b;
    }

    private ObjectNode hold(String player, int minutes) {
        ObjectNode b = json.createObjectNode();
        b.put("type", "CAPTURE_HOLD");
        b.put("playerId", player);
        b.put("minutes", minutes);
        b.put("caseId", "case_" + UUID.randomUUID());
        b.put("dedupeKey", key());
        return b;
    }

    // ---- reading the database ----

    private record Ev(String type, String key, String aggregateId, long aggregateVersion, JsonNode payload) {}

    /** Every outbox row whose payload carries this proposalId (proposal events, PlayerSanctioned, CaptureHoldApplied), oldest first. */
    private List<Ev> events(String proposalId) {
        return jdbc.sql("""
                SELECT type, key, aggregate_id, aggregate_version, payload::text FROM domain_event
                WHERE payload->>'proposalId' = :id ORDER BY seq""").param("id", proposalId)
                .query((rs, n) -> new Ev(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        json.readTree(rs.getString(5))))
                .list();
    }

    private Ev only(List<Ev> events, String type) {
        var found = events.stream().filter(e -> e.type().equals(type)).toList();
        assertThat(found).as("events of type " + type + " in " + events.stream().map(Ev::type).toList()).hasSize(1);
        return found.getFirst();
    }

    private Map<String, Object> proposal(String id) {
        return jdbc.sql("SELECT status, version, decided_by FROM proposal WHERE id = :id").param("id", id)
                .query().singleRow();
    }

    private long sanctionVersion(String player) {
        return jdbc.sql("SELECT sanction_version FROM player WHERE id = :id").param("id", player).query(Long.class).single();
    }

    private record Sanction(String id, String level, OffsetDateTime startsAt, OffsetDateTime endsAt, String proposalId) {}

    private List<Sanction> sanctions(String player) {
        return jdbc.sql("SELECT id, level, starts_at, ends_at, proposal_id FROM sanction WHERE player_id = :p")
                .param("p", player)
                .query((rs, n) -> new Sanction(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class),
                        rs.getObject(4, OffsetDateTime.class), rs.getString(5)))
                .list();
    }

    private long holds(String player) {
        return count("capture_hold WHERE player_id = '" + player + "'");
    }

    /** Totals that no rejected or repeated request may move. */
    private List<Long> totals() {
        return List.of(count("proposal"), count("domain_event"), count("sanction"), count("capture_hold"));
    }

    private static TreeSet<String> fields(JsonNode n) {
        return new TreeSet<>(n.propertyNames());
    }

    private void assertShape(JsonNode event, String fixture) {
        assertThat(fields(event)).as("fields of the " + fixture + " fixture").isEqualTo(fields(Fixtures.read(fixture)));
    }

    private void assertNear(String instant) {
        assertThat(Instant.parse(instant)).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));
    }

    /** Creates a SANCTION for these players and approves it as the moderator. */
    private String sanctioned(String level, String... players) throws Exception {
        String id = created(propose(sanction(level, players)), 201);
        assertThat(approve(id, MODERATOR).statusCode()).isEqualTo(200);
        return id;
    }

    // ---- create ----

    @Test
    void sanctionProposalIsCreatedPending() throws Exception {
        String player = newPlayer();
        String run = "run_" + UUID.randomUUID();
        ObjectNode body = sanction("SUSPEND_24H", player);
        long before = count("proposal");

        var r = post("/v1/proposals", PROPOSER, body.toString(), "Idempotency-Key", body.path("dedupeKey").asString(),
                "X-Agent-Run-Id", run);

        JsonNode a = json.readTree(r.body());
        String id = created(r, 201);
        assertThat(id).startsWith("prop_");
        assertThat(a.path("status").asString()).isEqualTo("PENDING");
        assertThat(a.path("dedupeKey").asString()).isEqualTo(body.path("dedupeKey").asString());
        assertThat(a.has("duplicateOf")).isTrue();
        assertThat(a.path("duplicateOf").isNull()).isTrue();

        assertThat(count("proposal")).isEqualTo(before + 1);
        var row = jdbc.sql("""
                SELECT type, target_ref, status, dedupe_key, decided_by, version, rationale, payload::text, evidence::text,
                       created_at FROM proposal WHERE id = :id""").param("id", id).query().singleRow();
        assertThat(row).containsEntry("type", "SANCTION").containsEntry("target_ref", player)
                .containsEntry("status", "PENDING").containsEntry("dedupe_key", body.path("dedupeKey").asString())
                .containsEntry("version", 1L).containsEntry("rationale", "Teleports with mock location");
        assertThat(row.get("decided_by")).isNull();
        assertThat(row.get("created_at")).isNotNull();
        JsonNode payload = json.readTree((String) row.get("payload"));
        assertThat(payload.path("playerIds").get(0).asString()).isEqualTo(player);
        assertThat(payload.path("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(payload.path("agentRunId").asString()).isEqualTo(run);
        assertThat(json.readTree((String) row.get("evidence")).path("caseIds")).isEqualTo(body.path("caseIds"));

        var events = events(id);
        assertThat(events).hasSize(1);
        Ev e = events.getFirst();
        assertThat(e.type()).isEqualTo("ProposalCreated");
        assertThat(e.key()).isEqualTo(id);
        assertThat(e.aggregateId()).isEqualTo(id);
        assertThat(e.aggregateVersion()).isEqualTo(1);
        JsonNode p = e.payload();
        assertShape(p, "proposal-created");
        assertThat(p.path("type").asString()).isEqualTo("ProposalCreated");
        assertThat(p.path("aggregateId").asString()).isEqualTo(id);
        assertThat(p.path("aggregateVersion").asLong()).isEqualTo(1);
        assertThat(p.path("proposalId").asString()).isEqualTo(id);
        assertThat(p.path("proposalType").asString()).isEqualTo("SANCTION");
        assertThat(p.path("status").asString()).isEqualTo("PENDING");
        assertThat(p.path("dedupeKey").asString()).isEqualTo(body.path("dedupeKey").asString());
        assertThat(p.path("playerIds")).isEqualTo(body.path("playerIds"));
        assertThat(p.path("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(p.path("caseIds")).isEqualTo(body.path("caseIds"));
        assertThat(p.path("rationale").asString()).isEqualTo("Teleports with mock location");
        assertThat(p.path("agentRunId").asString()).isEqualTo(run);
        assertThat(p.path("eventId").asString()).isEqualTo(jdbc.sql("SELECT event_id FROM domain_event WHERE aggregate_id = :id")
                .param("id", id).query(String.class).single());
        assertNear(p.path("occurredAt").asString());
        assertThat(p.path("ledgerTs").asString()).endsWith("Z");
    }

    @Test
    void sameDedupeKeyReturnsTheExistingProposal() throws Exception {
        String player = newPlayer();
        ObjectNode body = sanction("WARN", player);
        String id = created(propose(body), 201);
        List<Long> before = totals();

        ObjectNode again = body.deepCopy();
        again.put("rationale", "A different text for the same key");
        var r = propose(again);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode a = json.readTree(r.body());
        assertThat(a.path("proposalId").asString()).isEqualTo(id);
        assertThat(a.path("duplicateOf").asString()).isEqualTo(id);
        assertThat(a.path("status").asString()).isEqualTo("PENDING");
        assertThat(a.path("dedupeKey").asString()).isEqualTo(body.path("dedupeKey").asString());
        assertThat(totals()).isEqualTo(before);
        assertThat(count("proposal WHERE dedupe_key = '" + body.path("dedupeKey").asString() + "'")).isEqualTo(1);
        assertThat(events(id)).hasSize(1);

        // the answer carries the current status
        approve(id, MODERATOR);
        List<Long> afterApprove = totals();
        var later = propose(again);
        assertThat(later.statusCode()).isEqualTo(200);
        assertThat(json.readTree(later.body()).path("status").asString()).isEqualTo("APPLIED");
        assertThat(json.readTree(later.body()).path("duplicateOf").asString()).isEqualTo(id);
        assertThat(totals()).isEqualTo(afterApprove);
    }

    @Test
    void idempotencyKeyMustEqualDedupeKey() throws Exception {
        String player = newPlayer();
        ObjectNode body = sanction("WARN", player);
        List<Long> before = totals();

        var r = post("/v1/proposals", PROPOSER, body.toString(), "Idempotency-Key", "some-other-key");

        assertProblem(r, 400);
        assertThat(totals()).isEqualTo(before);
        // the same body with the matching header goes through, so the 400 was about the header only
        assertThat(propose(body).statusCode()).isEqualTo(201);
    }

    @Test
    void dedupeKeyMayContainAtAndHashButNotSpaceOrSlash() throws Exception {
        ObjectNode dismiss = dismissal("case_" + UUID.randomUUID());
        dismiss.put("dedupeKey", "dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-02");
        String id = created(propose(dismiss), 201);
        var again = propose(dismiss);
        assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
        assertThat(json.readTree(again.body()).path("proposalId").asString()).isEqualTo(id);

        ObjectNode sanction = sanction("WARN", newPlayer());
        sanction.put("dedupeKey", "sanction:TELEPORT_MOCK:2026-12-02#2");
        created(propose(sanction), 201);

        String player = newPlayer();
        List<Long> before = totals();
        for (String bad : List.of("has space", "a/b")) {
            ObjectNode b = sanction("WARN", player);
            b.put("dedupeKey", bad);
            assertProblem(propose(b), 400);
        }
        assertThat(totals()).isEqualTo(before);
    }

    @Test
    void invalidProposalsReturn400() throws Exception {
        String player = newPlayer();
        Map<String, ObjectNode> bad = new LinkedHashMap<>();
        class Add {
            void to(String name, ObjectNode base, Consumer<ObjectNode> change) {
                ObjectNode b = base.deepCopy();
                change.accept(b);
                bad.put(name, b);
            }
        }
        Add add = new Add();
        ObjectNode s = sanction("WARN", player);
        ObjectNode d = dismissal("case_1");
        ObjectNode h = hold(player, 5);

        // type and dedupeKey
        add.to("type missing", s, b -> b.remove("type"));
        add.to("type unknown", s, b -> b.put("type", "MASK_HEX"));
        add.to("type in lower case", s, b -> b.put("type", "sanction"));
        add.to("dedupeKey missing", s, b -> b.remove("dedupeKey"));
        add.to("dedupeKey empty", s, b -> b.put("dedupeKey", ""));
        add.to("dedupeKey with a space", s, b -> b.put("dedupeKey", "has space"));
        add.to("dedupeKey with a slash", s, b -> b.put("dedupeKey", "a/b"));
        add.to("dedupeKey of 201 characters", s, b -> b.put("dedupeKey", "k".repeat(201)));

        // SANCTION
        add.to("SANCTION playerIds missing", s, b -> b.remove("playerIds"));
        add.to("SANCTION playerIds empty", s, b -> b.putArray("playerIds"));
        add.to("SANCTION 11 playerIds", s, b -> {
            var ids = b.putArray("playerIds");
            for (int i = 0; i < 11; i++) {
                ids.add("pl_" + UUID.randomUUID());
            }
        });
        add.to("SANCTION playerIds repeat an id", s, b -> b.putArray("playerIds").add(player).add(player));
        add.to("SANCTION a blank player id", s, b -> b.putArray("playerIds").add(" "));
        add.to("SANCTION unknown player", s, b -> b.putArray("playerIds").add("pl_" + UUID.randomUUID()));
        add.to("SANCTION one known and one unknown player", s, b -> b.putArray("playerIds").add(player).add("pl_" + UUID.randomUUID()));
        add.to("SANCTION level missing", s, b -> b.remove("level"));
        add.to("SANCTION level unknown", s, b -> b.put("level", "BAN"));
        add.to("SANCTION caseIds missing", s, b -> b.remove("caseIds"));
        add.to("SANCTION caseIds empty", s, b -> b.putArray("caseIds"));
        add.to("SANCTION 51 caseIds", s, b -> {
            var ids = b.putArray("caseIds");
            for (int i = 0; i < 51; i++) {
                ids.add("case_" + i);
            }
        });
        add.to("SANCTION a blank case id", s, b -> b.putArray("caseIds").add(""));
        add.to("SANCTION rationale missing", s, b -> b.remove("rationale"));
        add.to("SANCTION rationale blank", s, b -> b.put("rationale", "   "));
        add.to("SANCTION rationale of 2001 characters", s, b -> b.put("rationale", "r".repeat(2001)));

        // CASE_DISMISSAL
        add.to("CASE_DISMISSAL caseIds missing", d, b -> b.remove("caseIds"));
        add.to("CASE_DISMISSAL caseIds empty", d, b -> b.putArray("caseIds"));
        add.to("CASE_DISMISSAL 51 caseIds", d, b -> {
            var ids = b.putArray("caseIds");
            for (int i = 0; i < 51; i++) {
                ids.add("case_" + i);
            }
        });
        add.to("CASE_DISMISSAL pattern missing", d, b -> b.remove("pattern"));
        add.to("CASE_DISMISSAL pattern blank", d, b -> b.put("pattern", " "));
        add.to("CASE_DISMISSAL pattern of 201 characters", d, b -> b.put("pattern", "p".repeat(201)));
        add.to("CASE_DISMISSAL rationale missing", d, b -> b.remove("rationale"));
        add.to("CASE_DISMISSAL rationale blank", d, b -> b.put("rationale", ""));
        add.to("CASE_DISMISSAL rationale of 2001 characters", d, b -> b.put("rationale", "r".repeat(2001)));

        // CAPTURE_HOLD
        add.to("CAPTURE_HOLD playerId missing", h, b -> b.remove("playerId"));
        add.to("CAPTURE_HOLD playerId blank", h, b -> b.put("playerId", " "));
        add.to("CAPTURE_HOLD unknown player", h, b -> b.put("playerId", "pl_" + UUID.randomUUID()));
        add.to("CAPTURE_HOLD minutes missing", h, b -> b.remove("minutes"));
        add.to("CAPTURE_HOLD minutes 0", h, b -> b.put("minutes", 0));
        add.to("CAPTURE_HOLD minutes negative", h, b -> b.put("minutes", -3));
        add.to("CAPTURE_HOLD minutes 11", h, b -> b.put("minutes", 11));
        add.to("CAPTURE_HOLD caseId missing", h, b -> b.remove("caseId"));
        add.to("CAPTURE_HOLD caseId blank", h, b -> b.put("caseId", " "));
        add.to("CAPTURE_HOLD rationale of 2001 characters", h, b -> b.put("rationale", "r".repeat(2001)));

        List<Long> before = totals();
        SoftAssertions.assertSoftly(soft -> {
            bad.forEach((name, body) -> {
                try {
                    // no Idempotency-Key header: the body alone is under test
                    var r = post("/v1/proposals", PROPOSER, body.toString());
                    soft.assertThat(r.statusCode()).as(name + " status, body " + r.body()).isEqualTo(400);
                    soft.assertThat(r.headers().firstValue("Content-Type").orElse("")).as(name + " content type")
                            .startsWith("application/problem+json");
                    soft.assertThat(totals()).as(name + " must store and emit nothing").isEqualTo(before);
                } catch (Exception e) {
                    soft.fail(name + " threw " + e);
                }
            });
        });
        assertThat(bad).hasSizeGreaterThanOrEqualTo(40);
    }

    // ---- approve and reject ----

    @Test
    void approveAppliesSanctionAndBumpsSanctionVersion() throws Exception {
        String player = newPlayer();
        assertThat(sanctionVersion(player)).isZero();
        String id = created(propose(sanction("SUSPEND_24H", player)), 201);

        var r = approve(id, MODERATOR);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode a = json.readTree(r.body());
        assertThat(a.path("proposalId").asString()).isEqualTo(id);
        assertThat(a.path("status").asString()).isEqualTo("APPLIED");
        assertThat(a.path("version").asLong()).isEqualTo(3);
        assertThat(proposal(id)).containsEntry("status", "APPLIED").containsEntry("version", 3L)
                .containsEntry("decided_by", "moderator");

        assertThat(sanctionVersion(player)).isEqualTo(1);
        var rows = sanctions(player);
        assertThat(rows).hasSize(1);
        Sanction row = rows.getFirst();
        assertThat(row.id()).startsWith("san_");
        assertThat(row.level()).isEqualTo("SUSPEND_24H");
        assertThat(row.proposalId()).isEqualTo(id);
        assertThat(row.endsAt()).isNotNull();
        assertThat(Duration.between(row.startsAt(), row.endsAt())).isEqualTo(Duration.ofHours(24));

        var events = events(id);
        assertThat(events.stream().map(Ev::type).toList()) // the order inside the transaction is not part of the seam
                .containsExactlyInAnyOrder("ProposalCreated", "ProposalApproved", "ProposalApplied", "PlayerSanctioned");
        Ev approved = only(events, "ProposalApproved");
        assertThat(approved.key()).isEqualTo(id);
        assertThat(approved.aggregateId()).isEqualTo(id);
        assertThat(approved.aggregateVersion()).isEqualTo(2);
        assertShape(approved.payload(), "proposal-approved");
        assertThat(approved.payload().path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(approved.payload().path("proposalType").asString()).isEqualTo("SANCTION");
        assertThat(approved.payload().path("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.payload().path("decidedBy").asString()).isEqualTo("moderator");
        assertNear(approved.payload().path("occurredAt").asString());

        Ev applied = only(events, "ProposalApplied");
        assertThat(applied.key()).isEqualTo(id);
        assertThat(applied.aggregateVersion()).isEqualTo(3);
        assertShape(applied.payload(), "proposal-applied");
        assertThat(applied.payload().path("aggregateVersion").asLong()).isEqualTo(3);
        assertThat(applied.payload().path("proposalType").asString()).isEqualTo("SANCTION");
        assertThat(applied.payload().path("status").asString()).isEqualTo("APPLIED");
        assertThat(applied.payload().path("outcome").path("sanctionedPlayers").get(0).asString()).isEqualTo(player);
        assertThat(applied.payload().path("outcome").path("sanctionedPlayers")).hasSize(1);

        Ev sanctioned = only(events, "PlayerSanctioned");
        assertThat(sanctioned.key()).isEqualTo(player);
        assertThat(sanctioned.aggregateId()).isEqualTo(player);
        assertThat(sanctioned.aggregateVersion()).isEqualTo(1);
        JsonNode p = sanctioned.payload();
        assertShape(p, "player-sanctioned");
        assertThat(p.path("aggregateVersion").asLong()).isEqualTo(1);
        assertThat(p.path("sanctionVersion").asLong()).isEqualTo(1);
        assertThat(p.path("playerId").asString()).isEqualTo(player);
        assertThat(p.path("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(p.path("sanctionId").asString()).isEqualTo(row.id());
        assertThat(p.path("proposalId").asString()).isEqualTo(id);
        assertThat(Instant.parse(p.path("startsAt").asString())).isEqualTo(row.startsAt().toInstant());
        assertThat(Instant.parse(p.path("endsAt").asString())).isEqualTo(row.endsAt().toInstant());
    }

    @Test
    void approveSanctionOfTwoPlayersGivesTwoSanctionsAndTwoEvents() throws Exception {
        String a = newPlayer();
        String b = newPlayer();
        String id = sanctioned("SUSPEND_7D", a, b);

        assertThat(proposal(id)).containsEntry("status", "APPLIED").containsEntry("version", 3L);
        for (String player : List.of(a, b)) {
            assertThat(sanctionVersion(player)).isEqualTo(1);
            var rows = sanctions(player);
            assertThat(rows).hasSize(1);
            assertThat(rows.getFirst().level()).isEqualTo("SUSPEND_7D");
            assertThat(Duration.between(rows.getFirst().startsAt(), rows.getFirst().endsAt())).isEqualTo(Duration.ofDays(7));
        }
        assertThat(count("sanction WHERE proposal_id = '" + id + "'")).isEqualTo(2);

        var events = events(id);
        var sanctionEvents = events.stream().filter(e -> e.type().equals("PlayerSanctioned")).toList();
        assertThat(sanctionEvents).hasSize(2);
        assertThat(sanctionEvents.stream().map(Ev::key).toList()).containsExactlyInAnyOrder(a, b);
        for (Ev e : sanctionEvents) {
            assertThat(e.aggregateId()).isEqualTo(e.key());
            assertThat(e.aggregateVersion()).isEqualTo(1);
            assertThat(e.payload().path("sanctionVersion").asLong()).isEqualTo(1);
            assertThat(e.payload().path("sanctionId").asString())
                    .isEqualTo(sanctions(e.key()).getFirst().id());
        }
        assertThat(only(events, "ProposalApplied").payload().path("outcome").path("sanctionedPlayers"))
                .extracting(JsonNode::asString).containsExactlyInAnyOrder(a, b);
        assertThat(events).hasSize(5); // Created, Approved, Applied and the two PlayerSanctioned

        // a second sanction of the same player counts on from the stored version
        sanctioned("WARN", a);
        assertThat(sanctionVersion(a)).isEqualTo(2);
        assertThat(sanctionVersion(b)).isEqualTo(1);
        assertThat(sanctions(a)).hasSize(2);

        // WARN and SHADOW_FLAG never end
        for (String level : List.of("WARN", "SHADOW_FLAG")) {
            String player = newPlayer();
            String proposalId = sanctioned(level, player);
            assertThat(sanctions(player).getFirst().endsAt()).as(level + " ends_at").isNull();
            JsonNode event = only(events(proposalId), "PlayerSanctioned").payload();
            assertThat(event.has("endsAt")).as(level + " endsAt present").isTrue();
            assertThat(event.path("endsAt").isNull()).as(level + " endsAt null").isTrue();
        }
    }

    @Test
    void secondApproveReturns409AndChangesNothing() throws Exception {
        String player = newPlayer();
        String id = sanctioned("SUSPEND_24H", player);
        var proposalBefore = proposal(id);
        long sanctionsBefore = sanctions(player).size();
        long versionBefore = sanctionVersion(player);
        long eventsBefore = count("domain_event");
        List<Long> totalsBefore = totals();
        assertThat(proposalBefore).containsEntry("status", "APPLIED").containsEntry("version", 3L);
        assertThat(sanctionsBefore).isEqualTo(1);
        assertThat(versionBefore).isEqualTo(1);

        var second = approve(id, ADMIN);
        assertProblem(second, 409);
        assertThat(second.body()).contains("APPLIED");
        var rejectAfter = reject(id, MODERATOR);
        assertProblem(rejectAfter, 409);
        assertThat(rejectAfter.body()).contains("APPLIED");

        assertThat(proposal(id)).isEqualTo(proposalBefore); // status, version and decided_by (still "moderator")
        assertThat(sanctions(player)).hasSize((int) sanctionsBefore);
        assertThat(sanctionVersion(player)).isEqualTo(versionBefore);
        assertThat(count("domain_event")).isEqualTo(eventsBefore);
        assertThat(events(id)).hasSize(4);
        assertThat(totals()).isEqualTo(totalsBefore);
    }

    @Test
    void concurrentApproveAndRejectDecideOnce() throws Exception {
        for (int round = 0; round < 3; round++) {
            String player = newPlayer();
            String id = created(propose(sanction("SUSPEND_24H", player)), 201);

            var answers = race(List.of(() -> approve(id, MODERATOR), () -> reject(id, ADMIN)));

            assertThat(answers.stream().map(HttpResponse::statusCode).sorted().toList()).as("round " + round + ": " + answers)
                    .containsExactly(200, 409);
            boolean approved = answers.get(0).statusCode() == 200;
            var events = events(id);
            if (approved) {
                assertThat(proposal(id)).containsEntry("status", "APPLIED").containsEntry("version", 3L);
                assertThat(sanctions(player)).hasSize(1);
                assertThat(sanctionVersion(player)).isEqualTo(1);
                assertThat(events.stream().map(Ev::type).toList())
                        .containsExactlyInAnyOrder("ProposalCreated", "ProposalApproved", "ProposalApplied", "PlayerSanctioned");
            } else {
                assertThat(proposal(id)).containsEntry("status", "REJECTED").containsEntry("version", 2L);
                assertThat(sanctions(player)).isEmpty();
                assertThat(sanctionVersion(player)).isZero();
                assertThat(events.stream().map(Ev::type).toList()).containsExactlyInAnyOrder("ProposalCreated", "ProposalRejected");
            }
        }
    }

    @Test
    void rejectSetsRejectedAndAppliesNothing() throws Exception {
        String player = newPlayer();
        String id = created(propose(sanction("SUSPEND_24H", player)), 201);

        var r = reject(id, MODERATOR);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode a = json.readTree(r.body());
        assertThat(a.path("proposalId").asString()).isEqualTo(id);
        assertThat(a.path("status").asString()).isEqualTo("REJECTED");
        assertThat(a.path("version").asLong()).isEqualTo(2);
        assertThat(proposal(id)).containsEntry("status", "REJECTED").containsEntry("version", 2L)
                .containsEntry("decided_by", "moderator");
        assertThat(sanctions(player)).isEmpty();
        assertThat(sanctionVersion(player)).isZero();

        var events = events(id);
        assertThat(events.stream().map(Ev::type).toList()).containsExactlyInAnyOrder("ProposalCreated", "ProposalRejected");
        Ev rejected = only(events, "ProposalRejected");
        assertThat(rejected.key()).isEqualTo(id);
        assertThat(rejected.aggregateId()).isEqualTo(id);
        assertThat(rejected.aggregateVersion()).isEqualTo(2);
        JsonNode p = rejected.payload();
        assertThat(p.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(p.path("proposalId").asString()).isEqualTo(id);
        assertThat(p.path("proposalType").asString()).isEqualTo("SANCTION");
        assertThat(p.path("status").asString()).isEqualTo("REJECTED");
        assertThat(p.path("decidedBy").asString()).isEqualTo("moderator");
        assertNear(p.path("occurredAt").asString());
        assertThat(p.path("eventId").asString()).isNotBlank();
        assertThat(p.path("ledgerTs").asString()).endsWith("Z");

        // a decided proposal cannot be approved afterwards
        var late = approve(id, MODERATOR);
        assertProblem(late, 409);
        assertThat(late.body()).contains("REJECTED");
        assertThat(proposal(id)).containsEntry("status", "REJECTED").containsEntry("version", 2L);
        assertThat(sanctions(player)).isEmpty();
    }

    @Test
    void unknownProposalReturns404() throws Exception {
        List<Long> before = totals();
        String missing = "prop_" + UUID.randomUUID();

        assertProblem(approve(missing, MODERATOR), 404);
        assertProblem(reject(missing, ADMIN), 404);

        assertThat(totals()).isEqualTo(before);
    }

    @Test
    void dismissalApprovalOnlyChangesStatus() throws Exception {
        String id = created(propose(dismissal("case_a", "case_b")), 201);
        long sanctionsBefore = count("sanction");
        long holdsBefore = count("capture_hold");

        var r = approve(id, MODERATOR);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(json.readTree(r.body()).path("status").asString()).isEqualTo("APPLIED");
        assertThat(json.readTree(r.body()).path("version").asLong()).isEqualTo(3);
        assertThat(proposal(id)).containsEntry("status", "APPLIED").containsEntry("version", 3L)
                .containsEntry("decided_by", "moderator");
        assertThat(count("sanction")).isEqualTo(sanctionsBefore);
        assertThat(count("capture_hold")).isEqualTo(holdsBefore);
        assertThat(count("sanction WHERE proposal_id = '" + id + "'")).isZero();
        assertThat(jdbc.sql("SELECT target_ref FROM proposal WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("teleport-burst");

        var events = events(id);
        assertThat(events.stream().map(Ev::type).toList()).containsExactlyInAnyOrder("ProposalCreated", "ProposalApproved", "ProposalApplied");
        JsonNode created = only(events, "ProposalCreated").payload();
        assertThat(created.path("proposalType").asString()).isEqualTo("CASE_DISMISSAL");
        assertThat(created.path("pattern").asString()).isEqualTo("teleport-burst");
        assertThat(created.path("caseIds")).extracting(JsonNode::asString).containsExactly("case_a", "case_b");
        assertThat(created.has("agentRunId")).as("no X-Agent-Run-Id header was sent").isFalse();
        assertThat(created.has("playerIds")).isFalse();
        JsonNode applied = only(events, "ProposalApplied").payload();
        assertThat(applied.path("proposalType").asString()).isEqualTo("CASE_DISMISSAL");
        assertThat(applied.path("outcome").path("dismissedCases")).extracting(JsonNode::asString)
                .containsExactly("case_a", "case_b");
    }

    // ---- capture hold ----

    @Test
    void captureHoldWithinBoundsIsApplied() throws Exception {
        for (int minutes : new int[] {10, 1}) { // both ends of the allowed range
            String player = newPlayer();
            ObjectNode body = hold(player, minutes);
            String run = "run_" + UUID.randomUUID();

            var r = post("/v1/proposals", PROPOSER, body.toString(), "Idempotency-Key", body.path("dedupeKey").asString(),
                    "X-Agent-Run-Id", run);

            String id = created(r, 201);
            JsonNode a = json.readTree(r.body());
            assertThat(a.path("status").asString()).isEqualTo("APPLIED");
            assertThat(a.path("dedupeKey").asString()).isEqualTo(body.path("dedupeKey").asString());
            assertThat(a.path("duplicateOf").isNull()).isTrue();
            var row = jdbc.sql("SELECT type, target_ref, status, decided_by, version, rationale, payload::text FROM proposal WHERE id = :id")
                    .param("id", id).query().singleRow();
            assertThat(row).containsEntry("type", "CAPTURE_HOLD").containsEntry("target_ref", player)
                    .containsEntry("status", "APPLIED").containsEntry("decided_by", "ledger:auto")
                    .containsEntry("version", 3L).containsEntry("rationale", "");
            JsonNode payload = json.readTree((String) row.get("payload"));
            assertThat(payload.path("playerId").asString()).isEqualTo(player);
            assertThat(payload.path("minutes").asInt()).isEqualTo(minutes);
            assertThat(payload.path("agentRunId").asString()).isEqualTo(run);

            assertThat(holds(player)).isEqualTo(1);
            var hold = jdbc.sql("SELECT starts_at, until, proposal_id FROM capture_hold WHERE player_id = :p").param("p", player)
                    .query((rs, n) -> List.of(rs.getObject(1, OffsetDateTime.class), rs.getObject(2, OffsetDateTime.class),
                            rs.getString(3)))
                    .single();
            Instant startsAt = ((OffsetDateTime) hold.get(0)).toInstant();
            Instant until = ((OffsetDateTime) hold.get(1)).toInstant();
            assertThat(hold.get(2)).isEqualTo(id);
            assertThat(Duration.between(startsAt, until)).isEqualTo(Duration.ofMinutes(minutes));
            assertNear(startsAt.toString());

            var events = events(id);
            assertThat(events.stream().map(Ev::type).toList())
                    .containsExactlyInAnyOrder("ProposalCreated", "ProposalApproved", "ProposalApplied", "CaptureHoldApplied");
            assertThat(count("domain_event WHERE payload->>'proposalId' = '" + id + "'")).isEqualTo(4);

            Ev created = only(events, "ProposalCreated");
            assertThat(created.key()).isEqualTo(id);
            assertThat(created.aggregateVersion()).isEqualTo(1);
            JsonNode c = created.payload();
            assertThat(c.path("proposalType").asString()).isEqualTo("CAPTURE_HOLD");
            assertThat(c.path("status").asString()).isEqualTo("PENDING");
            assertThat(c.path("dedupeKey").asString()).isEqualTo(body.path("dedupeKey").asString());
            assertThat(c.path("playerId").asString()).isEqualTo(player);
            assertThat(c.path("minutes").asInt()).isEqualTo(minutes);
            assertThat(c.path("caseIds")).extracting(JsonNode::asString).containsExactly(body.path("caseId").asString());
            assertThat(c.path("agentRunId").asString()).isEqualTo(run);
            assertThat(c.path("rationale").asString()).isEmpty();

            Ev approved = only(events, "ProposalApproved");
            assertThat(approved.key()).isEqualTo(id);
            assertThat(approved.aggregateVersion()).isEqualTo(2);
            assertShape(approved.payload(), "proposal-approved");
            assertThat(approved.payload().path("status").asString()).isEqualTo("APPROVED");
            assertThat(approved.payload().path("decidedBy").asString()).isEqualTo("ledger:auto");
            assertThat(approved.payload().path("proposalType").asString()).isEqualTo("CAPTURE_HOLD");

            Ev applied = only(events, "ProposalApplied");
            assertThat(applied.key()).isEqualTo(id);
            assertThat(applied.aggregateVersion()).isEqualTo(3);
            assertShape(applied.payload(), "proposal-applied");
            assertThat(applied.payload().path("status").asString()).isEqualTo("APPLIED");
            assertThat(Instant.parse(applied.payload().path("outcome").path("holdUntil").asString())).isEqualTo(until);

            Ev held = only(events, "CaptureHoldApplied");
            assertThat(held.key()).isEqualTo(player);
            assertThat(held.aggregateId()).isEqualTo(player);
            assertThat(held.aggregateVersion()).isEqualTo(startsAt.getEpochSecond());
            JsonNode h = held.payload();
            assertShape(h, "capture-hold-applied");
            assertThat(h.path("aggregateVersion").asLong()).isEqualTo(startsAt.getEpochSecond());
            assertThat(h.path("playerId").asString()).isEqualTo(player);
            assertThat(h.path("proposalId").asString()).isEqualTo(id);
            assertThat(h.path("minutes").asInt()).isEqualTo(minutes);
            assertThat(Instant.parse(h.path("startsAt").asString())).isEqualTo(startsAt);
            assertThat(Instant.parse(h.path("until").asString())).isEqualTo(until);
        }
    }

    @Test
    void captureHoldOverTenMinutesReturns400() throws Exception {
        String player = newPlayer();
        List<Long> before = totals();

        for (int minutes : new int[] {11, 60}) {
            assertProblem(propose(hold(player, minutes)), 400);
        }

        assertThat(totals()).isEqualTo(before);
        assertThat(holds(player)).isZero();
        // a refused hold does not use up the player's hour
        assertThat(propose(hold(player, 10)).statusCode()).isEqualTo(201);
    }

    @Test
    void secondCaptureHoldWithinAnHourReturns409() throws Exception {
        String player = newPlayer();
        String other = newPlayer();
        String first = created(propose(hold(player, 5)), 201);
        List<Long> before = totals();
        ObjectNode second = hold(player, 5);

        var r = propose(second);

        assertProblem(r, 409);
        assertThat(totals()).isEqualTo(before);
        assertThat(holds(player)).isEqualTo(1);
        assertThat(count("proposal WHERE dedupe_key = '" + second.path("dedupeKey").asString() + "'")).isZero();
        assertThat(events(first)).hasSize(4);

        // another player is not affected
        assertThat(propose(hold(other, 5)).statusCode()).isEqualTo(201);

        // once the first hold started more than an hour ago a new one is allowed
        jdbc.sql("UPDATE capture_hold SET starts_at = starts_at - interval '61 minutes', until = until - interval '61 minutes' WHERE player_id = :p")
                .param("p", player).update();
        assertThat(propose(second).statusCode()).isEqualTo(201);
        assertThat(holds(player)).isEqualTo(2);
    }

    @Test
    void concurrentCaptureHoldsForOnePlayerApplyOnce() throws Exception {
        String player = newPlayer();
        List<Callable<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ObjectNode body = hold(player, 3);
            calls.add(() -> propose(body));
        }

        var answers = race(calls);

        assertThat(answers.stream().map(HttpResponse::statusCode).sorted().toList()).as(answers.toString())
                .containsExactly(201, 409, 409, 409, 409, 409);
        answers.stream().filter(a -> a.statusCode() == 409).forEach(a -> assertProblem(a, 409));
        assertThat(holds(player)).isEqualTo(1);
        assertThat(count("proposal WHERE target_ref = '" + player + "'")).isEqualTo(1);
        assertThat(count("domain_event WHERE type = 'CaptureHoldApplied' AND key = '" + player + "'")).isEqualTo(1);
        assertThat(count("domain_event WHERE type = 'ProposalCreated' AND payload->>'playerId' = '" + player + "'")).isEqualTo(1);
    }

    // ---- access ----

    @Test
    void playerCannotApproveAndProposerCannotApprove() throws Exception {
        String player = newPlayer();
        String id = created(propose(sanction("SUSPEND_24H", player)), 201);
        List<Long> before = totals();

        for (String token : List.of("dev-" + player, PROPOSER)) {
            assertProblem(approve(id, token), 403);
            assertProblem(reject(id, token), 403);
        }

        assertThat(proposal(id)).containsEntry("status", "PENDING").containsEntry("version", 1L);
        assertThat(sanctions(player)).isEmpty();
        assertThat(totals()).isEqualTo(before);
        // and it is still decidable by a moderator
        assertThat(approve(id, MODERATOR).statusCode()).isEqualTo(200);
    }

    @Test
    void moderatorAndAdminCanDecide() throws Exception {
        for (String token : List.of(MODERATOR, ADMIN)) {
            String caller = token.substring("dev-".length());
            String toApprove = created(propose(dismissal("case_x")), 201);
            String toReject = created(propose(dismissal("case_y")), 201);

            var approved = approve(toApprove, token);
            var rejected = reject(toReject, token);

            assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
            assertThat(proposal(toApprove)).containsEntry("status", "APPLIED").containsEntry("decided_by", caller);
            assertThat(proposal(toReject)).containsEntry("status", "REJECTED").containsEntry("decided_by", caller);
            assertThat(only(events(toApprove), "ProposalApproved").payload().path("decidedBy").asString()).isEqualTo(caller);
            assertThat(only(events(toReject), "ProposalRejected").payload().path("decidedBy").asString()).isEqualTo(caller);
        }
    }
}
