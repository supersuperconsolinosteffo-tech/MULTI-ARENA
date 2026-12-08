package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ItemConfig;
import dev.maceroulette.core.ItemLayout;
import dev.maceroulette.core.ItemSpec;
import dev.maceroulette.core.ScoreboardContext;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Builds, hands out and recognises the items defined in {@code items.yml}.
 *
 * <p>Every item is tagged in its persistent data container with the layout it belongs to, its id and
 * the action it triggers. That tag - not the material, not the display name - is what the click handler
 * trusts, so a player cannot forge their way into "Play Again" with a lime dye, and an administrator can
 * freely change materials and names. The tags also let the plugin strip exactly its own items without
 * touching anything else in the inventory.</p>
 */
public final class StateItems {

    private final MaceRoulettePlugin plugin;
    private final NamespacedKey layoutKey;
    private final NamespacedKey idKey;
    private final NamespacedKey actionKey;

    public StateItems(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.layoutKey = new NamespacedKey(plugin, "ui_layout");
        this.idKey = new NamespacedKey(plugin, "ui_id");
        this.actionKey = new NamespacedKey(plugin, "ui_action");
    }

    public ItemConfig config() {
        return plugin.itemConfig();
    }

    /** Builds one item, or {@code null} when the spec is unusable (unknown material). */
    public ItemStack build(ItemSpec spec, ScoreboardContext context) {
        if (spec == null) {
            return null;
        }
        Material material = Material.matchMaterial(spec.material());
        if (material == null) {
            plugin.getLogger().warning("[items] Unknown material '" + spec.material() + "' for item '"
                    + spec.id() + "' - the item is skipped.");
            return null;
        }
        ItemStack stack = new ItemStack(material, spec.amount());
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        String name = context == null ? spec.name() : context.render(spec.name());
        if (name != null && !name.isBlank()) {
            meta.displayName(Text.of(name));
        }
        List<String> lore = new ArrayList<>();
        List<String> source = spec.lore();
        for (String line : source) {
            String rendered = context == null ? line : context.render(line);
            if (rendered != null && !rendered.isBlank()) {
                lore.add(rendered);
            }
        }
        if (!lore.isEmpty()) {
            meta.lore(Text.of(lore));
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        if (spec.customModelData() != null) {
            try {
                meta.setCustomModelData(spec.customModelData());
            } catch (RuntimeException ex) {
                // Older/newer API differences must never break an item; the model data is cosmetic.
                plugin.getLogger().fine("[items] custom-model-data not supported here: " + ex.getMessage());
            }
        }
        if (spec.glowing()) {
            try {
                meta.setEnchantmentGlintOverride(Boolean.TRUE);
            } catch (RuntimeException ex) {
                plugin.getLogger().fine("[items] glint not supported here: " + ex.getMessage());
            }
        }
        PersistentDataContainer container = meta.getPersistentDataContainer();
        container.set(layoutKey, PersistentDataType.STRING, spec.id().isEmpty() ? "-" : spec.id());
        container.set(idKey, PersistentDataType.STRING, spec.id());
        container.set(actionKey, PersistentDataType.STRING, spec.action());
        stack.setItemMeta(meta);
        return stack;
    }

    /**
     * Gives the player exactly the items of one layout and removes the ones that no longer belong.
     *
     * <p>"Exactly" matters: a player moving from the waiting lobby to the post-match screen must not
     * keep both hotbars. The method clears only the slots the plugin owns (plus any leftover plugin item
     * anywhere in the inventory), so it never eats a player's own items.</p>
     */
    public int giveLayout(Player player, String layoutName, ScoreboardContext context) {
        if (player == null || !player.isOnline()) {
            return 0;
        }
        ItemLayout layout = config().layout(layoutName);
        clearPluginItems(player);
        int given = 0;
        for (ItemSpec spec : layout.visible()) {
            if (spec.requiresPermission()) {
                boolean allowed = false;
                for (String permission : spec.permissions()) {
                    if (player.hasPermission(permission)) {
                        allowed = true;
                        break;
                    }
                }
                if (!allowed) {
                    continue;
                }
            }
            ItemStack stack = build(spec, context);
            if (stack == null) {
                continue;
            }
            player.getInventory().setItem(spec.slot(), stack);
            given++;
        }
        player.updateInventory();
        return given;
    }

    /**
     * Gives the layout without ever overwriting an item the player already owns.
     *
     * <p>Used whenever the plugin does <em>not</em> own the inventory - after a snapshot restore in the
     * main lobby, on the post-match screen, and after a reconnect. An item whose configured slot is
     * occupied goes into the first free hotbar slot instead, and is skipped entirely when the inventory
     * is full: a button is never worth deleting a player's item for.</p>
     */
    public int giveLayoutSafe(Player player, String layoutName, ScoreboardContext context) {
        if (player == null || !player.isOnline()) {
            return 0;
        }
        ItemLayout layout = config().layout(layoutName);
        int given = 0;
        for (ItemSpec spec : layout.visible()) {
            if (!allowed(player, spec)) {
                continue;
            }
            org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
            int target = spec.slot();
            if (target >= 0 && target < inventory.getSize() && inventory.getItem(target) == null) {
                // configured slot is free
            } else {
                target = firstFreeHotbarSlot(inventory);
                if (target < 0) {
                    continue;
                }
            }
            ItemStack stack = build(spec, context);
            if (stack == null) {
                continue;
            }
            inventory.setItem(target, stack);
            given++;
        }
        if (given > 0) {
            player.updateInventory();
        }
        return given;
    }

    private int firstFreeHotbarSlot(org.bukkit.inventory.PlayerInventory inventory) {
        for (int slot = 0; slot < 9; slot++) {
            if (inventory.getItem(slot) == null) {
                return slot;
            }
        }
        for (int slot = 9; slot < inventory.getSize(); slot++) {
            if (inventory.getItem(slot) == null) {
                return slot;
            }
        }
        return -1;
    }

    /** Removes only the items this plugin tagged, wherever they are in the inventory. */
    public int clearPluginItems(Player player) {
        if (player == null) {
            return 0;
        }
        int removed = 0;
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (isStateItem(contents[slot])) {
                inventory.setItem(slot, null);
                removed++;
            }
        }
        ItemStack offhand = inventory.getItemInOffHand();
        if (isStateItem(offhand)) {
            inventory.setItemInOffHand(null);
            removed++;
        }
        return removed;
    }

    /** True when the stack is one of the configured UI items (lobby, waiting, spectator, post-match). */
    public boolean isStateItem(ItemStack stack) {
        return tagOf(stack, layoutKey) != null;
    }

    /** The configured item id of a stack, or {@code null}. */
    public String idOf(ItemStack stack) {
        return tagOf(stack, idKey);
    }

    /** The action configured for a stack, or {@code null}. */
    public String actionOf(ItemStack stack) {
        return tagOf(stack, actionKey);
    }

    /** The spec a stack was built from, resolved against the current configuration. */
    public ItemSpec specOf(ItemStack stack) {
        String id = idOf(stack);
        if (id == null) {
            return null;
        }
        for (ItemLayout layout : config().layouts()) {
            ItemSpec spec = layout.item(id).orElse(null);
            if (spec != null) {
                return spec;
            }
        }
        return null;
    }

    /** Builds a "no action" decoration item for the chest GUIs (fillers, labels). */
    public ItemStack decoration(String materialName, String name, List<String> lore) {
        Material material = Material.matchMaterial(materialName == null ? "GRAY_STAINED_GLASS_PANE" : materialName);
        if (material == null) {
            material = Material.GRAY_STAINED_GLASS_PANE;
        }
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Text.of(name == null ? " " : name));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(Text.of(lore));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** True when the player is allowed to use this item (permission list empty means everybody). */
    public boolean allowed(Player player, ItemSpec spec) {
        if (player == null || spec == null || !spec.requiresPermission()) {
            return true;
        }
        for (String permission : spec.permissions()) {
            if (player.hasPermission(permission)) {
                return true;
            }
        }
        return false;
    }

    private String tagOf(ItemStack stack, NamespacedKey key) {
        if (stack == null || stack.getType().isAir()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    /** Normalises an action name from the configuration for comparison. */
    public static String normaliseAction(String action) {
        return action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
    }
}
