package cityconquest.ledger.kafka;

import cityconquest.ledger.capture.CaptureCommand;
import cityconquest.ledger.capture.CaptureService;
import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.hex.ResyncHex;
import cityconquest.ledger.points.AwardTeamPoints;
import cityconquest.ledger.points.PointsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CommandListener {
    private static final Logger log = LoggerFactory.getLogger(CommandListener.class);

    private final CaptureService captures;
    private final PointsService points;
    private final JsonMapper json;

    private final HexService hexes;

    CommandListener(CaptureService captures, PointsService points, HexService hexes, JsonMapper json) {
        this.captures = captures;
        this.points = points;
        this.hexes = hexes;
        this.json = json;
    }

    /** Any exception here goes to the error handler (retry, then DLT); the offset is committed after this method returns. */
    @KafkaListener(topics = "game.commands.v1")
    void onCommand(String payload) {
        JsonNode tree = json.readTree(payload);
        String type = tree.path("type").asString("");
        switch (type) {
            case "CaptureCompleted" -> captures.capture(json.treeToValue(tree, CaptureCommand.class));
            case "AwardTeamPoints" -> points.award(json.treeToValue(tree, AwardTeamPoints.class));
            case "ResyncHex" -> hexes.resync(json.treeToValue(tree, ResyncHex.class));
            default -> log.warn("skipping command of type {}", type);
        }
    }
}
