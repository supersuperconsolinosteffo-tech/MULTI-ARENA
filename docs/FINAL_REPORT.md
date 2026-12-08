# Mace Roulette v1.3.1 — final report

| | |
|---|---|
| Branch | `arena/87eca2f1-multi-arena` |
| Start commit | `a03c7adf06547b05d2b7f77faa7b2b7789512b85` (v1.3.0, clean tree) |
| Deliverables | `dist/MaceRoulette-1.3.1.jar`, `dist/MaceRoulette-1.3.1-ServerPackage.zip` |
| JAR size / SHA-256 | 379 779 B / `b5f72eb3219de6a9321223221d9ba275b2e72b8fda6e8d905c8e3fd9ecc841dd` |
| ZIP size / SHA-256 | 397 244 B / `3700b490d3704636d11bfc5660b63b30a8e1469e437ceaf58dc5f01abf4e6efc` |
| Classes | 125 (class file version 65 = Java 21) |
| Tests | **1004 passed / 0 failed** (577 inherited from 1.3.0, unchanged) |
| Consistency | `config 81/105, messages 268/269, permissions 4/12 — OK` |
| Jar verification | OK (`plugin.yml` name=MaceRoulette version=1.3.1 api-version 1.21) |
| Package verification | extract → 15 files verified, embedded jar validated |

## 1. Architecture: unchanged, as required

One Paper server, one JVM, one plugin instance, any number of independent arenas. No arena object
gained a global reference; `plugin.game()`, `plugin.ui()`, `plugin.freeze()` and `plugin.clones()` do
**not** exist. The v1.3.0 guarantees are all still in place:

* `Arena` owns its state machine, session, platform + journal, clones, maces, swaps, eliminations,
  freeze, UI, entity set and task set;
* `ArenaManager` is the only authority for "which arena is this player in" (O(1) `Map<UUID,Arena>`);
* explicit clone audiences, `EntityOwnership`, per-arena `BlockJournal`, shared-world conflict checks,
  single-consume snapshots, safe reload/shutdown.

The new layer (`GameServices`) is *additive*: it asks the owning arena and never sets match state by
itself.

## 2. Features delivered

### 2.1 Full player lifecycle

Lobby → arena selection → waiting → starting → active → eliminated/spectating → finished →
**Play Again / Back to Lobby**, each step handling inventory, visibility, membership, UI, tasks and
teleport. Countdowns remain strictly per arena.

### 2.2 Main lobby and configurable items

`items.yml` defines four layouts (`main-lobby`, `waiting`, `spectator`, `post-match`) with
material / name / lore / slot / amount / custom-model-data / glowing / permissions / action / command
/ enabled. The lobby is independent of matches (own items, own sidebar, own protection), and plugin
items cannot be dropped, dragged, shifted out, swapped off-hand or stored in chests.

### 2.3 Arena selector

Paginated GUI (unchanged surface) with live state/colour/count, and `Matchmaking.refuseReason(...)`
re-validates every click: a full, disabled, running or deleted arena produces a reason instead of a
broken join. Quick-join still prefers the fullest eligible arena.

### 2.4 Post-elimination and post-match (mandatory)

* Eliminated players receive **Play Again** (slot 0) and **Back to Lobby** (slot 8) immediately, plus
  the spectator sidebar. They stay in `SPECTATOR` above the platform, cannot damage, interact, modify
  blocks, drop/pick items, affect clones or trigger a swap.
* At the end of a match every online participant gets the same two items; the winner gets a victory
  title, everybody else the elimination title; winner and participants are recorded once in the
  statistics.
* **Play Again**: `terminateParticipation` (clones, arena items, boss bar, session exit, mapping,
  reconnect record, menu, sidebar, exactly one snapshot restore, visibility) → neutral state →
  `findBestArena()` → join → waiting items → sidebar. No `/mr join` needed. No room → main lobby with
  a message.
* **Back to Lobby**: the same safe removal, then teleport to `mainLobbyLocation`, lobby items, lobby
  sidebar. Works even if the arena disappeared meanwhile; never touches another player.
* Both are debounced (`TransitionGuard`, 750 ms, per player and per action) and both share one code
  path with `/mr playagain` / `/mr backtolobby`, so a double click, a stale menu or a lagging client
  cannot duplicate an inventory or start two transitions. Item placement never overwrites a player
  item (taken slot → first free slot).

### 2.5 Reconnection and match recovery

`reconnect.*` (`grace-seconds` 60, `rejoin-arena`, `restore-inventory`). A disconnect while the match
is running keeps the mapping (no other arena can take the slot) and a `ReconnectRegistry` record; the
record is consumed exactly once on login, pruned on the safety tick, and drops when the arena is gone.
A disconnect while waiting/eliminated releases immediately. If the match finished while the player was
offline, the login goes to the lobby and the pending snapshot is restored there — once.

### 2.6 Statistics

`StatsStore` + `stats.yml`: matches, wins, eliminations, deaths, rounds, derived win rate, keyed by
UUID, atomic writes (temp file + move), semicolon-safe escaping, tolerance for corrupt/truncated/older
lines, leaderboard, GUI and scoreboard placeholders. Counting happens once per event
(`endMatch`, `beginRound`, `EliminationManager`), so a repeated callback cannot double count. No
database, no external service.

### 2.7 Parties

`Party` + `PartyManager` (pure Java): create, invite, accept, deny, leave, disband, kick, list,
leadership transfer, one party per player, invitations consumed once, capacity 2–16. `Matchmaking.forGroup`
places the whole party in one arena (all slots checked before the first teleport) or nobody, with an
explanation that includes the best free-slot count.

### 2.8 Scoreboards

`scoreboards.yml`, six states (`main-lobby`, `waiting`, `starting`, `ingame`, `spectator`, `ending`),
15-line cap, both `%name%` and `{name}` spellings, per-player scoreboards that restore the previous
scoreboard on exit, refreshed at most once per second and only when the text changed.

### 2.9 Configuration

`config.yml` gains `post-game`, `reconnect`, `stats` and `party`; new `items.yml`,
`scoreboards.yml`, `stats.yml` resources; every file is created and **additively migrated** (missing
keys appended, existing values never rewritten, invalid values clamped with a console warning).

### 2.10 Server package

`dist/MaceRoulette-1.3.1-ServerPackage.zip` → `MaceRoulette-1.3.1/` with
`plugins/MaceRoulette-1.3.1.jar`, `configuration/{config,messages,arenas,items,scoreboards,stats}.yml`,
`examples/{example-arena.yml,example-server-setup.yml}`,
`docs/{INSTALLATION,QUICK-START,CONFIGURATION,ARENA-SETUP,ADMIN-COMMANDS}.md`, `README.md`.
The two example arenas are **disabled templates with `REPLACE_` placeholders** — no coordinates are
invented. `tools/build_package.py` extracts the archive into a temporary directory and validates the
tree, the embedded jar, the absence of development files and credentials, and the placeholders, on
every build.

## 3. Tests

| Suite | Kind |
|---|---|
| geometry, formations, plans, state machines, sessions, combat, config, messages, clones, raycast, full match (15 groups) | unit (pure core) |
| multi-arena isolation, 1.3.0, unchanged (10 groups) | unit + simulated |
| **v1.3.1 experience**, 9 groups: items ×2, scoreboards, statistics ×2, party ×3, transitions, reconnection, matchmaking, configuration | unit |
| **v1.3.1 package**, 6 groups: resources, config parity, items, scoreboards, jar, zip | file/integration |
| **total 1004 passed / 0 failed** | |

New: `NetworkExperienceTests` (items, scoreboards, statistics, parties, transitions, reconnection,
matchmaking, configuration) and `PackageTests` (shipped YAML parses and contains every key the code
reads; config defaults equal the code defaults; `items.yml`/`scoreboards.yml` equal their code
defaults; the jar and the zip contain exactly what the docs promise). No existing assertion was
weakened or deleted — the 577 of 1.3.0 still run and pass.

## 4. Runtime validation — level of coverage (honest)

| Level | Performed? |
|---|---|
| Unit (no server) | **Yes**, 1004 assertions |
| File/package integration (real YAML, real jar, real zip) | **Yes**, 128 assertions |
| Mocked Bukkit objects | partially — the decision layer is asserted, not the packet |
| Real Paper server | **No** |
| Real protocol clients (mineflayer) | **No** |

**Why not.** No Paper/Mojang distribution host is reachable from this environment (`api.papermc.io`,
`fill.papermc.io`, `repo1.maven.org`, Mojang's piston/launcher/libraries hosts, Spigot, Bukkit and
Purpur all fail TLS), the GitHub API exposes Paper source tags but no release binaries, and no server
jar exists anywhere on the machine (only `libs/paper-api.jar`, the compile-time API). Fabricating a run
was not an option.

**What was run instead:** the complete build, the 1004-assertion suite, the consistency check, the jar
verification and the package build+extract verification. The real-client suite
`tools/live/lifecycle.js` was written and executed — against no server, where it honestly prints
`SKIPPED: no Minecraft server is listening … Nothing in this suite was executed, so nothing is
claimed.` Nothing in this repository claims a real-client or real-Paper run. The exact steps to
complete levels D and E are in [RUNTIME-VALIDATION.md](RUNTIME-VALIDATION.md).

## 5. Gates

```
./tools/run-tests.sh                              passed: 1004   failed: 0
./build.sh                                        125 classes, jar 379 779 B, verified OK
python3 tools/consistency_check.py                consistency check: OK
python3 tools/verify_jar.py dist/…-1.3.1.jar …    jar verification: OK
python3 tools/build_package.py 1.3.1              package verification: OK (15 files extracted)
```

## 6. Known limitations

1. **No real Paper/runtime run** in this environment (see §4). Everything that a live server would add
   (Bukkit `YamlConfiguration` quirks, real GUI clicks, packet delivery, `save()` behaviour) is
   untested here by necessity, not by choice.
2. One JVM, one main thread — Folia is unsupported (unchanged from 1.3.0).
3. Two arenas may share a world only when their circles plus `arenas.conflict-margin` do not overlap;
   overlapping definitions are refused instead of isolated.
4. A hard server kill loses in-memory snapshots and rejoin records; the block journal is replayed and
   players are restored to a *safe neutral state*, not to their exact pre-match inventory.
5. The post-match screen hands out items rather than opening a chest menu, so a player who closes
   their inventory can still click the right item; a menu variant exists but the item flow is the
   supported one.
6. Several cosmetic Bukkit members still report deprecation warnings on the 1.21.4 API
   (`player.getMaxHealth()`, `sign.setGlowingText`); they are pre-existing and do not affect the build.

## 7. Commit and state

Commit message: `feat: complete BedWars-style MaceRoulette network experience`.
The working tree contains only the source, resources, docs, tools and `dist/` artifacts listed above;
no build cache, no test server, no credentials and no unrelated file. `dist/MaceRoulette-1.3.0.jar`
is untouched.
