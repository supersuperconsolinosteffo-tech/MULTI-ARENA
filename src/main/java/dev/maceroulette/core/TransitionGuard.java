package dev.maceroulette.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Debounces player transitions ("Play Again", "Back to Lobby", a queue join, a teleport).
 *
 * <p>A GUI click can arrive twice (double click, lag, a client that resends), and an impatient player
 * clicks again while the first transition is still running. Without a guard the second click would
 * start a second transition from state that the first one already changed - the classic way "inventory
 * duplication" and "double teleport" bugs are born. The guard remembers, per player and per kind, when
 * the last accepted request happened and refuses anything inside the cooldown window.</p>
 *
 * <p>It is time based and pure, so the debounce rules are testable with an injected clock. The state is
 * advisory only: a refusal is reported to the player and never blocks a legitimate later attempt.</p>
 */
public final class TransitionGuard {

    private final Map<String, Long> lastAccepted = new LinkedHashMap<>();
    private final java.util.function.LongSupplier clock;

    public TransitionGuard() {
        this(System::currentTimeMillis);
    }

    public TransitionGuard(java.util.function.LongSupplier clock) {
        this.clock = clock == null ? System::currentTimeMillis : clock;
    }

    private static String key(UUID player, String kind) {
        return (player == null ? "-" : player.toString()) + "|" + (kind == null ? "" : kind);
    }

    /**
     * Asks whether an action may run now, and records it when the answer is yes.
     *
     * @param cooldownMillis window during which repeated requests are refused
     * @return {@code true} when the caller should proceed
     */
    public boolean tryAcquire(UUID player, String kind, long cooldownMillis) {
        if (player == null) {
            return false;
        }
        long now = clock.getAsLong();
        String key = key(player, kind);
        Long previous = lastAccepted.get(key);
        if (previous != null && now - previous < Math.max(0L, cooldownMillis)) {
            return false;
        }
        lastAccepted.put(key, now);
        return true;
    }

    /** Releases a reservation that was taken but then failed, so the player is not locked out. */
    public void release(UUID player, String kind) {
        if (player != null) {
            lastAccepted.remove(key(player, kind));
        }
    }

    /** True when the player is inside a cooldown window for this kind (no side effect). */
    public boolean coolingDown(UUID player, String kind, long cooldownMillis) {
        Long previous = lastAccepted.get(key(player, kind));
        return previous != null && clock.getAsLong() - previous < Math.max(0L, cooldownMillis);
    }

    /** Milliseconds left in the current window, or zero. */
    public long remaining(UUID player, String kind, long cooldownMillis) {
        Long previous = lastAccepted.get(key(player, kind));
        if (previous == null) {
            return 0L;
        }
        long left = Math.max(0L, cooldownMillis) - (clock.getAsLong() - previous);
        return Math.max(0L, left);
    }

    public void forget(UUID player) {
        if (player == null) {
            return;
        }
        String prefix = player + "|";
        lastAccepted.keySet().removeIf(key -> key.startsWith(prefix));
    }

    public void clear() {
        lastAccepted.clear();
    }

    public int tracked() {
        return lastAccepted.size();
    }
}
