package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.Arena;
import dev.maceroulette.core.Party;
import dev.maceroulette.core.PartyManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/**
 * {@code /party} - create, invite, accept, deny, leave, disband, kick and list, plus a party quick-join.
 *
 * <p>Every rule the party promises is enforced here and in {@link PartyManager}, not by a GUI:</p>
 * <ul>
 *   <li>one party per player, so no invite can put somebody in two groups;</li>
 *   <li>an invitation is consumed exactly once (accept or deny, never both);</li>
 *   <li>the leader can only leave by transferring leadership or disbanding;</li>
 *   <li>a quick-join checks the <em>whole</em> party's free slots against one arena before moving
 *       anybody, so a party is never split between two arenas.</li>
 * </ul>
 */
public final class PartyCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("create", "invite", "accept", "deny", "decline",
            "leave", "disband", "kick", "list", "info", "join", "help");

    private final MaceRoulettePlugin plugin;

    public PartyCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    private PartyManager parties() {
        return plugin.parties();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return true;
        }
        if (!plugin.postGame().partyEnabled()) {
            player.sendMessage(plugin.messages().prefixed("party.disabled"));
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "create" -> create(player);
                case "invite", "inv" -> invite(player, args);
                case "accept", "join" , "yes" -> {
                    if (sub.equals("join") && args.length == 1) {
                        partyJoin(player);
                    } else {
                        accept(player);
                    }
                }
                case "deny", "decline", "no" -> deny(player);
                case "leave" -> leave(player);
                case "disband" -> disband(player);
                case "kick" -> kick(player, args);
                case "list", "info" -> list(player);
                case "help" -> help(player);
                default -> {
                    player.sendMessage(plugin.messages().prefixed("party.unknown-subcommand", "arg", sub));
                    help(player);
                }
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "Party command failed for " + player.getName(), ex);
            player.sendMessage(plugin.messages().prefixed("party.error"));
        }
        return true;
    }

    // ------------------------------------------------------------------ subcommands

    private void create(Player player) {
        if (parties().inParty(player.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.already-in"));
            return;
        }
        Optional<Party> party = parties().create(player.getUniqueId());
        if (party.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("party.already-in"));
            return;
        }
        player.sendMessage(plugin.messages().prefixed("party.created",
                "max", String.valueOf(party.get().maxSize())));
    }

    private void invite(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.messages().prefixed("party.usage-invite"));
            return;
        }
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        if (!party.isLeader(player.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.not-leader"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            player.sendMessage(plugin.messages().prefixed("party.player-offline", "player", args[1]));
            return;
        }
        if (target.equals(player)) {
            player.sendMessage(plugin.messages().prefixed("party.invite-self"));
            return;
        }
        if (parties().inParty(target.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.invite-already-member",
                    "player", target.getName()));
            return;
        }
        Party.Change change = party.invite(target.getUniqueId());
        switch (change) {
            case OK -> {
                player.sendMessage(plugin.messages().prefixed("party.invite-sent", "player", target.getName()));
                if (plugin.postGame().partyAnnounceInvites()) {
                    target.sendMessage(plugin.messages().prefixed("party.invite-received",
                            "player", player.getName(),
                            "size", String.valueOf(party.size()),
                            "max", String.valueOf(party.maxSize())));
                    target.sendMessage(plugin.messages().prefixed("party.invite-hint"));
                }
            }
            case ALREADY_MEMBER -> player.sendMessage(plugin.messages().prefixed(
                    "party.invite-duplicate", "player", target.getName()));
            case FULL -> player.sendMessage(plugin.messages().prefixed("party.full",
                    "max", String.valueOf(party.maxSize())));
            default -> player.sendMessage(plugin.messages().prefixed("party.invite-failed",
                    "player", target.getName()));
        }
    }

    private void accept(Player player) {
        Party.Change change = parties().accept(player.getUniqueId());
        switch (change) {
            case OK -> {
                Party party = parties().partyOf(player.getUniqueId()).orElse(null);
                player.sendMessage(plugin.messages().prefixed("party.accepted"));
                if (party != null) {
                    announce(party, "party.member-joined", player.getName());
                }
            }
            case NOT_INVITED -> player.sendMessage(plugin.messages().prefixed("party.no-invite"));
            case FULL -> player.sendMessage(plugin.messages().prefixed("party.full",
                    "max", String.valueOf(parties().maxSize())));
            case ALREADY_MEMBER -> player.sendMessage(plugin.messages().prefixed("party.already-in"));
            default -> player.sendMessage(plugin.messages().prefixed("party.no-invite"));
        }
    }

    private void deny(Player player) {
        Party.Change change = parties().deny(player.getUniqueId());
        if (change == Party.Change.OK) {
            player.sendMessage(plugin.messages().prefixed("party.declined"));
        } else {
            player.sendMessage(plugin.messages().prefixed("party.no-invite"));
        }
    }

    private void leave(Player player) {
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        boolean leader = party.isLeader(player.getUniqueId());
        Player[] others = party.memberList().stream()
                .filter(uuid -> !uuid.equals(player.getUniqueId()))
                .map(Bukkit::getPlayer)
                .filter(java.util.Objects::nonNull)
                .toArray(Player[]::new);
        Party.Change change = parties().leave(player.getUniqueId());
        if (change != Party.Change.OK) {
            player.sendMessage(plugin.messages().prefixed("party.leave-failed"));
            return;
        }
        player.sendMessage(plugin.messages().prefixed("party.left"));
        if (leader) {
            for (Player other : others) {
                other.sendMessage(plugin.messages().prefixed("party.disbanded"));
            }
        } else {
            for (Player other : others) {
                other.sendMessage(plugin.messages().prefixed("party.member-left", "player", player.getName()));
            }
        }
    }

    private void disband(Player player) {
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        if (!party.isLeader(player.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.not-leader"));
            return;
        }
        List<UUID> members = party.memberList();
        parties().disband(party);
        for (UUID uuid : members) {
            Player member = Bukkit.getPlayer(uuid);
            if (member != null) {
                member.sendMessage(plugin.messages().prefixed("party.disbanded"));
            }
        }
    }

    private void kick(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.messages().prefixed("party.usage-kick"));
            return;
        }
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        if (!party.isLeader(player.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.not-leader"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            player.sendMessage(plugin.messages().prefixed("party.player-offline", "player", args[1]));
            return;
        }
        if (target.equals(player)) {
            player.sendMessage(plugin.messages().prefixed("party.kick-self"));
            return;
        }
        if (!party.contains(target.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.not-member", "player", target.getName()));
            return;
        }
        Party.Change change = parties().leave(target.getUniqueId());
        if (change == Party.Change.OK) {
            target.sendMessage(plugin.messages().prefixed("party.kicked"));
            player.sendMessage(plugin.messages().prefixed("party.kicked-other", "player", target.getName()));
            announce(party, "party.member-left", target.getName());
        } else {
            player.sendMessage(plugin.messages().prefixed("party.kick-failed"));
        }
    }

    private void list(Player player) {
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        player.sendMessage(plugin.messages().prefixed("party.list-header",
                "size", String.valueOf(party.size()), "max", String.valueOf(party.maxSize())));
        for (UUID uuid : party.memberList()) {
            Player member = Bukkit.getPlayer(uuid);
            String name = member != null ? member.getName() : String.valueOf(uuid);
            player.sendMessage(plugin.messages().prefixed(party.isLeader(uuid)
                    ? "party.list-leader" : "party.list-member", "player", name));
        }
        if (party.isLeader(player.getUniqueId()) && !party.invitations().isEmpty()) {
            List<String> names = new ArrayList<>();
            for (UUID uuid : party.invitations()) {
                Player invited = Bukkit.getPlayer(uuid);
                names.add(invited != null ? invited.getName() : uuid.toString());
            }
            player.sendMessage(plugin.messages().prefixed("party.list-invited",
                    "players", String.join(", ", names)));
        }
    }

    /**
     * Party quick-join: every online member joins the same arena, or nobody does.
     *
     * <p>The arena is chosen by the leader's party size, not by the first member that happens to be
     * processed: an arena needs that many free slots, so the whole group fits before the first teleport.
     * A party that cannot fit together gets a clear message instead of being split.</p>
     */
    private void partyJoin(Player player) {
        Party party = parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            player.sendMessage(plugin.messages().prefixed("party.not-in"));
            return;
        }
        if (!party.isLeader(player.getUniqueId())) {
            player.sendMessage(plugin.messages().prefixed("party.not-leader-join"));
            return;
        }
        List<Player> online = new ArrayList<>();
        for (UUID uuid : party.memberList()) {
            Player member = Bukkit.getPlayer(uuid);
            if (member != null && member.isOnline()) {
                online.add(member);
            }
        }
        if (online.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("party.join-empty"));
            return;
        }
        for (Player member : online) {
            if (plugin.arenas().arenaOf(member).isPresent()) {
                player.sendMessage(plugin.messages().prefixed("party.join-busy", "player", member.getName()));
                return;
            }
        }
        dev.maceroulette.core.Matchmaking.GroupPlacement placement =
                dev.maceroulette.core.Matchmaking.forGroup(plugin.arenas().snapshots(), online.size());
        if (!placement.placed()) {
            player.sendMessage(plugin.messages().prefixed(
                    placement.outcome() == dev.maceroulette.core.Matchmaking.GroupOutcome.NO_ARENA
                            ? "party.join-no-arena" : "party.join-no-room",
                    "size", String.valueOf(online.size()),
                    "room", String.valueOf(placement.bestRoom())));
            plugin.getLogger().info("[party] " + player.getName() + ": " + placement.describe());
            return;
        }
        Arena target = plugin.arenas().arena(placement.arena().id()).orElse(null);
        if (target == null) {
            player.sendMessage(plugin.messages().prefixed("party.join-no-arena"));
            return;
        }
        int joined = 0;
        for (Player member : online) {
            if (target.game().join(member)) {
                joined++;
            }
        }
        if (joined == online.size()) {
            for (Player member : online) {
                member.sendMessage(plugin.messages().prefixed("party.join-ok",
                        "arena", target.displayName(), "arena_id", target.id()));
            }
        } else {
            player.sendMessage(plugin.messages().prefixed("party.join-partial",
                    "joined", String.valueOf(joined), "size", String.valueOf(online.size())));
        }
    }

    private void announce(Party party, String key, String... placeholders) {
        for (UUID uuid : party.memberList()) {
            Player member = Bukkit.getPlayer(uuid);
            if (member != null) {
                member.sendMessage(plugin.messages().prefixed(key, placeholders));
            }
        }
    }

    private void help(Player player) {
        String help = plugin.messages().raw("party.help");
        for (String line : help.split("\\|")) {
            player.sendMessage(dev.maceroulette.util.Text.of(line));
        }
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length <= 1) {
            List<String> out = new ArrayList<>();
            for (String sub : SUBCOMMANDS) {
                if (sub.startsWith(args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT))) {
                    out.add(sub);
                }
            }
            return out;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("invite") || sub.equals("kick")) {
            List<String> names = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT)
                        .startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    names.add(online.getName());
                }
            }
            return names;
        }
        return List.of();
    }
}
