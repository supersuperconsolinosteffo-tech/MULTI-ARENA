package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory statistics with a serialisation format that does not depend on Bukkit.
 *
 * <p>Storage is deliberately small and server-local - {@code stats.yml} in the plugin folder, loaded and
 * written on the server thread - because a minigame does not need a database server for four counters,
 * and adding one would make the plugin harder to install for no benefit. The format is a flat list of
 * CSV-ish lines ({@link #toLines()}), one per player, which is readable, diffable, corruption tolerant
 * and trivially extensible: a new column is appended and older files still parse (missing trailing
 * columns fall back to zero).</p>
 *
 * <p>Every mutation goes through this class so the "count it once" rules live in one place:</p>
 * <ul>
 *   <li>{@link #recordMatch(UUID, String, boolean)} counts one finished match, with the win flag decided
 *       by the caller's match result - never by a repeated event;</li>
 *   <li>{@link #recordElimination(UUID, String)} credits the player who landed the hit;</li>
 *   <li>{@link #recordDeath(UUID, String)} counts one elimination against the victim;</li>
 *   <li>{@link #recordRound(Collection)} counts a round for the players still in it.</li>
 * </ul>
 */
public final class StatsStore {

    /** Bumped when the column layout changes; older files are still read column by column. */
    public static final int FORMAT_VERSION = 1;

    private static final int COLUMNS = 9;

    private final Map<UUID, PlayerStats> stats = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    public static List<String> header() {
        return List.of(
                "# Mace Roulette - statistics",
                "#",
                "# One line per player: uuid;name;matches;wins;eliminations;deaths;rounds;firstSeen;lastSeen",
                "# Names are informational only - every counter is keyed by the UUID.",
                "# Deleting a line resets that player; the file is rewritten from memory on shutdown.",
                "# Corrupted lines are skipped (with a console warning), never fatal.");
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public int size() {
        return stats.size();
    }

    public Optional<PlayerStats> get(UUID uuid) {
        return Optional.ofNullable(uuid == null ? null : stats.get(uuid));
    }

    /** Existing entry or a fresh zeroed one (never {@code null}). */
    public PlayerStats of(UUID uuid, String name) {
        if (uuid == null) {
            return PlayerStats.empty(new UUID(0L, 0L), name);
        }
        PlayerStats existing = stats.get(uuid);
        return existing == null ? PlayerStats.empty(uuid, name) : existing;
    }

    public Collection<PlayerStats> all() {
        return List.copyOf(stats.values());
    }

    /** Highest win count first, then most matches, then the name - the statistics GUI order. */
    public List<PlayerStats> leaderboard() {
        List<PlayerStats> out = new ArrayList<>(stats.values());
        out.sort((a, b) -> {
            if (a.wins() != b.wins()) {
                return Integer.compare(b.wins(), a.wins());
            }
            if (a.matchesPlayed() != b.matchesPlayed()) {
                return Integer.compare(b.matchesPlayed(), a.matchesPlayed());
            }
            return a.lastName().compareToIgnoreCase(b.lastName());
        });
        return out;
    }

    // ------------------------------------------------------------------ mutations

    public PlayerStats put(PlayerStats value) {
        if (value == null || value.uuid() == null) {
            return null;
        }
        stats.put(value.uuid(), value);
        return value;
    }

    /** Counts one finished match. {@code winner} comes from the match result, once per match. */
    public PlayerStats recordMatch(UUID uuid, String name, boolean winner) {
        if (uuid == null) {
            return null;
        }
        PlayerStats next = of(uuid, name).withMatchPlayed(winner).touch(name);
        stats.put(uuid, next);
        return next;
    }

    public PlayerStats recordElimination(UUID uuid, String name) {
        if (uuid == null) {
            return null;
        }
        PlayerStats next = of(uuid, name).withElimination().touch(name);
        stats.put(uuid, next);
        return next;
    }

    public PlayerStats recordDeath(UUID uuid, String name) {
        if (uuid == null) {
            return null;
        }
        PlayerStats next = of(uuid, name).withDeath().touch(name);
        stats.put(uuid, next);
        return next;
    }

    /** Counts one round for every participant (called once per resolved round). */
    public void recordRound(Collection<UUID> participants) {
        if (participants == null) {
            return;
        }
        for (UUID uuid : participants) {
            if (uuid != null) {
                stats.put(uuid, of(uuid, null).withRound());
            }
        }
    }

    /** Records the last known name without touching any counter. */
    public void remember(UUID uuid, String name) {
        if (uuid != null && name != null && !name.isBlank()) {
            stats.put(uuid, of(uuid, name).touch(name));
        }
    }

    public void clear() {
        stats.clear();
    }

    public boolean remove(UUID uuid) {
        return uuid != null && stats.remove(uuid) != null;
    }

    // ------------------------------------------------------------------ persistence

    /** Serialises every entry, sorted by uuid so the file is stable between restarts. */
    public List<String> toLines() {
        List<PlayerStats> sorted = new ArrayList<>(stats.values());
        sorted.sort((a, b) -> a.uuid().compareTo(b.uuid()));
        List<String> out = new ArrayList<>(sorted.size());
        for (PlayerStats entry : sorted) {
            out.add(encode(entry));
        }
        return out;
    }

    static String encode(PlayerStats entry) {
        return String.join(";",
                entry.uuid().toString(),
                escape(entry.lastName()),
                Integer.toString(entry.matchesPlayed()),
                Integer.toString(entry.wins()),
                Integer.toString(entry.eliminations()),
                Integer.toString(entry.deaths()),
                Integer.toString(entry.rounds()),
                Long.toString(entry.firstSeen()),
                Long.toString(entry.lastSeen()));
    }

    /**
     * Reads lines produced by {@link #toLines()} (or an older release with fewer columns).
     *
     * <p>Nothing here can throw: an unparsable uuid, a non-numeric counter or a truncated line is
     * skipped and reported, because losing a statistics line must never stop the plugin from starting.</p>
     */
    public void load(List<String> lines) {
        if (lines == null) {
            return;
        }
        for (String line : lines) {
            if (line == null || line.isBlank() || line.trim().startsWith("#")) {
                continue;
            }
            PlayerStats parsed = decode(line);
            if (parsed == null) {
                warnings.add("stats.yml: skipped an unreadable line: " + abbreviate(line));
                continue;
            }
            stats.put(parsed.uuid(), parsed);
        }
    }

    static PlayerStats decode(String line) {
        String[] parts = splitEscaped(line);
        if (parts.length < 2) {
            return null;
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(parts[0].trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
        String name = unescape(parts[1]);
        int[] counters = new int[5];
        for (int i = 0; i < 5; i++) {
            int column = i + 2;
            if (column >= parts.length) {
                counters[i] = 0; // older file: missing trailing columns are zero
                continue;
            }
            try {
                counters[i] = Math.max(0, Integer.parseInt(parts[column].trim()));
            } catch (NumberFormatException ex) {
                counters[i] = 0;
            }
        }
        long firstSeen = longAt(parts, 7);
        long lastSeen = longAt(parts, 8);
        int matches = counters[0];
        int wins = Math.min(counters[1], matches); // a corrupt file cannot report more wins than matches
        return new PlayerStats(uuid, name, matches, wins, counters[2], counters[3], counters[4],
                firstSeen, lastSeen);
    }

    /**
     * Splits on unescaped semicolons.
     *
     * <p>{@code String.split} cannot do this: a name containing {@code ;} is stored as {@code \;} and a
     * plain split would cut the name in half and shift every counter by one column - a silent, permanent
     * data corruption. The scanner honours the escape the encoder writes.</p>
     */
    static String[] splitEscaped(String line) {
        List<String> parts = new ArrayList<>(COLUMNS);
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()
                    && (line.charAt(i + 1) == '\\' || line.charAt(i + 1) == ';')) {
                current.append(c).append(line.charAt(++i));
                continue;
            }
            if (c == ';') {
                parts.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        parts.add(current.toString());
        return parts.toArray(new String[0]);
    }

    private static long longAt(String[] parts, int index) {
        if (index >= parts.length) {
            return 0L;
        }
        try {
            return Long.parseLong(parts[index].trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    /** Semicolons and newlines would break the format; they are escaped, not dropped. */
    static String escape(String name) {
        if (name == null) {
            return "";
        }
        return name.replace("\\", "\\\\").replace(";", "\\;").replace("\n", " ");
    }

    static String unescape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                // Only the two sequences the encoder produces are escapes; a lone backslash stays one.
                if (next == '\\' || next == ';') {
                    out.append(next);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String abbreviate(String line) {
        String trimmed = line.trim();
        return trimmed.length() <= 48 ? trimmed : trimmed.substring(0, 45) + "...";
    }

    /** Column count this build writes, exposed so the docs and tests agree with the code. */
    public static int columnCount() {
        return COLUMNS;
    }

    /** The file name this store is persisted to. */
    public static String fileName() {
        return "stats.yml".toLowerCase(Locale.ROOT);
    }
}
