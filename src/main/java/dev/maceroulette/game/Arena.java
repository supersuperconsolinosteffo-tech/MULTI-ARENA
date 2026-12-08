package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaDefinition;
import dev.maceroulette.core.ArenaIds;
import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.ArenaSettings;
import dev.maceroulette.core.ArenaSnapshot;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.Audience;
import dev.maceroulette.core.EntityOwnership;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * One completely independent Mace Roulette match instance.
 *
 * <p>An {@code Arena} owns everything that used to be global: its own {@link GameManager} (queue,
 * countdown, rounds, match session), its own {@link ArenaPlatform} and {@link BlockJournal}, its own
 * {@link CloneManager}, {@link MaceManager}, {@link SwapManager}, {@link EliminationManager},
 * {@link FreezeManager}, {@link ArenaUI}, its own task list and its own entity ownership index. Nothing
 * in this class is shared with another arena except the explicitly stateless services passed in by the
 * plugin (configuration, messages, item factory, player state snapshots).</p>
 *
 * <p>That is the architectural equivalent of "one server per match", without a second Paper process:
 * a countdown, an elimination, a round transition or a reset here can only ever observe and modify the
 * fields of this object.</p>
 */
public final class Arena {

    private final MaceRoulettePlugin plugin;
    private final String id;
    private String displayName;
    private ArenaState state = ArenaState.DISABLED;

    /** Persistent definition (what the administrator configured). */
    private ArenaSettings settings;
    /** Persistent definition resolved against the global defaults. */
    private ArenaDefinition definition;

    private final ArenaPlatform platform;
    private final ArenaUI ui;
    private final FreezeManager freeze;
    private final CloneManager clones;
    private final MaceManager maces;
    private final SwapManager swaps;
    private final EliminationManager eliminations;
    private final GameManager game;
    private final ArenaVisibility visibility;

    /** Members of this arena (players in the waiting lobby or in a running match). */
    private final Set<UUID> players = new LinkedHashSet<>();
    /** Entities this arena spawned (clone hitboxes, displays, tracked projectiles). */
    private final EntityOwnership<String> entities = new EntityOwnership<>();
    /** Short description per claimed entity ("hitbox", "mace_display", "projectile", ...). */
    private final Map<String, String> entityKinds = new LinkedHashMap<>();

    private boolean enabled;
    private boolean usable;
    private long startedAtMillis;

    public Arena(MaceRoulettePlugin plugin, ArenaSettings settings, ArenaVisibility visibility) {
        this.plugin = plugin;
        this.id = ArenaIds.normalise(settings.id());
        this.displayName = settings.displayName();
        this.settings = settings;
        this.definition = plugin.config().definition(settings);
        this.visibility = visibility;
        this.platform = new ArenaPlatform(plugin, id);
        this.ui = new ArenaUI(plugin, this);
        this.freeze = new FreezeManager(this);
        this.clones = new CloneManager(plugin, this);
        this.maces = new MaceManager(plugin, this);
        this.swaps = new SwapManager(plugin, this);
        this.eliminations = new EliminationManager(plugin, this);
        this.game = new GameManager(plugin, this);
        this.enabled = settings.enabled();
    }

    // ------------------------------------------------------------------ identity

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public void setDisplayName(String value) {
        this.displayName = value == null || value.isBlank() ? ArenaIds.defaultDisplayName(id) : value;
    }

    public ArenaState state() {
        return state;
    }

    public void setState(ArenaState value) {
        this.state = value == null ? ArenaState.DISABLED : value;
    }

    /** True when the arena is configured, validated and available for matchmaking. */
    public boolean isEnabled() {
        return enabled && usable;
    }

    public boolean isConfigured() {
        return definition != null;
    }

    /** Enables/disables the arena (an arena only becomes enabled after a successful save). */
    public void setEnabled(boolean value) {
        this.enabled = value;
        if (!value) {
            this.usable = false;
            this.state = ArenaState.DISABLED;
        }
    }

    /** Validation result of the last save: {@code true} when the arena may run matches. */
    public void setUsable(boolean value) {
        this.usable = value;
        if (!value) {
            this.enabled = false;
            this.state = ArenaState.DISABLED;
        }
    }

    /** Longest string used in listings and messages. */
    public long uptimeMillis() {
        return startedAtMillis == 0L ? 0L : System.currentTimeMillis() - startedAtMillis;
    }

    // ------------------------------------------------------------------ configuration

    public ArenaSettings settings() {
        return settings;
    }

    public ArenaDefinition definition() {
        return definition;
    }

    /** Replaces the definition (after {@code /mr save}, a reload or a configuration edit). */
    public void applyDefinition(ArenaSettings next) {
        this.settings = next == null ? ArenaSettings.blank(id) : next;
        this.definition = plugin.config().definition(this.settings);
        this.displayName = this.settings.displayName();
    }

    public int minPlayers() {
        return definition == null ? plugin.config().arenaMinPlayers : definition.minPlayers();
    }

    public int maxPlayers() {
        return definition == null ? plugin.config().arenaMaxPlayers : definition.maxPlayers();
    }

    public int radius() {
        return definition == null ? plugin.config().arenaRadius : definition.radius();
    }

    public String worldName() {
        if (definition != null && definition.world() != null && !definition.world().isBlank()) {
            return definition.world();
        }
        return settings == null ? "" : settings.effectiveWorld();
    }

    /** The world this arena's platform lives in, or {@code null} when it is not loaded. */
    public org.bukkit.World world() {
        String name = worldName();
        return name == null || name.isBlank() ? null : plugin.getServer().getWorld(name);
    }

    public boolean isWorldLoaded() {
        return world() != null;
    }

    public ArenaPoint centerPoint() {
        return definition == null ? null : definition.center();
    }

    public ArenaPoint waitingLobbyPoint() {
        return definition == null ? null : definition.waitingLobby();
    }

    // ------------------------------------------------------------------ owned runtime pieces

    public ArenaPlatform platform() {
        return platform;
    }

    public ArenaUI ui() {
        return ui;
    }

    public FreezeManager freeze() {
        return freeze;
    }

    public CloneManager clones() {
        return clones;
    }

    public MaceManager maces() {
        return maces;
    }

    public SwapManager swaps() {
        return swaps;
    }

    public EliminationManager eliminations() {
        return eliminations;
    }

    public GameManager game() {
        return game;
    }

    public ArenaVisibility visibility() {
        return visibility;
    }

    public ItemFactory items() {
        return plugin.items();
    }

    public PlayerStateManager playerStates() {
        return plugin.playerStates();
    }

    public MaceRoulettePlugin plugin() {
        return plugin;
    }

    // ------------------------------------------------------------------ players

    /** Members of this arena, in join order. */
    public Set<UUID> players() {
        return Set.copyOf(players);
    }

    public List<UUID> playerList() {
        return new ArrayList<>(players);
    }

    /** Online members of this arena (never anyone else). */
    public List<org.bukkit.entity.Player> onlinePlayers() {
        List<org.bukkit.entity.Player> out = new ArrayList<>();
        for (UUID uuid : players) {
            org.bukkit.entity.Player player = plugin.getServer().getPlayer(uuid);
            if (player != null && player.isOnline()) {
                out.add(player);
            }
        }
        return out;
    }

    public boolean containsPlayer(UUID player) {
        return player != null && players.contains(player);
    }

    public boolean containsPlayer(org.bukkit.entity.Player player) {
        return player != null && containsPlayer(player.getUniqueId());
    }

    public int playerCount() {
        return players.size();
    }

    public boolean isFull() {
        return players.size() >= maxPlayers();
    }

    public int freeSlots() {
        return Math.max(0, maxPlayers() - players.size());
    }

    /** Whether a player could be added to this arena right now (state and capacity only). */
    public boolean acceptsPlayers() {
        return isEnabled() && state.isJoinable() && !isFull();
    }

    /** The recipient list of everything this arena sends (its own members). */
    public Audience audience() {
        return Audience.of(id, players);
    }

    // -- membership mutation (only called by ArenaManager/GameManager while they own the decision)

    /** Adds a player to this arena's member set. Returns false when they are already a member. */
    public boolean addPlayer(UUID player) {
        if (player == null) {
            return false;
        }
        return players.add(player);
    }

    /** Removes a player from this arena's member set. */
    public boolean removePlayer(UUID player) {
        if (player == null) {
            return false;
        }
        return players.remove(player);
    }

    public void clearPlayers() {
        players.clear();
    }

    // ------------------------------------------------------------------ entity ownership

    /** Registers an entity as belonging to this arena. */
    public void claimEntity(UUID entity, String kind) {
        if (entity == null) {
            return;
        }
        entities.claim(entity.toString(), id);
        if (kind != null) {
            entityKinds.put(entity.toString(), kind);
        }
        // Publish the ownership to the world-level index so any listener can route the entity in O(1).
        plugin.arenas().indexEntity(entity, this);
    }

    public void releaseEntity(UUID entity) {
        if (entity == null) {
            return;
        }
        entities.release(entity.toString());
        entityKinds.remove(entity.toString());
        plugin.arenas().unindexEntity(entity, this);
    }

    public boolean ownsEntity(UUID entity) {
        return entity != null && entities.belongsTo(entity.toString(), id);
    }

    /** Arena id that owns the entity, or empty when it belongs to nobody. */
    public Optional<String> ownerOfEntity(UUID entity) {
        return entity == null ? Optional.empty() : entities.ownerOf(entity.toString());
    }

    /** Every entity id this arena owns (diagnostics and the cleanup checks). */
    public Set<UUID> ownedEntities() {
        Set<UUID> out = new LinkedHashSet<>();
        for (String raw : entities.snapshot().keySet()) {
            try {
                out.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // not a UUID key: ignore
            }
        }
        return out;
    }

    /**
     * Releases every entity this arena owns, in the world-level index too.
     *
     * <p>Used by cleanup and shutdown: without it the shared index would keep pointing at entities of a
     * destroyed arena, and a later event on a recycled uuid could be routed to a dead match.</p>
     */
    public void releaseAllEntities() {
        for (UUID entity : new ArrayList<>(ownedEntities())) {
            releaseEntity(entity);
        }
        entities.clear();
        entityKinds.clear();
    }

    public int ownedEntityCount() {
        return entities.countOf(id);
    }

    public Map<UUID, String> ownedEntityKinds() {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : entityKinds.entrySet()) {
            try {
                out.put(UUID.fromString(entry.getKey()), entry.getValue());
            } catch (IllegalArgumentException ignored) {
                // ignore malformed key
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Initialises the arena: loads its journal, resolves its definition and validates that it can run.
     *
     * <p>An arena never becomes enabled on the strength of a stored {@code enabled: true}: the
     * definition must be complete, the world must be loaded and the platform must be initialisable.
     * Anything else leaves the arena disabled with a readable reason.</p>
     *
     * @param restoreLeftovers restore blocks a previous run left behind (startup behaviour)
     * @return the list of reasons the arena could not be enabled (empty on success)
     */
    public List<String> initialise(boolean restoreLeftovers) {
        List<String> problems = new ArrayList<>();
        if (!ArenaIds.isValid(id)) {
            problems.add("invalid arena id");
            setUsable(false);
            return problems;
        }
        platform.prepare();
        if (definition == null) {
            problems.add("no definition");
            setUsable(false);
            return problems;
        }
        problems.addAll(definition.problems());
        if (world() == null) {
            problems.add("world '" + worldName() + "' is not loaded");
        }
        if (!problems.isEmpty()) {
            setUsable(false);
            return problems;
        }
        clones.prepare();
        if (!game.initialise()) {
            problems.add("the match manager could not be initialised");
            setUsable(false);
            return problems;
        }
        game.markInitialised();
        if (enabled) {
            // A stored 'enabled: true' only takes effect when the definition is complete and the
            // world is loaded - never on the strength of the flag alone.
            setUsable(true);
            state = ArenaState.WAITING;
        } else {
            setUsable(false);
        }
        return problems;
    }

    /**
     * Validates and activates this arena after {@code /mr save}.
     *
     * <p>Steps, in order: validate the definition, check the world, init the managers, generate the
     * initial platform, initialise the geometry/journal, move to {@code WAITING} and enable. If any
     * step fails the arena is rolled back to "not usable" instead of being left half enabled, and
     * repeating the call on an already active arena never regenerates the platform.</p>
     */
    public ActivationResult activate() {
        List<String> problems = new ArrayList<>();
        if (definition == null) {
            return ActivationResult.failure(List.of("no definition"));
        }
        problems.addAll(definition.problems());
        if (world() == null) {
            problems.add("world '" + worldName() + "' is not loaded");
        }
        if (!problems.isEmpty()) {
            setUsable(false);
            return ActivationResult.failure(problems);
        }
        List<String> conflicts = plugin.arenas().conflictsFor(id);
        if (!conflicts.isEmpty()) {
            setUsable(false);
            return ActivationResult.conflict(conflicts);
        }
        boolean rebuilt = false;
        if (!platform.isBuilt()) {
            if (!platform.build(radius())) {
                setUsable(false);
                return ActivationResult.failure(List.of("the platform could not be generated"));
            }
            rebuilt = true;
        }
        if (!game.initialise()) {
            setUsable(false);
            if (rebuilt) {
                platform.restore();
            }
            return ActivationResult.failure(List.of("the match manager could not be initialised"));
        }
        game.markInitialised();
        boolean wasEnabled = isEnabled();
        setEnabled(true);
        setUsable(true);
        state = game.inMatchPhase() ? ArenaState.INGAME : ArenaState.WAITING;
        if (!wasEnabled) {
            startedAtMillis = System.currentTimeMillis();
        }
        return ActivationResult.success(rebuilt);
    }

    /** Deactivates the arena without deleting it: cancels tasks, restores blocks, disables. */
    public void deactivate() {
        game.stopAndRelease("match.cancelled");
        clones.clearImmediately();
        maces.cleanup();
        freeze.releaseAll();
        ui.destroyBossBar();
        platform.restore();
        setEnabled(false);
        setUsable(false);
        state = ArenaState.DISABLED;
    }

    /** Stops everything and cleans up, keeping the configured definition (used by reload/delete). */
    public void shutdown(String quitMessageKey) {
        try {
            game.shutdown(quitMessageKey);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "[arena:" + id + "] shutdown failed", ex);
        }
        try {
            clones.clearImmediately();
        } catch (RuntimeException ignored) {
            // cleanup must never stop the remaining arenas from being cleaned up
        }
        try {
            maces.cleanup();
        } catch (RuntimeException ignored) {
            // ditto
        }
        freeze.releaseAll();
        ui.hideBossBarAll();
        ui.destroyBossBar();
        platform.restore();
        for (UUID uuid : Set.copyOf(players)) {
            plugin.playerStates().forget(uuid);
        }
        players.clear();
        releaseAllEntities();
        setEnabled(false);
        setUsable(false);
        state = ArenaState.DISABLED;
    }

    /** Disposes every runtime task without touching the world (a deleted arena). */
    public void dispose() {
        game.cancelAllTasks();
        clones.stopTicking();
        maces.cancelAnimation();
        freeze.releaseAll();
        ui.destroyBossBar();
        releaseAllEntities();
        players.clear();
        state = ArenaState.DISABLED;
    }

    // ------------------------------------------------------------------ snapshot

    /** Immutable view used by matchmaking, the menu and /mr list. */
    public ArenaSnapshot snapshot() {
        ArenaSnapshot built = new ArenaSnapshot(id, displayName, isEnabled(),
                isEnabled() && acceptsPlayers(), state, players.size(), maxPlayers(), minPlayers(),
                worldName(), definition != null, radius());
        return built;
    }

    @Override
    public String toString() {
        return "Arena{" + id + " " + state + " " + players.size() + "/" + maxPlayers()
                + " " + (isEnabled() ? "enabled" : "disabled") + "}";
    }

    // ------------------------------------------------------------------ activation result

    /** Outcome of {@link #activate()}: success, a list of validation problems, or geometry conflicts. */
    public record ActivationResult(boolean ok, boolean rebuilt, List<String> problems,
                                   List<String> conflicts) {

        public static ActivationResult success(boolean rebuilt) {
            return new ActivationResult(true, rebuilt, List.of(), List.of());
        }

        public static ActivationResult failure(List<String> problems) {
            return new ActivationResult(false, false, List.copyOf(problems), List.of());
        }

        public static ActivationResult conflict(List<String> conflicts) {
            return new ActivationResult(false, false, List.of(), List.copyOf(conflicts));
        }
    }
}
