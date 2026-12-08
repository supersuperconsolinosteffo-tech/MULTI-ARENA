package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The authoritative collection of arenas and of "which arena is this player in".
 *
 * <p>This class is the multi-arena invariant, expressed as plain data: an arena id maps to exactly
 * one arena, and a player UUID maps to at most one arena. It is deliberately free of Bukkit types so
 * the two rules can be asserted headlessly - the Bukkit layer ({@code ArenaManager}) wraps it and
 * performs the world/player side effects around these atomic decisions.</p>
 *
 * <p>Not thread safe by design: every call happens on the server thread, and making the operations
 * atomic is exactly what prevents "a player in two arenas" and "two arenas with the same id".</p>
 */
public final class ArenaRegistry<T> {

    /** Result of a join attempt: the arena is only assigned to the player on {@link #JOINED}. */
    public enum JoinOutcome { JOINED, ALREADY_IN_ARENA, UNKNOWN_ARENA, FULL, NOT_JOINABLE }

    /** Result of a player-to-arena assignment. */
    public enum AssignOutcome { ASSIGNED, ALREADY_THERE, PLAYER_BUSY }

    private final Map<String, T> arenas = new LinkedHashMap<>();
    private final Map<UUID, String> playerIndex = new LinkedHashMap<>();

    // ------------------------------------------------------------------ arenas

    /** Registers an arena. Returns false when the id is already taken. */
    public boolean register(String id, T arena) {
        String key = ArenaIds.normalise(id);
        if (key.isEmpty() || arenas.containsKey(key)) {
            return false;
        }
        arenas.put(key, arena);
        return true;
    }

    /** Removes an arena and every player mapping that pointed at it. */
    public T unregister(String id) {
        String key = ArenaIds.normalise(id);
        T removed = arenas.remove(key);
        if (removed != null) {
            playerIndex.values().removeIf(key::equals);
        }
        return removed;
    }

    public Optional<T> arena(String id) {
        return Optional.ofNullable(arenas.get(ArenaIds.normalise(id)));
    }

    public boolean contains(String id) {
        return arenas.containsKey(ArenaIds.normalise(id));
    }

    public Collection<T> all() {
        return List.copyOf(arenas.values());
    }

    /** Arena ids in insertion order. */
    public List<String> ids() {
        return List.copyOf(arenas.keySet());
    }

    /** Arena ids in deterministic (alphabetical) order - the matchmaking tie-break order. */
    public List<String> sortedIds() {
        List<String> sorted = new ArrayList<>(arenas.keySet());
        sorted.sort(String::compareTo);
        return sorted;
    }

    public int size() {
        return arenas.size();
    }

    public boolean isEmpty() {
        return arenas.isEmpty();
    }

    public void clear() {
        arenas.clear();
        playerIndex.clear();
    }

    // ------------------------------------------------------------------ players

    /** O(1) lookup of the arena a player currently belongs to. */
    public Optional<String> arenaIdOf(UUID player) {
        if (player == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(playerIndex.get(player));
    }

    public boolean isInAnyArena(UUID player) {
        return player != null && playerIndex.containsKey(player);
    }

    /** Number of players currently mapped to the given arena. */
    public int playersIn(String id) {
        String key = ArenaIds.normalise(id);
        int count = 0;
        for (String mapped : playerIndex.values()) {
            if (mapped.equals(key)) {
                count++;
            }
        }
        return count;
    }

    public List<UUID> playersOf(String id) {
        String key = ArenaIds.normalise(id);
        List<UUID> out = new ArrayList<>();
        for (Map.Entry<UUID, String> entry : playerIndex.entrySet()) {
            if (entry.getValue().equals(key)) {
                out.add(entry.getKey());
            }
        }
        return out;
    }

    /**
     * Assigns a player to an arena.
     *
     * <p>A player who is already mapped elsewhere is refused - the mapping is never moved silently,
     * so a player cannot end up in two arenas even for a single tick.</p>
     */
    public AssignOutcome assign(UUID player, String id) {
        if (player == null) {
            return AssignOutcome.PLAYER_BUSY;
        }
        String key = ArenaIds.normalise(id);
        if (!arenas.containsKey(key)) {
            return AssignOutcome.PLAYER_BUSY;
        }
        String current = playerIndex.get(player);
        if (current != null) {
            return current.equals(key) ? AssignOutcome.ALREADY_THERE : AssignOutcome.PLAYER_BUSY;
        }
        playerIndex.put(player, key);
        return AssignOutcome.ASSIGNED;
    }

    /** Removes a player mapping; returns the arena id it pointed at. */
    public Optional<String> release(UUID player) {
        if (player == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(playerIndex.remove(player));
    }

    /** Removes a player mapping only when it currently points at {@code id}. */
    public boolean release(UUID player, String id) {
        String key = ArenaIds.normalise(id);
        if (player == null || !key.equals(playerIndex.get(player))) {
            return false;
        }
        playerIndex.remove(player);
        return true;
    }

    public int mappedPlayers() {
        return playerIndex.size();
    }

    // ------------------------------------------------------------------ matchmaking

    /**
     * Quick-join: the arena that should receive the next player.
     *
     * <p>Rules, in order: only enabled arenas; only {@link ArenaState#WAITING}/{@code STARTING};
     * never an arena at or above its maximum; prefer the arena that already holds the most players
     * (fill a match before opening another); break ties by arena id so the outcome never depends on
     * hash order. {@code INGAME}, {@code ENDING}, {@code RESTARTING} and {@code DISABLED} arenas are
     * never returned.</p>
     */
    public static Optional<ArenaSnapshot> findBestArena(Collection<ArenaSnapshot> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        ArenaSnapshot best = null;
        for (ArenaSnapshot candidate : candidates) {
            if (!eligible(candidate)) {
                continue;
            }
            if (best == null || better(candidate, best)) {
                best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    /** True when the snapshot may receive a player through matchmaking. */
    public static boolean eligible(ArenaSnapshot snapshot) {
        return snapshot != null
                && snapshot.enabled()
                && snapshot.available()
                && snapshot.state().isMatchmakingEligible()
                && snapshot.players() < snapshot.maxPlayers();
    }

    /**
     * Strict ordering used by matchmaking: more players first, then the lower id.
     *
     * <p>The player count decides because it keeps a match filling up instead of spreading four
     * players over four arenas. The id is the deterministic tie-break required when several arenas
     * hold the same number of players.</p>
     */
    private static boolean better(ArenaSnapshot candidate, ArenaSnapshot current) {
        if (candidate.players() != current.players()) {
            return candidate.players() > current.players();
        }
        return candidate.id().compareTo(current.id()) < 0;
    }

    /** Deterministic order of the snapshots a menu or a listing shows. */
    public static List<ArenaSnapshot> sorted(Collection<ArenaSnapshot> snapshots) {
        List<ArenaSnapshot> out = new ArrayList<>(snapshots);
        out.sort((a, b) -> {
            int cmp = a.id().compareTo(b.id());
            return cmp;
        });
        return out;
    }

    /** All arenas that could be joined right now, in deterministic order. */
    public static List<ArenaSnapshot> joinable(Collection<ArenaSnapshot> snapshots) {
        List<ArenaSnapshot> out = new ArrayList<>();
        for (ArenaSnapshot snapshot : sorted(snapshots)) {
            if (snapshot.enabled() && snapshot.state().isJoinable() && !snapshot.isFull()) {
                out.add(snapshot);
            }
        }
        return out;
    }

    /** Arena that accepted a player, for logging and messages. */
    public static String describe(ArenaSnapshot snapshot) {
        return snapshot == null ? "-" : String.format(Locale.ROOT, "%s (%s, %s %d/%d)",
                snapshot.id(), snapshot.displayName(), snapshot.state(), snapshot.players(),
                snapshot.maxPlayers());
    }
}
