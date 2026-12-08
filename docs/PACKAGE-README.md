# Mace Roulette 1.3.2 — server package

A ready-to-install Paper plugin: one jar, one server, several independent arenas at the same time.

```
MaceRoulette-1.3.2/
├── plugins/MaceRoulette-1.3.2.jar     the plugin (build with ./build.sh, Java 21, Paper API 1.21.4)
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

1. Copy `plugins/MaceRoulette-1.3.2.jar` into your server's `plugins/`.
2. *(optional)* copy `configuration/` into `plugins/MaceRoulette/` — the plugin writes the same
   defaults itself on first start.
3. Start the server, join, stand in your lobby and run `/mr setmainlobby`, then `/mr setup`.
4. Create an arena: `/mr create alpha` → `/mr setcenter alpha` → `/mr setlobby alpha` →
   `/mr save alpha`. It appears in `/mr menu`.

## What 1.3.2 changes

1.3.2 adds no feature and no configuration key: it fixes four defects that a multiplayer acceptance
audit found in the 1.3.1 player experience. Every fix keeps the v1.3.0 multi-arena isolation intact,
and every fix has a regression test.

| # | Defect (1.3.1) | Fixed behaviour (1.3.2) |
|---|---|---|
| 1 | Play Again reset the inventory it had just restored, *before* the next match captured it | Play Again keeps your real inventory; the next match resets you *after* capturing it, so Back to Lobby always gives your items back |
| 2 | an eliminated player could end up with no Play Again / Back to Lobby button (the spectator layout's teleport entry ships disabled, and item placement never overwrites an occupied slot) | the mandatory pair is always granted after an elimination, after a reconnect into spectator mode, and merged on top of the spectator layout |
| 3 | the statistics, spectator-list and party inventories were not read-only | every plugin inventory cancels clicks and drags; the spectator list re-validates its target, the party menu's create icon works |
| 4 | block break/place checked only *where* you were, not *who* you were; block explosions had no owner | a participant of arena A can no longer break or build inside arena B, and block explosions are routed to the owning arena |

Everything from 1.3.1 is still here: full player lifecycle (lobby → selector → waiting → starting →
in-game → eliminated/spectating → finished → Play Again / Back to Lobby), configurable lobby items,
post-elimination screens, reconnection with a grace window, UUID statistics in `stats.yml`, parties
with a quick-join that never splits, six configurable sideboards, and additive configuration migration
with console warnings for invalid values.

**Not verified on a live server in this build.** See `docs/RUNTIME-VALIDATION.md`: the environment used
to prepare 1.3.2 had no reachable Paper/Mojang artifact, so the release is labelled
**NOT YET RUNTIME-CERTIFIED**. The document contains the exact blocker and a complete procedure to
finish the certification run.

## Requirements

Paper 1.21.1+ (built against 1.21.4), Java 21. No required dependency; SkinsRestorer is optional.
Spigot/Bukkit and Folia are not supported.

## Honest scope note

This package was produced and verified in an offline sandbox without network access to PaperMC or
Mojang. Everything that can be verified without a running server was verified: the full build, the
test suite, the consistency check, the jar verification, and an extraction check of this zip. The
real-Paper runtime validation could **not** be performed here; see the repository's
`docs/FINAL_REPORT.md` for exactly what was and was not executed.
