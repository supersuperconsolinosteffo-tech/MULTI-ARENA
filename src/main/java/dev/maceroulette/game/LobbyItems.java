package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ItemLayout;
import dev.maceroulette.core.ScoreboardContext;
import org.bukkit.entity.Player;

/**
 * Hands out the state items and nothing else.
 *
 * <p>A thin adapter over {@link StateItems} that names the four states in one place, so every call site
 * (join, level change, elimination, match end, reconnect, back-to-lobby) uses the same layout name and
 * cannot drift.</p>
 */
public final class LobbyItems {

    private final MaceRoulettePlugin plugin;
    private final GameServices services;

    public LobbyItems(MaceRoulettePlugin plugin, GameServices services) {
        this.plugin = plugin;
        this.services = services;
    }

    /**
     * Main lobby items (selector, statistics, party).
     *
     * <p>Placed with the non-destructive variant: a player arriving from an arena has just had their
     * pre-match inventory restored, and an item must never overwrite something the player owns. When the
     * configured slot is taken, the item goes to the first free slot; when the inventory is full, the
     * item is simply not given.</p>
     */
    public int giveMainLobby(Player player) {
        services.items().clearPluginItems(player);
        return services.items().giveLayoutSafe(player, ItemLayout.MAIN_LOBBY, services.context(player));
    }

    /** Waiting-lobby items of the arena the player just joined. */
    public int giveWaiting(Player player, Arena arena) {
        ScoreboardContext context = services.context(player)
                .with("arena", arena == null ? "-" : arena.displayName())
                .with("arena_id", arena == null ? "-" : arena.id());
        services.items().clearPluginItems(player);
        return services.items().giveLayoutSafe(player, ItemLayout.WAITING, context);
    }

    /** Spectator items, so an eliminated player can immediately choose their next step. */
    public int giveSpectator(Player player) {
        services.items().clearPluginItems(player);
        return services.items().giveLayoutSafe(player, ItemLayout.SPECTATOR, services.context(player));
    }

    /** Post-match items (Play Again / Back to Lobby). */
    public int givePostMatch(Player player) {
        services.items().clearPluginItems(player);
        return services.items().giveLayoutSafe(player, ItemLayout.POST_MATCH, services.context(player));
    }

    /** Removes only this plugin's items. */
    public int clear(Player player) {
        return services.items().clearPluginItems(player);
    }

    /** Keeps the lobby compass working as before while the configured items are also applied. */
    public void ensureLobbyState(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        giveMainLobby(player);
        if (plugin.config().giveLobbyCompass
                && plugin.itemConfig().layout(ItemLayout.MAIN_LOBBY).item("arena-selector").isEmpty()) {
            // Only when the administrator removed the configured selector: keep a way in.
            plugin.lobby().giveCompass(player);
        }
    }
}
