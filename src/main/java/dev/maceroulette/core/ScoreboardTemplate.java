package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;

/**
 * One configurable scoreboard: a title and up to 15 lines, selected by the player's state.
 *
 * <p>Paper renders at most 15 lines, so the loader truncates rather than letting a long configuration
 * silently misbehave. An empty {@code lines} list disables the scoreboard for that state.</p>
 */
public record ScoreboardTemplate(String state, boolean enabled, String title, List<String> lines) {

    /** Paper's hard limit for a sidebar. */
    public static final int MAX_LINES = 15;

    public ScoreboardTemplate {
        state = state == null ? "" : state.trim().toLowerCase(java.util.Locale.ROOT);
        title = title == null ? "" : title;
        if (lines == null) {
            lines = List.of();
        } else if (lines.size() > MAX_LINES) {
            lines = List.copyOf(lines.subList(0, MAX_LINES));
        } else {
            lines = List.copyOf(lines);
        }
    }

    public boolean visible() {
        return enabled && !lines.isEmpty();
    }

    /** The title rendered for a context (never blank: callers fall back to the arena name). */
    public String renderTitle(ScoreboardContext context, String fallback) {
        String rendered = context.render(title);
        return rendered == null || rendered.isBlank() ? fallback : rendered;
    }

    public List<String> renderLines(ScoreboardContext context) {
        List<String> out = new ArrayList<>();
        if (!enabled) {
            return out;
        }
        for (String line : lines) {
            String rendered = context.render(line);
            if (rendered != null) {
                out.add(rendered);
            }
        }
        return out;
    }
}
