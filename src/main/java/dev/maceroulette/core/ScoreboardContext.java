package dev.maceroulette.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The values a scoreboard line, a title, a boss bar or an item lore may reference.
 *
 * <p>Kept Bukkit-free so the rendering (placeholder substitution, line limits, colour handling) can be
 * tested exactly as it runs. A context is immutable: each state builds the one that describes it, and a
 * scoreboard can never accidentally read a value from another arena.</p>
 */
public final class ScoreboardContext {

    private final Map<String, String> values = new LinkedHashMap<>();

    public static ScoreboardContext empty() {
        return new ScoreboardContext();
    }

    public ScoreboardContext with(String key, Object value) {
        if (key != null && !key.isBlank()) {
            values.put(key.trim().toLowerCase(java.util.Locale.ROOT), value == null ? "" : String.valueOf(value));
        }
        return this;
    }

    public ScoreboardContext copy() {
        ScoreboardContext copy = new ScoreboardContext();
        copy.values.putAll(values);
        return copy;
    }

    public String get(String key) {
        return values.getOrDefault(key == null ? "" : key.trim().toLowerCase(java.util.Locale.ROOT), "");
    }

    public Map<String, String> values() {
        return Map.copyOf(values);
    }

    /** Renders one line with every known placeholder substituted. */
    public String render(String template) {
        if (template == null) {
            return "";
        }
        String out = template;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            out = out.replace("{" + name + "}", value).replace("%" + name + "%", value);
        }
        return out;
    }

    /** Renders every line, dropping the ones that end up empty. */
    public java.util.List<String> render(java.util.List<String> templates) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (templates == null) {
            return out;
        }
        for (String template : templates) {
            String rendered = render(template);
            if (rendered != null && !rendered.isBlank()) {
                out.add(rendered);
            }
        }
        return out;
    }
}
