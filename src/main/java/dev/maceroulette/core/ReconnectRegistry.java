package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Minimal, in-memory recovery metadata for players who disconnect mid-match.
 *
 * <p>Only the facts needed to decide "may this player come back, and where" are kept: the arena id, when
 * they dropped, and whether the arena was still running at that moment. The inventory snapshot itself
 * stays with {@code PlayerStateManager} and is consumed exactly once - this class never holds a second
 * copy, so there is no way for a reconnect to restore a snapshot that was already restored.</p>
 *
 * <p>The registry is intentionally not persisted to disk: a server restart ends every match, so a
 * rejoin decision made across a restart would be based on an arena that no longer exists. The
 * "finished while offline" case is handled by the snapshot that {@code PlayerStateManager} still owns.</p>
 */
public final class ReconnectRegistry {

    /** One disconnected player. */
    public record Pending(UUID player, String arenaId, String lastName, long disconnectedAt,
                          boolean arenaWasRunning, int graceSeconds) {

        public Pending {
            arenaId = ArenaIds.normalise(arenaId);
            lastName = lastName == null ? "" : lastName;
        }

        /**
         * True while the configured rejoin window is still open.
         *
         * <p>A grace of zero or less disables reconnection entirely ({@code reconnect.grace-seconds: 0}),
         * which is a deliberate configuration: the record is still kept for the disconnect log but it can
         * never be used to put a player back into a match.</p>
         */
        public boolean withinGrace(long now) {
            return graceSeconds > 0 && now - disconnectedAt <= graceSeconds * 1000L;
        }

        public long secondsLeft(long now) {
            if (graceSeconds <= 0) {
                return 0L;
            }
            return Math.max(0L, graceSeconds - (now - disconnectedAt) / 1000L);
        }
    }

    private final Map<UUID, Pending> pending = new LinkedHashMap<>();

    /** Remembers a disconnect. Returns the stored entry. */
    public Pending remember(UUID player, String arenaId, String lastName, boolean arenaWasRunning,
                            int graceSeconds) {
        if (player == null) {
            return null;
        }
        Pending entry = new Pending(player, arenaId, lastName, System.currentTimeMillis(), arenaWasRunning,
                graceSeconds);
        pending.put(player, entry);
        return entry;
    }

    public Optional<Pending> find(UUID player) {
        return Optional.ofNullable(player == null ? null : pending.get(player));
    }

    /**
     * Eligibility for a rejoin, without any side effect.
     *
     * <p>A player is eligible only when a record exists, the record is inside its grace window, the arena
     * was still running when they dropped, and that arena still exists and is still in a match. When the
     * match finished in the meantime the answer is {@code false} and the caller must fall back to the
     * lobby path - never to a snapshot restore that would teleport the player into a dead arena.</p>
     */
    public boolean eligible(UUID player, java.util.function.Predicate<String> arenaRunning,
                            java.util.function.Predicate<String> arenaExists) {
        Optional<Pending> entry = find(player);
        if (entry.isEmpty()) {
            return false;
        }
        Pending value = entry.get();
        if (!value.arenaWasRunning() || !value.withinGrace(System.currentTimeMillis())) {
            return false;
        }
        if (arenaExists != null && !arenaExists.test(value.arenaId())) {
            return false;
        }
        return arenaRunning == null || arenaRunning.test(value.arenaId());
    }

    /** Consumes the record; a rejoin can only be attempted once per disconnect. */
    public Optional<Pending> consume(UUID player) {
        return Optional.ofNullable(player == null ? null : pending.remove(player));
    }

    public boolean forget(UUID player) {
        return player != null && pending.remove(player) != null;
    }

    /** Drops records whose grace window has expired (housekeeping on a timer). */
    public int prune() {
        long now = System.currentTimeMillis();
        int before = pending.size();
        pending.values().removeIf(entry -> !entry.withinGrace(now));
        return before - pending.size();
    }

    /** Drops every record for an arena that no longer exists. */
    public int forgetArena(String arenaId) {
        String key = ArenaIds.normalise(arenaId);
        int before = pending.size();
        pending.values().removeIf(entry -> entry.arenaId().equals(key));
        return before - pending.size();
    }

    public int size() {
        return pending.size();
    }

    public List<Pending> all() {
        return new ArrayList<>(pending.values());
    }

    public void clear() {
        pending.clear();
    }
}
