# Mace Roulette v1.3.2 — final report

**Verdict: NOT YET RUNTIME-CERTIFIED.** Four real defects were found and fixed with regression tests;
the multiplayer acceptance run itself could not be executed because this environment cannot obtain a
Paper/Mojang server artifact (§5). Nothing below claims a live-server result.

| | |
|---|---|
| Branch | `arena/87eca2f1-multi-arena` |
| Start commit | `e1620bd` (v1.3.1, clean tree) |
| Deliverables | `dist/MaceRoulette-1.3.2.jar`, `dist/MaceRoulette-1.3.2-ServerPackage.zip` |
| JAR size / SHA-256 | 381 978 B / `10240bc51ff98fa64a1bdad7ce3ff1d516a1e99e944f6feb3e957f1b345b5a71` |
| ZIP size / SHA-256 | 399 949 B / `b5fa1957665d8d2f2c3af32e8c4c4c15a8486d2fad957254f042a4a959a4639b` |
| Classes | 125 (class file version 65 = Java 21) |
| Tests | **1052 passed / 0 failed** (1004 inherited unchanged + 48 new) |
| Consistency | `config 81/105, messages 270/271, permissions 4/12 — OK` |
| Jar verification | OK (`plugin.yml` name=MaceRoulette version=1.3.2 api-version 1.21) |
| Package verification | extract → 15 files verified, embedded jar validated |
| Runtime validation | **levels A–C only**; D (real Paper) and E (real clients) blocked — see §5 |

## 1. What this release is

1.3.2 is a **fix release**, not a feature release. It adds no configuration key, removes nothing and
changes no architecture. The work was the multiplayer acceptance audit: read the Bukkit layer against
the acceptance scenarios (Play Again, Back to Lobby, GUI safety, cross-arena isolation), find real
defects, fix each minimally, pin each with a regression test, rebuild, repackage.

Four defects were found. Three of them are user-visible data or security bugs that no unit test had
been able to catch, because each lives in a call *ordering* or an event-listener guard rather than in
a pure rule.

## 2. The four defects and their fixes

### 2.1 Play Again destroyed the player's inventory (critical)

`GameServices.playAgain` ran: `terminateParticipation` → **`playerStates.enterLobbyNeutral`** →
`findBestArena` → `game().join`.

`terminateParticipation` restores the pre-match inventory (exactly once); `enterLobbyNeutral` then
cleared inventory, armour, offhand, effects, XP, health, food and game mode; `join` called
`playerStates.capture`, which recorded that empty state as the player's **original** state. One
"Play Again" click therefore permanently deleted everything the player owned, and every later "Back
to Lobby" faithfully restored the emptiness. Back to Lobby itself was never affected (no neutral
step in that path).

* **Fix:** the neutral reset is removed from the Play Again path. The restored inventory is what the
  next match captures; the next match's `startMatch` already calls `enterMatchState` — a full reset
  *after* the capture — before anybody spawns. Players without a snapshot still get
  `resetToLobbyBaseline` inside `terminateParticipation`, so nobody enters an arena in unknown gear.
* **Regression:** the Play Again path must not contain `enterLobbyNeutral`; it must still terminate
  the old participation first; capture-once and restore-once must still exist. Verified by reverting
  the fix: the suite fails.

### 2.2 An eliminated player could end up with no exit button

The shipped `spectator` layout has three entries, only two of them enabled (Play Again slot 0, Back to
Lobby slot 8); "Teleport to Player" ships `enabled: false`. `giveLayoutSafe` never overwrites an
occupied slot, and an eliminated player is handed the buttons *before* the match items are purged in
some paths — so with a full hotbar both buttons could land in fallback slots or be skipped. The
post-elimination screen is mandatory, so this left players with no in-game exit.

* **Fix:** `EliminationManager.giveSpectatorButtons` grants the spectator layout and then merges the
  `post-match` layout (the same two buttons at slots 0 and 8) on top. Used for a fresh elimination,
  for a disconnected-then-eliminated spectator and for a reconnecting spectator. A reconnecting
  **living** participant is no longer given the post-match layout at all — it was handing a Play
  Again button to a player inside a running match; their sidebar and boss bar are restored instead.
* **Regression:** both layouts must keep exactly two enabled buttons in the same two slots, the helper
  must exist, and both elimination paths must use it.

### 2.3 The statistics, spectator-list and party GUIs were not read-only

`UiListener` cancelled clicks only for `PostMatchMenus.Holder` and `ArenaMenu.MenuHolder`. The three
inventories built by `StatsMenu` (`stats`, `spectate`, `party`) were not covered, so their paper, heads
and dyes could be taken out, dropped, stored in a chest or used in a crafting grid.

* **Fix:** one `isPluginInventory(...)` guard used by both the click and the drag handler, covering all
  three holders. Menu semantics moved into `handleMenuClick`: a spectator target is re-validated
  against the arena membership and the eliminated set before the teleport, and the party menu's
  "Create a party" icon now actually creates the party. Two new messages
  (`spectator.target-gone`, `spectator.teleported`).
* **Regression:** the guard must name each holder exactly once, both handlers must consult it, and
  the menu handler must only run when no tagged item was clicked.

### 2.4 A player of arena A could edit blocks inside arena B

`onBlockBreak`/`onBlockPlace` asked only "is this place protected?". Arenas are guaranteed to be 34
blocks apart, not to have disjoint volumes, so a participant of arena A standing in arena B's footprint
could break and place B's blocks — and B's reset would have to undo edits nobody journaled. Block
explosions were not routed through an owner at all.

* **Fix:** `isProtected(location, actor)` adds a second, independent reason to refuse a block edit:
  the actor belongs to another arena (or to none) and the block belongs to an enabled arena. This is
  deliberately **not** tied to `arena.protect`, because it is the cross-arena guarantee and not a
  cosmetic option. `BlockExplodeEvent` is now routed through the arena owning its source block, the
  same way `EntityExplodeEvent` already was.
* **Regression:** both events must pass the actor, the foreign-block rule must compare the owning
  arena with the actor's arena, and the rule must stay outside the `protectArena` branch.

## 3. Architecture and isolation: unchanged

One Paper server, one JVM, one plugin instance, any number of independent arenas. No arena object
gained a global reference; `plugin.game()`, `plugin.ui()`, `plugin.freeze()` and `plugin.clones()` do
not exist. `Arena` still owns its state machine, session, platform + journal, clones, maces, swaps,
eliminations, freeze, UI, entity set and task set; `ArenaManager` is still the only authority for
"which arena is this player in"; clone audiences, `EntityOwnership`, per-arena `BlockJournal`,
shared-world conflict checks, single-consume snapshots and safe reload/shutdown are untouched. The
snapshot semantics required for this project (captured once, restored exactly once) are preserved —
defect 2.1 was precisely a violation of them and is now closed.

## 4. Tests

| Suite | Kind | Count |
|---|---|---|
| geometry, formations, plans, state machines, sessions, combat, config, messages, clones, raycast, full match | unit (pure core) | inherited |
| multi-arena isolation | unit + simulated | inherited |
| v1.3.1 experience (items, scoreboards, statistics, parties, transitions, reconnection, matchmaking, configuration) | unit | inherited |
| v1.3.1 package (resources, config parity, items, scoreboards, jar, zip) | file/integration | inherited |
| **v1.3.2 regressions** | behavioral + structural | **48** |
| **total** | | **1052 passed / 0 failed** |

No existing assertion was weakened, deleted or skipped: the 1004 of 1.3.1 still run and pass, and the
48 new ones are additive. Each fix was validated by temporarily reverting it and confirming that the
corresponding assertion fails.

Labels, so the counts are not confused with acceptance testing:

* **unit** — pure Java, no Bukkit: 1052 shared with the structural group;
* **mocked integration** — none new in 1.3.2 (the decision layer is asserted through headless fakes);
* **real-Paper tests** — **0**;
* **real-client tests** — **0**.

## 5. Runtime validation — level of coverage (honest)

| Level | Performed? |
|---|---|
| Unit (no server) | **Yes** — 1052 assertions |
| File/package integration (real YAML, real jar, real zip extracted and verified) | **Yes** |
| Mocked Bukkit / structural | partially — the decision layer and the listener guards are asserted, not the packet |
| Real Paper server | **No** |
| Real protocol clients | **No** |

**Why not — the exact blocker.** The sandbox permits outbound connections to an allowlist only
(`github.com`, `codeload.github.com`, `api.github.com`, `registry.npmjs.org`, `pypi.org`,
`files.pythonhosted.org`). Paper's distribution hosts (`api.papermc.io`, `fill.papermc.io`), Purpur's,
Maven Central, and every Mojang host (`piston-data.mojang.com`, `launcher.mojang.com`,
`libraries.minecraft.net`) close the TLS connection (`SSLZeroReturnError`). The GitHub API is
reachable, but `PaperMC/Paper` and `PurpurMC/Purpur` releases contain **no binary assets**; the forks
that do publish jars (`GaleMC/Gale` 1.20.1-era, `KaiijuMC/Kaiiju` — a **Folia** fork,
`GlowstoneMC/Glowstone`) serve them from `objects.githubusercontent.com`, which is blocked, and none of
them is Paper 1.21.4 — using one would violate the rule against substituting a jar while claiming
Paper compatibility. npm and PyPI only carry downloaders that fetch from the blocked hosts. No server
jar exists on disk (`libs/paper-api.jar` is the compile-time API and cannot even initialise Bukkit's
`YamlConfiguration`, which needs SnakeYAML from the blocked Maven Central). No docker/podman, no local
Maven/Gradle cache.

**What was run instead:** `./build.sh` (125 classes, jar verified), `./tools/run-tests.sh`
(1052/0), `tools/consistency_check.py`, `tools/verify_jar.py`, `tools/build_package.py 1.3.2`
(extracted and verified), and `node tools/live/lifecycle.js`, which honestly reports
`SKIPPED: no Minecraft server is listening on 127.0.0.1:25565. Nothing in this suite was executed, so
nothing is claimed.`

**What remains unverified** (all level D/E): a real Paper 1.21.4 start and plugin load, generated
config files on first start and after `/mr reload`, real GUI clicks and inventory diffs, two arenas
with ≥4 real clients and full cross-arena isolation in real gameplay, Play Again / Back to Lobby as a
client sees them, parties with real players, reconnection after a real network drop, statistics
surviving a restart, and resource cleanup measured over several real matches.

The complete, copy-pasteable procedure to finish the certification run is in
[RUNTIME-VALIDATION.md](RUNTIME-VALIDATION.md) §7.

## 6. Gates as executed

```
export JAVA=/tmp/jdk/bin/java

./build.sh
    -> 125 classes, class file version 65
    -> dist/MaceRoulette-1.3.2.jar 381 978 B, jar verification: OK
./tools/run-tests.sh
    -> passed: 1052   failed: 0
python3 tools/consistency_check.py
    -> consistency check: OK
python3 tools/verify_jar.py dist/MaceRoulette-1.3.2.jar dev.maceroulette.MaceRoulettePlugin
    -> jar verification: OK
python3 tools/build_package.py 1.3.2
    -> package verification: OK (15 files extracted), 399 949 B
node tools/live/lifecycle.js
    -> SKIPPED: no Minecraft server is listening on 127.0.0.1:25565 (nothing claimed)
```

## 7. Known limitations (unchanged from 1.3.1 unless stated)

1. **No real Paper/runtime run** in this environment (§5). Bukkit `YamlConfiguration` quirks, real GUI
   clicks, packet delivery and `save()` behaviour are untested here by necessity.
2. One JVM, one main thread — Folia is unsupported.
3. Two arenas may share a world when their circles do not overlap; overlapping definitions are
   refused. Since 1.3.2 a participant of one arena also cannot edit another arena's blocks (2.4), but
   a player can still walk into another arena's footprint.
4. A hard server kill loses in-memory snapshots and rejoin records; the block journal is replayed and
   players are restored to a *safe neutral state*, not to their exact pre-match inventory.
5. The post-match screen hands out items rather than requiring an open chest menu, so a player who
   closes their inventory can still click the right item.
6. Cosmetic deprecation warnings on the 1.21.4 API (`player.getMaxHealth()`, `sign.setGlowingText`)
   remain; they are pre-existing and do not affect the build.
7. New in 1.3.2: the cross-arena block rule refuses edits by a player without an arena inside any
   enabled arena's footprint. That is intended (it protects matches from bystanders), but an
   administrator building an arena while not a member of it must disable the arena or use world edit
   tools that bypass Bukkit events.

## 8. Commit and state

All changes are on `arena/87eca2f1-multi-arena`, on top of `e1620bd`, with no force-push and no branch
switch. The working tree contains only sources, resources, docs, tools and the `dist/` artifacts listed
above — no build cache, no test server, no credentials, no temporary worlds.
`dist/MaceRoulette-1.3.0.jar` and `dist/MaceRoulette-1.3.1.jar` are untouched (hashes in
[RUNTIME-VALIDATION.md](RUNTIME-VALIDATION.md) §1).

Commit message for this release: `fix: four multiplayer-acceptance defects (Play Again inventory,
spectator buttons, menu read-only, cross-arena block edits)`.
