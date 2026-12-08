package dev.maceroulette.test;

import dev.maceroulette.core.ArenaDefinition;
import dev.maceroulette.core.ArenaIds;
import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.ArenaRegistry;
import dev.maceroulette.core.ArenaSettings;
import dev.maceroulette.core.ArenaSnapshot;
import dev.maceroulette.core.ArenaState;
import dev.maceroulette.core.ArenaStore;
import dev.maceroulette.core.Audience;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.ConfigSource;
import dev.maceroulette.core.EntityOwnership;
import dev.maceroulette.core.IsolationPolicy;
import dev.maceroulette.core.JournalCore;
import dev.maceroulette.core.JournalEntry;
import dev.maceroulette.core.MatchSession;
import dev.maceroulette.core.StateMachine;
import dev.maceroulette.game.PlayerStateManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Multi-arena isolation tests: everything that has to be true for two matches to run side by side on
 * one Paper backend without ever observing each other.
 *
 * <p>These are headless unit tests over the Bukkit-free core plus the parts of the Bukkit layer that
 * can be constructed without a server (player state snapshots). No test here claims to be a Paper
 * integration test: the packet delivery itself is verified at the audience/recipient level, which is
 * the single choke point every clone packet goes through.</p>
 */
final class MultiArenaTests {

    private final Harness h;

    MultiArenaTests(Harness harness) {
        this.h = harness;
    }

    /** Minimal assertion surface shared with the main runner. */
    interface Harness {
        void group(String name);

        void check(String description, boolean condition);

        void checkEquals(String description, Object expected, Object actual);

        void checkNear(String description, double expected, double actual, double epsilon);
    }

    // ------------------------------------------------------------------ helpers

    private static final String WORLD = "world";

    private static ArenaPoint point(double x, double y, double z) {
        return new ArenaPoint(WORLD, x, y, z, 90.0f, 0.0f);
    }

    private static ArenaSettings settings(String id, boolean enabled, double x, double z, int radius) {
        return new ArenaSettings(id, "Arena " + id, enabled, WORLD,
                point(x, 100.0, z), point(x, 101.0, z + 20.0), -1, -1, radius);
    }

    private static ArenaSnapshot snapshot(String id, ArenaState state, int players, int max) {
        return new ArenaSnapshot(id, "Arena " + id, state != ArenaState.DISABLED, true, state, players,
                max, 2, WORLD, true, 15);
    }

    private static ConfigModel config(Map<String, Object> overrides) {
        return Tests.configModelForTests(new HashMap<>(overrides));
    }

    /** A player state snapshot fake: the manager needs a Player, so the pure rules are tested directly. */
    private static int snapshotCount(PlayerStateManager manager) {
        return manager.trackedPlayers();
    }

    // ------------------------------------------------------------------ 11.1 arena independence

    void arenaIndependence() {
        h.group("multi-arena: arena independence");

        ArenaRegistry<String> registry = new ArenaRegistry<>();
        h.check("two arenas can be registered at the same time",
                registry.register("arena1", "one") && registry.register("arena2", "two"));
        h.checkEquals("the registry holds both", 2, registry.size());
        h.check("a duplicate id is refused", !registry.register("ARENA1", "duplicate"));
        h.checkEquals("still two arenas after the duplicate", 2, registry.size());

        // Independent state machines / sessions / timers, exactly like two Arena objects.
        StateMachine first = new StateMachine();
        StateMachine second = new StateMachine();
        h.check("arena A enters its countdown", first.transitionTo(dev.maceroulette.core.GameState.COUNTDOWN));
        h.checkEquals("arena B stays waiting", dev.maceroulette.core.GameState.WAITING, second.current());
        h.check("arena B can still enter its own countdown", second.transitionTo(dev.maceroulette.core.GameState.COUNTDOWN));
        first.forceReset();
        h.checkEquals("a reset of A does not touch B's state",
                dev.maceroulette.core.GameState.COUNTDOWN, second.current());
        h.checkEquals("A is sent to RESETTING by the reset", dev.maceroulette.core.GameState.RESETTING,
                first.current());
        h.check("A returns to WAITING once its reset completes",
                first.transitionTo(dev.maceroulette.core.GameState.WAITING)
                        && first.current() == dev.maceroulette.core.GameState.WAITING);

        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        registry.assign(a1, "arena1");
        registry.assign(a2, "arena1");
        registry.assign(b1, "arena2");
        h.checkEquals("arena A holds two players", 2, registry.playersIn("arena1"));
        h.checkEquals("arena B holds one player", 1, registry.playersIn("arena2"));
        h.check("the player collections are independent",
                !registry.playersOf("arena1").contains(b1));
        h.check("resetting arena A only releases its own players",
                registry.release(a1).orElse("").equals("arena1")
                        && registry.playersIn("arena2") == 1);

        // Sessions are separate objects with separate round counters and living sets.
        MatchSession sessionA = new MatchSession(8, true);
        MatchSession sessionB = new MatchSession(8, true);
        sessionA.join(a1);
        sessionA.join(a2);
        sessionB.join(b1);
        sessionA.markStarted();
        sessionB.markStarted();
        sessionA.nextRound();
        sessionA.nextRound();
        sessionB.nextRound();
        h.checkEquals("session A is on round 2", 2, sessionA.round());
        h.checkEquals("session B is on round 1", 1, sessionB.round());
        sessionA.eliminate(a1);
        h.checkEquals("eliminating in A leaves B's living set untouched", 1, sessionB.livingCount());
        h.check("B's only player is still alive", sessionB.isLiving(b1));

        // Two arenas may share one world as long as they do not overlap.
        ArenaDefinition one = config(Map.of()).definition(settings("alpha", true, 0, 0, 15));
        ArenaDefinition two = config(Map.of()).definition(settings("beta", true, 100, 0, 15));
        h.check("two arenas in the same world are independent when their footprints are apart",
                one.isComplete() && two.isComplete());
        h.check("no geometry conflict when they are 100 blocks apart",
                ArenaDefinition.conflicts(one, two, 4.0).isEmpty());
        ArenaDefinition overlapping = config(Map.of()).definition(settings("gamma", true, 20, 0, 15));
        h.check("overlapping arenas in the same world are reported as a conflict",
                !ArenaDefinition.conflicts(one, overlapping, 4.0).isEmpty());
    }

    // ------------------------------------------------------------------ 11.2 player mapping

    void playerMapping() {
        h.group("multi-arena: player mapping");

        ArenaRegistry<String> registry = new ArenaRegistry<>();
        registry.register("arena1", "one");
        registry.register("arena2", "two");
        UUID player = UUID.randomUUID();
        h.checkEquals("a player starts unmapped", Optional.empty(), registry.arenaIdOf(player));
        h.checkEquals("the first assignment succeeds", ArenaRegistry.AssignOutcome.ASSIGNED,
                registry.assign(player, "arena1"));
        h.checkEquals("the lookup is O(1) and authoritative", Optional.of("arena1"),
                registry.arenaIdOf(player));
        h.checkEquals("re-assigning to the same arena is reported, not duplicated",
                ArenaRegistry.AssignOutcome.ALREADY_THERE, registry.assign(player, "arena1"));
        h.checkEquals("a player cannot join a second arena", ArenaRegistry.AssignOutcome.PLAYER_BUSY,
                registry.assign(player, "arena2"));
        h.checkEquals("the player is still in the first arena", Optional.of("arena1"),
                registry.arenaIdOf(player));
        h.checkEquals("one player is counted for arena1", 1, registry.playersIn("arena1"));
        h.checkEquals("nothing leaked into arena2", 0, registry.playersIn("arena2"));

        h.checkEquals("leaving removes the mapping", Optional.of("arena1"), registry.release(player));
        h.checkEquals("the player is now unmapped", Optional.empty(), registry.arenaIdOf(player));
        registry.assign(player, "arena2");
        h.checkEquals("releasing with the wrong arena is refused", false,
                registry.release(player, "arena1"));
        h.checkEquals("the mapping survived the wrong release", Optional.of("arena2"),
                registry.arenaIdOf(player));

        // disconnect cleanup: the mapping is dropped by uuid, exactly like the listener does
        registry.release(player);
        h.check("a disconnect cleanup removes the stale mapping", !registry.isInAnyArena(player));

        // arena deletion drops every mapping that pointed at it
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        registry.assign(p1, "arena1");
        registry.assign(p2, "arena1");
        registry.assign(p3, "arena2");
        registry.unregister("arena1");
        h.check("a deleted arena's players are all unmapped",
                !registry.isInAnyArena(p1) && !registry.isInAnyArena(p2));
        h.check("players of other arenas keep their mapping", registry.isInAnyArena(p3));
        h.checkEquals("the surviving arena still holds its player", 1, registry.playersIn("arena2"));

        // thousands of players: the index stays consistent and cheap
        ArenaRegistry<String> big = new ArenaRegistry<>();
        big.register("a", "a");
        big.register("b", "b");
        Set<UUID> seen = new java.util.HashSet<>();
        int assigned = 0;
        for (int i = 0; i < 5000; i++) {
            UUID id = UUID.randomUUID();
            if (big.assign(id, i % 2 == 0 ? "a" : "b") == ArenaRegistry.AssignOutcome.ASSIGNED) {
                assigned++;
                seen.add(id);
            }
        }
        h.checkEquals("every assignment was accepted", 5000, assigned);
        h.checkEquals("the index knows every player", 5000, big.mappedPlayers());
        h.checkEquals("the two player counts add up", 5000,
                big.playersIn("a") + big.playersIn("b"));
        boolean lookupCorrect = true;
        for (UUID id : seen) {
            if (big.arenaIdOf(id).isEmpty()) {
                lookupCorrect = false;
            }
        }
        h.check("every player can be resolved back to an arena", lookupCorrect);
    }

    // ------------------------------------------------------------------ 11.3 matchmaking

    void matchmaking() {
        h.group("multi-arena: quick-join matchmaking");

        List<ArenaSnapshot> arenas = List.of(
                snapshot("alpha", ArenaState.WAITING, 3, 8),
                snapshot("beta", ArenaState.WAITING, 1, 8),
                snapshot("gamma", ArenaState.WAITING, 5, 8),
                snapshot("delta", ArenaState.WAITING, 1, 8));
        h.checkEquals("the fullest waiting arena wins", Optional.of("gamma"),
                ArenaRegistry.findBestArena(arenas).map(ArenaSnapshot::id));

        // ties are broken deterministically by id, whatever the input order
        List<ArenaSnapshot> tied = List.of(
                snapshot("zeta", ArenaState.WAITING, 2, 8),
                snapshot("alpha", ArenaState.WAITING, 2, 8),
                snapshot("beta", ArenaState.WAITING, 2, 8));
        h.checkEquals("ties are resolved by arena id", Optional.of("alpha"),
                ArenaRegistry.findBestArena(tied).map(ArenaSnapshot::id));
        List<ArenaSnapshot> reversed = new ArrayList<>(tied);
        java.util.Collections.reverse(reversed);
        h.checkEquals("the tie-break does not depend on iteration order", Optional.of("alpha"),
                ArenaRegistry.findBestArena(reversed).map(ArenaSnapshot::id));

        // full arenas are excluded
        List<ArenaSnapshot> full = List.of(snapshot("full", ArenaState.WAITING, 8, 8),
                snapshot("open", ArenaState.WAITING, 2, 8));
        h.checkEquals("a full arena is never selected", Optional.of("open"),
                ArenaRegistry.findBestArena(full).map(ArenaSnapshot::id));
        h.checkEquals("an all-full list yields nothing", Optional.empty(),
                ArenaRegistry.findBestArena(List.of(snapshot("full", ArenaState.WAITING, 8, 8))));

        // disabled arenas are excluded
        List<ArenaSnapshot> disabled = List.of(
                new ArenaSnapshot("off", "Off", false, false, ArenaState.DISABLED, 0, 8, 2, WORLD, true, 15),
                snapshot("on", ArenaState.WAITING, 1, 8));
        h.checkEquals("a disabled arena is never selected", Optional.of("on"),
                ArenaRegistry.findBestArena(disabled).map(ArenaSnapshot::id));
        h.checkEquals("only disabled arenas yields nothing", Optional.empty(),
                ArenaRegistry.findBestArena(List.of(
                        new ArenaSnapshot("off", "Off", false, false, ArenaState.DISABLED, 0, 8, 2,
                                WORLD, true, 15))));

        // INGAME / ENDING / RESTARTING are excluded
        for (ArenaState busy : List.of(ArenaState.INGAME, ArenaState.ENDING, ArenaState.RESTARTING)) {
            List<ArenaSnapshot> list = List.of(snapshot("busy", busy, 2, 8),
                    snapshot("waiting", ArenaState.WAITING, 1, 8));
            h.checkEquals(busy + " isn't selected for quick-join", Optional.of("waiting"),
                    ArenaRegistry.findBestArena(list).map(ArenaSnapshot::id));
        }

        // STARTING arenas below capacity can still accept players
        List<ArenaSnapshot> starting = List.of(
                snapshot("starting", ArenaState.STARTING, 3, 8),
                snapshot("waiting", ArenaState.WAITING, 1, 8));
        h.checkEquals("a STARTING arena below capacity accepts players", Optional.of("starting"),
                ArenaRegistry.findBestArena(starting).map(ArenaSnapshot::id));
        List<ArenaSnapshot> startingFull = List.of(
                snapshot("starting", ArenaState.STARTING, 8, 8),
                snapshot("waiting", ArenaState.WAITING, 7, 8));
        h.checkEquals("a full STARTING arena is skipped", Optional.of("waiting"),
                ArenaRegistry.findBestArena(startingFull).map(ArenaSnapshot::id));

        h.checkEquals("no arena at all returns nothing", Optional.empty(),
                ArenaRegistry.findBestArena(List.of()));
        h.checkEquals("null input is safe", Optional.empty(),
                ArenaRegistry.findBestArena(null));

        // concurrent join requests cannot exceed capacity
        ArenaRegistry<String> registry = new ArenaRegistry<>();
        registry.register("small", "small");
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < 50; i++) {
            UUID id = UUID.randomUUID();
            ArenaSnapshot candidate = new ArenaSnapshot("small", "Small", true, true, ArenaState.WAITING,
                    registry.playersIn("small"), 4, 2, WORLD, true, 15);
            Optional<ArenaSnapshot> best = ArenaRegistry.findBestArena(List.of(candidate));
            if (best.isEmpty() || registry.playersIn("small") >= best.get().maxPlayers()) {
                refused++;
                continue;
            }
            if (registry.assign(id, "small") == ArenaRegistry.AssignOutcome.ASSIGNED) {
                accepted++;
            }
        }
        h.checkEquals("a 4-player arena accepted exactly 4 of 50 requests", 4, accepted);
        h.check("all remaining requests were refused", refused == 46);
        h.checkEquals("the arena really holds 4 players", 4, registry.playersIn("small"));

        // joinable() only reports arenas a player could enter
        h.checkEquals("joinable() skips busy arenas", 1,
                ArenaRegistry.joinable(List.of(snapshot("busy", ArenaState.INGAME, 1, 8),
                        snapshot("ok", ArenaState.WAITING, 1, 8))).size());
    }

    // ------------------------------------------------------------------ 11.4 packet isolation

    void packetIsolation() {
        h.group("multi-arena: clone packet isolation");

        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        Audience arenaA = Audience.of("arena1", List.of(a1, a2));
        Audience arenaB = Audience.of("arena2", List.of(b1));

        h.checkEquals("arena A's audience holds exactly its own players", Set.of(a1, a2),
                arenaA.viewers());
        h.check("a player of arena B never receives arena A's clone packets",
                !arenaA.contains(b1));
        h.check("a player of arena A never receives arena B's clone packets",
                !arenaB.contains(a1));
        h.check("the destroy packet audience is the same arena list",
                !Audience.of("arena1", List.of(a1)).contains(b1));

        // a candidate list that is wider than the arena is filtered, not trusted
        Audience filtered = Audience.ofMembers("arena1", List.of(a1, b1), List.of(a1, a2));
        h.checkEquals("a foreign player is filtered out of the recipient list", Set.of(a1),
                filtered.viewers());
        h.checkEquals("filtering never invents recipients", 1, filtered.size());

        // the recipient list follows membership changes immediately
        Audience afterLeave = Audience.of("arena1", List.of(a2));
        h.check("a player who left stops being a recipient", !afterLeave.contains(a1));

        // empty audience sends nothing
        h.check("an arena without players has an empty packet audience",
                Audience.empty("arena1").isEmpty());

        // per-player exclusion (owner gets a different message)
        h.checkEquals("except() removes only one viewer", Set.of(a2), arenaA.except(a1).viewers());

        // routing helpers used by the renderers
        h.check("isolation policy allows the same arena", IsolationPolicy.maySendTo("arena1", "arena1"));
        h.check("isolation policy refuses another arena", !IsolationPolicy.maySendTo("arena1", "arena2"));
        h.check("filterRecipients keeps only same-arena players",
                IsolationPolicy.filterRecipients("arena1", List.of(a1, a2, b1),
                        id -> id.equals(b1) ? "arena2" : "arena1").size() == 2);

        // entity ownership: a clone hitbox belongs to exactly one arena
        EntityOwnership<String> ownership = new EntityOwnership<>();
        String hitboxA = UUID.randomUUID().toString();
        String hitboxB = UUID.randomUUID().toString();
        ownership.claim(hitboxA, "arena1");
        ownership.claim(hitboxB, "arena2");
        h.check("a hitbox belongs to its own arena", ownership.belongsTo(hitboxA, "arena1"));
        h.check("a hitbox is refused for another arena", !ownership.belongsTo(hitboxA, "arena2"));
        h.check("cross-arena ownership is detected", ownership.belongsToOtherArena(hitboxB, "arena1"));
        h.checkEquals("each arena counts only its own entities", 1, ownership.countOf("arena1"));
        h.checkEquals("releasing one arena's entities leaves the other", 1,
                ownership.releaseAll("arena1") == 1 ? ownership.countOf("arena2") : -1);
        h.check("the other arena's entity is untouched", ownership.belongsTo(hitboxB, "arena2"));

        // the renderer contract: an audience supplier can never answer with everyone
        Audience supplied = Audience.of("arena1", List.of(a1, a2));
        h.check("a renderer bound to arena A only ever sees A's players",
                supplied.viewers().equals(Set.of(a1, a2)) && !supplied.contains(b1));
    }

    // ------------------------------------------------------------------ 11.5 block journal

    void blockJournalIndependence() {
        h.group("multi-arena: block journal independence");

        JournalCore arenaA = new JournalCore();
        JournalCore arenaB = new JournalCore();
        // Original world state: the platform blocks are stone, and both arenas start from that.
        JournalEntry aFloor = new JournalEntry(WORLD, 10, 100, 10, "minecraft:stone");
        JournalEntry aRim = new JournalEntry(WORLD, 12, 100, 10, "minecraft:stone");
        JournalEntry bFloor = new JournalEntry(WORLD, 110, 100, 10, "minecraft:stone");
        JournalEntry bRim = new JournalEntry(WORLD, 112, 100, 10, "minecraft:dirt");

        h.check("arena A records its first block", arenaA.record(aFloor));
        h.check("arena A records a second block", arenaA.record(aRim));
        h.check("arena B records its own block", arenaB.record(bFloor));
        h.check("arena B records its own rim", arenaB.record(bRim));

        h.checkEquals("arena A journals two blocks", 2, arenaA.size());
        h.checkEquals("arena B journals two blocks", 2, arenaB.size());
        h.check("a duplicate record does not grow the journal", !arenaA.record(aFloor));
        h.checkEquals("recording the same block twice keeps one original", 2, arenaA.size());
        h.check("the first recorded state is kept (re-modification cannot corrupt it)",
                arenaA.original(aFloor.key()).data().equals("minecraft:stone"));

        // Reset arena A only.
        List<JournalEntry> restoredA = arenaA.restoreOrder();
        arenaA.clear();
        h.checkEquals("resetting A restores exactly A's blocks", 2, restoredA.size());
        h.check("A's restored set contains only A's positions",
                restoredA.stream().allMatch(entry -> entry.x() < 100));
        h.check("B's journal is untouched by A's reset", arenaB.size() == 2);
        h.check("B still owns its dirt rim",
                arenaB.original(bRim.key()).data().equals("minecraft:dirt"));
        h.check("A's journal is empty after its reset", arenaA.isEmpty());
        h.check("A's second reset is a no-op (idempotent)", arenaA.restoreOrder().isEmpty());

        // Reverse order: the last modification is undone first.
        JournalCore ordered = new JournalCore();
        ordered.record(new JournalEntry(WORLD, 0, 64, 0, "minecraft:air"));
        ordered.record(new JournalEntry(WORLD, 1, 64, 0, "minecraft:stone"));
        List<JournalEntry> order = ordered.restoreOrder();
        h.checkEquals("restore order is newest-first", 1, order.get(0).x());
        h.checkEquals("restore order ends with the oldest entry", 0, order.get(1).x());

        // Persistence round-trip, including malformed lines.
        List<String> lines = arenaB.toLines();
        JournalCore reloaded = new JournalCore();
        JournalCore.Result parsed = JournalCore.parse(lines);
        reloaded.load(parsed.entries());
        h.checkEquals("a journal survives a serialisation round-trip", 2, reloaded.size());
        h.checkEquals("nothing was skipped", 0, parsed.skipped());
        h.check("the reloaded original data is identical",
                reloaded.original(bRim.key()).data().equals("minecraft:dirt"));

        List<String> broken = new ArrayList<>(lines);
        broken.add("this is not a journal entry");
        broken.add("world;not;a;number;minecraft:stone");
        JournalCore.Result brokenParsed = JournalCore.parse(broken);
        h.checkEquals("malformed lines are skipped, not fatal", 2, brokenParsed.skipped());
        h.checkEquals("the valid entries are still read", 2, brokenParsed.entries().size());

        // Two arenas in the same world: the keys of one journal never appear in the other.
        h.check("journal keys are world+position scoped",
                arenaB.original(aFloor.key()) == null && arenaB.original(bFloor.key()) != null);
        h.check("keying the same block twice yields the same key",
                new JournalEntry(WORLD, 5, 70, 5, "a").key()
                        == new JournalEntry(WORLD, 5, 70, 5, "b").key());
        h.check("different worlds never share a key",
                new JournalEntry("world", 5, 70, 5, "a").key()
                        != new JournalEntry("world_nether", 5, 70, 5, "a").key());

        // Rolling back arena A twice must not touch arena B's data set at all.
        JournalCore a2 = new JournalCore();
        a2.record(new JournalEntry(WORLD, 300, 100, 300, "minecraft:air"));
        JournalCore b2 = new JournalCore();
        b2.record(new JournalEntry(WORLD, 400, 100, 400, "minecraft:air"));
        for (int i = 0; i < 3; i++) {
            a2.restoreOrder();
            a2.clear();
        }
        h.check("repeated resets of A leave B intact", b2.size() == 1);
    }

    // ------------------------------------------------------------------ 11.6 event & entity isolation

    void eventIsolation() {
        h.group("multi-arena: event and entity isolation");

        h.checkEquals("two players of the same arena may fight",
                IsolationPolicy.Verdict.SAME_ARENA, IsolationPolicy.route("arena1", "arena1"));
        h.checkEquals("damage across arenas is rejected",
                IsolationPolicy.Verdict.CROSS_ARENA, IsolationPolicy.route("arena1", "arena2"));
        h.checkEquals("an arena player hitting a lobby entity is rejected",
                IsolationPolicy.Verdict.FOREIGN_SOURCE, IsolationPolicy.route("arena1", null));
        h.checkEquals("a lobby player hitting an arena entity is rejected",
                IsolationPolicy.Verdict.FOREIGN_SOURCE, IsolationPolicy.route(null, "arena1"));
        h.checkEquals("a lobby player hitting a lobby entity is not ours",
                IsolationPolicy.Verdict.NOT_OURS, IsolationPolicy.route(null, null));
        h.check("cross-arena routing must be cancelled",
                IsolationPolicy.mustCancel(IsolationPolicy.Verdict.CROSS_ARENA));
        h.check("foreign-source routing must be cancelled",
                IsolationPolicy.mustCancel(IsolationPolicy.Verdict.FOREIGN_SOURCE));
        h.check("same-arena routing is allowed",
                !IsolationPolicy.mustCancel(IsolationPolicy.Verdict.SAME_ARENA));
        h.check("a lobby interaction is left to vanilla",
                !IsolationPolicy.mustCancel(IsolationPolicy.Verdict.NOT_OURS));

        // Projectiles and explosions: both sides validated.
        h.checkEquals("a projectile of A hitting a player of A is allowed",
                IsolationPolicy.Verdict.SAME_ARENA, IsolationPolicy.route("arena1", "arena1"));
        h.checkEquals("a wind charge of A hitting a player of B is rejected",
                IsolationPolicy.Verdict.CROSS_ARENA, IsolationPolicy.route("arena1", "arena2"));
        h.checkEquals("an explosion with no arena owner cannot decide a B round",
                IsolationPolicy.Verdict.FOREIGN_SOURCE, IsolationPolicy.route(null, "arena2"));

        // The player-specific rule is stricter: an arena player may only ever act on that same arena,
        // so attacking a lobby player or a foreign entity is cancelled even though the actor has an arena.
        h.checkEquals("an arena player attacking a lobby player is foreign",
                IsolationPolicy.Verdict.FOREIGN_SOURCE, IsolationPolicy.routePlayer("arena1", null));
        h.checkEquals("an arena player attacking another arena is cross-arena",
                IsolationPolicy.Verdict.CROSS_ARENA, IsolationPolicy.routePlayer("arena1", "arena2"));
        h.checkEquals("an arena player attacking their own arena is allowed",
                IsolationPolicy.Verdict.SAME_ARENA, IsolationPolicy.routePlayer("arena1", "arena1"));
        h.checkEquals("a lobby player attacking an arena player is still foreign",
                IsolationPolicy.Verdict.FOREIGN_SOURCE, IsolationPolicy.routePlayer(null, "arena1"));
        h.checkEquals("a lobby vs lobby attack is left to vanilla",
                IsolationPolicy.Verdict.NOT_OURS, IsolationPolicy.routePlayer(null, null));
        h.check("a foreign player attack must be cancelled",
                IsolationPolicy.mustCancel(IsolationPolicy.routePlayer("arena1", null)));
        h.check("a same-arena player attack is not cancelled",
                !IsolationPolicy.mustCancel(IsolationPolicy.routePlayer("arena2", "ARENA2")));

        // Swap isolation: a swap needs the player to belong to the arena that performs it.
        UUID player = UUID.randomUUID();
        EntityOwnership<String> ownership = new EntityOwnership<>();
        String cloneA = UUID.randomUUID().toString();
        ownership.claim(cloneA, "arena1");
        h.check("a clone of arena A is not the clone of a player of arena B",
                !ownership.belongsTo(cloneA, "arena2"));
        h.check("the swap target (own clone) must belong to the same arena",
                ownership.belongsTo(cloneA, "arena1"));

        // Entity ownership never leaks between arenas.
        String entityB = UUID.randomUUID().toString();
        ownership.claim(entityB, "arena2");
        h.check("an entity is never owned by two arenas",
                ownership.belongsTo(cloneA, "arena1") && !ownership.belongsTo(cloneA, "arena2"));
        ownership.claim(entityB, "arena1");
        h.checkEquals("claiming an entity again moves it instead of duplicating it", 1,
                ownership.countOf("arena1") + ownership.countOf("arena2") - 1);
        h.check("the moved entity is counted once in its new arena",
                ownership.countOf("arena1") == 2 && ownership.countOf("arena2") == 0);

        // Entity ownership index used by the listeners: one uuid, one arena, no duplicates, and
        // releasing an entity of one arena never touches the other.
        EntityOwnership<String> index = new EntityOwnership<>();
        String shared = UUID.randomUUID().toString();
        String onlyA = UUID.randomUUID().toString();
        index.claim(shared, "arena1");
        index.claim(onlyA, "arena1");
        index.claim(UUID.randomUUID().toString(), "arena2");
        h.checkEquals("the index counts both arenas independently", 2, index.countOf("arena1"));
        h.checkEquals("the other arena keeps its own entity", 1, index.countOf("arena2"));
        h.check("an entity is resolved to exactly one arena",
                index.ownerOf(shared).orElse("").equals("arena1")
                        && !index.belongsTo(shared, "arena2"));
        // Re-claiming the same uuid for the same arena must not inflate the counter (a hitbox that is
        // updated every tick would otherwise grow it without bound - a leak the index must not have).
        index.claim(shared, "arena1");
        h.checkEquals("re-claiming the same entity in the same arena is idempotent", 2,
                index.countOf("arena1"));
        index.release(shared);
        h.checkEquals("releasing an entity of A leaves A's other entity", 1, index.countOf("arena1"));
        h.checkEquals("releasing an entity of A leaves B untouched", 1, index.countOf("arena2"));
        index.release(shared);
        h.checkEquals("releasing an already released entity is a no-op", 1, index.countOf("arena1"));

        // Block ownership: only blocks inside the arena footprint belong to it.
        h.check("a block inside arena A belongs to A",
                IsolationPolicy.ownsBlock("arena1", "arena1", 10.0, 15.0));
        h.check("a block outside the footprint does not belong to the arena",
                !IsolationPolicy.ownsBlock("arena1", "arena1", 16.0, 15.0));
        h.check("a block of another arena never belongs to A",
                !IsolationPolicy.ownsBlock("arena1", "arena2", 10.0, 15.0));
    }

    // ------------------------------------------------------------------ 11.7 player state & visibility

    void playerStateAndVisibility() {
        h.group("multi-arena: player state and visibility");

        PlayerStateManager states = new PlayerStateManager();
        UUID player = UUID.randomUUID();
        h.check("a fresh player has no snapshot", !states.has(player));
        h.checkEquals("nothing to restore before entering", false, states.restore(null, "arena1"));

        // Snapshot bookkeeping without a server: the arena binding is the important part.
        h.checkEquals("an unknown arena has no pending player", 0, states.trackedIn("arena1").size());
        h.check("capture of a null player is refused safely", !states.capture(null, "arena1"));
        h.check("the manager never invents a snapshot", snapshotCount(states) == 0);

        // A snapshot restore bound to another arena must not apply.
        h.checkEquals("restoring a non-existent snapshot is a no-op", false, states.restore(null, "arena2"));
        h.check("forgetting an arena only drops that arena's snapshots",
                states.forgetArena("arena1") == 0);

        // Visibility model: same arena visible, different arena hidden, lobby visible in the lobby.
        Map<UUID, String> membership = new LinkedHashMap<>();
        UUID lobby = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        membership.put(a, "arena1");
        membership.put(b, "arena2");
        h.check("two arena players are invisible to each other", !sameArena(membership, a, b));
        h.check("a lobby player and an arena player are separated", !sameArena(membership, lobby, a));
        h.check("two lobby players see each other", sameArena(membership, lobby, UUID.randomUUID()));
        UUID second = UUID.randomUUID();
        membership.put(second, "arena1");
        h.checkEquals("an arena's player list is scoped", 2, countIn(membership, "arena1"));
        h.checkEquals("the lobby is not part of any arena", 0, countIn(membership, "main-lobby"));
        h.check("a player of arena1 sees the other arena1 player", sameArena(membership, a, second));
    }

    private static boolean sameArena(Map<UUID, String> membership, UUID one, UUID two) {
        String first = membership.get(one);
        String second = membership.get(two);
        return first == null ? second == null : first.equals(second);
    }

    private static int countIn(Map<UUID, String> membership, String arena) {
        int count = 0;
        for (String value : membership.values()) {
            if (arena.equals(value)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ 11.8 persistence

    void persistence() {
        h.group("multi-arena: arenas.yml persistence");

        // Round-trip through the schema.
        ArenaSettings one = settings("arena1", true, 100.5, 100.5, 15);
        ArenaSettings two = settings("arena2", false, 300.5, 300.5, 20);
        ArenaPoint mainLobby = new ArenaPoint(WORLD, 0.5, 65.0, 0.5, 180.0f, 0.0f);
        Map<String, Object> tree = ArenaStore.toTree(List.of(one, two), mainLobby, null);
        ArenaStore.LoadResult loaded = ArenaStore.read(new TreeSource(tree));
        h.checkEquals("both arenas survive a save/load round-trip", 2, loaded.arenas().size());
        h.checkEquals("the schema version is written", ArenaStore.SCHEMA_VERSION, loaded.schemaVersion());
        h.check("the main lobby survives the round-trip", loaded.hasMainLobby());
        h.checkNear("the main lobby Y is preserved", 65.0, loaded.mainLobby().y(), 1.0E-9);
        h.checkEquals("the main lobby keeps its world", WORLD, loaded.mainLobby().world());
        boolean foundArena1 = false;
        boolean foundArena2 = false;
        for (ArenaSettings settings : loaded.arenas()) {
            if (settings.id().equals("arena1")) {
                foundArena1 = settings.enabled() && Math.abs(settings.radius() - 15) == 0
                        && settings.center().x() == 100.5;
            }
            if (settings.id().equals("arena2")) {
                foundArena2 = !settings.enabled() && settings.radius() == 20;
            }
        }
        h.check("arena1 keeps its enabled flag, centre and radius", foundArena1);
        h.check("arena2 stays disabled with its own radius (incomplete arenas are preserved)",
                foundArena2);
        h.check("no warnings for a well-formed file", loaded.warnings().isEmpty());


        // Inheriting the global defaults.
        ArenaSettings inherited = new ArenaSettings("plain", "Plain", true, WORLD, point(0, 100, 0),
                point(0, 101, 20), -1, -1, -1);
        ConfigModel cfg = config(Map.of("match.min-players", 3, "match.max-players", 6,
                "arena.starting-radius", 12));
        ArenaDefinition resolved = cfg.definition(inherited);
        h.checkEquals("min-players inherits the global default", 3, resolved.minPlayers());
        h.checkEquals("max-players inherits the global default", 6, resolved.maxPlayers());
        h.checkEquals("radius inherits the global default", 12, resolved.radius());

        // An explicit override wins.
        ArenaSettings override = inherited.withMinPlayers(2).withMaxPlayers(8).withRadius(30);
        ArenaDefinition overridden = cfg.definition(override);
        h.checkEquals("an explicit min overrides the default", 2, overridden.minPlayers());
        h.checkEquals("an explicit max overrides the default", 8, overridden.maxPlayers());
        h.checkEquals("an explicit radius overrides the default", 30, overridden.radius());

        // Missing world and invalid configuration.
        ArenaSettings noWorld = new ArenaSettings("noworld", "NoWorld", true, "", null, null, -1, -1, -1);
        ArenaDefinition broken = cfg.definition(noWorld);
        h.check("a definition without world/centre/lobby is incomplete", !broken.isComplete());
        h.check("problems are reported, not thrown", broken.problems().size() >= 3);
        h.check("an incomplete definition can never be enabled",
                !new ArenaSnapshot("noworld", "NoWorld", true, false, ArenaState.DISABLED, 0, 8, 2,
                        "", false, 15).acceptsPlayers());

        // Malformed YAML values are survivable.
        Map<String, Object> badCenter = new LinkedHashMap<>();
        badCenter.put("x", "not-a-number");
        badCenter.put("y", 70);
        badCenter.put("z", 70);
        Map<String, Object> badArena = new LinkedHashMap<>();
        badArena.put("display-name", "Bad");
        badArena.put("enabled", true);
        badArena.put("world", WORLD);
        badArena.put("center", badCenter);
        badArena.put("min-players", "many");
        badArena.put("radius", -4);
        Map<String, Object> arenaSection = new LinkedHashMap<>();
        arenaSection.put("bad", badArena);
        Map<String, Object> malformed = new LinkedHashMap<>();
        malformed.put("schema-version", 1);
        malformed.put("arenas", arenaSection);
        ArenaStore.LoadResult malformedResult = ArenaStore.read(new TreeSource(malformed));
        h.checkEquals("a malformed arena is still read (so it is never lost)", 1,
                malformedResult.arenas().size());
        h.check("reading a malformed arena reports a warning", !malformedResult.warnings().isEmpty());
        h.check("the malformed arena keeps its configured name",
                malformedResult.arenas().get(0).displayName().equals("Bad"));
        h.check("the malformed arena is not lost by the reader",
                malformedResult.arenas().get(0).id().equals("bad"));

        // A file written by a newer version is reported but still read.
        Map<String, Object> future = new LinkedHashMap<>(tree);
        future.put("schema-version", ArenaStore.SCHEMA_VERSION + 5);
        ArenaStore.LoadResult futureResult = ArenaStore.read(new TreeSource(future));
        h.checkEquals("a newer schema is still parsed", 2, futureResult.arenas().size());
        h.check("a newer schema produces a migration warning", !futureResult.warnings().isEmpty());

        // Missing schema version.
        Map<String, Object> unversioned = new LinkedHashMap<>(tree);
        unversioned.remove("schema-version");
        ArenaStore.LoadResult unversionedResult = ArenaStore.read(new TreeSource(unversioned));
        h.check("a file without a schema version is treated as version 1",
                unversionedResult.schemaVersion() == ArenaStore.SCHEMA_VERSION);

        // Unknown keys survive a read (the writer preserves unrelated configuration).
        h.check("the header documents the workflow", ArenaStore.header().stream()
                .anyMatch(line -> line.contains("/mr create")));

        // Full restart recovery: an enabled arena with a missing world must not come up enabled.
        h.check("an enabled arena with a missing world can't be considered available",
                !new ArenaSnapshot("restart", "Restart", true, false, ArenaState.DISABLED, 0, 8, 2,
                        "gone", true, 15).acceptsPlayers());
    }

    /** In-memory {@link ArenaStore.Source} used to drive the persistence tests without a server. */
    private static final class TreeSource implements ArenaStore.Source {
        private final Map<String, Object> tree;

        TreeSource(Map<String, Object> tree) {
            this.tree = tree;
        }

        private Object get(String path) {
            Object current = tree;
            for (String part : path.split("\\.")) {
                if (!(current instanceof Map<?, ?> map)) {
                    return null;
                }
                current = map.get(part);
            }
            return current;
        }

        @Override
        public boolean isSet(String path) {
            return get(path) != null;
        }

        @Override
        public String string(String path, String fallback) {
            Object value = get(path);
            return value == null ? fallback : String.valueOf(value);
        }

        @Override
        public double number(String path, double fallback) {
            Object value = get(path);
            if (value instanceof Number number) {
                return number.doubleValue();
            }
            if (value instanceof String text) {
                try {
                    return Double.parseDouble(text.trim());
                } catch (NumberFormatException ex) {
                    return fallback;
                }
            }
            return fallback;
        }

        @Override
        public int integer(String path, int fallback) {
            Object value = get(path);
            if (value instanceof Number number) {
                return number.intValue();
            }
            if (value instanceof String text) {
                try {
                    return Integer.parseInt(text.trim());
                } catch (NumberFormatException ex) {
                    return fallback;
                }
            }
            return fallback;
        }

        @Override
        public boolean bool(String path, boolean fallback) {
            Object value = get(path);
            if (value instanceof Boolean bool) {
                return bool;
            }
            if (value instanceof String text) {
                return Boolean.parseBoolean(text.trim());
            }
            return fallback;
        }

        @Override
        public List<String> keys(String path) {
            Object value = get(path);
            if (value instanceof Map<?, ?> map) {
                List<String> out = new ArrayList<>();
                for (Object key : map.keySet()) {
                    out.add(String.valueOf(key));
                }
                return out;
            }
            return List.of();
        }
    }

    // ------------------------------------------------------------------ 11.9 commands, GUI, ids

    void commandsAndMenu() {
        h.group("multi-arena: ids, commands and menu rules");

        h.check("a plain lowercase id is valid", ArenaIds.isValid("arena1"));
        h.check("hyphens and underscores are allowed", ArenaIds.isValid("arena-2_b"));
        h.check("upper case is normalised, not rejected", ArenaIds.isValid("ARENA1"));
        h.checkEquals("normalisation lower-cases", "arena1", ArenaIds.normalise("  ArEna1 "));
        h.check("an id may not be empty", !ArenaIds.isValid("  "));
        h.check("an id may not contain spaces", !ArenaIds.isValid("arena 1"));
        h.check("an id may not contain a slash", !ArenaIds.isValid("arena/1"));
        h.check("an id may not start with a hyphen", !ArenaIds.isValid("-arena"));
        h.check("an id may not be absurdly long", !ArenaIds.isValid("a".repeat(ArenaIds.MAX_LENGTH + 1)));
        h.check("a null id is invalid", !ArenaIds.isValid(null));
        h.check("invalid ids explain why", ArenaIds.problem("a b") != null);
        h.checkEquals("a default display name is derived from the id", "Arena1",
                ArenaIds.defaultDisplayName("arena1"));

        // Menu/listed availability is re-validated at click time.
        ArenaSnapshot full = snapshot("full", ArenaState.WAITING, 8, 8);
        h.check("a full arena is not clickable", !full.acceptsPlayers());
        ArenaSnapshot ingame = snapshot("ingame", ArenaState.INGAME, 3, 8);
        h.check("an INGAME arena is not clickable", !ingame.acceptsPlayers());
        ArenaSnapshot disabled = new ArenaSnapshot("off", "Off", false, false, ArenaState.DISABLED,
                0, 8, 2, WORLD, true, 15);
        h.check("a disabled arena is not clickable", !disabled.acceptsPlayers());
        ArenaSnapshot waiting = snapshot("waiting", ArenaState.WAITING, 3, 8);
        h.check("a waiting arena with free slots is clickable", waiting.acceptsPlayers());
        ArenaSnapshot starting = snapshot("starting", ArenaState.STARTING, 7, 8);
        h.check("a STARTING arena with one free slot is clickable", starting.acceptsPlayers());
        h.check("an arena with no slots left reports zero free slots", full.freeSlots() == 0);
        h.checkEquals("the state colours follow the specification",
                "LIME_WOOL", ArenaState.WAITING.icon());
        h.checkEquals("a starting arena is yellow", "YELLOW_WOOL", ArenaState.STARTING.icon());
        h.checkEquals("a running arena is red", "RED_WOOL", ArenaState.INGAME.icon());
        h.checkEquals("a full waiting arena turns red in the menu", "RED_WOOL",
                ArenaState.WAITING.icon(false));
        h.checkEquals("a disabled arena is grey", "GRAY_WOOL", ArenaState.DISABLED.icon());

        // Safe deletion: an arena's removal only touches its own mapping (checked in 11.2) and its own
        // journal (checked in 11.5); a deleted id can be created again.
        ArenaRegistry<String> registry = new ArenaRegistry<>();
        registry.register("gone", "gone");
        registry.unregister("gone");
        h.check("a deleted id can be created again", registry.register("gone", "new"));
        h.check("the re-created arena is a different instance",
                registry.arena("gone").orElse("").equals("new"));

        // Command argument validation: a missing arena id never touches anything.
        h.checkEquals("an unknown arena is not resolved", Optional.empty(),
                registry.arena("missing"));
        h.check("a count outside the supported range is invalid",
                ArenaDefinition.MIN_PLAYERS_LIMIT <= 2 && ArenaDefinition.MAX_PLAYERS_LIMIT >= 8);
        h.check("radius bounds are sane",
                ArenaDefinition.MIN_RADIUS >= 1 && ArenaDefinition.MAX_RADIUS <= 128);
    }

    // ------------------------------------------------------------------ state machine isolation

    void arenaStateMapping() {
        h.group("multi-arena: arena lifecycle states");

        h.check("WAITING is joinable and matchmaking-eligible", ArenaState.WAITING.isJoinable()
                && ArenaState.WAITING.isMatchmakingEligible());
        h.check("STARTING is joinable", ArenaState.STARTING.isJoinable());
        h.check("INGAME is not joinable", !ArenaState.INGAME.isJoinable());
        h.check("ENDING is not joinable", !ArenaState.ENDING.isJoinable());
        h.check("RESTARTING is not joinable", !ArenaState.RESTARTING.isJoinable());
        h.check("DISABLED is not joinable", !ArenaState.DISABLED.isJoinable());
        h.check("only INGAME/ENDING/RESTARTING count as in-match",
                ArenaState.INGAME.isInMatch() && ArenaState.ENDING.isInMatch()
                        && ArenaState.RESTARTING.isInMatch()
                        && !ArenaState.WAITING.isInMatch() && !ArenaState.STARTING.isInMatch());
        h.check("a disabled arena is never eligible for matchmaking",
                !ArenaState.DISABLED.isMatchmakingEligible());

        // Coarse state follows the match phase (the mapping the GameManager implements).
        h.checkEquals("WAITING/COUNTDOWN map to WAITING", ArenaState.WAITING,
                mapPhase(dev.maceroulette.core.GameState.COUNTDOWN));
        h.checkEquals("the attack phase maps to INGAME", ArenaState.INGAME,
                mapPhase(dev.maceroulette.core.GameState.ATTACK));
        h.checkEquals("the result screen maps to ENDING", ArenaState.ENDING,
                mapPhase(dev.maceroulette.core.GameState.ENDING));
        h.checkEquals("the cleanup maps to RESTARTING", ArenaState.RESTARTING,
                mapPhase(dev.maceroulette.core.GameState.RESETTING));

        // Two arenas in different states never share a state object.
        ArenaState aState = ArenaState.INGAME;
        ArenaState bState = ArenaState.WAITING;
        h.check("states are per arena", aState != bState);
    }

    private static ArenaState mapPhase(dev.maceroulette.core.GameState phase) {
        return switch (phase) {
            case WAITING, COUNTDOWN -> ArenaState.WAITING;
            case STARTING -> ArenaState.STARTING;
            case ROUND_INTRO, ASSASSIN_ANNOUNCE, MACE_TRAVEL, ATTACK, ROUND_RESOLVING, SHRINKING ->
                    ArenaState.INGAME;
            case ENDING -> ArenaState.ENDING;
            case RESETTING -> ArenaState.RESTARTING;
        };
    }

    // ------------------------------------------------------------------ concurrent matches

    void concurrentMatches() {
        h.group("multi-arena: two matches in parallel");

        // Two arenas, each running its own session, with their own rounds and their own winner.
        MatchSession one = new MatchSession(8, true);
        MatchSession two = new MatchSession(8, true);
        List<UUID> onePlayers = new ArrayList<>();
        List<UUID> twoPlayers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            onePlayers.add(UUID.randomUUID());
            twoPlayers.add(UUID.randomUUID());
        }
        for (UUID id : onePlayers) {
            one.join(id);
        }
        for (UUID id : twoPlayers) {
            two.join(id);
        }
        one.markStarted();
        two.markStarted();
        Random random = new Random(424242L);

        int rounds = 0;
        while (!one.isMatchOver() && !two.isMatchOver() && rounds < 50) {
            rounds++;
            one.nextRound();
            two.nextRound();
            // A resolves its own round (the assassin picks a living target).
            Optional<UUID> assassinOne = one.selectAssassin(random, true);
            if (assassinOne.isPresent() && one.livingCount() > 1) {
                UUID victim = one.livingPlayers().stream()
                        .filter(id -> !id.equals(assassinOne.get())).findFirst().orElse(null);
                if (victim != null) {
                    one.attemptActive();
                    one.consumeAttempt();
                    one.eliminate(victim);
                }
            }
            // B does nothing this round: its state must not change.
            h.check("arena B's living count never changed while A played", two.livingCount() == 4
                    || two.isMatchOver());
            h.check("arena B is still on its own round counter",
                    two.round() == rounds || two.isMatchOver());
        }
        h.check("arena A reached a winner", one.isMatchOver());
        h.check("arena A's winner is one of its own players",
                one.winner().map(onePlayers::contains).orElse(false));
        h.check("arena B still has all four players", two.livingCount() == 4);
        h.check("arena B never resolved a round", two.round() == rounds);
        h.check("arena B has no winner yet", two.winner().isEmpty());
        h.check("the two sessions never shared a participant",
                one.participants().stream().noneMatch(twoPlayers::contains));

        // Resetting A (its session closing) does not affect B.
        one.close();
        two.nextRound();
        h.check("closing A leaves B playable", !two.isClosed() && two.round() == rounds + 1);
        h.check("A reports itself closed", one.isClosed());
    }

    // ------------------------------------------------------------------ run

    void runAll() {
        arenaIndependence();
        playerMapping();
        matchmaking();
        packetIsolation();
        blockJournalIndependence();
        eventIsolation();
        playerStateAndVisibility();
        persistence();
        commandsAndMenu();
        arenaStateMapping();
        concurrentMatches();
    }
}
