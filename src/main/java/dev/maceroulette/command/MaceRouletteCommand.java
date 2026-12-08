package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaDefinition;
import dev.maceroulette.core.ArenaIds;
import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.ArenaSnapshot;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.ArenaStore;
import dev.maceroulette.core.GameState;
import dev.maceroulette.game.Arena;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/**
 * {@code /maceroulette} - the complete multi-arena command surface.
 *
 * <p>Player commands ({@code join}, {@code leave}, {@code menu}) work on the authoritative player index.
 * Administrative commands operate on <em>one named arena at a time</em>, so no command can ever affect
 * another arena's match: {@code create}, {@code delete}, {@code setcenter}, {@code setlobby},
 * {@code setmin}, {@code setmax}, {@code setradius}, {@code save}, {@code list}, {@code reload},
 * {@code setmainlobby}, plus per-arena {@code start}/{@code forcestart}/{@code stop} and the legacy
 * setup helpers bound to an arena.</p>
 */
public final class MaceRouletteCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBCOMMANDS = List.of("help", "join", "leave", "menu", "stats",
            "party", "playagain", "backtolobby");
    private static final List<String> ARENA_SUBCOMMANDS = List.of("create", "delete", "setcenter",
            "setlobby", "setmin", "setmax", "setradius", "save", "start", "forcestart", "stop", "info",
            "buildarena", "resetarena", "skindiag");
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("setmainlobby", "list", "reload",
            "setup", "buildlobby", "removelobby", "help");

    private final MaceRoulettePlugin plugin;

    public MaceRouletteCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "join" -> join(sender, args);
                case "leave" -> leave(sender);
                case "menu", "gui" -> menu(sender);
                case "stats" -> stats(sender);
                case "playagain", "again" -> playAgain(sender);
                case "backtolobby", "lobby" -> backToLobby(sender);
                case "party" -> party(sender, args);
                case "setmainlobby" -> setMainLobby(sender);
                case "create" -> create(sender, args);
                case "delete" -> delete(sender, args);
                case "setcenter" -> setCenter(sender, args);
                case "setlobby" -> setLobby(sender, args);
                case "setmin" -> setMin(sender, args);
                case "setmax" -> setMax(sender, args);
                case "setradius" -> setRadius(sender, args);
                case "save" -> save(sender, args);
                case "list" -> list(sender);
                case "reload" -> reload(sender);
                case "start" -> start(sender, args, false);
                case "forcestart", "fs" -> start(sender, args, true);
                case "stop" -> stop(sender, args);
                case "info" -> info(sender, args);
                case "skindiag" -> skinDiag(sender, args);
                case "setup" -> setup(sender);
                case "buildarena" -> buildArena(sender, args);
                case "resetarena" -> resetArena(sender, args);
                case "buildlobby" -> buildLobby(sender);
                case "removelobby" -> removeLobby(sender);
                case "swap" -> swap(sender);
                case "help" -> sendUsage(sender);
                default -> {
                    sender.sendMessage(plugin.messages().prefixed("admin.unknown-subcommand", "arg", sub));
                    sendUsage(sender);
                }
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "Command /" + label + " " + sub + " failed", ex);
            sender.sendMessage(plugin.messages().prefixed("error.generic"));
        }
        return true;
    }

    // ------------------------------------------------------------------ permission helpers

    private boolean requireAdmin(CommandSender sender, String node) {
        if (sender.hasPermission("maceroulette.admin")
                || sender.hasPermission("maceroulette.admin." + node)
                || sender.hasPermission("maceroulette.admin.setup")) {
            return true;
        }
        sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
        return false;
    }

    private boolean requirePlayer(CommandSender sender) {
        if (sender instanceof Player) {
            return true;
        }
        sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
        return false;
    }

    /** Resolves an arena argument, or reports the standard "unknown arena" message. */
    private Arena arena(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(plugin.messages().prefixed("admin.unknown-subcommand", "arg", args[0]));
            return null;
        }
        String id = ArenaIds.normalise(args[1]);
        Arena arena = plugin.arenas().arena(id).orElse(null);
        if (arena == null) {
            sender.sendMessage(plugin.messages().prefixed("arena.delete-unknown", "arena_id", id));
        }
        return arena;
    }

    // ------------------------------------------------------------------ player commands

    private void join(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        if (args.length >= 2) {
            String id = ArenaIds.normalise(args[1]);
            Arena arena = plugin.arenas().arena(id).orElse(null);
            if (arena == null) {
                player.sendMessage(plugin.messages().prefixed("arena.join.unknown", "arena_id", id));
                return;
            }
            if (!arena.isEnabled()) {
                player.sendMessage(plugin.messages().prefixed("arena.join.disabled",
                        "arena", arena.displayName(), "arena_id", arena.id()));
                return;
            }
            arena.game().join(player);
            return;
        }
        if (plugin.arenas().arenaOf(player).isPresent()) {
            Arena current = plugin.arenas().arenaOf(player).orElseThrow();
            player.sendMessage(plugin.messages().prefixed("arena.join.already",
                    "arena", current.displayName(), "arena_id", current.id()));
            return;
        }
        if (plugin.arenas().size() == 0) {
            player.sendMessage(plugin.messages().prefixed("arena.join.none-configured"));
            return;
        }
        var best = plugin.arenas().findBestArena();
        if (best.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("arena.join.none"));
            return;
        }
        best.get().game().join(player);
    }

    private void leave(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            player.sendMessage(plugin.messages().prefixed("arena.leave.none"));
            return;
        }
        arena.game().leave(player);
    }

    private void stats(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        if (plugin.services() == null) {
            return;
        }
        plugin.services().menus().openStats(player);
    }

    /**
     * The command spelling of the Play Again button.
     *
     * <p>It goes through the same {@link dev.maceroulette.game.GameServices#playAgain(Player)} path as the
     * item, so the debounce, the snapshot handling and the fallback to the lobby are identical. A GUI and a
     * command can therefore never disagree about what "play again" means.</p>
     */
    private void playAgain(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        if (plugin.services() == null) {
            return;
        }
        plugin.services().playAgain(player);
    }

    private void backToLobby(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        if (plugin.services() == null) {
            return;
        }
        if (plugin.arenas().arenaOf(player).isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("arena.leave.none"));
            return;
        }
        plugin.services().backToLobby(player);
    }

    private void party(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        if (plugin.services() == null) {
            return;
        }
        if (args.length == 1) {
            plugin.services().menus().openParty(player);
            return;
        }
        String[] rest = java.util.Arrays.copyOfRange(args, 1, args.length);
        player.performCommand("party " + String.join(" ", rest));
    }

    private void menu(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return;
        }
        plugin.menu().open(player);
    }

    private void swap(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            return;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            player.sendMessage(plugin.messages().prefixed("swap.not-participant"));
            return;
        }
        arena.swaps().requestSwap(player);
    }

    // ------------------------------------------------------------------ main lobby

    private void setMainLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup") || !requirePlayer(sender)) {
            return;
        }
        Player player = (Player) sender;
        Location location = player.getLocation();
        plugin.arenas().setMainLobby(location);
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setmainlobby",
                "x", String.valueOf(location.getBlockX() + 0.5),
                "y", String.valueOf(location.getBlockY()),
                "z", String.valueOf(location.getBlockZ() + 0.5),
                "world", location.getWorld().getName()));
    }

    // ------------------------------------------------------------------ arena administration

    private void create(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.messages().prefixed("arena.invalid-id", "arena_id", "?", "reason",
                    "an id is required"));
            return;
        }
        String raw = args[1];
        String id = ArenaIds.normalise(raw);
        String problem = ArenaIds.problem(id);
        if (problem != null) {
            sender.sendMessage(plugin.messages().prefixed("arena.invalid-id", "arena_id", raw,
                    "reason", problem));
            return;
        }
        if (plugin.arenas().exists(id)) {
            sender.sendMessage(plugin.messages().prefixed("arena.exists", "arena_id", id));
            return;
        }
        plugin.arenas().create(id).ifPresentOrElse(
                arena -> sender.sendMessage(plugin.messages().prefixed("arena.created", "arena_id", id)),
                () -> sender.sendMessage(plugin.messages().prefixed("arena.exists", "arena_id", id)));
    }

    private void delete(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null) {
            return;
        }
        boolean deleted = plugin.arenas().delete(arena.id(), "arena.kick-notice");
        if (deleted) {
            sender.sendMessage(plugin.messages().prefixed("arena.deleted", "arena_id", arena.id()));
        } else {
            sender.sendMessage(plugin.messages().prefixed("arena.delete-unknown",
                    "arena_id", arena.id()));
        }
    }

    private void setCenter(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null || !requirePlayer(sender)) {
            return;
        }
        Player player = (Player) sender;
        Location location = player.getLocation();
        int floorY = location.getBlockY() - 1;
        ArenaPoint center = new ArenaPoint(location.getWorld().getName(),
                location.getBlockX() + 0.5, floorY, location.getBlockZ() + 0.5, 0.0f, 0.0f);
        arena.applyDefinition(arena.settings().withCenter(center));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setcenter",
                "arena_id", arena.id(),
                "x", String.valueOf(center.x()),
                "y", String.valueOf(center.y()),
                "z", String.valueOf(center.z()),
                "world", center.world()));
    }

    private void setLobby(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null || !requirePlayer(sender)) {
            return;
        }
        Player player = (Player) sender;
        Location location = player.getLocation();
        ArenaPoint lobby = new ArenaPoint(location.getWorld().getName(), location.getX(),
                location.getY(), location.getZ(), location.getYaw(), location.getPitch());
        arena.applyDefinition(arena.settings().withWaitingLobby(lobby));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setlobby",
                "arena_id", arena.id(),
                "x", String.format(Locale.ROOT, "%.1f", lobby.x()),
                "y", String.format(Locale.ROOT, "%.1f", lobby.y()),
                "z", String.format(Locale.ROOT, "%.1f", lobby.z()),
                "world", lobby.world()));
    }

    private void setMin(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null || args.length < 3) {
            if (arena != null) {
                sender.sendMessage(plugin.messages().prefixed("arena.setmin-invalid",
                        "lowest", String.valueOf(ArenaDefinition.MIN_PLAYERS_LIMIT),
                        "highest", String.valueOf(arena.maxPlayers())));
            }
            return;
        }
        Integer value = parseCount(sender, args[2]);
        if (value == null) {
            return;
        }
        if (value < ArenaDefinition.MIN_PLAYERS_LIMIT || value > arena.maxPlayers()) {
            sender.sendMessage(plugin.messages().prefixed("arena.setmin-invalid",
                    "lowest", String.valueOf(ArenaDefinition.MIN_PLAYERS_LIMIT),
                    "highest", String.valueOf(arena.maxPlayers())));
            return;
        }
        arena.applyDefinition(arena.settings().withMinPlayers(value));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setmin", "arena_id", arena.id(),
                "min", String.valueOf(value)));
    }

    private void setMax(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null || args.length < 3) {
            if (arena != null) {
                sender.sendMessage(plugin.messages().prefixed("arena.setmax-invalid",
                        "lowest", String.valueOf(arena.minPlayers()),
                        "highest", String.valueOf(ArenaDefinition.MAX_PLAYERS_LIMIT)));
            }
            return;
        }
        Integer value = parseCount(sender, args[2]);
        if (value == null) {
            return;
        }
        if (value < arena.minPlayers() || value > ArenaDefinition.MAX_PLAYERS_LIMIT) {
            sender.sendMessage(plugin.messages().prefixed("arena.setmax-invalid",
                    "lowest", String.valueOf(arena.minPlayers()),
                    "highest", String.valueOf(ArenaDefinition.MAX_PLAYERS_LIMIT)));
            return;
        }
        arena.applyDefinition(arena.settings().withMaxPlayers(value));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setmax", "arena_id", arena.id(),
                "max", String.valueOf(value)));
    }

    private void setRadius(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null || args.length < 3) {
            if (arena != null) {
                sender.sendMessage(plugin.messages().prefixed("arena.setradius-invalid",
                        "lowest", String.valueOf(ArenaDefinition.MIN_RADIUS),
                        "highest", String.valueOf(ArenaDefinition.MAX_RADIUS)));
            }
            return;
        }
        Integer value = parseCount(sender, args[2]);
        if (value == null) {
            return;
        }
        if (value < ArenaDefinition.MIN_RADIUS || value > ArenaDefinition.MAX_RADIUS) {
            sender.sendMessage(plugin.messages().prefixed("arena.setradius-invalid",
                    "lowest", String.valueOf(ArenaDefinition.MIN_RADIUS),
                    "highest", String.valueOf(ArenaDefinition.MAX_RADIUS)));
            return;
        }
        arena.applyDefinition(arena.settings().withRadius(value));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.setradius", "arena_id", arena.id(),
                "radius", String.valueOf(value)));
    }

    private Integer parseCount(CommandSender sender, String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            sender.sendMessage(plugin.messages().prefixed("arena.setmin-invalid",
                    "lowest", String.valueOf(ArenaDefinition.MIN_PLAYERS_LIMIT),
                    "highest", String.valueOf(ArenaDefinition.MAX_PLAYERS_LIMIT)));
            return null;
        }
    }

    /**
     * {@code /mr save <id>}: validates, generates the platform if needed and enables the arena.
     *
     * <p>The arena is never left half enabled: either every validation passes and the arena becomes
     * available, or nothing changes and the administrator gets every reason it failed.</p>
     */
    private void save(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = arena(sender, args);
        if (arena == null) {
            return;
        }
        if (arena.state() == ArenaState.INGAME || arena.state() == ArenaState.ENDING
                || arena.state() == ArenaState.RESTARTING) {
            sender.sendMessage(plugin.messages().prefixed("arena.save-busy", "arena_id", arena.id()));
            return;
        }
        Arena.ActivationResult result = arena.activate();
        if (result.ok()) {
            arena.applyDefinition(arena.settings().withEnabled(true));
            plugin.arenas().saveArenas();
            sender.sendMessage(plugin.messages().prefixed("arena.saved",
                    "arena_id", arena.id(),
                    "state", arena.state().name(),
                    "radius", String.valueOf(arena.radius())));
            return;
        }
        arena.setEnabled(false);
        arena.applyDefinition(arena.settings().withEnabled(false));
        plugin.arenas().saveArenas();
        sender.sendMessage(plugin.messages().prefixed("arena.save-failed", "arena_id", arena.id()));
        if (!result.problems().isEmpty()) {
            for (String problem : result.problems()) {
                sender.sendMessage(plugin.messages().prefixed("arena.save-failed-reason",
                        "reason", problem));
            }
        }
        for (String conflict : result.conflicts()) {
            sender.sendMessage(plugin.messages().prefixed("arena.save-failed-reason",
                    "reason", conflict));
        }
    }

    private void list(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        List<ArenaSnapshot> snapshots = plugin.arenas().snapshots();
        sender.sendMessage(plugin.messages().component("arena.list.header",
                "count", String.valueOf(snapshots.size())));
        if (snapshots.isEmpty()) {
            sender.sendMessage(plugin.messages().component("arena.list.empty"));
            sender.sendMessage(plugin.messages().component("arena.list.footer"));
            return;
        }
        for (ArenaSnapshot snapshot : snapshots) {
            sender.sendMessage(plugin.messages().component("arena.list.line",
                    "arena_id", snapshot.id(),
                    "arena", snapshot.displayName(),
                    "state", stateLabel(snapshot.state()),
                    "players", String.valueOf(snapshot.players()),
                    "max_players", String.valueOf(snapshot.maxPlayers()),
                    "world", snapshot.world().isBlank() ? "?" : snapshot.world(),
                    "available", snapshot.acceptsPlayers()
                            ? plugin.messages().raw("arena.list.available")
                            : plugin.messages().raw("arena.list.unavailable")));
        }
        sender.sendMessage(plugin.messages().component("arena.list.footer"));
    }

    /** Colourised state name for listings. */
    private String stateLabel(ArenaState state) {
        return plugin.messages().raw("arena.state." + state.name().toLowerCase(Locale.ROOT));
    }

    private void reload(CommandSender sender) {
        if (!requireAdmin(sender, "reload")) {
            return;
        }
        plugin.reloadEverything();
        int enabled = 0;
        for (Arena arena : plugin.arenas().arenas()) {
            if (arena.isEnabled()) {
                enabled++;
            }
        }
        sender.sendMessage(plugin.messages().prefixed("arena.reload-ok",
                "count", String.valueOf(enabled),
                "skipped", String.valueOf(0)));
        sender.sendMessage(plugin.messages().prefixed("admin.reload-ok"));
    }

    // ------------------------------------------------------------------ per-arena match control

    private void start(CommandSender sender, String[] args, boolean forced) {
        if (!requireAdmin(sender, forced ? "forcestart" : "start")) {
            return;
        }
        Arena arena = resolveSingleArena(sender, args);
        if (arena == null) {
            return;
        }
        boolean started = forced ? arena.game().forceStart(sender) : arena.game().start(sender);
        if (started) {
            sender.sendMessage(plugin.messages().prefixed(forced ? "admin.force-started"
                    : "admin.started", "current", String.valueOf(arena.playerCount()),
                    "min", String.valueOf(arena.minPlayers())));
        }
    }

    private void stop(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "stop")) {
            return;
        }
        Arena arena = resolveSingleArena(sender, args);
        if (arena == null) {
            return;
        }
        arena.game().stopAndRelease("match.cancelled");
        sender.sendMessage(plugin.messages().prefixed("admin.stopped"));
    }

    /**
     * Resolves the arena a match-control command refers to: the named one, or the sender's own arena
     * when no id is given (so {@code /mr stop} keeps working for a single-arena setup).
     */
    private Arena resolveSingleArena(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            return arena(sender, args);
        }
        if (sender instanceof Player player) {
            Arena own = plugin.arenas().arenaOf(player).orElse(null);
            if (own != null) {
                return own;
            }
        }
        List<Arena> enabled = new ArrayList<>();
        for (Arena arena : plugin.arenas().arenas()) {
            if (arena.isEnabled()) {
                enabled.add(arena);
            }
        }
        if (enabled.size() == 1) {
            return enabled.get(0);
        }
        if (enabled.isEmpty()) {
            sender.sendMessage(plugin.messages().prefixed("arena.join.none-configured"));
            return null;
        }
        sender.sendMessage(plugin.messages().prefixed("admin.unknown-subcommand", "arg",
                "<" + args[0] + "> <arena-id>"));
        sender.sendMessage(plugin.messages().prefixed("arena.manager-hint"));
        return null;
    }

    // ------------------------------------------------------------------ diagnostics

    private void info(CommandSender sender, String[] args) {
        List<ArenaSnapshot> snapshots = plugin.arenas().snapshots();
        if (args.length >= 2) {
            String id = ArenaIds.normalise(args[1]);
            ArenaSnapshot snapshot = plugin.arenas().snapshotOf(id).orElse(null);
            if (snapshot == null) {
                sender.sendMessage(plugin.messages().prefixed("arena.join.unknown", "arena_id", id));
                return;
            }
            snapshots = List.of(snapshot);
        }
        sender.sendMessage(plugin.messages().component("info.header"));
        for (ArenaSnapshot snapshot : snapshots) {
            sender.sendMessage(Text.of("&f" + snapshot.summary()));
            Arena arena = plugin.arenas().arena(snapshot.id()).orElse(null);
            if (arena == null) {
                continue;
            }
            sender.sendMessage(Text.of("&8  round &7" + (arena.game().session() == null ? "0"
                    : arena.game().session().round())
                    + " &8alive &7" + (arena.game().session() == null ? "0"
                    : arena.game().session().livingCount())
                    + " &8radius &7" + String.format(Locale.ROOT, "%.0f", arena.platform().currentRadius())
                    + " &8clones &7" + arena.clones().cloneCount()
                    + " &8entities &7" + arena.ownedEntityCount()));
            sender.sendMessage(Text.of("&8  renderer &7" + arena.clones().rendererName()
                    + " &8journal &7" + arena.platform().journalSize()
                    + " &8queued &7" + arena.game().queue().size()
                    + " &8tasks &7" + arena.game().scheduledTasks()));
            if (sender.hasPermission("maceroulette.admin")) {
                for (String line : arena.clones().skinReport()) {
                    sender.sendMessage(Text.of("&8    " + line));
                }
            }
        }
        sender.sendMessage(Text.of("&8main lobby: &7"
                + (plugin.arenas().hasMainLobby() ? plugin.arenas().mainLobbyPoint().toString()
                        : "not configured")));
        sender.sendMessage(plugin.messages().component("info.footer"));
    }

    private void skinDiag(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "skindiag")) {
            return;
        }
        sender.sendMessage(plugin.messages().component("info.header"));
        sender.sendMessage(Text.of("&eHow a client paints a player:"));
        sender.sendMessage(Text.of("&7  signed textures on the profile &8-> &7the real skin"));
        sender.sendMessage(Text.of("&7  no textures at all &8-> &7the client's own default for that UUID"));
        for (Arena arena : plugin.arenas().arenas()) {
            sender.sendMessage(Text.of("&farena " + arena.id() + ": "
                    + arena.clones().rendererStatus()));
            for (String line : arena.clones().skinReport()) {
                sender.sendMessage(Text.of("&8  " + line));
            }
        }
    }

    /**
     * {@code /mr setup}: legacy convenience that builds every enabled arena's platform and the lobby.
     */
    private void setup(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        for (Arena arena : plugin.arenas().arenas()) {
            if (!arena.isEnabled()) {
                continue;
            }
            if (arena.state().isInMatch()) {
                sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
                continue;
            }
            if (arena.platform().build(arena.radius())) {
                sender.sendMessage(plugin.messages().prefixed("admin.arena-built",
                        "radius", String.format(Locale.ROOT, "%.0f", arena.radius())));
            }
        }
        if (plugin.config().buildLobby) {
            if (plugin.lobby().build()) {
                sender.sendMessage(plugin.messages().prefixed("admin.lobby-built"));
                plugin.arenas().saveArenas();
            }
        }
        if (sender instanceof Player player) {
            Location lobby = plugin.arenas().mainLobbyLocation();
            if (lobby != null) {
                plugin.getServer().getWorld(lobby.getWorld().getName())
                        .setSpawnLocation(lobby.getBlockX(), lobby.getBlockY(), lobby.getBlockZ());
                player.sendMessage(plugin.messages().prefixed("arena.mainlobby-set",
                        "world", lobby.getWorld().getName(),
                        "x", String.valueOf(lobby.getBlockX()),
                        "y", String.valueOf(lobby.getBlockY()),
                        "z", String.valueOf(lobby.getBlockZ())));
            }
        }
    }

    private void buildArena(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = resolveSingleArena(sender, args);
        if (arena == null) {
            return;
        }
        if (arena.state().isInMatch()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        if (arena.platform().build(arena.radius())) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-built",
                    "radius", String.format(Locale.ROOT, "%.0f", arena.radius())));
        } else {
            sender.sendMessage(plugin.messages().prefixed("arena.need-world", "arena_id", arena.id(),
                    "world", arena.worldName()));
        }
    }

    private void resetArena(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        Arena arena = resolveSingleArena(sender, args);
        if (arena == null) {
            return;
        }
        if (arena.state().isInMatch()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        arena.platform().restore();
        sender.sendMessage(plugin.messages().prefixed("admin.arena-reset"));
    }

    private void buildLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (!plugin.config().buildLobby) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-disabled"));
            return;
        }
        if (plugin.lobby().build()) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-built"));
        } else {
            sender.sendMessage(plugin.messages().prefixed("error.no-world",
                    "world", plugin.config().lobbyWorld));
        }
    }

    private void removeLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        plugin.lobby().remove();
        sender.sendMessage(plugin.messages().prefixed("admin.arena-reset"));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(plugin.messages().component("admin.usage"));
        sender.sendMessage(Text.of("&7Player: &f" + String.join(", ", PLAYER_SUBCOMMANDS)
                + " &8(/mr gui = /mr menu)"));
        if (sender.hasPermission("maceroulette.admin")) {
            sender.sendMessage(Text.of("&7Arena: &f" + String.join(", ", ARENA_SUBCOMMANDS)));
            sender.sendMessage(Text.of("&7Admin: &f" + String.join(", ", ADMIN_SUBCOMMANDS)));
            sender.sendMessage(Text.of("&7Arena ids: &f"
                    + (plugin.arenas().size() == 0 ? "none yet" : String.join(", ",
                            plugin.arenas().arenaIds()))));
            sender.sendMessage(Text.of("&7Arena schema: &f" + ArenaStore.KEY_ARENAS + ".* in arenas.yml"
                    + " &8(/mr list, /mr reload)"));
        }
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 0) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            List<String> options = new ArrayList<>(PLAYER_SUBCOMMANDS);
            if (sender.hasPermission("maceroulette.admin")) {
                options.addAll(ARENA_SUBCOMMANDS);
                options.addAll(ADMIN_SUBCOMMANDS);
                options.add("gui");
            }
            return filter(options, prefix);
        }
        String sub = prefix;
        if (args.length == 2) {
            List<String> ids = plugin.arenas().arenaIds();
            if (sub.equals("join")) {
                List<String> options = new ArrayList<>(ids);
                options.removeIf(id -> !plugin.arenas().arena(id)
                        .map(Arena::isEnabled).orElse(false));
                return filter(options, args[1].toLowerCase(Locale.ROOT));
            }
            if (ARENA_SUBCOMMANDS.contains(sub) && !sub.equals("create")) {
                return filter(ids, args[1].toLowerCase(Locale.ROOT));
            }
            if (sub.equals("buildarena") || sub.equals("resetarena") || sub.equals("stop")
                    || sub.equals("start") || sub.equals("forcestart") || sub.equals("fs")
                    || sub.equals("info") || sub.equals("skindiag")) {
                return filter(ids, args[1].toLowerCase(Locale.ROOT));
            }
            return List.of();
        }
        if (args.length == 3 && (sub.equals("setmin") || sub.equals("setmax") || sub.equals("setradius"))) {
            String id = ArenaIds.normalise(args[1]);
            Arena arena = plugin.arenas().arena(id).orElse(null);
            List<String> values = new ArrayList<>();
            if (sub.equals("setradius")) {
                values.add(String.valueOf(ArenaDefinition.MIN_RADIUS));
                values.add(String.valueOf(ArenaDefinition.MAX_RADIUS));
            } else if (arena != null) {
                if (sub.equals("setmin")) {
                    for (int i = ArenaDefinition.MIN_PLAYERS_LIMIT; i <= arena.maxPlayers(); i++) {
                        values.add(String.valueOf(i));
                    }
                } else {
                    for (int i = arena.minPlayers(); i <= ArenaDefinition.MAX_PLAYERS_LIMIT; i++) {
                        values.add(String.valueOf(i));
                    }
                }
            }
            return filter(values, args[2].toLowerCase(Locale.ROOT));
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(option);
            }
        }
        return out;
    }

    /** Exposed for tests: allowed states for /swap. */
    public static boolean swapAllowed(GameState state) {
        return state.isSwapAllowed();
    }
}
