package cityconquest.ledger.player;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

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
 * DELETE /v1/players/me (week_4_prompt.md, "Delete" and "After a delete"). Players are "del_*" and joined over HTTP, so the
 * PlayerJoined event exists; handles are unique to each case. Captures call CaptureService directly. pl_0417 and pl_1102
 * are not used.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class AccountDeleteIT extends LedgerIntegrationTest {
    private static final String REGION = "861ec2a17ffffff";
    private static final String ENGINE_TS = "2026-12-09T18:03:30.004Z";
    private static final String PROPOSER = "Bearer dev-mcp-proposer";

    @Value("${local.server.port}") int port;
    @Autowired CaptureService service;
    private Http http;

    @BeforeEach
    void client() {
        http = new Http(port);
    }

    private static String newId() {
        return "del_" + UUID.randomUUID();
    }

    private static String newHandle() {
        return "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }

    private static String bearer(String player) {
        return "Bearer dev-" + player;
    }

    private HttpResponse<String> join(String id, String handle) throws Exception {
        return http.call("POST", "/v1/players", bearer(id), "{\"handle\":\"" + handle + "\",\"teamId\":\"BLUE\"}");
    }

    private String joined(String handle) throws Exception {
        String id = newId();
        var r = join(id, handle);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return id;
    }

    private HttpResponse<String> delete(String token) throws Exception {
        return http.call("DELETE", "/v1/players/me", token, null);
    }

    private String deleteOk(String id) throws Exception {
        var r = delete(bearer(id));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
        assertThat(r.body()).isEmpty();
        return handleOf(id);
    }

    private String handleOf(String id) {
        return jdbc.sql("SELECT handle FROM player WHERE id = :id").param("id", id).query(String.class).single();
    }

    private JsonNode joinedEvent(String id) {
        return json.readTree(jdbc.sql("SELECT payload::text FROM domain_event WHERE type = 'PlayerJoined' AND aggregate_id = :id")
                .param("id", id).query(String.class).single());
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }

    /** Whole-row text search: rows of player and of domain_event that mention the text anywhere. */
    private long rowsMentioning(String table, String text) {
        return jdbc.sql("SELECT count(*) FROM " + table + " t WHERE t::text LIKE :pattern")
                .param("pattern", "%" + text + "%").query(Long.class).single();
    }

    @Test
    void deleteReplacesTheHandleAndEmitsPlayerDeleted() throws Exception {
        String handle = newHandle();
        String id = joined(handle);
        jdbc.sql("UPDATE player SET sanction_version = 3 WHERE id = :id").param("id", id).update(); // the raise must show

        String after = deleteOk(id);

        assertThat(after).matches("deleted_[0-9a-f]{12}").hasSize(20).isNotEqualTo(handle);
        var row = jdbc.sql("SELECT status, sanction_version, team_id FROM player WHERE id = :id").param("id", id)
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3))).single();
        assertThat(row).containsExactly("DELETED", "4", "BLUE");

        var rows = jdbc.sql("SELECT event_id, aggregate_id, aggregate_version, key, payload::text FROM domain_event WHERE type = 'PlayerDeleted'")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)})
                .list();
        assertThat(rows).hasSize(1);
        String[] r = rows.getFirst();
        assertThat(r[1]).isEqualTo(id);
        assertThat(r[2]).isEqualTo("4");
        assertThat(r[3]).isEqualTo(id);

        JsonNode e = json.readTree(r[4]);
        assertThat(new TreeSet<>(e.propertyNames())).isEqualTo(new TreeSet<>(Fixtures.read("player-deleted").propertyNames()));
        assertThat(e.path("type").asString()).isEqualTo("PlayerDeleted");
        assertThat(e.path("eventId").asString()).isEqualTo(r[0]);
        assertThat(UUID.fromString(e.path("eventId").asString()).toString()).isEqualTo(r[0]);
        assertThat(e.path("aggregateId").asString()).isEqualTo(id);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(4);
        assertThat(e.path("playerId").asString()).isEqualTo(id);
        assertThat(e.path("deletedAt").asString()).endsWith("Z");
        assertThat(e.path("ledgerTs").asString()).endsWith("Z");
        assertThat(Instant.parse(e.path("ledgerTs").asString())).isAfterOrEqualTo(Instant.parse(e.path("deletedAt").asString()));
        assertThat(r[4]).doesNotContain(handle).doesNotContain(after).doesNotContain("handle");
    }

    @Test
    void deleteScrubsTheStoredPlayerJoined() throws Exception {
        String handle = newHandle();
        String id = joined(handle);
        String otherHandle = newHandle();
        String other = joined(otherHandle);
        JsonNode before = joinedEvent(id);
        JsonNode otherBefore = joinedEvent(other);
        // the search is real: before the delete it finds the handle in one player row and in the PlayerJoined row
        assertThat(rowsMentioning("player", handle)).isEqualTo(1);
        assertThat(rowsMentioning("domain_event", handle)).isEqualTo(1);

        String after = deleteOk(id);

        assertThat(rowsMentioning("player", handle)).isZero();
        assertThat(rowsMentioning("domain_event", handle)).isZero();
        // the row keeps every other PlayerJoined field
        ObjectNode expected = ((ObjectNode) before.deepCopy()).put("handle", after);
        assertThat(joinedEvent(id)).isEqualTo(expected);
        assertThat(jdbc.sql("SELECT aggregate_version FROM domain_event WHERE type = 'PlayerJoined' AND aggregate_id = :id")
                .param("id", id).query(Long.class).single()).isZero();
        // another player's PlayerJoined and handle are untouched
        assertThat(joinedEvent(other)).isEqualTo(otherBefore);
        assertThat(joinedEvent(other).path("handle").asString()).isEqualTo(otherHandle);
        assertThat(handleOf(other)).isEqualTo(otherHandle);
    }

    @Test
    void meAndASecondDeleteReturn404() throws Exception {
        String id = joined(newHandle());
        deleteOk(id);

        assertProblem(http.call("GET", "/v1/players/me", bearer(id), null), 404);
        assertProblem(delete(bearer(id)), 404);
        // the second delete changed nothing: one event, version raised once
        assertThat(count("domain_event WHERE type = 'PlayerDeleted' AND key = '" + id + "'")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT sanction_version FROM player WHERE id = :id").param("id", id).query(Long.class).single()).isEqualTo(1);
        // never joined: 404 as well
        assertProblem(delete(bearer(newId())), 404);
    }

    @Test
    void deletedPlayerCannotJoinAgain() throws Exception {
        String id = joined(newHandle());
        String deletedHandle = deleteOk(id);
        String expected = "the account of player " + id + " was deleted";

        var again = join(id, newHandle());
        assertProblem(again, 409);
        assertThat(json.readTree(again.body()).path("detail").asString()).isEqualTo(expected);
        assertProblem(join(id, deletedHandle), 409); // the old, now freed handle makes no difference
        assertThat(handleOf(id)).isEqualTo(deletedHandle);

        // a suspended player: the delete does not wipe the suspension, and the login stays closed
        String suspended = joined(newHandle());
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.sql("INSERT INTO sanction (id, player_id, level, starts_at, ends_at, proposal_id) VALUES (:id, :p, 'SUSPEND_7D', :s, :e, :pr)")
                .param("id", "del-sa-" + suspended).param("p", suspended).param("s", now.minusHours(1))
                .param("e", now.plusDays(7)).param("pr", "del-proposal-" + suspended).update();
        String suspendedHandle = deleteOk(suspended);

        var rejoin = join(suspended, newHandle());
        assertProblem(rejoin, 409);
        assertThat(json.readTree(rejoin.body()).path("detail").asString()).isEqualTo("the account of player " + suspended + " was deleted");
        assertThat(handleOf(suspended)).isEqualTo(suspendedHandle);
        assertThat(count("sanction WHERE player_id = '" + suspended + "'")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM player WHERE id = :id").param("id", suspended).query(String.class).single()).isEqualTo("DELETED");
    }

    @Test
    void freedHandleCanBeTakenByAnotherPlayer() throws Exception {
        String handle = newHandle();
        String first = joined(handle);
        assertThat(join(newId(), handle).statusCode()).isEqualTo(409); // taken while the owner is active
        deleteOk(first);

        String second = newId();
        var r = join(second, handle);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        assertThat(json.readTree(r.body()).path("handle").asString()).isEqualTo(handle);
        assertThat(handleOf(second)).isEqualTo(handle);
        assertThat(handleOf(first)).isNotEqualTo(handle).startsWith("deleted_");
        assertThat(joinedEvent(second).path("handle").asString()).isEqualTo(handle);
        assertThat(rowsMentioning("domain_event", handle)).isEqualTo(1); // only the new player's PlayerJoined
    }

    private static CaptureCommand command(String id, String h3, long seen, CaptureCommand.Contributor... contributors) {
        return new CaptureCommand(id, h3, REGION, "BLUE", null, seen, List.of(contributors), ENGINE_TS);
    }

    @Test
    void deletedContributorIsFenced() throws Exception {
        String gone = joined(newHandle());
        String stays = joined(newHandle());
        deleteOk(gone);
        long raised = jdbc.sql("SELECT sanction_version FROM player WHERE id = :id").param("id", gone).query(Long.class).single();
        assertThat(raised).isEqualTo(1);
        // the command carries the stored (raised) version, so version fencing cannot be what drops the player
        var goneContributor = new CaptureCommand.Contributor(gone, raised);
        var staysContributor = new CaptureCommand.Contributor(stays, 0);

        String shared = "89fd00000000101";
        service.capture(command("del-shared", shared, 0, goneContributor, staysContributor));
        assertThat(jdbc.sql("SELECT status FROM capture WHERE id = 'del-shared'").query(String.class).list()).containsExactly("ACCEPTED");
        var contributors = json.readTree(jdbc.sql("SELECT contributors::text FROM capture WHERE id = 'del-shared'").query(String.class).single());
        assertThat(contributors.valueStream().map(n -> n.path("playerId").asString()).toList()).containsExactly(stays);
        assertThat(count("domain_event WHERE type = 'CaptureRejected'")).isZero();

        String lone = "89fd00000000102";
        service.capture(command("del-lone", lone, 0, goneContributor));
        assertThat(count("capture WHERE id = 'del-lone'")).isZero();
        assertThat(count("hex WHERE h3 = '" + lone + "' AND owner_team IS NULL")).isEqualTo(1); // still no owner
        JsonNode rejected = outbox("CaptureRejected").stream().filter(e -> e.path("captureId").asString().equals("del-lone")).findFirst().orElseThrow();
        assertThat(rejected.path("reason").asString()).isEqualTo("SANCTIONED");
        assertThat(rejected.path("fencedPlayers").valueStream().map(JsonNode::asString).toList()).containsExactly(gone);
    }

    private ObjectNode sanctionBody(String... players) {
        ObjectNode b = json.createObjectNode().put("type", "SANCTION").put("level", "WARN")
                .put("rationale", "Teleports with mock location").put("dedupeKey", "k-" + UUID.randomUUID());
        var ids = b.putArray("playerIds");
        for (String p : players) {
            ids.add(p);
        }
        b.putArray("caseIds").add("case_" + UUID.randomUUID());
        return b;
    }

    private ObjectNode holdBody(String player) {
        return json.createObjectNode().put("type", "CAPTURE_HOLD").put("playerId", player).put("minutes", 5)
                .put("caseId", "case_" + UUID.randomUUID()).put("dedupeKey", "k-" + UUID.randomUUID());
    }

    private HttpResponse<String> propose(ObjectNode body) throws Exception {
        return http.call("POST", "/v1/proposals", PROPOSER, body.toString());
    }

    @Test
    void deletedPlayerCannotBeProposedAgainst() throws Exception {
        String gone = joined(newHandle());
        String active = joined(newHandle());
        String activeToo = joined(newHandle());
        deleteOk(gone);

        // the same requests are accepted for players who are not deleted, so the 400 has the right cause
        assertThat(propose(sanctionBody(active)).statusCode()).isEqualTo(201);
        assertThat(propose(holdBody(active)).statusCode()).isEqualTo(201);

        var sanction = propose(sanctionBody(gone));
        assertProblem(sanction, 400);
        assertThat(json.readTree(sanction.body()).path("detail").asString()).contains("does not exist");
        var mixed = propose(sanctionBody(activeToo, gone)); // one deleted name spoils the whole request
        assertProblem(mixed, 400);
        assertThat(json.readTree(mixed.body()).path("detail").asString()).contains("does not exist");
        var hold = propose(holdBody(gone));
        assertProblem(hold, 400);
        assertThat(json.readTree(hold.body()).path("detail").asString()).isEqualTo("unknown player " + gone);

        assertThat(count("proposal WHERE target_ref LIKE '%" + gone + "%'")).isZero();
        assertThat(count("capture_hold WHERE player_id = '" + gone + "'")).isZero();
        assertThat(propose(sanctionBody(activeToo)).statusCode()).isEqualTo(201); // the player in the mixed request is fine alone
    }

    @Test
    void deleteNeedsAPlayerToken() throws Exception {
        String id = joined(newHandle());
        String handle = handleOf(id);

        assertProblem(delete(null), 401);
        assertProblem(delete("Bearer dev-moderator"), 403);

        assertThat(handleOf(id)).isEqualTo(handle);
        assertThat(jdbc.sql("SELECT status FROM player WHERE id = :id").param("id", id).query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(count("domain_event WHERE type = 'PlayerDeleted'")).isZero();
    }
}
