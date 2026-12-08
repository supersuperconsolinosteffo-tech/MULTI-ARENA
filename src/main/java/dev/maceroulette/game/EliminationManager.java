package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.MatchSession;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Central elimination logic. Every way a player can leave the match (mace hit, void fall,
 * disconnect, admin stop) goes through here exactly once, which is what keeps clones, items,
 * swaps and the win condition consistent.
 */
public final class EliminationManager {

    private final MaceRoulettePlugin plugin;
    private final Arena arena;
    private final List<UUID> eliminatedThisMatch = new ArrayList<>();

    public EliminationManager(MaceRoulettePlugin plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    /** The arena whose eliminations this manager owns. */
    public Arena arena() {
        return arena;
    }

    /**
     * Eliminates a player.
     *
     * @return true when this call actually eliminated the player (false when already gone)
     */
    public boolean eliminate(Player victim, String reasonKey, boolean disconnected) {
        return eliminate(victim, null, reasonKey, disconnected);
    }

    /**
     * Eliminates a player and credits the elimination to {@code killerUuid}.
     *
     * <p>The killer is passed in rather than inferred from the session because the round resolution knows
     * who swung the mace; the statistics must be credited even when the killer has already been
     * eliminated by a swap in the same tick.</p>
     */
    public boolean eliminate(Player victim, UUID killerUuid, String reasonKey, boolean disconnected) {
        GameManager game = arena.game();
        if (victim != null && !arena.containsPlayer(victim.getUniqueId())) {
            // Never eliminate a player through an arena they do not belong to.
            return false;
        }
        MatchSession session = game.session();
        if (session == null || victim == null) {
            return false;
        }
        MatchSession.EliminateResult result = session.eliminate(victim.getUniqueId());
        if (result == MatchSession.EliminateResult.NOT_PARTICIPANT
                || result == MatchSession.EliminateResult.ALREADY_GONE) {
            return false;
        }
        if (eliminatedThisMatch.add(victim.getUniqueId())) {
            // An eliminated player is free again immediately (and leaves the formation).
            arena.freeze().release(victim);
        }
        arena.clones().removeClone(victim);
        arena.items().purge(victim);

        // Statistics: one elimination against the victim, credited to the killer when there is one.
        dev.maceroulette.game.GameServices services = plugin.services();
        if (services != null) {
            services.recordDeath(victim.getUniqueId(), victim.getName());
            if (killerUuid != null) {
                Player killer = plugin.getServer().getPlayer(killerUuid);
                services.recordElimination(killerUuid, killer == null ? null : killer.getName());
            }
        }

        String remaining = String.valueOf(session.livingCount());
        arena.ui().broadcast("eliminated.broadcast", "player", victim.getName(), "remaining", remaining);
        arena.ui().sound(victim.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.6f, 1.4f);

        if (victim.isOnline()) {
            sendToSpectator(victim);
            giveSpectatorButtons(victim);
            if (!disconnected) {
                arena.ui().title(victim, "eliminated.title", "eliminated.subtitle");
                arena.ui().send(victim, reasonKey == null ? "eliminated.hint" : reasonKey);
                arena.ui().send(victim, "eliminated.hint");
                // The mandatory post-elimination screen: Play Again / Back to Lobby items, always.
                if (services != null) {
                    services.menus().open(victim, false, arena.displayName());
                }
            }
        }
        game.onEliminationResolved(victim, result == MatchSession.EliminateResult.LAST_STANDING);
        return true;
    }

    /** Puts a player into spectator mode above the arena, unable to interfere. */
    public void sendToSpectator(Player player) {
        Location target = arena.platform().spectatorLocation();
        player.setGameMode(GameMode.SPECTATOR);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, Integer.MAX_VALUE, 0, false, false, false));
        if (target != null && target.getWorld() != null) {
            arena.freeze().teleport(player, target);
        }
        arena.ui().particles(target, Particle.SOUL, 15, 0.6);
    }

    /**
     * Hands an eliminated participant the mandatory post-elimination buttons.
     *
     * <p>The spectator layout on its own is not enough: its only enabled entries are "Play Again" and
     * "Back to Lobby", and the teleport entry ships disabled, so an inventory that is not empty makes
     * both buttons land in fallback slots - or nowhere at all. That left eliminated players with no
     * way out of the match. The post-match layout (the same two buttons, at their dedicated slots) is
     * therefore merged in afterwards; it never pages in during a live match, so there is exactly one
     * consumer of it. A player whose inventory is full still has "Play Again" at slot 0, because
     * clearing this plugin's own items always frees that slot first.</p>
     */
    private void giveSpectatorButtons(Player player) {
        dev.maceroulette.game.GameServices services = plugin.services();
        if (player == null || services == null || !player.isOnline()) {
            return;
        }
        services.lobbyItems().giveSpectator(player);
        services.items().giveLayoutSafe(player, dev.maceroulette.core.ItemLayout.POST_MATCH,
                services.context(player));
    }

    /** Called when a participant dies from a non-plugin cause (void, etc). */
    public void handleUnexpectedDeath(Player player) {
        GameManager game = arena.game();
        if (!game.isInMatch() || !game.isLivingPlayer(player)) {
            return;
        }
        // A living player may only leave the match through a verified mace smash. If something
        // outside the game rules manages to kill a participant (/kill, another plugin, a bug), the
        // player is put back on their feet instead of being eliminated: an accidental death must
        // never decide a round. Damage protection usually prevents this path entirely.
        plugin.getLogger().warning("[game] " + player.getName()
                + " died during a match - reviving instead of eliminating"
                + " (only a verified mace smash eliminates a player).");
        plugin.getServer().getScheduler().runTask(plugin, () -> revive(player));
    }

    /** Puts a living participant back into the arena after an unexpected death. */
    private void revive(Player player) {
        if (!player.isOnline()) {
            return;
        }
        MatchSession session = arena.game().session();
        if (session == null || !session.isLiving(player.getUniqueId())) {
            return;
        }
        if (player.isDead()) {
            player.spigot().respawn();
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setFallDistance(0.0f);
        arena.freeze().teleport(player, arena.platform().clampInsideArena(player.getLocation(), 1.2));
        arena.clones().refresh(player);
        arena.ui().send(player, "round.revived");
    }

    public List<UUID> eliminatedThisMatch() {
        return List.copyOf(eliminatedThisMatch);
    }

    public void clear() {
        eliminatedThisMatch.clear();
    }
}
