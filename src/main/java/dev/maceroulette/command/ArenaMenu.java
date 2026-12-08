package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaSnapshot;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * {@code /mr menu}: an interactive chest GUI listing every arena.
 *
 * <p>The menu is a pure view: it reads {@link ArenaSnapshot}s and validates availability again when an
 * entry is clicked, so a click can never join a full, busy or deleted arena. The inventory is owned by
 * a dedicated {@link MenuHolder}, every click and drag inside it is cancelled, and the arena ids are
 * re-read on each open - a deleted arena therefore cannot leave a stale clickable entry behind.</p>
 */
public final class ArenaMenu implements Listener {

    /** Slots used for arenas (the last row is kept for the pagination controls). */
    private static final int CONTENT_SLOTS = 45;
    /** Rows of the menu (6 = a full double chest). */
    private static final int ROWS = 6;
    private static final int SIZE = ROWS * 9;
    private static final int PREVIOUS_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_SLOT = 53;
    /** Arenas per page (the content area of one page). */
    private static final int PAGE_SIZE = CONTENT_SLOTS;

    private final MaceRoulettePlugin plugin;

    public ArenaMenu(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    /** Marker holder: identifies our menu and blocks item extraction. */
    public static final class MenuHolder implements InventoryHolder {

        private final String title;
        /** Arena ids of the page currently displayed, in slot order. */
        private final List<String> arenaIds = new ArrayList<>();
        private int page;
        private int pages = 1;
        private Inventory inventory;

        MenuHolder(String title) {
            this.title = title;
        }

        public int page() {
            return page;
        }

        public int pages() {
            return pages;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        public List<String> arenaIds() {
            return arenaIds;
        }

        public String title() {
            return title;
        }
    }

    // ------------------------------------------------------------------ opening

    /** Opens the menu for a player, or reports that no arena is configured. */
    public void open(Player player) {
        open(player, 0);
    }

    /**
     * Opens one page of the menu.
     *
     * <p>The page is clamped to the current arena list, so a page that no longer exists (arenas were
     * deleted since the menu was opened) can never show an empty inventory.</p>
     */
    public void open(Player player, int requestedPage) {
        List<ArenaSnapshot> snapshots = plugin.arenas().snapshots();
        if (snapshots.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("arena.list.empty"));
            return;
        }
        int pages = Math.max(1, (snapshots.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(pages - 1, requestedPage));
        int from = page * PAGE_SIZE;
        int to = Math.min(snapshots.size(), from + PAGE_SIZE);

        String title = plugin.messages().text("arena.menu.title",
                "count", String.valueOf(snapshots.size()),
                "page", String.valueOf(page + 1),
                "pages", String.valueOf(pages));
        MenuHolder holder = new MenuHolder(title);
        holder.page = page;
        holder.pages = pages;
        Inventory inventory = Bukkit.createInventory(holder, SIZE, Text.of(title));
        holder.setInventory(inventory);
        int slot = 0;
        for (ArenaSnapshot snapshot : snapshots.subList(from, to)) {
            inventory.setItem(slot, icon(snapshot));
            holder.arenaIds().add(snapshot.id());
            slot++;
        }
        if (pages > 1) {
            if (page > 0) {
                inventory.setItem(PREVIOUS_SLOT, control(Material.ARROW, "arena.menu.previous",
                        "page", String.valueOf(page)));
            }
            if (page + 1 < pages) {
                inventory.setItem(NEXT_SLOT, control(Material.ARROW, "arena.menu.next",
                        "page", String.valueOf(page + 2)));
            }
        }
        inventory.setItem(INFO_SLOT, control(Material.PAPER, "arena.menu.info",
                "count", String.valueOf(snapshots.size()),
                "page", String.valueOf(page + 1),
                "pages", String.valueOf(pages)));
        player.openInventory(inventory);
    }

    /** A non-clickable control item (arrows/pager): shown, but never performs an action. */
    private ItemStack control(Material material, String nameKey, String... placeholders) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Text.of(plugin.messages().text(nameKey, placeholders)));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** Builds the menu item of one arena. */
    private ItemStack icon(ArenaSnapshot snapshot) {
        boolean available = snapshot.acceptsPlayers();
        Material material = material(snapshot.state().icon(available), available
                ? Material.LIME_WOOL : Material.RED_WOOL);
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        meta.displayName(Text.of(plugin.messages().raw(available ? "arena.menu.entry"
                : "arena.menu.entry-unavailable").replace("{arena}", snapshot.displayName())));
        List<Component> lore = new ArrayList<>();
        lore.add(Text.of(line("arena.menu.lore-id", "arena_id", snapshot.id())));
        lore.add(Text.of(line("arena.menu.lore-state", "state", snapshot.state().name())));
        lore.add(Text.of(line("arena.menu.lore-players", "players", String.valueOf(snapshot.players()),
                "max_players", String.valueOf(snapshot.maxPlayers()))));
        lore.add(Text.of(line("arena.menu.lore-world", "world",
                snapshot.world().isBlank() ? "?" : snapshot.world())));
        if (available) {
            lore.add(Text.of(plugin.messages().raw("arena.menu.lore-join")));
        } else if (!snapshot.enabled()) {
            lore.add(Text.of(plugin.messages().raw("arena.menu.lore-disabled")));
        } else if (snapshot.isFull()) {
            lore.add(Text.of(plugin.messages().raw("arena.menu.lore-full")));
        } else {
            lore.add(Text.of(plugin.messages().raw("arena.menu.lore-busy")));
        }
        meta.lore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    private String line(String key, String... placeholders) {
        return plugin.messages().text(key, placeholders);
    }

    private static Material material(String name, Material fallback) {
        Material material = name == null ? null : Material.matchMaterial(name);
        if (material == null || !material.isItem()) {
            return fallback;
        }
        return material;
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder holder)) {
            return;
        }
        // Never allow an item to be taken out of, moved into, or shifted within our menu.
        event.setCancelled(true);
        HumanEntity clicker = event.getWhoClicked();
        if (!(clicker instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null
                || !(event.getClickedInventory().getHolder() instanceof MenuHolder)) {
            return;
        }
        int slot = event.getRawSlot();
        List<String> ids = holder.arenaIds();
        if (slot == PREVIOUS_SLOT) {
            open(player, holder.page() - 1);
            return;
        }
        if (slot == NEXT_SLOT) {
            open(player, holder.page() + 1);
            return;
        }
        if (slot == INFO_SLOT) {
            return; // informational only
        }
        if (slot < 0 || slot >= ids.size()) {
            return;
        }
        String arenaId = ids.get(slot);
        // Re-validate at click time: the arena may have filled up or been deleted since the menu opened.
        ArenaSnapshot snapshot = plugin.arenas().snapshotOf(arenaId).orElse(null);
        if (snapshot == null || !snapshot.enabled()) {
            player.sendMessage(plugin.messages().prefixed("arena.join.unknown",
                    "arena_id", arenaId));
            refresh(player);
            return;
        }
        if (!snapshot.acceptsPlayers()) {
            player.sendMessage(plugin.messages().prefixed(snapshot.isFull() ? "arena.join.full"
                    : "arena.join.unavailable",
                    "arena", snapshot.displayName(),
                    "arena_id", snapshot.id(),
                    "current", String.valueOf(snapshot.players()),
                    "max", String.valueOf(snapshot.maxPlayers()),
                    "state", snapshot.state().name()));
            refresh(player);
            return;
        }
        player.closeInventory();
        plugin.arenas().arena(arenaId).ifPresent(arena -> arena.game().join(player));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    /** Re-opens the menu with fresh numbers (a click on a stale entry). */
    private void refresh(Player player) {
        int page = 0;
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof MenuHolder holder) {
            page = holder.page();
        }
        int target = page;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                player.sendMessage(plugin.messages().prefixed("arena.menu.refresh"));
                open(player, target);
            }
        });
    }

    // ------------------------------------------------------------------ quick join

    /**
     * Quick-join used by the lobby compass: the best arena, or a readable "nothing available" message.
     */
    public boolean quickJoin(Player player) {
        if (plugin.arenas().arenaOf(player).isPresent()) {
            plugin.arenas().arenaOf(player).ifPresent(arena ->
                    player.sendMessage(plugin.messages().prefixed("arena.join.already",
                            "arena", arena.displayName(), "arena_id", arena.id())));
            return false;
        }
        var best = plugin.arenas().findBestArena();
        if (best.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed(plugin.arenas().size() == 0
                    ? "arena.join.none-configured" : "arena.join.none"));
            return false;
        }
        return best.get().game().join(player);
    }

    /** State colours documented for administrators ({@code /mr list}). */
    public static String stateIcon(ArenaState state) {
        return state.icon();
    }
}
