package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaDefinition;
import dev.maceroulette.core.ArenaIds;
import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.ArenaRegistry;
import dev.maceroulette.core.ArenaSettings;
import dev.maceroulette.core.ArenaSnapshot;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.ArenaStore;
import dev.maceroulette.core.ConfigModel;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The authoritative owner of every configured {@link Arena} and of the player-to-arena mapping.
 *
 * <p>Two structures are authoritative and are always updated together: the arena map (keyed by the
 * lower-case arena id) and the player index (keyed by player UUID, O(1) lookup). The core invariant -
 * "a player belongs to at most one arena, an arena id exists once" - is enforced by
 * {@link ArenaRegistry}, which the tests drive directly; this class only adds the Bukkit side effects
 * (worlds, players, visibility, persistence) around those decisions.</p>
 *
 * <p>It is also the only place that reads and writes {@code arenas.yml}, so creating, saving,
 * deleting, reloading and shutting down all keep the file and the runtime in step.</p>
 */
public final class ArenaManager {

    private final MaceRoulettePlugin plugin;
    private final ArenaRegistry<Arena> registry = new ArenaRegistry<>();
    private final ArenaVisibility visibility;
    private final ArenaStoreFile store;

    private ArenaPoint mainLobby;
    private final Map<UUID, Arena> players = new LinkedHashMap<>();
    /**
     * World-level entity index: entity uuid -> arena id. Registered by every arena when it claims an
     * entity (clone, hitbox, display, tracked projectile), so an event can be routed in O(1) instead of
     * asking every arena. Without it, a damage event on an arena entity would cost one scan per arena.
     */
    private final Map<UUID, String> entityOwners = new LinkedHashMap<>();
    /**
     * The messaging facade for players who are in no arena (main lobby, post-match screen, GUIs).
     *
     * <p>Every message has to belong to <em>some</em> arena scope; for a player without an arena the only
     * correct scope is "just that player", which is what this instance does. It is not a global broadcast:
     * its recipient list is the single player it is asked to send to.</p>
     */
    private final ArenaUI globalUi;

    public ArenaManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.visibility = new ArenaVisibility(plugin);
        this.globalUi = new ArenaUI(plugin, null);
        this.store = new ArenaStoreFile(new File(plugin.getDataFolder(), "arenas.yml"),
                plugin.getLogger());
    }

    // ------------------------------------------------------------------ accessors

    public ArenaVisibility visibility() {
        return visibility;
    }

    public ArenaStoreFile store() {
        return store;
    }

    /** Every arena, in registration (file) order. */
    public Collection<Arena> arenas() {
        return registry.all();
    }

    /** Arena ids in registration order. */
    public List<String> arenaIds() {
        return registry.ids();
    }

    public List<Arena> sortedArenas() {
        List<Arena> out = new ArrayList<>();
        for (String id : registry.sortedIds()) {
            registry.arena(id).ifPresent(out::add);
        }
        return out;
    }

    public int size() {
        return registry.size();
    }

    public Optional<Arena> arena(String id) {
        return id == null ? Optional.empty() : registry.arena(id);
    }

    public boolean exists(String id) {
        return id != null && registry.contains(id);
    }

    // ------------------------------------------------------------------ player index

    /** O(1) lookup of the arena a player currently belongs to. */
    public Optional<Arena> arenaOf(UUID player) {
        if (player == null) {
            return Optional.empty();
        }
        Arena direct = players.get(player);
        if (direct != null) {
            return Optional.of(direct);
        }
        return registry.arenaIdOf(player).flatMap(registry::arena);
    }

    /** Arena of an online player, or empty when they are in the main lobby. */
    public Optional<Arena> arenaOf(Player player) {
        return player == null ? Optional.empty() : arenaOf(player.getUniqueId());
    }

    /** Arena id of a player, or {@code null} when they are in the main lobby. */
    public String arenaIdOf(UUID player) {
        return arenaOf(player).map(Arena::id).orElse(null);
    }

    public boolean isInArena(UUID player) {
        return arenaOf(player).isPresent();
    }

    public int trackedPlayers() {
        return players.size();
    }

    public Map<UUID, String> playerIndex() {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (Map.Entry<UUID, Arena> entry : players.entrySet()) {
            out.put(entry.getKey(), entry.getValue().id());
        }
        return out;
    }

    /**
     * Binds a player to an arena.
     *
     * <p>Atomic from the point of view of gameplay: the caller has already checked capacity and state,
     * and this method refuses to move a player who is already bound elsewhere. A player can therefore
     * never be a member of two arenas, not even for one tick.</p>
     */
    public ArenaRegistry.AssignOutcome assign(Player player, Arena arena) {
        if (player == null || arena == null) {
            return ArenaRegistry.AssignOutcome.PLAYER_BUSY;
        }
        UUID uuid = player.getUniqueId();
        Arena existing = players.get(uuid);
        if (existing != null) {
            return existing == arena ? ArenaRegistry.AssignOutcome.ALREADY_THERE
                    : ArenaRegistry.AssignOutcome.PLAYER_BUSY;
        }
        ArenaRegistry.AssignOutcome outcome = registry.assign(uuid, arena.id());
        if (outcome == ArenaRegistry.AssignOutcome.ASSIGNED) {
            players.put(uuid, arena);
            arena.addPlayer(uuid);
        }
        return outcome;
    }

    /** Unbinds a player from whatever arena they are in. Returns the arena they left, if any. */
    public Optional<Arena> release(UUID player) {
        if (player == null) {
            return Optional.empty();
        }
        Arena arena = players.remove(player);
        registry.release(player);
        if (arena != null) {
            arena.removePlayer(player);
            return Optional.of(arena);
        }
        return registry.arenaIdOf(player).flatMap(registry::arena);
    }

    /** Unbinds a player only if they belong to the given arena. */
    public boolean release(UUID player, String arenaId) {
        Arena arena = players.get(player);
        if (arena == null || !arena.id().equalsIgnoreCase(arenaId)) {
            return false;
        }
        players.remove(player);
        registry.release(player, arenaId);
        arena.removePlayer(player);
        return true;
    }

    // ------------------------------------------------------------------ entity index

    /** Records that an entity belongs to an arena (delegates to the arena's own index). */
    public void claimEntity(UUID entity, Arena arena, String kind) {
        if (entity == null || arena == null) {
            return;
        }
        // arena.claimEntity() publishes to this index itself, so claiming here must not duplicate it.
        arena.claimEntity(entity, kind);
    }

    /** Records that an arena owns an entity (called by {@link Arena#claimEntity(UUID, String)}). */
    public void indexEntity(UUID entity, Arena arena) {
        if (entity == null || arena == null) {
            return;
        }
        entityOwners.put(entity, arena.id());
    }

    /** Drops an entity from the index, but only when it really belongs to that arena. */
    public void unindexEntity(UUID entity, Arena arena) {
        if (entity == null || arena == null) {
            return;
        }
        if (arena.id().equals(entityOwners.get(entity))) {
            entityOwners.remove(entity);
        }
    }

    /** Arena that owns the entity, or empty when nobody does (O(1) lookup). */
    public Optional<Arena> ownerOfEntity(UUID entity) {
        if (entity == null) {
            return Optional.empty();
        }
        String arenaId = entityOwners.get(entity);
        return arenaId == null ? Optional.empty() : registry.arena(arenaId);
    }

    /** Arena id that owns the entity, or {@code null} (used by the listener's routing rules). */
    public String arenaIdOfEntity(UUID entity) {
        return entity == null ? null : entityOwners.get(entity);
    }

    public void releaseEntity(UUID entity) {
        if (entity == null) {
            return;
        }
        String arenaId = entityOwners.remove(entity);
        if (arenaId == null) {
            return;
        }
        registry.arena(arenaId).ifPresent(arena -> arena.releaseEntity(entity));
        entityOwners.remove(entity);
    }

    /**
     * The lobby/out-of-arena messaging facade (see {@link #globalUi}).
     *
     * <p>Deliberately <em>not</em> called {@code ui()}: 1.3.0 removed the global {@code plugin.ui()}
     * accessor on purpose, and this facade must not be mistaken for one. It only ever addresses the
     * single player it is given; its group methods are no-ops and {@link ArenaUI#recipients()} is
     * always empty.</p>
     */
    public ArenaUI lobbyUi() {
        return globalUi;
    }

    // ------------------------------------------------------------------ main lobby

    /** The global main lobby location, or {@code null} when it is not configured (or its world is gone). */
    public Location mainLobbyLocation() {
        if (mainLobby == null || !mainLobby.isComplete()) {
            return null;
        }
        World world = plugin.getServer().getWorld(mainLobby.world());
        if (world == null) {
            return null;
        }
        return new Location(world, mainLobby.x(), mainLobby.y(), mainLobby.z(), mainLobby.yaw(),
                mainLobby.pitch());
    }

    public boolean hasMainLobby() {
        return mainLobby != null && mainLobby.isComplete();
    }

    public ArenaPoint mainLobbyPoint() {
        return mainLobby;
    }

    public void setMainLobby(Location location) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        mainLobby = new ArenaPoint(location.getWorld().getName(), location.getX(), location.getY(),
                location.getZ(), location.getYaw(), location.getPitch());
    }

    public void setMainLobby(ArenaPoint point) {
        if (point != null && point.isComplete()) {
            mainLobby = point;
        }
    }

    /** True when the location is inside the main lobby area (used for lobby protection). */
    public boolean isInMainLobby(Location location) {
        if (location == null || location.getWorld() == null || !hasMainLobby()) {
            return false;
        }
        ArenaPoint point = mainLobby;
        if (!location.getWorld().getName().equalsIgnoreCase(point.world())) {
            return false;
        }
        double dx = location.getX() - point.x();
        double dz = location.getZ() - point.z();
        return dx * dx + dz * dz <= 20.0 * 20.0 && Math.abs(location.getY() - point.y()) <= 24.0;
    }

    /**
     * Teleports a player to the main lobby.
     *
     * @return {@code false} when no usable main lobby exists (the caller must fall back to the
     *         snapshot position - never to an invalid location)
     */
    public boolean teleportToMainLobby(Player player) {
        if (player == null) {
            return false;
        }
        Location target = mainLobbyLocation();
        if (target == null) {
            return false;
        }
        player.teleport(target);
        player.setFallDistance(0.0f);
        return true;
    }

    // ------------------------------------------------------------------ loading

    /** Loads {@code arenas.yml}, resolves every arena and initialises the usable ones. */
    public void load() {
        ConfigModel cfg = plugin.config();
        // The classic lobby from config.yml is the fallback when arenas.yml has no main lobby yet.
        ArenaPoint legacyLobby = new ArenaPoint(cfg.lobbyWorld, cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ,
                cfg.lobbyYaw, cfg.lobbyPitch);
        ArenaStore.LoadResult result = store.load();
        if (result.hasMainLobby()) {
            mainLobby = result.mainLobby();
        } else if (legacyLobby.isComplete()) {
            mainLobby = legacyLobby;
        }
        List<ArenaSettings> settings = new ArrayList<>(result.arenas());
        if (settings.isEmpty()) {
            // First run: adopt the classic single-arena configuration as the first arena so an
            // existing server keeps working without any manual setup.
            ArenaSettings legacy = legacyArena(cfg);
            if (legacy != null) {
                settings.add(legacy);
                plugin.getLogger().info("[arenas] No arenas.yml entries found - created arena '"
                        + legacy.id() + "' from the classic config.yml arena settings.");
            }
        }
        for (ArenaSettings definition : settings) {
            Arena arena = new Arena(plugin, definition, visibility);
            if (!registry.register(definition.id(), arena)) {
                plugin.getLogger().warning("[arenas] Duplicate arena id '" + definition.id()
                        + "' in arenas.yml - keeping the first one.");
                continue;
            }
            List<String> problems = arena.initialise(true);
            if (!problems.isEmpty()) {
                plugin.getLogger().warning("[arenas] Arena '" + arena.id() + "' is not available: "
                        + String.join("; ", problems));
            }
        }
        // Persist what was loaded (and the legacy arena if it had to be adopted) so the file always
        // describes the runtime truth from the first start onwards.
        saveArenas();
        refreshAllVisibility();
    }

    /** The classic single-arena configuration expressed as an arena definition. */
    private ArenaSettings legacyArena(ConfigModel cfg) {
        ArenaPoint center = new ArenaPoint(cfg.arenaWorld, cfg.centerX, cfg.centerY, cfg.centerZ, 0.0f, 0.0f);
        ArenaPoint lobby = new ArenaPoint(cfg.lobbyWorld, cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ,
                cfg.lobbyYaw, cfg.lobbyPitch);
        return new ArenaSettings("main", "Mace Roulette", true, cfg.arenaWorld, center,
                lobby.isComplete() ? lobby : center, -1, -1, (int) Math.round(cfg.startingRadius));
    }

    /** Writes every arena definition and the main lobby to {@code arenas.yml}. */
    public boolean saveArenas() {
        List<ArenaSettings> settings = new ArrayList<>();
        for (Arena arena : registry.all()) {
            settings.add(arena.settings());
        }
        ConfigModel cfg = plugin.config();
        ArenaPoint fallback = new ArenaPoint(cfg.lobbyWorld, cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ,
                cfg.lobbyYaw, cfg.lobbyPitch);
        return store.save(settings, mainLobby, fallback);
    }

    // ------------------------------------------------------------------ create / delete

    /**
     * Creates a new, disabled arena.
     *
     * @return the new arena, or empty when the id is invalid or already taken
     */
    public Optional<Arena> create(String rawId) {
        String id = ArenaIds.normalise(rawId);
        if (ArenaIds.problem(id) != null || registry.contains(id)) {
            return Optional.empty();
        }
        ArenaSettings settings = ArenaSettings.blank(id);
        Arena arena = new Arena(plugin, settings, visibility);
        registry.register(id, arena);
        saveArenas();
        rebuildEntityIndex();
        plugin.getLogger().info("[arenas] Created arena '" + id + "' (disabled until /mr save).");
        return Optional.of(arena);
    }

    /** True when the id can be used for a new arena. */
    public boolean canCreate(String rawId) {
        String id = ArenaIds.normalise(rawId);
        return ArenaIds.problem(id) == null && !registry.contains(id);
    }

    /**
     * Deletes an arena: stops its match, restores its blocks, returns its players to the lobby and
     * removes its configuration. Other arenas are untouched.
     */
    public boolean delete(String id, String quitMessageKey) {
        Arena arena = registry.arena(id).orElse(null);
        if (arena == null) {
            return false;
        }
        for (UUID uuid : List.copyOf(arena.players())) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player != null) {
                // Return the participant: restore their snapshot and put them in the main lobby.
                plugin.playerStates().restore(player, arena.id());
                if (!teleportToMainLobby(player)) {
                    // No lobby: the snapshot position (restored above) is already authoritative.
                }
                if (quitMessageKey != null) {
                    arena.ui().send(player, quitMessageKey,
                            "arena", arena.displayName(), "arena_id", arena.id());
                }
            }
            players.remove(uuid);
            registry.release(uuid);
            arena.removePlayer(uuid);
            plugin.playerStates().forget(uuid);
        }
        arena.shutdown(null);
        arena.dispose();
        registry.unregister(arena.id());
        plugin.playerStates().forgetArena(arena.id());
        saveArenas();
        refreshAllVisibility();
        plugin.getLogger().info("[arenas] Deleted arena '" + arena.id() + "'.");
        return true;
    }

    /** Removes every arena (plugin shutdown). */
    public void unregisterAll() {
        registry.clear();
        players.clear();
        entityOwners.clear();
    }

    /**
     * Rebuilds the world-level entity index from the arenas themselves.
     *
     * <p>Called after a reload or an arena creation, so the index can never drift from the per-arena
     * ownership sets (which stay the authoritative record of what each arena spawned).</p>
     */
    public void rebuildEntityIndex() {
        entityOwners.clear();
        for (Arena arena : registry.all()) {
            for (UUID entity : arena.ownedEntities()) {
                entityOwners.put(entity, arena.id());
            }
        }
    }

    // ------------------------------------------------------------------ matchmaking

    /** Every arena as an immutable snapshot, in deterministic order. */
    public List<ArenaSnapshot> snapshots() {
        List<ArenaSnapshot> out = new ArrayList<>();
        for (Arena arena : registry.all()) {
            out.add(arena.snapshot());
        }
        return ArenaRegistry.sorted(out);
    }

    /** Snapshot of one arena, or empty when it does not exist. */
    public Optional<ArenaSnapshot> snapshotOf(String id) {
        return registry.arena(id).map(Arena::snapshot);
    }

    public List<ArenaSnapshot> joinable() {
        return ArenaRegistry.joinable(snapshots());
    }

    /**
     * Quick-join matchmaking: the arena that should receive the next player.
     *
     * <p>Fills existing matches first (highest player count wins), breaks ties by arena id, and never
     * returns a full, disabled or busy arena. Returns empty when nothing is available.</p>
     */
    public Optional<Arena> findBestArena() {
        Optional<ArenaSnapshot> best = ArenaRegistry.findBestArena(snapshots());
        return best.flatMap(snapshot -> registry.arena(snapshot.id()));
    }

    /** The definition of an arena resolved against the current global defaults. */
    public Optional<ArenaDefinition> definition(String id) {
        return registry.arena(id).map(Arena::definition);
    }

    /**
     * Geometry conflicts of one arena with every other configured arena.
     *
     * <p>Two arenas in the same world are perfectly fine as long as their circles (plus the configured
     * safety margin) do not overlap. An overlapping configuration is refused instead of producing two
     * matches that build into each other's blocks.</p>
     */
    public List<String> conflictsFor(String id) {
        Arena arena = registry.arena(id).orElse(null);
        if (arena == null || arena.definition() == null) {
            return List.of();
        }
        return conflicts(arena.definition());
    }

    /** Conflicts between the given definition and every registered arena. */
    public List<String> conflicts(ArenaDefinition candidate) {
        List<String> out = new ArrayList<>();
        double margin = plugin.config().arenaMargin;
        for (Arena other : registry.all()) {
            if (other.definition() == null || other.id().equalsIgnoreCase(candidate.id())) {
                continue;
            }
            out.addAll(ArenaDefinition.conflicts(candidate, other.definition(), margin));
        }
        return out;
    }

    // ------------------------------------------------------------------ visibility

    /** Re-applies the visibility of every online player against the current arena membership. */
    public void refreshAllVisibility() {
        visibility.apply(plugin.getServer().getOnlinePlayers(), this::arenaIdOf);
    }

    /** Re-applies visibility for a single player (join, arena enter/leave, reconnect). */
    public void refreshVisibility(Player player) {
        if (player == null) {
            return;
        }
        visibility.refresh(player, plugin.getServer().getOnlinePlayers(), this::arenaIdOf);
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (!other.equals(player) && other.isOnline()) {
                visibility.refresh(other, plugin.getServer().getOnlinePlayers(), this::arenaIdOf);
            }
        }
    }

    // ------------------------------------------------------------------ reload

    /** Summary of a reload: how many arenas were applied and which ones were kept running. */
    public record ReloadSummary(int enabled, int skipped, int removed, List<String> skippedIds) {
    }

    /**
     * Reloads arena definitions from disk without destroying active matches.
     *
     * <p>Arena instances that are running a match are never replaced: their runtime object stays alive
     * and authoritative, and the new configuration is stored so it applies the next time the arena is
     * free. Arenas that disappeared from the file are stopped and removed. New arenas are created and
     * initialised. The arena map identity of every surviving arena is preserved, so a
     * {@code MatchSession} or a clone never points at a stale object.</p>
     */
    public ReloadSummary reload() {
        ConfigModel cfg = plugin.config();
        ArenaPoint legacyLobby = new ArenaPoint(cfg.lobbyWorld, cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ,
                cfg.lobbyYaw, cfg.lobbyPitch);
        ArenaStore.LoadResult result = store.load();
        if (result.hasMainLobby()) {
            mainLobby = result.mainLobby();
        } else if (mainLobby == null) {
            mainLobby = legacyLobby;
        }
        List<String> skipped = new ArrayList<>();
        List<String> fileIds = new ArrayList<>();
        for (ArenaSettings settings : result.arenas()) {
            fileIds.add(settings.id());
            Arena existing = registry.arena(settings.id()).orElse(null);
            if (existing == null) {
                Arena created = new Arena(plugin, settings, visibility);
                if (registry.register(settings.id(), created)) {
                    List<String> problems = created.initialise(true);
                    if (!problems.isEmpty()) {
                        plugin.getLogger().warning("[arenas] Arena '" + created.id()
                                + "' is not available: " + String.join("; ", problems));
                    }
                }
                continue;
            }
            if (existing.state() == ArenaState.INGAME || existing.state() == ArenaState.ENDING
                    || existing.state() == ArenaState.RESTARTING) {
                // Never destroy a live match: keep the runtime instance and store the new definition.
                ArenaSettings previous = existing.settings();
                existing.applyDefinition(settings);
                if (existing.isEnabled() && !settings.enabled()) {
                    // The administrator disabled it: it stops accepting players but the running match
                    // is allowed to finish.
                    existing.setEnabled(false);
                }
                plugin.getLogger().info("[arenas] Arena '" + existing.id()
                        + "' is busy - the new configuration is kept and applies when the arena is free"
                        + " (was: " + previous.enabled() + ").");
                skipped.add(existing.id());
                continue;
            }
            existing.applyDefinition(settings);
            if (settings.enabled()) {
                Arena.ActivationResult activation = existing.activate();
                if (!activation.ok()) {
                    plugin.getLogger().warning("[arenas] Arena '" + existing.id() + "' could not be "
                            + "activated: " + String.join("; ", activation.problems().isEmpty()
                            ? activation.conflicts() : activation.problems()));
                }
            } else {
                if (existing.platform().isBuilt()) {
                    existing.platform().restore();
                }
                existing.setEnabled(false);
                existing.setUsable(false);
            }
        }
        List<String> removed = new ArrayList<>();
        for (Arena arena : List.copyOf(registry.all())) {
            boolean busy = arena.state() == ArenaState.INGAME || arena.state() == ArenaState.ENDING
                    || arena.state() == ArenaState.RESTARTING;
            if (!fileIds.contains(arena.id()) && !busy) {
                removed.add(arena.id());
                delete(arena.id(), "arena.kick-notice");
            }
        }
        saveArenas();
        rebuildEntityIndex();
        refreshAllVisibility();
        int enabledCount = 0;
        for (Arena arena : registry.all()) {
            if (arena.isEnabled()) {
                enabledCount++;
            }
        }
        return new ReloadSummary(enabledCount, skipped.size(), removed.size(), skipped);
    }

    // ------------------------------------------------------------------ shutdown

    /** Stops every arena, restores the world and the players, and drops the registry. */
    public void shutdown(String noticeKey) {
        for (Arena arena : List.copyOf(registry.all())) {
            try {
                for (UUID uuid : List.copyOf(arena.players())) {
                    Player player = plugin.getServer().getPlayer(uuid);
                    if (player != null && noticeKey != null) {
                        arena.ui().send(player, noticeKey);
                    }
                    if (player != null) {
                        plugin.playerStates().restore(player, arena.id());
                    }
                }
                arena.shutdown(null);
                arena.dispose();
            } catch (RuntimeException ex) {
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "[arenas] Could not shut down arena '" + arena.id() + "' cleanly", ex);
            }
        }
        visibility.showAll(plugin.getServer().getOnlinePlayers());
        registry.clear();
        players.clear();
        entityOwners.clear();
    }

    // ------------------------------------------------------------------ diagnostics

    /** One line per arena, used by {@code /mr list} and the startup log. */
    public List<String> describe() {
        List<String> out = new ArrayList<>();
        for (Arena arena : sortedArenas()) {
            out.add(String.format(Locale.ROOT, "%s | %s | %s | %d/%d | %s | %s", arena.id(),
                    arena.displayName(), arena.state(), arena.playerCount(), arena.maxPlayers(),
                    arena.worldName(), arena.isEnabled() ? "available" : "unavailable"));
        }
        return out;
    }

    /** Total entities claimed by arenas (leak diagnostics). */
    public Map<String, Integer> entityCounts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Arena arena : registry.all()) {
            out.put(arena.id(), arena.ownedEntityCount());
        }
        return out;
    }
}
