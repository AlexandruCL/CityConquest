package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.Diagnosis.Verdict;
import cityconquest.agent.ProviderChain.Cluster;
import cityconquest.agent.ProviderChain.Result;
import cityconquest.agent.RuleLoop.Case;
import cityconquest.stub.LlmStub;

/** The fallback of section 1 ("Fallback (H15)") against stub providers; gemini is first, groq second. */
class ProviderChainTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private LlmStub gemini;
    private LlmStub groq;

    @BeforeEach
    void start() {
        gemini = new LlmStub();
        groq = new LlmStub();
    }

    @AfterEach
    void stop() {
        gemini.close();
        groq.close();
    }

    private ProviderChain chain(String geminiKey, Duration timeout) {
        MockEnvironment env = new MockEnvironment()
                .withProperty("agent.llm.gemini.base-url", gemini.url()).withProperty("agent.llm.gemini.api-key", geminiKey)
                .withProperty("agent.llm.gemini.model", "gem-model")
                .withProperty("agent.llm.groq.base-url", groq.url()).withProperty("agent.llm.groq.api-key", "gk")
                .withProperty("agent.llm.groq.model", "groq-model");
        return new ProviderChain(env, json, "live", timeout, 0.1);
    }

    private ProviderChain chain() {
        return chain("gk", Duration.ofSeconds(30));
    }

    private static Cluster cluster() {
        Case c = new Case("case_1", "pl_1", List.of("TELEPORT", "MOCK_FLAG"), 0.97, null, "jump 5 km", List.of("pos_1"), null);
        return new Cluster("TELEPORT_MOCK", null, null, List.of(c), null, 0, null);
    }

    @Test
    void firstProviderAnswers() {
        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("gemini");
        assertThat(r.diagnosis().verdict()).isEqualTo(Verdict.UNCLEAR);
        assertThat(gemini.hits.get()).isEqualTo(1);
        assertThat(groq.hits.get()).isZero();
    }

    @Test
    void rateLimitedProviderFallsBackToNext() {
        gemini.status = 429;

        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("groq");
        assertThat(r.attempts().getFirst().provider()).isEqualTo("gemini");
        assertThat(r.attempts().getFirst().error()).contains("429");
    }

    @Test
    void rateLimitedProviderIsSkippedForRestOfRun() {
        gemini.status = 429;
        ProviderChain.Session session = chain().start();

        session.diagnose(cluster());
        Result second = session.diagnose(cluster());

        assertThat(second.provider()).isEqualTo("groq");
        assertThat(gemini.hits.get()).isEqualTo(1);
        // State is per run: a new session asks gemini again.
        gemini.status = 200;
        assertThat(chain().start().diagnose(cluster()).provider()).isEqualTo("gemini");
    }

    @Test
    void serverErrorFallsBack() {
        gemini.status = 500;

        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("groq");
        assertThat(gemini.hits.get()).isEqualTo(1);
    }

    @Test
    void timeoutFallsBack() {
        gemini.delayMs = 3000;

        Result r = chain("gk", Duration.ofMillis(500)).start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("groq");
        assertThat(r.attempts().getFirst().provider()).isEqualTo("gemini");
        assertThat(r.attempts().getFirst().error()).isNotNull();
    }

    @Test
    void emptyLevelIsReadAsNull() {
        gemini.content = LlmStub.DIAGNOSIS.replace("\"level\":null", "\"level\":\"\"");

        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("gemini");
        assertThat(r.diagnosis().level()).isNull();
        assertThat(gemini.hits.get()).isEqualTo(1);
        assertThat(groq.hits.get()).isZero();
    }

    @Test
    void levelStringNullIsReadAsNull() {
        gemini.content = LlmStub.DIAGNOSIS.replace("\"level\":null", "\"level\":\"null\"");

        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("gemini");
        assertThat(r.diagnosis().level()).isNull();
    }

    @Test
    void requestSchemaAllowsANullLevel() {
        chain().start().diagnose(cluster());

        JsonNode level = json.readTree(gemini.bodies.getFirst()).at("/response_format/json_schema/schema/properties/level");
        assertThat(level.get("type").toString()).isEqualTo("[\"string\",\"null\"]");
        assertThat(level.get("enum").toString()).isEqualTo("[\"WARN\",null]");
    }

    @Test
    void badJsonIsRetriedOnceThenFallsBack() {
        gemini.content = "this is not json";

        Result r = chain().start().diagnose(cluster());

        assertThat(gemini.hits.get()).isEqualTo(2);
        assertThat(r.provider()).isEqualTo("groq");
        assertThat(groq.hits.get()).isEqualTo(1);
    }

    @Test
    void providerWithoutKeyIsSkipped() {
        Result r = chain("", Duration.ofSeconds(30)).start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("groq");
        assertThat(gemini.hits.get()).isZero();
    }

    @Test
    void allProvidersFailGivesRuleOnly() {
        gemini.status = 500;
        groq.status = 503;

        Result r = chain().start().diagnose(cluster());

        assertThat(r.provider()).isEqualTo("rule-only");
        assertThat(r.diagnosis().verdict()).isEqualTo(Verdict.LIKELY_CHEATING);
        assertThat(r.diagnosis().action()).isEqualTo("SANCTION");
        assertThat(r.attempts().getLast().provider()).isEqualTo("rule-only");
    }

    @Test
    void requestCarriesTemperaturePointOneAndModel() {
        chain().start().diagnose(cluster());

        JsonNode body = json.readTree(gemini.bodies.getFirst());
        assertThat(body.get("temperature").asDouble()).isEqualTo(0.1);
        assertThat(body.get("model").asString()).isEqualTo("gem-model");
    }

    @Test
    void requestCarriesTheOutputCapLowReasoningForGroqAndThreeEvidenceIdsPerCase() {
        gemini.status = 429;
        Case c = new Case("case_1", "pl_1", List.of("TELEPORT", "MOCK_FLAG"), 0.97, null, "jump 5 km",
                List.of("pos_1", "pos_2", "pos_3", "pos_4", "pos_5"), null);

        chain().start().diagnose(new Cluster("TELEPORT_MOCK", null, null, List.of(c), null, 0, null));

        JsonNode geminiBody = json.readTree(gemini.bodies.getFirst());
        JsonNode groqBody = json.readTree(groq.bodies.getFirst());
        assertThat(groqBody.path("max_tokens").asInt(groqBody.path("max_completion_tokens").asInt())).isEqualTo(2048);
        assertThat(groqBody.path("reasoning_effort").asString()).isEqualTo("low");
        assertThat(geminiBody.has("reasoning_effort")).isFalse();
        JsonNode input = json.readTree(groqBody.path("messages").get(1).path("content").asString());
        assertThat(input.path("cases").get(0).path("evidenceIds").valueStream().map(JsonNode::asString)).containsExactly("pos_1", "pos_2", "pos_3");
    }
}
