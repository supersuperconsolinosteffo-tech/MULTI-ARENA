package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A named set of {@link ItemSpec}s: one row of {@code items.yml}.
 *
 * <p>Layouts are used for the main lobby, an arena's waiting lobby, the spectator hotbar and the
 * post-match screen. A layout answers "which items does this player get right now" without knowing
 * anything about Bukkit, which is what makes the per-state item rules testable.</p>
 */
public final class ItemLayout {

    public static final String MAIN_LOBBY = "main-lobby";
    public static final String WAITING = "waiting";
    public static final String SPECTATOR = "spectator";
    public static final String POST_MATCH = "post-match";

    private final String name;
    private final Map<String, ItemSpec> items = new LinkedHashMap<>();

    public ItemLayout(String name) {
        this.name = name == null ? "" : name.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public String name() {
        return name;
    }

    public ItemLayout add(ItemSpec spec) {
        if (spec != null && !spec.id().isEmpty()) {
            items.put(spec.id(), spec);
        }
        return this;
    }

    public Optional<ItemSpec> item(String id) {
        return Optional.ofNullable(items.get(id == null ? null : id.trim().toLowerCase(java.util.Locale.ROOT)));
    }

    public List<ItemSpec> all() {
        return List.copyOf(items.values());
    }

    /** Every enabled item, in slot order (the order the Bukkit layer places them in). */
    public List<ItemSpec> visible() {
        List<ItemSpec> out = new ArrayList<>();
        for (ItemSpec spec : items.values()) {
            if (spec.visible()) {
                out.add(spec);
            }
        }
        out.sort((a, b) -> Integer.compare(a.slot(), b.slot()));
        return out;
    }

    public int size() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    /** Ids of every item that uses one slot twice (a misconfiguration the loader reports). */
    public List<String> slotConflicts() {
        Map<Integer, String> bySlot = new LinkedHashMap<>();
        List<String> conflicts = new ArrayList<>();
        for (ItemSpec spec : items.values()) {
            if (!spec.visible()) {
                continue;
            }
            String previous = bySlot.putIfAbsent(spec.slot(), spec.id());
            if (previous != null) {
                conflicts.add(previous + " and " + spec.id() + " both use slot " + spec.slot());
            }
        }
        return conflicts;
    }

    /** The item that owns a slot, if any - the click handler uses this to route a click. */
    public Optional<ItemSpec> atSlot(int slot) {
        for (ItemSpec spec : items.values()) {
            if (spec.visible() && spec.slot() == slot) {
                return Optional.of(spec);
            }
        }
        return Optional.empty();
    }
}
