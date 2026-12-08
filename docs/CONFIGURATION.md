# Configuration reference

Three files, generated on first start in `plugins/MaceRoulette/`:

* `config.yml` — gameplay defaults, per-arena defaults, main lobby, timings, items and UI toggles
  (every key is read and validated by `ConfigModel`).
* `messages.yml` — every player-facing string (versioned; grouped with comments).
* `arenas.yml` — every arena definition plus the main lobby (see below). It is written by the plugin
  and normally edited through `/mr`, never by hand.

Reload all three with `/maceroulette reload`. Every value is validated when it is loaded: an invalid
or out-of-range value is **reported in the console and replaced by a safe default**; the plugin never
fails to start because of a typo, and an invalid arena definition never becomes enabled.

Validation rules are implemented in `src/main/java/dev/maceroulette/core/ConfigModel.java` and
covered by the headless test suite (18 validation assertions).

---

## `arenas` (new in 1.3.0)

Default values for arenas that do not configure their own, plus the safety rules for two arenas in one
world. A per-arena override always wins.

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `default-min-players` | `2` | 2–8 | minimum players of an arena without its own `min-players` |
| `default-max-players` | `8` | 2–8 | maximum players of an arena without its own `max-players` |
| `default-radius` | `15` | 4–64 | starting radius of an arena without its own `radius` |
| `conflict-margin` | `4.0` | 0–64 | free blocks two arenas in the same world must keep between their circles; `/mr save` refuses an arena that comes closer |

The older `match.min-players`, `match.max-players` and `arena.starting-radius` keys are still read and
remain the fallback for the values above, so an existing `config.yml` keeps working unchanged.

## `match`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `min-players` | `4` | 2–8 | players required before the countdown starts; `/maceroulette forcestart` is not bound by it |
| `max-players` | `8` | 2–8 | hard queue cap (raised to `min-players` if lower) |
| `start-countdown-seconds` | `30` | 3–600 | length of the automatic start countdown |
| `auto-start` | `true` | boolean | start automatically when the queue reaches `min-players` |
| `allow-repeat-assassin` | `true` | boolean | may the same player be picked as assassin twice in one match |

## `arena`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `world` | `world` | non-empty | world containing the arena |
| `center.x` / `center.z` | `0.5` / `0.5` | ±30 000 000 | exact arithmetic centre of the circle |
| `center.y` | `100.0` | −512–512 | Y of the **walkable floor block** (spawns are at `center.y + 1`) |
| `starting-radius` | `15.0` | 4–96 | initial platform radius in blocks |
| `shrink-per-round` | `1.0` | 0–8 | radius removed after every completed round |
| `min-radius` | `5.0` | 2–`starting-radius` | the arena never shrinks below this |
| `spawn-inset` | `2.0` | 0–`starting-radius − 2` | distance between the platform edge and the spawn ring |
| `floor-thickness` | `2` | 1–8 | solid layers under the floor surface |
| `ring-every` | `5` | 0–32 | draw a marker ring every N blocks (0 = no rings) |
| `clear-above-height` | `14` | 0–64 | blocks above the floor cleared inside the arena when it is generated |
| `protect` | `true` | boolean | block break/place inside the arena columns and the lobby is cancelled |
| `materials.floor-primary` | `QUARTZ_BLOCK` | any block material | main floor |
| `materials.floor-secondary` | `SMOOTH_QUARTZ` | any block material | alternating floor band |
| `materials.ring-marker` | `LIGHT_BLUE_CONCRETE` | any block material | radius marker rings |
| `materials.center-inlay` | `AMETHYST_BLOCK` | any block material | centre decoration |
| `materials.center-core` | `SEA_LANTERN` | any block material | centre core (light) |
| `materials.rim` | `POLISHED_BLACKSTONE` | any block material | arena rim |
| `materials.underside` | `SMOOTH_STONE` | any block material | bottom layer of the platform |

Material names are case-insensitive; unknown or non-block materials fall back to the built-in
default and log a warning.

## `lobby`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `world` | arena world | non-empty | world containing the lobby |
| `x` / `z` | `0.5` / `40.5` | ±30 000 000 | lobby plaza centre |
| `y` | `120.0` | −512–512 | **feet** Y of the lobby spawn (the plaza floor is one block below) |
| `yaw` / `pitch` | `180.0` / `0.0` | ±3600 / −90–90 | view direction at the lobby spawn |
| `build` | `true` | boolean | allow `/maceroulette setup` / `buildlobby` to generate the plaza |
| `give-join-compass` | `true` | boolean | give the "Join Mace Roulette" compass to players standing in the lobby |
| `auto-teleport-to-main-lobby` | `true` | boolean | on join, teleport a player who is not in an arena to the main lobby (only if it is set; otherwise the player keeps their own position) |

## `timings` (seconds)

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `round-transition-seconds` | `6.0` | 0.5–120 | pause between a resolved round and the next one |
| `shrink-seconds` | `2.0` | 0.1–30 | duration of the shrink step (arena is rebuilt, then the next round starts) |
| `assassin-announce-seconds` | `2.5` | 0.2–20 | time between "the mace is choosing…" and the announcement |
| `mace-travel-seconds` | `1.6` | 0.2–10 | flight time of the decorative mace from centre to assassin |
| `attack-seconds` | `30.0` | 5–300 | how long the assassin has to land the single hit |
| `ending-seconds` | `8.0` | 1–120 | victory screen duration before cleanup |

## `swap`

| Key | Default | Meaning |
|---|---|---|
| `enabled` | `true` | master switch for the swap (item and `/swap`), the action-bar indicator and the rule itself |
| `effects` | `true` | portal particles + enderman sounds when a swap happens |
| `item-material` | `ECHO_SHARD` | material of the `CLONE SWAP` item; the item is recognised by its PDC tag, so changing this never affects ordinary items (an invalid name warns and falls back to `ECHO_SHARD`) |

## `clones`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `enabled` | `true` | boolean | render mirror images at all (the reflection maths still runs) |
| `renderer` | `auto` | `auto`, `packets`, `mannequin` | `auto` = fake-player packets, fall back to mannequins; `packets` = same but warns if unavailable; `mannequin` = force the API-only fallback |
| `update-interval-ticks` | `1` | 1–10 | how often clone positions/orientations are pushed (1 = every tick) |
| `hitbox` | `true` | boolean | add the invisible aiming hitbox on each clone (clone hits are detected by the swing ray-cast regardless; the hitbox is the visual/aiming aid) |

## `combat`

| Key | Default | Meaning |
|---|---|---|
| `allow-foreign-damage` | `false` | whether players **not** in the match may hurt participants. Damage to participants is cancelled for the whole match (including the inter-round shrink) and can never be lethal: only a verified mace smash eliminates, so this option changes the "ouch" factor, not the game outcome. |

## `items`

| Key | Default | Meaning |
|---|---|---|
| `unbreakable-mace` | `true` | makes the round mace unbreakable (the attack limit is enforced by the round logic, not by durability) |

## `ui`

| Key | Default | Meaning |
|---|---|---|
| `sounds` | `true` | play the built-in sound effects |
| `particles` | `true` | play the built-in particle effects |
| `bossbar` | `true` | show the round/phase boss bar during a match |

---

## `messages.yml`

Every message is a single-line legacy-colour string (`&` codes are parsed by the plugin's own
converter, no external serializer needed). `{placeholders}` are replaced at send time; unknown
placeholders are left untouched, missing values become an empty string.

* `prefix` is prepended to every prefixed message (`[MACE ROULETTE]` by default).
* Player messages are grouped by subsystem: `join.*`, `leave.*`, `queue.*`, `countdown.*`,
  `match.*`, `round.*`, `swap.*`, `eliminated.*`, `spectator.*`, `arena.*`, `win.*`, `bossbar.*`,
  `item.*`, `sign.*`, `admin.*`, `info.*`, `error.*`.
* Multi-arena placeholders: `{arena}`, `{arena_id}`, `{players}`, `{max_players}`, `{state}`,
  `{world}` (and `{current}`/`{max}` for the queue messages). A message is only ever sent to the
  players of one arena.
* Missing keys fall back to the bundled defaults, so deleting a line never shows `null` to players.
* `/maceroulette reload` re-reads the file; a YAML syntax error is logged and the previous values
  stay active.

---

## `arenas.yml`

Written and migrated by the plugin. Schema version 1:

```yaml
schema-version: 1

# Where players go when they leave an arena or run /mr leave. Not an arena.
main-lobby:
  world: world
  x: 0.5
  y: 120.0
  z: 40.5
  yaw: 180.0
  pitch: 0.0

arenas:
  arena1:                      # the id: /mr create arena1
    display-name: "Arena 1"
    enabled: true              # only true after a successful /mr save
    world: world
    center:                    # arithmetic centre of the combat circle
      world: world
      x: 200.5
      y: 100.0
      z: 200.5
      yaw: 0.0
      pitch: 0.0
    waiting-lobby:             # where players wait (world = the arena's world)
      x: 200.5
      y: 101.0
      z: 225.5
      yaw: 180.0
      pitch: 0.0
    min-players: 2             # optional: falls back to arenas.default-min-players
    max-players: 8             # optional: falls back to arenas.default-max-players
    radius: 15                 # optional: falls back to arenas.default-radius
  arena2:
    display-name: "Arena 2"
    enabled: true
    world: world
    center:
      x: 400.5
      y: 100.0
      z: 400.5
    waiting-lobby:
      x: 400.5
      y: 101.0
      z: 425.5

# Runtime match state (rounds, queues, clones) is never written here: after a restart every arena is
# loaded and validated from scratch.
```

**Rules the loader enforces**

* `schema-version` missing → treated as 1 (with a warning); newer than the plugin → read with a
  warning, unknown keys preserved, unknown *behaviour* never guessed.
* An arena with an invalid id, a missing world, a missing/partial `center` or `waiting-lobby`, or
  `min-players > max-players` is **kept** and reported, and is loaded as disabled - never dropped, never
  enabled.
* A non-numeric coordinate or an out-of-range radius is reported and that arena stays disabled.
* A world that is not loaded at startup (or a platform that cannot be built) leaves the arena disabled
  with a console warning; it is retried on `/mr reload`.
* Two arenas whose circles (plus `arenas.conflict-margin`) overlap in the same world are refused by
  `/mr save`, so two matches can never share blocks. Sharing one world is fully supported otherwise.

## Two-arena setup walkthrough

Goal: two independent matches on one server, `arena1` at 200/100/200 and `arena2` at 400/100/400 in the
world `world`, main lobby at 0/120/40.

```text
1.  /mr setmainlobby                  (stand where players should return to)
2.  /mr create arena1
3.  /mr setcenter arena1              (stand in the middle of the first arena)
4.  /mr setlobby arena1               (stand where players should wait before the match)
5.  /mr setmin arena1 2
6.  /mr setmax arena1 8
7.  /mr setradius arena1 15
8.  /mr save arena1                   -> validates, builds the platform, enables it (WAITING)

9.  /mr create arena2
10. /mr setcenter arena2              (at least radius1+radius2+conflict-margin = 34 blocks away)
11. /mr setlobby arena2
12. /mr save arena2

13. /mr list                          -> both arenas, state and players
14. /mr info                          -> per-arena round, clones, journal, tasks
```

Players:

* `/mr join` — quick-join: the enabled arena in `WAITING`/`STARTING` with the most players that is not
  full (ties by arena id). `/mr join arena2` joins that arena explicitly.
* `/mr menu` — the chest GUI; click an arena to join. The click re-validates, so a full or busy arena
  cannot be joined from a stale menu.
* `/mr leave` — leaves the queue/match, restores the player's snapshot and teleports to the main lobby.
* Players of `arena1` and `arena2` cannot see, hit, hear or grief each other; each arena has its own
  boss bar, chat, clones and blocks.

Both matches can run at the same time. Stopping one (`/mr stop arena1`) leaves the other untouched;
`/mr reload` never destroys a running match (busy arenas keep their runtime object and receive the new
configuration when their match ends).

## Commands reference

| Command | Permission | Purpose |
|---|---|---|
| `/mr join [id]` | `maceroulette.play` | join an arena (quick-join without id) |
| `/mr leave` | `maceroulette.play` | leave the arena, restore state, return to the lobby |
| `/mr menu` / `/mr gui` | `maceroulette.play` | chest GUI of every arena |
| `/swap` | `maceroulette.swap` | use the one-per-match clone swap |
| `/mr setmainlobby` | `maceroulette.admin.setup` | set the global main lobby to the sender's position |
| `/mr create <id>` | `maceroulette.admin.setup` | create an empty arena definition |
| `/mr delete <id>` | `maceroulette.admin.setup` | stop + delete an arena, restore its blocks, remove its journal |
| `/mr setcenter <id>` / `setlobby <id>` | `maceroulette.admin.setup` | set the circle centre / waiting lobby |
| `/mr setmin <id> <n>` / `setmax <id> <n>` | `maceroulette.admin.setup` | per-arena player limits |
| `/mr setradius <id> <n>` | `maceroulette.admin.setup` | per-arena starting radius (4-64) |
| `/mr save <id>` | `maceroulette.admin.setup` | validate, build, enable (all-or-nothing) |
| `/mr list` | `maceroulette.admin.setup` | every arena with state, players and availability |
| `/mr info [id]` | - | runtime diagnostics (round, clones, journal, tasks) |
| `/mr reload` | `maceroulette.admin.reload` | reload config, messages and arenas safely |
| `/mr start [id]` / `/mr forcestart [id]` | `maceroulette.admin.start` / `.forcestart` | start one arena's match |
| `/mr stop [id]` | `maceroulette.admin.stop` | stop one arena's match and clean up |
| `/mr skindiag [id]` | `maceroulette.admin.skindiag` | which skin each clone is rendered with |
