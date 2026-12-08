package dev.maceroulette.game;

import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.GameState;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Keeps the living players of <em>one</em> arena exactly where the round formation put them while the
 * mace chooses.
 *
 * <p>The lock is derived from that arena's state machine ({@link GameState#isMovementLocked()}), not
 * from a flag some code path has to remember to clear: while the arena is in {@code ROUND_INTRO},
 * {@code ASSASSIN_ANNOUNCE} or {@code MACE_TRAVEL} its players are frozen, and the moment its state
 * becomes {@code ATTACK} - which happens only after the assassin received the mace and the wind charge
 * - they can move again. A periodic {@link #verify()} sweep releases anybody who is no longer locked.</p>
 *
 * <p>Every arena owns its own instance, so a player in arena B can never be frozen (or released) by
 * an event that belongs to arena A. Only players this arena has actually locked are ever touched.</p>
 */
public final class FreezeManager {

    /** How far a player may be moved in one step before it is treated as a server teleport. */
    public static final double TELEPORT_DISTANCE = 1.5;

    private final Arena arena;
    /** Walk/fly speed the player had before the lock, restored on release. */
    private final Map<UUID, Float> savedWalkSpeed = new HashMap<>();
    private final Map<UUID, Float> savedFlySpeed = new HashMap<>();
    /** Position the player is being held at; also the reference for the teleport escape hatch. */
    private final Map<UUID, Location> anchors = new HashMap<>();
    /** Destinations of our own teleports, so they are never mistaken for player movement. */
    private final Map<UUID, Location> expectedTeleports = new HashMap<>();
    private final Set<UUID> frozen = new HashSet<>();

    public FreezeManager(Arena arena) {
        this.arena = arena;
    }

    /** True when this arena's state machine currently forbids movement for this player. */
    public boolean shouldLock(Player player) {
        if (player == null) {
            return false;
        }
        GameManager game = arena.game();
        return game != null
                && game.state().isMovementLocked()
                && game.isInMatch()
                && game.isLivingPlayer(player);
    }

    /** Freezes every currently living participant of this arena (used at the start of a round). */
    public void lockLivingPlayers() {
        GameManager game = arena.game();
        if (game == null || game.session() == null) {
            return;
        }
        for (UUID uuid : game.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && arena.containsPlayer(uuid)) {
                lock(player);
            }
        }
        verify();
    }

    /** Freezes one player. Idempotent. */
    public void lock(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (frozen.contains(uuid)) {
            anchors.put(uuid, player.getLocation().clone());
            return;
        }
        savedWalkSpeed.put(uuid, player.getWalkSpeed());
        savedFlySpeed.put(uuid, player.getFlySpeed());
        frozen.add(uuid);
        anchors.put(uuid, player.getLocation().clone());
        player.setWalkSpeed(0.0f);
        player.setFlySpeed(0.0f);
        player.setSprinting(false);
        if (player.isFlying()) {
            player.setFlying(false);
        }
        player.setFallDistance(0.0f);
        player.setVelocity(new Vector(0.0, 0.0, 0.0));
    }

    /** Releases one player and restores the speeds they had before the lock. */
    public void release(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!frozen.remove(uuid)) {
            anchors.remove(uuid);
            expectedTeleports.remove(uuid);
            return;
        }
        anchors.remove(uuid);
        expectedTeleports.remove(uuid);
        Float walk = savedWalkSpeed.remove(uuid);
        Float fly = savedFlySpeed.remove(uuid);
        if (player.isOnline()) {
            player.setWalkSpeed(walk == null ? 0.2f : walk);
            player.setFlySpeed(fly == null ? 0.1f : fly);
        }
    }

    /** Releases every player this arena froze. Safe to call at any time, from any phase. */
    public void releaseAll() {
        for (UUID uuid : new HashSet<>(frozen)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                release(player);
            } else {
                forget(uuid);
            }
        }
        frozen.clear();
        anchors.clear();
        expectedTeleports.clear();
        savedWalkSpeed.clear();
        savedFlySpeed.clear();
    }

    /** Drops every trace of a player that is no longer online. */
    public void forget(UUID uuid) {
        if (uuid == null) {
            return;
        }
        frozen.remove(uuid);
        savedWalkSpeed.remove(uuid);
        savedFlySpeed.remove(uuid);
        anchors.remove(uuid);
        expectedTeleports.remove(uuid);
    }

    /**
     * Teleports a player even while they are frozen. The destination is registered first so the move
     * event lets this exact step through.
     */
    public void teleport(Player player, Location destination) {
        if (player == null || destination == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean locked = frozen.contains(uuid);
        if (locked) {
            expectedTeleports.put(uuid, destination.clone());
            anchors.put(uuid, destination.clone());
        }
        player.teleport(destination);
        if (locked) {
            player.setVelocity(new Vector(0.0, 0.0, 0.0));
            player.setFallDistance(0.0f);
        }
    }

    public boolean isFrozen(Player player) {
        return player != null && frozen.contains(player.getUniqueId());
    }

    public boolean isFrozen(UUID uuid) {
        return uuid != null && frozen.contains(uuid);
    }

    /** Number of players currently frozen (diagnostics and tests). */
    public int frozenCount() {
        return frozen.size();
    }

    /**
     * Safety sweep: releases players whose lock no longer applies and keeps the anchors of the others
     * in sync. Called from the plugin's safety task, so a missed release can never leave somebody
     * unable to move.
     */
    public void verify() {
        if (frozen.isEmpty()) {
            return;
        }
        for (UUID uuid : new HashSet<>(frozen)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                forget(uuid);
            } else if (!shouldLock(player)) {
                release(player);
            }
        }
    }

    /**
     * The per-player movement rule, called by the global {@code MovementListener} for the arena the
     * moving player belongs to.
     *
     * @param from the position the player is coming from
     * @param to   the (possibly adjusted) destination, returned to the caller
     * @return the location the player must be put at, or {@code null} when the move is allowed
     */
    public Location enforceMove(Player player, Location from, Location to) {
        UUID uuid = player.getUniqueId();
        if (!frozen.contains(uuid) || to == null) {
            return null;
        }
        if (!shouldLock(player)) {
            release(player);
            return null;
        }
        Location expected = expectedTeleports.remove(uuid);
        if (expected != null && expected.getWorld() == to.getWorld()
                && expected.distanceSquared(to) < 0.01) {
            anchors.put(uuid, to.clone());
            return null;
        }
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 1.0E-4 && Math.abs(dy) < 1.0E-4) {
            return null; // looking around only
        }
        Location anchor = anchors.get(uuid);
        if (anchor != null && anchor.getWorld() == to.getWorld()
                && Math.max(horizontal, Math.abs(dy)) > TELEPORT_DISTANCE) {
            anchors.put(uuid, to.clone());
            return null; // a server-side teleport performed by something else
        }
        if (horizontal < 1.0E-4 && dy < 0.0) {
            Location fall = from.clone();
            fall.setY(to.getY());
            fall.setDirection(to.getDirection());
            player.setVelocity(new Vector(0.0, player.getVelocity().getY(), 0.0));
            return fall;
        }
        Location stay = from.clone();
        stay.setDirection(to.getDirection());
        player.setFallDistance(0.0f);
        Vector velocity = player.getVelocity();
        if (velocity.getX() != 0.0 || velocity.getZ() != 0.0) {
            player.setVelocity(new Vector(0.0, Math.min(0.0, velocity.getY()), 0.0));
        }
        return stay;
    }

    /** True when this arena may freeze anybody at all right now. */
    public boolean active() {
        return arena.state() == ArenaState.INGAME && !frozen.isEmpty();
    }
}
