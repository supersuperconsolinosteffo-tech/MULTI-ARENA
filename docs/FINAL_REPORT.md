# Mace Roulette - final report (1.3.0, single-server multi-arena refactor)

## 0. Session summary

| | |
|---|---|
| Repository | `supersuperconsolinosteffo-tech/MULTI-ARENA` |
| Branch | `arena/87eca2f1-multi-arena` (branched from `main` @ `25128184997120cde30cd74f4869fab08fadaa2d`) |
| Start commit | `25128184997120cde30cd74f4869fab08fadaa2d` (v1.2.5 zip on `main`) |
| Commits | `94b350f` feat: implement isolated single-server multi-arena architecture<br>`ba268ce` fix: percent placeholders, O(1) entity index, paginated GUI, stricter player routing |
| Delivered | v1.3.0 with isolated concurrent arenas on one Paper server / one JVM / one plugin instance |
| Build | `dist/MaceRoulette-1.3.0.jar` - 89 classes, 271,529 bytes, class file version 65 (Java 21), verify OK |
| JAR SHA-256 | `66dc58ef343223a31a7cbfe9aa3cfb666137e3dbabf8065f5d6dcb48b5a80ced` (reproducible: two builds produced the same file) |
| Tests | `./tools/run-tests.sh` -> **577 passed / 0 failed** (was 341 before the refactor) |
| Consistency | `python3 tools/consistency_check.py` -> OK (config 52/68, messages 190/191, permissions 4/9, `arenas.*` prefix allowed) |
| Jar verify | `python3 tools/verify_jar.py dist/MaceRoulette-1.3.0.jar dev.maceroulette.MaceRoulettePlugin` -> OK |

## 1. What changed structurally

The v1.2.5 plugin had exactly one match: `MaceRoulettePlugin` held one `GameManager`, one `ArenaManager`
(geometry), one `UIManager`, one `MovementFreeze`, one clone manager, one block journal. Every one of
those is now **per arena**, and the old singular accessors were removed from the plugin class so that
code needing cross-arena state cannot compile.

```text
MaceRoulettePlugin            stateless services only: config, messages, items, player snapshots,
                              global lobby plaza, menu, ONE 10-tick safety tick
  └── ArenaManager            Map<String,Arena> + Map<UUID,Arena> (O(1)) + arenas.yml + matchmaking
        ├── Arena "arena1"    state machine, session, platform+journal, clones, maces, swap,
        │                     eliminations, freeze, UI, audience, entity ownership, tasks, players
        ├── Arena "arena2"    (identical, fully independent)
        └── Arena "arenaN"
```

Key moves:

* `game/Arena` is new and owns one match end to end.
* `game/ArenaManager` is now the registry (`Map`, persistence, matchmaking, main lobby, visibility).
  The old geometry manager became `game/ArenaPlatform`.
* `game/GameManager` is an orchestration layer for one arena: no global session/queue/tasks/players.
* `ui/UIManager` became `game/ArenaUI`, bound to one arena.
* `game/MovementFreeze` became `game/FreezeManager` (per arena).
* `game/BlockJournal` is per arena (`journals/<id>.yml`) and `JournalCore`-backed.
* New `core/` (Bukkit-free, unit-tested): `ArenaIds`, `ArenaState`, `ArenaPoint`, `ArenaSettings`,
  `ArenaDefinition`, `ArenaSnapshot`, `ArenaRegistry`, `ArenaStore`, `Audience`, `EntityOwnership`,
  `IsolationPolicy`, `JournalEntry`, `JournalCore`.
* `MaceRoulettePlugin` now runs a single safety tick that iterates the arenas with per-arena
  `try/catch`; idle and disabled arenas schedule no work at all.

## 2. Isolation guarantees (what is enforced, and where)

| Concern | Mechanism | Enforcement point |
|---|---|---|
| player -> arena lookup | `ArenaRegistry` `Map<UUID,String>` + `Map<String,arena>` | `ArenaManager.arenaOf/assign/release` |
| damage / projectiles / explosions / wind charges | `IsolationPolicy.route` + `routePlayer` (both ends validated) | `listener/MatchListener` |
| clone packets | explicit per-arena `Audience`, re-checked per packet | `game/clone/PacketCloneRenderer`, `MannequinCloneRenderer` |
| entity ownership | `EntityOwnership` per arena (+ `ArenaManager.ownerOfEntity`) | spawn/despawn paths, hitbox handlers |
| block changes | one `BlockJournal` + one `JournalCore` per arena, newest-first restore | `game/ArenaPlatform` |
| shared-world geometry | conflict check with `arenas.conflict-margin` | `ArenaManager.conflicts` (refuses `/mr save`) |
| chat / titles / action bars / boss bars / sounds / particles | `ArenaUI` sends to `arena.audience()` only | `game/ArenaUI` |
| player visibility | plugin-scoped `hidePlayer`/`showPlayer`, owned-pair bookkeeping | `game/ArenaVisibility` |
| player state | arena-tagged snapshots, never overwritten, consumed once | `game/PlayerStateManager` |
| tasks | per-arena task set, cancelled with the arena | `GameManager.cancelAllTasks/shutdown`, `Arena.dispose` |

No `Bukkit.broadcast*`, no `World#playSound`/`#spawnParticle` in gameplay code, and no
`Bukkit.getOnlinePlayers()` in `game/clone/` (verified by grep; the only remaining server-wide calls are
the plugin's safety tick, the visibility sweep, the lobby compass loop and the shutdown purge, all of
which are deliberately global).

## 3. Commands and GUI

Admin: `setmainlobby`, `create`, `delete`, `setcenter`, `setlobby`, `setmin`, `setmax`, `setradius`,
`save` (validate -> persist -> platform -> journal -> WAITING, all-or-nothing), `list`, `reload`,
`start`/`forcestart`, `stop`, `info`, `skindiag`, plus the 1.2.x compatibility subcommands.
Players: `join [id]` (quick-join), `leave`, `menu`/`gui`, `/swap`.

The GUI is a 6-row chest inventory owned by a marker `InventoryHolder`: state-coloured icons
(lime WAITING, yellow STARTING, red INGAME/full, grey disabled), id/state/count/max/world lore,
45 entries per page with prev/next arrows, and a re-validation on every click (a full, busy or deleted
arena cannot be joined from a stale menu). Clicks and drags are always cancelled, so nothing can be
extracted.

## 4. Persistence and migration

* `arenas.yml` schema-version 1 (`core/ArenaStore` owns the schema, `game/ArenaStoreFile` the I/O).
  The main lobby and every arena (display name, enabled, world, centre, waiting lobby, optional
  min/max/radius) are stored; missing per-arena values inherit `arenas.default-*`.
* Reading preserves incomplete or malformed arenas (with warnings) and never enables them; a newer
  schema is read with a warning; a missing schema is treated as 1.
* Runtime match state is never persisted as active: after a restart, arenas are reloaded and validated
  from scratch.
* First start on a 1.2.x server adopts the classic `config.yml` centre/lobby as arena `main`, so
  `/mr join` keeps working without any setup.
* Plugin reload keeps running matches' runtime objects and defers their new configuration until the
  match ends (no duplication, no orphaned clones/journal).

## 5. Tests

`./tools/run-tests.sh` -> **577 passed / 0 failed**. The pre-refactor 341 assertions are all still
present and passing; the new `MultiArenaTests` suite adds 236 assertions across: arena independence,
player mapping, matchmaking and capacity safety, packet-audience isolation, block journal
independence, event/entity routing (including the stricter `routePlayer` rule and entity-index
idempotency), player state and visibility, `arenas.yml` persistence and migration, command/GUI rules,
lifecycle mapping, percent-placeholder rendering, and two matches running in parallel.

These are headless unit tests over the Bukkit-free core and the constructible game classes. They do not
start Paper, and the byte-level packet send is verified at its single choke point (`Audience`) rather
than on a real connection. The live Paper suites documented earlier in `docs/TESTING.md` were run for
1.2.x; **no live Paper run was performed for 1.3.0 in this session** - see §7.

## 6. Quality gates

| Gate | Command | Result |
|---|---|---|
| Build | `JAVA=... ./build.sh` | 89 classes, 271,529 bytes, no errors, no warnings |
| Tests | `JAVA=... ./tools/run-tests.sh` | 577 passed / 0 failed |
| Consistency | `python3 tools/consistency_check.py` | OK |
| JAR | `python3 tools/verify_jar.py dist/MaceRoulette-1.3.0.jar dev.maceroulette.MaceRoulettePlugin` | OK |

## 7. Limitations (honest list)

1. **No live Paper run for 1.3.0.** The build compiles against the real Paper 1.21.4 API and all
   headless gates pass, but this session had no Paper server. Multi-arena behaviour that only a real
   server can show (two matches with real clients, packet-level clone visibility, boss bars) is
   covered by unit-level isolation tests, not by a live run.
2. **GUI item assertions are not unit-tested** because the offline `ItemStack`/`Material` registry is
   unavailable in this environment; the menu's decision logic (availability, colours, pagination
   bounds) is tested, the item construction is compile-checked only.
3. **`YamlConfiguration.save()` is not exercised** offline (snakeyaml is not on the offline path); the
   `arenas.yml` schema read/write is tested through `ArenaStore`'s in-memory source, and the Bukkit
   write path is compile-checked.
4. **Single JVM, single main thread** by design: arenas have separate state, not separate threads.
5. **Two arenas in one world share the world**; only journals, footprints and the conflict check keep
   them apart. Very large radii in a small world can therefore make `/mr save` refuse a second arena;
   that is intentional.

