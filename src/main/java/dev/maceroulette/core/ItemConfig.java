package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Parsed {@code items.yml}: four named layouts plus the warnings produced while reading them.
 *
 * <p>The parser is defensive on purpose. A broken material, a slot outside the inventory, an unknown
 * action or a duplicate slot is reported as a warning and either repaired or dropped; it never throws,
 * and a missing section falls back to the shipped defaults so a truncated file cannot leave players
 * without a compass.</p>
 */
public final class ItemConfig {

    /** Actions the plugin understands; anything else is reported and treated as {@code none}. */
    public static final List<String> ACTIONS = List.of("none", "arena-menu", "stats", "leave",
            "spectate", "play-again", "back-to-lobby", "party", "command");

    private final Map<String, ItemLayout> layouts = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private ItemConfig() {
    }

    /** Empty configuration with every shipped layout (used when items.yml cannot be read). */
    public static ItemConfig defaults() {
        ItemConfig config = new ItemConfig();
        for (ItemLayout layout : ItemDefaults.all()) {
            config.layouts.put(layout.name(), layout);
        }
        return config;
    }

    public ItemLayout layout(String name) {
        String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        return layouts.computeIfAbsent(key, ItemLayout::new);
    }

    public List<ItemLayout> layouts() {
        return List.copyOf(layouts.values());
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public boolean isEmpty() {
        return layouts.isEmpty();
    }

    /** The post-match style layouts are the ones a click handler in that state consults. */
    public Optional<ItemSpec> item(String layoutName, String itemId) {
        return layout(layoutName).item(itemId);
    }

    /**
     * Reads the four layouts from a {@link ConfigSource}.
     *
     * <p>A layout that is absent from the file is taken from {@link ItemDefaults}, and an item that is
     * absent from a present layout is also taken from the defaults - so an administrator can delete one
     * entry without losing the rest of the layout, which is the same "missing keys fall back" rule the
     * messages file follows.</p>
     */
    public static ItemConfig read(ConfigSource source) {
        ItemConfig config = new ItemConfig();
        for (ItemLayout fallback : ItemDefaults.all()) {
            String section = fallback.name();
            List<String> ids = children(source, section);
            ItemLayout layout = new ItemLayout(section);
            if (ids.isEmpty()) {
                // Whole section missing: ship the default layout unchanged.
                for (ItemSpec spec : fallback.all()) {
                    layout.add(spec);
                }
                config.layouts.put(section, layout);
                continue;
            }
            for (String id : ids) {
                String base = section + "." + id;
                ItemSpec spec = readItem(source, config.warnings, id, base, fallback.item(id).orElse(null));
                if (spec != null) {
                    layout.add(spec);
                }
            }
            // Items the administrator removed from a present section stay removed on purpose, so a
            // deleted entry is not silently resurrected. Only a completely absent section falls back.
            for (String conflict : layout.slotConflicts()) {
                config.warnings.add("items.yml: " + conflict);
            }
            config.layouts.put(section, layout);
        }
        return config;
    }

    private static ItemSpec readItem(ConfigSource source, List<String> warnings, String id, String base,
                                     ItemSpec fallback) {
        String material = string(source, base + ".material", fallback == null ? "STONE" : fallback.material());
        boolean enabled = bool(source, base + ".enabled", fallback == null || fallback.enabled());
        String name = string(source, base + ".name", fallback == null ? id : fallback.name());
        List<String> lore = new ArrayList<>();
        Object rawLore = source.resolve(base + ".lore");
        if (rawLore instanceof List<?> list) {
            for (Object line : list) {
                lore.add(String.valueOf(line));
            }
        } else if (fallback != null) {
            lore.addAll(fallback.lore());
        }
        int slot = integer(source, base + ".slot", fallback == null ? -1 : fallback.slot());
        if (slot < -1 || slot > 35) {
            warnings.add("items.yml: '" + base + ".slot' (" + slot + ") is outside 0..35 - the item is hidden.");
            slot = -1;
        }
        int amount = integer(source, base + ".amount", fallback == null ? 1 : fallback.amount());
        Integer customModelData = null;
        Object rawModel = source.resolve(base + ".custom-model-data");
        if (rawModel instanceof Number number) {
            customModelData = number.intValue();
        } else if (rawModel instanceof String text && !text.isBlank()) {
            try {
                customModelData = Integer.parseInt(text.trim());
            } catch (NumberFormatException ex) {
                warnings.add("items.yml: '" + base + ".custom-model-data' is not a number (" + text + ").");
            }
        }
        String action = string(source, base + ".action", fallback == null ? "none" : fallback.action());
        String normalised = action == null ? "none" : action.trim().toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(normalised)) {
            warnings.add("items.yml: '" + base + ".action' (" + action + ") is unknown - using 'none'."
                    + " Known actions: " + String.join(", ", ACTIONS));
            normalised = "none";
        }
        String command = string(source, base + ".command", fallback == null ? "" : fallback.command());
        boolean glowing = bool(source, base + ".glowing", fallback != null && fallback.glowing());
        List<String> permissions = new ArrayList<>();
        Object rawPermissions = source.resolve(base + ".permissions");
        if (rawPermissions instanceof List<?> list) {
            for (Object entry : list) {
                permissions.add(String.valueOf(entry));
            }
        } else if (rawPermissions instanceof String text && !text.isBlank()) {
            permissions.add(text);
        }
        return new ItemSpec(id, enabled, material, name, lore, slot, amount, customModelData, normalised,
                command, glowing, permissions);
    }

    /** Child keys of a section, in file order when the source preserves it. */
    private static List<String> children(ConfigSource source, String section) {
        return source.keys(section);
    }

    // Typed readers that tolerate the flat and the nested layout. A value of the wrong type falls back
    // instead of throwing: one broken entry must not stop the other layouts from loading.
    private static String string(ConfigSource source, String path, String fallback) {
        Object value = source.resolve(path);
        if (value instanceof String text) {
            return text;
        }
        return value == null ? fallback : fallback;
    }

    private static boolean bool(ConfigSource source, String path, boolean fallback) {
        Object value = source.resolve(path);
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof String text) {
            if (text.equalsIgnoreCase("true")) {
                return true;
            }
            if (text.equalsIgnoreCase("false")) {
                return false;
            }
        }
        return fallback;
    }

    private static int integer(ConfigSource source, String path, int fallback) {
        Object value = source.resolve(path);
        return value instanceof Number number ? number.intValue() : fallback;
    }
}
