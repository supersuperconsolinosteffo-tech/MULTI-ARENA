package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ItemSpec;
import dev.maceroulette.core.ScoreboardContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Owns the post-elimination and post-match screens.
 *
 * <p>The buttons are not a separate inventory the plugin has to keep open: they are hotbar items handed
 * out in the spectator state and again when a match ends, exactly like BedWars1058's "Play Again" and
 * "Return to Lobby" items. A player can therefore close the inventory, walk around, and still click the
 * right thing - and there is no open-inventory state to leak when the match ends underneath them.</p>
 *
 * <p>{@link #open(Player, boolean, String)} additionally shows a menu inventory, which is what "the
 * post-match menu" is when the configured items are the give-out variety; it is closed again by
 * {@link #close(Player)} before any transition so a stale inventory cannot be clicked twice.</p>
 */
public final class PostMatchMenus {

    /** Marks a plugin-controlled inventory so its clicks are always cancelled first. */
    public static final class Holder implements InventoryHolder {
        private final String kind;
        private Inventory inventory;

        public Holder(String kind) {
            this.kind = kind;
        }

        public String kind() {
            return kind;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void inventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    private final MaceRoulettePlugin plugin;
    private final GameServices services;
    private final Map<UUID, String> winnerOf = new HashMap<>();

    public PostMatchMenus(MaceRoulettePlugin plugin, GameServices services) {
        this.plugin = plugin;
        this.services = services;
    }

    /**
     * Shows the post-match state: the hotbar items of the {@code post-match} layout plus an optional
     * summary inventory.
     *
     * @param winner  true for the winner (announced with a title), false for everybody else
     * @param arena   arena display name for the messages, may be {@code null}
     */
    public void open(Player player, boolean winner, String arena) {
        if (player == null || !player.isOnline()) {
            return;
        }
        winnerOf.put(player.getUniqueId(), winner ? player.getName() : null);
        ScoreboardContext context = services.context(player)
                .with("seconds", services.settings().postMatchSeconds());
        services.items().clearPluginItems(player);
        services.items().giveLayoutSafe(player, dev.maceroulette.core.ItemLayout.POST_MATCH, context);
        if (services.settings().titlesEnabled()) {
            messagesFor(player).title(player, winner ? "postgame.title.winner" : "postgame.title.loser",
                    winner ? "postgame.subtitle.winner" : "postgame.subtitle.loser",
                    services.settings().titleFadeIn(), services.settings().titleStay(),
                    services.settings().titleFadeOut(),
                    "arena", arena == null ? "-" : arena, "seconds",
                    String.valueOf(services.settings().postMatchSeconds()));
        }
        if (services.settings().actionBarsEnabled()) {
            messagesFor(player).actionBar(player, "postgame.action-bar",
                    "seconds", String.valueOf(services.settings().postMatchSeconds()),
                    "arena", arena == null ? "-" : arena);
        }
        services.refreshScoreboard(player);
    }

    /** The messaging facade bound to a player's arena (or to the global lobby when there is none). */
    private dev.maceroulette.game.ArenaUI messagesFor(Player player) {
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        return arena != null ? arena.ui() : plugin.arenas().lobbyUi();
    }

    /** Delegates to the statistics screen (kept here so call sites use one menu facade). */
    public void openStats(Player player) {
        new StatsMenu(plugin, services).openStats(player);
    }

    /** Delegates to the spectator teleport menu. */
    public void openSpectatorTargets(Player player) {
        new StatsMenu(plugin, services).openSpectatorTargets(player);
    }

    /** Delegates to the party menu. */
    public void openParty(Player player) {
        new StatsMenu(plugin, services).openParty(player);
    }

    /** Opens the summary inventory of the post-match screen. */
    public void openMenu(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        ScoreboardContext context = services.context(player);
        Holder holder = new Holder("post-match");
        int size = 27;
        Inventory inventory = Bukkit.createInventory(holder, size,
                dev.maceroulette.util.Text.of(plugin.messages().raw("postgame.menu-title")));
        holder.inventory(inventory);
        for (ItemSpec spec : plugin.itemConfig().layout(dev.maceroulette.core.ItemLayout.POST_MATCH).visible()) {
            org.bukkit.inventory.ItemStack stack = services.items().build(spec, context);
            if (stack != null && spec.slot() < size) {
                inventory.setItem(spec.slot(), stack);
            }
        }
        player.openInventory(inventory);
    }

    /** Closes any post-match inventory and clears the menu's bookkeeping for a player. */
    public void close(Player player) {
        if (player == null) {
            return;
        }
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof Holder) {
            player.closeInventory();
        }
        winnerOf.remove(player.getUniqueId());
    }

    /** Winner name remembered for the ending scoreboard/context, or {@code null}. */
    public String winnerName(UUID player) {
        return player == null ? null : winnerOf.get(player);
    }

    /** True when the inventory belongs to this class (used by the click listener). */
    public boolean owns(org.bukkit.inventory.InventoryHolder holder) {
        return holder instanceof Holder;
    }

    public void clear() {
        winnerOf.clear();
    }
}
