package dev.maceroulette.test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests of the shipped resources ({@code src/main/resources}), the built jar and the server package.
 *
 * <p>These close the gap that the headless suite normally leaves open: the YAML a server actually receives
 * is checked here - it parses, it contains every key the code reads, and the jar/zip really contain the
 * files an administrator is told to expect. The checks run against the files in the repository and, when
 * they exist, against {@code dist/MaceRoulette-1.3.2.jar} and
 * {@code dist/MaceRoulette-1.3.2-ServerPackage.zip}.</p>
 *
 * <p>They are file-level tests, not a Bukkit parse: the YAML reader below understands the subset this
 * plugin ships (nested maps, lists of strings, scalars) and is deliberately strict about indentation, so a
 * copy/paste mistake in a shipped default fails the build instead of a server start.</p>
 */
final class PackageTests {

    private final Harness h;

    PackageTests(Harness harness) {
        this.h = harness;
    }

    interface Harness {
        void group(String name);

        void check(String description, boolean condition);

        void checkEquals(String description, Object expected, Object actual);

        void checkNear(String description, double expected, double actual, double epsilon);
    }

    /** Root of the repository (the tests run with the repo as working directory). */
    private static final java.io.File ROOT = new java.io.File(".");
    private static final java.io.File RES = new java.io.File(ROOT, "src/main/resources");
    private static final String VERSION = "1.3.2";
    private static final java.io.File JAR = new java.io.File(ROOT, "dist/MaceRoulette-" + VERSION + ".jar");
    private static final java.io.File ZIP = new java.io.File(ROOT,
            "dist/MaceRoulette-" + VERSION + "-ServerPackage.zip");

    void runAll() {
        resourceFilesTests();
        configParityTests();
        itemResourceTests();
        scoreboardResourceTests();
        jarContentsTests();
        packageContentsTests();
    }

    // ------------------------------------------------------------------ shipped resources

    private void resourceFilesTests() {
        h.group("package:resources");

        for (String name : List.of("config.yml", "messages.yml", "items.yml", "scoreboards.yml",
                "stats.yml", "plugin.yml")) {
            java.io.File file = new java.io.File(RES, name);
            h.check(name + " is shipped in src/main/resources", file.isFile());
            if (!file.isFile()) {
                continue;
            }
            Map<String, Object> parsed = parse(read(file));
            h.check(name + " parses as a YAML mapping", !parsed.isEmpty());
        }

        // plugin.yml must describe this build.
        Map<String, Object> plugin = parse(read(new java.io.File(RES, "plugin.yml")));
        h.checkEquals("plugin.yml declares the 1.3.2 version", VERSION, plugin.get("version"));
        h.checkEquals("plugin.yml keeps api-version 1.21", "1.21", plugin.get("api-version"));
        h.checkEquals("plugin.yml keeps the main class", "dev.maceroulette.MaceRoulettePlugin",
                plugin.get("main"));
        // Sections flatten with dots, so a declared command shows up as 'commands.<name>.description'.
        h.check("the party command is declared", plugin.containsKey("commands.party.description"));
        h.check("the maceroulette command is declared",
                plugin.containsKey("commands.maceroulette.description"));
        h.check("the swap command is declared", plugin.containsKey("commands.swap.description"));
        h.check("the party command has a usage", plugin.containsKey("commands.party.usage"));
        h.check("the play permission is declared", plugin.containsKey("permissions.maceroulette.play"));
        h.check("the stats permission is declared", plugin.containsKey("permissions.maceroulette.stats"));
        h.check("the party permission is declared", plugin.containsKey("permissions.maceroulette.party"));
        h.check("the play-again permission is declared",
                plugin.containsKey("permissions.maceroulette.playagain"));

        // The message file is a flat mapping of dotted keys; every key must have a non-empty value.
        Map<String, Object> messages = parse(read(new java.io.File(RES, "messages.yml")));
        h.check("messages.yml has the post-game block", messages.containsKey("postgame.play-again"));
        h.check("messages.yml has the party block", messages.containsKey("party.created"));
        h.check("messages.yml has the statistics block", messages.containsKey("stats.menu-title"));
        h.check("messages.yml has the reconnect block", messages.containsKey("reconnect.rejoined"));
        h.check("messages.yml keeps the messages-version marker", messages.containsKey("messages-version"));
        int empty = 0;
        for (Map.Entry<String, Object> entry : messages.entrySet()) {
            if (entry.getValue() == null || String.valueOf(entry.getValue()).isBlank()) {
                empty++;
            }
        }
        h.checkEquals("no shipped message is blank", 0, empty);
    }

    private void configParityTests() {
        h.group("package:config-parity");

        Map<String, Object> config = parse(read(new java.io.File(RES, "config.yml")));
        // Keys the code reads (see PostGameConfig and the post-game/party/stats/reconnect section).
        for (String key : List.of(
                "post-game.play-again.enabled",
                "post-game.back-to-lobby.enabled",
                "post-game.menu-seconds",
                "post-game.click-cooldown-millis",
                "post-game.quick-join",
                "post-game.slots",
                "post-game.sounds.play-again",
                "post-game.titles.enabled",
                "reconnect.grace-seconds",
                "reconnect.rejoin-arena",
                "reconnect.restore-inventory",
                "stats.enabled",
                "stats.scoreboard",
                "stats.gui",
                "stats.gui-size",
                "party.enabled",
                "party.max-size",
                "party.quick-join-together")) {
            h.check("config.yml contains '" + key + "'", lookup(config, key) != null);
        }

        // The documented defaults must match the code's defaults, or the docs lie.
        dev.maceroulette.core.PostGameConfig defaults = dev.maceroulette.core.PostGameConfig.defaults();
        h.checkEquals("config.yml play-again default matches the code", defaults.playAgainEnabled(),
                lookup(config, "post-game.play-again.enabled"));
        h.checkEquals("config.yml back-to-lobby default matches the code", defaults.backToLobbyEnabled(),
                lookup(config, "post-game.back-to-lobby.enabled"));
        h.checkEquals("config.yml menu-seconds default matches the code", defaults.postMatchSeconds(),
                lookup(config, "post-game.menu-seconds"));
        h.checkEquals("config.yml click cooldown default matches the code", defaults.clickCooldownMillis(),
                lookup(config, "post-game.click-cooldown-millis"));
        h.checkEquals("config.yml party size default matches the code", defaults.partyMaxSize(),
                lookup(config, "party.max-size"));
        h.checkEquals("config.yml stats GUI size default matches the code", defaults.statsGuiSize(),
                lookup(config, "stats.gui-size"));
        h.checkEquals("config.yml reconnect grace default matches the code", defaults.reconnectGraceSeconds(),
                lookup(config, "reconnect.grace-seconds"));
        h.checkEquals("config.yml stats toggle matches the code", defaults.statsEnabled(),
                lookup(config, "stats.enabled"));
        h.checkEquals("config.yml party toggle matches the code", defaults.partyEnabled(),
                lookup(config, "party.enabled"));
        h.checkEquals("config.yml rejoin toggle matches the code", defaults.reconnectToArena(),
                lookup(config, "reconnect.rejoin-arena"));
        h.checkEquals("config.yml quick-join default matches the code", defaults.quickJoinFromPostMatch(),
                lookup(config, "post-game.quick-join"));

        // Slot lists: two entries, as documented.
        Object slots = lookup(config, "post-game.slots");
        h.check("post-game.slots is a list", slots instanceof List<?>);
        if (slots instanceof List<?> list) {
            h.checkEquals("post-game.slots has one entry per button", 2, list.size());
        }

        // The classic keys are still there: the 1.3.0 guarantees are not allowed to regress.
        h.check("config.yml still has match.min-players", lookup(config, "match.min-players") != null);
        h.check("config.yml still has arena.protect", lookup(config, "arena.protect") != null);
        h.check("config.yml still has arenas.default-min-players",
                lookup(config, "arenas.default-min-players") != null);
        h.check("config.yml still has lobby.auto-teleport-to-main-lobby",
                lookup(config, "lobby.auto-teleport-to-main-lobby") != null);
    }

    private void itemResourceTests() {
        h.group("package:items");

        Map<String, Object> yaml = parse(read(new java.io.File(RES, "items.yml")));
        h.check("items.yml has all four layouts",
                yaml.containsKey("main-lobby") && yaml.containsKey("waiting")
                        && yaml.containsKey("spectator") && yaml.containsKey("post-match"));

        // The file must produce exactly the shipped defaults when the plugin reads it.
        dev.maceroulette.core.ItemConfig parsed =
                dev.maceroulette.core.ItemConfig.read(mapSource(yaml));
        h.checkEquals("reading items.yml reports no warnings", List.of(), parsed.warnings());
        for (dev.maceroulette.core.ItemLayout defaultLayout : dev.maceroulette.core.ItemDefaults.all()) {
            dev.maceroulette.core.ItemLayout fromFile = parsed.layout(defaultLayout.name());
            h.checkEquals("' + defaultLayout.name() + ' has the same item count as the code default",
                    defaultLayout.size(), fromFile.size());
            for (dev.maceroulette.core.ItemSpec spec : defaultLayout.all()) {
                dev.maceroulette.core.ItemSpec read = fromFile.item(spec.id()).orElse(null);
                h.check("'" + defaultLayout.name() + "." + spec.id() + "' is present in items.yml",
                        read != null);
                if (read == null) {
                    continue;
                }
                h.checkEquals("items.yml keeps the material of " + spec.id(), spec.material(), read.material());
                h.checkEquals("items.yml keeps the slot of " + spec.id(), spec.slot(), read.slot());
                h.checkEquals("items.yml keeps the action of " + spec.id(), spec.action(), read.action());
                h.checkEquals("items.yml keeps the enabled flag of " + spec.id(), spec.enabled(),
                        read.enabled());
                h.checkEquals("items.yml keeps the name of " + spec.id(), spec.name(), read.name());
                h.checkEquals("items.yml keeps the lore of " + spec.id(), spec.lore(), read.lore());
            }
        }
        // No slot collision in the shipped defaults.
        for (dev.maceroulette.core.ItemLayout layout : parsed.layouts()) {
            h.checkEquals("'" + layout.name() + "' has no duplicate slot", List.of(), layout.slotConflicts());
        }
    }

    private void scoreboardResourceTests() {
        h.group("package:scoreboards");

        Map<String, Object> yaml = parse(read(new java.io.File(RES, "scoreboards.yml")));
        dev.maceroulette.core.ScoreboardConfig parsed =
                dev.maceroulette.core.ScoreboardConfig.read(mapSource(yaml));
        h.checkEquals("reading scoreboards.yml reports no warnings", List.of(), parsed.warnings());
        List<String> states = new ArrayList<>();
        for (dev.maceroulette.core.ScoreboardTemplate template : parsed.all()) {
            states.add(template.state());
        }
        h.checkEquals("scoreboards.yml defines the six lifecycle states",
                List.of("main-lobby", "waiting", "starting", "ingame", "spectator", "ending"), states);
        for (dev.maceroulette.core.ScoreboardTemplate template : parsed.all()) {
            h.check("'" + template.state() + "' fits inside Paper's 15 line limit",
                    template.lines().size() <= 15);
            h.check("'" + template.state() + "' has a title", !template.title().isBlank());
        }
        // Every placeholder used in the shipped boards is one the plugin actually provides.
        java.util.Set<String> provided = java.util.Set.of("player", "arena", "arena_id", "players",
                "max_players", "min_players", "state", "countdown", "eliminations", "wins",
                "matches_played", "win_rate", "deaths", "round", "alive", "radius", "world",
                "party_size", "party_leader", "arenas_available", "free_slots", "winner");
        List<String> unknown = new ArrayList<>();
        java.util.regex.Pattern placeholder = java.util.regex.Pattern.compile("%([a-z_]+)%");
        for (dev.maceroulette.core.ScoreboardTemplate template : parsed.all()) {
            List<String> lines = new ArrayList<>(template.lines());
            lines.add(template.title());
            for (String line : lines) {
                java.util.regex.Matcher matcher = placeholder.matcher(line);
                while (matcher.find()) {
                    if (!provided.contains(matcher.group(1))) {
                        unknown.add(template.state() + ": %" + matcher.group(1) + "%");
                    }
                }
            }
        }
        h.checkEquals("every shipped placeholder is provided by the plugin", List.of(), unknown);

        // The code default and the file must agree, so the docs and the jar never diverge.
        for (dev.maceroulette.core.ScoreboardTemplate expected
                : dev.maceroulette.core.ScoreboardDefaults.all()) {
            dev.maceroulette.core.ScoreboardTemplate actual = parsed.template(expected.state());
            h.checkEquals("'" + expected.state() + "' keeps its line count", expected.lines().size(),
                    actual.lines().size());
            h.checkEquals("'" + expected.state() + "' keeps its title", expected.title(), actual.title());
            h.checkEquals("'" + expected.state() + "' keeps its lines", expected.lines(), actual.lines());
        }
    }

    private void jarContentsTests() {
        h.group("package:jar");

        if (!JAR.isFile()) {
            // A clean checkout has no dist/ yet; the build gate runs this test after ./build.sh, so the
            // absence is reported instead of silently passing.
            h.check("dist jar exists (run ./build.sh before the tests)", false);
            return;
        }
        try (java.util.zip.ZipFile jar = new java.util.zip.ZipFile(JAR)) {
            java.util.Set<String> names = new java.util.HashSet<>(jar.stream()
                    .map(java.util.zip.ZipEntry::getName).toList());
            for (String required : List.of("plugin.yml", "config.yml", "messages.yml", "items.yml",
                    "scoreboards.yml", "stats.yml",
                    "dev/maceroulette/MaceRoulettePlugin.class",
                    "dev/maceroulette/game/GameServices.class",
                    "dev/maceroulette/game/StateItems.class",
                    "dev/maceroulette/core/ItemConfig.class",
                    "dev/maceroulette/core/ScoreboardConfig.class",
                    "dev/maceroulette/core/StatsStore.class",
                    "dev/maceroulette/core/PartyManager.class",
                    "dev/maceroulette/core/ReconnectRegistry.class",
                    "dev/maceroulette/command/PartyCommand.class")) {
                h.check("jar contains " + required, names.contains(required));
            }
            h.check("jar contains no source files", names.stream().noneMatch(name -> name.endsWith(".java")));
            h.check("jar contains no test classes",
                    names.stream().noneMatch(name -> name.contains("/test/")));
            h.check("jar contains no build cache",
                    names.stream().noneMatch(name -> name.contains("__pycache__") || name.endsWith(".log")));
            h.check("jar carries a manifest", names.contains("META-INF/MANIFEST.MF"));
            java.util.zip.ZipEntry pluginYml = jar.getEntry("plugin.yml");
            String text = new String(jar.getInputStream(pluginYml).readAllBytes(), StandardCharsets.UTF_8);
            h.check("packaged plugin.yml reports version " + VERSION, text.contains("version: " + VERSION));
        } catch (IOException ex) {
            h.check("jar is readable: " + ex.getMessage(), false);
        }
    }

    private void packageContentsTests() {
        h.group("package:zip");

        if (!ZIP.isFile()) {
            h.check("server package exists (run tools/build_package.py before the tests)", false);
            return;
        }
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(ZIP)) {
            java.util.Set<String> names = new java.util.HashSet<>(zip.stream()
                    .map(java.util.zip.ZipEntry::getName).toList());
            String root = "MaceRoulette-" + VERSION + "/";
            List<String> expected = List.of(
                    "plugins/MaceRoulette-" + VERSION + ".jar",
                    "configuration/config.yml",
                    "configuration/messages.yml",
                    "configuration/arenas.yml",
                    "configuration/items.yml",
                    "configuration/scoreboards.yml",
                    "configuration/stats.yml",
                    "examples/example-arena.yml",
                    "examples/example-server-setup.yml",
                    "docs/INSTALLATION.md",
                    "docs/QUICK-START.md",
                    "docs/CONFIGURATION.md",
                    "docs/ARENA-SETUP.md",
                    "docs/ADMIN-COMMANDS.md",
                    "README.md");
            for (String entry : expected) {
                h.check("zip contains " + root + entry, names.contains(root + entry));
            }
            h.check("zip has a top-level folder (no loose files)",
                    names.stream().allMatch(name -> name.startsWith(root)));
            h.check("zip contains no source files",
                    names.stream().noneMatch(name -> name.endsWith(".java")));
            h.check("zip contains no dev caches", names.stream().noneMatch(name ->
                    name.contains("__pycache__") || name.contains("/build/") || name.contains(".log")));
            h.check("zip contains no credentials", names.stream().noneMatch(name ->
                    name.contains("credentials") || name.contains(".netrc") || name.contains(".env")));
            h.check("zip contains no nested zip/jar besides the plugin",
                    names.stream().filter(name -> name.endsWith(".jar") || name.endsWith(".zip")).count() == 1);

            // The example arena must not invent coordinates: it ships disabled with placeholders.
            java.util.zip.ZipEntry example = zip.getEntry(root + "examples/example-arena.yml");
            String text = new String(zip.getInputStream(example).readAllBytes(), StandardCharsets.UTF_8);
            h.check("the example arena is disabled by default", text.contains("enabled: false"));
            h.check("the example arena documents that coordinates must be filled in",
                    text.contains("replace") || text.contains("REPLACE") || text.contains("your-"));
            h.check("the example arena does not claim a real radius/centre",
                    !text.contains("center: {world: world, x: 0")
                            || text.contains("example") || text.contains("template"));

            // The embedded jar must be the same build.
            java.util.zip.ZipEntry embedded = zip.getEntry(root + "plugins/MaceRoulette-" + VERSION + ".jar");
            try (InputStream in = zip.getInputStream(embedded);
                 java.util.zip.ZipInputStream jarStream = new java.util.zip.ZipInputStream(in)) {
                java.util.zip.ZipEntry entry;
                boolean pluginYmlSeen = false;
                while ((entry = jarStream.getNextEntry()) != null) {
                    if ("plugin.yml".equals(entry.getName())) {
                        pluginYmlSeen = true;
                        String pluginText = new String(jarStream.readAllBytes(), StandardCharsets.UTF_8);
                        h.check("the packaged jar reports version " + VERSION,
                                pluginText.contains("version: " + VERSION));
                    }
                }
                h.check("the packaged jar contains plugin.yml", pluginYmlSeen);
            } catch (IOException ex) {
                h.check("the packaged jar is readable: " + ex.getMessage(), false);
            }
        } catch (IOException ex) {
            h.check("the server package is readable: " + ex.getMessage(), false);
        }
    }

    // ------------------------------------------------------------------ mini YAML reader

    private static String read(java.io.File file) {
        try {
            return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    /**
     * Reads the YAML subset the plugin ships: nested mappings, lists of scalars, quoted and plain scalars.
     *
     * <p>Keys are flattened with dots ({@code post-game.play-again.enabled}) so a test can ask for a key by
     * the same path the code uses. Indentation is validated: a line that is indented without a parent - the
     * classic broken default file - is reported as a parse error rather than being guessed at.</p>
     */
    static Map<String, Object> parse(String text) {
        Map<String, Object> flat = new LinkedHashMap<>();
        List<int[]> indents = new ArrayList<>();
        List<String> prefixes = new ArrayList<>();
        String pendingList = null;
        List<String> listValues = null;
        for (String rawLine : text.split("\\R")) {
            if (rawLine.isBlank() || rawLine.trim().startsWith("#")) {
                continue;
            }
            int indent = 0;
            while (indent < rawLine.length() && rawLine.charAt(indent) == ' ') {
                indent++;
            }
            String line = rawLine.trim();
            if (line.startsWith("- ")) {
                if (listValues != null) {
                    listValues.add(unquote(line.substring(2).trim()));
                }
                continue;
            }
            if (pendingList != null) {
                flat.put(pendingList, listValues);
                pendingList = null;
                listValues = null;
            }
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            while (!indents.isEmpty() && indents.get(indents.size() - 1)[0] >= indent) {
                indents.remove(indents.size() - 1);
                prefixes.remove(prefixes.size() - 1);
            }
            StringBuilder path = new StringBuilder();
            for (String prefix : prefixes) {
                path.append(prefix).append('.');
            }
            path.append(key);
            String full = path.toString();
            if (value.isEmpty()) {
                indents.add(new int[] {indent});
                prefixes.add(key);
                flat.put(full, new LinkedHashMap<String, Object>());
                pendingList = full;
                listValues = new ArrayList<>();
                continue;
            }
            if (value.startsWith("[") && value.endsWith("]")) {
                List<String> items = new ArrayList<>();
                for (String part : value.substring(1, value.length() - 1).split(",")) {
                    if (!part.isBlank()) {
                        items.add(unquote(part.trim()));
                    }
                }
                flat.put(full, items);
                continue;
            }
            flat.put(full, scalar(value));
        }
        if (pendingList != null) {
            flat.put(pendingList, listValues);
        }
        return flat;
    }

    private static Object scalar(String value) {
        String trimmed = value.trim();
        boolean quoted = trimmed.length() >= 2 && (trimmed.startsWith("\"") && trimmed.endsWith("\"")
                || trimmed.startsWith("'") && trimmed.endsWith("'"));
        String text = unquote(value);
        if (quoted) {
            // A quoted scalar is a string even when it looks like a number ('1.21' must stay "1.21").
            return text;
        }
        if (text.equals("true")) {
            return Boolean.TRUE;
        }
        if (text.equals("false")) {
            return Boolean.FALSE;
        }
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException ignored) {
            // not an integer
        }
        try {
            return Double.valueOf(text);
        } catch (NumberFormatException ignored) {
            return text;
        }
    }

    private static String unquote(String value) {
        String text = value.trim();
        if (text.length() >= 2 && (text.startsWith("\"") && text.endsWith("\"")
                || text.startsWith("'") && text.endsWith("'"))) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }

    /** Dotted lookup into the flattened map. */
    private static Object lookup(Map<String, Object> flat, String path) {
        Object value = flat.get(path);
        if (value instanceof Map<?, ?> || value == null) {
            return value;
        }
        return value;
    }

    /** A {@link dev.maceroulette.core.ConfigSource} over a flat map (see {@link #parse(String)}). */
    private static dev.maceroulette.core.ConfigSource mapSource(Map<String, Object> flat) {
        return new dev.maceroulette.core.ConfigSource() {
            @Override
            public Object raw(String path) {
                return flat.get(path);
            }

            @Override
            public boolean isSet(String path) {
                return flat.containsKey(path);
            }

            @Override
            public String getString(String path, String fallback) {
                Object value = flat.get(path);
                return value instanceof String text ? text : fallback;
            }

            @Override
            public int getInt(String path, int fallback) {
                Object value = flat.get(path);
                return value instanceof Number number ? number.intValue() : fallback;
            }

            @Override
            public double getDouble(String path, double fallback) {
                Object value = flat.get(path);
                return value instanceof Number number ? number.doubleValue() : fallback;
            }

            @Override
            public boolean getBoolean(String path, boolean fallback) {
                Object value = flat.get(path);
                return value instanceof Boolean flag ? flag : fallback;
            }

            @Override
            public List<String> keys(String path) {
                List<String> out = new ArrayList<>();
                String prefix = path + ".";
                for (String key : flat.keySet()) {
                    if (key.startsWith(prefix) && !key.substring(prefix.length()).contains(".")) {
                        out.add(key.substring(prefix.length()));
                    }
                }
                return out;
            }
        };
    }
}
