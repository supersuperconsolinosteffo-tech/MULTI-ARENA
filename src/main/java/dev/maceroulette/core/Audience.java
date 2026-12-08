package dev.maceroulette.core;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The recipient list of everything one arena shows or sends: chat, sounds, titles, boss bars,
 * particles and every raw clone packet.
 *
 * <p>There is deliberately no "all online players" factory: an arena-scoped audience can only be
 * built from the arena's own player index, and {@link #filter} removes anybody who does not belong
 * to that arena. Every renderer, UI helper and packet path goes through this type, which is what
 * makes it structurally impossible for a clone of arena A to reach a player of arena B.</p>
 */
public final class Audience {

    private final String arenaId;
    private final Set<UUID> members;

    private Audience(String arenaId, Set<UUID> members) {
        this.arenaId = ArenaIds.normalise(arenaId);
        this.members = members;
    }

    /** An audience built from the arena's current member list. */
    public static Audience of(String arenaId, Collection<UUID> members) {
        Set<UUID> copy = new LinkedHashSet<>();
        if (members != null) {
            for (UUID member : members) {
                if (member != null) {
                    copy.add(member);
                }
            }
        }
        return new Audience(arenaId, copy);
    }

    /** Empty audience (a disposed arena, a match that ended). */
    public static Audience empty(String arenaId) {
        return new Audience(arenaId, Set.of());
    }

    /**
     * The audience restricted to players that really belong to {@code arenaId}.
     *
     * <p>A caller that hands over a wider list (for example "these are the players I am about to
     * affect") gets only the arena's own members back. Filtering, not trusting, is the contract.</p>
     */
    public static Audience ofMembers(String arenaId, Collection<UUID> candidates,
                                     Collection<UUID> arenaMembers) {
        Set<UUID> allowed = new LinkedHashSet<>();
        if (arenaMembers != null) {
            allowed.addAll(arenaMembers);
        }
        return of(arenaId, intersect(candidates, allowed));
    }

    private static Set<UUID> intersect(Collection<UUID> candidates, Set<UUID> allowed) {
        Set<UUID> out = new LinkedHashSet<>();
        if (candidates == null) {
            return out;
        }
        for (UUID candidate : candidates) {
            if (candidate != null && allowed.contains(candidate)) {
                out.add(candidate);
            }
        }
        return out;
    }

    public String arenaId() {
        return arenaId;
    }

    /** Copy of the recipients. */
    public Set<UUID> viewers() {
        return Set.copyOf(members);
    }

    public List<UUID> viewerList() {
        return List.copyOf(members);
    }

    public boolean contains(UUID player) {
        return player != null && members.contains(player);
    }

    public int size() {
        return members.size();
    }

    public boolean isEmpty() {
        return members.isEmpty();
    }

    /** Members minus one player (the actor, who usually gets a different message). */
    public Audience except(UUID player) {
        Set<UUID> out = new LinkedHashSet<>(members);
        out.remove(player);
        return new Audience(arenaId, out);
    }

    /** Members plus one player - only while that player really belongs to this arena. */
    public Audience including(UUID player, Collection<UUID> arenaMembers) {
        if (player == null || arenaMembers == null || !arenaMembers.contains(player)) {
            return this;
        }
        Set<UUID> out = new LinkedHashSet<>(members);
        out.add(player);
        return new Audience(arenaId, out);
    }

    /** True when a candidate would receive something sent to this audience. */
    public static boolean wouldReach(Audience audience, UUID candidate) {
        return audience != null && audience.contains(candidate);
    }

    @Override
    public String toString() {
        return "Audience{" + arenaId + " viewers=" + members.size() + "}";
    }
}
