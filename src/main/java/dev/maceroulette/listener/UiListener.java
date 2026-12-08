package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ItemSpec;
import dev.maceroulette.game.Arena;
import dev.maceroulette.game.GameServices;
import dev.maceroulette.game.PostMatchMenus;
import dev.maceroulette.game.StateItems;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Click, drop, drag and interaction handling for the configured UI items.
 *
 * <p>Security model: an action is only executed when the clicked stack carries the plugin's own
 * persistent tag <em>and</em> the tag resolves to a currently configured item of the current state. A
 * player who renames a lime dye, drops an item into a chest, or keeps a stale post-match button after
 * the match was reset therefore gets nothing. Every GUI of the plugin is cancelled for the duration of
 * the click, so items can never be moved out of a menu, and drops are refused while the item is owned by
 * a plugin layout.</p>
 */
public final class UiListener implements Listener {

    private final MaceRoulettePlugin plugin;
    private final GameServices services;

    public UiListener(MaceRoulettePlugin plugin, GameServices services) {
        this.plugin = plugin;
        this.services = services;
    }

    // ------------------------------------------------------------------ inventory clicks

    /**
     * True for every inventory this plugin creates: the pair of icon menus, the statistics screen, the
     * spectator target list and the party overview.
     *
     * <p>All of them share one rule - read only, never a source of items - so the check lives in one
     * place. A menu added later that forgets to be listed here is exactly how "drag the paper out of the
     * statistics screen" becomes a duplication bug.</p>
     */
    private static boolean isPluginInventory(org.bukkit.inventory.InventoryHolder holder) {
        return holder instanceof PostMatchMenus.Holder
                || holder instanceof dev.maceroulette.command.ArenaMenu.MenuHolder
                || holder instanceof dev.maceroulette.game.StatsMenu.Holder;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        // Every plugin-owned inventory is read-only, whatever slot was clicked.
        if (isPluginInventory(event.getView().getTopInventory().getHolder())) {
            event.setCancelled(true);
            if (event.getClickedInventory() != null
                    && event.getClickedInventory().equals(event.getView().getTopInventory())) {
                boolean handled = handleClick(player, event.getCurrentItem(), event.getClick());
                if (!handled) {
                    handleMenuClick(player, event.getView().getTopInventory().getHolder(),
                            event.getRawSlot(), event.getClick());
                }
            }
            return;
        }
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        if (services.items().isStateItem(current) || services.items().isStateItem(cursor)) {
            // A plugin item must never leave the player's own inventory.
            boolean ownInventory = event.getClickedInventory() != null
                    && event.getClickedInventory().getType() == InventoryType.PLAYER;
            if (!ownInventory || event.getClick() == ClickType.NUMBER_KEY
                    || event.getClick() == ClickType.SWAP_OFFHAND || event.isShiftClick()) {
                event.setCancelled(true);
                player.updateInventory();
                return;
            }
            if (services.items().isStateItem(current)) {
                event.setCancelled(true);
                handleClick(player, current, event.getClick());
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        if (isPluginInventory(event.getView().getTopInventory().getHolder())) {
            event.setCancelled(true);
            return;
        }
        for (ItemStack stack : event.getNewItems().values()) {
            if (services.items().isStateItem(stack)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** Shift-F swaps the selected hotbar slot with the offhand; it must not move a plugin item. */
    @EventHandler(ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (services.items().isStateItem(event.getMainHandItem())
                || services.items().isStateItem(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ drops

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (services.items().isStateItem(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
            plugin.arenas().lobbyUi().send(event.getPlayer(), "items.no-drop");
        }
    }

    // ------------------------------------------------------------------ interaction

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || !services.items().isStateItem(item)) {
            return;
        }
        Player player = event.getPlayer();
        String action = services.items().actionOf(item);
        switch (StateItems.normaliseAction(action)) {
            case "arena-menu" -> {
                event.setCancelled(true);
                plugin.menu().open(player);
            }
            case "stats" -> {
                event.setCancelled(true);
                services.menus().openStats(player);
            }
            case "leave" -> {
                event.setCancelled(true);
                leave(player);
            }
            case "spectate" -> {
                event.setCancelled(true);
                services.menus().openSpectatorTargets(player);
            }
            case "play-again" -> {
                event.setCancelled(true);
                services.playAgain(player);
            }
            case "back-to-lobby" -> {
                event.setCancelled(true);
                services.backToLobby(player);
            }
            case "party" -> {
                event.setCancelled(true);
                services.menus().openParty(player);
            }
            case "command" -> {
                event.setCancelled(true);
                runCommand(player, item);
            }
            default -> {
                // 'none': the item is decorative, but still not a usable block/item.
                event.setCancelled(true);
            }
        }
    }

    // ------------------------------------------------------------------ dispatch

    /**
     * Handles a click on a plugin item or inside a plugin inventory.
     *
     * @return {@code true} when the clicked stack was one of the plugin's own tagged items, so the
     *         caller knows whether the click still needs a menu-specific interpretation
     */
    public boolean handleClick(Player player, ItemStack clicked, ClickType click) {
        if (player == null || clicked == null) {
            return false;
        }
        ItemSpec spec = services.items().specOf(clicked);
        String action = services.items().actionOf(clicked);
        if (spec == null) {
            return false;
        }
        if (!services.items().allowed(player, spec)) {
            plugin.arenas().lobbyUi().send(player, "items.no-permission");
            return true;
        }
        switch (StateItems.normaliseAction(action)) {
            case "arena-menu" -> plugin.menu().open(player);
            case "stats" -> services.menus().openStats(player);
            case "leave" -> leave(player);
            case "spectate" -> services.menus().openSpectatorTargets(player);
            case "play-again" -> services.playAgain(player);
            case "back-to-lobby" -> services.backToLobby(player);
            case "party" -> services.menus().openParty(player);
            case "command" -> runCommand(player, clicked);
            default -> {
                // nothing to do for decorative items
            }
        }
        return true;
    }

    /**
     * The actions of the plain (untagged) menu icons: the statistics screen, the spectator target list
     * and the party overview.
     *
     * <p>Those inventories are cancelled for every click, so an item can never be taken out of them;
     * this method adds the meaning on top. Slot and id are re-validated against the live state - a
     * target may have been eliminated (or left the arena) between the screenshot on screen and the
     * click, and the click must then do nothing rather than teleport a spectator through a wall.</p>
     */
    private void handleMenuClick(Player player, org.bukkit.inventory.InventoryHolder holder, int slot,
                                 ClickType click) {
        if (!(holder instanceof dev.maceroulette.game.StatsMenu.Holder menu)) {
            return;
        }
        String kind = menu.kind() == null ? "" : menu.kind();
        switch (kind) {
            case "spectate" -> {
                if (slot < 0 || slot >= menu.ids().size()) {
                    return;
                }
                java.util.UUID targetId;
                try {
                    targetId = java.util.UUID.fromString(menu.ids().get(slot));
                } catch (IllegalArgumentException ex) {
                    return;
                }
                services.spectate(player, targetId);
            }
            case "party" -> {
                String id = slot >= 0 && slot < menu.ids().size() ? menu.ids().get(slot) : null;
                if ("create".equals(id)) {
                    services.partyCreateFromMenu(player);
                }
                // Every other party icon is informational; the commands are documented in the menu.
            }
            default -> {
                // "stats": a read-only scoreboard of numbers, no click has a meaning.
            }
        }
    }

    private void leave(Player player) {
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            services.returnToLobby(player, null);
            return;
        }
        arena.game().leave(player);
        services.lobbyItems().ensureLobbyState(player);
        services.refreshScoreboard(player);
    }

    private void runCommand(Player player, ItemStack stack) {
        ItemSpec spec = services.items().specOf(stack);
        if (spec == null) {
            return;
        }
        String command = spec.command();
        if (command == null || command.isBlank()) {
            return;
        }
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        List<String> parts = List.of(command.trim().split("\\s+"));
        // Run as the player, on the next tick, so the click event has finished first.
        String[] args = parts.toArray(new String[0]);
        plugin.getServer().getScheduler().runTask(plugin,
                () -> player.performCommand(String.join(" ", args)));
    }
}
