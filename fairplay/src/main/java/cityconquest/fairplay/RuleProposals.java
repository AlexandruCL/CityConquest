package cityconquest.fairplay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The global processor on proposal.events.v1 (key proposalId): keeps each proposal's latest event in the
 * {@code rule-proposals} store and rebuilds the {@link RuleOverrides} from the applied {@code DETECTOR_RULE} ones, in
 * the order the ledger applied them, on top of {@code FAIRPLAY_RULE_OVERRIDES}. W5's {@code propose_detector_rule} files
 * them; W1 applies them (draft: the ledger has no DETECTOR_RULE type yet). The fields are read from {@code outcome},
 * else from the event itself: {@code rule}, {@code parameter}, {@code newValue}, {@code zone}.
 */
final class RuleProposals implements Processor<String, String, Void, Void> {
    static final String TYPE = "DETECTOR_RULE";
    private static final Logger log = LoggerFactory.getLogger(RuleProposals.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RuleOverrides target;
    private final RuleOverrides fromEnv;
    private KeyValueStore<String, String> store;

    RuleProposals(RuleOverrides target, RuleOverrides fromEnv) {
        this.target = target;
        this.fromEnv = fromEnv;
    }

    @Override
    public void init(ProcessorContext<Void, Void> context) {
        store = context.getStateStore(DetectorTopology.RULES_STORE);
        rebuild(); // the store was filled from the topic before init, without process()
    }

    @Override
    public void process(Record<String, String> record) {
        if (record.key() == null || record.value() == null) return;
        store.put(record.key(), record.value());
        if (applied(record.value()) != null) rebuild();
    }

    private void rebuild() {
        List<JsonNode> rules = new ArrayList<>();
        try (var it = store.all()) {
            while (it.hasNext()) {
                JsonNode n = applied(it.next().value);
                if (n != null) rules.add(n);
            }
        }
        rules.sort(Comparator.comparing(n -> n.path("ledgerTs").asString("")));
        RuleOverrides next = new RuleOverrides();
        next.replaceWith(fromEnv);
        for (JsonNode n : rules) {
            JsonNode f = n.path("outcome").isObject() && n.path("outcome").has("parameter") ? n.path("outcome") : n;
            try {
                next.set(f.path("rule").asString(""), f.path("parameter").asString(""),
                        f.path("zone").isString() ? f.path("zone").stringValue() : null, f.path("newValue").asDouble(Double.NaN));
            } catch (IllegalArgumentException e) {
                log.warn("proposal {} not applied to the rules: {}", n.path("proposalId").asString(), e.getMessage());
            }
        }
        target.replaceWith(next);
        if (!rules.isEmpty()) log.info("rule overrides now {}", target.snapshot());
    }

    /** The event when it is an applied DETECTOR_RULE proposal, else null. */
    private static JsonNode applied(String value) {
        try {
            JsonNode n = JSON.readTree(value);
            return "ProposalApplied".equals(n.path("type").asString(null)) && TYPE.equals(n.path("proposalType").asString(null)) ? n : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
