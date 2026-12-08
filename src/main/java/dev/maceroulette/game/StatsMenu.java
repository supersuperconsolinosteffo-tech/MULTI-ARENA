package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.PlayerStats;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * The statistics screen and the small menu GUIs around the player experience.
 *
 * <p>All inventories use a dedicated {@link Holder}, so the click listener can identify and cancel them
 * without trusting the window title, and closing one never has a side effect.</p>
 */
public final class StatsMenu {

    /** Holder type shared by every inventory this class creates. */
    public static final class Holder implements InventoryHolder {
        private final String kind;
        private final List<String> ids = new ArrayList<>();
        private Inventory inventory;

        public Holder(String kind) {
            this.kind = kind;
        }

        public String kind() {
            return kind;
        }

        public List<String> ids() {
            return ids;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void inventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    private final MaceRoulettePlugin plugin;
    private final GameServices services;

    public StatsMenu(MaceRoulettePlugin plugin, GameServices services) {
        this.plugin = plugin;
        this.services = services;
    }

    /** The messaging facade bound to a player's arena (or to the global lobby when there is none). */
    private dev.maceroulette.game.ArenaUI messagesFor(Player player) {
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        return arena != null ? arena.ui() : plugin.arenas().lobbyUi();
    }

    public boolean owns(InventoryHolder holder) {
        return holder instanceof Holder;
    }

    /** Opens the player's own statistics plus a compact leaderboard. */
    public void openStats(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!services.settings().statsGuiEnabled()) {
            messagesFor(player).send(player, "stats.disabled");
            return;
        }
        int size = services.settings().statsGuiSize();
        Holder holder = new Holder("stats");
        Inventory inventory = Bukkit.createInventory(holder, size,
                Text.of(plugin.messages().raw("stats.menu-title")));
        holder.inventory(inventory);

        PlayerStats own = services.stats().of(player.getUniqueId(), player.getName());
        inventory.setItem(4, playerHead(player, plugin.messages().raw("stats.own-name"),
                List.of(plugin.messages().raw("stats.line.matches") + " &f" + own.matchesPlayed(),
                        plugin.messages().raw("stats.line.wins") + " &f" + own.wins(),
                        plugin.messages().raw("stats.line.eliminations") + " &f" + own.eliminations(),
                        plugin.messages().raw("stats.line.deaths") + " &f" + own.deaths(),
                        plugin.messages().raw("stats.line.win-rate") + " &f" + own.winRateText())));

        List<PlayerStats> leaderboard = services.stats().leaderboard();
        int slot = 9;
        int rank = 1;
        for (PlayerStats entry : leaderboard) {
            if (slot >= size || rank > 10) {
                break;
            }
            inventory.setItem(slot++, simple(Material.PAPER,
                    "&e#" + rank + " &f" + (entry.lastName().isBlank() ? entry.uuid() : entry.lastName()),
                    List.of("&7Wins: &f" + entry.wins(), "&7Matches: &f" + entry.matchesPlayed(),
                            "&7Win rate: &f" + entry.winRateText())));
            rank++;
        }
        player.openInventory(inventory);
    }

    /** Spectator teleport menu: one head per living participant of the player's arena. */
    public void openSpectatorTargets(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            messagesFor(player).send(player, "spectator.not-in-arena");
            return;
        }
        Holder holder = new Holder("spectate");
        int rows = Math.min(6, Math.max(1, (arena.game().livingPlayers().size() + 8) / 9));
        Inventory inventory = Bukkit.createInventory(holder, rows * 9,
                Text.of(plugin.messages().raw("spectator.menu-title")));
        holder.inventory(inventory);
        int slot = 0;
        for (java.util.UUID uuid : arena.game().livingPlayers()) {
            Player target = Bukkit.getPlayer(uuid);
            if (target == null) {
                continue;
            }
            ItemStack head = playerHead(target, "&f" + target.getName(), List.of(
                    plugin.messages().raw("spectator.target-lore")));
            inventory.setItem(slot, head);
            holder.ids().add(uuid.toString());
            slot++;
            if (slot >= inventory.getSize()) {
                break;
            }
        }
        player.openInventory(inventory);
    }

    /** Party overview: members, the leader, the invitation and the actions. */
    public void openParty(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!services.settings().partyEnabled()) {
            messagesFor(player).send(player, "party.disabled");
            return;
        }
        Holder holder = new Holder("party");
        Inventory inventory = Bukkit.createInventory(holder, 27,
                Text.of(plugin.messages().raw("party.menu-title")));
        holder.inventory(inventory);
        var party = services.parties().partyOf(player.getUniqueId()).orElse(null);
        if (party == null) {
            inventory.setItem(11, simple(Material.LIME_DYE, plugin.messages().raw("party.menu-create"),
                    List.of(plugin.messages().raw("party.menu-create-lore"))));
            holder.ids().add("create");
            inventory.setItem(15, simple(Material.BOOK, plugin.messages().raw("party.menu-help"),
                    List.of(plugin.messages().raw("party.menu-help-lore"))));
            player.openInventory(inventory);
            return;
        }
        int slot = 0;
        for (java.util.UUID member : party.memberList()) {
            Player online = Bukkit.getPlayer(member);
            String name = online != null ? online.getName() : plugin.getServer().getOfflinePlayer(member).getName();
            boolean leader = party.isLeader(member);
            ItemStack head = simple(leader ? Material.GOLDEN_HELMET : Material.PLAYER_HEAD,
                    (leader ? "&6★ &f" : "&f") + (name == null ? member : name),
                    List.of(leader ? plugin.messages().raw("party.menu-leader") : plugin.messages().raw("party.menu-member")));
            inventory.setItem(slot++, head);
            if (slot >= 9) {
                break;
            }
        }
        inventory.setItem(22, simple(Material.PAPER, plugin.messages().raw("party.menu-info"),
                List.of("&7Size: &f" + party.size() + "&7/&f" + party.maxSize())));
        player.openInventory(inventory);
    }

    private ItemStack playerHead(Player owner, String name, List<String> lore) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = stack.getItemMeta();
        if (meta instanceof SkullMeta skull) {
            skull.setOwningPlayer(owner);
            skull.displayName(Text.of(name));
            if (lore != null && !lore.isEmpty()) {
                skull.lore(Text.of(lore));
            }
            stack.setItemMeta(skull);
        }
        return stack;
    }

    private ItemStack simple(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Text.of(name));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(Text.of(lore));
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
