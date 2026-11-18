package cityconquest.query;

import java.time.Duration;
import java.util.Map;

import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

@Component
class ConsoleStream {
    private final Sinks.Many<ServerSentEvent<Map<String, String>>> updates = Sinks.many().multicast().directBestEffort();

    synchronized void publish(ArenaEvent event) {
        String topic = switch (event.kind()) {
            case "owner", "progress" -> "hexes";
            case "capture" -> event.ranking() ? "capture" : "history";
            case "points" -> "leaderboards";
            case "case" -> "cases";
            case "proposal" -> "proposals";
            case "dlt" -> "dlq";
            default -> null;
        };
        if (topic != null) updates.tryEmitNext(message(topic, Map.of("id", event.aggregate())));
    }

    Flux<ServerSentEvent<Map<String, String>>> stream() {
        var refresh = Flux.interval(Duration.ZERO, Duration.ofSeconds(15))
                .onBackpressureDrop().map(tick -> message("refresh", Map.of()));
        return Flux.merge(1, updates.asFlux().onBackpressureLatest(), refresh).onBackpressureLatest();
    }

    private ServerSentEvent<Map<String, String>> message(String type, Map<String, String> body) {
        return ServerSentEvent.<Map<String, String>>builder(body).event(type).build();
    }
}
