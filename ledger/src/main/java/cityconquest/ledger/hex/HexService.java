package cityconquest.ledger.hex;

import java.util.Optional;

import cityconquest.ledger.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class HexService {
    private static final Logger log = LoggerFactory.getLogger(HexService.class);

    /** ownerTeam is null for a hex nobody owns; it is serialized as JSON null, key present. */
    public record HexView(String h3, String ownerTeam, long ownerVersion, int weight, boolean masked) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    HexService(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** Read only: an unknown hex answers with the defaults and no row is created. */
    public HexView find(String h3) {
        return read(h3).orElse(new HexView(h3, null, 0, 1, false));
    }

    /** One transaction: dedupe, then the current HexOwner again, owner_version unchanged. No hex row, nothing written. */
    @Transactional
    public void resync(ResyncHex cmd) {
        int fresh = jdbc.sql("INSERT INTO processed_command (command_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", cmd.commandId()).update();
        if (fresh == 0) {
            return; // duplicate
        }
        Optional<HexView> hex = read(cmd.h3());
        if (hex.isEmpty()) {
            log.info("resync of unknown hex {} (command {}): nothing to write", cmd.h3(), cmd.commandId());
            return;
        }
        HexView h = hex.get();
        ObjectNode owner = json.createObjectNode();
        owner.put("h3", h.h3());
        owner.put("ownerTeam", h.ownerTeam());
        owner.put("ownerVersion", h.ownerVersion());
        owner.put("weight", h.weight());
        owner.put("masked", h.masked());
        outbox.append("HexOwner", h.h3(), h.h3(), h.ownerVersion(), owner);
    }

    private Optional<HexView> read(String h3) {
        return jdbc.sql("SELECT h3, owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h3")
                .param("h3", h3)
                .query((rs, n) -> new HexView(rs.getString("h3"), rs.getString("owner_team"),
                        rs.getLong("owner_version"), rs.getInt("weight"), rs.getBoolean("masked")))
                .optional();
    }
}
