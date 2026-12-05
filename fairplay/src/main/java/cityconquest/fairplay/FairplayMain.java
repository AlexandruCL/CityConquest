package cityconquest.fairplay;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.KeyQueryMetadata;
import org.apache.kafka.streams.StoreQueryParameters;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;
import org.apache.kafka.common.serialization.Serdes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * fairplay-detector (design §3.6): Kafka Streams over presence.pings.v1, SuspicionRaised on fairplay.signals.v1. Two
 * stream threads and one standby replica of the store per task, so another instance takes a player over with the
 * window already there. HTTP on 8084: {@code /health}, {@code /v1/rules} (defaults, overrides per zone, the parameters each rule may change), and {@code /v1/players/{id}/features} for
 * a player whose window this instance holds.
 */
public final class FairplayMain {
    private static final Logger log = LoggerFactory.getLogger(FairplayMain.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Settings from the environment; every value has a default for local runs. */
    public record Settings(String kafkaBootstrap, int port, String stateDir, int threads, int standbys, String host,
                           String ruleOverrides) {
        public static Settings fromEnv(Map<String, String> env) {
            return new Settings(
                    env.getOrDefault("KAFKA_BOOTSTRAP", "127.0.0.1:19092"),
                    Integer.parseInt(env.getOrDefault("FAIRPLAY_PORT", "8084")),
                    env.getOrDefault("FAIRPLAY_STATE_DIR", Path.of(System.getProperty("java.io.tmpdir"), "cc-fairplay").toString()),
                    Integer.parseInt(env.getOrDefault("FAIRPLAY_THREADS", "2")),
                    Integer.parseInt(env.getOrDefault("FAIRPLAY_STANDBYS", "1")),
                    env.getOrDefault("FAIRPLAY_HOST", "localhost"),
                    env.getOrDefault("FAIRPLAY_RULE_OVERRIDES", ""));
        }
    }

    /** A running detector. */
    public record Fairplay(KafkaStreams streams, HttpServer http, Detector detector) implements AutoCloseable {
        public boolean running() {
            return streams.state() == KafkaStreams.State.RUNNING;
        }

        @Override
        public void close() {
            http.stop(0);
            streams.close(Duration.ofSeconds(10));
        }
    }

    public static void main(String[] args) throws Exception {
        Fairplay fairplay = start(Settings.fromEnv(System.getenv()), new Detector(Detector.Rules.DEFAULT, Zones.timisoara()));
        CountDownLatch done = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            fairplay.close();
            done.countDown();
        }));
        done.await();
    }

    public static Properties config(Settings s) {
        Properties p = new Properties();
        p.put(StreamsConfig.APPLICATION_ID_CONFIG, DetectorTopology.APPLICATION_ID);
        p.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, s.kafkaBootstrap());
        p.put(StreamsConfig.STATE_DIR_CONFIG, s.stateDir());
        p.put(StreamsConfig.NUM_STREAM_THREADS_CONFIG, s.threads());
        p.put(StreamsConfig.NUM_STANDBY_REPLICAS_CONFIG, s.standbys());
        p.put(StreamsConfig.APPLICATION_SERVER_CONFIG, s.host() + ":" + s.port());
        p.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.AT_LEAST_ONCE);
        // a SuspicionRaised a second after the position; a replayed one has the same aggregateVersion, W4 keeps one
        p.put(StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, 1000);
        p.put(StreamsConfig.STATESTORE_CACHE_MAX_BYTES_CONFIG, 8L << 20);
        p.put(StreamsConfig.REPLICATION_FACTOR_CONFIG, 1); // one broker in compose
        p.put(StreamsConfig.consumerPrefix(ConsumerConfig.SESSION_TIMEOUT_MS_CONFIG), 10_000);
        p.put(StreamsConfig.producerPrefix(ProducerConfig.ACKS_CONFIG), "all");
        p.put(StreamsConfig.producerPrefix(ProducerConfig.LINGER_MS_CONFIG), 5);
        return p;
    }

    public static Fairplay start(Settings s, Detector detector) throws IOException {
        RuleOverrides fromEnv = RuleOverrides.parse(s.ruleOverrides());
        detector.overrides().replaceWith(fromEnv);
        KafkaStreams streams = new KafkaStreams(DetectorTopology.build(detector, detector::accept,
                new Backoff(Thread::sleep), fromEnv), config(s));
        streams.setUncaughtExceptionHandler(e -> {
            log.error("stream thread failed, replacing it", e);
            return org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse.REPLACE_THREAD;
        });
        streams.setStateListener((now, before) -> log.info("streams {} -> {}", before, now));
        HttpServer http = HttpServer.create(new InetSocketAddress(s.port()), 0);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.createContext("/health", ex -> {
            KafkaStreams.State state = streams.state();
            // REBALANCING is healthy: the instance is working, a partition is moving
            boolean up = state == KafkaStreams.State.RUNNING || state == KafkaStreams.State.REBALANCING;
            send(ex, up ? 200 : 503, "{\"status\":\"" + (up ? "UP" : "DOWN") + "\",\"streams\":\"" + state + "\"}");
        });
        http.createContext("/v1/rules", ex -> {
            var n = JSON.createObjectNode();
            n.set("defaults", JSON.valueToTree(detector.rules()));
            n.set("overrides", JSON.valueToTree(detector.overrides().snapshot()));
            n.set("parameters", JSON.valueToTree(RuleOverrides.PARAMETERS));
            send(ex, 200, JSON.writeValueAsString(n));
        });
        http.createContext("/v1/players/", ex -> features(ex, streams, detector, s));
        streams.start();
        http.start();
        log.info("fairplay-detector on {}, Kafka {}, {} threads, {} standby replicas, state in {}", s.port(),
                s.kafkaBootstrap(), s.threads(), s.standbys(), s.stateDir());
        return new Fairplay(streams, http, detector);
    }

    /** GET /v1/players/{id}/features: the window's features and today's case, from this instance's store. */
    private static void features(HttpExchange ex, KafkaStreams streams, Detector detector, Settings s) throws IOException {
        String[] parts = ex.getRequestURI().getPath().split("/");
        if (parts.length != 5 || !parts[4].equals("features") || !ex.getRequestMethod().equals("GET")) {
            send(ex, 404, "{\"title\":\"Not found\"}");
            return;
        }
        String player = parts[3];
        try {
            KeyQueryMetadata where = streams.queryMetadataForKey(DetectorTopology.STORE, player, Serdes.String().serializer());
            var active = where == null ? null : where.activeHost();
            // NOT_AVAILABLE (port -1) while rebalancing: try the local store anyway
            if (active != null && active.port() >= 0 && !(active.host().equals(s.host()) && active.port() == s.port())) {
                send(ex, 421, "{\"title\":\"On another instance\",\"instance\":\"" + active.host() + ":" + active.port() + "\"}");
                return;
            }
            ReadOnlyKeyValueStore<String, PlayerWindow> store = streams.store(StoreQueryParameters.fromNameAndType(
                    DetectorTopology.STORE, QueryableStoreTypes.<String, PlayerWindow>keyValueStore()));
            PlayerWindow w = store.get(player);
            if (w == null) {
                send(ex, 404, "{\"title\":\"No window for this player\"}");
                return;
            }
            var n = JSON.createObjectNode();
            n.put("playerId", player);
            n.set("features", JSON.valueToTree(detector.features(w)));
            if (w.kase != null) n.set("case", JSON.valueToTree(w.kase));
            send(ex, 200, JSON.writeValueAsString(n));
        } catch (InvalidStateStoreException e) {
            send(ex, 503, "{\"title\":\"Store not ready\"}");
        }
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("content-type", status < 400 ? "application/json" : "application/problem+json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
