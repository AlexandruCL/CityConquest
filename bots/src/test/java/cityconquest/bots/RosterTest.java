package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RosterTest {

    static List<Roster.Member> roster(String... args) {
        return Roster.of(SwarmOptions.parse(args, Map.of()));
    }

    static Map<Kind, Long> kinds(List<Roster.Member> roster) {
        return roster.stream().collect(Collectors.groupingBy(Roster.Member::kind, Collectors.counting()));
    }

    @Test
    void fivePercentOfFiveHundredWalkersAreLabelledCheatersOfTheThreeKindsInTurn() {
        List<Roster.Member> r = roster("--bots", "500", "--scenario", "walk", "--team", "all");
        List<Roster.Member> cheaters = r.stream().filter(m -> m.kind().cheating()).toList();
        assertThat(cheaters).hasSize(25);
        assertThat(cheaters).extracting(Roster.Member::index).allSatisfy(i -> assertThat(i % 20).isZero());
        assertThat(cheaters).extracting(Roster.Member::kind).startsWith(Kind.TELEPORT_MOCK, Kind.SPEED_SPOOF, Kind.MOCK_FLAG,
                Kind.TELEPORT_MOCK);
        assertThat(kinds(r)).containsEntry(Kind.TELEPORT_MOCK, 9L).containsEntry(Kind.SPEED_SPOOF, 8L)
                .containsEntry(Kind.MOCK_FLAG, 8L).containsEntry(Kind.HONEST, 475L);
        assertThat(r.get(19)).isEqualTo(new Roster.Member(20, "bot_0020", "BLUE", Kind.TELEPORT_MOCK, 0));
        assertThat(roster("--bots", "500", "--scenario", "walk", "--team", "all")).as("the same every time").isEqualTo(r);
    }

    @Test
    void theShareOfCheatersFollowsTheOptionAndTheHexScenarioHasNoneByDefault() {
        assertThat(roster("--bots", "50")).allSatisfy(m -> assertThat(m.kind()).isEqualTo(Kind.HONEST));
        assertThat(roster("--bots", "50", "--cheaters-pct", "10")).filteredOn(m -> m.kind().cheating()).hasSize(5);
        assertThat(roster("--bots", "7", "--scenario", "walk")).filteredOn(m -> m.kind().cheating()).isEmpty();
        assertThat(roster("--bots", "33", "--scenario", "walk", "--cheaters-pct", "100")).allSatisfy(m ->
                assertThat(m.kind().cheating()).isTrue());
        assertThat(roster("--bots", "500", "--scenario", "walk", "--cheaters-pct", "0")).filteredOn(m -> m.kind().cheating())
                .isEmpty();
        assertThatThrownBy(() -> roster("--cheaters-pct", "101")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theNightHasTheCountsOfTheDesignsSampleRun() {
        List<Roster.Member> r = roster("--bots", "1800", "--scenario", "night", "--team", "all");
        assertThat(kinds(r)).containsEntry(Kind.TELEPORT_MOCK, 7L).containsEntry(Kind.TRANSIT_PASSENGER, 23L)
                .containsEntry(Kind.OLD_TOWN_MULTIPATH, 18L).containsEntry(Kind.MIXED, 13L)
                .containsEntry(Kind.DOMINANCE, 24L).containsEntry(Kind.HONEST, 1800L - 85)
                .doesNotContainKeys(Kind.SPEED_SPOOF, Kind.MOCK_FLAG);
        assertThat(r).filteredOn(m -> m.kind().cheating()).extracting(Roster.Member::kind).containsOnly(Kind.TELEPORT_MOCK);
        List<Roster.Member> dorm = r.stream().filter(m -> m.kind() == Kind.DOMINANCE).toList();
        assertThat(dorm).allSatisfy(m -> assertThat(m.team()).isEqualTo("BLUE"));
        assertThat(dorm).extracting(m -> m.slot() / Roster.NIGHT_PER_DOMINANCE_HEX).containsOnly(0, 1, 2, 3, 4, 5, 6, 7);
        assertThat(r.getFirst().playerId()).isEqualTo("night_0001");
        assertThat(Roster.NIGHT_MINIMUM).isEqualTo(85);
        assertThatThrownBy(() -> roster("--bots", "84", "--scenario", "night")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("85");
    }

    @Test
    void parsesTheCheatLabelAndChaosOptions() {
        SwarmOptions o = SwarmOptions.parse(new String[] {"--scenario", "walk", "--cheaters-pct", "7", "--chaos-dup-pct", "10",
                "--chaos-replay-s", "60", "--chaos-replay-every-s", "300"}, Map.of("BOTS_LABELS_FILE", "/labels/labels.csv"));
        assertThat(o.cheatersPct()).isEqualTo(7);
        assertThat(o.labelsFile()).isEqualTo(Path.of("/labels/labels.csv"));
        assertThat(o.chaosDupPct()).isEqualTo(10);
        assertThat(o.chaosReplay()).hasSeconds(60);
        assertThat(o.chaosReplayEvery()).hasSeconds(300);
        assertThat(o.prefix()).isEqualTo("bot");

        SwarmOptions d = SwarmOptions.parse(new String[] {"--labels-file", "out.csv"}, Map.of());
        assertThat(d.labelsFile()).isEqualTo(Path.of("out.csv"));
        assertThat(d.chaosDupPct()).isZero();
        assertThat(d.chaosReplay()).isZero();
        assertThat(SwarmOptions.parse(new String[0], Map.of()).labelsFile()).isNull();
        assertThat(SwarmOptions.parse(new String[] {"--bots", "85", "--scenario", "night", "--prefix", "n2"}, Map.of()).prefix())
                .isEqualTo("n2");
        assertThatThrownBy(() -> SwarmOptions.parse(new String[] {"--chaos-dup-pct", "-1"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SwarmOptions.parse(new String[] {"--chaos-replay-every-s", "0"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theLabelsHaveOneRowPerBotAndDay(@TempDir Path dir) throws Exception {
        List<Roster.Member> r = roster("--bots", "40", "--scenario", "walk", "--team", "all");
        Path file = dir.resolve("out/labels.csv");
        Labels labels = new Labels(file, r);
        assertThat(labels.cover(LocalDate.parse("2026-12-09"))).isTrue();
        assertThat(labels.cover(LocalDate.parse("2026-12-09"))).isFalse();

        List<String> lines = Files.readAllLines(file);
        assertThat(lines.getFirst()).isEqualTo("day,player_id,cheating,pattern");
        assertThat(lines).hasSize(41).contains("2026-12-09,bot_0001,false,NONE", "2026-12-09,bot_0020,true,TELEPORT_MOCK",
                "2026-12-09,bot_0040,true,SPEED_SPOOF");

        assertThat(labels.cover(LocalDate.parse("2026-12-10"))).isTrue(); // the run went past midnight UTC
        lines = Files.readAllLines(file);
        assertThat(lines).hasSize(81).contains("2026-12-10,bot_0040,true,SPEED_SPOOF");
        Map<String, Long> perDay = lines.stream().skip(1).collect(Collectors.groupingBy(l -> l.substring(0, 10), Collectors.counting()));
        assertThat(perDay).containsOnly(Map.entry("2026-12-09", 40L), Map.entry("2026-12-10", 40L));
        assertThat(Files.list(file.getParent())).as("no temporary file left").hasSize(1);
    }

    @Test
    void theNightsLabelsNameEveryPattern() {
        String csv = Labels.csv(new TreeSet<>(List.of(LocalDate.parse("2026-12-09"))),
                roster("--bots", "90", "--scenario", "night"));
        Map<String, String> byPlayer = csv.lines().skip(1).map(l -> l.split(","))
                .collect(Collectors.toMap(f -> f[1], f -> f[2] + "," + f[3]));
        assertThat(byPlayer).hasSize(90)
                .containsEntry("night_0001", "true,TELEPORT_MOCK")
                .containsEntry("night_0008", "false,TRANSIT_PASSENGER")
                .containsEntry("night_0031", "false,OLD_TOWN_MULTIPATH")
                .containsEntry("night_0049", "false,MIXED")
                .containsEntry("night_0062", "false,DOMINANCE")
                .containsEntry("night_0086", "false,NONE");
        assertThat(byPlayer.values().stream().map(v -> v.split(",")[1]).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder("TELEPORT_MOCK", "TRANSIT_PASSENGER", "OLD_TOWN_MULTIPATH", "MIXED", "DOMINANCE", "NONE");
        assertThat(Kind.values()).extracting(Kind::pattern).doesNotHaveDuplicates();
        assertThat(java.util.Arrays.stream(Kind.values()).collect(Collectors.toMap(Function.identity(), Kind::cheating)))
                .containsEntry(Kind.TELEPORT_MOCK, true).containsEntry(Kind.SPEED_SPOOF, true).containsEntry(Kind.MOCK_FLAG, true)
                .containsEntry(Kind.TRANSIT_PASSENGER, false).containsEntry(Kind.OLD_TOWN_MULTIPATH, false)
                .containsEntry(Kind.MIXED, false).containsEntry(Kind.DOMINANCE, false).containsEntry(Kind.HONEST, false);
    }
}
