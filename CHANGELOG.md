# Changelog

All notable changes to Mace Roulette. The plugin targets Paper 1.21.1+ / Java 21.

## 1.3.2 - multiplayer acceptance audit and four defect fixes

No architectural change, no new feature, no configuration key added or removed. This release is the
result of re-auditing the Bukkit layer line by line for the multiplayer acceptance items (Play Again,
Back to Lobby, GUI safety, cross-arena isolation) after the sandbox turned out to have **no way to run
a real Paper server** (see `docs/RUNTIME-VALIDATION.md` for the exact blocker). Four real defects were
found, each fixed minimally and pinned by a regression test.

### 1. Play Again destroyed the player's inventory (critical)

`GameServices.playAgain` called `terminateParticipation` (which restores the pre-match inventory,
exactly once), then `playerStates.enterLobbyNeutral` (a full reset: clear inventory, armour, offhand,
effects, XP, health, game mode) and only then joined the next arena. The next match's
`playerStates.capture` therefore recorded an **empty inventory as the player's original state**: one
"Play Again" click permanently deleted everything the player owned, and every later "Back to Lobby"
faithfully restored the emptiness. Back to Lobby was never affected (it has no neutral step).

* Fix: the neutral reset is gone from `playAgain`. The restored inventory is what the next match
  captures; the next match's `startMatch` already calls `enterMatchState` (a full reset *after* the
  capture) before anybody spawns. A player with no snapshot still gets `resetToLobbyBaseline` from
  `terminateParticipation`.
* Regression: `v1.3.2 regressions` in `Tests.java` reads `GameServices.java` and asserts that the
  Play Again path no longer contains `enterLobbyNeutral`, that it still terminates the old
  participation first, and that the capture-once/restore-once rules still exist. Reverting the fix
  makes the suite fail (verified).

### 2. Eliminated players could end up with no Play Again / Back to Lobby button

The shipped `spectator` layout has three entries but only two enabled ones (Play Again, Back to Lobby);
"Teleport to Player" ships `enabled: false`. `StateItems.giveLayoutSafe` never overwrites an occupied
slot, and an eliminated player still holds the match items that `EliminationManager` purges *before*
the buttons are handed out - so in a full hotbar both buttons fell into fallback slots or were skipped
entirely. The post-elimination screen is mandatory, so this left players with no in-game exit.

* Fix: `EliminationManager.giveSpectatorButtons` grants the spectator layout and then merges the
  `post-match` layout (the same two buttons at their dedicated slots 0 and 8) on top, for a fresh
  elimination, for a disconnected-then-eliminated spectator, and for a reconnecting spectator.
* A reconnecting **living** participant is no longer given the post-match layout at all (it was
  handing a Play Again button to a player inside a running match); their scoreboard and boss bar are
  restored instead.
* Regression: the two layouts must keep exactly two enabled buttons in the same two slots, the helper
  must exist and be used on both elimination paths.

### 3. The statistics, spectator-list and party GUIs were not read-only

`UiListener` cancelled clicks only for `PostMatchMenus.Holder` and `ArenaMenu.MenuHolder`. The three
inventories created by `StatsMenu` (`stats`, `spectate`, `party`) were not covered: a player could
take the paper/heads/dyes out of them, drop them, store them, or use them in a crafting grid.

* Fix: one `isPluginInventory(...)` guard used by both the click and the drag handler, covering all
  three holders; menu semantics moved into `handleMenuClick` (spectator target re-validated against
  the arena and against the eliminated set, party "Create" icon actually creates a party).
* New messages: `spectator.target-gone`, `spectator.teleported`.
* Regression: the guard must name each holder exactly once, both handlers must consult it, and the
  menu handler must only run when no tagged item was clicked.

### 4. A player of arena A could break and place blocks inside arena B

`onBlockBreak`/`onBlockPlace` asked only "is this place protected?". Arenas are guaranteed to be 34
blocks apart, not to have non-overlapping volumes, so a participant of arena A standing in arena B's
footprint could edit B's blocks - and the reset of B would have to undo an edit nobody journaled.
Block explosions were routed through no owner at all.

* Fix: `isProtected(location, actor)` adds a second, independent reason to refuse: the actor belongs
  to another arena (or to none) and the block belongs to an enabled arena. This is deliberately not
  tied to `arena.protect`, because it is the cross-arena guarantee and not a cosmetic option.
  `BlockExplodeEvent` is now routed through the arena that owns its source block, exactly like
  `EntityExplodeEvent` already was.
* Regression: both block events must pass the actor, the foreign-block rule must compare the owning
  arena with the actor's arena, and the rule must stay outside the `protectArena` branch.

### Verification

* Tests: 1004 → **1052** assertions, 0 failures (`./tools/run-tests.sh`). 48 new assertions, all in
  one group, all behavioural or structural; no existing assertion was weakened or removed.
* `tools/consistency_check.py` caught one follow-up during the release: the two new spectator
  messages had to be registered in `Messages.DEFAULTS` as well, or editing them in `messages.yml`
  would have had no effect. A regression assertion now pins that.
* `./build.sh`: 125 classes, class file version 65, jar verification OK.
* `python3 tools/consistency_check.py`, `python3 tools/verify_jar.py`, `python3 tools/build_package.py
  1.3.2`: OK, package extracted and verified (15 files).
* **Not** verified on a real server: no Paper/Mojang artifact is reachable from this environment.
  `docs/RUNTIME-VALIDATION.md` states that plainly and the project remains **NOT YET
  RUNTIME-CERTIFIED** for the v1.3.2 acceptance run.

## 1.3.1 - complete BedWars-style network experience

The 1.3.0 architecture is untouched: one Paper server, one JVM, one plugin instance, any number of
independent arenas. Everything below is layered on top of it; no arena object gained a global
reference and no `game()/ui()/freeze()/clones()` singleton came back.

### Player lifecycle

* Full transitions with per-step handling of inventory, visibility, membership, UI, tasks and
  teleport: lobby → selector → waiting → starting → in-game → eliminated/spectating → finished →
  Play Again / Back to Lobby.
* **Post-elimination and post-match screens** with two mandatory items (`items.yml`,
  `post-game.slots`): **Play Again** terminates the old participation (clones, items, boss bar,
  mapping, session, exactly one snapshot restore, visibility, sidebar) and quick-joins the fullest
  eligible arena, or returns to the lobby with a message; **Back to Lobby** does the same safe removal
  and restores the pre-match state and the main lobby.
* Both buttons (and `/mr playagain`, `/mr backtolobby`) share one code path and a per-player,
  per-action debounce (`TransitionGuard`), so a double click, a lagging client or a stale inventory
  cannot duplicate an inventory or start two transitions.
* Item placement never overwrites a player item: a taken slot falls back to the first free slot.

### Lobby, GUI and items

* `items.yml`: four layouts (`main-lobby`, `waiting`, `spectator`, `post-match`) with
  material/name/lore/slot/amount/custom-model-data/glowing/permissions/action/command/enabled.
  Actions: arena-menu, stats, leave, spectate, play-again, back-to-lobby, party, command, none.
* Every item is tagged in its persistent data container; a click only acts when the tag resolves to a
  *currently configured* item. Plugin items cannot be dropped, dragged, shifted out, swapped to the
  off hand, stored in a chest or clicked in a plugin inventory.
* The main lobby is independent of matches: own items, own sidebar, own protection.
* Arena selector keeps its pagination, live state colours and click-time revalidation.

### Reconnection and match recovery

* `reconnect.*`: grace window, rejoin record consumed exactly once, mapping kept only while the match
  is running, immediate release for queued/eliminated players, and a defined lobby fallback when the
  match finished while the player was offline. A consumed snapshot is never restored twice.

### Statistics

* `StatsStore` + `stats.yml`: matches, wins, eliminations, deaths, rounds, derived win rate, keyed by
  UUID, atomic writes, corrupt/truncated/older lines tolerated, no database.
* Counting rules live in one place: a match is counted once at `endMatch`, a round once per
  participant at `beginRound`, an elimination once against the victim and once for the killer.
* Statistics GUI, scoreboard placeholders and `/mr stats`.

### Parties

* `Party` + `PartyManager` (pure Java, no dependency): create, invite, accept, deny, leave, disband,
  kick, list, leadership transfer, one party per player, invitations consumed once, capacity.
* `Matchmaking.forGroup`: a party joins one arena or nobody — the arena must have all the slots at
  once, checked before the first teleport.

### Scoreboards

* `scoreboards.yml`: one sidebar per state (`main-lobby`, `waiting`, `starting`, `ingame`,
  `spectator`, `ending`), 15-line cap, `%placeholder%` and `{placeholder}` spellings, per-player
  scoreboards with the previous scoreboard restored on exit.

### Configuration

* New sections in `config.yml` (`post-game`, `reconnect`, `stats`, `party`) with validation, clamping
  and console warnings; new `items.yml`, `scoreboards.yml`, `stats.yml` resources; additive migration
  for every file; `/mr reload` applies them without restarting a live match.

### Package and documentation

* `dist/MaceRoulette-1.3.1-ServerPackage.zip`: real jar, six configuration files, two examples
  (disabled arena templates with `REPLACE_` placeholders), five docs, a package README; built and
  extracted-verified by `tools/build_package.py`.
* New docs: INSTALLATION, QUICK-START, CONFIGURATION, ARENA-SETUP, ADMIN-COMMANDS, RUNTIME-VALIDATION,
  LIVE-TESTING.

### Tests

* 577 → **1004** assertions (0 failures). New suites: `NetworkExperienceTests` (items, scoreboards,
  statistics, parties, transitions, reconnection, matchmaking, configuration) and `PackageTests`
  (shipped YAML, jar contents, zip contents, config/resource parity).
* New live suite `tools/live/lifecycle.js`, which reports `SKIPPED` honestly when no server exists.

## 1.3.0 - single-server multi-arena architecture

The plugin no longer has "a match". It has **arenas**: any number of independent, concurrent matches
inside **one** Paper server, one JVM and one plugin instance (BedWars-style isolation). No second
server, no second plugin instance, no second world is required.

### Architectural change

* New `game/Arena` owns everything a match needs and nothing else: its own `StateMachine` +
  `ArenaState`, `GameManager`, `MatchSession`, `ArenaPlatform`, `BlockJournal`, `CloneManager` +
  `CloneRenderer`, `MaceManager`, `SwapManager`, `EliminationManager`, `FreezeManager`, `ArenaUI`,
  `Audience`, `EntityOwnership`, its player set, its entity set and its task set.
* New `game/ArenaManager` is the authoritative owner: `Map<String,Arena>` plus
  `Map<UUID,Arena>` (O(1) player lookup), create/delete/enable/disable, `findBestArena()`,
  the global main lobby, visibility and safe reload/shutdown.
* `GameManager` is now an orchestration layer of one arena only. It no longer holds a global session,
  queue, task list or player set, and `MaceRoulettePlugin` no longer exposes `game()`, `ui()`,
  `freeze()`, `clones()` or `arena()` - code that would need cross-arena state cannot compile.
* One 10-tick safety tick iterates the arenas; idle/disabled arenas schedule nothing and cost one
  check. Every per-arena task is tracked and cancelled with its arena.
* New `core/` building blocks (all Bukkit-free and unit-tested): `ArenaIds`, `ArenaState`,
  `ArenaPoint`, `ArenaSettings`, `ArenaDefinition`, `ArenaSnapshot`, `ArenaRegistry`, `ArenaStore`,
  `Audience`, `EntityOwnership`, `IsolationPolicy`, `JournalEntry`, `JournalCore`.

### Isolation

* Damage, projectiles, explosions, wind charges, clone hitboxes and swaps are routed through
  `ArenaManager` on **both** ends and validated by `IsolationPolicy`
  (`SAME_ARENA` / `CROSS_ARENA` / `FOREIGN_SOURCE` / `NOT_OURS`). A hitbox or wind charge of arena A
  can never decide a round in arena B.
* Every clone packet (spawn, metadata, equipment, head rotation, swing, destroy) targets an explicit
  per-arena `Audience`. `Bukkit.getOnlinePlayers()` and world-wide broadcasts are gone from the clone
  renderers and from the gameplay effects.
* Every arena writes its own `journals/<id>.yml`; `/mr save` refuses arenas whose circles (plus
  `arenas.conflict-margin`) overlap in the same world.
* `ArenaVisibility` uses the plugin-scoped `hidePlayer`/`showPlayer`: same arena visible, other arenas
  and the lobby hidden, re-applied on join/leave/switch/quit/reconnect/delete/reload/shutdown.
* Chat, titles, action bars, boss bars, sounds and particles are arena-scoped - never server-wide.

### Persistence and commands

* New `arenas.yml` (schema-version 1) stores the main lobby and every arena. Malformed or incomplete
  arenas are preserved with a warning and can never be enabled; a newer schema is read with a warning.
  Runtime match state is never persisted as active.
* `/mr setmainlobby`, `/mr create`, `/mr delete`, `/mr setcenter`, `/mr setlobby`, `/mr setmin`,
  `/mr setmax`, `/mr setradius`, `/mr save` (validate → persist → platform → journal → WAITING,
  all-or-nothing), `/mr list`, `/mr reload`, `/mr join [id]`, `/mr leave`, `/mr menu` (chest GUI,
  re-validating, extraction-proof), `/mr info`, `/mr start|stop [id]`, plus tab completion and
  per-subcommand permissions.
* `config.yml` gained the `arenas:` block (default min/max/radius, conflict margin) and
  `lobby.auto-teleport-to-main-lobby`; `messages.yml` gained the arena/GUI keys and moved to template
  version 2.

### Tests

The headless suite grew from 341 to 559 assertions with a dedicated multi-arena section: arena
independence, O(1) player mapping, matchmaking and capacity safety, packet-audience isolation, block
journal independence, event/entity routing, player state and visibility, `arenas.yml` persistence and
migration, command/GUI validation rules, lifecycle mapping and two matches running in parallel.
These are unit tests over the Bukkit-free core plus the constructible game classes; they do not claim
to be a Paper integration test (the packet layer is verified at the audience/recipient choke point).

### Compatibility

Gameplay (maces, swap, clones, elimination, freeze, circle geometry, platform generation, rounds,
effects) is unchanged. An existing `config.yml` keeps working: `match.min-players`,
`match.max-players` and `arena.starting-radius` still act as the global defaults. Existing single-arena
servers get one arena created from their current centre/lobby on the first start of 1.3.0 and keep
working with `/mr join` exactly as before.

## 1.2.5 (third fix) - lobby counter showed the start minimum (1/4) instead of the capacity (1/8)

Reported: in the same lobby, chat said `You joined the queue (1/8)` while the boss bar and the text
above the hotbar said `Waiting for players (1/4)`. The maximum lobby size is 8; 4 is only the number
of players needed to start a countdown. Two different numbers were being rendered from two different
sources, and the wrong one won on the two surfaces players watch while waiting.

### Root cause

The shipped `messages.yml` is correct - `queue.waiting` and `bossbar.waiting` both use `{max}` - so
this was never a "wrong default" bug. It only appeared on servers that had started the plugin at
least once, because the migration that rewrites old `{min}` templates never matched:

* `Messages.migrate()` read the file **as raw lines** and looked for **flat** keys (`queue.waiting: ...`).
* `Messages.writeMissingKeys()` saves through `YamlConfiguration`, which rewrites the file as
  **nested YAML** (`queue:` / `  waiting:`).

So on every already-running server the pattern matched nothing, migration silently did nothing, the
file kept `{min}`, and the counter rendered `1/4` forever. Chat was unaffected because that line is
built through `join.success`, which never used `{min}`. Reproduced on Paper 1.21.1 before the fix:
planted nested `{min}` file, server logged no migration at all, boss bar read `Waiting for players
(1/4)` while chat read `(1/8)`.

### Fixed

`Messages` now migrates **the parsed values**, not the file text, so the YAML shape cannot matter:

* `migrateLoadedValues(file)` runs after the values are loaded and before missing keys are written.
* Only the two capacity keys are touched (`queue.waiting`, `bossbar.waiting`) and only when a template
  mentions `{min}` and does **not** mention `{max}` already - an admin who deliberately writes
  `({current}/{max}, {min} to start)` keeps their text.
* `capacityTemplate` / `showsMinimumAsCapacity` are public pure helpers, so the rule is unit-tested.
* Each rewrite is logged, the original file is backed up as `messages.yml.v<version>.bak`, and the
  change is persisted in place.

The start minimum itself is untouched: `match.min-players` still decides when the countdown starts,
and `{min}` remains available for messages that genuinely want it.

### Verified

* Headless: **341 checks, 0 failures** (+7 for the migration rule).
* Live, 1 player, min 4 / capacity 8: chat `(1/8)`, above-hotbar `(1/8)`, boss bar `(1/8)`.
* Live, 2 players: all three surfaces `(2/8)`.
* `tools/live/fix_queue_counts.js`: **9/9**. Negative control on the previous build reproduces the
  report: `chat=1/8 bar=1/4 boss=1/4`, 5 of 9 checks failing.

## 1.2.5 (second fix) - clone skin *layers*: hat, jacket, sleeves, trousers

Reported after the texture fix landed: from the TLauncher client the clone's **base** skin matched
the premium player's, but the clone was missing the skin's decorative layers - hat, jacket, sleeves,
trouser trim - while the real player showed all of them. Screenshot: two `Itz_RealAle` figures, one
flat, one with the gold/cyan detailing and a visibly offset outer layer.

### Root cause

A player model's outer layers are enabled by one entity metadata field:

```java
// net.minecraft.world.entity.player.Player (Paper 1.21.1)
DATA_PLAYER_MODE_CUSTOMISATION : EntityDataAccessor<Byte>   // accessor index 17
DEFAULT_MODEL_CUSTOMIZATION = 126                           // 0x7E = every layer except the cape
```

A real player's entity carries it from the moment it exists. A **packet-only clone is not a server
entity**, so nothing ever sent it, and a client paints an entity it was never told about with the
new-entity default: **0, i.e. every outer layer hidden**. The base skin still renders because it
comes from the profile - which is exactly the symptom: same skin, fewer details.

### Fixed

* The accessor is resolved **by name** at startup (no hardcoded index) and is only used after
  verifying it is backed by `EntityDataSerializers.BYTE` (compared by identity - `EntityDataSerializer`
  exposes a `StreamCodec`, not the wrapped type, so "what type does it carry" cannot be queried).
* The clone is sent **the owner's own byte**, read from the owner's entity metadata, so a player who
  switched layers off in their client is reproduced faithfully instead of being forced to "all on".
  Falls back to `0x7F` (all seven) when the owner's value cannot be read.
* Sent immediately after the spawn packet, again after every re-spawn (a client rebuilds the entity
  with default metadata), and re-checked every update tick so a mid-round change is picked up.
* If the accessor is missing or is not a Byte accessor, the feature logs once and disables itself -
  never sending a value the serializer cannot encode.

> **A wrong value type here is worse than the bug.** Sending an `Integer` makes
> `ClientboundSetEntityDataPacket` fail to encode and **kicks every client in the round**. That was
> hit during development and is now guarded by the type check above and by a regression assertion.

### `/mr skindiag` now also reports

model type (`slim`/`default`) for the clone and the owner, the layer bits sent vs the owner's
(`clone=1111111 [cape, jacket, ...]`), and `MISMATCH` if they differ.

### Tests

* headless **334/334** (+10): mask bits, byte round-trip, superset of the vanilla default 126.
  Mutation-verified - setting the mask to `0x00` fails 8 of them.
* live **`fix_skin_layers.js` 14/14**, asserted on decoded packet bytes: the byte is present, is not
  zero, equals the owner's, every one of the seven layers is on, it survives a crouch, no client is
  kicked, and `skindiag` agrees. A **pre-fix control run** of the same probe shows the byte was
  simply `NOT SENT` for clones (`2000000 -> NOT SENT`) while real players had it - so the test is
  known to fail on the old build rather than merely passing on the new one.

### Also fixed: a `fix_head_swing` flake (test, not plugin)

`MatchListener.onSwing()` treats the assassin's arm swing as an attack attempt: if a mirrored clone
is in the swing ray and no real player is in front, it resolves the round as `HIT_CLONE` and the
assassin is eliminated. The suite swung without controlling what the assassin faced, which produced
intermittent `alive 4->3` with everyone at full health. The suite now points the assassin at open sky
before the swing tests: 3 consecutive clean runs (26/26).

## 1.2.5 — clone skins: match the owner's fallback, and make the client's choice visible

Reported: from an SP/TLauncher client, a premium player (`Itz_RealAle`) and their clone showed two
**different** skins, while the same scene looked correct from the premium client.

### Root cause (established before any code changed)

A client does not draw "the default skin" when a profile has no `textures` property. It calls the
vanilla `DefaultPlayerSkin.getDefaultSkin(uuid)`, which picks between the two defaults **by UUID**:

```java
private static boolean isSlimSkin(UUID playerUUID) {
    return (playerUUID.hashCode() & 1) == 1;   // -> alex, else steve
}
```

That is a client-side decision the server cannot influence. Clones were announced under
`UUID.randomUUID()`, whose parity is independent of the owner's, so roughly half of all clones fell
back to the *other* default skin than their owner. The two default skins are visibly different
(orange-haired slim model vs brown-haired classic), which is exactly what the screenshot shows.

### Fixed

* **`cloneProfileId()`** keeps the clone's UUID random and unique - it must stay different from the
  owner's, or the client would merge the two profiles - but forces its `hashCode()` parity to match
  the owner's by flipping one bit. The id stays a valid v4 UUID.
* **A contradiction is now logged** if a resolved signed skin fails to land on the clone profile
  (the other way this can look: clone shows a default while the real player shows the real skin).
* **`/maceroulette skindiag`** reports, per clone, what a client will paint and why: signed textures
  or "NO textures -> client paints its default X", whether that matches the owner, the source, and
  the lookup detail when nothing was found. A screenshot cannot distinguish these cases; this can.

### Limitation this does not remove

Parity only makes the two fall back *to the same default*. A clone that received **no** textures
still shows a default skin - it just matches now. Making the clone wear the owner's real skin
requires a signed `textures` property, which an offline-mode server can only obtain from a skin
plugin (SkinsRestorer) or a proxy that forwards textures, never from the owner's own client. Run
`/mr skindiag` during a round to see which case applies.

### Tests

* headless 324/324 (11 new checks for the parity rule, uniqueness, v4 shape and the client's
  fallback consequence; mutation-verified - restoring `randomUUID()` fails 3 of them)
* `tools/live/fix_skin_fallback.js` 13/13: owner/clone fallback match for both parities, a textured
  owner (premium case), a skin-plugin-supplied skin, profile/entity UUID linking, `skindiag` output
* `preserve.js`: waits for `WAITING` before starting and picks the swap subject by aliveness

## 1.2.4 — root-cause pass: clone skins, queue capacity, randomised formation

The three reported issues were reproduced first, then fixed at the cause. No working system was
rewritten: the clone mirror, the arena, the combat rules and the swap are unchanged.

### Fixed

* **A clone kept a skin the player no longer had.** The skin resolver remembered its answer for
  thirty seconds. On a match that is longer than half a minute, a skin changed through the skin
  plugin - or applied a moment after the clone was announced - was ignored for the rest of the
  round, and the next thing that read the clone saw a skin that no longer existed. The cache is now
  keyed on the *content* it derived its answer from (both profiles plus the skin plugin's stored
  value) and lives one second, so a change is picked up on the next tick instead of being frozen
  out. This is the cause of the intermittent "clone shows the wrong skin" reports.
* **A clone stopped looking for a skin after six tries.** The old bounded retry gave up roughly two
  seconds after the clone was created, which is exactly when a skin plugin is often still resolving.
  The check now continues for the life of the clone, but cheaply: once every two seconds, and nothing
  is sent unless the fingerprint really changed.
* **Skin diagnostics told the truth.** The "skin for X stays" line re-runs the lookup, so a clone
  without textures states *why* ("no signed textures property - the server is offline-mode")
  instead of a bare "default". Lookup and "stays" lines are only written when the answer changes, so
  a quiet match no longer fills the log with the same line every two seconds.

### Verified (no change needed)

* **Queue capacity.** Minimum 4, capacity 8, every counter `n/8`, countdown starts at 4 and is not
  restarted when a player joins during it, the queue rejects a ninth player and the countdown is
  cancelled and restarted when it drops below four. `fix_rootcause.js` checks all of it, including
  that no surface still shows `4` as the maximum.
* **Randomised formation.** Every round shuffles the player-to-slot assignment and draws a new
  angular offset; clones stay mirrored at `Q = 2C - P`; the formation is complete before the assassin
  is chosen and movement unlocks only after the mace is granted.

## 1.2.3 — follow-up: the two issues that survived 1.2.2

Same two reports (clone skin, count UI), re-investigated from the installed state instead of
re-applying the 1.2.2 patch. Both had a second, independent cause; nothing else was touched.

### Fixed

* **The count fix now also reaches existing installs.** Fixing the shipped `messages.yml` was not
  enough: that file overrides the built-in defaults, and `writeMissingKeys` only adds *absent* keys,
  so an upgraded server kept `{min}` in two structures forever and still printed `(1/4)` above the
  hotbar. `messages.yml` now carries a `messages-version` marker; on load, older files are migrated
  **line by line on the raw text** (a YAML round-trip would reformat the whole file and drop every
  comment) with a log line per rewritten value, and the previous file is kept as
  `messages.yml.v<old>.bak`.
* **One `textures` property per clone.** The Bukkit and the server-side profiles can disagree (the
  former is a snapshot taken at clone creation), and the merge kept both, so a clone could be
  announced with two different `textures` entries — which skin is rendered then depends on the order
  the client walks the list. The merge now keeps exactly one, preferring the signed value and, among
  equals, the most recent one, placed first.

### Diagnostics

* The plugin logs one line at startup when it detects an **offline-mode** server, because in that
  mode Mojang supplies no skin textures at all: clones fall back to the default skin *and so do the
  real players as seen by everyone else*. That is the server mode, not a plugin failure — it is now
  stated instead of silently producing skinless models.

### Tests

* `fix_counts.js` grew the upgrade path (1.2.1-shaped `messages.yml` → reload → migration, `{max}`,
  `.v0.bak`, late joiner sees `n/8`) and now seeds the shipped config so an interrupted run cannot
  poison the next one; `fix_skin.js` was rewritten around two distinct synthetic skins, real-vs-clone
  UUID separation, verbatim payload copy, exactly one property, and profile-before-spawn ordering.
* `consistency_check.py` fails the build if a capacity template goes back to `{min}`, if
  `join.success` stops using `{max}`, or if `messages-version` disappears.
* Headless **260/260**, `consistency_check.py` `OK`, live **214/214** across thirteen suites (run on
  the 1.2.2 build of this code — 1.2.3 differs only in the version string; `fix_counts.js`,
  `preserve.js` and `fix_polish.js` were re-run green on the 1.2.3 jar).

## 1.2.2 — bug-fix session

Five reported defects and one round-start requirement. Nothing was redesigned; the arena, the clone
system, the combat rules and the match architecture are untouched.

### Fixed

* **The clone's head now follows the owner's look direction** (left/right, up/down, rapid turns, while
  moving, while crouching). The body yaw already arrived in the move packet, but no
  `ClientboundRotateHeadPacket` was ever sent, so the client kept the spawn-time head yaw. Root cause
  of *both* this and the missing arm swing: the packet builder verified its own buffer with
  `FriendlyByteBuf.copy()`, which resolves to netty's `AbstractByteBuf.copy()` and returns a plain
  `ByteBuf` without `readVarInt()` — the check failed on every call and both features were silently
  disabled at runtime. The verification now reads a `duplicate()` of the backing buffer.
* **The clone reproduces the owner's arm swing** (one `ClientboundAnimatePacket` per real swing),
  including rapid swings, while moving and while crouching. Purely visual: no damage, no hit
  detection, no attempt spent, no round-state change. A real smash afterwards still eliminates.
* **The clone wears the owner's skin.** Two real causes: the Bukkit-API property copy short-circuited
  the server-side `GameProfile` copy, and authlib 6's `Property` exposes record accessors
  (`name()/value()/signature()`), so reading `getName()/getValue()/getSignature()` produced nameless,
  valueless properties. Both sources are now merged (signed copies preferred) through a
  version-agnostic accessor. A malformed property is skipped instead of being sent — sending one made
  the `player_info_update` encoding throw and **disconnected every client**.
* **Spawn positions**: one alternating ring of `2N` slots (`2π/(2N)`), players on N consecutive slots,
  clones diametrically opposite. Before, players were spread at `2π/N`, so with an even player count
  every clone landed exactly on another player's spawn.
* **Count UI**: `queue.waiting` and `bossbar.waiting` printed the *minimum* (`4`) while the chat line
  printed the *maximum* (`8`). Both now use the configured capacity. The waiting/countdown boss bar,
  which was configured but never shown (the bar was only created when a match started), is now shown
  to queued players.

### Added

* **Round-start formation**: every round recomputes the 2N circle for the current living count,
  teleports the survivors onto it and recreates/updates their clones before the mace selection starts.
* **Round-start freeze**: players cannot walk, sprint, jump or be knocked around from the formation
  until the mace **and** the wind charge are in the assassin's inventory; movement is released exactly
  at that moment. The lock is derived from the state machine (`ROUND_INTRO`, `ASSASSIN_ANNOUNCE`,
  `MACE_TRAVEL`), so no code path can forget to clear it, and a 10-tick safety sweep plus
  `releaseAll()` on every exit path guarantee nobody stays frozen. Plugin teleports, the mace
  animation and clone updates are unaffected.
* **A hung round can no longer stay hung**: the attack phase now carries a wall-clock deadline next to
  the scheduled timer, enforced by the existing 10-tick safety task (which already re-derives the
  movement freeze from the state machine). One round in the first full 1.2.2 battery stayed in
  `ATTACK` for 71 s without an elimination, a timeout or any log line, and never reproduced in six
  replays; both mechanisms now call the same idempotent `resolveRound(TIMEOUT, …)`, and the safety
  task logs `The attack timer did not fire for round N …` when it has to step in.
* New live suites `fix_spawn_ring.js` (23), `fix_head_swing.js` (26), `fix_freeze.js` (24) and
  `fix_counts.js` (15). Headless suite grew from 222 to **260** assertions.
* Suites fixed while running the final battery (test defects, not plugin defects): a stale packet
  listener in `fix_head_swing.js` that counted every swing twice once the viewer changed, an
  inventory sample taken in the same millisecond as the grant and a hard-coded "the quitter is Carol"
  assumption in `fix_freeze.js`, a display sample taken outside the ~4 s window in which the
  decoration exists in `preserve.js`, and a hard-coded "four players are alive" in
  `fix_head_swing.js` that is wrong in a round that continues with three. `fix_counts.js` now also asserts the **boss bar** and the
  **action bar** on every count 1…8, not only their texts.

## 1.2.1 — polish release

Two requested gameplay refinements, verified on a live Paper 1.21.1-128 server. No existing system was
rewritten; the arena, cloning, mace flight, smash rule, round loop and cleanup are untouched.

### Added

* **Clones now mirror crouching.** A sneaking owner's clone sneaks, stands up when they do, and keeps
  up through rapid toggling. It is sent as the same synched-entity-data a vanilla client uses for its
  own player — entity data key `0` (`DATA_SHARED_FLAGS_ID`) with bit `0x02` and key `6`
  (`DATA_POSE`) with `Pose.CROUCHING` (5) / `Pose.STANDING` (0) — in a single
  `ClientboundSetEntityDataPacket`, only when the state changes. Purely visual: the clone is a
  client-side fake entity, so it has no hitbox, collision, damage or player-state effect, and clone
  hit detection (swing ray-cast) is unchanged. New pure class `core/ClonePose` + 8 headless
  assertions (including 100 rapid toggles).
* **The swap is now an item.** Every living player who still owns their swap receives a
  **`CLONE SWAP`** (`ECHO_SHARD` by default, `swap.item-material` to change it) in hotbar slot 8,
  named and with lore explaining the right-click, when the ability becomes available. Right-clicking
  it calls the **existing** `SwapManager.requestSwap` — the same method `/swap` uses. It is removed
  the moment it is used, on elimination, on leave/disconnect and at match end. Because the item is
  recognised by its persistent-data tag rather than its material, a lookalike item can never swap;
  dropping and pickups are refused, and the grant is count-based so it cannot stack.

### Changed

* `/swap` is kept (admins, habits, older docs) but obeys **exactly the same one-use-per-match
  rule** — it is refused with the same message once the item has been used, and both paths share one
  entry point, so there are not two swap systems.
* `messages.yml` gains `item.swap.name`, `item.swap.lore` and `item.swap.drop-denied` (109 keys in
  total; dropping the swap now says "You cannot drop the swap - it belongs to the match." instead of
  the mace message).
* `plugin.yml`'s `version:` is now stamped from `build.sh`'s `VERSION` when the jar is packaged, so a
  stale literal can no longer make the plugin report the wrong version.
* The live suites turn the bot with a rotation that is actually transmitted and drop the attacker onto
  the victim with several swings during the fall (`tools/live/lib.js`). `mineflayer`'s
  `lookAt(point, true)` marks the rotation as sent without sending it, which made server-side ray-casts
  (mirror hits) fail at random — a test artifact, not a plugin bug, but it had been hiding the real
  evidence.

### Fixed

* **Rendered clones drifted away from their mirror (found while chasing a flaky live check).** On
  1.21.x the only position packet a fake player can use is the *relative* move packet, and the code
  advanced the "last sent" reference only when the entity was spawned. Every packet therefore
  carried the total offset since the spawn, and the client added each delta to what it already had:
  the rendered clone ran away from the true mirror as soon as its owner moved (measured live: the
  clone was **21 blocks off after a 4-block walk**, and it kept growing). The reference position and
  angles now advance with every packet. Server-side mirroring, hit detection and swap were never
  affected — this was a rendering bug — and the new check in `fix_polish.js` walks a player and
  asserts the rendered clone stays on `Q = 2C − P` (error 0.00).
* **Crouch mirroring was impossible on 1.21.1 at first.** `Entity.DATA_SHARED_FLAGS_ID` and
  `Entity.DATA_POSE` are `protected`, so `Class#getField` failed (and `getField` never sees them);
  the lookup now walks declared fields up the hierarchy. `SynchedEntityData$DataValue` is a record
  whose 1.21.1 constructor is `(int id, EntityDataSerializer, T)`, not the accessor-based shape of
  later builds, which made every construction attempt fail with
  `IllegalArgumentException: argument type mismatch`. The value is now built from the constructor's
  own parameter types, so it works on either shape, and if neither exists crouch mirroring degrades
  to one warning instead of an exception.

### Tests and docs

* Headless suite: **222 assertions, 0 failures** (`clone crouch pose` 8, `configuration validation`
  now 23).
* Live release run on the shipped 1.2.1 jar: **115/115** checks — new `fix_polish.js` (26: crouch
  transitions, 10 rapid toggles, mirror intact, no cross-talk, crouch across a round change, swap item
  by right-click, consumption, second click inert, `/swap` refusal, drop refusal, elimination, match
  end) and new `fix_swap_lifecycle.js` (9: one item per living player, left-click inert, other slots
  inert, mid-round disconnect, no duplication on rejoin, out-of-match refusal, no item after
  `/mr stop`), plus a full re-run of the 1.2.0 suites (80: wind charge 13, smash rule 14, consecutive
  matches 13, preservation 19, death vectors 7, skin 7, blast 7).
* **Honest limitation:** the crouch is proven on the **wire** (a second client receives
  `flags=2` + `pose=5`), not by a human watching the crouched model; no vanilla client was available
  to eyeball it. Skin fidelity and all other visuals remain uninspected by a human.
* Reproducible build: `MaceRoulette-1.2.1.jar`, 54 classes, 153,078 bytes,
  SHA-256 `84eee94e4e2acdfaf7fa82a6dcc5d8ba14a06fbede4c82edc254bc9cc674caf4`.
* `docs/TESTING.md` §5.7 + §6.13–§6.14, `docs/FINAL_REPORT.md`, `docs/ARCHITECTURE.md` (new "Clone
  pose" section), `docs/CONFIGURATION.md`, `docs/SETUP.md`, `README.md` and `tools/live/README.md`
  updated.

## 1.2.0 — bugfix release

Three live-behaviour defects found while playing on a real Paper 1.21.1-128 server.

### Fixed

* **The wind charge could not be thrown.** The interaction listener cancelled every block
  interaction to protect the arena. Paper answers a cancelled interaction with
  `InteractionResult.FAIL`, and `FAIL` (unlike `PASS`) suppresses vanilla's `useOn → PASS → use()`
  fallback chain — which is exactly how a wind charge is thrown when the player clicks a block
  (the throw arrives as a follow-up `USE_ITEM` packet, not from the block interaction itself).
  The assassin's interaction during `ATTACK` is now left completely untouched; everyone else is
  still cancelled as before, so arena protection and every state check are intact.
  Live: `fix_wind.js` **13/13** — the charge launches, has real knockback, is consumed, cannot be
  duplicated, and the mace is retained.
* **Any mace hit eliminated the target.** The rule is *a living opponent may only be eliminated by a
  genuine mace smash*. The decision now lives in a pure, unit-tested `CombatRules` class: the
  attacker must be the assassin, in `ATTACK`, with an unspent attempt and a mace in hand; the victim
  a living opponent; the cause a direct melee hit; and the hit must be a real smash — the server's
  `minecraft:mace_smash` damage type when available (1.21.2+), otherwise vanilla's own predicate on
  server-tracked state (`fallDistance > 1.5` and not elytra-flying). Damage *magnitude* is never
  used as evidence. A refused hit is cancelled with feedback and costs nothing.
  Live: `fix_combat.js` **14/14**, and two consecutive matches won with smashes only
  (`fix_match.js` **13/13**).
* **Clone skin property copy hardened (fidelity still unverified).** The fake player profile now
  copies every profile property from the real player explicitly and logs what it found
  (`skin for X: custom (N profile properties, textures=yes)` / `default (no textures property …)`).
  Live: `fix_skin.js` **7/7** — a synthetic `textures` property reaches the clone's own profile under
  its own UUID on the wire, skinless players report `default` without an error, and the mirror is
  untouched. **Skin fidelity needs a human on an online-mode server**: the test server is
  offline-mode and has no skin textures at all.

### Fixed after the first "green" run — event priority

* **The smash rule could stop working after a server restart.** `onDamageByEntity` (decides the
  smash) and `onDamage` (protects participants by cancelling melee damage) were both at
  `EventPriority.HIGH`. Bukkit does not define the order of two handlers at the same priority — it
  follows the JVM's method-scan order — and it differed between two server starts: the same jar
  scored 14/14 in one process and 11/14 in the next, with every smash silently cancelled. The
  protection handler now runs at `HIGHEST`, so "decide first, protect second" is explicit and
  deterministic. Proven by running the combat suite in **three separate server JVMs** (14/14 each).

### Hardened (no behaviour change intended)

* Environmental damage is cancelled for the whole match, including the inter-round shrink; falling
  off the arena is handled by the void check, not by damage.
* `causeOf` maps only `PROJECTILE` to the projectile cause — magic (and every other environmental
  cause) can never eliminate anyone.
* `combat.allow-foreign-damage` now only softens `ENTITY_ATTACK` from outside the match and can never
  be lethal.

### Tests and docs

* Headless suite: **209 assertions, 0 failures** (new `combat rules` group: 27 assertions).
* Live re-run on the shipped jar: **108/108** checks across seven suites and **three separate
  server processes** (wind charge 13, smash-only elimination 14 ×3 JVMs, consecutive full matches 13,
  collateral-regression preservation 19, death vectors 7, smash-explosion bystander 7, skin plumbing
  7) on Paper 1.21.1-128 with 4 protocol clients each.
* `docs/TESTING.md`: new §5.6 with the per-suite evidence, §6.9–§6.11 with the root cause of each
  fix, and an expanded "not covered" list. `docs/ARCHITECTURE.md`, `docs/CONFIGURATION.md`,
  `docs/FINAL_REPORT.md`, `README.md` and `docs/SETUP.md` updated to match.
* Regression suites are now **in the repository** under `tools/live/` (with the throw-away
  diagnostic plugin used for server-side evidence), so the live evidence can be reproduced.
* Reproducible build: `MaceRoulette-1.2.0.jar`, 53 classes, 147,722 bytes,
  SHA-256 `a0486341fbe1277e4911498bb37043b5288bc02281376bc6551785b31678b44c`.

## 1.1.0

* New admin command `/maceroulette forcestart` (alias `/mr fs`): starts a match with as few as two
  players, ignoring the normal minimum, behind `maceroulette.admin` and a config flag. Plain
  `start` keeps honouring the minimum.
* The version banner now reads the real plugin version instead of a hard-coded string.
* A refused start no longer empties the queue.

## 1.0.0

* First complete release: mirrored clones (`Q = 2C − P`), one assassin per round, a flying mace,
  exactly one attempt, shrinking circular arena, generated lobby and arena with full block
  restoration, `/swap`, configuration and message catalogue, 4–8 players, spectating and cleanup.
