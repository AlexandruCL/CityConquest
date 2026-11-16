package cityconquest.agent;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class AgentApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    @Bean
    CannedChatModel chatModel(@Value("${agent.llm.mode}") String mode) {
        if (!"canned".equals(mode)) {
            throw new IllegalStateException("Only LLM_MODE=canned is supported in Week 1");
        }
        return new CannedChatModel();
    }
}
