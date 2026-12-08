package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.Arena;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Player lifecycle, routed per arena.
 *
 * <p>On join the player's arena (if any) is resolved from the authoritative mapping and handed the
 * reconnect; otherwise the main lobby rules apply (optional auto-teleport, compass, a pending snapshot
 * from a match that ended while they were offline). On quit only the arena the player really belongs to
 * is notified, and the visibility bookkeeping of that player is dropped.</p>
 */
public final class ConnectionListener implements Listener {

    private final MaceRoulettePlugin plugin;

    public ConnectionListener(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // One tick later: the client has its world, the inventory is settled and a teleport sticks.
        plugin.getServer().getScheduler().runTask(plugin, () -> handleJoin(player));
    }

    private void handleJoin(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena != null) {
            arena.game().handleJoin(player);
            plugin.arenas().refreshVisibility(player);
            return;
        }
        if (plugin.playerStates().has(player.getUniqueId())) {
            // The player was in a match that ended (or the server restarted) while they were offline.
            boolean restored = plugin.playerStates().restore(player);
            if (!restored) {
                plugin.playerStates().resetToLobbyBaseline(player);
            }
            if (!plugin.arenas().teleportToMainLobby(player) && plugin.lobby().isBuilt()) {
                plugin.lobby().teleport(player);
            }
        } else if (plugin.config().autoTeleportToMainLobby && plugin.arenas().hasMainLobby()) {
            plugin.arenas().teleportToMainLobby(player);
        }
        if (plugin.config().giveLobbyCompass) {
            plugin.lobby().giveCompass(player);
        }
        plugin.arenas().refreshVisibility(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena != null) {
            arena.game().handleQuit(player);
        }
        plugin.arenas().visibility().forget(player.getUniqueId());
        plugin.arenas().refreshAllVisibility();
    }
}
