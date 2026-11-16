package cityconquest.agent;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** The Week 1 model: answers "CANNED: n cases reviewed", with n the "n cases" the prompt states. */
public class CannedChatModel implements ChatModel {

    private static final Pattern CASES = Pattern.compile("(\\d+) cases");

    @Override
    public ChatResponse call(Prompt prompt) {
        Matcher m = CASES.matcher(prompt.getContents());
        if (!m.find()) {
            throw new IllegalArgumentException("The prompt states no number of cases");
        }
        return new ChatResponse(List.of(new Generation(new AssistantMessage("CANNED: " + m.group(1) + " cases reviewed"))));
    }
}
