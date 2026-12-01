package cityconquest.bots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The ground-truth labels file (design §3.15: detector quality "against labelled bots"): CSV with the header
 * {@code day,player_id,cheating,pattern}, one row per bot and UTC day the run covers. {@code cheating} is what
 * arena-query's {@code detector_quality} compares the cases with ({@code arena_read.detector_label}); {@code pattern}
 * is the bot's {@link Kind#pattern()}. The file is rewritten whole each time, through a temporary file and a move, so a
 * reader never sees half of it.
 */
public final class Labels {
    public static final String HEADER = "day,player_id,cheating,pattern";

    private final Path file;
    private final List<Roster.Member> roster;
    private final SortedSet<LocalDate> days = new TreeSet<>();

    public Labels(Path file, List<Roster.Member> roster) {
        this.file = file;
        this.roster = roster;
    }

    /** Adds {@code day} and rewrites the file if the day is new; true if it wrote. */
    public synchronized boolean cover(LocalDate day) throws IOException {
        if (!days.add(day)) return false;
        write();
        return true;
    }

    static String csv(SortedSet<LocalDate> days, List<Roster.Member> roster) {
        StringBuilder out = new StringBuilder(HEADER).append('\n');
        for (LocalDate day : days) {
            for (Roster.Member m : roster) {
                out.append(day).append(',').append(m.playerId()).append(',').append(m.kind().cheating()).append(',')
                        .append(m.kind().pattern()).append('\n');
            }
        }
        return out.toString();
    }

    private void write() throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, csv(days, roster), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
