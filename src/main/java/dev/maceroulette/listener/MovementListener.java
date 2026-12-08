package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.Arena;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

/**
 * Applies the formation lock of the arena the moving player belongs to.
 *
 * <p>The freeze is per arena: the listener resolves the player's arena and asks <em>that</em> arena's
 * {@link dev.maceroulette.game.FreezeManager}. A player of arena B is never held in place by an event
 * that belongs to arena A's round intro, and a player without an arena is never affected at all.</p>
 */
public final class MovementListener implements Listener {

    private final MaceRoulettePlugin plugin;

    public MovementListener(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            return;
        }
        if (arena.freeze().frozenCount() == 0 && !arena.freeze().isFrozen(player)) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        Location enforced = arena.freeze().enforceMove(player, from, to);
        if (enforced != null) {
            event.setTo(enforced);
        }
    }
}
