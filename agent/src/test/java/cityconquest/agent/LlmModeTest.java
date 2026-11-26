package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

class LlmModeTest {

    @Test
    void anyModeButCannedRefusesToStart() {
        for (String mode : new String[] {"live", "openai", "CANNED"}) {
            assertThatThrownBy(() -> SpringApplication.run(AgentApplication.class,
                    "--server.port=0", "--spring.flyway.enabled=false", "--agent.llm.mode=" + mode, "--agent.mcp.url=http://localhost:1"))
                    .rootCause().hasMessage("Only LLM_MODE=canned is supported in Week 1");
        }
    }
}
