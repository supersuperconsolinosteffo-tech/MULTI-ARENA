package dev.maceroulette.core;

/**
 * Minimal configuration abstraction. The Bukkit implementation wraps {@code FileConfiguration},
 * tests use a plain map. This keeps configuration validation server independent and testable.
 */
public interface ConfigSource {

    /**
     * A nested value addressed either by its own path or by a dotted path under a section.
     *
     * <p>The two configuration styles are both valid and both in use: {@code items.yml} nests its
     * entries ({@code main-lobby: {statistics: {...}}}) while the classic tests and {@code config.yml}
     * use dotted keys ({@code main-lobby.statistics.material}). A source that only understands one of
     * them would silently read defaults for the other, which is exactly the sort of bug that makes an
     * administrator believe their file is ignored - so both are resolved here, once.</p>
     */
    default Object resolve(String path) {
        Object direct = raw(path);
        if (direct != null) {
            return direct;
        }
        int dot = path.indexOf('.');
        if (dot < 0) {
            return null;
        }
        Object current = raw(path.substring(0, dot));
        if (!(current instanceof java.util.Map<?, ?> map)) {
            return null;
        }
        String[] parts = path.substring(dot + 1).split("\\.");
        for (int i = 0; i < parts.length; i++) {
            current = map.get(parts[i]);
            if (current == null) {
                return null;
            }
            if (i < parts.length - 1) {
                if (!(current instanceof java.util.Map<?, ?> next)) {
                    return null;
                }
                map = next;
            }
        }
        return current;
    }

    /** Same as {@link #resolve(String)} for the presence question. */
    default boolean present(String path) {
        return resolve(path) != null;
    }

    Object raw(String path);

    /**
     * Child keys of a section, in the order the file declares them.
     *
     * <p>Used by the item and scoreboard loaders, which are driven by the file's own keys rather than by
     * a hard-coded list (so an administrator can add an item without patching the plugin). The default
     * implementation handles a source that exposes a section as a {@link java.util.Map}; the Bukkit
     * source overrides it.</p>
     */
    default java.util.List<String> keys(String path) {
        Object raw = raw(path);
        if (raw instanceof java.util.Map<?, ?> map) {
            java.util.List<String> out = new java.util.ArrayList<>(map.size());
            for (Object key : map.keySet()) {
                out.add(String.valueOf(key));
            }
            return out;
        }
        return java.util.List.of();
    }

    boolean isSet(String path);

    String getString(String path, String fallback);

    int getInt(String path, int fallback);

    double getDouble(String path, double fallback);

    boolean getBoolean(String path, boolean fallback);
}
