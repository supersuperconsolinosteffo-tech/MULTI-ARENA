package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The party registry: at most one party per player, and only one party can claim a player.
 *
 * <p>Same shape and the same guarantees as {@link ArenaRegistry}: a player is either in one party or in
 * none, a leader transfer can never leave two leaders, and every operation reports an outcome instead of
 * silently doing nothing. Nothing here touches Bukkit, so invitations, declines, disconnects and
 * leadership transfers are all testable headlessly.</p>
 */
public final class PartyManager {

    /** What a party-wide quick-join must do, decided before any world state changes. */
    public enum PartyOutcome {
        READY, NOT_IN_PARTY, NOT_LEADER, EMPTY, NO_ARENA, NOT_ENOUGH_ROOM, CONFLICT
    }

    private final Map<UUID, Party> partiesByLeader = new LinkedHashMap<>();
    private final Map<UUID, UUID> partyOfPlayer = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();
    private int maxSize;

    /** Hard upper bound for a party, independent of the configuration file. */
    public static final int MAX_PARTY_SIZE = 16;

    public PartyManager(int maxSize) {
        this.maxSize = clampSize(maxSize);
    }

    /** Applies a new maximum size, clamped to {@code 2..16}. */
    public void maxSize(int value) {
        this.maxSize = clampSize(value);
    }

    public static int clampSize(int value) {
        return Math.max(2, Math.min(MAX_PARTY_SIZE, value));
    }

    public int maxSize() {
        return maxSize;
    }

    /** Party that contains the player, if any. */
    public Optional<Party> partyOf(UUID player) {
        UUID leader = player == null ? null : partyOfPlayer.get(player);
        return leader == null ? Optional.empty() : Optional.ofNullable(partiesByLeader.get(leader));
    }

    public boolean inParty(UUID player) {
        return player != null && partyOfPlayer.containsKey(player);
    }

    public List<Party> parties() {
        return List.copyOf(partiesByLeader.values());
    }

    public int partyCount() {
        return partiesByLeader.size();
    }

    /** Creates a party with the player as leader. Returns empty when the player already has one. */
    public Optional<Party> create(UUID leader) {
        if (leader == null || partyOfPlayer.containsKey(leader)) {
            return Optional.empty();
        }
        Party party = new Party(leader, maxSize);
        partiesByLeader.put(leader, party);
        partyOfPlayer.put(leader, leader);
        return Optional.of(party);
    }

    /** The party the invitation came from, used to accept/deny without re-sending the leader id. */
    public Optional<Party> invitingParty(UUID invited) {
        if (invited == null) {
            return Optional.empty();
        }
        for (Party party : partiesByLeader.values()) {
            if (party.isInvited(invited)) {
                return Optional.of(party);
            }
        }
        return Optional.empty();
    }

    /**
     * Accepts the invitation. The invite is consumed exactly once: a party already full, a player who
     * joined another party meanwhile, or a player whose invitation was revoked gets no membership.
     */
    public Party.Change accept(UUID player) {
        Optional<Party> inviting = invitingParty(player);
        if (inviting.isEmpty()) {
            return Party.Change.NOT_INVITED;
        }
        Party party = inviting.get();
        if (partyOfPlayer.containsKey(player)) {
            // The player is already in a party (their own, or one they accepted earlier): the stale
            // invitation is dropped instead of producing a second membership.
            party.revokeInvite(player);
            return Party.Change.ALREADY_MEMBER;
        }
        Party.Change change = party.accept(player);
        if (change == Party.Change.OK) {
            partyOfPlayer.put(player, party.leader());
        }
        return change;
    }

    public Party.Change deny(UUID player) {
        Optional<Party> inviting = invitingParty(player);
        return inviting.map(party -> party.deny(player)).orElse(Party.Change.NOT_INVITED);
    }

    /**
     * Removes a player from their party.
     *
     * <p>Leaving as leader disbands and promotes: if another member exists the oldest one becomes the
     * leader and inherits the party; otherwise the party disappears. A disconnect uses
     * {@link #disconnect(UUID)} instead, which keeps the slot for a rejoin.</p>
     */
    public Party.Change leave(UUID player) {
        Optional<Party> found = partyOf(player);
        if (found.isEmpty()) {
            return Party.Change.NOT_MEMBER;
        }
        Party party = found.get();
        if (party.isLeader(player)) {
            // A leader leaving does not destroy the group when somebody is left: the oldest remaining
            // member inherits it (and the reverse index is rebuilt around the new leader).
            UUID next = party.promoteNext().orElse(null);
            if (next == null) {
                disband(party);
                return Party.Change.OK;
            }
            party.removeMember(player);
            party.transferLeader(next);
            partyOfPlayer.remove(player);
            partiesByLeader.remove(player);
            partiesByLeader.put(next, party);
            reindex();
            return Party.Change.OK;
        }
        Party.Change change = party.leave(player);
        if (change == Party.Change.OK) {
            partyOfPlayer.remove(player);
        }
        return change;
    }

    /** Drops every member mapping and forgets the party. */
    public void disband(Party party) {
        if (party == null) {
            return;
        }
        partiesByLeader.remove(party.leader());
        for (UUID member : party.members()) {
            partyOfPlayer.remove(member);
        }
        party.clearInvites();
    }

    public boolean disband(UUID leader) {
        Optional<Party> party = partyOf(leader);
        if (party.isEmpty() || !party.get().isLeader(leader)) {
            return false;
        }
        disband(party.get());
        return true;
    }

    /**
     * Marks a player offline without destroying the party.
     *
     * <p>The membership stays so a reconnect lands the player back in the party, but the player no longer
     * holds a party slot reservation for matchmaking: {@link #onlineMembers(Party, java.util.function.Predicate)}
     * is what the quick-join checks.</p>
     */
    public Party.Change disconnect(UUID player) {
        if (player == null) {
            return Party.Change.NOT_MEMBER;
        }
        // Invitations addressed to an offline player would otherwise survive indefinitely and let a
        // later login join a party that has moved on; dropping them keeps the invite list meaningful.
        // This also applies to a player who is only invited (not a member yet).
        boolean invited = false;
        for (Party party : partiesByLeader.values()) {
            if (party.revokeInvite(player) == Party.Change.OK) {
                invited = true;
                break;
            }
        }
        return partyOf(player).isPresent() || invited ? Party.Change.OK : Party.Change.NOT_MEMBER;
    }


    /** Members that are actually online, in join order. */
    public List<UUID> onlineMembers(Party party, java.util.function.Predicate<UUID> online) {
        List<UUID> out = new ArrayList<>();
        if (party == null) {
            return out;
        }
        for (UUID member : party.memberList()) {
            if (online == null || online.test(member)) {
                out.add(member);
            }
        }
        return out;
    }

    /** Rebuilds the reverse index after a configuration change or a defensive reload. */
    public void reindex() {
        partyOfPlayer.clear();
        for (Party party : partiesByLeader.values()) {
            for (UUID member : party.members()) {
                partyOfPlayer.put(member, party.leader());
            }
        }
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    /** Every party that has at least one member in the given set (used by the arena-scoped messages). */
    public Set<UUID> membersIn(Set<UUID> candidates) {
        Set<UUID> out = new LinkedHashSet<>();
        if (candidates == null) {
            return out;
        }
        for (UUID candidate : candidates) {
            if (partyOfPlayer.containsKey(candidate)) {
                out.add(candidate);
            }
        }
        return out;
    }

    public void clear() {
        partiesByLeader.clear();
        partyOfPlayer.clear();
    }
}
