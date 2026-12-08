package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The "which arena should receive these players" decisions, in one testable place.
 *
 * <p>Three callers share these rules - {@code /mr join} (one player), the arena selector's quick-join and
 * {@code /party join} (a whole group) - and they must never disagree. Keeping the decision here means the
 * "fullest arena first, never split a party, never trust a stale count" rules are asserted once, headlessly,
 * instead of being re-implemented inside a command.</p>
 */
public final class Matchmaking {

    private Matchmaking() {
    }

    /**
     * The arena that should receive a single player.
     *
     * <p>Delegates to {@link ArenaRegistry#findBestArena(Collection)} so the single-player and the GUI
     * quick-join behaviour cannot drift apart.</p>
     */
    public static Optional<ArenaSnapshot> forSinglePlayer(Collection<ArenaSnapshot> snapshots) {
        return ArenaRegistry.findBestArena(snapshots);
    }

    /** Why a group could not be placed. */
    public enum GroupOutcome { PLACED, NO_ARENA, NOT_ENOUGH_ROOM, EMPTY_GROUP }

    /** The result of asking for a group placement. */
    public record GroupPlacement(GroupOutcome outcome, ArenaSnapshot arena, int size, int bestRoom) {

        public GroupPlacement {
            outcome = outcome == null ? GroupOutcome.NO_ARENA : outcome;
        }

        public boolean placed() {
            return outcome == GroupOutcome.PLACED && arena != null;
        }

        /** A short, honest explanation for the player (never "try again later" when nothing is open). */
        public String describe() {
            return switch (outcome) {
                case PLACED -> "placed in " + arena.id();
                case EMPTY_GROUP -> "the group has no online member";
                case NOT_ENOUGH_ROOM -> "no arena has " + size + " free slots (best room: " + bestRoom + ")";
                case NO_ARENA -> "no arena is accepting players";
            };
        }
    }

    /**
     * The arena that can take a whole group, or an explanation.
     *
     * <p>The group is treated as one unit: an arena is only eligible when it has <em>all</em> the slots at
     * once, because moving half a party and leaving the rest in the lobby would break the promise the
     * party system makes. Among the eligible arenas the fullest one wins (the same fill-first rule the
     * single-player quick-join uses), with the arena id as a deterministic tie-break.</p>
     */
    public static GroupPlacement forGroup(Collection<ArenaSnapshot> snapshots, int size) {
        if (size <= 0) {
            return new GroupPlacement(GroupOutcome.EMPTY_GROUP, null, size, 0);
        }
        int bestRoom = 0;
        boolean anyCandidate = false;
        List<ArenaSnapshot> placed = new ArrayList<>();
        for (ArenaSnapshot snapshot : ArenaRegistry.sorted(snapshots == null ? List.of() : snapshots)) {
            if (!snapshot.enabled() || !snapshot.available() || !snapshot.state().isMatchmakingEligible()) {
                continue;
            }
            anyCandidate = true;
            int room = snapshot.maxPlayers() - snapshot.players();
            bestRoom = Math.max(bestRoom, room);
            if (room >= size) {
                placed.add(snapshot);
            }
        }
        if (!anyCandidate) {
            return new GroupPlacement(GroupOutcome.NO_ARENA, null, size, 0);
        }
        if (placed.isEmpty()) {
            return new GroupPlacement(GroupOutcome.NOT_ENOUGH_ROOM, null, size, bestRoom);
        }
        // ArenaRegistry.sorted() is id-ordered; pick the fullest, then the lowest id.
        ArenaSnapshot best = placed.get(0);
        for (ArenaSnapshot candidate : placed) {
            if (candidate.players() > best.players()) {
                best = candidate;
            }
        }
        return new GroupPlacement(GroupOutcome.PLACED, best, size, bestRoom);
    }

    /**
     * Re-validates an arena chosen earlier (a click on a menu, a queued quick-join).
     *
     * <p>Never trust the snapshot a GUI was drawn from: between opening and clicking, an arena can fill
     * up, start or be disabled. The caller asks again with the current state and gets a reason instead of
     * a broken join.</p>
     */
    public static Optional<String> refuseReason(ArenaSnapshot current, int requiredSlots) {
        if (current == null) {
            return Optional.of("the arena no longer exists");
        }
        if (!current.enabled()) {
            return Optional.of("the arena is disabled");
        }
        if (!current.available()) {
            return Optional.of("the arena is not available right now");
        }
        if (!current.state().isMatchmakingEligible()) {
            return Optional.of("the arena is " + current.state());
        }
        if (current.maxPlayers() - current.players() < Math.max(1, requiredSlots)) {
            return Optional.of("the arena has " + Math.max(0, current.maxPlayers() - current.players())
                    + " free slot(s) but " + Math.max(1, requiredSlots) + " are needed");
        }
        return Optional.empty();
    }
}
