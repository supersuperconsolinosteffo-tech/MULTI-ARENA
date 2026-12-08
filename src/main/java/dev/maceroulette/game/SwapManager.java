package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.MatchSession;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * The one-time swap: the real player takes the place of their mirrored clone and the clone
 * instantly jumps to the old position, keeping the reflection relationship valid.
 */
public final class SwapManager {

    private final MaceRoulettePlugin plugin;
    private final Arena arena;

    public SwapManager(MaceRoulettePlugin plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    /** The arena whose single-use swaps this manager owns. */
    public Arena arena() {
        return arena;
    }

    public void requestSwap(Player player) {
        GameManager game = arena.game();
        if (player == null || !arena.containsPlayer(player.getUniqueId())) {
            arena.ui().send(player, "swap.not-participant");
            return;
        }
        if (!game.isRunning()) {
            arena.ui().send(player, "swap.not-participant");
            return;
        }
        if (!game.state().isSwapAllowed()) {
            arena.ui().send(player, "swap.denied-state");
            return;
        }
        MatchSession session = game.session();
        if (session == null) {
            arena.ui().send(player, "swap.not-participant");
            return;
        }
        Location origin = player.getLocation().clone();
        Location mirror = arena.clones().mirrorLocation(player);
        if (mirror == null) {
            arena.ui().send(player, "swap.denied-state");
            return;
        }
        if (origin.distanceSquared(mirror) < 0.5625) {
            arena.ui().send(player, "swap.too-close");
            return;
        }
        MatchSession.SwapResult result = session.useSwap(player.getUniqueId());
        switch (result) {
            case SUCCESS -> performSwap(player, origin, mirror);
            case NOT_PARTICIPANT -> arena.ui().send(player, "swap.not-participant");
            case ELIMINATED -> arena.ui().send(player, "swap.eliminated");
            case ALREADY_USED -> {
                arena.ui().send(player, "swap.already");
                arena.ui().swapIndicator(player, true);
            }
            case DISCONNECTED -> arena.ui().send(player, "swap.denied-state");
            case DISABLED -> arena.ui().send(player, "swap.disabled");
        }
    }

    private void performSwap(Player player, Location origin, Location mirror) {
        // Teleport first, then immediately re-sync the clone: the pair changes places in one tick,
        // so nobody can observe a duplicated or missing figure.
        Location destination = mirror.clone();
        destination.setYaw(origin.getYaw());
        destination.setPitch(origin.getPitch());
        player.setFallDistance(0.0f);
        player.teleport(destination);
        arena.clones().refresh(player);

        if (plugin.config().swapEffects) {
            spawnEffects(origin);
            spawnEffects(destination);
            // Only this arena's players hear the swap: a world-wide sound would leak into every
            // other match sharing the world.
            for (Player viewer : arena.ui().recipients()) {
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.6f);
            }
        }
        // The swap item and the /swap command share this exact path, so the one-use-per-match
        // limit and the removal of the item can never disagree.
        arena.items().removeSwapItem(player);
        arena.ui().send(player, "swap.used");
        arena.ui().swapIndicator(player, true);
        arena.ui().actionBar(player, "swap.used-bar");
    }

    private void spawnEffects(Location location) {
        arena.ui().particles(location.clone().add(0, 1.0, 0), Particle.PORTAL, 40, 0.5, 0.9, 0.5, 0.4);
        arena.ui().particles(location.clone().add(0, 1.0, 0), Particle.REVERSE_PORTAL, 25, 0.4, 0.8, 0.4, 0.05);
        arena.ui().sound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.2f);
    }
}
