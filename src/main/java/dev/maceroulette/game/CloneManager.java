package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.Audience;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.Vec2;
import dev.maceroulette.game.clone.CloneRenderer;
import dev.maceroulette.game.clone.MannequinCloneRenderer;
import dev.maceroulette.game.clone.PacketCloneRenderer;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Keeps one clone per living player of <em>one</em> arena and drives the exact reflection relationship
 * {@code Q = 2C - P} on every tick - continuously, never only at spawn.
 *
 * <p>The clone visuals come from a {@link CloneRenderer}. The renderer never decides who may see a
 * clone: it receives an {@link Audience} built from this arena's own player list, so a clone of arena
 * A is structurally invisible to a player of arena B (for the packet renderer that means the spawn,
 * metadata, equipment, head rotation, swing and destroy packets are only ever written to A's
 * connections). An invisible armour-stand hitbox is attached to every clone so "the assassin hit a
 * mirror image" can be detected and handled as a failed attempt instead of an invisible miss.</p>
 */
public final class CloneManager {

    private final MaceRoulettePlugin plugin;
    private final Arena arena;
    private final Set<UUID> tracked = new LinkedHashSet<>();
    private final Map<UUID, ArmorStand> hitboxes = new HashMap<>();
    private final Map<UUID, Location> mirrors = new HashMap<>();
    private final NamespacedKey hitboxKey;
    private CloneRenderer renderer;
    private BukkitTask task;
    private String rendererStatus = "not started";

    public CloneManager(MaceRoulettePlugin plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        this.hitboxKey = new NamespacedKey(plugin, "clone_hitbox");
    }

    // ------------------------------------------------------------------ renderer

    public void prepare() {
        ConfigModel cfg = plugin.config();
        if (!cfg.clonesEnabled) {
            renderer = new MannequinCloneRenderer(plugin, this::audience);
            rendererStatus = "disabled by configuration";
            return;
        }
        String mode = cfg.cloneRenderer;
        if (mode.equals("mannequin")) {
            renderer = new MannequinCloneRenderer(plugin, this::audience);
            rendererStatus = "mannequin (forced by config)";
            return;
        }
        PacketCloneRenderer packetRenderer = new PacketCloneRenderer(plugin, this::audience);
        if (packetRenderer.initialise()) {
            renderer = packetRenderer;
            rendererStatus = "packets (fake players)";
            packetRenderer.logSkinCapability();
            return;
        }
        if (mode.equals("packets")) {
            plugin.getLogger().warning("[clones:" + arena.id() + "] clones.renderer is 'packets' but the "
                    + "server classes are not compatible; using mannequin clones instead.");
        }
        renderer = new MannequinCloneRenderer(plugin, this::audience);
        rendererStatus = "mannequin (packet fallback)";
    }

    /**
     * The only recipient list a renderer may use for this arena: its own players.
     *
     * <p>Recomputed on every call, so a player who left the arena (or was replaced by a different
     * match) stops receiving clone packets immediately.</p>
     */
    public Audience audience() {
        return Audience.of(arena.id(), arena.players());
    }

    public boolean reassertSkin(Player player) {
        if (renderer instanceof PacketCloneRenderer packets) {
            try {
                return packets.reassertSkin(player);
            } catch (Throwable t) {
                plugin.getLogger().log(java.util.logging.Level.FINE,
                        "[clones:" + arena.id() + "] skin re-assert failed", t);
            }
        }
        return false;
    }

    public String skinStatus() {
        return renderer instanceof PacketCloneRenderer packets
                ? packets.skinDiagnostics()
                : "n/a (" + rendererName() + ")";
    }

    public java.util.List<String> skinReport() {
        return renderer instanceof PacketCloneRenderer packets
                ? packets.skinReport()
                : java.util.List.of("n/a (" + rendererName() + ")");
    }

    public boolean skinPluginActive() {
        return renderer instanceof PacketCloneRenderer packets && packets.skinPluginActive();
    }

    public void invalidateSkins() {
        if (renderer instanceof PacketCloneRenderer packets) {
            packets.invalidateSkins();
        }
    }

    public void startTicking() {
        stopTicking();
        ConfigModel cfg = plugin.config();
        int interval = Math.max(1, cfg.cloneUpdateIntervalTicks);
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, interval);
    }

    public void stopTicking() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    // ------------------------------------------------------------------ clones

    /** Mirror of the player's current position across this arena's center. */
    public Location mirrorLocation(Player player) {
        Location out = arena.platform().mirrorOf(player.getLocation());
        if (out != null) {
            return out;
        }
        // Degenerate case (arena without centre): mirror around the world origin is meaningless, so
        // the player's own position is used - never another arena's centre.
        return player.getLocation().clone();
    }

    public void spawnClone(Player player) {
        if (renderer == null) {
            prepare();
        }
        try {
            renderer.spawn(player);
        } catch (Throwable t) {
            plugin.getLogger().warning("[clones:" + arena.id() + "] " + renderer.name()
                    + " failed to spawn a clone for " + player.getName() + ": " + t.getMessage());
        }
        tracked.add(player.getUniqueId());
        arena.claimEntity(player.getUniqueId(), "clone");
        Location mirrored = mirrorLocation(player);
        try {
            renderer.update(player, mirrored);
        } catch (Throwable ignored) {
            // the next tick will retry
        }
        mirrors.put(player.getUniqueId(), mirrored.clone());
        updateHitbox(player, mirrored);
        if (!renderer.isActive() && renderer instanceof MannequinCloneRenderer) {
            rendererStatus = "mannequin (" + renderer.status() + ")";
        }
    }

    /**
     * Mirrors an arm swing on the owner's clone.
     *
     * <p>Strictly visual - it sends an animation packet for the fake entity and touches no game state,
     * so it can never damage, be hit, spend the round's attempt or change the phase. A player without
     * a clone (lobby, spectator, eliminated) is ignored.</p>
     */
    public void animateSwing(Player player) {
        if (renderer == null || !tracked.contains(player.getUniqueId())) {
            return;
        }
        try {
            renderer.animateSwing(player);
        } catch (Throwable t) {
            plugin.getLogger().fine("[clones:" + arena.id() + "] swing animation failed: "
                    + t.getMessage());
        }
    }

    /** Forces an immediate refresh (used right after a swap so no duplicate is visible). */
    public void refresh(Player player) {
        if (!tracked.contains(player.getUniqueId()) || renderer == null) {
            return;
        }
        Location mirrored = mirrorLocation(player);
        try {
            renderer.update(player, mirrored);
        } catch (Throwable t) {
            plugin.getLogger().fine("[clones:" + arena.id() + "] refresh failed: " + t.getMessage());
        }
        mirrors.put(player.getUniqueId(), mirrored.clone());
        updateHitbox(player, mirrored);
    }

    public void removeClone(Player player) {
        if (player == null) {
            return;
        }
        tracked.remove(player.getUniqueId());
        mirrors.remove(player.getUniqueId());
        arena.releaseEntity(player.getUniqueId());
        if (renderer != null) {
            try {
                renderer.remove(player);
            } catch (Throwable t) {
                plugin.getLogger().fine("[clones:" + arena.id() + "] remove failed for "
                        + player.getName() + ": " + t.getMessage());
            }
        }
        ArmorStand hitbox = hitboxes.remove(player.getUniqueId());
        if (hitbox != null && hitbox.isValid()) {
            arena.releaseEntity(hitbox.getUniqueId());
            hitbox.remove();
        }
    }

    public void removeAll() {
        for (UUID uuid : Set.copyOf(tracked)) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player != null) {
                removeClone(player);
            } else {
                tracked.remove(uuid);
                mirrors.remove(uuid);
            }
        }
        for (ArmorStand stand : hitboxes.values()) {
            if (stand != null && stand.isValid()) {
                arena.releaseEntity(stand.getUniqueId());
                stand.remove();
            }
        }
        hitboxes.clear();
        mirrors.clear();
        tracked.clear();
        if (renderer != null) {
            try {
                renderer.removeAll();
            } catch (Throwable t) {
                plugin.getLogger().fine("[clones:" + arena.id() + "] renderer cleanup failed: "
                        + t.getMessage());
            }
        }
    }

    private void updateHitbox(Player player, Location mirrored) {
        ConfigModel cfg = plugin.config();
        if (mirrored == null || mirrored.getWorld() == null) {
            return;
        }
        if (renderer != null && renderer.providesHitbox()) {
            // The visual body itself is the hitbox and is already positioned by renderer.update().
            ArmorStand existing = hitboxes.remove(player.getUniqueId());
            if (existing != null && existing.isValid()) {
                arena.releaseEntity(existing.getUniqueId());
                existing.remove();
            }
            return;
        }
        if (!cfg.cloneHitbox) {
            ArmorStand existing = hitboxes.remove(player.getUniqueId());
            if (existing != null && existing.isValid()) {
                arena.releaseEntity(existing.getUniqueId());
                existing.remove();
            }
            return;
        }
        Location hitboxLocation = mirrored.clone();
        ArmorStand stand = hitboxes.get(player.getUniqueId());
        if (stand == null || !stand.isValid()) {
            stand = mirrored.getWorld().spawn(hitboxLocation, ArmorStand.class, entity -> {
                // Order matters: marker stands have no hitbox at all, and some armour-stand setters
                // imply it, so marker is cleared last and verified below.
                entity.setInvisible(true);
                entity.setBasePlate(false);
                entity.setArms(false);
                entity.setSmall(false);
                entity.setGravity(false);
                entity.setInvulnerable(false);
                entity.setSilent(true);
                entity.setPersistent(false);
                entity.setCollidable(false);
                entity.setCanPickupItems(false);
                entity.setCustomNameVisible(false);
                entity.setRemoveWhenFarAway(false);
                entity.setMarker(false);
                entity.getPersistentDataContainer().set(hitboxKey, PersistentDataType.STRING,
                        player.getUniqueId().toString());
            });
            if (stand.isMarker() || stand.isInvulnerable()) {
                stand.setMarker(false);
                stand.setInvulnerable(false);
                plugin.getLogger().warning("[clones:" + arena.id() + "] Hitbox for " + player.getName()
                        + " was not hittable (marker=" + stand.isMarker() + ", invulnerable="
                        + stand.isInvulnerable() + ") - corrected.");
            }
            hitboxes.put(player.getUniqueId(), stand);
            arena.claimEntity(stand.getUniqueId(), "hitbox");
        } else {
            stand.teleport(hitboxLocation);
        }
    }

    // ------------------------------------------------------------------ queries

    public Map<UUID, Location> cloneLocations() {
        return Map.copyOf(mirrors);
    }

    public Location cloneLocation(UUID owner) {
        return mirrors.get(owner);
    }

    /** Returns the owner UUID when the entity is a clone hitbox of this arena. */
    public UUID ownerOfHitbox(Entity entity) {
        if (!(entity instanceof ArmorStand stand)) {
            return null;
        }
        if (!arena.ownsEntity(stand.getUniqueId())) {
            return null; // another arena's hitbox: not ours to interpret
        }
        String raw = stand.getPersistentDataContainer().get(hitboxKey, PersistentDataType.STRING);
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public boolean isCloneHitbox(Entity entity) {
        return ownerOfHitbox(entity) != null;
    }

    /** How often a clone's skin is re-checked (ticks). */
    private static final int SKIN_RECHECK_TICKS = 40;

    private void tick() {
        if (tracked.isEmpty() || arena.state() != dev.maceroulette.core.ArenaState.INGAME) {
            return;
        }
        for (UUID uuid : Set.copyOf(tracked)) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (!arena.containsPlayer(uuid)) {
                // The player left this arena: their clone must not survive the transition.
                removeClone(player);
                continue;
            }
            Location mirrored = mirrorLocation(player);
            mirrors.put(uuid, mirrored.clone());
            if (plugin.config().clonesEnabled) {
                try {
                    renderer.update(player, mirrored);
                } catch (Throwable t) {
                    plugin.getLogger().fine("[clones:" + arena.id() + "] update failed: "
                            + t.getMessage());
                }
            }
            updateHitbox(player, mirrored);
            retrySkin(player);
        }
    }

    private void retrySkin(Player player) {
        if (!(renderer instanceof PacketCloneRenderer packets)) {
            return;
        }
        if (plugin.getServer().getCurrentTick() % SKIN_RECHECK_TICKS != 0) {
            return;
        }
        packets.assertSkin(player);
    }

    public void setTracked(Set<UUID> players) {
        for (UUID uuid : Set.copyOf(tracked)) {
            if (!players.contains(uuid)) {
                Player player = plugin.getServer().getPlayer(uuid);
                if (player != null) {
                    removeClone(player);
                } else {
                    tracked.remove(uuid);
                    mirrors.remove(uuid);
                }
            }
        }
    }

    public int cloneCount() {
        return tracked.size();
    }

    public Set<UUID> tracked() {
        return Set.copyOf(tracked);
    }

    public String rendererStatus() {
        return rendererStatus + (renderer == null ? "" : " [" + renderer.status() + "]");
    }

    public boolean isPacketsActive() {
        return renderer instanceof PacketCloneRenderer && renderer.isActive();
    }

    public String rendererName() {
        return renderer == null ? "none" : renderer.name();
    }

    /** Called when the match ends: hides every remaining clone instantly. */
    public void clearImmediately() {
        stopTicking();
        removeAll();
    }

    /** True while this arena's clone update task is running (leak diagnostics and tests). */
    public boolean isTicking() {
        return task != null && !task.isCancelled();
    }

    public Material hitboxIcon() {
        return Material.ARMOR_STAND;
    }

    /** The renderer (exposed for diagnostics and the packet isolation tests). */
    public CloneRenderer renderer() {
        return renderer;
    }
}
