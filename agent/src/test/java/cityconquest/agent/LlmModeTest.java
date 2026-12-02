package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

class LlmModeTest {

    private static String[] args(String... extra) {
        String[] base = { "--server.port=0", "--spring.flyway.enabled=false", "--spring.ai.mcp.server.enabled=false",
                "--agent.mcp.url=http://localhost:1" };
        return Stream.concat(Arrays.stream(base), Arrays.stream(extra)).toArray(String[]::new);
    }

    @Test
    void recordedIsDefault() {
        try (ConfigurableApplicationContext ctx = SpringApplication.run(AgentApplication.class, args())) {
            assertThat(ctx.getEnvironment().getProperty("agent.llm.mode")).isEqualTo("recorded");
            assertThat(ctx.getBean(ProviderChain.class).ruleOnly()).isFalse();
        }
    }

    @Test
    void unknownModeFailsStart() {
        for (String mode : new String[] { "canned", "openai", "LIVE" }) {
            assertThatThrownBy(() -> SpringApplication.run(AgentApplication.class, args("--agent.llm.mode=" + mode)))
                    .rootCause().hasMessage("LLM_MODE must be recorded, live or rule-only");
        }
    }
}
