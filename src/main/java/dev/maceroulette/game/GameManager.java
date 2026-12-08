package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.MatchSession;
import dev.maceroulette.core.SpawnPoint;
import dev.maceroulette.core.StartPolicy;
import dev.maceroulette.core.StateMachine;
import dev.maceroulette.core.Vec2;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Orchestrates the whole match of <em>one</em> arena: queue, countdown, arena preparation, rounds, mace
 * delivery, attack window, elimination handling, shrinking, victory and cleanup.
 *
 * <p>Every transition goes through this arena's own {@link StateMachine} and every round resolution
 * through a single guard, so duplicate callbacks (two damage events, a timeout racing a hit, a
 * disconnect during the animation) can never end a round twice or eliminate two players for one
 * attempt. Nothing in this class is shared with another arena: the queue, the session, the countdown,
 * the tasks, the formation and the boss bar all belong to the arena that owns this instance.</p>
 */
public final class GameManager {

    private final MaceRoulettePlugin plugin;
    private final Arena arena;
    private final StateMachine state;
    private final Set<BukkitTask> tasks = new LinkedHashSet<>();
    private final Random random = new Random();
    private MatchSession session;
    private int countdownRemaining;
    private BukkitTask countdownTask;
    private BukkitTask attackTask;
    /**
     * Wall-clock deadline of the current attack phase, in {@link System#currentTimeMillis()}.
     *
     * <p>The scheduled {@link #attackTask} is the primary timer, but a round must never be able to hang
     * on a task that was lost. {@link #tick()} therefore derives the deadline from the match state as
     * well, so the timeout is guaranteed by two independent mechanisms.</p>
     */
    private long attackDeadlineMillis;
    private boolean roundFinalised = true;
    private boolean cleaningUp;
    private boolean initialised;

    /**
     * The formation of the current round: which player stands on which slot, and how far the ring was
     * rotated. {@code null} between rounds.
     */
    private CircleGeometry.Formation formation;

    /** Randomness behind the formations (one source per arena, seeded at construction). */
    private final Random formationRandom = new Random(formationSeed());
    private long lastFormationSeed;

    public GameManager(MaceRoulettePlugin plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        this.state = new StateMachine(message -> plugin.getLogger().warning(
                "[state:" + arena.id() + "] " + message));
    }

    private static long formationSeed() {
        String override = System.getProperty("maceroulette.formationSeed");
        if (override != null) {
            try {
                return Long.parseLong(override.trim());
            } catch (NumberFormatException ignored) {
                // fall through to a fresh seed
            }
        }
        return System.nanoTime();
    }

    // ------------------------------------------------------------------ accessors

    public Arena arena() {
        return arena;
    }

    public GameState state() {
        return state.current();
    }

    public StateMachine stateMachine() {
        return state;
    }

    public MatchSession session() {
        return session;
    }

    /** Members waiting for the match to start (the queue of this arena). */
    public Set<UUID> queue() {
        if (session != null) {
            return Set.copyOf(session.participants());
        }
        return Set.copyOf(arena.players());
    }

    public boolean isRunning() {
        return session != null && state.current().isInMatch();
    }

    /**
     * True whenever a match exists, including the inter-round phases ({@code ROUND_RESOLVING},
     * {@code SHRINKING}, {@code ENDING}) where the arena is still live and players are still standing
     * on it. Damage protection and "is this player part of the match" checks must use this, not
     * {@link #isRunning()}.
     */
    public boolean isInMatch() {
        return session != null;
    }

    /** True from the moment the arena starts preparing a match until it is back to waiting. */
    public boolean inMatchPhase() {
        return state.current().isInMatch() || state.isAny(GameState.STARTING, GameState.ENDING,
                GameState.RESETTING);
    }

    public boolean attemptActive() {
        return session != null && session.attemptActive();
    }

    public boolean isQueued(Player player) {
        return player != null && queue().contains(player.getUniqueId());
    }

    public boolean isParticipant(Player player) {
        return player != null && session != null && session.isParticipant(player.getUniqueId());
    }

    public boolean isLivingPlayer(Player player) {
        return player != null && session != null && session.isLiving(player.getUniqueId());
    }

    public Optional<UUID> assassinId() {
        return session == null ? Optional.empty() : session.assassin();
    }

    public boolean isActiveAssassin(Player player) {
        return player != null && session != null && session.isActiveAssassin(player.getUniqueId());
    }

    public CircleGeometry.Formation formation() {
        return formation;
    }

    public int countdownRemaining() {
        return countdownRemaining;
    }

    public String phaseName() {
        return state.current().name();
    }

    public boolean hasActiveSession() {
        return session != null;
    }

    public List<UUID> livingPlayers() {
        return session == null ? List.of() : session.livingPlayers();
    }

    // ------------------------------------------------------------------ lifecycle glue

    /** Prepares the state machine. Returns false when the arena is not usable. */
    public boolean initialise() {
        state.resetToWaiting();
        initialised = true;
        syncArenaState();
        return true;
    }

    public void markInitialised() {
        this.initialised = true;
    }

    public boolean isInitialised() {
        return initialised;
    }

    /** Mirrors the match phase onto the arena's coarse lifecycle state. */
    private void syncArenaState() {
        if (!arena.isEnabled()) {
            return;
        }
        ArenaState next = switch (state.current()) {
            case WAITING, COUNTDOWN -> ArenaState.WAITING;
            case STARTING -> ArenaState.STARTING;
            case ROUND_INTRO, ASSASSIN_ANNOUNCE, MACE_TRAVEL, ATTACK, ROUND_RESOLVING, SHRINKING ->
                    ArenaState.INGAME;
            case ENDING -> ArenaState.ENDING;
            case RESETTING -> ArenaState.RESTARTING;
        };
        arena.setState(next);
    }

    // ------------------------------------------------------------------ join / leave

    /**
     * Adds a player to this arena and its queue.
     *
     * <p>The order matters: membership is reserved first (a player can never belong to two arenas),
     * then the original state is captured, then the player is moved to this arena's own waiting lobby.
     * A failed join undoes the reservation.</p>
     */
    public boolean join(Player player) {
        if (player == null) {
            return false;
        }
        if (!player.hasPermission("maceroulette.play")) {
            arena.ui().send(player, "admin.no-permission");
            return false;
        }
        if (arena.containsPlayer(player.getUniqueId())) {
            if (session != null && session.isParticipant(player.getUniqueId())) {
                arena.ui().send(player, session.isEliminated(player.getUniqueId())
                        ? "join.eliminated" : "join.already");
            } else {
                arena.ui().send(player, "arena.join.already", "arena", arena.displayName());
            }
            return false;
        }
        if (!arena.acceptsPlayers()) {
            arena.ui().send(player, !arena.isEnabled() ? "arena.join.disabled" : "arena.join.unavailable",
                    "arena", arena.displayName(), "arena_id", arena.id(),
                    "state", arena.state().name());
            return false;
        }
        if (arena.isFull()) {
            arena.ui().send(player, "arena.join.full", "arena", arena.displayName(),
                    "arena_id", arena.id(),
                    "current", String.valueOf(arena.playerCount()),
                    "max", String.valueOf(arena.maxPlayers()));
            return false;
        }
        if (plugin.arenas().isInArena(player.getUniqueId())) {
            // The authoritative mapping says they are elsewhere.
            plugin.arenas().arenaOf(player.getUniqueId()).ifPresent(other ->
                    arena.ui().send(player, "arena.join.other", "arena", other.displayName(),
                            "arena_id", other.id()));
            return false;
        }
        if (plugin.arenas().assign(player, arena) != dev.maceroulette.core.ArenaRegistry.AssignOutcome.ASSIGNED) {
            arena.ui().send(player, "arena.join.unavailable", "arena", arena.displayName(),
                    "arena_id", arena.id(), "state", arena.state().name());
            return false;
        }
        if (!plugin.playerStates().capture(player, arena.id())) {
            // A pending snapshot from a previous arena stays authoritative; keep it.
        }
        Location spawn = arena.platform().waitingLobbyLocation();
        if (spawn != null) {
            player.teleport(spawn);
            player.setFallDistance(0.0f);
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            player.setGameMode(GameMode.ADVENTURE);
        }
        arena.ui().send(player, "arena.join.success", "arena", arena.displayName(),
                "arena_id", arena.id(),
                "current", String.valueOf(arena.playerCount()),
                "max", String.valueOf(arena.maxPlayers()));
        arena.ui().send(player, "arena.join.waiting-lobby", "arena", arena.displayName());
        if (plugin.services() != null) {
            plugin.services().lobbyItems().giveWaiting(player, arena);
            plugin.services().refreshScoreboard(player);
            plugin.stats().remember(player.getUniqueId(), player.getName());
        }
        arena.ui().showBossBar(player, bossBarText());
        arena.ui().sound(player, Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.4f);
        plugin.arenas().refreshVisibility(player);
        refreshQueueDisplay();
        tryStartCountdown();
        return true;
    }

    /**
     * Removes a player from this arena.
     *
     * <p>While the queue is filling the player simply leaves. Once the match is running a living
     * participant is eliminated through the single elimination path (so clones, items, the win
     * condition and the round guard stay consistent) and an eliminated or disconnected player is
     * removed immediately.</p>
     */
    public boolean leave(Player player) {
        if (player == null || !arena.containsPlayer(player.getUniqueId())) {
            arena.ui().send(player, "arena.leave.none");
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (session != null && session.isParticipant(uuid)) {
            if (session.isLiving(uuid)) {
                arena.eliminations().eliminate(player, "arena.leave.done", false);
            }
            // Eliminated players leave straight away when they ask to.
            releasePlayer(player, "arena.leave.done", true);
            return true;
        }
        if (state.is(GameState.COUNTDOWN) && arena.playerCount() - 1 < arena.minPlayers()) {
            cancelCountdown("countdown.cancelled");
        }
        releasePlayer(player, "arena.leave.done", true);
        refreshQueueDisplay();
        return true;
    }

    /**
     * The single "player exits this arena" path: restores the snapshot, returns them to the main lobby,
     * drops the mapping and re-applies visibility.
     */
    private void releasePlayer(Player player, String messageKey, boolean teleport) {
        UUID uuid = player.getUniqueId();
        arena.freeze().release(player);
        arena.clones().removeClone(player);
        arena.items().purge(player);
        arena.ui().hideBossBar(player);
        boolean restored = plugin.playerStates().restore(player, arena.id());
        if (!restored) {
            // No snapshot (a restart mid-match, an administrator reset): return a *safe* state rather
            // than leaving arena gear behind.
            plugin.playerStates().resetToLobbyBaseline(player);
        }
        plugin.arenas().release(uuid);
        boolean lobby = teleport && plugin.arenas().teleportToMainLobby(player);
        if (messageKey != null) {
            arena.ui().send(player, messageKey, "arena", arena.displayName(), "arena_id", arena.id());
            if (!lobby && teleport) {
                arena.ui().send(player, "arena.leave.main-lobby-missing", "arena", arena.displayName());
            }
        }
        if (player.isOnline() && plugin.config().giveLobbyCompass) {
            plugin.lobby().giveCompass(player);
        }
        plugin.arenas().refreshVisibility(player);
        plugin.getLogger().info("[arena:" + arena.id() + "] " + player.getName() + " left the arena.");
    }

    // ------------------------------------------------------------------ countdown

    private void tryStartCountdown() {
        if (!plugin.config().autoStart || session != null || !state.is(GameState.WAITING)) {
            return;
        }
        if (arena.playerCount() < arena.minPlayers()) {
            return;
        }
        if (!state.transitionTo(GameState.COUNTDOWN)) {
            return;
        }
        syncArenaState();
        countdownRemaining = plugin.config().startCountdownSeconds;
        arena.ui().broadcast("countdown.start",
                "seconds", String.valueOf(countdownRemaining),
                "current", String.valueOf(arena.playerCount()),
                "arena", arena.displayName());
        updateBossBar();
        countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!state.is(GameState.COUNTDOWN)) {
                return;
            }
            if (arena.playerCount() < arena.minPlayers()) {
                cancelCountdown("countdown.cancelled");
                return;
            }
            countdownRemaining--;
            if (countdownRemaining <= 0) {
                if (countdownTask != null) {
                    countdownTask.cancel();
                    countdownTask = null;
                }
                startMatch(false, false);
                return;
            }
            if (countdownRemaining <= 5 || countdownRemaining % 10 == 0) {
                arena.ui().broadcast("countdown.tick", "seconds", String.valueOf(countdownRemaining));
                for (Player player : arena.ui().recipients()) {
                    arena.ui().sound(player, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f,
                            1.0f + (10 - Math.min(10, countdownRemaining)) * 0.05f);
                }
            }
            updateBossBar();
        }, 20L, 20L);
        tasks.add(countdownTask);
    }

    private void cancelCountdown(String messageKey) {
        if (countdownTask != null) {
            countdownTask.cancel();
            tasks.remove(countdownTask);
            countdownTask = null;
        }
        if (state.transitionTo(GameState.WAITING)) {
            if (messageKey != null) {
                arena.ui().broadcast(messageKey);
            }
        }
        syncArenaState();
        updateBossBar();
    }

    // ------------------------------------------------------------------ start

    /** Starts the match immediately (admin command); requires the arena's minimum. */
    public boolean start(org.bukkit.command.CommandSender sender) {
        return start(sender, false);
    }

    /** Starts the match even below the arena minimum ({@code /mr forcestart}). */
    public boolean forceStart(org.bukkit.command.CommandSender sender) {
        return start(sender, true);
    }

    private boolean start(org.bukkit.command.CommandSender sender, boolean forced) {
        if (session != null) {
            sender.sendMessage(plugin.messages().prefixed("join.running"));
            return false;
        }
        StartPolicy.Decision decision = StartPolicy.evaluate(arena.playerCount(), arena.minPlayers(),
                arena.maxPlayers(), forced);
        if (decision != StartPolicy.Decision.START) {
            sender.sendMessage(startRefusal(decision));
            return false;
        }
        if (countdownTask != null) {
            countdownTask.cancel();
            tasks.remove(countdownTask);
            countdownTask = null;
        }
        boolean belowMinimum = StartPolicy.isBelowConfiguredMinimum(arena.playerCount(), arena.minPlayers());
        return startMatch(forced, belowMinimum);
    }

    private net.kyori.adventure.text.Component startRefusal(StartPolicy.Decision decision) {
        return switch (decision) {
            case NO_PLAYERS -> plugin.messages().prefixed("admin.no-players");
            case NEEDS_TWO -> plugin.messages().prefixed("admin.force-needs-two",
                    "min", String.valueOf(StartPolicy.ABSOLUTE_MINIMUM));
            case TOO_MANY -> plugin.messages().prefixed("admin.too-many-players",
                    "max", String.valueOf(arena.maxPlayers()),
                    "current", String.valueOf(arena.playerCount()));
            default -> plugin.messages().prefixed("admin.players-not-enough",
                    "min", String.valueOf(arena.minPlayers()),
                    "current", String.valueOf(arena.playerCount()));
        };
    }

    private boolean startMatch(boolean forced, boolean announceForced) {
        ConfigModel cfg = plugin.config();
        List<Player> players = new ArrayList<>();
        for (UUID uuid : arena.playerList()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                players.add(player);
            }
        }
        StartPolicy.Decision decision = StartPolicy.evaluate(players.size(), arena.minPlayers(),
                arena.maxPlayers(), forced);
        if (decision != StartPolicy.Decision.START) {
            arena.ui().broadcastRaw(startRefusal(decision));
            state.transitionTo(GameState.WAITING);
            syncArenaState();
            return false;
        }
        if (!state.is(GameState.STARTING) && !state.transitionTo(GameState.STARTING)) {
            return false;
        }
        syncArenaState();
        session = new MatchSession(arena.maxPlayers(), cfg.swapEnabled);
        for (Player player : players) {
            session.join(player.getUniqueId());
        }
        session.markStarted();
        arena.eliminations().clear();
        roundFinalised = true;

        if (!arena.platform().build(arena.radius())) {
            plugin.getLogger().severe("[arena:" + arena.id() + "] Could not build the arena - aborting the match.");
            abortToWaiting("match.cancelled");
            return false;
        }
        List<Location> spawns = arena.platform().spawnLocations(players.size(), arena.radius());
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            plugin.playerStates().capture(player, arena.id());
            plugin.playerStates().enterMatchState(player);
            Location spawn = i < spawns.size() ? spawns.get(i) : arena.platform().centerLocation();
            if (spawn != null) {
                player.teleport(spawn);
                player.setFallDistance(0.0f);
            }
        }
        syncSwapItems();
        if (announceForced) {
            arena.ui().broadcast("match.forced-start",
                    "current", String.valueOf(players.size()),
                    "min", String.valueOf(arena.minPlayers()));
        }
        arena.ui().broadcast("match.start", "players", String.valueOf(players.size()),
                "arena", arena.displayName());
        arena.clones().startTicking();
        for (Player player : players) {
            arena.clones().spawnClone(player);
            arena.ui().showBossBar(player, bossBarText());
        }
        if (!state.transitionTo(GameState.ROUND_INTRO)) {
            abortToWaiting("match.cancelled");
            return false;
        }
        syncArenaState();
        arena.maces().showCenterDisplay();
        beginRound(true);
        return true;
    }

    // ------------------------------------------------------------------ rounds

    private void formRoundRing() {
        if (session == null) {
            return;
        }
        List<UUID> living = session.livingPlayers();
        if (living.isEmpty()) {
            formation = null;
            return;
        }
        lastFormationSeed = formationRandom.nextLong();
        Random roundRandom = new Random(lastFormationSeed);
        CircleGeometry.Formation next = arena.platform().formation(living,
                arena.platform().currentRadius(), roundRandom);
        formation = next;
        plugin.getLogger().info("[arena:" + arena.id() + "] Round " + session.round()
                + " formation: " + living.size() + " players, angle offset "
                + String.format(java.util.Locale.ROOT, "%.1f", Math.toDegrees(next.angleOffset()))
                + " deg, order " + formationOrder(next) + " (seed " + lastFormationSeed + ")");
        for (UUID uuid : living) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            Location target = arena.platform().locationOf(next, uuid);
            if (target == null) {
                continue;
            }
            arena.freeze().teleport(player, target);
            player.setFallDistance(0.0f);
            player.setVelocity(new Vector(0.0, 0.0, 0.0));
            arena.clones().refresh(player);
        }
    }

    private String formationOrder(CircleGeometry.Formation next) {
        StringBuilder out = new StringBuilder();
        for (UUID uuid : next.playerOrder()) {
            Player player = Bukkit.getPlayer(uuid);
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(player == null ? uuid.toString().substring(0, 8) : player.getName())
                    .append('@').append(next.playerOrder().indexOf(uuid));
        }
        return out.toString();
    }

    /** Verifies that a formation is complete and mirror-correct before a round starts. */
    private boolean formationValid(CircleGeometry.Formation candidate, List<UUID> living) {
        if (candidate == null || candidate.slots().size() != living.size()
                || candidate.playerOrder().size() != living.size()) {
            return false;
        }
        ConfigModel cfg = plugin.config();
        Vec2 center = arena.platform().flatCenter();
        Set<String> playerSlots = new java.util.HashSet<>();
        Set<String> cloneSlots = new java.util.HashSet<>();
        double radius = cfg.spawnRadiusFor(arena.platform().currentRadius());
        for (UUID uuid : living) {
            SpawnPoint slot = candidate.slotOf(uuid);
            if (slot == null) {
                return false;
            }
            if (Math.abs(CircleGeometry.distance(new Vec2(slot.x(), slot.z()), center) - radius) > 1.0E-6) {
                return false;
            }
            if (!playerSlots.add(String.format(java.util.Locale.ROOT, "%.3f:%.3f", slot.x(), slot.z()))) {
                return false;
            }
            Vec2 clone = candidate.cloneOf(uuid, center);
            String key = String.format(java.util.Locale.ROOT, "%.3f:%.3f", clone.x(), clone.z());
            if (!cloneSlots.add(key)) {
                return false;
            }
            if (!CircleGeometry.inside(clone.x(), clone.z(), center.x(), center.z(), radius + 1.0E-6)) {
                return false;
            }
        }
        for (String key : cloneSlots) {
            if (playerSlots.contains(key)) {
                return false;
            }
        }
        return true;
    }

    private void beginRound(boolean firstRound) {
        if (plugin.services() != null && session != null && plugin.postGame().statsEnabled()) {
            plugin.services().stats().recordRound(session.participants());
        }
        if (session == null) {
            return;
        }
        session.nextRound();
        roundFinalised = false;
        arena.maces().showCenterDisplay();
        String round = String.valueOf(session.round());
        String radius = String.format("%.0f", arena.platform().currentRadius());
        formRoundRing();
        if (!formationValid(formation, session.livingPlayers())) {
            plugin.getLogger().warning("[arena:" + arena.id() + "] Formation for round "
                    + session.round() + " failed validation - rebuilding it.");
            formRoundRing();
            if (!formationValid(formation, session.livingPlayers())) {
                plugin.getLogger().severe("[arena:" + arena.id()
                        + "] Could not build a valid formation for round " + session.round()
                        + " - aborting the match.");
                abortToWaiting("match.cancelled");
                return;
            }
        }
        arena.freeze().lockLivingPlayers();
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            arena.ui().title(player, "round.title", "round.subtitle", "round", round, "radius", radius);
            arena.ui().sound(player, Sound.BLOCK_BEACON_ACTIVATE, 0.7f, 1.3f);
            arena.ui().swapIndicator(player, session.hasUsedSwap(uuid));
        }
        syncSwapItems();
        updateBossBar();
        long delay = firstRound ? 50L : 40L;
        later(delay, this::announceAssassin);
    }

    private void announceAssassin() {
        if (session == null || !state.is(GameState.ROUND_INTRO)) {
            return;
        }
        if (session.livingCount() <= 1) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
            return;
        }
        if (!state.transitionTo(GameState.ASSASSIN_ANNOUNCE)) {
            return;
        }
        syncArenaState();
        Optional<UUID> picked = session.selectAssassin(random, plugin.config().allowRepeatAssassin);
        if (picked.isEmpty()) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
            return;
        }
        Player assassin = Bukkit.getPlayer(picked.get());
        arena.ui().broadcast("round.choosing");
        arena.ui().soundAll(Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.7f, 0.8f);
        updateBossBar();
        later(28L, () -> {
            if (!state.is(GameState.ASSASSIN_ANNOUNCE)) {
                return;
            }
            arena.ui().broadcast("round.chosen", "player", assassin != null ? assassin.getName() : "?");
            if (assassin != null && assassin.isOnline()) {
                arena.ui().title(assassin, "round.chosen-self-title", "round.chosen-self-subtitle");
                arena.ui().sound(assassin, Sound.ENTITY_WITHER_SPAWN, 0.5f, 1.6f);
            }
            long delay = (long) Math.round(plugin.config().announceSeconds * 20.0);
            later(delay, () -> travelMace(assassin));
        });
    }

    private void travelMace(Player assassin) {
        if (session == null || !state.transitionTo(GameState.MACE_TRAVEL)) {
            return;
        }
        syncArenaState();
        if (assassin == null || !assassin.isOnline()
                || !session.isActiveAssassin(assassin.getUniqueId())
                || !assassin.getUniqueId().equals(session.assassin().orElse(null))) {
            resolveRound(RoundOutcome.ASSASSIN_LEFT, null, null);
            return;
        }
        arena.maces().animateTo(assassin, plugin.config().maceTravelSeconds,
                () -> deliverItems(assassin));
    }

    private void deliverItems(Player assassin) {
        if (session == null || !state.transitionTo(GameState.ATTACK)) {
            return;
        }
        syncArenaState();
        if (assassin == null || !assassin.isOnline() || !session.attemptActive()) {
            resolveRound(RoundOutcome.ASSASSIN_LEFT, null, null);
            return;
        }
        arena.items().purge(assassin);
        ItemStack mace = arena.items().mace();
        ItemStack windCharge = arena.items().windCharge();
        assassin.getInventory().setItem(0, mace);
        assassin.getInventory().setItem(1, windCharge);
        assassin.getInventory().setHeldItemSlot(0);
        assassin.updateInventory();
        arena.ui().send(assassin, "round.delivered");
        arena.ui().title(assassin, "round.delivered", "round.attack-begins");
        arena.ui().broadcast("round.delivered-others", "player", assassin.getName());
        arena.ui().sound(assassin, Sound.ITEM_TRIDENT_RETURN, 1.0f, 1.2f);
        arena.ui().particles(assassin.getLocation(), Particle.ENCHANT, 25, 0.5, 0.8, 0.5, 0.1);
        arena.freeze().releaseAll();
        arena.ui().swapIndicator(assassin, session.hasUsedSwap(assassin.getUniqueId()));
        if (!session.hasUsedSwap(assassin.getUniqueId())) {
            arena.items().ensureSwapItem(assassin);
        }
        updateBossBar();

        long timeout = (long) Math.round(plugin.config().attackSeconds * 20.0);
        attackDeadlineMillis = System.currentTimeMillis() + timeout * 50L + 250L;
        attackTask = later(timeout, () -> {
            if (state.is(GameState.ATTACK)) {
                resolveRound(RoundOutcome.TIMEOUT, null, null);
            }
        });
    }

    // ------------------------------------------------------------------ round resolution

    /**
     * Single entry point for ending the current round. Safe to call from any listener: once a round is
     * finalised, further calls are ignored.
     */
    public void resolveRound(RoundOutcome outcome, Player victim, Player killer) {
        if (roundFinalised || session == null) {
            return;
        }
        roundFinalised = true;
        cancelAttackTask();
        arena.freeze().releaseAll();
        session.resolveRoundWithoutHit();
        if (!state.transitionTo(GameState.ROUND_RESOLVING)) {
            plugin.getLogger().warning("[arena:" + arena.id() + "] Could not enter ROUND_RESOLVING from "
                    + state.current());
        }
        syncArenaState();
        arena.maces().hideCenterDisplay();
        purgeParticipants();

        if (victim != null && outcome == RoundOutcome.HIT_REAL_PLAYER) {
            arena.ui().broadcast("round.success",
                    "victim", victim.getName(),
                    "killer", killer != null ? killer.getName() : "?");
            Location location = victim.getLocation();
            arena.ui().sound(location, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.0f, 1.0f);
            arena.ui().particles(location, Particle.EXPLOSION_EMITTER, 1, 0.1);
            if (location.getWorld() != null) {
                location.getWorld().strikeLightningEffect(location);
            }
            arena.eliminations().eliminate(victim, killer == null ? null : killer.getUniqueId(), null,
                    false);
        } else {
            switch (outcome) {
                case HIT_CLONE -> {
                    arena.ui().broadcast("round.hit-clone");
                    arena.ui().broadcast("round.failed");
                }
                case TIMEOUT -> {
                    arena.ui().broadcast("round.timeout");
                    arena.ui().broadcast("round.failed");
                }
                case MATCH_DECIDED -> {
                    // no extra message: the win screen follows immediately
                }
                case ASSASSIN_LEFT, ASSASSIN_DIED -> arena.ui().broadcast("round.failed");
                default -> arena.ui().broadcast("round.failed");
            }
            arena.ui().soundAll(Sound.BLOCK_ANVIL_LAND, 0.5f, 0.7f);
        }
        updateBossBar();
        long delay = (long) Math.round(plugin.config().roundTransitionSeconds * 20.0);
        later(delay, this::afterRound);
    }

    private void afterRound() {
        if (session == null) {
            return;
        }
        Optional<UUID> winner = session.winner();
        if (winner.isPresent()) {
            endMatch(winner.get());
            return;
        }
        if (session.livingCount() <= 0) {
            plugin.getLogger().warning("[arena:" + arena.id() + "] No living players left - aborting the match.");
            abortToWaiting("match.cancelled");
            return;
        }
        shrinkAndContinue();
    }

    private void shrinkAndContinue() {
        if (!state.transitionTo(GameState.SHRINKING)) {
            return;
        }
        syncArenaState();
        ConfigModel cfg = plugin.config();
        double before = arena.platform().currentRadius();
        double after = Math.max(cfg.minRadius, before - cfg.shrinkPerRound);
        if (after < before - 1.0E-4) {
            arena.ui().broadcast("arena.shrinking");
            arena.ui().soundAll(Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 0.7f);
            arena.platform().shrink(after);
            clampLivingPlayers();
            arena.ui().broadcast("arena.shrunk", "radius",
                    String.format("%.0f", arena.platform().currentRadius()));
        } else {
            arena.ui().broadcast("arena.min-radius");
        }
        updateBossBar();
        long delay = (long) Math.round(cfg.shrinkSeconds * 20.0);
        later(delay, () -> {
            if (state.transitionTo(GameState.ROUND_INTRO)) {
                syncArenaState();
                beginRound(false);
            }
        });
    }

    private void clampLivingPlayers() {
        if (session == null) {
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (!arena.platform().isInsideArena(player.getLocation())) {
                Location safe = arena.platform().clampInsideArena(player.getLocation(), 1.2);
                if (safe != null) {
                    player.teleport(safe);
                    arena.clones().refresh(player);
                }
            }
        }
    }

    /**
     * Called by the post-game buttons when a player explicitly leaves this arena.
     *
     * <p>Keeps the session consistent without going through a full elimination: a living participant is
     * removed through the normal elimination path (so the win condition still resolves), an eliminated or
     * queued player is simply dropped from the session, and the queue display is refreshed. It never
     * touches another arena and it is safe to call twice.</p>
     */
    public void handleExplicitExit(UUID uuid) {
        if (uuid == null) {
            return;
        }
        Player player = Bukkit.getPlayer(uuid);
        if (session != null && session.isParticipant(uuid) && session.isLiving(uuid) && player != null) {
            arena.eliminations().eliminate(player, null, false);
        }
        if (session != null) {
            session.leaveQueue(uuid);
        }
        if (state.is(GameState.COUNTDOWN) && arena.playerCount() - 1 < arena.minPlayers()) {
            cancelCountdown("countdown.cancelled");
        }
        refreshQueueDisplay();
    }

    /** Records the match result for every participant exactly once, when the match is decided. */
    private void recordMatchResults(UUID winnerId) {
        if (session == null || !plugin.postGame().statsEnabled()) {
            return;
        }
        dev.maceroulette.game.GameServices services = plugin.services();
        if (services == null) {
            return;
        }
        for (UUID uuid : session.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            String name = player != null ? player.getName() : null;
            services.recordMatchResult(uuid, name, uuid.equals(winnerId));
        }
        services.saveStats();
    }

    private void endMatch(UUID winnerId) {
        if (session == null) {
            return;
        }
        if (!state.isAny(GameState.ROUND_RESOLVING, GameState.SHRINKING, GameState.ROUND_INTRO,
                GameState.ASSASSIN_ANNOUNCE, GameState.MACE_TRAVEL, GameState.ATTACK)) {
            return;
        }
        if (!state.transitionTo(GameState.ENDING)) {
            return;
        }
        syncArenaState();
        recordMatchResults(winnerId);
        refreshSidebars();
        Player winner = Bukkit.getPlayer(winnerId);
        String name = winner != null ? winner.getName() : "A player";
        arena.ui().broadcast("win.broadcast", "player", name);
        for (Player player : arena.ui().recipients()) {
            arena.ui().title(player, "win.title", "win.subtitle", "player", name);
            arena.ui().sound(player, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
            arena.ui().particles(player.getLocation().add(0, 1, 0), Particle.FIREWORK, 40, 0.8);
        }
        if (winner != null) {
            arena.ui().send(winner, "win.you");
        }
        updateBossBar();
        later((long) Math.round(plugin.config().endingSeconds * 20.0), this::cleanupAndReset);
    }

    // ------------------------------------------------------------------ elimination hooks

    /** Called by {@link EliminationManager} after a player was removed from the living set. */
    public void onEliminationResolved(Player victim, boolean lastStanding) {
        if (session == null || victim == null) {
            return;
        }
        boolean wasAssassin = session.assassin().map(uuid -> uuid.equals(victim.getUniqueId())).orElse(false);
        if (wasAssassin && state.isAny(GameState.ATTACK, GameState.MACE_TRAVEL)) {
            resolveRound(RoundOutcome.ASSASSIN_DIED, null, null);
            return;
        }
        if (lastStanding) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
        }
    }

    /** Called by combat handling when the assassin's mace connects with a mirrored clone. */
    public void onCloneHit(Player assassin) {
        if (session == null || assassin == null || !session.isActiveAssassin(assassin.getUniqueId())) {
            return;
        }
        resolveRound(RoundOutcome.HIT_CLONE, null, null);
    }

    /** Called when the mace connects with a real, living opponent. */
    public void onMaceHit(Player assassin, Player victim) {
        if (session == null || assassin == null || victim == null) {
            return;
        }
        if (!session.isActiveAssassin(assassin.getUniqueId())) {
            return;
        }
        if (!session.isLiving(victim.getUniqueId()) || victim.equals(assassin)) {
            return;
        }
        if (roundFinalised) {
            return;
        }
        resolveRound(RoundOutcome.HIT_REAL_PLAYER, victim, assassin);
    }

    // ------------------------------------------------------------------ cleanup

    private void cleanupAndReset() {
        if (cleaningUp) {
            return;
        }
        cleaningUp = true;
        try {
            state.forceReset();
            syncArenaState();
            cancelAllTasks();
            arena.freeze().releaseAll();
            arena.maces().cleanup();
            arena.clones().clearImmediately();
            arena.ui().destroyBossBar();
            purgeAll();
            restoreParticipants();
            arena.platform().restore();
            if (session != null) {
                session.close();
                session = null;
            }
            roundFinalised = true;
            formation = null;
            state.transitionTo(GameState.WAITING);
            syncArenaState();
            updateBossBar();
            refreshSidebars();
        } finally {
            cleaningUp = false;
        }
        tryStartCountdown();
    }

    /**
     * Hands the swap item to exactly the players who still own their swap, and takes it away from
     * everybody else. Idempotent.
     */
    private void syncSwapItems() {
        if (session == null) {
            purgeAll();
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (!plugin.config().swapEnabled || session.hasUsedSwap(uuid)) {
                arena.items().removeSwapItem(player);
            } else {
                arena.items().ensureSwapItem(player);
            }
        }
    }

    /** Removes every game item from every player of this arena (never from other arenas). */
    private void purgeAll() {
        for (Player player : arena.onlinePlayers()) {
            arena.items().purge(player);
        }
    }

    private void purgeParticipants() {
        if (session == null) {
            purgeAll();
            return;
        }
        for (UUID uuid : session.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                arena.items().purge(player);
            }
        }
    }

    /**
     * Returns every participant to the main lobby with their original state.
     *
     * <p>Only players that belong to <em>this</em> arena are touched: the snapshot restore is bound to
     * this arena id, so a match reset here can never restore (or wipe) the state of another arena.</p>
     */
    private void restoreParticipants() {
        dev.maceroulette.game.GameServices services = plugin.services();
        Player winner = session == null ? null : session.winner().map(Bukkit::getPlayer).orElse(null);
        for (UUID uuid : List.copyOf(arena.players())) {
            Player player = Bukkit.getPlayer(uuid);
            plugin.arenas().release(uuid);
            if (player == null) {
                // Offline: the snapshot stays pending and is restored when the player rejoins.
                continue;
            }
            arena.freeze().release(player);
            arena.items().purge(player);
            arena.ui().hideBossBar(player);
            boolean restored = plugin.playerStates().restore(player, arena.id());
            if (!restored) {
                plugin.playerStates().resetToLobbyBaseline(player);
            }
            plugin.arenas().refreshVisibility(player);
            arena.ui().send(player, "match.end");
            if (services == null) {
                if (!plugin.arenas().teleportToMainLobby(player) && plugin.lobby().isBuilt()) {
                    plugin.lobby().teleport(player);
                }
                if (plugin.config().giveLobbyCompass) {
                    plugin.lobby().giveCompass(player);
                }
                continue;
            }
            // Keep the player in the arena's ending area with the Play Again / Back to Lobby items: the
            // mandatory post-match screen. The mapping was released above, so "Play Again" can join
            // immediately and "Back to Lobby" works from a neutral state.
            // The platform is restored right after this loop, so a player standing on it would fall
            // through the world. The waiting lobby is the safe spot: it exists already, it is part of
            // this arena, and it is where "Play Again" would put them anyway.
            Location safe = arena.platform() == null ? null : arena.platform().waitingLobbyLocation();
            if (safe != null && safe.getWorld() != null) {
                player.teleport(safe);
                player.setFallDistance(0.0f);
            }
            boolean winnerFlag = winner != null && winner.getUniqueId().equals(uuid);
            services.menus().open(player, winnerFlag, arena.displayName());
        }
    }

    /** Aborts the match and returns the arena to WAITING without a winner. */
    public void abortToWaiting(String messageKey) {
        if (messageKey != null) {
            arena.ui().broadcast(messageKey);
        }
        cleanupAndReset();
    }

    /** Stops the match (admin stop). */
    public void stop(String messageKey) {
        if (session == null) {
            if (state.is(GameState.COUNTDOWN)) {
                cancelCountdown(messageKey);
            }
            return;
        }
        if (messageKey != null) {
            arena.ui().broadcast(messageKey);
        }
        cleanupAndReset();
    }

    /** Like {@link #stop(String)} but also releases any player still mapped to the arena. */
    public void stopAndRelease(String messageKey) {
        stop(messageKey);
        for (UUID uuid : List.copyOf(arena.players())) {
            Player player = Bukkit.getServer().getPlayer(uuid);
            if (player != null) {
                releasePlayer(player, messageKey, true);
            } else {
                plugin.arenas().release(uuid);
            }
        }
    }

    /** Full shutdown: restores the world and every player of this arena. */
    public void shutdown(String quitMessageKey) {
        cancelAllTasks();
        arena.maces().cleanup();
        arena.clones().clearImmediately();
        arena.ui().destroyBossBar();
        for (UUID uuid : List.copyOf(arena.players())) {
            Player player = Bukkit.getServer().getPlayer(uuid);
            if (player != null) {
                releasePlayer(player, quitMessageKey, true);
            } else {
                // Offline: keep the snapshot so the player gets their inventory back on rejoin.
                plugin.arenas().release(uuid);
            }
        }
        arena.platform().restore();
        if (session != null) {
            session.close();
            session = null;
        }
        state.forceReset();
        state.resetToWaiting();
        syncArenaState();
    }

    // ------------------------------------------------------------------ player session events

    /** Called when a player of this arena disconnects. */
    public void handleQuit(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        arena.freeze().forget(uuid);
        if (!arena.containsPlayer(uuid)) {
            return;
        }
        if (plugin.services() != null) {
            plugin.services().rememberDisconnect(player, arena, session != null && !session.isMatchOver());
            plugin.services().boards().forget(uuid);
        }
        if (session != null && session.isParticipant(uuid) && session.isLiving(uuid)) {
            arena.eliminations().eliminate(player, "round.failed", true);
        }
        if (session != null && session.isParticipant(uuid)) {
            // Keep them in the session so the win condition stays correct, but drop the visuals.
            arena.clones().removeClone(player);
            arena.items().purge(player);
        }
        if (state.is(GameState.COUNTDOWN) && arena.playerCount() - 1 < arena.minPlayers()) {
            cancelCountdown("countdown.cancelled");
        }
        // Reconnection policy: a player who dropped while their match is still running keeps the
        // mapping, so a login can be routed back to this arena (and no other arena can take the slot
        // meanwhile). Everybody else - queued players, eliminated spectators, players of a finished
        // match - is released immediately, because nothing would bring them back to a live match.
        boolean running = session != null && !session.isMatchOver()
                && session.isParticipant(uuid) && session.isLiving(uuid);
        if (!running) {
            plugin.arenas().release(uuid);
            arena.removePlayer(uuid);
        }
        refreshQueueDisplay();
    }

    /** Called when a player who is currently mapped to this arena reconnects. */
    public void handleJoin(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        dev.maceroulette.game.GameServices services = plugin.services();
        if (services != null) {
            services.reconnects().consume(uuid);
        }
        if (session != null && session.isParticipant(uuid)) {
            session.reconnect(uuid);
            if (session.isEliminated(uuid)) {
                arena.eliminations().sendToSpectator(player);
                arena.ui().send(player, "spectator.hint");
                if (services != null) {
                    // Same mandatory pair as a fresh elimination: Play Again / Back to Lobby.
                    services.lobbyItems().giveSpectator(player);
                    services.items().giveLayoutSafe(player,
                            dev.maceroulette.core.ItemLayout.POST_MATCH, services.context(player));
                    services.menus().open(player, false, arena.displayName());
                }
            } else {
                arena.clones().spawnClone(player);
                arena.ui().showBossBar(player, bossBarText());
                if (services != null) {
                    // A player who dropped and reconnected mid-round still holds their own inventory
                    // (purge() only removes the plugin's items), so nothing may be granted here: the
                    // post-match layout would hand a *living* participant a second Play Again button
                    // inside a running match. Their scoreboard and boss bar are restored instead.
                    services.refreshScoreboard(player);
                }
            }
            if (services != null) {
                services.refreshScoreboard(player);
            }
            plugin.arenas().refreshVisibility(player);
            return;
        }
        Location spawn = arena.platform().waitingLobbyLocation();
        if (spawn != null && arena.containsPlayer(uuid)) {
            player.teleport(spawn);
        }
        arena.ui().showBossBar(player, bossBarText());
        plugin.arenas().refreshVisibility(player);
    }

    // ------------------------------------------------------------------ helpers

    /** Refreshes every queue-related display for every player of this arena. */
    /** Re-renders the sidebar of every online player of this arena (state changes only). */
    private void refreshSidebars() {
        if (plugin.services() == null) {
            return;
        }
        for (Player player : arena.onlinePlayers()) {
            plugin.services().refreshScoreboard(player);
        }
    }

    private void refreshQueueDisplay() {
        int current = arena.playerCount();
        int max = Math.max(1, arena.maxPlayers());
        int min = arena.minPlayers();
        for (Player player : arena.ui().recipients()) {
            arena.ui().actionBar(player, "queue.waiting",
                    "current", String.valueOf(current),
                    "max", String.valueOf(max),
                    "min", String.valueOf(min));
        }
        updateBossBar();
    }

    private void updateBossBar() {
        String text = bossBarText();
        float progress = 1.0f;
        if (state.is(GameState.COUNTDOWN)) {
            progress = Math.max(0.0f, Math.min(1.0f, countdownRemaining
                    / (float) Math.max(1, plugin.config().startCountdownSeconds)));
        }
        arena.ui().updateBossBar(text, progress);
    }

    private String bossBarText() {
        ConfigModel cfg = plugin.config();
        String round = session == null ? "0" : String.valueOf(session.round());
        String alive = session == null ? "0" : String.valueOf(session.livingCount());
        String phase = switch (state.current()) {
            case WAITING -> plugin.messages().text("bossbar.waiting",
                    "current", String.valueOf(arena.playerCount()),
                    "max", String.valueOf(arena.maxPlayers()),
                    "min", String.valueOf(arena.minPlayers()));
            case COUNTDOWN -> plugin.messages().text("bossbar.countdown",
                    "seconds", String.valueOf(Math.max(0, countdownRemaining)));
            case ATTACK -> plugin.messages().text("bossbar.attack",
                    "player", session.assassin().map(uuid -> {
                        Player player = Bukkit.getPlayer(uuid);
                        return player != null ? player.getName() : "?";
                    }).orElse("?"));
            default -> plugin.messages().text("bossbar.transition");
        };
        return plugin.messages().text("bossbar.generic", "round", round, "alive", alive, "phase", phase);
    }

    private void cancelAttackTask() {
        attackDeadlineMillis = 0L;
        if (attackTask != null) {
            attackTask.cancel();
            tasks.remove(attackTask);
            attackTask = null;
        }
    }

    /** Cancels every task this arena scheduled. Never touches another arena's tasks. */
    public void cancelAllTasks() {
        for (BukkitTask task : new ArrayList<>(tasks)) {
            task.cancel();
        }
        tasks.clear();
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        attackTask = null;
        attackDeadlineMillis = 0L;
    }

    public int scheduledTasks() {
        return tasks.size();
    }

    /** Schedules a task that is automatically cancelled on match cleanup. */
    private BukkitTask later(long delayTicks, Runnable action) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            tasks.removeIf(BukkitTask::isCancelled);
            action.run();
        }, Math.max(1L, delayTicks));
        tasks.add(task);
        return task;
    }

    /**
     * Safety tick for this arena only: keeps the boss bar, the swap indicator and the void detection in
     * sync, and backstops the attack timer. Disabled arenas and arenas without a match do nothing.
     */
    public void tick() {
        if (session == null) {
            return;
        }
        if (!state.current().isInMatch()) {
            return;
        }
        if (state.is(GameState.ATTACK) && attackDeadlineMillis > 0L
                && System.currentTimeMillis() >= attackDeadlineMillis) {
            attackDeadlineMillis = 0L;
            plugin.getLogger().warning("[arena:" + arena.id() + "] The attack timer did not fire for round "
                    + session.round() + "; the safety tick resolved the round as a timeout.");
            resolveRound(RoundOutcome.TIMEOUT, null, null);
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (arena.platform().isBelowVoidThreshold(player.getLocation())) {
                arena.ui().send(player, "round.failed");
                arena.eliminations().eliminate(player, "round.failed", false);
            }
        }
        if (state.is(GameState.ATTACK)) {
            for (UUID uuid : session.livingPlayers()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    arena.ui().swapIndicator(player, session.hasUsedSwap(uuid));
                }
            }
        }
    }

    /** Re-schedules the tick after a reload that replaced the definition (kept for symmetry). */
    public void refresh() {
        updateBossBar();
    }
}
