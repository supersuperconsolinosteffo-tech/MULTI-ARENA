# Mace Roulette v1.3.1 — Runtime validation status

This page exists because "tested" means different things, and mixing them up is how a project lies to
itself. Every claim below names the level it was verified at.

| Level | What it means | Verified here? |
|---|---|---|
| **A. Unit** | pure Java, no Bukkit, no server | **Yes — 1004 assertions** |
| **B. File/integration** | real YAML resources, the built jar, the packed ZIP read back from disk | **Yes** |
| **C. Mocked server** | Bukkit interfaces driven by hand-written fakes | partially (see §3) |
| **D. Real Paper** | the jar loaded by a real Paper server | **NO — not possible in this environment** |
| **E. Real client** | maceflayer/protocol clients playing a match | **NO — needs D** |

## 1. What was actually executed

```
./build.sh                       -> 125 classes, class file version 65, jar OK
./tools/run-tests.sh             -> passed: 1004   failed: 0
python3 tools/consistency_check.py -> config 81/105, messages 268/269, permissions 4/12, OK
python3 tools/verify_jar.py dist/MaceRoulette-1.3.1.jar \
        dev.maceroulette.MaceRoulettePlugin  -> OK
python3 tools/build_package.py 1.3.1       -> extracted + verified, zip OK
```

## 2. Why there is no real Paper run

A real Paper server needs, at minimum:

* a Paper server jar (`paper-1.21.x.jar`) — **unreachable**: `api.papermc.io`, `fill.papermc.io`,
  `repo1.maven.org`, `hub.spigotmc.org`, `download.getbukkit.org`, `api.purpurmc.org` all fail TLS
  in this sandbox; the GitHub API only carries Paper source trees, no release binaries;
* a Minecraft server jar / asset index (`piston-data.mojang.com`, `launcher.mojang.com`,
  `libraries.minecraft.net`) — **unreachable** as well.

There is no Paper jar anywhere on the machine (checked: no `paper*.jar`, `spigot*.jar`, `server.jar`
outside `libs/paper-api.jar`, which is the compile-time API only). Installing one from a third-party
mirror would violate the "local disposable test server only" rule and would not prove anything about
the build.

**Consequence:** nothing in this repository claims that the 1.3.1 jar was started on a real Paper
server. The `docs/LIVE-TESTING.md` suite (`tools/live/*.js`) is the real-client harness; it is written
to run against such a server and it reports `SKIPPED` — explicitly and loudly — when there is none,
rather than inventing a result. Its output in this environment is:

```
Mace Roulette 1.3.1 - live lifecycle suite
  target 127.0.0.1:25565 (rcon 25575)

  SKIPPED: no Minecraft server is listening on 127.0.0.1:25565.
  Nothing in this suite was executed, so nothing is claimed.
```

## 3. What *was* verified without a server

### A. Unit (1004 assertions)

* geometry, spawn ring, formations, arena plans, state machines, match sessions, start policy, combat
  rules, config validation, messages, clone poses and skins, ray casting, a full match simulation;
* **multi-arena isolation** (577 of the assertions): registry identity, matchmaking, packet audiences,
  block journals, event routing, player-state snapshots, persistence, commands/GUI, two parallel
  matches;
* **v1.3.1 experience** (427 assertions):
  * items: defaults, layout ordering, slot conflicts, unknown materials/actions/slots, custom model
    data, permission gating, lore placeholders;
  * scoreboards: all six states, both placeholder spellings, the 15-line cap, empty/disabled
    handling, unknown states, warning generation;
  * statistics: counting rules, win rate, leaderboard order, rename without duplication, persistence
    round-trip, escaped semicolons, corrupt/truncated lines, win clamping;
  * parties: create/invite/accept/deny/leave/disband/kick, leadership transfer, capacity, duplicate
    invitations, disconnect handling, null safety;
  * transitions: debounce windows, release-after-failure, per-player/per-action independence;
  * reconnection: grace windows, one-shot consumption, "match finished while offline", arena removal;
  * matchmaking: fullest-arena preference, whole-party placement, never splitting, click-time
    revalidation with an explanation;
  * configuration: every post-game/reconnect/stats/party key, clamping, wrong types, warnings.

### B. File/integration (128 assertions)

* every shipped YAML file is parsed with a strict reader (indentation-aware) and must contain every
  key the code reads;
* the documented defaults in `config.yml` must equal `PostGameConfig.defaults()`;
* `items.yml` must reproduce `ItemDefaults` exactly (material, name, lore, slot, action, enabled);
* `scoreboards.yml` must reproduce `ScoreboardDefaults` exactly, and every `%placeholder%` it uses
  must be one the plugin actually provides;
* `dist/MaceRoulette-1.3.1.jar` must contain the six resources, the plugin class, the new service
  classes, a manifest, and **no** `.java`, test class or cache;
* `dist/MaceRoulette-1.3.1-ServerPackage.zip` must contain the documented tree, a valid embedded jar,
  no development files, no credentials, a disabled example arena with `REPLACE_` placeholders.

### C. Mocked / simulated

The following behaviours are **modelled and asserted at the decision level**, not on a live server:

| Behaviour | How it is asserted | What is *not* proven |
|---|---|---|
| Play Again / Back to Lobby transitions | the guard, the snapshot-once rule and the "terminate before join" order are unit tested; the Bukkit calls compile against the Paper API | that a real client sees the item and the teleport |
| inventory safety | the order of operations (restore exactly once, never reset a restored inventory, never overwrite a player item) is enforced in code and reviewed; item placement picks a free slot | a packet-level inventory diff |
| scoreboards | rendering is fully unit tested | that Paper sends the objective without error |
| config/items/scoreboards loading | the real YAML text is parsed by the test reader and by the same parser the plugin uses | Bukkit's `YamlConfiguration` quirks |
| GUI clicks | item tagging and action dispatch are unit-testable logic | that a click reaches the listener |

## 4. How to complete level D and E

On any machine with internet access:

1. Download Paper 1.21.4 (`https://api.papermc.io/v2/projects/paper/versions/1.21.4/builds`) — a
   disposable directory, `eula=true`, `online-mode=false`, `enable-rcon=true`.
2. `./build.sh && cp dist/MaceRoulette-1.3.1.jar <server>/plugins/`.
3. Start the server, then run the smoke script:

   ```
   /mr setmainlobby          (while standing in the lobby)
   /mr create t1 ; /mr setcenter t1 ; /mr setlobby t1 ; /mr save t1
   /mr create t2 ; … ; /mr save t2      (at least 34 blocks away from t1)
   /mr menu                  (two arenas listed, both joinable)
   ```

4. `cd tools/live && npm install && MR_RCON_PASS=… node lifecycle.js` — runs the bot suite
   (join, quick-join, forced match, Back to Lobby, Play Again, reconnect, party, statistics).
5. Report the result honestly: a level-D run is a *smoke* test; a level-E run is the bot suite.

## 5. Deliberate limitations that no test can remove

* One JVM, one main thread: everything assumes the server thread (Folia is unsupported).
* Two arenas share a world only when they are far enough apart; the plugin refuses overlapping
  definitions instead of trying to isolate two platforms built into each other.
* The clone renderer uses Paper's player-profile API; on offline-mode servers the default skin is
  chosen client-side, which is why the clone's UUID parity is forced to its owner's.
* A hard server kill loses the in-memory snapshots and rejoin records; the block journal is replayed
  and the players are restored to a **safe neutral state**, not to their exact pre-match inventory.
