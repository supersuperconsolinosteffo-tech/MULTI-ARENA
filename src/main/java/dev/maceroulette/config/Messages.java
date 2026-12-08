package dev.maceroulette.config;

import dev.maceroulette.util.Text;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Every player facing string is configurable through {@code messages.yml}.
 * Missing keys fall back to the bundled defaults instead of showing "null".
 */
public final class Messages {

    /**
     * Version of the message *templates* shipped in the jar.
     *
     * <p>Increased whenever a bundled default changes its meaning, so an existing
     * {@code plugins/MaceRoulette/messages.yml} that was written by an older release can be migrated
     * instead of silently keeping the old text forever. This is not cosmetic: 1.2.1 shipped
     * {@code queue.waiting = "... ({current}/{min})"}, which made the action bar read
     * {@code Waiting for players (1/4)} while the chat line (which always used {@code {max}}) read
     * {@code (1/8)}. Upgrading the jar never rewrote that file, so the contradiction survived the
     * 1.2.2 fix on every server that had already been started once.</p>
     */
    private static final int TEMPLATE_VERSION = 2;

    /** Key that stores {@link #TEMPLATE_VERSION} inside messages.yml. */
    private static final String VERSION_KEY = "messages-version";

    private static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("prefix", "&8[&b&lMACE&f&lROULETTE&8] &7");
        DEFAULTS.put("join.success", "&aYou joined the queue &7({current}/{max})&a.");
        DEFAULTS.put("join.full", "&cThe queue is full.");
        DEFAULTS.put("join.running", "&cA match is already running - wait for the next one.");
        DEFAULTS.put("join.eliminated", "&cYou were eliminated in the current match.");
        DEFAULTS.put("join.already", "&eYou are already in the queue.");
        DEFAULTS.put("leave.success", "&eYou left the queue.");
        DEFAULTS.put("leave.not-in", "&cYou are not in the queue.");
        DEFAULTS.put("leave.running", "&cYou cannot leave while the match is running.");
        DEFAULTS.put("queue.waiting", "&7Waiting for players &8(&f{current}/{max}&8)");
        DEFAULTS.put("countdown.start", "&bMatch starting in &f{seconds}s &7- &f{current}&7 players ready.");
        DEFAULTS.put("countdown.tick", "&7Starting in &f{seconds}&7...");
        DEFAULTS.put("countdown.cancelled", "&cNot enough players - countdown cancelled.");
        DEFAULTS.put("match.start", "&b&lMACE ROULETTE &8- &f{players} players&7. One mace. One chance.");
        DEFAULTS.put("round.title", "&b&lROUND {round}");
        DEFAULTS.put("round.subtitle", "&7Arena radius &f{radius}");
        DEFAULTS.put("round.choosing", "&e&lTHE MACE IS CHOOSING...");
        DEFAULTS.put("round.chosen", "&eTHE MACE HAS CHOSEN &f&l{player}&e!");
        DEFAULTS.put("round.chosen-self-title", "&e&lTHE MACE HAS CHOSEN YOU");
        DEFAULTS.put("round.chosen-self-subtitle", "&7One strike. Make it count.");
        DEFAULTS.put("round.delivered", "&a&lYOU HAVE THE MACE");
        DEFAULTS.put("round.delivered-others", "&7The mace is in &f{player}&7's hands.");
        DEFAULTS.put("round.attack-begins", "&cStrike now! &7One attempt only.");
        DEFAULTS.put("round.timeout", "&7The attempt expired - &cTHE ATTACK FAILED");
        DEFAULTS.put("round.hit-clone", "&7That was a mirror image - &cTHE ATTACK FAILED");
        DEFAULTS.put("round.failed", "&cTHE ATTACK FAILED");
        DEFAULTS.put("round.failed-generic", "&7The mace returned to the center of the arena.");
        DEFAULTS.put("round.success", "&f{victim} &7was eliminated by the &cMace&7!");
        DEFAULTS.put("round.interference", "&cOnly the chosen player may fight this round.");
        DEFAULTS.put("round.wrong-item", "&cThe Mace is your only weapon this round.");
        DEFAULTS.put("round.drop-denied", "&cYou cannot drop the mace - the attempt is spent.");
        DEFAULTS.put("item.swap.drop-denied", "&cYou cannot drop the swap - it belongs to the match.");
        DEFAULTS.put("round.wind-charge", "&bWind charge spent. &7The mace is still yours.");
        DEFAULTS.put("round.needs-smash", "&7A flat hit does nothing - &ejump and &f&lSMASH &eonto them.");
        DEFAULTS.put("round.revived", "&7You were put back on your feet - &conly a mace smash eliminates&7.");
        DEFAULTS.put("swap.used", "&d&lSWAP! &7You exchanged places with your mirror image.");
        DEFAULTS.put("swap.already", "&cYou already used your swap this match.");
        DEFAULTS.put("swap.denied-state", "&cYou cannot swap right now.");
        DEFAULTS.put("swap.eliminated", "&cEliminated players cannot swap.");
        DEFAULTS.put("swap.not-participant", "&cYou are not in the active match.");
        DEFAULTS.put("swap.disabled", "&cSwaps are disabled on this server.");
        DEFAULTS.put("swap.too-close", "&eYou are standing at the arena center - there is no mirror to swap with.");
        DEFAULTS.put("swap.ready", "&5SWAP: &aREADY");
        DEFAULTS.put("swap.used-bar", "&5SWAP: &cUSED");
        DEFAULTS.put("eliminated.broadcast", "&c{player} &7was eliminated. &f{remaining} &7remain.");
        DEFAULTS.put("eliminated.title", "&c&lELIMINATED");
        DEFAULTS.put("eliminated.subtitle", "&7You are now spectating.");
        DEFAULTS.put("eliminated.hint", "&7Stay in spectator mode - you return to the lobby when the match ends.");
        DEFAULTS.put("spectator.hint", "&7You are spectating. You return to the lobby when the match ends.");
        DEFAULTS.put("arena.shrinking", "&bThe arena is shrinking...");
        DEFAULTS.put("arena.shrunk", "&bArena radius: &f{radius}");
        DEFAULTS.put("arena.min-radius", "&bThe arena reached its minimum size.");
        DEFAULTS.put("win.title", "&6&lVICTORY");
        DEFAULTS.put("win.subtitle", "&f{player} &7wins!");
        DEFAULTS.put("win.broadcast", "&6&l{player} WINS MACE ROULETTE!");
        DEFAULTS.put("win.you", "&6You won Mace Roulette!");
        DEFAULTS.put("match.end", "&7Returning to the lobby...");
        DEFAULTS.put("match.cancelled", "&cThe match was cancelled.");
        DEFAULTS.put("match.aborted", "&cThe match ended unexpectedly and was cleaned up.");
        DEFAULTS.put("match.forced-start", "&eForced start: &f{current} &eplayer(s) &7(the usual minimum is {min})&e.");
        DEFAULTS.put("error.generic", "&cSomething went wrong - see the server console.");
        DEFAULTS.put("error.no-world", "&cWorld &f{world} &cis not loaded.");
        DEFAULTS.put("admin.no-permission", "&cYou do not have permission to do that.");
        DEFAULTS.put("admin.players-not-enough", "&cAt least &f{min} &cplayers are required to start (now: &f{current}&c).");
        DEFAULTS.put("admin.started", "&aMatch started.");
        DEFAULTS.put("admin.force-started", "&aMatch force-started with &f{current}&a player(s) &7(match.min-players is {min})&a.");
        DEFAULTS.put("admin.force-needs-two", "&cA match needs at least &f{min} &cplayers - there is nobody to eliminate otherwise.");
        DEFAULTS.put("admin.no-players", "&cNobody is queued. Players must &f/maceroulette join&c first.");
        DEFAULTS.put("admin.too-many-players", "&cToo many players queued (&f{current}&c, maximum &f{max}&c).");
        DEFAULTS.put("admin.stopped", "&cMatch stopped and cleaned up.");
        DEFAULTS.put("admin.reload-ok", "&aConfiguration and messages reloaded.");
        DEFAULTS.put("admin.setlobby", "&aLobby location set to your position.");
        DEFAULTS.put("admin.setcenter", "&aArena center set to &f{x}, {y}, {z}&a (world &f{world}&a).");
        DEFAULTS.put("admin.arena-built", "&aArena generated with radius &f{radius}&a.");
        DEFAULTS.put("admin.arena-reset", "&aArena restored to its original state.");
        DEFAULTS.put("admin.lobby-built", "&aLobby generated at the configured location.");
        DEFAULTS.put("admin.lobby-disabled", "&eLobby generation is disabled (lobby.build: false in config.yml).");
        DEFAULTS.put("admin.setup", "&aSetup complete: arena and lobby generated.");
        DEFAULTS.put("admin.setup-busy", "&cCannot do that while a match is running.");
        DEFAULTS.put("admin.no-arena", "&cArena is not built yet - run &f/maceroulette setup&c.");
        DEFAULTS.put("info.header", "&8&m-----&r &b&lMACE ROULETTE &8&m-----");
        DEFAULTS.put("info.lines", "&7State: &f{state}|&7Queue: &f{queue}|&7Alive: &f{alive}|&7Round: &f{round}|&7Arena radius: &f{radius}|&7Clones: &f{clones}|&7Center: &f{x}, {y}, {z} ({world})|&7Lobby: &f{lx}, {ly}, {lz} ({lworld})");
        DEFAULTS.put("info.footer", "&8&m---------------------------");
        DEFAULTS.put("bossbar.generic", "&b&lMACE ROULETTE &8- &7Round &f{round} &8- &7Alive &f{alive} &8- &7{phase}");
        DEFAULTS.put("bossbar.waiting", "Waiting for players ({current}/{max})");
        DEFAULTS.put("bossbar.countdown", "Starting in {seconds}s");
        DEFAULTS.put("bossbar.attack", "{player} holds the Mace");
        DEFAULTS.put("bossbar.transition", "Next round...");
        DEFAULTS.put("item.mace.name", "&c&lMACE OF FATE");
        DEFAULTS.put("item.mace.lore", "&7One strike.|&7One elimination.|&8The mace chose you.");
        DEFAULTS.put("item.wind.name", "&b&lWIND CHARGE");
        DEFAULTS.put("item.wind.lore", "&7Leap into the air.|&8One use only.");
        DEFAULTS.put("item.swap.name", "&d&lCLONE SWAP");
        DEFAULTS.put("item.swap.lore", "&7Right-click to trade places with your mirror.|&7Your clone takes your old spot.|&8One use per match.");
        DEFAULTS.put("item.compass.name", "&a&lJOIN MACE ROULETTE");
        DEFAULTS.put("item.compass.lore", "&7Right-click to join the queue.");
        DEFAULTS.put("lobby.joined-via-compass", "&aJoining the queue...");
        DEFAULTS.put("sign.lobby-1", "&b&lMACE ROULETTE");
        DEFAULTS.put("sign.lobby-2", "&7/maceroulette join");
        DEFAULTS.put("sign.rules-1", "&eONE MACE");
        DEFAULTS.put("sign.rules-2", "&7Only the chosen");
        DEFAULTS.put("sign.rules-3", "&7player may strike.");
        DEFAULTS.put("sign.swap-1", "&dONE SWAP");
        DEFAULTS.put("sign.swap-2", "&7/swap once");
        DEFAULTS.put("sign.swap-3", "&7per match.");
        DEFAULTS.put("sign.clone-1", "&7Mirrors follow");
        DEFAULTS.put("sign.clone-2", "&7their player.");
        DEFAULTS.put("admin.usage", "&7Usage: &f/maceroulette &7<join|leave|menu|start|forcestart|stop|reload|setcenter|setlobby|setup|buildarena|resetarena|buildlobby|info>");
        DEFAULTS.put("admin.unknown-subcommand", "&cUnknown subcommand &f{arg}&c.");

        // ---- multi-arena ----------------------------------------------------------------
        DEFAULTS.put("arena.join.success", "&aYou joined &f{arena}&a &7({current}/{max} players)&a.");
        DEFAULTS.put("arena.join.already", "&eYou are already in arena &f{arena}&e.");
        DEFAULTS.put("arena.join.other", "&cYou are already in arena &f{arena}&c - leave it first.");
        DEFAULTS.put("arena.join.unknown", "&cThere is no arena called &f{arena_id}&c.");
        DEFAULTS.put("arena.join.disabled", "&cArena &f{arena}&c is not available.");
        DEFAULTS.put("arena.join.full", "&cArena &f{arena}&c is full &7({current}/{max})&c.");
        DEFAULTS.put("arena.join.unavailable", "&cArena &f{arena}&c cannot be joined right now &7({state})&c.");
        DEFAULTS.put("arena.join.none", "&cNo arena is available right now - try again in a moment.");
        DEFAULTS.put("arena.join.none-configured", "&cNo arena is configured yet. An administrator must run &f/mr create <id>&c.");
        DEFAULTS.put("arena.join.waiting-lobby", "&7You joined the waiting lobby of &f{arena}&7 - the match starts automatically.");
        DEFAULTS.put("arena.leave.done", "&aYou left &f{arena}&a and returned to the main lobby.");
        DEFAULTS.put("arena.leave.eliminated", "&cYou were eliminated - you leave the arena when the match ends.");
        DEFAULTS.put("arena.leave.none", "&eYou are not in an arena.");
        DEFAULTS.put("arena.leave.main-lobby-missing", "&eYou left &f{arena}&e, but no main lobby is configured - your previous position was restored.");
        DEFAULTS.put("arena.full-message", "&cThere is no free arena right now - try again soon.");
        DEFAULTS.put("arena.state.waiting", "&aWAITING");
        DEFAULTS.put("arena.state.starting", "&eSTARTING");
        DEFAULTS.put("arena.state.ingame", "&cINGAME");
        DEFAULTS.put("arena.state.ending", "&cENDING");
        DEFAULTS.put("arena.state.restarting", "&6RESTARTING");
        DEFAULTS.put("arena.state.disabled", "&8DISABLED");
        DEFAULTS.put("arena.list.header", "&8&m------------&r &bMace Roulette arenas &7({count}) &8&m------------");
        DEFAULTS.put("arena.list.line", "&f{arena_id} &7- &f{arena} &8| &7{state} &8| &f{players}&7/{max_players} &8| &7{world} &8| &7{available}");
        DEFAULTS.put("arena.list.available", "&ajoinnable");
        DEFAULTS.put("arena.list.unavailable", "&cnot joinable");
        DEFAULTS.put("arena.list.empty", "&7No arena is configured yet - create one with &f/mr create <id>&7.");
        DEFAULTS.put("arena.list.footer", "&8&m------------------------------------------------");
        DEFAULTS.put("arena.menu.title", "&8Mace Roulette &7- arenas &8({count}) &7[{page}/{pages}]");
        DEFAULTS.put("arena.menu.entry", "&b{arena}");
        DEFAULTS.put("arena.menu.entry-unavailable", "&7{arena}");
        DEFAULTS.put("arena.menu.lore-id", "&7id: &f{arena_id}");
        DEFAULTS.put("arena.menu.lore-state", "&7state: {state}");
        DEFAULTS.put("arena.menu.lore-players", "&7players: &f{players}&7/&f{max_players}");
        DEFAULTS.put("arena.menu.lore-world", "&7world: &f{world}");
        DEFAULTS.put("arena.menu.lore-join", "&aClick to join");
        DEFAULTS.put("arena.menu.lore-full", "&cFull");
        DEFAULTS.put("arena.menu.lore-busy", "&cA match is running");
        DEFAULTS.put("arena.menu.lore-disabled", "&8Not available");
        DEFAULTS.put("arena.menu.click-denied", "&cThat arena cannot be joined right now.");
        DEFAULTS.put("arena.menu.refresh", "&7The arena list was refreshed.");
        DEFAULTS.put("arena.menu.previous", "&7<< previous page &8({page})");
        DEFAULTS.put("arena.menu.next", "&7next page >> &8({page})");
        DEFAULTS.put("arena.menu.info", "&7{count} arenas &8- page &f{page}&7/&f{pages}");
        DEFAULTS.put("arena.created", "&aArena &f{arena_id}&a created &7(disabled - configure it, then &f/mr save {arena_id}&7)&a.");
        DEFAULTS.put("arena.deleted", "&aArena &f{arena_id}&a deleted, its blocks restored and its players returned.");
        DEFAULTS.put("arena.delete-unknown", "&cThere is no arena called &f{arena_id}&c.");
        DEFAULTS.put("arena.exists", "&cAn arena called &f{arena_id}&c already exists.");
        DEFAULTS.put("arena.invalid-id", "&cInvalid arena id &f{arena_id}&c: {reason}");
        DEFAULTS.put("arena.saved", "&aArena &f{arena_id}&a saved and enabled &7({state}, radius {radius})&a.");
        DEFAULTS.put("arena.save-failed", "&cArena &f{arena_id}&c could not be enabled:");
        DEFAULTS.put("arena.save-failed-reason", "&7 - {reason}");
        DEFAULTS.put("arena.save-busy", "&cArena &f{arena_id}&c has a match in progress - stop it before saving.");
        DEFAULTS.put("arena.setcenter", "&aArena &f{arena_id}&a center set to &f{x}, {y}, {z}&a in &f{world}&a.");
        DEFAULTS.put("arena.setlobby", "&aArena &f{arena_id}&a waiting lobby set to &f{x}, {y}, {z}&a in &f{world}&a.");
        DEFAULTS.put("arena.setmin", "&aArena &f{arena_id}&a minimum players: &f{min}&a.");
        DEFAULTS.put("arena.setmax", "&aArena &f{arena_id}&a maximum players: &f{max}&a.");
        DEFAULTS.put("arena.setradius", "&aArena &f{arena_id}&a radius: &f{radius}&a.");
        DEFAULTS.put("arena.setmin-invalid", "&cThe minimum must be between &f{lowest}&c and &f{highest}&c.");
        DEFAULTS.put("arena.setmax-invalid", "&cThe maximum must be between &f{lowest}&c and &f{highest}&c and never below the minimum.");
        DEFAULTS.put("arena.setradius-invalid", "&cThe radius must be between &f{lowest}&c and &f{highest}&c blocks.");
        DEFAULTS.put("arena.setmainlobby", "&aMain lobby set to &f{x}, {y}, {z}&a in &f{world}&a.");
        DEFAULTS.put("arena.mainlobby-none", "&eNo main lobby is configured - players return to the position they had before the arena.");
        DEFAULTS.put("arena.mainlobby-world-missing", "&cThe main lobby world &f{world}&c is not loaded - players will not be teleported there.");
        DEFAULTS.put("arena.mainlobby-set", "&aThe main lobby is configured at &f{world} {x}, {y}, {z}&a.");
        DEFAULTS.put("arena.manager-hint", "&7There is a single manager for every arena: use &f/mr join [id]&7, or &f/mr menu&7 for the list.");
        DEFAULTS.put("arena.reload-ok", "&aArenas reloaded: &f{count}&a enabled, &f{skipped}&a busy arena(s) kept as they were.");
        DEFAULTS.put("arena.reload-busy", "&eArena &f{arena_id}&e has a match in progress - its runtime instance was kept and the new configuration applies once it is free.");
        DEFAULTS.put("arena.reload-removed", "&eArena &f{arena_id}&e was removed from arenas.yml - its match was stopped and its blocks restored.");
        DEFAULTS.put("arena.full-reason", "&7Arena &f{arena}&7 is &f{players}&7/&f{max_players}&7 full.");
        DEFAULTS.put("arena.need-world", "&cThe world of arena &f{arena_id}&c (&f{world}&c) is not loaded.");
        DEFAULTS.put("arena.need-config", "&cArena &f{arena_id}&c is not configured yet:");
        DEFAULTS.put("arena.need-config-line", "&7 - {reason}");
        DEFAULTS.put("arena.conflict", "&cArena &f{arena_id}&c conflicts with another arena:");
        DEFAULTS.put("arena.conflict-line", "&7 - {reason}");
        DEFAULTS.put("arena.not-in-match", "&cYou are not in a match.");
        DEFAULTS.put("arena.console-setter", "&cOnly a player can set a location.");
        DEFAULTS.put("arena.kick-notice", "&cArena &f{arena}&c was closed by an administrator - you are back in the main lobby.");
        DEFAULTS.put("arena.shutdown-notice", "&cThe server is stopping - you are back in the main lobby.");
        DEFAULTS.put("arena.waiting-hint", "&7Waiting for players: &f{players}&7/&f{min}&7 needed.");
        DEFAULTS.put("mainlobby.teleported", "&7Welcome back to the main lobby.");
        DEFAULTS.put("mainlobby.not-configured", "&cNo main lobby is configured yet - an administrator can set one with &f/mr setmainlobby&c.");
        DEFAULTS.put("postgame.title.winner", "&6&lVICTORY");
        DEFAULTS.put("postgame.subtitle.winner", "&7You won in &f{arena}&7.");
        DEFAULTS.put("postgame.title.loser", "&c&lELIMINATED");
        DEFAULTS.put("postgame.subtitle.loser", "&7Match over in &f{arena}&7.");
        DEFAULTS.put("postgame.title.back", "&b&lBACK TO LOBBY");
        DEFAULTS.put("postgame.subtitle.back", "&7Pick your next match whenever you want.");
        DEFAULTS.put("postgame.action-bar", "&7Play Again or Back to Lobby &8- &f{seconds}s");
        DEFAULTS.put("postgame.play-again", "&aYou joined &f{arena}&a - good luck!");
        DEFAULTS.put("postgame.back-to-lobby", "&7You are back in the main lobby.");
        DEFAULTS.put("postgame.no-arena", "&eNo arena has a free slot right now - you are back in the main lobby.");
        DEFAULTS.put("postgame.disabled", "&cThat option is disabled on this server.");
        DEFAULTS.put("postgame.menu-title", "&8Match results");
        DEFAULTS.put("items.no-drop", "&cYou cannot drop that item.");
        DEFAULTS.put("items.no-permission", "&cYou are not allowed to use that item.");
        DEFAULTS.put("stats.menu-title", "&8Your statistics");
        DEFAULTS.put("stats.own-name", "&e&lYour statistics");
        DEFAULTS.put("stats.line.matches", "&7Matches played:");
        DEFAULTS.put("stats.line.wins", "&7Wins:");
        DEFAULTS.put("stats.line.eliminations", "&7Eliminations:");
        DEFAULTS.put("stats.line.deaths", "&7Deaths:");
        DEFAULTS.put("stats.line.win-rate", "&7Win rate:");
        DEFAULTS.put("stats.disabled", "&cStatistics are disabled on this server.");
        DEFAULTS.put("spectator.menu-title", "&8Spectate a participant");
        DEFAULTS.put("spectator.target-lore", "&7Click to teleport.");
        DEFAULTS.put("spectator.not-in-arena", "&cYou are not spectating an arena.");
        DEFAULTS.put("spectator.target-gone", "&cThat player is no longer in this match.");
        DEFAULTS.put("spectator.teleported", "&7Now spectating &f{player}&7.");
        DEFAULTS.put("party.menu-title", "&8Party");
        DEFAULTS.put("party.menu-create", "&a&lCreate a party");
        DEFAULTS.put("party.menu-create-lore", "&7Click to start a party.");
        DEFAULTS.put("party.menu-help", "&e&lParty commands");
        DEFAULTS.put("party.menu-help-lore", "&7/party invite <player>");
        DEFAULTS.put("party.menu-leader", "&6Leader");
        DEFAULTS.put("party.menu-member", "&7Member");
        DEFAULTS.put("party.menu-info", "&eParty");
        DEFAULTS.put("party.disabled", "&cParties are disabled on this server.");
        DEFAULTS.put("party.error", "&cThat party command failed - see the console.");
        DEFAULTS.put("party.unknown-subcommand", "&cUnknown party subcommand: &f{arg}");
        DEFAULTS.put("party.already-in", "&eYou are already in a party.");
        DEFAULTS.put("party.not-in", "&cYou are not in a party.");
        DEFAULTS.put("party.not-leader", "&cOnly the party leader can do that.");
        DEFAULTS.put("party.not-leader-join", "&cOnly the party leader can start a party match.");
        DEFAULTS.put("party.created", "&aParty created. Invite up to &f{max}&a players with &f/party invite <player>&a.");
        DEFAULTS.put("party.usage-invite", "&eUsage: &f/party invite <player>");
        DEFAULTS.put("party.usage-kick", "&eUsage: &f/party kick <player>");
        DEFAULTS.put("party.player-offline", "&c&f{player}&c is not online.");
        DEFAULTS.put("party.invite-self", "&cYou cannot invite yourself.");
        DEFAULTS.put("party.invite-already-member", "&c&f{player}&c is already in a party.");
        DEFAULTS.put("party.invite-sent", "&aInvitation sent to &f{player}&a.");
        DEFAULTS.put("party.invite-received", "&e&f{player}&e invited you to a party &8(&f{size}&7/&f{max}&8)&e.");
        DEFAULTS.put("party.invite-hint", "&7Type &f/party accept&7 to join, or &f/party deny&7 to refuse.");
        DEFAULTS.put("party.invite-duplicate", "&e&f{player}&e already has a pending invitation.");
        DEFAULTS.put("party.invite-failed", "&cCould not invite &f{player}&c.");
        DEFAULTS.put("party.full", "&cThe party is full &8(&f{max}&8)&c.");
        DEFAULTS.put("party.no-invite", "&cYou have no pending party invitation.");
        DEFAULTS.put("party.accepted", "&aYou joined the party.");
        DEFAULTS.put("party.declined", "&7You declined the invitation.");
        DEFAULTS.put("party.member-joined", "&e&f{player}&e joined the party.");
        DEFAULTS.put("party.left", "&7You left the party.");
        DEFAULTS.put("party.leave-failed", "&cYou could not leave the party.");
        DEFAULTS.put("party.disbanded", "&eThe party was disbanded.");
        DEFAULTS.put("party.member-left", "&e&f{player}&e left the party.");
        DEFAULTS.put("party.kick-self", "&cUse &f/party leave&c to leave your own party.");
        DEFAULTS.put("party.not-member", "&c&f{player}&c is not in your party.");
        DEFAULTS.put("party.kicked", "&cYou were removed from the party.");
        DEFAULTS.put("party.kicked-other", "&e&f{player}&e was removed from the party.");
        DEFAULTS.put("party.kick-failed", "&cCould not remove that player.");
        DEFAULTS.put("party.list-header", "&eParty &8(&f{size}&7/&f{max}&8)");
        DEFAULTS.put("party.list-leader", "&6★ &f{player}");
        DEFAULTS.put("party.list-member", "&7 - &f{player}");
        DEFAULTS.put("party.list-invited", "&7Invited: &f{players}");
        DEFAULTS.put("party.join-empty", "&cNo party member is online.");
        DEFAULTS.put("party.join-busy", "&c&f{player}&c is already in a match or an arena.");
        DEFAULTS.put("party.join-no-room", "&cNo arena has &f{size}&c free slots - a party is never split. &7(best room: &f{room}&7)");
        DEFAULTS.put("party.join-no-arena", "&eNo arena is accepting players right now.");
        DEFAULTS.put("party.join-ok", "&aYour party joined &f{arena}&a.");
        DEFAULTS.put("party.join-partial", "&eOnly &f{joined}&e/&f{size}&e members could join - check the console.");
        DEFAULTS.put("party.help", "&e&lParty commands&8: &f/party create&7, &f/party invite <player>&7, &f/party accept&7, &f/party deny&7, &f/party leave&7, &f/party disband&7, &f/party kick <player>&7, &f/party list&7, &f/party join");
        DEFAULTS.put("reconnect.rejoined", "&aYou reconnected to &f{arena}&a - your match is still running.");
        DEFAULTS.put("reconnect.match-finished", "&eThe match finished while you were offline - you are back in the main lobby.");
    }

    private final JavaPlugin plugin;
    private final Logger logger;
    private final Map<String, String> values = new LinkedHashMap<>(DEFAULTS);

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    /** Loads messages.yml, creating it from resources on first use. */
    public void load() {
        values.clear();
        values.putAll(DEFAULTS);
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        // The migration works on the raw text so the owner keeps every comment and the original
        // ordering of the file (a YAML round-trip would rewrite it as nested sections and drop them).
        migrate(file);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        int overridden = 0;
        for (String key : yaml.getKeys(true)) {
            if (yaml.isConfigurationSection(key)) {
                continue;
            }
            Object raw = yaml.get(key);
            if (raw == null) {
                continue;
            }
            if (VERSION_KEY.equals(key)) {
                continue; // file metadata, not a message
            }
            if (!DEFAULTS.containsKey(key)) {
                logger.warning("[messages] Unknown key '" + key + "' in messages.yml (ignored).");
                continue;
            }
            values.put(key, String.valueOf(raw));
            overridden++;
        }
        logger.info("[messages] Loaded " + overridden + " custom message(s) of " + DEFAULTS.size() + " known keys.");
        migrateLoadedValues(file);
        writeMissingKeys(file, yaml);
    }

    /**
     * Brings an existing messages.yml up to {@link #TEMPLATE_VERSION} without touching anything else.
     *
     * <p>Only templates that still match a <em>known broken default</em> are rewritten, the edit is
     * made line by line so the owner keeps every comment and the file's ordering, each change is
     * logged with its before/after text, and the previous file is kept as a {@code .bak}. A file the
     * owner already customised away from that shape is left alone (with a warning when it still
     * looks contradictory).</p>
     */
    private void migrate(File file) {
        List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            logger.warning("[messages] Could not read messages.yml for migration: " + ex.getMessage());
            return;
        }
        int from = readVersion(lines);
        if (from >= TEMPLATE_VERSION) {
            return;
        }
        List<String> changes = new ArrayList<>();
        if (from < 1) {
            // 1.2.2 changed the capacity placeholder from the *minimum* to the *maximum*: with {min}
            // the action bar and the boss bar announced a capacity of match.min-players (4) while the
            // chat line announced match.max-players (8).
            for (String key : List.of("queue.waiting", "bossbar.waiting")) {
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String prefix = key + ":";
                    if (!line.startsWith(prefix)) {
                        continue;
                    }
                    String value = line.substring(prefix.length());
                    if (!value.contains("{min}")) {
                        continue;
                    }
                    if (value.contains("{max}")) {
                        logger.warning("[messages] '" + key + "' uses both {min} and {max}: check that"
                                + " the capacity shown to players is the intended one.");
                        continue;
                    }
                    String migrated = value.replace("{min}", "{max}");
                    lines.set(i, prefix + migrated);
                    changes.add(key + ": " + value.trim() + " -> " + migrated.trim());
                }
            }
        }
        if (!changes.isEmpty()) {
            backup(file, from);
            for (String change : changes) {
                logger.info("[messages] Migrated " + change);
            }
        }
        String versionLine = VERSION_KEY + ": " + TEMPLATE_VERSION;
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(VERSION_KEY + ":")) {
                lines.set(i, versionLine);
                replaced = true;
            }
        }
        if (!replaced) {
            lines.add(versionLine);
        }
        try {
            java.nio.file.Files.write(file.toPath(), lines, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            logger.warning("[messages] Could not write the migrated messages.yml: " + ex.getMessage());
        }
    }

    /** Reads {@code messages-version} from the raw file (0 when the file predates the marker). */
    private int readVersion(List<String> lines) {
        for (String line : lines) {
            if (line.startsWith(VERSION_KEY + ":")) {
                try {
                    return Integer.parseInt(line.substring(VERSION_KEY.length() + 1).trim());
                } catch (NumberFormatException ex) {
                    return 0;
                }
            }
        }
        return 0;
    }

    /** Copies the pre-migration file next to itself so nothing the owner wrote is lost. */
    private void backup(File file, int fromVersion) {
        File backup = new File(file.getParentFile(), file.getName() + ".v" + fromVersion + ".bak");
        try {
            java.nio.file.Files.copy(file.toPath(), backup.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            logger.info("[messages] Previous messages.yml saved as " + backup.getName());
        } catch (IOException ex) {
            logger.warning("[messages] Could not back up messages.yml: " + ex.getMessage());
        }
    }

    /**
     * Second, shape-independent half of the migration: fixes a loaded value that still shows the
     * <em>minimum</em> player count where the <em>maximum</em> capacity belongs.
     *
     * <p>Why this exists. {@link #migrate(File)} edits the raw file line by line and therefore only
     * recognised the <em>flat</em> form ({@code queue.waiting: ...}). But {@link #writeMissingKeys}
     * saves the file through {@code YamlConfiguration}, which rewrites it as <em>nested</em> YAML
     * ({@code queue:} / {@code   waiting: ...}). On any server that had ever been started once, the
     * flat-line scan matched nothing, the migration silently did nothing, and the boss bar and the
     * action bar kept announcing {@code (1/4)} while chat announced {@code (1/8)} - the same bug the
     * 1.2.2 note was written about, surviving in a different file layout.</p>
     *
     * <p>This pass works on the values actually parsed from the file, so it does not care how the
     * YAML is laid out. It only rewrites a template that genuinely uses {@code {min}} for capacity
     * and does not already use {@code {max}}; anything the owner customised differently is left
     * alone, with a warning when it still looks contradictory.</p>
     */
    private void migrateLoadedValues(File file) {
        boolean changed = false;
        for (String key : CAPACITY_KEYS) {
            String value = values.get(key);
            if (value == null || !value.contains("{min}")) {
                continue;
            }
            if (value.contains("{max}")) {
                logger.warning("[messages] '" + key + "' uses both {min} and {max}: check that the"
                        + " capacity shown to players is the intended one.");
                continue;
            }
            String migrated = capacityTemplate(value);
            values.put(key, migrated);
            logger.info("[messages] Fixed " + key + " (showed the minimum, not the capacity): \""
                    + value.trim() + "\" -> \"" + migrated.trim() + "\"");
            changed = true;
        }
        if (changed) {
            persistKeys(file);
        }
    }

    /**
     * Writes the corrected values of the keys that were changed by {@link #migrateLoadedValues()}
     * back to {@code messages.yml}, preserving everything else in the file. A backup is kept.
     */
    private void persistKeys(File file) {
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            for (String key : CAPACITY_KEYS) {
                String value = values.get(key);
                if (value != null && !value.equals(yaml.getString(key))) {
                    yaml.set(key, value);
                }
            }
            backup(file, readVersion(java.nio.file.Files.readAllLines(file.toPath(),
                    java.nio.charset.StandardCharsets.UTF_8)));
            yaml.save(file);
        } catch (IOException | RuntimeException ex) {
            logger.warning("[messages] Could not save the corrected messages.yml: " + ex.getMessage());
        }
    }

    /** Keys whose {@code {max}} placeholder means "lobby capacity" and must never show {min}. */
    private static final List<String> CAPACITY_KEYS = List.of("queue.waiting", "bossbar.waiting");

    /**
     * Rewrites a player-count template that uses {@code {min}} (the minimum to start a match) so it
     * shows {@code {max}} (the lobby capacity) instead. Pure, so the rule is unit-testable without a
     * server: a template that already mentions {@code {max}} is returned unchanged, because the
     * author may legitimately want both numbers.
     */
    public static String capacityTemplate(String template) {
        if (template == null || !template.contains("{min}") || template.contains("{max}")) {
            return template;
        }
        return template.replace("{min}", "{max}");
    }

    /** True when a rendered counter would be showing the start minimum instead of the capacity. */
    public static boolean showsMinimumAsCapacity(String template) {
        return template != null && template.contains("{min}") && !template.contains("{max}");
    }

    /** Adds keys that were introduced in newer versions so the file stays complete. */
    private void writeMissingKeys(File file, YamlConfiguration yaml) {
        boolean changed = false;
        for (Map.Entry<String, String> entry : DEFAULTS.entrySet()) {
            if (!yaml.isSet(entry.getKey())) {
                yaml.set(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        if (changed) {
            try {
                yaml.save(file);
            } catch (IOException ex) {
                logger.warning("[messages] Could not update messages.yml: " + ex.getMessage());
            }
        }
    }

    public String raw(String key) {
        return values.getOrDefault(key, "&c<missing message: " + key + ">");
    }

    /** Applies {placeholders} to a message and prepends the prefix. */
    public Component prefixed(String key, String... placeholders) {
        return Text.of(raw("prefix") + apply(raw(key), placeholders));
    }

    public Component component(String key, String... placeholders) {
        return Text.of(apply(raw(key), placeholders));
    }

    public String text(String key, String... placeholders) {
        return apply(raw(key), placeholders);
    }

    public List<Component> lines(String key) {
        String value = raw(key);
        if (value == null || value.isEmpty()) {
            return List.of();
        }
        return Text.of(List.of(value.split("\\|")));
    }

    /**
     * Replaces placeholders. Pairs are given as name, value, name, value, ...
     *
     * <p>Both spellings are supported so an administrator can use whichever they prefer and both work
     * in every message: the classic <code>{name}</code> form and the <code>%name%</code> form used by
     * the multi-arena messages (<code>%arena%</code>, <code>%arena_id%</code>, <code>%players%</code>,
     * <code>%max_players%</code>, <code>%state%</code>, <code>%world%</code>, ...).</p>
     */
    public static String apply(String template, String... pairs) {
        if (template == null) {
            return "";
        }
        String out = template;
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String name = pairs[i];
            if (name == null || name.isEmpty()) {
                continue;
            }
            String value = pairs[i + 1] == null ? "" : pairs[i + 1];
            out = out.replace("{" + name + "}", value).replace("%" + name + "%", value);
        }
        return out;
    }

    public static Map<String, String> defaults() {
        return DEFAULTS;
    }

    public static String defaultFor(String key) {
        return DEFAULTS.get(key.toLowerCase(Locale.ROOT));
    }
}
