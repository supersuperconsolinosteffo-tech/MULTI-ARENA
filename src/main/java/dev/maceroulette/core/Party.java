package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * One party: a leader and its members, mirroring the small-network behaviour of BedWars1058.
 *
 * <p>Pure data with the invariants expressed as methods, so the whole invitation/leadership/disband
 * lifecycle can be tested without a server:</p>
 * <ul>
 *   <li>the leader is always a member;</li>
 *   <li>members are unique and keep their join order (stable UI);</li>
 *   <li>a party never exceeds the configured size;</li>
 *   <li>leadership transfers to the oldest remaining member when the leader leaves.</li>
 * </ul>
 */
public final class Party {

    /** Result of a membership change, so the caller can produce the right message. */
    public enum Change {
        OK, NOT_MEMBER, ALREADY_MEMBER, LEADER_CANNOT_LEAVE, FULL, EMPTY, NOT_LEADER, NOT_INVITED
    }

    private UUID leader;
    private final Set<UUID> members = new LinkedHashSet<>();
    private final Set<UUID> invited = new LinkedHashSet<>();
    private final int maxSize;

    public Party(UUID leader, int maxSize) {
        this.leader = leader;
        this.maxSize = Math.max(2, maxSize);
        if (leader != null) {
            members.add(leader);
        }
    }

    public UUID leader() {
        return leader;
    }

    public int maxSize() {
        return maxSize;
    }

    public Set<UUID> members() {
        return Set.copyOf(members);
    }

    public List<UUID> memberList() {
        return new ArrayList<>(members);
    }

    public int size() {
        return members.size();
    }

    public boolean isEmpty() {
        return members.isEmpty();
    }

    public boolean isLeader(UUID player) {
        return leader != null && leader.equals(player);
    }

    public boolean contains(UUID player) {
        return player != null && members.contains(player);
    }

    public boolean isInvited(UUID player) {
        return player != null && invited.contains(player);
    }

    public List<UUID> invitations() {
        return new ArrayList<>(invited);
    }

    public int freeSlots() {
        return Math.max(0, maxSize - members.size());
    }

    /** Invites a player. Duplicate and self invitations are refused. */
    public Change invite(UUID player) {
        if (player == null) {
            return Change.NOT_MEMBER;
        }
        if (members.contains(player)) {
            return Change.ALREADY_MEMBER;
        }
        if (members.size() >= maxSize) {
            return Change.FULL;
        }
        return invited.add(player) ? Change.OK : Change.ALREADY_MEMBER;
    }

    public Change revokeInvite(UUID player) {
        if (player == null || !invited.remove(player)) {
            return Change.NOT_INVITED;
        }
        return Change.OK;
    }

    /** Accepts an invitation. The invited set is consumed so a second accept cannot re-add. */
    public Change accept(UUID player) {
        if (player == null || !invited.contains(player)) {
            return Change.NOT_INVITED;
        }
        if (members.size() >= maxSize) {
            return Change.FULL;
        }
        invited.remove(player);
        members.add(player);
        return Change.OK;
    }

    public Change deny(UUID player) {
        return revokeInvite(player);
    }

    /**
     * Removes a member. The leader cannot leave through this method (the caller disbands or transfers
     * instead), which is what keeps "a party always has a leader" true.
     */
    public Change leave(UUID player) {
        if (player == null || !members.contains(player)) {
            return Change.NOT_MEMBER;
        }
        if (isLeader(player) && members.size() > 1) {
            return Change.LEADER_CANNOT_LEAVE;
        }
        if (isLeader(player)) {
            return Change.LEADER_CANNOT_LEAVE;
        }
        members.remove(player);
        return Change.OK;
    }

    /** The oldest remaining member becomes the leader (deterministic, no random promotion). */
    public Optional<UUID> promoteNext() {
        for (UUID member : members) {
            if (!member.equals(leader)) {
                return Optional.of(member);
            }
        }
        return Optional.empty();
    }

    /**
     * Hands leadership to an existing member.
     *
     * <p>Leadership transfer is a first-class operation rather than a random promotion, so a party whose
     * leader leaves keeps working: the next-oldest member inherits the group and its invitations, and no
     * player is ever left in a party whose leader is not a member.</p>
     *
     * @return true when the transfer happened
     */
    public boolean transferLeader(UUID next) {
        if (next == null || !members.contains(next)) {
            return false;
        }
        this.leader = next;
        return true;
    }

    /**
     * Removes a member unconditionally.
     *
     * <p>Only {@link PartyManager} uses this, and only after it has promoted a new leader: for every other
     * caller {@link #leave(UUID)} is the correct method because it enforces the leadership rule.</p>
     */
    boolean removeMember(UUID player) {
        return player != null && members.remove(player);
    }

    public void clearInvites() {
        invited.clear();
    }

    public boolean hasInvitationFrom(UUID player) {
        return isInvited(player);
    }
}
