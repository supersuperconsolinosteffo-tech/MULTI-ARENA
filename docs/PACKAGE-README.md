# Mace Roulette 1.3.1 — server package

A ready-to-install Paper plugin: one jar, one server, several independent arenas at the same time.

```
MaceRoulette-1.3.1/
├── plugins/MaceRoulette-1.3.1.jar     the plugin (build with ./build.sh, Java 21, Paper API 1.21.4)
├── configuration/                     the six files of plugins/MaceRoulette/
│   ├── config.yml                     match, arena defaults, post-game, reconnect, stats, party
│   ├── messages.yml                   every player-facing string
│   ├── arenas.yml                     arenas + main lobby (empty; created in game)
│   ├── items.yml                      the lobby/waiting/spectator/post-match items
│   ├── scoreboards.yml                one sidebar per player state
│   └── stats.yml                      the statistics records (UUID keyed)
├── examples/
│   ├── example-arena.yml              two DISABLED arena templates with REPLACE_… placeholders
│   └── example-server-setup.yml       a worked configuration for a two-arena server
├── docs/
│   ├── INSTALLATION.md                requirements, install, upgrade, troubleshooting
│   ├── QUICK-START.md                 jar -> two players in a match, in five minutes
│   ├── CONFIGURATION.md               every key of all six files
│   ├── ARENA-SETUP.md                 creating arenas, conflicts, the two-arena example
│   └── ADMIN-COMMANDS.md              every command and permission
└── README.md                          this file
```

## Install in four steps

1. Copy `plugins/MaceRoulette-1.3.1.jar` into your server's `plugins/`.
2. *(optional)* copy `configuration/` into `plugins/MaceRoulette/` — the plugin writes the same
   defaults itself on first start.
3. Start the server, join, stand in your lobby and run `/mr setmainlobby`, then `/mr setup`.
4. Create an arena: `/mr create alpha` → `/mr setcenter alpha` → `/mr setlobby alpha` →
   `/mr save alpha`. It appears in `/mr menu`.

## What 1.3.1 adds

* **Full player lifecycle**: lobby → arena selection → waiting → starting → in-game → eliminated /
  spectating → finished → **Play Again** or **Back to Lobby**.
* **Configurable main-lobby items** (`items.yml`): arena selector, statistics, party, and whatever
  else you define, with material/name/lore/slot/custom-model-data/action/command/enabled, drop and
  manipulation protection, and a lobby that runs independently of matches.
* **Post-elimination and post-match screens** with two **mandatory** buttons: Play Again (ends the
  old participation, then quick-joins the fullest arena with room) and Back to Lobby (safe removal,
  one snapshot restore, teleport to the main lobby). Both are debounced twice over, so a double
  click cannot duplicate an inventory or start two transitions.
* **Reconnection & match recovery** (`reconnect.*`): a grace window, a rejoin record that is consumed
  once, and a defined fallback to the lobby when the match finished while the player was offline.
* **Statistics by UUID** (`stats.yml`): matches, wins, eliminations, deaths, rounds and a derived win
  rate; a GUI, scoreboard placeholders, corruption tolerance, no database.
* **Parties** (`/party`): create, invite, accept/deny, leave, disband, kick, list, and a whole-party
  quick-join that never splits the group.
* **Six configurable scoreboards** (`scoreboards.yml`) for the six lifecycle states, with the full
  placeholder set.
* **Additive configuration migration** for every file, with console warnings for invalid values.

## Requirements

Paper 1.21.1+ (built against 1.21.4), Java 21. No required dependency; SkinsRestorer is optional.
Spigot/Bukkit and Folia are not supported.

## Honest scope note

This package was produced and verified in an offline sandbox without network access to PaperMC or
Mojang. Everything that can be verified without a running server was verified: the full build, the
test suite, the consistency check, the jar verification, and an extraction check of this zip. The
real-Paper runtime validation could **not** be performed here; see the repository's
`docs/FINAL_REPORT.md` for exactly what was and was not executed.
