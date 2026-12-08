package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.Party;
import dev.maceroulette.core.PartyManager;
import dev.maceroulette.core.PostGameConfig;
import dev.maceroulette.core.ReconnectRegistry;
import dev.maceroulette.core.ScoreboardConfig;
import dev.maceroulette.core.ScoreboardContext;
import dev.maceroulette.core.ScoreboardTemplate;
import dev.maceroulette.core.StatsStore;
import dev.maceroulette.core.TransitionGuard;
import dev.maceroulette.listener.UiListener;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * The player-experience layer shared by every arena: state items, scoreboards, statistics, parties,
 * reconnection and the two post-game buttons.
 *
 * <p>It is a single object on purpose. The v1.3.0 architecture keeps match state inside each
 * {@link Arena}; everything that is genuinely global - who is in which party, what a player's lifetime
 * statistics are, which disconnected player may rejoin, and a player's sidebar - belongs here instead of
 * being copied per arena, where it would drift. Nothing in this class decides anything about a match:
 * it asks the owning {@link Arena} and the owning {@link GameManager}, which stay authoritative.</p>
 *
 * <p>Every public method assumes it runs on the server thread and tolerates being called for a player
 * who is offline or has already moved on, because that is exactly the situation a click on a GUI that
 * was opened two seconds ago produces.</p>
 */
public final class GameServices {

    /** Kind strings used by {@link TransitionGuard}. */
    public static final String GUARD_PLAY_AGAIN = "play-again";
    public static final String GUARD_BACK_TO_LOBBY = "back-to-lobby";
    public static final String GUARD_JOIN = "join";
    public static final String GUARD_TELEPORT = "teleport";

    private final MaceRoulettePlugin plugin;
    private final StatsStore stats;
    private final StateItems items;
    private final PostMatchMenus menus;
    private final LobbyItems lobbyItems;
    private final ScoreboardService boards;
    private final PartyManager parties;
    private final TransitionGuard transitions = new TransitionGuard();
    private final ReconnectRegistry reconnects = new ReconnectRegistry();
    private final UiListener listener;
    private PostGameConfig settings;

    public GameServices(MaceRoulettePlugin plugin, StatsStore stats) {
        this.plugin = plugin;
        this.stats = stats == null ? new StatsStore() : stats;
        this.settings = plugin.config() == null || plugin.config().postGame == null
                ? PostGameConfig.defaults() : plugin.config().postGame;
        this.items = new StateItems(plugin);
        this.menus = new PostMatchMenus(plugin, this);
        this.lobbyItems = new LobbyItems(plugin, this);
        this.boards = new ScoreboardService(plugin);
        this.parties = new PartyManager(settings.partyMaxSize());
        this.listener = new UiListener(plugin, this);
    }

    // ------------------------------------------------------------------ accessors

    public MaceRoulettePlugin plugin() {
        return plugin;
    }

    public PostGameConfig settings() {
        return settings;
    }

    public StatsStore stats() {
        return stats;
    }

    public StateItems items() {
        return items;
    }

    public PostMatchMenus menus() {
        return menus;
    }

    public LobbyItems lobbyItems() {
        return lobbyItems;
    }

    public ScoreboardService boards() {
        return boards;
    }

    public PartyManager parties() {
        return parties;
    }

    public TransitionGuard transitions() {
        return transitions;
    }

    public ReconnectRegistry reconnects() {
        return reconnects;
    }

    public UiListener listener() {
        return listener;
    }

    /** Applies a reloaded configuration without restarting anything. */
    public void applySettings(PostGameConfig next) {
        if (next == null) {
            return;
        }
        this.settings = next;
        this.parties.maxSize(next.partyMaxSize());
    }

    // ------------------------------------------------------------------ contexts

    /** The placeholder values of a player right now, used by items, sidebars and lore. */
    public ScoreboardContext context(Player player) {
        ScoreboardContext context = ScoreboardContext.empty();
        if (player == null) {
            return context;
        }
        UUID uuid = player.getUniqueId();
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        context.with("player", player.getName());
        context.with("world", player.getWorld().getName());
        int available = 0;
        int freeSlots = 0;
        for (ArenaSnapshotLike snapshot : snapshots()) {
            if (snapshot.enabled && snapshot.available && snapshot.joinable && !snapshot.full) {
                available++;
                freeSlots += Math.max(0, snapshot.maxPlayers - snapshot.players);
            }
        }
        context.with("arenas_available", available);
        context.with("free_slots", freeSlots);
        Optional<Party> party = parties.partyOf(uuid);
        context.with("party_size", party.map(Party::size).orElse(0));
        context.with("party_leader", party.map(value -> value.isLeader(uuid) ? "true" : "false").orElse("false"));
        if (stats != null) {
            dev.maceroulette.core.PlayerStats entry = stats.of(uuid, player.getName());
            context.with("wins", entry.wins());
            context.with("matches_played", entry.matchesPlayed());
            context.with("eliminations", entry.eliminations());
            context.with("deaths", entry.deaths());
            context.with("win_rate", entry.winRateText());
        } else {
            context.with("wins", 0).with("matches_played", 0).with("eliminations", 0).with("deaths", 0)
                    .with("win_rate", "0.0%");
        }
        if (arena != null) {
            context.with("arena", arena.displayName());
            context.with("arena_id", arena.id());
            context.with("players", arena.playerCount());
            context.with("max_players", arena.maxPlayers());
            context.with("min_players", arena.minPlayers());
            context.with("state", arena.state().name());
            context.with("countdown", Math.max(0, arena.game().countdownRemaining()));
            context.with("alive", arena.game().livingPlayers().size());
            context.with("round", arena.game().session() == null ? 0 : arena.game().session().round());
            context.with("radius", arena.radius());
            if (arena.game().session() != null && arena.game().session().isEliminated(uuid)) {
                context.with("state", "SPECTATOR");
            }
        } else {
            context.with("arena", "-").with("arena_id", "-").with("players", 0)
                    .with("max_players", plugin.config().arenaMaxPlayers)
                    .with("min_players", plugin.config().arenaMinPlayers)
                    .with("state", "LOBBY").with("countdown", 0).with("alive", 0).with("round", 0)
                    .with("radius", plugin.config().arenaRadius);
        }
        if (menus.winnerName(uuid) != null) {
            context.with("winner", menus.winnerName(uuid));
        } else {
            context.with("winner", "-");
        }
        return context;
    }

    /** Small snapshot of an arena for the placeholder counter (avoids touching live objects). */
    private record ArenaSnapshotLike(boolean enabled, boolean available, boolean joinable, boolean full,
                                     int players, int maxPlayers) {
    }

    private List<ArenaSnapshotLike> snapshots() {
        List<ArenaSnapshotLike> out = new ArrayList<>();
        for (dev.maceroulette.core.ArenaSnapshot snapshot : plugin.arenas().snapshots()) {
            out.add(new ArenaSnapshotLike(snapshot.enabled(), snapshot.available(),
                    snapshot.state().isJoinable(), snapshot.isFull(), snapshot.players(), snapshot.maxPlayers()));
        }
        return out;
    }

    // ------------------------------------------------------------------ scoreboards

    /** Re-renders the sidebar the player's current state asks for. */
    public void refreshScoreboard(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        ScoreboardConfig config = plugin.scoreboardConfig();
        if (config == null) {
            return;
        }
        String state = stateNameOf(player);
        ScoreboardTemplate template = config.template(state);
        boards.apply(player, template, context(player));
    }

    /** The lifecycle state a player is in, as a scoreboard section name. */
    public String stateNameOf(Player player) {
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            return "main-lobby";
        }
        if (arena.game().session() != null && arena.game().session().isEliminated(player.getUniqueId())) {
            return "spectator";
        }
        return switch (arena.state()) {
            case WAITING -> "waiting";
            case STARTING -> "starting";
            case INGAME -> "ingame";
            case ENDING, RESTARTING -> "ending";
            default -> "main-lobby";
        };
    }

    /** Removes the plugin's sidebar and restores whatever the player had before. */
    public void clearScoreboard(Player player) {
        boards.clear(player);
    }

    // ------------------------------------------------------------------ statistics

    /** Records a finished match once for the given participant. */
    public void recordMatchResult(UUID player, String name, boolean winner) {
        if (!settings.statsEnabled() || player == null) {
            return;
        }
        stats.recordMatch(player, name, winner);
    }

    /** Credits an elimination to the player who caused it. */
    public void recordElimination(UUID killer, String name) {
        if (settings.statsEnabled() && killer != null) {
            stats.recordElimination(killer, name);
        }
    }

    /** Counts an elimination against the victim. */
    public void recordDeath(UUID victim, String name) {
        if (settings.statsEnabled() && victim != null) {
            stats.recordDeath(victim, name);
        }
    }

    /** Persists the statistics immediately (called after a match rather than only on shutdown). */
    public void saveStats() {
        if (plugin.statsFile() != null) {
            plugin.statsFile().save(stats);
        }
    }

    // ------------------------------------------------------------------ post-game buttons

    /**
     * "Play Again": leave the current match and join the best arena as a fresh participant.
     *
     * <p>The order is the whole point. The old participation is terminated first (clones, items,
     * mapping, snapshot, visibility), so the join that follows sees a player who belongs to no arena and
     * cannot be refused with "already in an arena". Every step is guarded against a duplicate click, and
     * a failed join falls back to the lobby instead of leaving the player in limbo.</p>
     */
    public void playAgain(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!settings.playAgainEnabled()) {
            send(player, "postgame.disabled");
            return;
        }
        if (!transitions.tryAcquire(player.getUniqueId(), GUARD_PLAY_AGAIN, settings.clickCooldownMillis())) {
            return;
        }
        try {
            terminateParticipation(player);
            // The neutral state is deliberately *not* applied here. terminateParticipation has just
            // consumed the one snapshot and put the player's real, pre-match inventory back; wiping it
            // again before joining would make the next match capture an empty inventory as the
            // player's "original" state and destroy everything the player owned. The next match's
            // start already calls enterMatchState() (a full reset) before spawning anybody.
            menus.close(player);
            Optional<Arena> target = plugin.arenas().findBestArena();
            if (target.isEmpty() || !settings.quickJoinFromPostMatch()) {
                returnToLobby(player, "postgame.no-arena");
                return;
            }
            Arena arena = target.get();
            if (!arena.game().join(player)) {
                returnToLobby(player, "postgame.no-arena");
                return;
            }
            Sound sound = resolveSound(settings.playAgainSound(), Sound.ENTITY_PLAYER_LEVELUP);
            arena.ui().sound(player, sound, 0.9f, 1.3f);
            send(player, "postgame.play-again", "arena", arena.displayName(), "arena_id", arena.id());
            lobbyItems.giveWaiting(player, arena);
            refreshScoreboard(player);
        } finally {
            transitions.release(player.getUniqueId(), GUARD_PLAY_AGAIN);
        }
    }

    /**
     * "Back to Lobby": the safe exit from any arena state.
     *
     * <p>It restores the snapshot (exactly once), removes the player from the arena's player set, the
     * entity index and the session, clears the arena UI and the plugin items, fixes visibility and
     * teleports to the configured main lobby. It never touches another player, and it works even when the
     * arena it came from was deleted while the menu was open.</p>
     */
    public void backToLobby(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!settings.backToLobbyEnabled()) {
            send(player, "postgame.disabled");
            return;
        }
        if (!transitions.tryAcquire(player.getUniqueId(), GUARD_BACK_TO_LOBBY, settings.clickCooldownMillis())) {
            return;
        }
        try {
            terminateParticipation(player);
            Sound sound = resolveSound(settings.backToLobbySound(), Sound.BLOCK_NOTE_BLOCK_BASS);
            player.playSound(player.getLocation(), sound, 0.8f, 1.0f);
            returnToLobby(player, "postgame.back-to-lobby");
        } finally {
            transitions.release(player.getUniqueId(), GUARD_BACK_TO_LOBBY);
        }
    }

    /**
     * Ends every tie between a player and an arena, exactly once.
     *
     * <p>Shared by both buttons and by an administrative release. Idempotent: calling it for a player who
     * is already free only re-applies the safe state. The snapshot is consumed here
     * ({@link PlayerStateManager#forgetAfterRestore}) and nowhere else, so no later step can restore a
     * second copy of the player's inventory.</p>
     *
     * <p>A player who has never been captured by an arena (the main lobby, a fresh join) keeps whatever
     * the server gave them: the "no snapshot" case must not wipe a legitimate inventory.</p>
     */
    public void terminateParticipation(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        boolean participated = arena != null || plugin.playerStates().hasPending(uuid);
        if (arena != null) {
            arena.freeze().release(player);
            arena.freeze().forget(uuid);
            arena.clones().removeClone(player);
            arena.items().purge(player);
            arena.ui().hideBossBar(player);
            arena.game().handleExplicitExit(uuid);
            plugin.arenas().release(uuid);
            arena.removePlayer(uuid);
            plugin.getLogger().info("[arena:" + arena.id() + "] " + player.getName()
                    + " left through the post-game menu.");
        } else {
            plugin.arenas().release(uuid);
        }
        plugin.reconnects().forget(uuid);
        menus.close(player);
        boards.clear(player);
        if (participated) {
            // Exactly one restore: the snapshot is consumed here and cannot be restored again.
            boolean restored = plugin.playerStates().restore(player, arena == null ? null : arena.id());
            if (!restored) {
                plugin.playerStates().resetToLobbyBaseline(player);
            }
        }
        items.clearPluginItems(player);
        plugin.arenas().refreshVisibility(player);
    }

    /** Puts a player in the main lobby with the lobby items and a friendly message. */
    public void returnToLobby(Player player, String messageKey) {
        if (player == null || !player.isOnline()) {
            return;
        }
        // The inventory is *not* touched here on purpose: every caller either already restored the
        // snapshot (Back to Lobby / Play Again fallback, via terminateParticipation) or is a player who
        // never had one (already in the main lobby). Resetting it again would wipe the pre-match
        // inventory a second time - the classic "Back to Lobby ate my items" report.
        items.clearPluginItems(player);
        Location lobby = plugin.arenas().mainLobbyLocation();
        boolean teleported = false;
        if (lobby != null) {
            teleported = player.teleport(lobby);
            player.setFallDistance(0.0f);
        } else if (plugin.lobby().isBuilt()) {
            plugin.lobby().teleport(player);
            teleported = true;
        }
        if (!teleported) {
            send(player, "arena.leave.main-lobby-missing");
        }
        lobbyItems.ensureLobbyState(player);
        plugin.arenas().refreshVisibility(player);
        if (messageKey != null) {
            send(player, messageKey);
        }
        if (settings.titlesEnabled()) {
            sendTitle(player, "postgame.title.back", "postgame.subtitle.back",
                    settings.titleFadeIn(), settings.titleStay(), settings.titleFadeOut());
        }
        refreshScoreboard(player);
    }

    /** Wraps a player message so the call sites stay readable. */
    private void send(Player player, String key, String... placeholders) {
        player.sendMessage(plugin.messages().prefixed(key, placeholders));
    }

    /** Wraps a title so a missing key can never throw from the transition code. */
    private void sendTitle(Player player, String titleKey, String subtitleKey, int fadeIn, int stay,
                           int fadeOut, String... placeholders) {
        net.kyori.adventure.title.Title title = net.kyori.adventure.title.Title.title(
                plugin.messages().component(titleKey, placeholders),
                plugin.messages().component(subtitleKey, placeholders),
                net.kyori.adventure.title.Title.Times.times(
                        java.time.Duration.ofMillis(Math.max(0, fadeIn) * 50L),
                        java.time.Duration.ofMillis(Math.max(1, stay) * 50L),
                        java.time.Duration.ofMillis(Math.max(0, fadeOut) * 50L)));
        player.showTitle(title);
    }

    /** Resolves a configured sound key, falling back when the server does not know it. */
    static Sound resolveSound(String key, Sound fallback) {
        if (key == null || key.isBlank()) {
            return fallback;
        }
        try {
            Sound sound = org.bukkit.Registry.SOUNDS.get(org.bukkit.NamespacedKey.minecraft(
                    key.trim().toLowerCase(Locale.ROOT)));
            return sound == null ? fallback : sound;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------ spectator menu

    /**
     * Teleports an eliminated player to a living participant of <em>their own</em> arena.
     *
     * <p>The target is re-checked here rather than trusted from the menu: between opening the screen and
     * clicking, the target may have been eliminated, disconnected or left the arena. A spectator is
     * only ever moved inside the arena they already belong to, which is what keeps two matches from
     * ever sharing a viewer.</p>
     *
     * @return {@code true} when the player was teleported
     */
    public boolean spectate(Player player, UUID targetId) {
        if (player == null || !player.isOnline() || targetId == null) {
            return false;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            send(player, "spectator.not-in-arena");
            return false;
        }
        Player target = plugin.getServer().getPlayer(targetId);
        if (target == null || !target.isOnline() || target.equals(player)
                || !arena.containsPlayer(targetId)) {
            send(player, "spectator.target-gone");
            return false;
        }
        if (arena.game().session() != null
                && arena.game().session().isEliminated(targetId)) {
            send(player, "spectator.target-gone");
            return false;
        }
        if (player.getGameMode() != GameMode.SPECTATOR) {
            player.setGameMode(GameMode.SPECTATOR);
        }
        player.teleport(target.getLocation());
        player.setFallDistance(0.0f);
        send(player, "spectator.teleported", "player", target.getName());
        return true;
    }

    /** The party menu's "Create a party" icon. */
    public boolean partyCreateFromMenu(Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        if (!settings.partyEnabled()) {
            send(player, "party.disabled");
            return false;
        }
        Optional<Party> created = parties.create(player.getUniqueId());
        if (created.isEmpty()) {
            send(player, "party.already-in");
            return false;
        } else {
            send(player, "party.created", "max", String.valueOf(parties.maxSize()));
        }
        menus.openParty(player);
        refreshScoreboard(player);
        return true;
    }

    // ------------------------------------------------------------------ reconnection

    /** Remembers a disconnect, so a later login can be routed correctly. */
    public void rememberDisconnect(Player player, Arena arena, boolean wasRunning) {
        if (player == null || arena == null) {
            return;
        }
        reconnects.remember(player.getUniqueId(), arena.id(), player.getName(), wasRunning,
                settings.reconnectGraceSeconds());
    }

    /**
     * True when this login should be treated as a rejoin of a still-running match.
     *
     * <p>The record is only usable while the arena it names still exists and is still in a match; if the
     * match finished while the player was offline the answer is {@code false} and the normal lobby (plus
     * the pending snapshot) path takes over.</p>
     */
    public boolean shouldRejoin(UUID uuid) {
        if (!settings.reconnectToArena() || uuid == null) {
            return false;
        }
        return reconnects.eligible(uuid,
                id -> plugin.arenas().snapshotOf(id)
                        .map(snapshot -> snapshot.state().isInMatch()).orElse(false),
                id -> plugin.arenas().snapshotOf(id).isPresent());
    }

    // ------------------------------------------------------------------ housekeeping

    /** One second of maintenance: scoreboards, expiring invites, pruning. */
    public void tick() {
        reconnects.prune();
        int expiry = settings.partyInviteExpirySeconds();
        if (expiry > 0) {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                refreshScoreboard(player);
            }
        }
    }

    public void shutdown() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            boards.clear(player);
            items.clearPluginItems(player);
        }
        parties.clear();
        reconnects.clear();
        transitions.clear();
        menus.clear();
        saveStats();
    }

    /** Human readable summary used by {@code /mr status} and the startup log. */
    public List<String> describe() {
        List<String> out = new ArrayList<>();
        out.add("items: " + plugin.itemConfig().layouts().size() + " layout(s)");
        out.add("scoreboards: " + plugin.scoreboardConfig().all().size() + " state template(s)");
        out.add(String.format(Locale.ROOT, "stats: %d player(s), storage %s", stats.size(), "stats.yml"));
        out.add(String.format(Locale.ROOT, "parties: %d active, max size %d, enabled %s",
                parties.partyCount(), parties.maxSize(), settings.partyEnabled()));
        out.add("post-game: play-again " + (settings.playAgainEnabled() ? "on" : "off")
                + ", back-to-lobby " + (settings.backToLobbyEnabled() ? "on" : "off")
                + ", menu " + settings.postMatchSeconds() + "s");
        out.add("reconnect: " + (settings.reconnectToArena() ? "rejoin arena" : "lobby only")
                + ", grace " + settings.reconnectGraceSeconds() + "s");
        return out;
    }

    /** Utility: a player's display name, or their UUID when they are offline. */
    public static String nameOf(Player player) {
        return player == null ? "?" : player.getName();
    }

    /** True when a player currently sits in a spectator-style state of any arena. */
    public boolean isSpectating(Player player) {
        if (player == null) {
            return false;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        return arena != null && (player.getGameMode() == GameMode.SPECTATOR
                || arena.game().session() != null && arena.game().session().isEliminated(player.getUniqueId()));
    }
}
