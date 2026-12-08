package dev.maceroulette.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attributable;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * Saves everything a player had before entering an arena and restores it afterwards, so a match never
 * deletes a survival inventory, XP, effects or the previous game mode.
 *
 * <p>Multi-arena rules encoded here:</p>
 * <ul>
 *   <li>a snapshot is bound to the player <em>and</em> to the arena that took it, plus the round-trip
 *       it belongs to - so one arena's temporary state can never be restored as another arena's
 *       original state;</li>
 *   <li>an existing snapshot is never overwritten while it is pending (a player who switches arenas
 *       keeps their true original inventory);</li>
 *   <li>{@link #restore(Player, String)} consumes the snapshot exactly once, which makes restore
 *       idempotent even when the leave path, an elimination and the match cleanup all run;</li>
 *   <li>if the snapshot of a pending player is lost (a crash, an administrator clearing it) a fresh,
 *       empty but <em>safe</em> state is restored instead of leaving the player in arena gear.</li>
 * </ul>
 */
public final class PlayerStateManager {

    private final Map<UUID, Snapshot> snapshots = new HashMap<>();
    private final Logger logger;

    public PlayerStateManager() {
        this(null);
    }

    public PlayerStateManager(Logger logger) {
        this.logger = logger;
    }

    /**
     * One captured player state.
     *
     * @param arenaId  arena the player was entering when this was captured
     * @param restored how often this snapshot was already consumed (diagnostics)
     */
    public record Snapshot(
            String arenaId,
            GameMode gameMode,
            Location location,
            ItemStack[] contents,
            ItemStack[] armor,
            ItemStack offhand,
            double health,
            double maxHealth,
            int food,
            float saturation,
            float exhaustion,
            int level,
            float exp,
            Collection<PotionEffect> effects,
            boolean allowFlight,
            boolean flying,
            float walkSpeed,
            float flySpeed,
            boolean glowing,
            int fireTicks) {
    }

    // ------------------------------------------------------------------ capture

    public boolean has(UUID uuid) {
        return uuid != null && snapshots.containsKey(uuid);
    }

    /** Arena a pending snapshot was taken for, or {@code null}. */
    public String arenaOf(UUID uuid) {
        Snapshot snapshot = uuid == null ? null : snapshots.get(uuid);
        return snapshot == null ? null : snapshot.arenaId();
    }

    /**
     * Captures the player's original state for the given arena.
     *
     * @return {@code true} when a new snapshot was taken; {@code false} when one was already pending
     *         (it is deliberately left untouched - the player's true original state stays intact)
     */
    public boolean capture(Player player, String arenaId) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        Snapshot existing = snapshots.get(uuid);
        if (existing != null) {
            if (existing.arenaId() != null && !existing.arenaId().equals(arenaId)) {
                // A player who somehow moved between arenas keeps the very first original state: the
                // second arena's gear must never become the "original" state of the first one.
                if (logger != null) {
                    logger.warning("[state] " + player.getName() + " already had a snapshot for arena '"
                            + existing.arenaId() + "'; keeping it instead of capturing arena '"
                            + arenaId + "'.");
                }
            }
            return false;
        }
        double maxHealth = maxHealthOf(player);
        Snapshot snapshot = new Snapshot(
                arenaId,
                player.getGameMode(),
                player.getLocation().clone(),
                cloneAll(player.getInventory().getContents()),
                cloneAll(player.getInventory().getArmorContents()),
                cloneOrNull(player.getInventory().getItemInOffHand()),
                player.getHealth(),
                maxHealth,
                player.getFoodLevel(),
                player.getSaturation(),
                player.getExhaustion(),
                player.getLevel(),
                player.getExp(),
                List.copyOf(player.getActivePotionEffects()),
                player.getAllowFlight(),
                player.isFlying(),
                player.getWalkSpeed(),
                player.getFlySpeed(),
                player.isGlowing(),
                player.getFireTicks());
        snapshots.put(uuid, snapshot);
        return true;
    }

    /** Captures without an arena context (used by administrative paths and legacy callers). */
    public void capture(Player player) {
        capture(player, null);
    }

    private static ItemStack[] cloneAll(ItemStack[] stacks) {
        if (stacks == null) {
            return new ItemStack[0];
        }
        ItemStack[] copy = new ItemStack[stacks.length];
        for (int i = 0; i < stacks.length; i++) {
            copy[i] = stacks[i] == null ? null : stacks[i].clone();
        }
        return copy;
    }

    private static ItemStack cloneOrNull(ItemStack stack) {
        return stack == null ? null : stack.clone();
    }

    private static double maxHealthOf(Player player) {
        try {
            Attributable attributable = player;
            AttributeInstance instance = attributable.getAttribute(Attribute.MAX_HEALTH);
            if (instance != null && instance.getBaseValue() > 0) {
                return instance.getBaseValue();
            }
        } catch (RuntimeException ex) {
            // An API build without the attribute: fall back to the vanilla default.
        }
        return 20.0;
    }

    // ------------------------------------------------------------------ restore

    /**
     * Puts the player back exactly as they were before the match.
     *
     * @param expectedArena when not {@code null}, the snapshot is only restored if it was taken for
     *                      this arena - a reset of arena A can never restore arena B's state
     * @return {@code true} when a snapshot was consumed
     */
    public boolean restore(Player player, String expectedArena) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        Snapshot snapshot = snapshots.get(uuid);
        if (snapshot == null) {
            return false;
        }
        if (expectedArena != null && snapshot.arenaId() != null
                && !snapshot.arenaId().equals(expectedArena)) {
            return false;
        }
        snapshots.remove(uuid);
        apply(player, snapshot);
        return true;
    }

    /** True when a snapshot is waiting for this player (any arena). */
    public boolean hasPending(java.util.UUID uuid) {
        return uuid != null && snapshots.containsKey(uuid);
    }

    /** Restores the pending snapshot regardless of the arena it belonged to. */
    public boolean restore(Player player) {
        return restore(player, null);
    }

    private void apply(Player player, Snapshot snapshot) {
        player.setFireTicks(0);
        player.setGlowing(snapshot.glowing());
        player.setWalkSpeed(snapshot.walkSpeed());
        player.setFlySpeed(snapshot.flySpeed());
        player.setGameMode(snapshot.gameMode());
        player.setAllowFlight(snapshot.allowFlight());
        player.getInventory().clear();
        // Armour and offhand before the contents: setContents() re-lays the whole inventory and would
        // otherwise overwrite the armour slots with the (empty) arena gear.
        player.getInventory().setArmorContents(cloneAll(snapshot.armor()));
        player.getInventory().setItemInOffHand(cloneOrNull(snapshot.offhand()));
        player.getInventory().setContents(cloneAll(snapshot.contents()));
        clearEffects(player);
        for (PotionEffect effect : snapshot.effects()) {
            player.addPotionEffect(effect);
        }
        player.setLevel(snapshot.level());
        player.setExp(snapshot.exp());
        player.setFoodLevel(snapshot.food());
        player.setSaturation(snapshot.saturation());
        player.setExhaustion(snapshot.exhaustion());
        player.setFireTicks(snapshot.fireTicks());
        double max = Math.max(1.0, maxHealthOf(player));
        player.setHealth(Math.max(1.0, Math.min(max, snapshot.health())));
        if (snapshot.location() != null && snapshot.location().getWorld() != null) {
            player.teleport(snapshot.location());
        }
        player.setFlying(snapshot.flying() && player.getAllowFlight());
        player.updateInventory();
    }

    /**
     * Restores the player into a known safe state without a snapshot.
     *
     * <p>Used when a player is put into an arena or returned to the lobby and no snapshot exists (a
     * server restart in the middle of a match, an administrator-cleared snapshot). It never leaves
     * arena gear or arena-only effects behind.</p>
     */
    public void resetToLobbyBaseline(Player player) {
        if (player == null) {
            return;
        }
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);
        clearEffects(player);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        double max = Math.max(1.0, maxHealthOf(player));
        player.setHealth(max);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExhaustion(0.0f);
        player.setLevel(0);
        player.setExp(0.0f);
        player.setGlowing(false);
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
        player.updateInventory();
    }

    private static void clearEffects(Player player) {
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
    }

    /**
     * A neutral state for a player who is about to be handed to a new arena.
     *
     * <p>Used by "Play Again": the player must not arrive in the next arena's lobby carrying the previous
     * match's gear, effects or flight. This deliberately does <em>not</em> touch the pending snapshot -
     * {@code GameServices.terminateParticipation} already consumed exactly one snapshot before calling
     * it, so calling this twice cannot restore or duplicate anything.</p>
     */
    public void enterLobbyNeutral(Player player) {
        resetToLobbyBaseline(player);
        if (player != null) {
            player.setGlowing(false);
            player.setInvulnerable(false);
        }
    }

    /** Applies the standard "match participant" state (fresh survival player, no leftovers). */
    public void enterMatchState(Player player) {
        if (player == null) {
            return;
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);
        player.setHealth(Math.max(1.0, maxHealthOf(player)));
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExhaustion(0.0f);
        player.setLevel(0);
        player.setExp(0.0f);
        player.setGlowing(false);
        clearEffects(player);
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
    }

    // ------------------------------------------------------------------ bookkeeping

    public void forget(UUID uuid) {
        if (uuid != null) {
            snapshots.remove(uuid);
        }
    }

    public void forgetAll() {
        snapshots.clear();
    }

    /** Drops every snapshot that belongs to one arena (arena deletion). */
    public int forgetArena(String arenaId) {
        int before = snapshots.size();
        snapshots.entrySet().removeIf(entry -> entry.getValue().arenaId() != null
                && entry.getValue().arenaId().equals(arenaId));
        return before - snapshots.size();
    }

    public int trackedPlayers() {
        return snapshots.size();
    }

    public List<UUID> tracked() {
        return List.copyOf(snapshots.keySet());
    }

    /** Pending snapshots of one arena (used by the arena reset and the leak checks). */
    public List<UUID> trackedIn(String arenaId) {
        List<UUID> out = new ArrayList<>();
        for (Map.Entry<UUID, Snapshot> entry : snapshots.entrySet()) {
            if (entry.getValue().arenaId() != null && entry.getValue().arenaId().equals(arenaId)) {
                out.add(entry.getKey());
            }
        }
        return out;
    }
}
