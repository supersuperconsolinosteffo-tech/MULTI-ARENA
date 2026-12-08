package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One configurable menu/give item, independent of Bukkit.
 *
 * <p>The plugin hands out items in four places - the main lobby, an arena's waiting lobby, the
 * spectator state and the post-match screen - and every one of them is described by the same
 * {@code items.yml} entry. Keeping the description a plain record means the parsing, the defaults and
 * the validation can be unit tested without a server, and the Bukkit layer only has to turn it into an
 * {@code ItemStack}.</p>
 */
public record ItemSpec(
        String id,
        boolean enabled,
        String material,
        String name,
        List<String> lore,
        int slot,
        int amount,
        Integer customModelData,
        String action,
        String command,
        boolean glowing,
        List<String> permissions) {

    public ItemSpec {
        id = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        material = material == null || material.isBlank() ? "STONE" : material.trim().toUpperCase(Locale.ROOT);
        name = name == null ? "" : name;
        lore = lore == null ? List.of() : List.copyOf(lore);
        amount = Math.max(1, Math.min(64, amount));
        slot = slot < 0 ? -1 : Math.min(53, slot);
        action = action == null || action.isBlank() ? "none" : action.trim().toLowerCase(Locale.ROOT);
        command = command == null ? "" : command;
        permissions = permissions == null ? List.of() : List.copyOf(permissions);
    }

    /** True when the item can actually be shown (enabled and assigned to a real slot). */
    public boolean visible() {
        return enabled && slot >= 0 && !material.isBlank();
    }

    /** True when a click/custom action is attached. */
    public boolean hasAction() {
        return !"none".equals(action) || !command.isBlank();
    }

    public boolean requiresPermission() {
        return !permissions.isEmpty();
    }

    /** The lore with one placeholder value substituted, for the menu builders. */
    public List<String> lore(String... placeholders) {
        List<String> out = new ArrayList<>(lore.size());
        for (String line : lore) {
            out.add(dev.maceroulette.core.Messages0.apply(line, placeholders));
        }
        return out;
    }
}
