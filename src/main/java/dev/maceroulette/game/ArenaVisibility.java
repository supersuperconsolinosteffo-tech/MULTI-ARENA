package dev.maceroulette.game;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Keeps every player able to see exactly the players of their own arena (and the main lobby).
 *
 * <p>Bukkit's plugin-scoped visibility API ({@link Player#hidePlayer(org.bukkit.plugin.Plugin, Player)})
 * is used, never the deprecated unscoped variant, so a restriction another plugin placed stays
 * untouched. Only the pairs <em>this</em> plugin hid are ever shown again - the set below is the
 * record of what we own, which is what makes the updates idempotent and safe to repeat whenever a
 * player moves between the lobby and an arena.</p>
 */
public final class ArenaVisibility {

    private final JavaPlugin plugin;
    private final Logger logger;
    /** viewer -> targets this plugin is currently hiding from that viewer. */
    private final Map<UUID, Set<UUID>> hidden = new HashMap<>();

    public ArenaVisibility(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    /**
     * Applies the visibility that matches the current arena membership.
     *
     * @param online      every online player
     * @param arenaOf     the authoritative player -> arena id lookup
     */
    public void apply(java.util.Collection<? extends Player> online, Function<UUID, String> arenaOf) {
        if (online == null) {
            return;
        }
        for (Player viewer : online) {
            if (!viewer.isOnline()) {
                continue;
            }
            String viewerArena = normalise(arenaOf.apply(viewer.getUniqueId()));
            for (Player target : online) {
                if (viewer.equals(target) || !target.isOnline()) {
                    continue;
                }
                String targetArena = normalise(arenaOf.apply(target.getUniqueId()));
                if (same(viewerArena, targetArena)) {
                    show(viewer, target);
                } else {
                    hide(viewer, target);
                }
            }
            prune(viewer, online);
        }
    }

    /** Re-applies visibility for one player against everyone else (join, arena change). */
    public void refresh(Player viewer, java.util.Collection<? extends Player> online,
                        Function<UUID, String> arenaOf) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        String viewerArena = normalise(arenaOf.apply(viewer.getUniqueId()));
        for (Player target : online) {
            if (viewer.equals(target) || !target.isOnline()) {
                continue;
            }
            String targetArena = normalise(arenaOf.apply(target.getUniqueId()));
            if (same(viewerArena, targetArena)) {
                show(viewer, target);
            } else {
                hide(viewer, target);
            }
        }
        prune(viewer, online);
    }

    /** Hides {@code target} from {@code viewer} (records the pair as owned by this plugin). */
    public void hide(Player viewer, Player target) {
        if (viewer == null || target == null || viewer.equals(target)) {
            return;
        }
        Set<UUID> owned = hidden.computeIfAbsent(viewer.getUniqueId(), key -> new HashSet<>());
        if (viewer.canSee(target)) {
            viewer.hidePlayer(plugin, target);
        }
        owned.add(target.getUniqueId());
    }

    /** Shows {@code target} to {@code viewer}, but only when this plugin hid it. */
    public void show(Player viewer, Player target) {
        if (viewer == null || target == null || viewer.equals(target)) {
            return;
        }
        Set<UUID> owned = hidden.get(viewer.getUniqueId());
        if (owned == null || !owned.remove(target.getUniqueId())) {
            return; // not ours: another plugin's decision stays untouched
        }
        viewer.showPlayer(plugin, target);
        if (owned.isEmpty()) {
            hidden.remove(viewer.getUniqueId());
        }
    }

    /** True when this plugin is currently hiding {@code target} from {@code viewer}. */
    public boolean isHidden(Player viewer, Player target) {
        if (viewer == null || target == null) {
            return false;
        }
        Set<UUID> owned = hidden.get(viewer.getUniqueId());
        return owned != null && owned.contains(target.getUniqueId());
    }

    /** Number of pairs currently hidden (diagnostics and tests). */
    public int hiddenCount() {
        int count = 0;
        for (Set<UUID> owned : hidden.values()) {
            count += owned.size();
        }
        return count;
    }

    /** Forgets everything about a player that left the server. */
    public void forget(UUID player) {
        if (player == null) {
            return;
        }
        hidden.remove(player);
        for (Set<UUID> owned : hidden.values()) {
            owned.remove(player);
        }
    }

    /** Restores unrestricted visibility for everyone (plugin shutdown). */
    public void showAll(java.util.Collection<? extends Player> online) {
        if (online == null) {
            hidden.clear();
            return;
        }
        for (Player viewer : online) {
            Set<UUID> owned = hidden.get(viewer.getUniqueId());
            if (owned == null) {
                continue;
            }
            for (UUID targetId : Set.copyOf(owned)) {
                Player target = plugin.getServer().getPlayer(targetId);
                if (target != null && target.isOnline()) {
                    viewer.showPlayer(plugin, target);
                }
            }
        }
        hidden.clear();
    }

    private void prune(Player viewer, java.util.Collection<? extends Player> online) {
        Set<UUID> owned = hidden.get(viewer.getUniqueId());
        if (owned == null) {
            return;
        }
        Set<UUID> present = new HashSet<>();
        for (Player player : online) {
            present.add(player.getUniqueId());
        }
        if (owned.removeIf(uuid -> !present.contains(uuid)) && owned.isEmpty()) {
            hidden.remove(viewer.getUniqueId());
        }
    }

    private static String normalise(String arenaId) {
        return arenaId == null || arenaId.isBlank() ? null : arenaId.toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean same(String first, String second) {
        if (first == null) {
            return second == null;
        }
        return first.equals(second);
    }

    /** Package private logger hook used by the arena manager after a failed visibility update. */
    void warn(String message) {
        logger.warning("[visibility] " + message);
    }
}
