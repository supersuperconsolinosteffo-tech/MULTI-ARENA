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

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        // Every plugin-owned inventory is read-only, whatever slot was clicked.
        if (event.getView().getTopInventory().getHolder() instanceof PostMatchMenus.Holder
                || event.getView().getTopInventory().getHolder() instanceof dev.maceroulette.command.ArenaMenu.MenuHolder) {
            event.setCancelled(true);
            if (event.getClickedInventory() != null
                    && event.getClickedInventory().equals(event.getView().getTopInventory())) {
                handleClick(player, event.getCurrentItem(), event.getClick());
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
        boolean pluginInventory = event.getView().getTopInventory().getHolder() instanceof PostMatchMenus.Holder
                || event.getView().getTopInventory().getHolder() instanceof dev.maceroulette.command.ArenaMenu.MenuHolder;
        if (pluginInventory) {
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

    /** Handles a click on a plugin item or inside a plugin inventory. */
    public void handleClick(Player player, ItemStack clicked, ClickType click) {
        if (player == null || clicked == null) {
            return;
        }
        ItemSpec spec = services.items().specOf(clicked);
        String action = services.items().actionOf(clicked);
        if (spec == null) {
            return;
        }
        if (!services.items().allowed(player, spec)) {
            plugin.arenas().lobbyUi().send(player, "items.no-permission");
            return;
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
