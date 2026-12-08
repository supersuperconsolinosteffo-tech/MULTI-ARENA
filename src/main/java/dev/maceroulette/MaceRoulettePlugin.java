package dev.maceroulette;

import dev.maceroulette.command.ArenaMenu;
import dev.maceroulette.command.MaceRouletteCommand;
import dev.maceroulette.command.SwapCommand;
import dev.maceroulette.config.ConfigManager;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.game.Arena;
import dev.maceroulette.game.ArenaManager;
import dev.maceroulette.game.GameManager;
import dev.maceroulette.game.ItemFactory;
import dev.maceroulette.game.LobbyManager;
import dev.maceroulette.game.PlayerStateManager;
import dev.maceroulette.listener.ConnectionListener;
import dev.maceroulette.listener.MatchListener;
import dev.maceroulette.listener.MovementListener;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Mace Roulette - a mirrored-clone mace elimination minigame.
 *
 * <p><b>Multi-arena design.</b> There is exactly one plugin instance, one JVM and one Paper backend.
 * Every match lives in its own {@link Arena} (see {@code dev.maceroulette.game.Arena}), created and
 * registered by {@link ArenaManager}. This class only wires the stateless services - configuration,
 * messages, the item factory, the player state snapshots and the lobby generator - and holds the single
 * safety tick that iterates the arenas; it deliberately owns no match state of its own.</p>
 *
 * <p>Target: Paper 1.21.1+ / Java 21. No client mods, no required dependencies.</p>
 */
public final class MaceRoulettePlugin extends JavaPlugin {

    private static java.io.File dataFolder;

    private ConfigManager configManager;
    private Messages messages;
    private PlayerStateManager playerStates;
    private ItemFactory items;
    private ArenaManager arenas;
    private LobbyManager lobby;
    private ArenaMenu menu;

    @Override
    public void onEnable() {
        dataFolder = getDataFolder();
        getLogger().info("Starting Mace Roulette " + getPluginMeta().getVersion()
                + " (single-server multi-arena, Paper 1.21.1+ / Java 21)");

        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();

        configManager = new ConfigManager(this);
        ConfigModel config = configManager.load();

        playerStates = new PlayerStateManager(getLogger());
        items = new ItemFactory(this);
        lobby = new LobbyManager(this);
        lobby.prepare();

        arenas = new ArenaManager(this);
        menu = new ArenaMenu(this);

        getServer().getPluginManager().registerEvents(new MatchListener(this), this);
        getServer().getPluginManager().registerEvents(new MovementListener(this), this);
        getServer().getPluginManager().registerEvents(new ConnectionListener(this), this);
        getServer().getPluginManager().registerEvents(menu, this);

        registerCommand("maceroulette", new MaceRouletteCommand(this));
        registerCommand("swap", new SwapCommand(this));

        // Load the arenas after the listeners exist, so an arena that is enabled on startup can
        // already rely on event routing being in place.
        arenas.load();

        // One safety tick for every arena: void checks, the attack-timer backstop, the boss bar, the
        // swap indicator and the movement-freeze sweep. Disabled and empty arenas cost nothing.
        getServer().getScheduler().runTaskTimer(this, this::safetyTick, 10L, 10L);

        logStartupSummary();
    }

    /** Runs the per-arena safety work; each arena is independent and cheap when idle. */
    private void safetyTick() {
        for (Arena arena : arenas.arenas()) {
            try {
                GameManager game = arena.game();
                if (game != null && game.isInMatch()) {
                    game.tick();
                }
                arena.freeze().verify();
            } catch (RuntimeException ex) {
                // One broken arena must never stop the others from being ticked.
                getLogger().log(java.util.logging.Level.WARNING,
                        "[arena:" + arena.id() + "] safety tick failed", ex);
            }
        }
    }

    private void registerCommand(String name, Object executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("Command '" + name + "' is missing from plugin.yml!");
            return;
        }
        command.setExecutor((org.bukkit.command.CommandExecutor) executor);
        if (executor instanceof org.bukkit.command.TabCompleter completer) {
            command.setTabCompleter(completer);
        }
    }

    private void logStartupSummary() {
        if (arenas.size() == 0) {
            getLogger().info("Arenas: none configured yet - create one with /mr create <id>, configure it"
                    + " with /mr setcenter, /mr setlobby and /mr save <id>.");
        } else {
            getLogger().info("Arenas: " + arenas.size() + " configured");
            for (String line : arenas.describe()) {
                getLogger().info("  " + line);
            }
        }
        if (arenas.hasMainLobby()) {
            getLogger().info("Main lobby: " + arenas.mainLobbyPoint());
        } else {
            getLogger().warning("Main lobby: NOT configured - players return to their previous position"
                    + " when they leave an arena. Set it with /mr setmainlobby.");
        }
        getLogger().info("Lobby plaza: " + (lobby.isBuilt() ? "[generated]" : "[not generated]"));
        getLogger().info("Players per arena: default " + config().arenaMinPlayers + "-"
                + config().arenaMaxPlayers + ", radius " + config().arenaRadius
                + ", swaps " + (config().swapEnabled ? "enabled" : "disabled"));
        if (arenas.size() > 0) {
            getLogger().info("Clone skins: source order = skin plugin API (SkinsRestorer) > live GameProfile"
                    + " > player profile");
        }
    }

    /**
     * Reloads {@code config.yml}, {@code messages.yml} and {@code arenas.yml}.
     *
     * <p>Arena instances that are running a match keep their runtime object: the new configuration is
     * stored and applied when the arena is free, because replacing a live match (and orphaning its
     * clones, tasks and journal) would be worse than delaying the change.</p>
     */
    public void reloadEverything() {
        messages.load();
        ConfigModel config = configManager.load();
        ArenaManager.ReloadSummary summary = arenas.reload();
        for (String skipped : summary.skippedIds()) {
            getLogger().info("[arenas] Arena '" + skipped + "' is busy - new configuration deferred.");
        }
        logStartupSummary();
        if (config == null) {
            getLogger().warning("[config] Reload produced no configuration model.");
        }
    }

    @Override
    public void onDisable() {
        if (arenas != null) {
            try {
                arenas.shutdown("arena.shutdown-notice");
            } catch (RuntimeException ex) {
                getLogger().log(java.util.logging.Level.WARNING,
                        "[arenas] shutdown failed", ex);
            }
        }
        if (playerStates != null) {
            playerStates.forgetAll();
        }
        getLogger().info("Mace Roulette disabled - every arena's world and players restored.");
    }

    // ------------------------------------------------------------------ accessors

    /** Data folder, exposed statically for the per-arena journal paths. */
    public static java.io.File dataFolder() {
        return dataFolder;
    }

    public ConfigModel config() {
        return configManager.model();
    }

    public ConfigManager configManager() {
        return configManager;
    }

    public Messages messages() {
        return messages;
    }

    public PlayerStateManager playerStates() {
        return playerStates;
    }

    public ItemFactory items() {
        return items;
    }

    public ArenaManager arenas() {
        return arenas;
    }

    public LobbyManager lobby() {
        return lobby;
    }

    public ArenaMenu menu() {
        return menu;
    }
}
