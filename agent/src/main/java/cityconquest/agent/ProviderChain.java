package cityconquest.agent;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.openai.errors.OpenAIServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import cityconquest.agent.Diagnosis.Verdict;
import cityconquest.agent.RuleLoop.Case;

/** Diagnoses one cluster through Gemini, Groq, GitHub Models, Ollama (live) or the recorded replies, falling back to rule-only (H15). */
@Component
public class ProviderChain {

    private static final Logger log = LoggerFactory.getLogger(ProviderChain.class);

    static final String RULE_ONLY = "rule-only";
    // Reasoning models count their hidden reasoning against this cap; 1024 cut gpt-oss-120b off mid-JSON (Alex, W3 D1).
    static final int MAX_OUTPUT_TOKENS = 2048;
    /** Evidence IDs per case sent to the model; the validator still accepts any evidence ID of the cluster (Alex, W3 D1). */
    static final int MODEL_EVIDENCE_PER_CASE = 3;

    /** One OpenAI-compatible provider; prefix is its completions path without "/chat/completions", which the OpenAI client appends. */
    private record Provider(String name, String baseVar, String keyVar, String modelVar, String prefix) {}

    private static final List<Provider> PROVIDERS = List.of(
            new Provider("gemini", null, "GEMINI_API_KEY", "GEMINI_MODEL", "/v1beta/openai"),
            new Provider("groq", null, "GROQ_API_KEY", "GROQ_MODEL", "/v1"),
            new Provider("github", null, "GITHUB_MODELS_TOKEN", "GITHUB_MODELS_MODEL", "/inference"),
            new Provider("ollama", "OLLAMA_BASE_URL", null, "OLLAMA_MODEL", "/v1"));

    static final Map<String, List<String>> ALLOWED_ACTIONS = Map.of(
            "TELEPORT_MOCK", List.of("SANCTION", "NONE"),
            "SPEED_CAPTURE", List.of("SANCTION", "NONE"),
            "TRANSIT_PASSENGER", List.of("DISMISS", "DISMISS_AND_MASK", "NONE"),
            "OLD_TOWN_MULTIPATH", List.of("DISMISS", "DISMISS_AND_RULE", "NONE"),
            "DOMINANCE", List.of("WEIGHT", "NONE"));

    /** A cluster of cases with one pattern and zone; hexes only for DOMINANCE, movement only on the second ask. */
    public record Cluster(String pattern, String zone, List<String> zoneRules, List<Case> cases,
                          List<Map<String, Object>> hexes, int movementBudget, Map<String, Object> movement) {}

    /**
     * One model call, answered or failed, with the messages sent; the rule-only verdict is recorded the same way,
     * with provider rule-only and no model or messages.
     */
    public record Attempt(String provider, String model, List<Map<String, String>> messages, long latencyMs, String reply,
                          Diagnosis diagnosis, Integer tokensIn, Integer tokensOut, String error) {}

    public record Result(Diagnosis diagnosis, String provider, List<Attempt> attempts) {}

    private record Link(String name, String model, ChatModel chat) {}

    private enum Failure { NONE, RATE_LIMIT, SCHEMA, OTHER }

    private record Outcome(Attempt attempt, Failure failure) {}

    private final String mode;
    private final List<Link> links = new ArrayList<>();
    private final JsonMapper json;
    private final BeanOutputConverter<Diagnosis> converter;
    private final String systemPrompt;

    public ProviderChain(Environment env, JsonMapper json, @Value("${agent.llm.mode}") String mode,
                         @Value("${agent.llm.timeout}") Duration timeout,
                         @Value("${spring.ai.openai.chat.temperature}") double temperature) {
        if (!List.of("recorded", "live", RULE_ONLY).contains(mode)) {
            throw new IllegalStateException("LLM_MODE must be recorded, live or rule-only");
        }
        this.mode = mode;
        this.json = json;
        this.converter = new BeanOutputConverter<>(Diagnosis.class, json);
        try {
            this.systemPrompt = new ClassPathResource("prompts/diagnose.txt").getContentAsString(UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (mode.equals("recorded")) {
            links.add(new Link("recorded", "recorded", new RecordedChatModel(json)));
        } else if (mode.equals("live")) {
            ResponseFormat format = ResponseFormat.builder().type(ResponseFormat.Type.JSON_SCHEMA).jsonSchema(replySchema(converter.getJsonSchema(), json)).build();
            for (Provider p : PROVIDERS) {
                String prefix = "agent.llm." + p.name() + ".";
                String base = env.getProperty(prefix + "base-url", "").strip();
                String key = env.getProperty(prefix + "api-key", "").strip();
                String model = env.getProperty(prefix + "model", "").strip();
                // Compose passes an unset model as an empty variable, which would hide the application.yml default.
                if (model.isEmpty()) model = env.getProperty(prefix + "default-model", "");
                String empty = base.isEmpty() ? (p.baseVar() != null ? p.baseVar() : prefix + "base-url")
                        : p.keyVar() != null && key.isEmpty() ? p.keyVar()
                        : model.isEmpty() ? p.modelVar() : null;
                if (empty != null) {
                    log.warn("LLM provider {} skipped: {} is empty", p.name(), empty);
                    continue;
                }
                var builder = OpenAiChatOptions.builder()
                        .baseUrl(base.replaceAll("/+$", "") + p.prefix())
                        // Ollama takes no key; an empty key keeps the client off OPENAI_API_KEY.
                        .apiKey(key)
                        .model(model)
                        .temperature(temperature)
                        .maxTokens(MAX_OUTPUT_TOKENS)
                        .timeout(timeout)
                        // A 429 or 5xx goes to the next provider, not to a retry on the same one.
                        .maxRetries(0)
                        .responseFormat(format);
                // Groq's default model is a reasoning model; low effort leaves room for the JSON (Alex, W3 D1).
                if (p.name().equals("groq")) builder.reasoningEffort("low");
                OpenAiChatOptions options = builder.build();
                links.add(new Link(p.name(), model, OpenAiChatModel.builder().options(options).build()));
            }
        }
    }

    public boolean ruleOnly() {
        return mode.equals(RULE_ONLY);
    }

    /** Provider state for one run: a provider that answered 429 is skipped until the run ends. */
    public Session start() {
        return new Session();
    }

    public class Session {

        private final Set<String> rateLimited = new HashSet<>();

        public Result diagnose(Cluster cluster) {
            List<Attempt> attempts = new ArrayList<>();
            List<String> allowed = ALLOWED_ACTIONS.get(cluster.pattern());
            if (allowed != null) {
                String input = json.writeValueAsString(input(cluster, allowed));
                for (Link link : links) {
                    if (rateLimited.contains(link.name())) continue;
                    // A reply that fails the schema is asked once more on the same provider.
                    for (int ask = 0; ask < 2; ask++) {
                        Outcome o = call(link, input, cluster, allowed);
                        attempts.add(o.attempt());
                        if (o.failure() == Failure.NONE) {
                            return new Result(o.attempt().diagnosis(), link.name(), List.copyOf(attempts));
                        }
                        if (o.failure() == Failure.RATE_LIMIT) rateLimited.add(link.name());
                        if (o.failure() != Failure.SCHEMA) break;
                    }
                }
            }
            Diagnosis verdict = ruleOnlyVerdict(cluster);
            attempts.add(new Attempt(RULE_ONLY, null, null, 0, null, verdict, null, null, null));
            return new Result(verdict, RULE_ONLY, List.copyOf(attempts));
        }
    }

    private Outcome call(Link link, String input, Cluster cluster, List<String> allowed) {
        List<Map<String, String>> messages = List.of(Map.of("role", "system", "content", systemPrompt), Map.of("role", "user", "content", input));
        long start = System.nanoTime();
        ChatResponse response;
        try {
            response = link.chat().call(new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage(input))));
        } catch (RuntimeException e) {
            long ms = (System.nanoTime() - start) / 1_000_000;
            OpenAIServiceException http = cause(e, OpenAIServiceException.class);
            String error = http != null ? "HTTP " + http.statusCode() + ": " + http.getMessage() : String.valueOf(e.getMessage());
            Failure failure = http != null && http.statusCode() == 429 ? Failure.RATE_LIMIT : Failure.OTHER;
            return new Outcome(new Attempt(link.name(), link.model(), messages, ms, null, null, null, null, error), failure);
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        String reply = response.getResult() == null ? null : response.getResult().getOutput().getText();
        Usage usage = response.getMetadata().getUsage();
        Integer in = usage == null ? null : usage.getPromptTokens();
        Integer out = usage == null ? null : usage.getCompletionTokens();
        Diagnosis d = null;
        String error;
        try {
            d = emptyLevelAsNull(reply == null ? null : converter.convert(reply));
            error = schemaError(d, cluster, allowed);
        } catch (RuntimeException e) {
            error = "Reply is not a Diagnosis: " + e.getMessage();
        }
        return error == null
                ? new Outcome(new Attempt(link.name(), link.model(), messages, ms, reply, d, in, out, null), Failure.NONE)
                : new Outcome(new Attempt(link.name(), link.model(), messages, ms, reply, null, in, out, error), Failure.SCHEMA);
    }

    /**
     * The schema generated from Diagnosis types level as a string, so Groq refuses a null level and Gemini writes one as
     * "" or "null". The model reply schema allows WARN or null.
     */
    static String replySchema(String generated, JsonMapper json) {
        tools.jackson.databind.node.ObjectNode schema = (tools.jackson.databind.node.ObjectNode) json.readTree(generated);
        tools.jackson.databind.node.ObjectNode level = json.createObjectNode();
        level.putArray("type").add("string").add("null");
        level.putArray("enum").add("WARN").addNull();
        ((tools.jackson.databind.node.ObjectNode) schema.get("properties")).set("level", level);
        return json.writeValueAsString(schema);
    }

    /** Gemini may still answer a missing level as "" or "null"; read both as null so the reply is not refused for it. */
    static Diagnosis emptyLevelAsNull(Diagnosis d) {
        if (d == null || d.level() == null || !(d.level().isEmpty() || d.level().equals("null"))) return d;
        return new Diagnosis(d.pattern(), d.verdict(), d.action(), null, d.evidenceIds(), d.needMovementFor(), d.rationale());
    }

    /** The checks of the "Model reply" schema that the record type cannot express. */
    static String schemaError(Diagnosis d, Cluster cluster, List<String> allowed) {
        if (d == null) return "Empty reply";
        if (d.pattern() == null || d.verdict() == null || d.action() == null || d.evidenceIds() == null
                || d.needMovementFor() == null || d.rationale() == null) {
            return "Reply misses a required field";
        }
        if (!allowed.contains(d.action())) return "action " + d.action() + " is not in allowedActions";
        if (d.level() != null && !d.level().equals("WARN")) return "level must be WARN or null";
        // On the second ask (movement filled) needMovementFor is ignored ("Extra reads").
        if (cluster.movement() == null && d.needMovementFor().size() > cluster.movementBudget()) return "needMovementFor is over movementBudget";
        if (d.rationale().length() > 500) return "rationale is over 500 characters";
        return null;
    }

    private static Map<String, Object> input(Cluster c, List<String> allowed) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("pattern", c.pattern());
        in.put("zone", c.zone());
        in.put("zoneRules", c.zoneRules());
        in.put("allowedActions", allowed);
        in.put("caseCount", c.cases().size());
        in.put("cases", c.cases().stream().limit(50).map(k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("caseId", k.caseId());
            m.put("playerId", k.playerId());
            m.put("ruleHits", k.ruleHits());
            m.put("modelScore", k.modelScore());
            m.put("featureSummary", k.featureSummary());
            m.put("evidenceIds", k.evidenceIds() == null ? null : k.evidenceIds().stream().limit(MODEL_EVIDENCE_PER_CASE).toList());
            return m;
        }).toList());
        if (c.hexes() != null) in.put("hexes", c.hexes());
        in.put("movementBudget", c.movementBudget());
        if (c.movement() != null) in.put("movement", c.movement());
        return in;
    }

    /** Section 1, "Rule-only verdicts". */
    static Diagnosis ruleOnlyVerdict(Cluster c) {
        return switch (c.pattern()) {
            case "TELEPORT_MOCK", "SPEED_CAPTURE" -> new Diagnosis(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", null,
                    List.of(), List.of(), sanctionRationale(c));
            case "TRANSIT_PASSENGER", "OLD_TOWN_MULTIPATH" -> new Diagnosis(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS", null,
                    List.of(), List.of(), "Rule-only: " + String.join("+", c.cases().getFirst().ruleHits().stream().sorted().toList())
                    + " inside known false-positive zone " + c.zone() + ".");
            default -> new Diagnosis(c.pattern(), Verdict.UNCLEAR, "NONE", null, List.of(), List.of(), null);
        };
    }

    private static String sanctionRationale(Cluster c) {
        List<String> hits = c.cases().stream().flatMap(k -> k.ruleHits().stream()).distinct().sorted().toList();
        double min = c.cases().stream().mapToDouble(Case::modelScore).min().orElseThrow();
        double max = c.cases().stream().mapToDouble(Case::modelScore).max().orElseThrow();
        return String.format(Locale.ROOT, "Rule-only: %s on %d cases, rule hits %s, scores %.2f–%.2f.",
                c.pattern(), c.cases().size(), String.join(", ", hits), min, max);
    }

    private static <T> T cause(Throwable e, Class<T> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) return type.cast(t);
        }
        return null;
    }
}
