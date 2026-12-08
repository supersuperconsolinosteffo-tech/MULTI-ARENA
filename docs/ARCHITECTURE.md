# Architecture

The plugin is deliberately split into small, single-purpose classes. Nothing lives in the main
class except construction, command registration and the 10-tick safety task.

```text
dev.maceroulette
├── MaceRoulettePlugin          wiring, /command registration, single 10-tick safety tick, shutdown
├── core/                       pure Java, NO Bukkit imports - fully unit-testable
│   ├── GameState               enum with inMatch / swapAllowed / stableArena / combatLocked flags
│   ├── StateMachine            validated transition table + history + rejection log (one per arena)
│   ├── MatchSession            who is in, alive, eliminated, disconnected, swap used, assassin
│   ├── StartPolicy             pure "may this match start?" rules (normal start vs /forcestart)
│   ├── CombatRules             pure "is this damage a legitimate mace smash?" rules
│   ├── CircleGeometry          mirror, mirrorYaw, mirrorPitch, inside, clampInside, distance, spawnLayout
│   ├── ClonePose               pure crouch decision (flag byte + Pose name) shared with the tests
│   ├── ArenaPlan               buildPlatform, shrinkRemoval, rimRing, managedVolume (pure block plans)
│   ├── ArenaIds                the single id rule (normalise / validate / default display name)
│   ├── ArenaState              coarse lifecycle: DISABLED/WAITING/STARTING/INGAME/ENDING/RESTARTING
│   ├── ArenaPoint/Settings/Definition/Snapshot   Bukkit-free arena model + validation + listing view
│   ├── ArenaStore              the versioned arenas.yml schema (read/write/migrate), Bukkit-free
│   ├── ArenaRegistry           id -> arena index + uuid -> arena index + matchmaking (pure)
│   ├── Audience                the packet recipient list of one arena (the only send path)
│   ├── EntityOwnership         "which arena owns this entity/projectile/hitbox?"
│   ├── IsolationPolicy         the routing verdict for every cross-arena interaction
│   ├── JournalEntry/JournalCore   per-arena block journal format, parsing and restore ordering
│   ├── Vec2 / BlockPos / SpawnPoint / PlannedBlock / BlockRole
│   ├── ConfigModel             validated, immutable configuration + arena defaults + defaults
│   └── ConfigSource            tiny abstraction so config loading is testable without a server
├── config/
│   ├── ConfigManager           saveDefaultConfig + reloadConfig + validation warnings
│   ├── BukkitConfigSource      ConfigSource backed by Bukkit's FileConfiguration
│   └── Messages                188 configurable strings + legacy colour conversion + migration
├── game/
│   ├── Arena                   ONE match: own state machine, session, tasks, entities, UI, managers
│   ├── ArenaManager            THE registry: load/save/create/delete/enable/disable, uuid index,
│   │                           matchmaking, main lobby, visibility, reload, shutdown
│   ├── ArenaPlatform           builds/shrinks/restores the circular platform of one arena
│   ├── ArenaStoreFile          arenas.yml I/O (schema from core/ArenaStore, Bukkit YAML reader)
│   ├── ArenaUI                 chat, action bar, titles, boss bar, sounds, particles - arena scoped
│   ├── ArenaVisibility         plugin-scoped hidePlayer/showPlayer (same arena visible, rest hidden)
│   ├── GameManager             match orchestration of one arena only (no global state at all)
│   ├── LobbyManager            global main-lobby plaza, join compass, lobby detection
│   ├── BlockJournal            per-arena journal file (journals/<id>.yml) - JournalCore backed
│   ├── PlayerStateManager      captures/restores inventory, XP, effects, gamemode, position per arena
│   ├── ItemFactory             tagged mace / wind charge / swap item / join compass, purge + duplication guard
│   ├── CloneManager            one clone per player, Q = 2C − P every tick, hitboxes, arena audience
│   │   └── clone/CloneRenderer + PacketCloneRenderer + MannequinCloneRenderer + Reflect + ClonePose
│   ├── MaceManager             centre ItemDisplay, flight animation, cleanup (per arena)
│   ├── SwapManager             one-per-match swap with instant clone re-sync (item and /swap share it)
│   ├── EliminationManager      the single elimination path (mace, void, disconnect, quit)
│   ├── FreezeManager           movement lock during intro/announce/travel + verify() sweep
│   └── RoundOutcome            HIT_REAL_PLAYER, HIT_CLONE, TIMEOUT, ASSASSIN_LEFT, MATCH_DECIDED, ...
├── listener/
│   ├── MatchListener           per-arena routing of damage, projectiles, explosions, items, blocks
│   ├── MovementListener        per-arena movement freeze
│   └── ConnectionListener      join/quit, snapshot restore, compass, visibility
├── command/
│   ├── MaceRouletteCommand     /maceroulette (+ aliases /mr, /mace), arena admin + tab completion
│   ├── ArenaMenu               /mr menu chest GUI (re-validating, paginated, extraction-proof)
│   └── SwapCommand             /swap
└── util/Text + util/RayCast    `&`/`§` → Adventure parser, exact string-vs-AABB ray test
```

## State machine

Every arena owns its own `StateMachine` instance; `GameState` + `StateMachine` are the single
authority for "what phase is *this* match in". Illegal transitions are rejected and logged instead of
silently corrupting the match, and a transition in one arena can never be observed by another:

| From | Allowed to |
|---|---|
| `WAITING` | `COUNTDOWN`, `STARTING`, `RESETTING` |
| `COUNTDOWN` | `STARTING`, `WAITING`, `RESETTING` |
| `STARTING` | `ROUND_INTRO`, `WAITING`, `RESETTING` |
| `ROUND_INTRO` | `ASSASSIN_ANNOUNCE`, `ROUND_RESOLVING`, `ENDING`, `RESETTING` |
| `ASSASSIN_ANNOUNCE` | `MACE_TRAVEL`, `ROUND_RESOLVING`, `RESETTING` |
| `MACE_TRAVEL` | `ATTACK`, `ROUND_RESOLVING`, `RESETTING` |
| `ATTACK` | `ROUND_RESOLVING`, `RESETTING` |
| `ROUND_RESOLVING` | `SHRINKING`, `ENDING`, `RESETTING` |
| `SHRINKING` | `ROUND_INTRO`, `ENDING`, `RESETTING` |
| `ENDING` | `RESETTING` |
| `RESETTING` | `WAITING` |

Mapping to the requested phase list:

| Requested phase | Implementation |
|---|---|
| WAITING | `WAITING` (+ `COUNTDOWN` for the start timer) |
| STARTING | `STARTING` — arena build, teleport to spawn ring, clone spawn |
| INIT ARENA / CLONES | part of `STARTING` and every `ROUND_INTRO` |
| ROUND START | `ROUND_INTRO` (banner, radius, swap indicator) |
| SELECT ASSASSIN | `ASSASSIN_ANNOUNCE` (`selectAssassin` + "the mace is choosing…") |
| MACE TRAVELS | `MACE_TRAVEL` (ItemDisplay animation) |
| ITEMS | first tick of `ATTACK` (`deliverItems`) |
| ATTACK | `ATTACK` (single attempt window, `attack-seconds` timeout) |
| TRANSITION | `ROUND_RESOLVING` (result messages, effects) |
| CHECK WIN | `GameManager.afterRound()` → `ENDING` or `SHRINKING` |
| SHRINK | `SHRINKING` (annulus removed, players clamped inside) |
| UPDATE CLONES | continuous — `CloneManager` ticks every `clones.update-interval-ticks` |
| NEXT ROUND | `ROUND_INTRO` |

## Round flow

0. `MatchListener.onDamageByEntity` converts the damage event into a `CombatRules.Attack` (assassin,
   phase, attempt, item, target, damage cause, server-side fall distance, `mace_smash` damage type)
   and lets `CombatRules.evaluate` decide. Only `VALID_SMASH` may eliminate; a `NORMAL_HIT` is
   cancelled and costs nothing, every other verdict is refused with the matching message.
0b. The only elimination path is `resolveRound(HIT_REAL_PLAYER)`, reachable from `VALID_SMASH`
   only. `onDeath` never eliminates (it revives); falling below the void threshold removes only the
   player who fell (an arena rule, not a damage rule).
1. `GameManager.deliverItems` puts the tagged mace in slot 0 and the wind charge in slot 1 and
   starts the attack timeout task; `GameManager.syncSwapItems()` keeps the tagged `CLONE SWAP` item
   in slot 8 of every living player who still owns their swap (dropped on use, elimination, leave and
   at match end). The item and `/swap` both call `SwapManager.requestSwap`.
2. Two independent, complementary detectors decide what the mace hit:
   * `MatchListener.onSwing` (`PlayerAnimationEvent`, `MONITOR`) ray-casts the swing
     (`RayCast`, 3.2-block reach, 0.6 × 1.8 body) against the **live clone positions** published by
     `CloneManager.cloneLocations()`. If a clone is the closest thing in front of the mace, the
     round ends with `HIT_CLONE`. This is the primary clone-hit path because it does not depend on
     the client or the server being able to damage an invisible hitbox entity — live testing showed
     armour stands produce no damage event for survival players at all. A real player standing
     closer along the same ray takes priority and is left to the damage event below.
   * `MatchListener.onDamageByEntity` (priority `HIGH`) validates real-player damage against
     `GameState.ATTACK`, `session.isActiveAssassin(uuid)` and the item in hand. All vanilla damage
     is cancelled; the plugin resolves the round itself.
3. `GameManager.resolveRound` is the **only** place a round ends. It is guarded by a
   `roundFinalised` boolean plus `MatchSession.resolveRoundWithoutHit()`, so two damage events, a
   damage event racing the timeout, or a disconnect during the animation can never resolve the
   same round twice or eliminate two players for one swing.
4. Elimination always goes through `EliminationManager.eliminate` → `MatchSession.eliminate`,
   which removes the player from the living set exactly once and reports `LAST_STANDING`.
5. `afterRound()` checks `session.winner()` (exactly one living player) → `endingSeconds` victory
   screen → `cleanupAndReset()`; otherwise `shrinkAndContinue()` → next `ROUND_INTRO`.

### Spawn layout

`CircleGeometry.spawnLayout(count, centre, radius)` places player `i` on a ring of **2N** slots
(`angleStep = 2π/(2N)`, `angle = i·angleStep`), i.e. players hold the N *consecutive* slots `0…N-1`
while their clones — which are always at `Q = 2C − P`, the slot opposite — hold the N opposite slots.
The ring is inset from the arena edge (`radius − spawnInset`), so a shrinking arena never pushes the
formation off the platform.

Why 2N and not N: with players spread over the whole circle at `2π/N`, a clone of a player at angle
`θ` sits at `θ + π`, which for an even player count is *exactly another player's spawn point*. The 2N
ring makes the two sets disjoint by construction: the minimum player↔clone gap is
`2·r·sin(π/(2N))` (5.07 blocks at N = 8, 6.73 at N = 6 on the standard arena). Unit-tested for
N = 4…8 and measured live with 4, 6 and 8 clients (8/8, 12/12 and 16/16 distinct slots, every clone
exactly opposite its owner).

`GameManager.formRoundRing()` re-applies the layout at the start of **every** round for the current
living count, so a match that shrinks from 8 to 3 players always starts its rounds from a valid
formation instead of from wherever the previous round ended.

### Clone pose (crouch mirroring)

```
owner.isSneaking()  ->  ClonePose.flagByte()  ->  0x02 (sneaking) | 0x00
                        ClonePose.poseName()  ->  CROUCHING (5)   | STANDING (0)
                                     |
                    PacketCloneRenderer.syncPose(clone, owner)
                                     |
                     one ClientboundSetEntityDataPacket, sent only when the state *changes*
```

The values are the ones a vanilla client uses for its own player: entity data key `0`
(`DATA_SHARED_FLAGS_ID`, byte, bit `0x02`) and key `6` (`DATA_POSE`, pose id). The clone is a
client-side fake entity, so the pose cannot influence hitboxes, collision, damage or the owner's
state — there is no server entity to affect. Clone hit detection is untouched: `onSwing` ray-casts
the published clone *position* (`0.6 × 1.8`), not the pose.

Version note (this is the part that differs between Paper builds): `Entity.DATA_SHARED_FLAGS_ID` and
`Entity.DATA_POSE` are `protected static final`, so they are reached with a declared-field walk
(`Reflect.staticFieldAny`), and `SynchedEntityData$DataValue` is built from the constructor's *own*
parameter types — `(int id, EntityDataSerializer, T)` on 1.21.1, `(EntityDataAccessor, …)` on newer
builds. If no shape matches, crouch mirroring is disabled once with a warning and everything else
keeps working ("honest degradation", below).

### Movement packets

A fake player has no server entity, so on 1.21.x it can only be moved with *relative* move packets
(deltas in 1/4096 of a block). The renderer keeps a reference position and advances it with every
packet it sends; a jump larger than one packet can express (8 blocks) re-spawns the entity instead.
Leaving the reference at the spawn position makes every packet carry the total offset since the
spawn, and because the client *adds* each delta the rendered clone runs away from the mirror as soon
as its owner moves — this happened, and `fix_polish.js` now walks a player and asserts that the
rendered clone stays on `Q = 2C − P`.

### Head rotation and arm swing (packets)

```text
owner yaw change   ->  ClientboundRotateHeadPacket(cloneId, headYaw)     only when the sent byte changes
owner pitch        ->  carried by the ordinary move packet (PosRot)
owner arm swing    ->  ClientboundAnimatePacket(cloneId, SWING_MAIN_HAND) one per PlayerAnimationEvent
```

A player's body yaw travels in the move packet, but the **head** is a separate value that vanilla
sends as `ClientboundRotateHeadPacket`; without it the client keeps the head at the yaw the entity was
spawned with, so the body turns and the head does not. Both packets are built through their
`(FriendlyByteBuf)` constructor (a fake clone has no `Entity`), verified by reading the fields back,
and then sent through the same connection path as everything else.

The verification reads a `duplicate()` of the backing netty buffer wrapped in a fresh
`FriendlyByteBuf`. It must **not** use `FriendlyByteBuf.copy()`: reflection resolves that to netty's
`AbstractByteBuf.copy()` (returns a plain `ByteBuf` *without* `readVarInt()`), the check then fails on
every call and both features switch themselves off while the startup log still reports them as
available. This exact mistake happened and cost a whole evening — see `docs/TESTING.md` §6.

The swing handler is registered separately from the gameplay handler (priority `MONITOR` vs the
ray-cast), so an animation can never damage, eliminate or spend an attempt.

### Round-start freeze

```
beginRound()            formRoundRing()  ->  recompute the 2N ring, teleport, refresh clones
                        freeze.lockLivingPlayers()
ROUND_INTRO   (locked)    walking / sprinting / jumping / knockback are undone
ASSASSIN_ANNOUNCE (locked)
MACE_TRAVEL   (locked)
deliverItems()          mace + wind charge into the assassin's inventory, state -> ATTACK
                        freeze.releaseAll()          <-- the single synchronisation point
ATTACK        (free)    movement allowed again
```

The lock is **derived from the state machine** (`GameState.isMovementLocked()`), never from a boolean
that some code path has to remember to clear, so a missed release cannot leave a player stuck:
`MovementFreeze.verify()` runs from the 10-tick safety task and releases anybody whose state no longer
locks. `releaseAll()` is also called from round resolution, match cleanup and quit. Turning the head
stays allowed (it changes nothing about the formation); the plugin's own teleports go through
`MovementFreeze.teleport()` and are explicitly allowed, and any jump larger than 1.5 blocks is treated
as a server-side teleport so third-party teleports keep working.

### Skin profile

The clone is announced with a **new** `GameProfile` (unique UUID, owner's name) whose properties are
copied from the owner. Both sources are always consulted — `Player#getPlayerProfile()` (Bukkit API)
and the server-side `GameProfile` — and merged, preferring a copy that carries a signature. Fields are
read through a version-agnostic accessor (`getName()/getValue()/getSignature()` **or** the record
accessors `name()/value()/signature()` that authlib 6 introduced for 1.21.1); reading only the legacy
names silently produced nameless, valueless properties on modern servers. A property with a blank name
or an empty value is skipped: authlib accepts it, but the encoder cannot write it, and a thrown
encoder exception while sending `player_info_update` disconnects every client.

## Safety mechanisms

* **Clones never leak into the game logic**: they are not `Player`s, are never registered in
  `MatchSession`, and are not counted by `livingCount()`, `participantCount()` or `winner()`.
* **Single resolution**: state machine + `roundFinalised` + `MatchSession` attempt flags.
* **Single elimination path**: `EliminationManager` is the only caller of `MatchSession.eliminate`.
* **Item duplication**: round items are tagged with persistent data (`game_item` + `game_kind`);
  drops, pickups, crafting and external-inventory moves are cancelled; every round start purges the
  assassin's game items before handing out exactly one of each; purge covers inventory, armour,
  off-hand and cursor.
* **World safety**: every arena has its own `BlockJournal` (`journals/<arena-id>.yml`) that records
  the original `BlockData` of every block before the first change; the lobby has its own
  (`lobby-journal.yml`). `restore()` writes them back newest-first, first-touch-wins. Journals are
  persisted, so an unclean shutdown is recovered on the next start. Only the arena cylinder, the
  lobby plaza and the one arena that owns them are ever touched.
* **Player safety**: `PlayerStateManager` snapshots game mode, inventory, armour, off-hand, health,
  food, saturation, XP, effects, flight, speeds, glowing and fire ticks before a match and restores
  them afterwards; disconnects keep the snapshot until the player returns.
* **No orphan tasks/entities**: every delayed action in `GameManager` goes through `later()`, whose
  tasks are tracked in a set and cancelled in `cleanupAndReset()`/`shutdown()`; `CloneManager`,
  `MaceManager` and `MatchListener` own and cancel their own tasks; `MaceManager`, `CloneManager`
  and `ItemFactory` remove every entity/item they created.

## Cleanup sequence (per arena: `/mr stop`, aborts, match end, `/mr delete`, `onDisable`)

`GameManager.stopAndRelease(key)` is the *only* exit path of a match, and it is executed for exactly
one arena:

```text
force this arena's state RESETTING
cancel every task this arena ever scheduled (GameManager.later(), the round/animation tasks)
remove this arena's mace displays + animation
remove this arena's clones + hitboxes (including players who already left)
destroy this arena's boss bar
purge game items from this arena's players only
restore their snapshots  →  send them to the main lobby (if set) or their saved position
restore this arena's blocks from its own journal
close this arena's MatchSession, clear its queue
state → WAITING, refresh the arena's boss bar/menu entry, re-arm its own auto-start countdown
```

`onDisable()` calls `ArenaManager.shutdown(key)` which runs the same sequence for every arena, so
disabling the plugin mid-match leaves no floating platform, no clones, no mace display and no missing
inventories. A new match can be started immediately afterwards without a server restart.

## Requested class names → actual implementation

The specification listed `RoundManager`, `PlayerManager`, `CombatManager` and `InventoryManager`
as separate classes. They were intentionally folded into fewer, cohesive units instead of creating
thin wrappers:

| Requested | Implemented in |
|---|---|
| `RoundManager` | `GameManager` (round phases, assassin selection, mace travel, timeout, shrink, win) |
| start rules | `StartPolicy` (pure) driven by `GameManager.start` / `GameManager.forceStart` |
| smash validation | `CombatRules` (pure) driven by `MatchListener.onDamageByEntity` |
| `PlayerManager` | `PlayerStateManager` (snapshot/restore) + `MatchSession` (participation/alive) + `EliminationManager` (removal path) |
| `CombatManager` | `MatchListener` (validation/cancellation) + `GameManager.onMaceHit/onCloneHit` + `EliminationManager` |
| `InventoryManager` | `ItemFactory` (creation, tagging, purge, duplication guard) + `PlayerStateManager` (save/restore) |
| `UIManager` (v1.2.5) | `ArenaUI` - one instance per arena, so nothing is ever broadcast server-wide |

Every other requested component exists under its specified name: `GameManager`, `GameSession`
(`MatchSession`), `GameState`, `ArenaManager`, `CloneManager`, `CloneEntity` (the renderer's
`Clone` record + hitbox), `SwapManager`, `MaceManager`, `EliminationManager`, `UIManager`,
`ConfigManager` (`ConfigManager` + `ConfigModel`), `ArenaUI` (the per-arena `UIManager`).

## Files written at runtime

| File | Purpose |
|---|---|
| `plugins/MaceRoulette/config.yml` | configuration |
| `plugins/MaceRoulette/messages.yml` | all player-facing text |
| `plugins/MaceRoulette/arenas.yml` | every arena definition + the main lobby (schema-version 1) |
| `plugins/MaceRoulette/journals/<arena-id>.yml` | original state of every block this arena changed |
| `plugins/MaceRoulette/lobby-journal.yml` | original state of every lobby block changed |
| `plugins/MaceRoulette/lobby-built.flag` | world + coordinates of the generated lobby |

---

# Multi-arena architecture (v1.3.0)

The requirement is *BedWars-style isolation*: one Paper server, one JVM, one plugin instance, and
several matches running at the same time, each indistinguishable from "my own server" for the players
inside it. Nothing below is a second process, a second world or a second plugin instance.

## Layering

```text
                       ┌──────────────────────────────────────────┐
                       │ MaceRoulettePlugin                       │
                       │  config · messages · items · playerStates │
                       │  lobby (global plaza) · menu · safetyTick │
                       └───────────────────┬──────────────────────┘
                                           │ owns exactly one
                       ┌───────────────────▼──────────────────────┐
                       │ ArenaManager  (the authoritative owner)   │
                       │  Map<String,Arena> arenas                 │
                       │  Map<UUID,Arena>   playerToArena  (O(1))  │
                       │  arenas.yml · main lobby · visibility     │
                       │  create/delete/enable/disable/reload      │
                       └───────────────────┬──────────────────────┘
                    0..N                   │ one per configured arena
        ┌──────────────────┬───────────────┴────────┬──────────────────┐
        ▼                  ▼                        ▼                  ▼
   ┌─────────┐        ┌─────────┐              ┌─────────┐        ┌─────────┐
   │ Arena 1 │        │ Arena 2 │      ...     │ Arena N │        │ disabled│
   └────┬────┘        └────┬────┘              └────┬────┘        └─────────┘
        │ owns             │                        │
        ├─ StateMachine + ArenaState (lifecycle)    │
        ├─ GameManager (queue, countdown, rounds)   │
        ├─ MatchSession                             │
        ├─ ArenaPlatform + BlockJournal             │
        ├─ CloneManager + CloneRenderer + Audience  │
        ├─ MaceManager / SwapManager                │
        ├─ EliminationManager / FreezeManager       │
        ├─ ArenaUI (chat/title/bossbar/sound)       │
        ├─ EntityOwnership                          │
        └─ Set<UUID> players + task list            │
```

**Rules the layering enforces:**

1. `GameManager` never holds a global session, queue, task list or player set. Every method operates on
   the `Arena` it was constructed with (`new GameManager(plugin, arena)`). There is no
   `plugin.game()`, `plugin.arena()`, `plugin.freeze()`, `plugin.clones()` or `plugin.ui()` any more -
   those accessors were removed on purpose, so code that would need cross-arena state cannot compile.
2. `ArenaManager` is the only object allowed to answer "which arena does this player belong to?".
   The `Map<UUID,Arena>` index is updated on join, leave, elimination, quit, delete and reload; a
   lookup is O(1) and never iterates arenas.
3. Listeners never decide anything from "the" current match. They resolve both ends of an interaction
   through `ArenaManager` and delegate to `IsolationPolicy`.

## The v1.3.2 fixes and the layer boundaries

1.3.2 fixed four defects without moving a boundary, which is the reason the release was possible in
one pass:

* **Play Again** lost its `enterLobbyNeutral` call. The reset now happens only where it always belonged:
  `GameManager.startMatch` → `PlayerStateManager.enterMatchState`, *after* the capture. `GameServices`
  still decides transitions and still never sets match state.
* **The spectator buttons** are granted by `EliminationManager` (which already owned "what happens to
  an eliminated player") through the same `StateItems.giveLayoutSafe` / `LobbyItems` pair every other
  state uses. No new inventory, no new holder.
* **The read-only menus** moved into one `UiListener.isPluginInventory(...)` predicate, so the listener
  knows about the three holders and `StatsMenu` stays a pure view. The menu semantics live in
  `handleMenuClick` and call `GameServices.spectate` / `partyCreateFromMenu`, i.e. the same services
  the commands use.
* **Cross-arena block protection** stayed inside `MatchListener`: `isProtected(location, actor)` asks
  the authoritative mapping (`plugin.arenas().arenaOf(player)`) and the per-arena platform footprint
  (`ArenaPlatform.isInsideArenaColumns`). It adds no state and is deliberately independent of the
  cosmetic `arena.protect` option.

## The v1.3.1 experience layer

1.3.0 answers "how do several matches run at once?". 1.3.1 answers "what happens to a *player* between
them" without touching that answer.

```text
                    ┌───────────────────────────────────────────┐
                    │ GameServices   (one instance, plugin-wide)│
                    │  items     StateItems   (items.yml)       │
                    │  menus     PostMatchMenus / StatsMenu     │
                    │  boards    ScoreboardService              │
                    │  parties   PartyManager                   │
                    │  reconnects ReconnectRegistry             │
                    │  settings  PostGameConfig (config.yml)    │
                    │  guard     TransitionGuard                │
                    └───────────────┬───────────────────────────┘
                                    │ asks, never decides match state
        ┌───────────────────────────┼───────────────────────────┐
        ▼                           ▼                           ▼
   Arena.game()                ArenaManager              PlayerStateManager
   (match authority)        (player→arena index)         (snapshots, once)
```

| Concern | Owner | Why not per arena |
|---|---|---|
| which items exist | `ItemConfig` / `StateItems` | one `items.yml`, one truth |
| a player's sidebar | `ScoreboardService` | a player is in exactly one state at a time |
| lifetime statistics | `StatsStore` | keyed by UUID, match-independent |
| parties | `PartyManager` | a party outlives a match and can span arenas |
| rejoin records | `ReconnectRegistry` | consulted before an arena is chosen |
| click debounce | `TransitionGuard` | a player, not an arena, clicks twice |
| inventory snapshots | `PlayerStateManager` (unchanged) | owned by the arena that captured them |

**What the layer may not do.** It never mutates a `MatchSession` directly (it calls
`arena.game().handleExplicitExit(uuid)`, which applies the normal elimination/queue rules), it never
broadcasts to the server (the out-of-arena `ArenaUI` in `ArenaManager.ui()` refuses group sends and
only addresses one player), and it never restores a snapshot twice: `terminateParticipation` consumes
exactly one snapshot and every later step checks `hasPending` first.

**Ordering of a post-game transition** (the invariant that prevents duplicate inventories):

```text
click ─► TransitionGuard.tryAcquire(player, action, cooldown)
      ─► terminateParticipation: clones · items · bossbar · session exit · mapping · reconnect record
                                 · menu close · sidebar · EXACTLY ONE snapshot restore · visibility
      ─► Play Again: neutral state ─► findBestArena ─► join ─► waiting items ─► sidebar
         Back to Lobby: teleport to mainLobbyLocation ─► lobby items ─► sidebar
```

Everything before the branch is shared, so the two buttons can never disagree about cleanup.

## Lifecycle of one arena

`ArenaState` is the coarse, administrator-facing state; the fine-grained `GameState` machine of that
arena's `GameManager` drives it.

| `ArenaState` | Joinable | Matchmaking | Meaning |
|---|---|---|---|
| `DISABLED` | no | no | not configured / failed validation / deleted |
| `WAITING` | yes | yes | waiting lobby, queue open, countdown may run |
| `STARTING` | yes (until full) | yes | match is being built, late joins still allowed |
| `INGAME` | no | no | rounds running |
| `ENDING` | no | no | victory screen |
| `RESTARTING` | no | no | cleanup, journal restore, platform removal |
| `DISABLED` (after failure) | no | no | `/mr save` failed - never a partial enable |

The mapping from the fine-grained phases:

```text
WAITING, COUNTDOWN           -> WAITING
STARTING                     -> STARTING
ROUND_INTRO .. SHRINKING     -> INGAME
ENDING                       -> ENDING
RESETTING                    -> RESTARTING (then back to WAITING)
```

An arena is only ever `enabled` after `/mr save <id>` validated the definition, found no geometry
conflict with another arena, built the platform, created the journal and reached `WAITING`. A failed
save leaves it `DISABLED` with every reason printed - there is no state in which an arena is half
enabled.

## Tick dispatch

There is exactly one repeating task in the plugin: `MaceRoulettePlugin.safetyTick()` every 10 ticks.
It iterates `arenas.arenas()` and, per arena, calls `game.tick()` only when that arena is in a match and
`freeze().verify()`; each arena is wrapped in its own `try/catch` so a failure is logged with the arena
id and the other arenas keep running.

Cost of an idle arena is one `isInMatch()` check and one `verify()` that exits immediately when no
player is locked. Disabled, empty and `WAITING` arenas schedule nothing: every delayed action goes
through `GameManager.later()`, which registers the `BukkitTask` in that arena's own set and cancels it in
`cancelAllTasks()`/`shutdown()`. There is no per-arena repeating task at all - clones are pushed by the
same match loop that is already running.

## Isolation guarantees

### Player events (damage, projectiles, explosions, wind charges)

Every one of these events resolves *both* sides:

```java
Optional<Arena> target = arenas().arenaOf(victim);        // or arenaOfEntity(projectile/hitbox)
Optional<Arena> source = arenas().arenaOf(attacker);      // or the projectile's owner / shooter
IsolationPolicy.Verdict verdict = IsolationPolicy.route(sourceId, targetId);
```

| Verdict | Cancel | Meaning |
|---|---|---|
| `SAME_ARENA` | no | the two ends belong to the same match - normal rules apply |
| `CROSS_ARENA` | yes | two different matches touched each other (impossible by construction, cancelled defensively) |
| `FOREIGN_SOURCE` | yes | one end is not in any arena (lobby player, foreign player, unowned projectile/explosion) |
| `NOT_OURS` | no | neither end is ours - vanilla/another plugin decides |

Entities are never identified by "the only clone we know": `EntityOwnership` maps entity uuid to arena
id, and a wind charge, projectile, explosion or hitbox of arena A is refused by arena B even if a bug
misdelivered the event. Blocks are validated against the arena footprint too, so an explosion inside
arena B can never break a block belonging to arena A even when both arenas share a world.

### Clones and packets

The renderer interface takes an explicit audience:

```java
CloneRenderer renderer = ...;
renderer.spawn(clone, Audience.of(arena.id(), arena.playerUuids()));
```

`Audience` is the only recipient list any clone packet can be sent to: `PacketCloneRenderer.sendToAudience()`
iterates it and re-checks membership per packet, `MannequinCloneRenderer` uses `Player#showEntity` for the
same list. There is no `Bukkit.getOnlinePlayers()` and no `PacketSender.sendGlobal()`/broadcast anywhere in
`game/clone/`. Delayed metadata, equipment, head-rotation and swing packets are built from the same
audience. When a player leaves the arena or the match ends, the destroy packets go to the audience that
still exists at that moment, the hitboxes are removed from `EntityOwnership`, and `Arena.shutdown()`
clears the renderer's cache - so nothing can arrive for an arena that no longer exists.

### Block journals

`BlockJournal` is per arena (`plugins/MaceRoulette/journals/<arena-id>.yml`, format 2). Recording is
first-touch-wins (the original block is never overwritten by a later modification), restoring is
newest-first, and the file is loaded/written on the server thread only. Two arenas in the same world
cannot corrupt each other because each has its own journal, its own footprint, and `/mr save` refuses
any arena whose circle (plus `arenas.conflict-margin`) overlaps another arena's circle in the same world.

### Visibility

`ArenaVisibility` applies `Player#hidePlayer(plugin, target)` / `#showPlayer(plugin, target)` - always
the plugin-scoped overload, never the deprecated unscoped one - so a restriction placed by another
plugin is never undone. It records which pairs *this* plugin hid and only ever shows those again, which
makes the update idempotent. It is re-applied on join, arena join, arena leave, elimination, quit,
reconnect (`ConnectionListener.onJoin`), delete, reset, plugin reload and shutdown (`showAll`). Players
of an arena see each other; players of another arena and lobby players are hidden; lobby players see
each other.

### Presentation

`ArenaUI` holds the boss bar, titles, action bar, sounds and particles **of one arena** and sends them to
`arena.audience()` only. There is no `Bukkit.broadcast*`, no `world.playSound(...)` and no
`world.spawnParticle(...)` in the gameplay code; effects are sent per player with
`Player#playSound`/`#spawnParticle`, so a round in arena A is never heard or seen in arena B.

## Matchmaking

```text
findBestArena():
  candidates = enabled arenas in WAITING or STARTING, not full
  pick the one with the highest player count
  tie-break: arena id, ascending (deterministic, independent of map/hash order)
  re-validate capacity under the registry lock and assign the uuid atomically
```

`ArenaRegistry.assign()` is the single place that can put a player into an arena, and it refuses
(`PLAYER_BUSY`, `ALREADY_THERE`, `FULL`, `UNKNOWN`, `DISABLED`) instead of moving a player who already
belongs to another match. That is what makes concurrent join requests capacity-safe: 50 simultaneous
clicks on a 4-player arena accept exactly 4 and refuse 46 (covered by the tests).

## Player state

`PlayerStateManager` keeps one `Snapshot` per player, tagged with the arena that captured it. A player
who somehow reaches a second arena keeps the first snapshot (never overwritten), and `restore(player,
expectedArena)` only consumes a snapshot taken for that arena - so arena B can never restore arena A's
in-match state as the player's "original" state. Restore is idempotent (the snapshot is removed when
it is consumed), which makes the leave path, the elimination path and the shutdown path safe to run in
any order.

## Persistence and migration

`arenas.yml` (schema-version 1) stores the main lobby and every arena definition. Reading is
defensive: an invalid id, a missing world, a non-numeric coordinate or a half-configured arena is
preserved with a warning and can never come up enabled. A file written by a newer schema is read with
a warning; an older schema is migrated in place on the next save. Runtime match state (rounds, queues,
clones, journals) is never written as "active" - after a restart every arena is loaded and validated
from scratch, and a running match simply does not exist.

## What is *not* isolated (and why)

* One scheduler, one main thread: that is the point - arenas do not need threads, they need separate
  state. All Bukkit access stays on the server thread.
* Shared immutable services (configuration, messages, item factory) are read-only during a match; a
  reload that changes them is applied to busy arenas only after their match ends.
* The world itself is shared when the administrator configures two arenas in one world; the block
  journals and the geometry conflict check keep them apart.
