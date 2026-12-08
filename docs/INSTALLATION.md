# Mace Roulette v1.3.1 — Installation

Mace Roulette is **one plugin on one Paper server**. Several independent arenas can run at the same
time in the same world; there is no per-match server, no proxy requirement, no database and no
required dependency.

## Requirements

| Component | Minimum | Recommended |
|---|---|---|
| Server | Paper 1.21.1 (or any 1.21.x) | Paper 1.21.4 |
| Java | 21 | 21 |
| RAM | 1 GB free for the server | 2 GB |
| Client | vanilla 1.21.x | vanilla 1.21.x |
| Optional | [SkinsRestorer] | only if you want clone skins from that plugin |

* Built against **Paper API 1.21.4**, compiled for **Java 21** (class file version 65).
* **Spigot/Bukkit are not supported**: the mirrored clones use Paper's player profile API.
* **Folia is not supported** (`folia-supported: false`): every arena assumes a single main thread.

## Install

1. Stop the server.
2. Copy `plugins/MaceRoulette-1.3.1.jar` from this package into `plugins/`.
3. Copy the six files from `configuration/` into `plugins/MaceRoulette/`
   (`config.yml`, `messages.yml`, `arenas.yml`, `items.yml`, `scoreboards.yml`, `stats.yml`).
   *This step is optional* — the plugin writes the same defaults itself on first start. Copying them
   just means you can read and edit them before the first boot.
4. Start the server. The console prints the version, the arena count, the item and scoreboard
   counts, the statistics record count and a warning for every value it had to correct.
5. Join the server and stand where your lobby should be, then run:

   ```
   /mr setmainlobby      # the main lobby: where both post-match buttons return you
   /mr setup             # builds the lobby plaza (skipped if lobby.build is false)
   ```

6. Create your first arena (see [ARENA-SETUP.md](ARENA-SETUP.md)):

   ```
   /mr create alpha
   /mr setcenter alpha      # stand in the middle of the future platform
   /mr setlobby alpha       # stand where waiting players should appear
   /mr save alpha           # validates, builds the platform and enables it
   ```

7. Run `/mr menu`. The arena selector should list `alpha` and you should be able to click it.

## Upgrading from 1.3.0 or older

* Replace the jar. **Your `config.yml`, `messages.yml` and `arenas.yml` are kept.**
* On start the plugin **additively migrates** your files: missing keys are appended with their
  documented default, existing values are never rewritten.
* `items.yml`, `scoreboards.yml` and `stats.yml` are created on the first start of 1.3.1.
* The `messages.yml` template version is migrated in place (a `.bak` of the previous file is kept).
* Nothing needs `/mr reload` twice: one reload re-reads `config.yml`, `messages.yml`, `items.yml`,
  `scoreboards.yml` and `arenas.yml` and applies them to every idle arena. A busy arena keeps its
  runtime object and receives the new definition when its match ends (this is deliberate — see
  *Persistence and reload* in [CONFIGURATION.md](CONFIGURATION.md)).

## Uninstall

1. `/mr stop <id>` for every running arena (or stop the server; both restore the blocks and the
   players).
2. Delete `plugins/MaceRoulette-1.3.1.jar` and, if you want a clean slate,
   `plugins/MaceRoulette/`.

The arenas' blocks are journaled and restored, so an uninstall does not leave a platform behind. If
the server is killed hard, start it once more with the plugin installed: the journal is replayed on
startup and the blocks are restored.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `Arenas: none configured yet` | no `arenas.yml` entry | `/mr create <id>` … `/mr save <id>` |
| `Main lobby: NOT configured` | `main-lobby` missing | stand in the lobby and run `/mr setmainlobby` |
| `/mr menu` shows no arena | arena disabled or unfinished | `/mr info <id>` lists what is missing |
| The arena does not appear for players | `enabled: false` or world not loaded | `/mr info <id>`, then `/mr save <id>` |
| Two arenas refuse each other | their circles overlap | move one, or lower `arenas.conflict-margin` |
| Clones have the wrong skin | offline mode / no skin source | install SkinsRestorer, or run online-mode |
| `[items] Unknown material` | a typo in `items.yml` | the item is skipped; fix the material name |
| Nothing happens on Play Again | no arena has a free slot | expected: the player returns to the lobby with a message |

[SkinsRestorer]: https://www.spigotmc.org/resources/skinsrestorer.2124/
