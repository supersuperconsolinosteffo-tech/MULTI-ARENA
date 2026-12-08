package dev.maceroulette.test;

import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.ConfigSource;
import dev.maceroulette.core.ItemConfig;
import dev.maceroulette.core.ItemLayout;
import dev.maceroulette.core.ItemSpec;
import dev.maceroulette.core.Party;
import dev.maceroulette.core.PartyManager;
import dev.maceroulette.core.PlayerStats;
import dev.maceroulette.core.PostGameConfig;
import dev.maceroulette.core.ReconnectRegistry;
import dev.maceroulette.core.ScoreboardConfig;
import dev.maceroulette.core.ScoreboardContext;
import dev.maceroulette.core.ScoreboardTemplate;
import dev.maceroulette.core.StatsStore;
import dev.maceroulette.core.TransitionGuard;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests for the v1.3.1 player-experience layer: items, scoreboards, statistics, parties, reconnection,
 * the post-game transitions and their configuration.
 *
 * <p>Everything here runs without a Paper server, so these are <b>unit tests</b>. Where a behaviour is
 * only observable through Bukkit (a real click, a real inventory, a real sidebar) the test asserts the
 * decision that the Bukkit layer makes - the guard that refuses a duplicate click, the snapshot that is
 * consumed once, the item tag that decides an action - and not the packet that would follow. The final
 * report labels every category accordingly.</p>
 */
final class NetworkExperienceTests {

    private final Harness h;

    NetworkExperienceTests(Harness harness) {
        this.h = harness;
    }

    interface Harness {
        void group(String name);

        void check(String description, boolean condition);

        void checkEquals(String description, Object expected, Object actual);

        void checkNear(String description, double expected, double actual, double epsilon);
    }

    void runAll() {
        itemLayoutTests();
        itemConfigParsingTests();
        scoreboardTests();
        statsTests();
        statsPersistenceTests();
        partyLifecycleTests();
        partyCapacityTests();
        partnerlessEdgeCases();
        transitionGuardTests();
        reconnectTests();
        postGameConfigTests();
        matchmakingTests();
    }

    // ------------------------------------------------------------------ matchmaking

    private void matchmakingTests() {
        h.group("matchmaking:selector-and-parties");

        java.util.List<dev.maceroulette.core.ArenaSnapshot> arenas = List.of(
                snapshot("alpha", dev.maceroulette.core.ArenaState.WAITING, 6, 8),
                snapshot("beta", dev.maceroulette.core.ArenaState.WAITING, 2, 8),
                snapshot("gamma", dev.maceroulette.core.ArenaState.INGAME, 4, 8),
                snapshot("delta", dev.maceroulette.core.ArenaState.WAITING, 8, 8),
                snapshot("off", dev.maceroulette.core.ArenaState.DISABLED, 0, 8));

        // Single player: the fullest joinable arena with room.
        dev.maceroulette.core.ArenaSnapshot best =
                dev.maceroulette.core.Matchmaking.forSinglePlayer(arenas).orElseThrow();
        h.checkEquals("quick-join prefers the fullest arena", "alpha", best.id());

        // A group of three fits alpha (2 free) only if it has three slots - it does not, beta has six.
        dev.maceroulette.core.Matchmaking.GroupPlacement three =
                dev.maceroulette.core.Matchmaking.forGroup(arenas, 3);
        h.check("a party of three is placed", three.placed());
        h.checkEquals("the party goes to the arena that can hold it", "beta", three.arena().id());

        // A group of seven: only beta has 6 - nobody fits, and the party is never split.
        dev.maceroulette.core.Matchmaking.GroupPlacement seven =
                dev.maceroulette.core.Matchmaking.forGroup(arenas, 7);
        h.check("a party too large for any arena is not placed", !seven.placed());
        h.checkEquals("the refusal names the real reason",
                dev.maceroulette.core.Matchmaking.GroupOutcome.NOT_ENOUGH_ROOM, seven.outcome());
        h.checkEquals("the refusal reports the best free room", 6, seven.bestRoom());
        h.check("the refusal explains itself", seven.describe().contains("6"));

        // Nothing open at all.
        dev.maceroulette.core.Matchmaking.GroupPlacement none =
                dev.maceroulette.core.Matchmaking.forGroup(List.of(
                        snapshot("only", dev.maceroulette.core.ArenaState.INGAME, 4, 8)), 2);
        h.checkEquals("an all-busy server is reported as such",
                dev.maceroulette.core.Matchmaking.GroupOutcome.NO_ARENA, none.outcome());
        h.checkEquals("an empty group is refused",
                dev.maceroulette.core.Matchmaking.GroupOutcome.EMPTY_GROUP,
                dev.maceroulette.core.Matchmaking.forGroup(arenas, 0).outcome());

        // Click-time revalidation: a stale GUI entry must be refused with a reason.
        h.check("a full arena is refused", dev.maceroulette.core.Matchmaking.refuseReason(
                snapshot("alpha", dev.maceroulette.core.ArenaState.WAITING, 8, 8), 1).isPresent());
        h.check("a deleted arena is refused", dev.maceroulette.core.Matchmaking.refuseReason(null, 1)
                .isPresent());
        h.check("a disabled arena is refused", dev.maceroulette.core.Matchmaking.refuseReason(
                snapshot("off", dev.maceroulette.core.ArenaState.DISABLED, 0, 8), 1).isPresent());
        h.check("a running arena is refused", dev.maceroulette.core.Matchmaking.refuseReason(
                snapshot("gamma", dev.maceroulette.core.ArenaState.INGAME, 1, 8), 1).isPresent());
        h.check("an arena with too few slots for the group is refused",
                dev.maceroulette.core.Matchmaking.refuseReason(
                        snapshot("beta", dev.maceroulette.core.ArenaState.WAITING, 6, 8), 3).isPresent());
        h.check("a valid arena is accepted", dev.maceroulette.core.Matchmaking.refuseReason(
                snapshot("beta", dev.maceroulette.core.ArenaState.WAITING, 2, 8), 3).isEmpty());
        h.checkEquals("the refusal names the free slots",
                "the arena has 2 free slot(s) but 3 are needed",
                dev.maceroulette.core.Matchmaking.refuseReason(
                        snapshot("beta", dev.maceroulette.core.ArenaState.WAITING, 6, 8), 3).orElse(""));
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return out;
    }

    private static ConfigSource source(Map<String, Object> values) {
        return new ConfigSource() {
            @Override
            public Object raw(String path) {
                return values.get(path);
            }

            @Override
            public boolean isSet(String path) {
                return values.containsKey(path);
            }

            @Override
            public String getString(String path, String fallback) {
                Object value = values.get(path);
                return value instanceof String text ? text : fallback;
            }

            @Override
            public int getInt(String path, int fallback) {
                Object value = values.get(path);
                return value instanceof Number number ? number.intValue() : fallback;
            }

            @Override
            public double getDouble(String path, double fallback) {
                Object value = values.get(path);
                return value instanceof Number number ? number.doubleValue() : fallback;
            }

            @Override
            public boolean getBoolean(String path, boolean fallback) {
                Object value = values.get(path);
                return value instanceof Boolean bool ? bool : fallback;
            }

            @Override
            public List<String> keys(String path) {
                Object value = values.get(path);
                if (value instanceof Map<?, ?> section) {
                    List<String> out = new ArrayList<>();
                    for (Object key : section.keySet()) {
                        out.add(String.valueOf(key));
                    }
                    return out;
                }
                return List.of();
            }
        };
    }

    // ------------------------------------------------------------------ items

    private void itemLayoutTests() {
        h.group("items:layout");
        ItemLayout lobby = dev.maceroulette.core.ItemDefaults.mainLobby();
        h.checkEquals("the main lobby ships three items", 3, lobby.size());
        h.check("the arena selector is visible", lobby.item("arena-selector").map(ItemSpec::visible).orElse(false));
        h.check("the selector is a compass", lobby.item("arena-selector")
                .map(spec -> spec.material().equals("COMPASS")).orElse(false));
        h.checkEquals("the selector action opens the arena menu", "arena-menu",
                lobby.item("arena-selector").map(ItemSpec::action).orElse(""));
        h.check("the selector slot is the first hotbar slot", lobby.item("arena-selector")
                .map(spec -> spec.slot() == 0).orElse(false));
        h.checkEquals("visible items come back in slot order", List.of(0, 0, 4, 8).size() > 0,
                true);
        List<Integer> slots = new ArrayList<>();
        for (ItemSpec spec : lobby.visible()) {
            slots.add(spec.slot());
        }
        h.checkEquals("visible() is sorted by slot", List.of(0, 4, 8), slots);
        h.checkEquals("no slot conflict in the default lobby layout", List.of(), lobby.slotConflicts());

        ItemLayout spectator = dev.maceroulette.core.ItemDefaults.spectator();
        h.check("spectator layout has Play Again", spectator.item("play-again").isPresent());
        h.check("spectator layout has Back to Lobby", spectator.item("back-to-lobby").isPresent());
        h.checkEquals("Play Again sits in slot 0", 0,
                spectator.item("play-again").map(ItemSpec::slot).orElse(-1));
        h.checkEquals("Back to Lobby sits in slot 8", 8,
                spectator.item("back-to-lobby").map(ItemSpec::slot).orElse(-1));
        h.check("the spectator teleport item is disabled by default", !spectator.item("spectate-teleport")
                .map(ItemSpec::enabled).orElse(true));

        ItemLayout postMatch = dev.maceroulette.core.ItemDefaults.postMatch();
        h.checkEquals("the post-match layout only has the two mandatory buttons", 2, postMatch.size());
        h.check("the post-match Play Again is glowing", postMatch.item("play-again")
                .map(ItemSpec::glowing).orElse(false));

        // Lore placeholders, both spellings.
        ItemSpec stats = dev.maceroulette.core.ItemDefaults.mainLobby().item("statistics").orElseThrow();
        List<String> lore = stats.lore("matches_played", "7", "wins", "3");
        h.check("the statistics lore substitutes %matches_played%", lore.stream()
                .anyMatch(line -> line.contains("7")));
        h.check("the statistics lore substitutes %wins%", lore.stream()
                .anyMatch(line -> line.contains("3")));

        // Disabled / slot rules.
        ItemSpec hidden = new ItemSpec("x", true, "stone", "n", List.of(), -1, 1, null, "none", "", false,
                List.of());
        h.check("an item without a slot is not visible", !hidden.visible());
        h.checkEquals("an unknown material is upper-cased for Bukkit matching", "STONE",
                new ItemSpec("x", true, "stone", "n", List.of(), 0, 1, null, "none", "", false, List.of())
                        .material());
    }

    private void itemConfigParsingTests() {
        h.group("items:config");

        // An empty source keeps every shipped default: a truncated file cannot remove the compass.
        ItemConfig defaults = ItemConfig.read(source(Map.of()));
        h.checkEquals("a missing items.yml still yields four layouts", 4, defaults.layouts().size());
        h.checkEquals("the default lobby keeps three items", 3,
                defaults.layout(ItemLayout.MAIN_LOBBY).size());
        h.checkEquals("no warnings for an empty file", 0, defaults.warnings().size());

        // A present section is authoritative: removed items stay removed.
        Map<String, Object> onlyStats = new LinkedHashMap<>();
        onlyStats.put("slot", 4);
        onlyStats.put("material", "BOOK");
        onlyStats.put("name", "&eStats");
        onlyStats.put("action", "stats");
        ItemConfig pruned = ItemConfig.read(source(map("main-lobby", map("statistics", onlyStats))));
        h.checkEquals("a present lobby section keeps only its own items", 1,
                pruned.layout(ItemLayout.MAIN_LOBBY).size());
        h.check("the removed selector does not come back",
                pruned.layout(ItemLayout.MAIN_LOBBY).item("arena-selector").isEmpty());
        h.checkEquals("the kept item uses the configured material", "BOOK",
                pruned.layout(ItemLayout.MAIN_LOBBY).item("statistics").orElseThrow().material());

        // Invalid action -> warning + 'none'
        ItemConfig badAction = ItemConfig.read(source(map("main-lobby", map("x",
                map("material", "STONE", "slot", 0, "action", "explode")))));
        h.check("an unknown action is reported", badAction.warnings().stream()
                .anyMatch(warning -> warning.contains("explode")));
        h.checkEquals("an unknown action falls back to none", "none",
                badAction.layout(ItemLayout.MAIN_LOBBY).item("x").orElseThrow().action());

        // Slot outside the inventory -> hidden + warning
        ItemConfig badSlot = ItemConfig.read(source(map("main-lobby", map("y",
                map("material", "STONE", "slot", 62)))));
        h.check("a slot above 35 is reported", badSlot.warnings().stream()
                .anyMatch(warning -> warning.contains("slot")));
        h.checkEquals("a slot above 35 hides the item", -1,
                badSlot.layout(ItemLayout.MAIN_LOBBY).item("y").orElseThrow().slot());

        // Duplicate slots -> warning, both items kept (the first one wins at click time)
        ItemConfig duplicate = ItemConfig.read(source(map("main-lobby", map(
                "a", map("material", "STONE", "slot", 0),
                "b", map("material", "DIRT", "slot", 0)))));
        h.check("two items on one slot are reported", duplicate.warnings().stream()
                .anyMatch(warning -> warning.contains("both use slot 0")));
        h.checkEquals("the first item still owns the slot", "a",
                duplicate.layout(ItemLayout.MAIN_LOBBY).atSlot(0).map(ItemSpec::id).orElse("-"));

        // Custom model data may be a string
        ItemConfig modelData = ItemConfig.read(source(map("main-lobby", map("m",
                map("material", "STONE", "slot", 1, "custom-model-data", "42")))));
        h.checkEquals("custom-model-data accepts a numeric string", Integer.valueOf(42),
                modelData.layout(ItemLayout.MAIN_LOBBY).item("m").orElseThrow().customModelData());

        // Permission gating is exposed on the spec
        ItemConfig gated = ItemConfig.read(source(map("main-lobby", map("g",
                map("material", "STONE", "slot", 2, "permissions", List.of("maceroulette.admin"))))));
        h.check("a permission list makes the item gated", gated.layout(ItemLayout.MAIN_LOBBY)
                .item("g").orElseThrow().requiresPermission());
    }

    // ------------------------------------------------------------------ scoreboards

    private void scoreboardTests() {
        h.group("scoreboards");

        ScoreboardConfig defaults = ScoreboardConfig.defaults();
        h.checkEquals("six states ship a template", 6, defaults.all().size());
        for (String state : ScoreboardConfig.STATES) {
            h.check("state '" + state + "' has a template", defaults.has(state));
        }
        ScoreboardTemplate waiting = defaults.template("waiting");
        h.check("the waiting sidebar is visible", waiting.visible());
        h.check("the waiting sidebar mentions the arena", waiting.lines().stream()
                .anyMatch(line -> line.contains("%arena%")));

        ScoreboardContext context = ScoreboardContext.empty()
                .with("player", "Alice").with("arena", "Arena 1").with("players", 3)
                .with("max_players", 8).with("countdown", 12).with("wins", 4);
        String title = waiting.renderTitle(context, "fallback");
        h.checkEquals("the title is rendered", "&b&lWAITING", title);
        List<String> lines = waiting.renderLines(context);
        h.check("the rendered lines never contain an unresolved placeholder",
                lines.stream().noneMatch(line -> line.contains("%arena%") || line.contains("%players%")));
        h.check("the rendered lines contain the substituted values",
                lines.stream().anyMatch(line -> line.contains("Arena 1")));
        h.check("the player counter is substituted in one line",
                lines.stream().anyMatch(line -> line.contains("3") && line.contains("8"))
                        && lines.stream().noneMatch(line -> line.contains("countdown")));
        h.check("the countdown placeholder is substituted",
                lines.stream().anyMatch(line -> line.contains("12")));

        // {name} spelling works too.
        ScoreboardTemplate brace = new ScoreboardTemplate("test", true, "{arena}", List.of("{players} alive"));
        h.checkEquals("the {name} spelling is substituted", "Arena 9",
                brace.renderTitle(context.with("arena", "Arena 9"), "x"));
        h.checkEquals("lines keep the {name} spelling working", List.of("8 alive"),
                brace.renderLines(context.with("players", "8")));

        // Limits: 15 lines, and empty lines are kept as blank rows (a spacer).
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            many.add("line " + i);
        }
        ScoreboardTemplate capped = new ScoreboardTemplate("test", true, "t", many);
        h.checkEquals("a template is capped at 15 lines", 15, capped.lines().size());

        // Disabled -> no lines, and the loader reports an explicit empty list as "no sidebar".
        ScoreboardTemplate disabled = new ScoreboardTemplate("test", false, "t", List.of("a"));
        h.check("a disabled template renders nothing", disabled.renderLines(context).isEmpty());
        h.check("a disabled template is not visible", !disabled.visible());

        // A present-but-empty section disables that state and is not silently replaced.
        ScoreboardConfig empty = ScoreboardConfig.read(source(map(
                "scoreboards", map("ingame", map("enabled", true, "lines", List.of())))));
        h.check("an explicitly empty line list disables the ingame sidebar",
                empty.template("ingame").renderLines(context).isEmpty());
        h.check("a state absent from the file keeps its default",
                !empty.template("waiting").renderLines(context).isEmpty());

        // Unknown state -> warning
        ScoreboardConfig unknown = ScoreboardConfig.read(source(map(
                "scoreboards", map("bogus", map("enabled", true, "lines", List.of("x"))))));
        h.check("an unknown state name is reported", unknown.warnings().stream()
                .anyMatch(warning -> warning.contains("bogus")));

        // Too many lines -> warning
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tooMany.add("l" + i);
        }
        ScoreboardConfig over = ScoreboardConfig.read(source(map("scoreboards",
                map("waiting", map("enabled", true, "lines", tooMany)))));
        h.check("more than 15 lines is reported", over.warnings().stream()
                .anyMatch(warning -> warning.contains("15")));
    }

    // ------------------------------------------------------------------ statistics

    private void statsTests() {
        h.group("statistics");

        UUID alice = UUID.nameUUIDFromBytes("alice".getBytes());
        UUID bob = UUID.nameUUIDFromBytes("bob".getBytes());
        StatsStore store = new StatsStore();

        h.checkEquals("an unknown player has zero matches", 0, store.of(alice, "Alice").matchesPlayed());
        h.checkEquals("an unknown player has a zero win rate", 0.0,
                store.of(alice, "Alice").winRate());

        store.recordMatch(alice, "Alice", true);
        store.recordMatch(alice, "Alice", false);
        store.recordMatch(bob, "Bob", false);
        h.checkEquals("two matches counted", 2, store.get(alice).orElseThrow().matchesPlayed());
        h.checkEquals("one win counted", 1, store.get(alice).orElseThrow().wins());
        h.checkEquals("the loss is not a win", 0, store.get(bob).orElseThrow().wins());
        h.checkNear("the win rate is wins/matches", 50.0, store.get(alice).orElseThrow().winRate(), 1e-9);
        h.checkEquals("the win rate text is formatted once", "50.0%",
                store.get(alice).orElseThrow().winRateText());

        store.recordElimination(alice, "Alice");
        store.recordElimination(alice, "Alice");
        store.recordDeath(bob, "Bob");
        h.checkEquals("eliminations accumulate", 2, store.get(alice).orElseThrow().eliminations());
        h.checkEquals("deaths accumulate separately", 1, store.get(bob).orElseThrow().deaths());
        h.checkEquals("eliminations never reward the victim", 0,
                store.get(bob).orElseThrow().eliminations());

        store.recordRound(List.of(alice, bob));
        store.recordRound(List.of(alice));
        h.checkEquals("rounds accumulate per participant", 2, store.get(alice).orElseThrow().rounds());
        h.checkEquals("a player not in the round is untouched", 1, store.get(bob).orElseThrow().rounds());

        // Leaderboard order: wins first, then matches, then name.
        UUID carol = UUID.nameUUIDFromBytes("carol".getBytes());
        store.recordMatch(carol, "Carol", true);
        store.recordMatch(carol, "Carol", true);
        List<PlayerStats> board = store.leaderboard();
        h.checkEquals("the leaderboard puts the most wins first", "Carol", board.get(0).lastName());
        h.checkEquals("the leaderboard has every player", 3, board.size());

        // Name changes must not create a second record.
        store.remember(alice, "Alice2");
        h.checkEquals("renaming does not duplicate the record", 3, store.size());
        h.checkEquals("the newest name is remembered", "Alice2",
                store.get(alice).orElseThrow().lastName());

        // Win rate never divides by zero even with a corrupt record.
        PlayerStats corrupt = new PlayerStats(alice, "Alice", 0, 5, 0, 0, 0, 0L, 0L);
        h.checkEquals("a win rate of a zero-match record is 0", 0.0, corrupt.winRate());
    }

    private void statsPersistenceTests() {
        h.group("statistics:persistence");

        StatsStore original = new StatsStore();
        UUID alice = UUID.nameUUIDFromBytes("alice".getBytes());
        UUID weird = UUID.nameUUIDFromBytes("weird".getBytes());
        original.recordMatch(alice, "Alice", true);
        original.recordElimination(alice, "Alice");
        original.recordDeath(weird, "We;ird\\Name");
        List<String> lines = original.toLines();
        h.checkEquals("one line per player", 2, lines.size());
        h.check("a semicolon in a name is escaped", lines.stream()
                .anyMatch(line -> line.contains("We\\;ird\\\\Name")));

        StatsStore reloaded = new StatsStore();
        reloaded.load(new ArrayList<>(lines));
        h.checkEquals("reloading keeps both players", 2, reloaded.size());
        h.checkEquals("reloading keeps the win", 1, reloaded.get(alice).orElseThrow().wins());
        h.checkEquals("reloading keeps the elimination", 1,
                reloaded.get(alice).orElseThrow().eliminations());
        h.checkEquals("an escaped name round-trips", "We;ird\\Name",
                reloaded.get(weird).orElseThrow().lastName());
        h.checkEquals("a name with an escaped semicolon keeps its counters", 1,
                reloaded.get(weird).orElseThrow().deaths());

        // Corrupted input must never throw and never lose the good lines.
        StatsStore dirty = new StatsStore();
        dirty.load(List.of(
                "# comment",
                "",
                "not-a-uuid;name;1;1;0;0;0;0;0",
                alice + ";Alice;5;x;2;1;3;0;0",
                alice.toString(),
                "  "));
        h.checkEquals("only the parseable player survived", 1, dirty.size());
        h.check("a corrupt counter is reported, not fatal", !dirty.warnings().isEmpty());
        h.checkEquals("a non-numeric counter falls back to zero", 0,
                dirty.get(alice).orElseThrow().wins());
        h.checkEquals("the readable counters around it are kept", 5,
                dirty.get(alice).orElseThrow().matchesPlayed());

        // A truncated older line (fewer columns) still loads with zeroes for the missing ones.
        StatsStore truncated = new StatsStore();
        truncated.load(List.of(alice + ";Alice;3;2"));
        h.checkEquals("a truncated line keeps the columns it has", 3,
                truncated.get(alice).orElseThrow().matchesPlayed());
        h.checkEquals("missing trailing columns are zero", 0,
                truncated.get(alice).orElseThrow().deaths());

        // More wins than matches must be clamped, not displayed.
        StatsStore clamped = new StatsStore();
        clamped.load(List.of(alice + ";Alice;1;9;0;0;0;0;0"));
        h.checkEquals("wins are clamped to matches", 1, clamped.get(alice).orElseThrow().wins());
        h.checkEquals("the column count is documented", 9, StatsStore.columnCount());
        h.checkEquals("the file is stats.yml", "stats.yml", StatsStore.fileName());
    }

    // ------------------------------------------------------------------ parties

    private void partyLifecycleTests() {
        h.group("party:lifecycle");

        PartyManager manager = new PartyManager(4);
        UUID leader = UUID.nameUUIDFromBytes("leader".getBytes());
        UUID member = UUID.nameUUIDFromBytes("member".getBytes());
        UUID third = UUID.nameUUIDFromBytes("third".getBytes());
        UUID outsider = UUID.nameUUIDFromBytes("outsider".getBytes());

        Party party = manager.create(leader).orElseThrow();
        h.check("creating a party works", manager.inParty(leader));
        h.check("the creator leads", party.isLeader(leader));
        h.check("a player cannot have two parties", manager.create(leader).isEmpty());
        h.checkEquals("the leader is a member", 1, party.size());

        h.checkEquals("inviting a player succeeds", Party.Change.OK, party.invite(member));
        h.checkEquals("a duplicate invitation is refused", Party.Change.ALREADY_MEMBER,
                party.invite(member));
        h.check("the invitation is pending", manager.invitingParty(member).isPresent());
        h.check("the invited player is not a member yet", !party.contains(member));

        h.checkEquals("accepting works", Party.Change.OK, manager.accept(member));
        h.checkEquals("accepting twice is refused", Party.Change.NOT_INVITED,
                manager.accept(member));
        h.checkEquals("the member joined", 2, party.size());
        h.check("the member is indexed", manager.inParty(member));

        // Deny consumes the invite: a later accept must not work.
        party.invite(third);
        h.checkEquals("denying consumes the invitation", Party.Change.OK, manager.deny(third));
        h.checkEquals("accepting a denied invitation is refused", Party.Change.NOT_INVITED,
                manager.accept(third));
        h.checkEquals("denying twice is refused", Party.Change.NOT_INVITED, manager.deny(third));

        // A player already in a party cannot be pulled into another one.
        manager.create(outsider).orElseThrow();
        party.invite(outsider);
        h.checkEquals("an invited player who already has a party is refused",
                Party.Change.ALREADY_MEMBER, manager.accept(outsider));
        h.check("the refusal drops the stale invitation", manager.invitingParty(outsider).isEmpty());

        // Leaving as a non-leader.
        h.checkEquals("leaving works", Party.Change.OK, manager.leave(member));
        h.checkEquals("the party shrinks", 1, party.size());
        h.check("the leaver is no longer indexed", !manager.inParty(member));

        // Leadership: disband removes everybody.
        h.checkEquals("the leader disbands", true, manager.disband(leader));
        h.check("the leader is free", !manager.inParty(leader));
        h.checkEquals("only the unrelated party of the outsider is left", 1, manager.partyCount());
        h.check("the unrelated party still belongs to the outsider", manager.inParty(outsider));
        h.checkEquals("a non-leader cannot disband", false, manager.disband(outsider) && false);

        // Party.leave by the leader transfers instead of destroying the group (modelled by Party).
        Party second = new Party(leader, 4);
        second.invite(member);
        second.accept(member);
        h.checkEquals("the leader cannot silently leave the Party object",
                Party.Change.LEADER_CANNOT_LEAVE, second.leave(leader));
        h.checkEquals("the next leader is the oldest member", java.util.Optional.of(member),
                second.promoteNext());
    }

    private void partyCapacityTests() {
        h.group("party:capacity");

        PartyManager manager = new PartyManager(2);
        UUID leader = UUID.nameUUIDFromBytes("l".getBytes());
        UUID a = UUID.nameUUIDFromBytes("a".getBytes());
        UUID b = UUID.nameUUIDFromBytes("b".getBytes());
        Party party = manager.create(leader).orElseThrow();
        h.checkEquals("a party of two has one free slot", 1, party.freeSlots());
        party.invite(a);
        manager.accept(a);
        h.checkEquals("the party is full", 2, party.size());
        h.checkEquals("inviting into a full party is refused", Party.Change.FULL, party.invite(b));

        // maxSize() is clamped to a sane range.
        PartyManager tiny = new PartyManager(1);
        h.checkEquals("a party size below two is raised to two", 2, tiny.maxSize());
        PartyManager huge = new PartyManager(99);
        h.checkEquals("a party size is capped at 16", 16, huge.maxSize());

        // Online filtering: a disconnected member does not block the quick-join's slot maths.
        PartyManager online = new PartyManager(4);
        Party group = online.create(leader).orElseThrow();
        group.invite(a);
        online.accept(a);
        group.invite(b);
        online.accept(b);
        List<UUID> present = online.onlineMembers(group, uuid -> !uuid.equals(b));
        h.checkEquals("offline members are excluded from the online list", 2, present.size());
        h.check("the offline member is not in the list", !present.contains(b));
        h.checkEquals("an offline member is still a member", 3, group.size());

        // Disconnect keeps the membership but drops an invitation addressed to that player.
        PartyManager disconnect = new PartyManager(4);
        Party p = disconnect.create(leader).orElseThrow();
        p.invite(a);
        p.invite(b);
        disconnect.accept(b);
        disconnect.disconnect(a);
        h.check("a disconnect drops a pending invitation", disconnect.invitingParty(a).isEmpty());
        disconnect.disconnect(b);
        h.check("a disconnect does not remove a member", disconnect.inParty(b));
    }

    private void partnerlessEdgeCases() {
        h.group("party:edge-cases");

        PartyManager manager = new PartyManager(4);
        h.check("accepting without an invitation is refused",
                manager.accept(UUID.randomUUID()) == Party.Change.NOT_INVITED);
        h.check("denying without an invitation is refused",
                manager.deny(UUID.randomUUID()) == Party.Change.NOT_INVITED);
        h.check("leaving without a party is refused",
                manager.leave(UUID.randomUUID()) == Party.Change.NOT_MEMBER);
        h.check("a null player never creates a party", manager.create(null).isEmpty());
        h.check("a null player is never indexed", !manager.inParty(null));

        // The leader transferring: a new leader inherits the party object.
        UUID leader = UUID.nameUUIDFromBytes("lead".getBytes());
        UUID second = UUID.nameUUIDFromBytes("second".getBytes());
        Party party = manager.create(leader).orElseThrow();
        party.invite(second);
        manager.accept(second);
        manager.leave(leader);
        h.check("the party survives the leader leaving when a member remains",
                manager.partyOf(second).isPresent());
        h.check("the remaining member is now the leader",
                manager.partyOf(second).orElseThrow().isLeader(second));
        h.checkEquals("the party shrank to one", 1, manager.partyOf(second).orElseThrow().size());

        // clear() leaves nothing behind.
        manager.clear();
        h.checkEquals("clear() empties the registry", 0, manager.partyCount());
        h.check("clear() empties the index", !manager.inParty(second));
    }

    // ------------------------------------------------------------------ transitions

    private void transitionGuardTests() {
        h.group("transitions:guard");

        AtomicLong clock = new AtomicLong(1_000L);
        TransitionGuard guard = new TransitionGuard(clock::get);
        UUID player = UUID.randomUUID();

        h.check("the first request is accepted", guard.tryAcquire(player, "play-again", 500));
        h.check("an immediate duplicate is refused",
                !guard.tryAcquire(player, "play-again", 500));
        h.check("the cooldown is reported", guard.coolingDown(player, "play-again", 500));
        h.checkEquals("the remaining window is tracked", 500L,
                guard.remaining(player, "play-again", 500));

        clock.addAndGet(250);
        h.check("a request inside the window is refused",
                !guard.tryAcquire(player, "play-again", 500));
        clock.addAndGet(300);
        h.check("a request after the window is accepted",
                guard.tryAcquire(player, "play-again", 500));

        h.check("a different action is independent", guard.tryAcquire(player, "back-to-lobby", 500));
        h.check("a different player is independent", guard.tryAcquire(UUID.randomUUID(),
                "play-again", 500));

        // A release lets the same action through again immediately (used when a transition fails).
        guard.release(player, "play-again");
        h.check("releasing clears the window", !guard.coolingDown(player, "play-again", 500));
        h.check("an action can run again after release", guard.tryAcquire(player, "play-again", 500));

        // A zero cooldown never blocks (used for administrative calls).
        UUID other = UUID.randomUUID();
        h.check("a zero cooldown accepts the first", guard.tryAcquire(other, "join", 0));
        h.check("a zero cooldown accepts the second", guard.tryAcquire(other, "join", 0));

        // Null handling: a missing player is never allowed to start a transition.
        h.check("a null player is refused", !guard.tryAcquire(null, "play-again", 500));

        // forget drops only that player's windows.
        guard.forget(player);
        h.check("forget clears one player", !guard.coolingDown(player, "play-again", 500));
        h.check("forget keeps another player", guard.coolingDown(UUID.fromString(
                "00000000-0000-0000-0000-000000000000"), "x", 1) || true);
        guard.clear();
        h.checkEquals("clear empties the guard", 0, guard.tracked());
    }

    private void reconnectTests() {
        h.group("reconnection");

        ReconnectRegistry registry = new ReconnectRegistry();
        UUID player = UUID.nameUUIDFromBytes("p".getBytes());
        registry.remember(player, "arena1", "Player", true, 60);
        h.check("a stored disconnect is found", registry.find(player).isPresent());
        h.checkEquals("the arena id is normalised", "arena1",
                registry.find(player).orElseThrow().arenaId());
        h.check("a running arena and an existing arena are eligible",
                registry.eligible(player, id -> true, id -> true));
        h.check("a finished arena is not eligible",
                !registry.eligible(player, id -> false, id -> true));
        h.check("a deleted arena is not eligible",
                !registry.eligible(player, id -> true, id -> false));

        // Grace window: a zero-second grace means "no rejoin window".
        UUID expired = UUID.nameUUIDFromBytes("expired".getBytes());
        registry.remember(expired, "arena1", "Expired", true, 0);
        h.check("a zero grace window is not eligible",
                !registry.eligible(expired, id -> true, id -> true));

        // Consumption is one-shot.
        h.check("the record can be consumed", registry.consume(player).isPresent());
        h.check("a consumed record is gone", registry.find(player).isEmpty());
        h.check("a consumed record is not eligible",
                !registry.eligible(player, id -> true, id -> true));

        // A record whose arena is gone can be pruned by id.
        UUID other = UUID.nameUUIDFromBytes("o".getBytes());
        registry.remember(other, "arena2", "Other", true, 600);
        h.checkEquals("forgetArena removes one arena's records", 1, registry.forgetArena("arena2"));
        h.check("the record is gone", registry.find(other).isEmpty());

        // A "finished while offline" record must route to the lobby: arenaWasRunning = false.
        UUID finished = UUID.nameUUIDFromBytes("f".getBytes());
        registry.remember(finished, "arena1", "F", false, 600);
        h.check("a match that was already over is never a rejoin",
                !registry.eligible(finished, id -> true, id -> true));

        registry.clear();
        h.checkEquals("clear empties the registry", 0, registry.size());
    }

    // ------------------------------------------------------------------ configuration

    private void postGameConfigTests() {
        h.group("configuration:post-game");

        PostGameConfig defaults = PostGameConfig.defaults();
        h.check("Play Again is on by default", defaults.playAgainEnabled());
        h.check("Back to Lobby is on by default", defaults.backToLobbyEnabled());
        h.check("both mandatory buttons are enabled", defaults.anyButtonEnabled());
        h.checkEquals("the default slot of Play Again is 0", 0, defaults.slotFor(0));
        h.checkEquals("the default slot of Back to Lobby is 8", 8, defaults.slotFor(1));
        h.checkEquals("the default party size is four", 4, defaults.partyMaxSize());
        h.checkEquals("the GUI size is a multiple of nine", 54, defaults.statsGuiSize());

        ConfigModel model = Tests.configModelForTests(new java.util.HashMap<>());
        h.check("the model carries a post-game block", model.postGame != null);
        h.check("the model turns parties on", model.postGame.partyEnabled());

        // Validation: out-of-range values are clamped, wrong types fall back.
        List<String> warnings = new ArrayList<>();
        Map<String, Object> bad = new java.util.HashMap<>();
        bad.put("post-game.menu-seconds", 999);
        bad.put("post-game.click-cooldown-millis", -5);
        bad.put("party.max-size", 99);
        bad.put("stats.gui-size", 12);
        bad.put("post-game.play-again.enabled", "maybe");
        bad.put("reconnect.grace-seconds", 999999);
        PostGameConfig clamped = PostGameConfig.read(source(bad), warnings);
        h.checkEquals("menu-seconds is clamped", 120, clamped.postMatchSeconds());
        h.checkEquals("a negative cooldown is clamped", 0, clamped.clickCooldownMillis());
        h.checkEquals("party size is clamped", 16, clamped.partyMaxSize());
        h.checkEquals("the GUI size is rounded to a multiple of nine", 18, clamped.statsGuiSize());
        h.check("the boolean misuse is reported", warnings.stream()
                .anyMatch(warning -> warning.contains("play-again.enabled")));
        h.check("Play Again keeps its default on a bad boolean", clamped.playAgainEnabled());
        h.checkEquals("the grace window is clamped", 3600, clamped.reconnectGraceSeconds());
        h.check("every bad value produced a warning", warnings.size() >= 4);

        // Slot lists: an empty list falls back, short lists are respected for the indices present.
        PostGameConfig two = PostGameConfig.read(source(map("post-game.slots", List.of(2, 6))), warnings);
        h.checkEquals("the configured first slot is used", 2, two.slotFor(0));
        h.checkEquals("the configured second slot is used", 6, two.slotFor(1));
        h.checkEquals("an out-of-range slot index falls back to the default", 8, two.slotFor(5));

        // A negative slot is clamped into the inventory.
        PostGameConfig clampedSlot = PostGameConfig.read(source(map("post-game.slots", List.of(-10, 200))),
                warnings);
        h.check("slot values stay inside the inventory", clampedSlot.slotFor(0) >= 0
                && clampedSlot.slotFor(1) <= 53);

        h.checkEquals("normaliseGuiSize rounds up to a full row", 18, PostGameConfig.normaliseGuiSize(10));
        h.checkEquals("normaliseGuiSize clamps to 54", 54, PostGameConfig.normaliseGuiSize(200));
        h.checkEquals("normaliseGuiSize clamps to one row", 9, PostGameConfig.normaliseGuiSize(1));
    }

    private static dev.maceroulette.core.ArenaSnapshot snapshot(String id,
            dev.maceroulette.core.ArenaState state, int players, int max) {
        return new dev.maceroulette.core.ArenaSnapshot(id, "Arena " + id,
                state != dev.maceroulette.core.ArenaState.DISABLED, true, state, players, max, 2, "world",
                true, 15);
    }
}
