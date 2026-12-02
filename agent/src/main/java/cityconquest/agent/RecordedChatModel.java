package cityconquest.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;

/** LLM_MODE=recorded: answers recorded/<pattern>.json for the cluster in the user message, with every evidence ID of its cases. */
public class RecordedChatModel implements ChatModel {

    private final JsonMapper json;

    public RecordedChatModel(JsonMapper json) {
        this.json = json;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        JsonNode cluster = json.readTree(prompt.getUserMessage().getText());
        String pattern = cluster.path("pattern").asString("");
        ClassPathResource file = new ClassPathResource("recorded/" + pattern + ".json");
        if (pattern.isEmpty() || !file.exists()) {
            throw new IllegalArgumentException("No recorded reply for pattern " + pattern);
        }
        ObjectNode reply;
        try (var in = file.getInputStream()) {
            reply = (ObjectNode) json.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ArrayNode evidence = reply.putArray("evidenceIds");
        cluster.path("cases").forEach(c -> c.path("evidenceIds").forEach(evidence::add));
        return new ChatResponse(List.of(new Generation(new AssistantMessage(json.writeValueAsString(reply)))));
    }
}
