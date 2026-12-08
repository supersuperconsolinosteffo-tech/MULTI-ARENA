package dev.maceroulette.core;

import java.util.List;
import java.util.UUID;

/**
 * The cross-arena routing rules, in one place and free of Bukkit types.
 *
 * <p>Every listener that can affect gameplay asks this class instead of deciding locally, so the
 * answer to "may arena A's mechanic touch this?" cannot drift between handlers. The rules are the
 * same everywhere: the acting player must belong to an arena, the target must belong to the
 * <em>same</em> arena, and a player without an arena never activates Mace Roulette mechanics (only
 * the lobby protection rules still apply, which the caller handles before asking).</p>
 */
public final class IsolationPolicy {

    /** What a listener should do with the event it is looking at. */
    public enum Verdict {
        /** The event does not involve arena gameplay at all - leave it to vanilla/other plugins. */
        NOT_OURS,
        /** Both sides belong to the same arena: normal Mace Roulette rules apply. */
        SAME_ARENA,
        /** The event would cross an arena boundary and must be cancelled. */
        CROSS_ARENA,
        /** A participant would be affected by something outside their own arena: cancel. */
        FOREIGN_SOURCE
    }

    /**
     * Routes a two-sided interaction (attacker -> victim, projectile -> target, explosion -> block
     * owner).
     *
     * @param actorArena  arena of the acting player/entity, {@code null} when it has none
     * @param targetArena arena of the affected player/entity, {@code null} when it has none
     */
    public static Verdict route(String actorArena, String targetArena) {
        boolean actor = actorArena != null && !actorArena.isBlank();
        boolean target = targetArena != null && !targetArena.isBlank();
        if (!actor && !target) {
            return Verdict.NOT_OURS;
        }
        if (actor && target) {
            return actorArena.equalsIgnoreCase(targetArena) ? Verdict.SAME_ARENA : Verdict.CROSS_ARENA;
        }
        if (actor) {
            // An arena player interacting with something that belongs to no arena (a lobby entity, a
            // block in the world). Arena mechanics only ever act on arena entities.
            return Verdict.FOREIGN_SOURCE;
        }
        // A player inside an arena being hit by something unowned: never allowed to decide a round.
        return Verdict.FOREIGN_SOURCE;
    }

    /**
     * Routes an interaction whose actor is an arena <em>player</em> (not an unowned entity).
     *
     * <p>A player of an arena may only ever act on something that belongs to that same arena. Acting
     * on a lobby entity, a lobby player or a block outside the arena is a foreign interaction and is
     * cancelled by the arena rules (the global lobby protection is separate and still applies to
     * everyone). This is the stricter variant used for player attacks, where "the actor has an arena"
     * must never be enough to allow the hit.</p>
     */
    public static Verdict routePlayer(String actorArena, String targetArena) {
        if (actorArena == null || actorArena.isBlank()) {
            return route(null, targetArena);
        }
        if (targetArena == null || targetArena.isBlank()) {
            return Verdict.FOREIGN_SOURCE;
        }
        return actorArena.equalsIgnoreCase(targetArena) ? Verdict.SAME_ARENA : Verdict.CROSS_ARENA;
    }

    /** True when the verdict forbids the interaction. */
    public static boolean mustCancel(Verdict verdict) {
        return verdict == Verdict.CROSS_ARENA || verdict == Verdict.FOREIGN_SOURCE;
    }

    /** True when both sides are in the same arena (and that arena exists). */
    public static boolean sameArena(String a, String b) {
        return a != null && b != null && !a.isBlank() && a.equalsIgnoreCase(b);
    }

    /** True when the given arena may send anything to the given player. */
    public static boolean maySendTo(String arenaId, String playerArena) {
        return sameArena(arenaId, playerArena);
    }

    /**
     * Validates a packet recipient list: only players whose arena equals the sending arena may stay
     * on it. Used by the clone renderers before anything is written to a connection.
     */
    public static List<UUID> filterRecipients(String arenaId, List<UUID> candidates,
                                              java.util.function.Function<UUID, String> arenaOf) {
        if (candidates == null) {
            return List.of();
        }
        List<UUID> out = new java.util.ArrayList<>(candidates.size());
        for (UUID candidate : candidates) {
            if (candidate != null && sameArena(arenaId, arenaOf == null ? null : arenaOf.apply(candidate))) {
                out.add(candidate);
            }
        }
        return out;
    }

    /**
     * Whether a block change at the given location belongs to the arena.
     *
     * <p>Blocks are only ever touched inside the arena footprint; this is the guard used by the
     * listener to keep players (and other plugins) from editing an arena, and it is also the check
     * the arena performs before journaling a block.</p>
     */
    public static boolean ownsBlock(String arenaId, String blockArena, double distanceFromCenter,
                                    double radius) {
        if (!sameArena(arenaId, blockArena)) {
            return false;
        }
        return distanceFromCenter <= radius + 1.0E-6;
    }
}
