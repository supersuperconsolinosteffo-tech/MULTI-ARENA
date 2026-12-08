package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parsed {@code scoreboards.yml}: one {@link ScoreboardTemplate} per player state.
 *
 * <p>The states match the player lifecycle the plugin implements: {@code main-lobby}, {@code waiting},
 * {@code starting}, {@code ingame}, {@code spectator} and {@code ending}. A state that is missing from
 * the file falls back to its shipped default; a state that is present but with an empty line list is a
 * deliberate "no sidebar here" and is respected.</p>
 */
public final class ScoreboardConfig {

    /** Every state the plugin can render a scoreboard for, in lifecycle order. */
    public static final List<String> STATES = List.of("main-lobby", "waiting", "starting", "ingame",
            "spectator", "ending");

    private final Map<String, ScoreboardTemplate> templates = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private ScoreboardConfig() {
    }

    public static ScoreboardConfig defaults() {
        ScoreboardConfig config = new ScoreboardConfig();
        for (ScoreboardTemplate template : ScoreboardDefaults.all()) {
            config.templates.put(template.state(), template);
        }
        return config;
    }

    /** Template of a state, never {@code null} (an unknown state yields a disabled template). */
    public ScoreboardTemplate template(String state) {
        String key = state == null ? "" : state.trim().toLowerCase(Locale.ROOT);
        ScoreboardTemplate template = templates.get(key);
        return template == null ? new ScoreboardTemplate(key, false, "", List.of()) : template;
    }

    public boolean has(String state) {
        return templates.containsKey(state == null ? "" : state.trim().toLowerCase(Locale.ROOT));
    }

    /** Selects the template that describes a player, from the facts the caller knows. */
    public ScoreboardTemplate forPlayer(String state) {
        return template(state);
    }

    public List<ScoreboardTemplate> all() {
        return List.copyOf(templates.values());
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public static ScoreboardConfig read(ConfigSource source) {
        ScoreboardConfig config = new ScoreboardConfig();
        for (ScoreboardTemplate fallback : ScoreboardDefaults.all()) {
            String state = fallback.state();
            String base = "scoreboards." + state;
            boolean present = source.present(base);
            Object rawEnabled = source.resolve(base + ".enabled");
            boolean enabled = rawEnabled instanceof Boolean flag ? flag : fallback.enabled();
            Object rawTitle = source.resolve(base + ".title");
            String title = rawTitle instanceof String text ? text : fallback.title();
            List<String> lines = new ArrayList<>();
            Object rawLines = source.resolve(base + ".lines");
            if (rawLines instanceof List<?> list) {
                for (Object line : list) {
                    lines.add(String.valueOf(line));
                }
            } else if (!present) {
                lines.addAll(fallback.lines());
            } else if (rawLines != null) {
                config.warnings.add("scoreboards.yml: '" + base + ".lines' must be a list - using the default.");
                lines.addAll(fallback.lines());
            }
            if (lines.size() > ScoreboardTemplate.MAX_LINES) {
                config.warnings.add("scoreboards.yml: '" + base + ".lines' has " + lines.size()
                        + " lines; only the first " + ScoreboardTemplate.MAX_LINES + " are shown.");
            }
            config.templates.put(state, new ScoreboardTemplate(state, enabled, title, lines));
        }
        for (String state : source.keys("scoreboards")) {
            String key = state.trim().toLowerCase(Locale.ROOT);
            if (!STATES.contains(key)) {
                config.warnings.add("scoreboards.yml: unknown state '" + state + "' (known: "
                        + String.join(", ", STATES) + ") - ignored.");
            }
        }
        return config;
    }
}
