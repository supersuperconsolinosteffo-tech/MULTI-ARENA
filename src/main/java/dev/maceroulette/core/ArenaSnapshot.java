package dev.maceroulette.core;

import java.util.Locale;

/**
 * Immutable, Bukkit-free view of one arena at a moment in time.
 *
 * <p>Matchmaking, the arena menu and the {@code /mr list} output only need these few facts. Handing
 * them over as a snapshot means the decision logic can be tested exhaustively without a server, and
 * it cannot accidentally keep a live {@code Arena} (and with it a world and a match) alive.</p>
 */
public record ArenaSnapshot(
        String id,
        String displayName,
        boolean enabled,
        boolean available,
        ArenaState state,
        int players,
        int maxPlayers,
        int minPlayers,
        String world,
        boolean configured,
        int radius) {

    public ArenaSnapshot {
        id = ArenaIds.normalise(id);
        displayName = displayName == null ? ArenaIds.defaultDisplayName(id) : displayName;
        state = state == null ? ArenaState.DISABLED : state;
        world = world == null ? "" : world;
    }

    /** True when a player may be added right now (enabled, joinable and below capacity). */
    public boolean acceptsPlayers() {
        return enabled && available && state.isJoinable() && players < maxPlayers;
    }

    public boolean isFull() {
        return players >= maxPlayers;
    }

    public int freeSlots() {
        return Math.max(0, maxPlayers - players);
    }

    /** Fill ratio in {@code 0..1}, used to compare arenas with different capacities. */
    public double fill() {
        return maxPlayers <= 0 ? 0.0 : Math.min(1.0, players / (double) maxPlayers);
    }

    public String playerCount() {
        return players + "/" + Math.max(1, maxPlayers);
    }

    /** One line used by {@code /mr list} and the arena menu lore. */
    public String summary() {
        return String.format(Locale.ROOT, "%s (%s) %s %s %d/%d %s",
                id, displayName, enabled ? "enabled" : "disabled", state, players, maxPlayers,
                world.isBlank() ? "?" : world);
    }
}
