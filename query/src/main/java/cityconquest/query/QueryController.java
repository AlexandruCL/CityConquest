package cityconquest.query;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.uber.h3core.H3Core;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@RestController
class QueryController {
    private static final Set<String> STATUSES = Set.of("", "PENDING", "APPROVED", "REJECTED", "APPLIED", "EXPIRED");
    private final ReadModels models;
    private final Rankings rankings;
    private final ConsoleStream stream;
    private final H3Core h3;

    QueryController(ReadModels models, Rankings rankings, ConsoleStream stream, H3Core h3) {
        this.models = models;
        this.rankings = rankings;
        this.stream = stream;
        this.h3 = h3;
    }

    @GetMapping(value = "/openapi.yaml", produces = "application/yaml")
    Resource contract() { return new ClassPathResource("query.yaml"); }

    @GetMapping("/v1/hexes")
    Mono<List<JsonNode>> hexes(@RequestParam String bbox, @RequestParam(defaultValue = "9") int res) {
        double[] box;
        try {
            box = Arrays.stream(bbox.split(",", -1)).mapToDouble(Double::parseDouble).toArray();
        } catch (NumberFormatException ex) {
            throw bad("Expected bbox as west,south,east,north");
        }
        if (res != 9 || box.length != 4 || Arrays.stream(box).anyMatch(value -> !Double.isFinite(value))
                || box[0] < -180 || box[2] > 180 || box[1] < -90 || box[3] > 90
                || box[0] >= box[2] || box[1] >= box[3]) throw bad("Invalid viewport or resolution");
        return models.rows(models.query(ReadModels.HEXES)
                .bind("west", box[0]).bind("south", box[1]).bind("east", box[2]).bind("north", box[3]))
                .collectList().map(rows -> {
                    if (rows.size() > 400) throw bad("Zoom in to show at most 400 active hexes");
                    return rows;
                });
    }

    @GetMapping("/v1/leaderboards/teams")
    Mono<List<Rankings.Entry>> teams() { return rankings.read(true, 3); }

    @GetMapping("/v1/leaderboards/players")
    Mono<List<Rankings.Entry>> players(@RequestParam(defaultValue = "25") int limit) {
        return rankings.read(false, limit(limit));
    }

    @GetMapping("/v1/hexes/{h3}/history")
    Mono<List<JsonNode>> history(@PathVariable("h3") String cell, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        if (!validCell(cell, 9)) throw bad("Invalid resolution-9 H3 cell");
        return models.rows(models.query("""
                SELECT body::text AS body FROM arena_read.fact
                WHERE kind = 'capture' AND aggregate_id = :cell
                ORDER BY occurred_at DESC, id LIMIT :limit OFFSET :offset
                """).bind("cell", cell).bind("limit", limit(limit)).bind("offset", offset(offset))).collectList();
    }

    @GetMapping("/v1/cases")
    Mono<List<JsonNode>> cases(@RequestParam LocalDate day, @RequestParam(defaultValue = "0") double minScore,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        if (!Double.isFinite(minScore) || minScore < 0 || minScore > 1) throw bad("minScore must be in [0,1]");
        return models.rows(models.query("""
                SELECT body::text AS body FROM arena_read.latest
                WHERE kind = 'case' AND body->>'day' = :day AND (body->>'modelScore')::double precision >= :score
                ORDER BY (body->>'modelScore')::double precision DESC, aggregate_id LIMIT :limit OFFSET :offset
                """).bind("day", day.toString()).bind("score", minScore)
                .bind("limit", limit(limit)).bind("offset", offset(offset))).collectList();
    }

    @GetMapping("/v1/cases/{id}")
    Mono<JsonNode> caseDetails(@PathVariable String id) {
        return models.rows(models.query("""
                SELECT body::text AS body FROM arena_read.latest WHERE kind = 'case' AND aggregate_id = :id
                """).bind("id", identifier(id))).singleOrEmpty()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown case")));
    }

    @GetMapping("/v1/stats/dominance")
    Mono<List<JsonNode>> dominance(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(defaultValue = "") String region, @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        range(from, to);
        if (!region.isEmpty() && !validCell(region, 6))
            throw bad("Invalid resolution-6 H3 region");
        limit(limit);
        offset(offset);
        return models.rows(models.query(ReadModels.DOMINANCE)
                .bind("start", utc(from)).bind("finish", utc(to.plusDays(1))))
                .filter(row -> region.isEmpty() || region.equals(h3.cellToParentAddress(row.path("h3").asText(), 6)))
                .skip(offset).take(limit).collectList();
    }

    @GetMapping("/v1/stats/recap")
    Mono<JsonNode> recap(@RequestParam LocalDate day) {
        return models.rows(models.query(ReadModels.RECAP).bind("day", day.toString())
                .bind("start", utc(day)).bind("finish", utc(day.plusDays(1)))).single();
    }

    @GetMapping("/v1/detector/quality")
    Mono<JsonNode> quality(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        range(from, to);
        return models.rows(models.query(ReadModels.QUALITY).bind("start", from).bind("finish", to)).single();
    }

    @GetMapping("/v1/players/{id}/movement")
    Mono<Map<String, List<JsonNode>>> movement(@PathVariable String id, @RequestParam int days) {
        if (days < 1 || days > 7) throw bad("days must be in [1,7]");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return models.rows(models.query(ReadModels.MOVEMENT).bind("player", identifier(id))
                .bind("start", utc(today.minusDays(days - 1L))).bind("finish", utc(today.plusDays(1))))
                .collectList().map(rows -> Map.of("days", rows));
    }

    @GetMapping("/v1/detector/false-positive-zones")
    Mono<Map<String, List<JsonNode>>> zones() {
        return models.rows(models.query("""
                SELECT jsonb_build_object('zone', zone, 'rules', rules)::text AS body
                  FROM arena_read.false_positive_zone ORDER BY zone
                """)).collectList().map(rows -> Map.of("zones", rows));
    }

    @GetMapping("/v1/proposals")
    Mono<List<JsonNode>> proposals(@RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "90") int sinceDays, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        if (!STATUSES.contains(status)) throw bad("Invalid proposal status");
        if (sinceDays < 1 || sinceDays > 90) throw bad("sinceDays must be in [1,90]");
        return models.rows(models.query(ReadModels.PROPOSALS)
                .bind("start", OffsetDateTime.now(ZoneOffset.UTC).minusDays(sinceDays))
                .bind("status", status).bind("limit", limit(limit)).bind("offset", offset(offset))).collectList();
    }

    @GetMapping("/v1/dlq")
    Mono<List<JsonNode>> deadLetters(@RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return models.rows(models.query("""
                SELECT body::text AS body FROM arena_read.fact WHERE kind = 'dlt'
                ORDER BY occurred_at DESC, id LIMIT :limit OFFSET :offset
                """).bind("limit", limit(limit)).bind("offset", offset(offset))).collectList();
    }

    @GetMapping(value = "/v1/stream/console", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<Map<String, String>>> events() { return stream.stream(); }

    private static int limit(int value) {
        if (value < 1 || value > 200) throw bad("limit must be in [1,200]");
        return value;
    }

    private static int offset(int value) {
        if (value < 0 || value > 100_000) throw bad("offset must be in [0,100000]");
        return value;
    }

    private static String identifier(String value) {
        if (!value.matches("[A-Za-z0-9._:-]{1,180}")) throw bad("Invalid identifier");
        return value;
    }

    private static void range(LocalDate from, LocalDate to) {
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > 90
                || from.getYear() < 2000 || to.getYear() > 2100) throw bad("Invalid UTC date range");
    }

    private static OffsetDateTime utc(LocalDate day) { return day.atStartOfDay().atOffset(ZoneOffset.UTC); }

    private boolean validCell(String cell, int resolution) {
        return cell.matches("[0-9a-f]{15}") && h3.isValidCell(cell) && h3.getResolution(cell) == resolution;
    }

    private static ResponseStatusException bad(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}
