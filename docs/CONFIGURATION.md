# Mace Roulette v1.3.2 — Configuration

Six files live in `plugins/MaceRoulette/`:

| File | What it controls | Written by |
|---|---|---|
| `config.yml` | match rules, arena defaults, timings, post-game, reconnection, statistics, parties | shipped + additively migrated |
| `messages.yml` | every player-facing string, with colour codes and placeholders | shipped + migrated in place |
| `arenas.yml` | the global main lobby and every arena definition | the plugin (`/mr save`, `/mr setmainlobby`) |
| `items.yml` | every item the plugin hands out, per state | shipped + additively migrated |
| `scoreboards.yml` | one sidebar per player state | shipped + additively migrated |
| `stats.yml` | the statistics records, keyed by UUID | the plugin |

**Migration rule (all files).** On start, a key that is missing from your file is appended with its
documented default; a key you changed is **never** rewritten. A value that cannot be used is reported
in the console and replaced with the default — the plugin always starts.

**Reload.** `/mr reload` re-reads `config.yml`, `messages.yml`, `items.yml`, `scoreboards.yml` and
`arenas.yml`. An arena that is playing keeps its runtime object and receives the new definition when
its match ends; this is intentional (replacing a live match would orphan its clones and its block
journal). `stats.yml` is read once at startup and written after every match and on shutdown.

---

## config.yml

### `match` — the classic single-arena rules

| Key | Default | Meaning |
|---|---|---|
| `match.min-players` | `4` | players needed before the countdown starts |
| `match.max-players` | `8` | players one arena can hold |
| `match.start-countdown-seconds` | `30` | countdown length (3–600) |
| `match.auto-start` | `true` | start automatically when the minimum is reached |
| `match.allow-repeat-assassin` | `true` | the same player may be the assassin twice in a row |

### `arena` — geometry and materials

`arena.world`, `arena.center.{x,y,z}`, `arena.starting-radius` (4–96), `arena.shrink-per-round`,
`arena.min-radius`, `arena.spawn-inset`, `arena.floor-thickness`, `arena.ring-every`,
`arena.clear-above-height`, `arena.protect`, and `arena.materials.*` (floor, ring, centre, rim,
underside). These are the **defaults** an arena inherits when its own definition omits them.

### `arenas` — multi-arena defaults

| Key | Default | Meaning |
|---|---|---|
| `arenas.default-min-players` | `match.min-players` | default minimum for a new arena |
| `arenas.default-max-players` | `match.max-players` | default maximum |
| `arenas.default-radius` | `arena.starting-radius` | default combat radius |
| `arenas.conflict-margin` | `4.0` | free blocks two arenas in one world must keep between them |

### `lobby` — the main lobby

`lobby.world/x/y/z/yaw/pitch` are the **legacy** location; the authoritative one is `main-lobby` in
`arenas.yml`, set with `/mr setmainlobby`. Also: `lobby.build` (generate the plaza),
`lobby.protect` (no block changes in the lobby), `lobby.give-join-compass` (hand out the classic
join compass when `items.yml` has no `arena-selector`), `lobby.auto-teleport-to-main-lobby`
(teleport to the lobby on join).

### `timings`

`round-transition-seconds` (6), `shrink-seconds` (2), `assassin-announce-seconds` (2.5),
`mace-travel-seconds` (1.6), `attack-seconds` (30), `ending-seconds` (8).

### `swap`, `clones`, `combat`, `items`, `ui`

`swap.enabled`, `swap.effects`, `swap.item-material`; `clones.enabled`,
`clones.update-interval-ticks`, `clones.renderer` (`auto`/`packets`/`mannequin`), `clones.hitbox`;
`combat.allow-foreign-damage`; `items.unbreakable-mace`; `ui.sounds`, `ui.particles`, `ui.bossbar`.

### `post-game` — the two mandatory buttons (v1.3.1)

| Key | Default | Meaning |
|---|---|---|
| `post-game.play-again.enabled` | `true` | show/allow **Play Again** |
| `post-game.back-to-lobby.enabled` | `true` | show/allow **Back to Lobby** |
| `post-game.menu-seconds` | `15` | how long the post-match announcement says the menu lasts |
| `post-game.click-cooldown-millis` | `750` | debounce window for both buttons (a double click can never start two transitions) |
| `post-game.quick-join` | `true` | Play Again joins the fullest arena with room; `false` sends the player to the lobby |
| `post-game.require-min-players` | `false` | refuse an arena that does not have its minimum lined up |
| `post-game.slots` | `[0, 8]` | item slots: `[play-again, back-to-lobby]` |
| `post-game.delays` | `[0, 0]` | optional delay in ticks before each button is given |
| `post-game.announce` | `true` | confirm a successful Play Again in chat |
| `post-game.sounds.menu` / `.play-again` / `.back-to-lobby` | `ui.button.click`, `entity.player.levelup`, `block.note_block.bass` | sound keys (unknown keys fall back silently) |
| `post-game.titles.enabled` + `fade-in-ticks`/`stay-ticks`/`fade-out-ticks` | `true`, 10/40/10 | titles on both transitions |
| `post-game.action-bar` | `true` | action bar hint while the menu is shown |

**What the buttons do.**

* **Play Again** — ends the old participation completely (clones, arena items, boss bar, player
  mapping, session entry, exactly one snapshot restore, visibility, sidebar), then joins the best
  arena as a fresh waiting player and gives it the waiting-lobby items. It never needs `/mr join`
  and never refuses with "you are already in an arena". When no arena has room it returns the player
  to the main lobby with a friendly message.
* **Back to Lobby** — the same safe removal, then the original inventory/state is restored once,
  the player is teleported to `mainLobbyLocation`, the lobby items and sidebar are applied. It never
  touches another player and works even if the arena was deleted while the menu was open.

### `reconnect` — reconnection policy (v1.3.1)

| Key | Default | Meaning |
|---|---|---|
| `reconnect.grace-seconds` | `60` | how long a disconnected player may rejoin their still-running match. `0` disables reconnection |
| `reconnect.rejoin-arena` | `true` | put the reconnecting player back into their arena |
| `reconnect.restore-inventory` | `true` | restore the inventory captured before the match |

A player who drops while their match is running keeps their mapping (so no other arena can take the
slot) and is re-spawned as clone or spectator on login. A player who drops while **waiting** is
released immediately. If the match finishes while they are offline, the login goes to the main lobby
instead and the pending snapshot is restored there exactly once — a consumed snapshot is never
restored a second time.

### `stats` — statistics (v1.3.1)

| Key | Default | Meaning |
|---|---|---|
| `stats.enabled` | `true` | collect matches, wins, eliminations, deaths, rounds |
| `stats.scoreboard` | `true` | expose `%stats…%` placeholders to the scoreboards |
| `stats.gui` | `true` | allow the statistics GUI |
| `stats.gui-size` | `54` | inventory size, rounded up to a multiple of 9 |

Storage is `stats.yml`, one line per UUID. There is deliberately **no database**: a minigame needs
four counters, and requiring MySQL would make the plugin harder to install for no gain. A corrupt
line is skipped with a console warning and never loses the other players.

### `party` — parties (v1.3.1)

| Key | Default | Meaning |
|---|---|---|
| `party.enabled` | `true` | enable `/party` |
| `party.max-size` | `4` | members per party (2–16) |
| `party.quick-join-together` | `true` | `/party join` puts the whole party in one arena or nobody |
| `party.announce-invites` | `true` | tell the invited player |
| `party.invite-expiry-seconds` | `0` | `0` = invitations stay until accepted or denied |

---

## items.yml

Four layouts: `main-lobby`, `waiting`, `spectator`, `post-match`. Each contains one entry per item:

```yaml
main-lobby:
  arena-selector:
    material: COMPASS          # any Bukkit material, case insensitive
    name: "&b&lArena Selector"
    lore:
      - "&7Choose an arena and jump in."
      - "&8%arenas_available% arenas available"
      - ""
      - "&eClick to open"
    slot: 0                    # 0-8 hotbar, 9-35 inventory, -1 hides it
    amount: 1
    action: arena-menu         # see the table below
    # command: "mr menu"       # used by action: command (runs as the player, no leading slash)
    # custom-model-data: 1234  # optional
    glowing: true              # optional
    # permissions: [maceroulette.admin]   # optional; without it everybody may click
    enabled: true
```

| `action` | Effect |
|---|---|
| `arena-menu` | opens the paginated arena selector |
| `stats` | opens the statistics screen |
| `leave` | leaves the arena / returns to the lobby |
| `spectate` | opens the spectator teleport menu (living participants of your arena) |
| `play-again` | the mandatory Play Again transition |
| `back-to-lobby` | the mandatory Back to Lobby transition |
| `party` | opens the party menu |
| `command` | runs `command` as the player |
| `none` | decorative; the click is still cancelled |

**Protection.** Every item carries a persistent tag (layout, id, action). A click only runs an
action when the tag resolves to a **currently configured** item, so a renamed dye, a chest-shifted
copy or a stale post-match button from an earlier match does nothing. Plugin items cannot be
dropped, dragged, shift-clicked out, swapped to the off hand or stored in a chest, and every plugin
inventory cancels its clicks.

**Placeholders in names/lore:** `%player% %arena% %arena_id% %players% %max_players% %min_players%
%state% %countdown% %alive% %round% %radius% %wins% %matches_played% %eliminations% %deaths%
%win_rate% %party_size% %party_leader% %arenas_available% %free_slots% %winner%`.

## scoreboards.yml

One sidebar per state: `main-lobby`, `waiting`, `starting`, `ingame`, `spectator`, `ending`.

```yaml
scoreboards:
  waiting:
    enabled: true
    title: "&b&lWAITING"
    lines:
      - "&7Arena: &f%arena%"
      - "&7Players: &f%players%&7/&f%max_players%"
      - "&7Countdown: &f%countdown%"
```

* Up to **15** lines (Paper's limit); extra lines are dropped with a console warning.
* Both `%name%` and `{name}` spellings work.
* Each player has their own sidebar; another plugin's sidebar is restored when the player leaves.
* An empty `lines` list (or `enabled: false`) hides that state's sidebar.
* The sidebar is re-rendered at most once per second, and only when its text changed.

## messages.yml

Every string the player sees. Colour codes use `&`. Placeholders use `{name}` (singular values) and
both `{name}`/`%name%` are accepted. `messages-version` is maintained by the plugin: when a bundled
default would contradict itself, an existing file is migrated line by line and the previous file is
kept as `messages.yml.bak`.

## Persistence and reload

| Data | Where | When written |
|---|---|---|
| arena definitions | `arenas.yml` | `/mr save`, `/mr create`, `/mr delete`, `/mr setmainlobby` |
| main lobby | `arenas.yml` (`main-lobby`) | `/mr setmainlobby` |
| statistics | `stats.yml` | after every decided match + on shutdown (atomic replace) |
| a player's pre-match state | memory (`PlayerStateManager`) | captured on join, consumed exactly once |
| disconnected rejoin record | memory (`ReconnectRegistry`) | on quit, consumed on login, pruned on the safety tick |
| arena block journal | `plugins/MaceRoulette/journal-<id>.yml` | while a platform exists |
| lobby build flag | `lobby-built.flag` | after `/mr setup` |

Nothing about a match is persisted across a restart, on purpose: a restart ends every match, the
journal restores the world and any pending snapshot is restored on the player's next login.
