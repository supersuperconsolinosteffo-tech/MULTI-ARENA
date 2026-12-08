package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code arenas.yml} schema: one versioned, documented file that stores the global main lobby and
 * every arena definition.
 *
 * <p>Kept free of Bukkit types by reading through {@link Source} (a path/value reader) and writing a
 * plain nested map. The server layer supplies a {@code YamlConfiguration} backed reader and writes the
 * map with Bukkit's YAML writer, while the tests drive the exact same code with a map. That is what
 * makes serialisation, deserialisation, malformed input and schema migration testable without a
 * server.</p>
 *
 * <pre>
 * schema-version: 1
 * main-lobby: {world, x, y, z, yaw, pitch}
 * arenas:
 *   arena1:
 *     display-name: "Arena 1"
 *     enabled: true
 *     world: world
 *     center: {world, x, y, z, yaw, pitch}
 *     waiting-lobby: {x, y, z, yaw, pitch}
 *     min-players: 2
 *     max-players: 8
 *     radius: 15
 * </pre>
 */
public final class ArenaStore {

    /** Current schema version written by this build. */
    public static final int SCHEMA_VERSION = 1;

    public static final String KEY_SCHEMA = "schema-version";
    public static final String KEY_MAIN_LOBBY = "main-lobby";
    public static final String KEY_ARENAS = "arenas";

    private ArenaStore() {
    }

    /** Minimal path reader so the parser does not depend on Bukkit's YAML classes. */
    public interface Source {
        boolean isSet(String path);

        String string(String path, String fallback);

        double number(String path, double fallback);

        int integer(String path, int fallback);

        boolean bool(String path, boolean fallback);

        /** Child keys of a section, or an empty list when the section is missing. */
        List<String> keys(String path);
    }

    /** Everything read from {@code arenas.yml}. */
    public record LoadResult(List<ArenaSettings> arenas, ArenaPoint mainLobby, int schemaVersion,
                             List<String> warnings) {

        public LoadResult {
            arenas = arenas == null ? List.of() : List.copyOf(arenas);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public boolean hasMainLobby() {
            return mainLobby != null && mainLobby.isComplete();
        }
    }

    // ------------------------------------------------------------------ reading

    /**
     * Parses arena definitions.
     *
     * <p>Malformed or incomplete definitions are preserved (they come back with their configured
     * values and {@code enabled=false} is decided later by {@link ArenaDefinition#problems()}) and a
     * warning is recorded, so an administrator never loses a half-configured arena and never ends up
     * with an arena that is silently enabled without locations.</p>
     */
    public static LoadResult read(Source source) {
        List<String> warnings = new ArrayList<>();
        List<ArenaSettings> arenas = new ArrayList<>();
        if (source == null) {
            return new LoadResult(arenas, null, 0, List.of("no configuration source"));
        }
        int version = source.integer(KEY_SCHEMA, 0);
        if (version == 0) {
            warnings.add("arenas.yml has no schema-version; treating it as version 1");
            version = SCHEMA_VERSION;
        } else if (version > SCHEMA_VERSION) {
            warnings.add("arenas.yml was written by a newer version (schema " + version
                    + "); only schema " + SCHEMA_VERSION + " is understood - unknown keys are preserved"
                    + " but ignored");
        }
        ArenaPoint mainLobby = readPoint(source, KEY_MAIN_LOBBY, warnings);
        for (String rawId : source.keys(KEY_ARENAS)) {
            String id = ArenaIds.normalise(rawId);
            String base = KEY_ARENAS + "." + rawId;
            if (ArenaIds.problem(id) != null) {
                warnings.add("skipping arena '" + rawId + "': " + ArenaIds.problem(id));
                continue;
            }
            String displayName = source.string(base + ".display-name", ArenaIds.defaultDisplayName(id));
            boolean enabled = source.bool(base + ".enabled", false);
            String world = source.string(base + ".world", "");
            ArenaPoint center = readPoint(source, base + ".center", warnings);
            ArenaPoint lobby = readPoint(source, base + ".waiting-lobby", warnings);
            if (center != null && (world == null || world.isBlank())) {
                world = center.world();
            }
            // A waiting lobby written without its own world belongs to the arena's world (the writer
            // stores it that way: one arena, one world).
            if (lobby != null && (lobby.world() == null || lobby.world().isBlank())) {
                lobby = new ArenaPoint(world, lobby.x(), lobby.y(), lobby.z(), lobby.yaw(), lobby.pitch());
            }
            if (center != null && (center.world() == null || center.world().isBlank())) {
                center = new ArenaPoint(world, center.x(), center.y(), center.z(), center.yaw(),
                        center.pitch());
            }
            int min = source.integer(base + ".min-players", -1);
            int max = source.integer(base + ".max-players", -1);
            int radius = source.integer(base + ".radius", -1);
            ArenaSettings settings = new ArenaSettings(id, displayName, enabled, world, center, lobby,
                    min, max, radius);
            ArenaDefinition definition = new ArenaDefinition(settings, 4, 8, 15);
            List<String> problems = definition.problems();
            if (!problems.isEmpty()) {
                warnings.add("arena '" + id + "' is incomplete: " + String.join("; ", problems)
                        + (enabled ? " - it will stay disabled until fixed" : ""));
            }
            arenas.add(settings);
        }
        return new LoadResult(arenas, mainLobby, version, warnings);
    }

    /** Reads a location section; returns {@code null} when it is absent. */
    private static ArenaPoint readPoint(Source source, String base, List<String> warnings) {
        if (!source.isSet(base + ".x") && !source.isSet(base + ".z")) {
            return null;
        }
        if (!source.isSet(base + ".x") || !source.isSet(base + ".y") || !source.isSet(base + ".z")) {
            warnings.add("location '" + base + "' needs x, y and z");
            return null;
        }
        String world = source.string(base + ".world", "");
        double x = source.number(base + ".x", Double.NaN);
        double y = source.number(base + ".y", Double.NaN);
        double z = source.number(base + ".z", Double.NaN);
        float yaw = (float) source.number(base + ".yaw", 0.0);
        float pitch = (float) source.number(base + ".pitch", 0.0);
        ArenaPoint point = new ArenaPoint(world, x, y, z, yaw, pitch);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            warnings.add("location '" + base + "' has a non-numeric coordinate");
            return null;
        }
        return point;
    }

    // ------------------------------------------------------------------ writing

    /**
     * Builds the nested map written to {@code arenas.yml}.
     *
     * <p>Overrides that are absent are written explicitly only when they exist, so a definition that
     * inherits the global defaults stays readable and keeps inheriting them after an administrator
     * changes {@code config.yml}.</p>
     */
    public static Map<String, Object> toTree(Collection<ArenaSettings> arenas, ArenaPoint mainLobby,
                                             ArenaPoint defaultMainLobby) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put(KEY_SCHEMA, SCHEMA_VERSION);
        ArenaPoint lobby = mainLobby != null && mainLobby.isComplete() ? mainLobby : defaultMainLobby;
        if (lobby != null && lobby.isComplete()) {
            root.put(KEY_MAIN_LOBBY, pointTree(lobby, true));
        }
        Map<String, Object> arenaSection = new LinkedHashMap<>();
        if (arenas != null) {
            List<ArenaSettings> sorted = new ArrayList<>(arenas);
            sorted.sort((a, b) -> a.id().compareTo(b.id()));
            for (ArenaSettings settings : sorted) {
                arenaSection.put(settings.id(), arenaTree(settings));
            }
        }
        root.put(KEY_ARENAS, arenaSection);
        return root;
    }

    private static Map<String, Object> arenaTree(ArenaSettings settings) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("display-name", settings.displayName());
        out.put("enabled", settings.enabled());
        if (settings.world() != null && !settings.world().isBlank()) {
            out.put("world", settings.world());
        }
        if (settings.center() != null) {
            out.put("center", pointTree(settings.center(), true));
        }
        if (settings.waitingLobby() != null) {
            out.put("waiting-lobby", pointTree(settings.waitingLobby(), false));
        }
        if (settings.minPlayers() > 0) {
            out.put("min-players", settings.minPlayers());
        }
        if (settings.maxPlayers() > 0) {
            out.put("max-players", settings.maxPlayers());
        }
        if (settings.radius() > 0) {
            out.put("radius", settings.radius());
        }
        return out;
    }

    private static Map<String, Object> pointTree(ArenaPoint point, boolean withWorld) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (withWorld) {
            out.put("world", point.world());
        }
        out.put("x", round(point.x()));
        out.put("y", round(point.y()));
        out.put("z", round(point.z()));
        out.put("yaw", (double) point.yaw());
        out.put("pitch", (double) point.pitch());
        return out;
    }

    /** Keeps the file readable: three decimals is well below block precision. */
    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /** Header written above the file, so an administrator knows what they are editing. */
    public static List<String> header() {
        return List.of(
                "# Mace Roulette - arena definitions",
                "#",
                "# One entry under 'arenas' is one independent match instance. Several arenas can be",
                "# enabled at the same time on this single server: they have their own players, clones,",
                "# timers, block journal and UI, and players of one arena never see another arena.",
                "#",
                "# Workflow:  /mr create <id>  ->  /mr setcenter <id>  /mr setlobby <id>",
                "#            /mr setmin <id> <n>  /mr setmax <id> <n>  /mr setradius <id> <r>",
                "#            /mr save <id>   (validates, generates the platform, enables the arena)",
                "#",
                "# Omitted min-players / max-players / radius inherit the global values from config.yml",
                "# (match.min-players, match.max-players, arena.starting-radius).",
                "# 'main-lobby' is where players return when they leave an arena; it is not an arena.",
                "# 'schema-version' is managed by the plugin and used for migrations - do not edit.",
                String.format(Locale.ROOT, "schema-version: %d", SCHEMA_VERSION));
    }
}
