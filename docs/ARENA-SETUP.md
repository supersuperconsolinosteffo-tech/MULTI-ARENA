# Mace Roulette v1.3.1 — Arena setup

An **arena** is one independent match instance: its own players, clones, timers, block journal,
scoreboard and UI. One Paper server can host several at the same time — that is the whole design.

## What an arena needs

| Field | How to set it | Notes |
|---|---|---|
| id | `/mr create <id>` | lowercase, no spaces; the stable key in `arenas.yml` |
| display name | `/mr create <id> [name…]` | shown in the menu/scoreboard (`%arena%`) |
| world + centre | `/mr setcenter <id>` | stand at the **centre of the future circle** |
| waiting lobby | `/mr setlobby <id>` | stand where players wait; must be in the same world |
| min players | `/mr setmin <id> <2…8>` | defaults to `arenas.default-min-players` |
| max players | `/mr setmax <id> <2…8>` | defaults to `arenas.default-max-players` |
| radius | `/mr setradius <id> <4…48>` | defaults to `arenas.default-radius` |
| enable | `/mr save <id>` | validates, builds the platform, writes `arenas.yml` |

**Nothing needs hand-written coordinates.** `/mr setcenter` and `/mr setlobby` record exactly where
you stand, including the direction you are facing. This is the recommended workflow, and it is the
only one that validates the result.

## The two-arena example (exact numbers, explained)

Two arenas may share a world as long as their circles never come close:

```
separation >= radius(A) + arenas.conflict-margin + radius(B)
```

With the default `radius: 15` and `conflict-margin: 4` that is **34 blocks** of centre-to-centre
distance. So this is a valid layout:

| Arena | world | centre | radius | enabled |
|---|---|---|---|---|
| `alpha` | `world` | the spot you chose for arena 1 | 15 | after `/mr save` |
| `beta` | `world` | 60 blocks away from `alpha` | 15 | after `/mr save` |

60 > 34, so the two matches cannot build into each other, cannot see each other's clones, and cannot
damage each other's players. `/mr info <id>` reports any conflict before you save. If you prefer two
separate worlds, put each arena in its own world and nothing can conflict at all.

> **Do not copy coordinates from this page.** The table deliberately contains no numbers for your
> map: pick empty space that is actually free on *your* world, and record it with `/mr setcenter`.
> The packaged `examples/example-arena.yml` is a **disabled template** with `REPLACE_…` placeholders
> for exactly this reason.

## Recommended workflow, per arena

```
/mr create alpha Alpha Arena
/mr setcenter alpha          # stand in the middle of the space
/mr setlobby alpha           # stand on a safe block a few blocks above the rim
/mr setmin alpha 2
/mr setmax alpha 8
/mr setradius alpha 15
/mr info alpha               # read the checklist: world, centre, lobby, conflicts
/mr save alpha               # builds the platform and enables it
/mr menu                     # it now appears in the selector
```

Then repeat with a different id in a different place. `/mr setup` re-builds the main lobby and every
enabled arena's platform in one go (useful after moving the world back from a backup).

## What `/mr save` actually validates

* the world exists and is loaded;
* the centre and the waiting lobby are complete points in that world;
* `2 <= min <= max <= 8` and `4 <= radius <= 48`;
* the arena does not overlap another enabled arena in the same world (`arenas.conflict-margin`);
* the platform can be generated (the block journal is written **before** the first block changes).

If anything fails, nothing is changed and the reason is printed. `/mr info <id>` shows the same
checklist for an existing arena.

## Block journal and reset

While a platform exists, every changed block is recorded in `plugins/MaceRoulette/journal-<id>.yml`.
`/mr resetarena <id>` (or the end of a match, or a server start after a crash) restores the world
exactly. The journal is per arena, so resetting `alpha` can never touch `beta`.

## Moving or deleting an arena

* **Move**: `/mr stop <id>`, `/mr resetarena <id>` (restores the blocks), `/mr setcenter`/`setlobby`,
  `/mr save <id>`.
* **Delete**: `/mr delete <id>`. A running match is stopped and its blocks restored first. Players
  are returned to the main lobby with their original inventory.
* **Disable temporarily**: `/mr setenabled` is not needed — an arena that is playing keeps working,
  and `enabled: false` in `arenas.yml` (applied via `/mr reload`) stops it accepting players while a
  running match is allowed to finish.

## Spectators, Play Again and the main lobby

All three depend on the **main lobby** being configured: `/mr setmainlobby` while standing in it.
Without it, "Back to Lobby" falls back to the pre-match position with a warning — it never teleports
a player into a missing world.

* Eliminated players are spectators above the platform. Their hotbar holds **Play Again** and **Back
  to Lobby**; they cannot break blocks, pick up or drop items, damage anybody, or trigger a swap.
* At the end of a match every participant gets the same two items.
* The main lobby itself is independent of matches: it is protected, it has its own scoreboard, its
  own items and its own selector, and a running match never changes it.
