# Mace Roulette v1.3.2 — runtime validation status

**Verdict for this release: NOT YET RUNTIME-CERTIFIED.**

This is not a failure to try. It is the honest label for a specific, reproducible situation: the
environment in which v1.3.2 was prepared has **no general internet access**, and no Minecraft/Paper
server jar exists on it. Every official distribution channel is blocked at the network level (details
in §2), so the acceptance criteria — a real Paper server starts, the packaged plugin loads, two arenas
run at the same time with real clients — could not be executed. What *was* executed is listed, level
by level, below, and nothing is claimed beyond it.

The four code defects that this release fixes were found by auditing the Bukkit layer for exactly the
acceptance scenarios that could not be run. They are real defects with real user-visible consequences;
each one is described in §5 with the fix and its regression test.

---

## 1. What was actually executed (and what it produced)

```
export JAVA=/tmp/jdk/bin/java
./build.sh
    -> 125 classes compiled (ECJ 3.37, -source 21 -target 21), class file version 65
    -> dist/MaceRoulette-1.3.2.jar, jar verification: OK
       size 381978 bytes, plugin.yml name=MaceRoulette version=1.3.2 api-version='1.21'

./tools/run-tests.sh
    -> passed: 1052   failed: 0        (45 groups; 1004 inherited + 48 new)

python3 tools/consistency_check.py
    -> config keys, messages, permissions: OK

python3 tools/verify_jar.py dist/MaceRoulette-1.3.2.jar dev.maceroulette.MaceRoulettePlugin
    -> OK (manifest, main class, six resources, no sources/tests)

python3 tools/build_package.py 1.3.2
    -> dist/MaceRoulette-1.3.2-ServerPackage.zip, 399949 bytes
    -> extracted into a throwaway directory and verified: 15 files, embedded jar valid

node tools/live/lifecycle.js
    -> SKIPPED: no Minecraft server is listening on 127.0.0.1:25565.
       Nothing in this suite was executed, so nothing is claimed.   (exit code 0)
```

Artifacts:

| File | Size | SHA-256 |
|---|---|---|
| `dist/MaceRoulette-1.3.2.jar` | 381 978 B | `10240bc51ff98fa64a1bdad7ce3ff1d516a1e99e944f6feb3e957f1b345b5a71` |
| `dist/MaceRoulette-1.3.2-ServerPackage.zip` | 399 949 B | `b5fa1957665d8d2f2c3af32e8c4c4c15a8486d2fad957254f042a4a959a4639b` |
| `dist/MaceRoulette-1.3.1.jar` (unchanged) | 379 779 B | `b5f72eb3219de6a9321223221d9ba275b2e72b8fda6e8d905c8e3fd9ecc841dd` |
| `dist/MaceRoulette-1.3.0.jar` (unchanged) | 271 529 B | `66dc58ef343223a31a7cbfe9aa3cfb666137e3dbabf8065f5d6dcb48b5a80ced` |

---

## 2. Why there is no real Paper run — the exact blocker

The sandbox allows outbound connections to a small allowlist only: `github.com`,
`codeload.github.com`, `api.github.com`, `registry.npmjs.org`, `pypi.org`,
`files.pythonhosted.org`. Everything else is refused at the TLS layer. Measured on 2026-12-08:

| Host | Purpose | Result |
|---|---|---|
| `api.papermc.io` | Paper builds | port 80: empty reply; TLS 1.2/1.3: `SSLZeroReturnError` (connection closed) |
| `fill.papermc.io` | current Paper download API | same |
| `api.purpurmc.org` | Purpur builds | same |
| `repo1.maven.org` | Maven Central (SnakeYAML, Paper API) | same |
| `piston-data.mojang.com`, `launcher.mojang.com`, `libraries.minecraft.net` | vanilla server + libraries | same |
| `hub.spigotmc.org`, `download.getbukkit.org` | CraftBukkit/Spigot | same |
| `objects.githubusercontent.com`, `raw.githubusercontent.com` | GitHub release **assets** | `SSLZeroReturnError` |
| `api.github.com`, `github.com`, `codeload.github.com` | GitHub API / source tarballs | **reachable** |
| `registry.npmjs.org`, `pypi.org`, `files.pythonhosted.org` | npm / PyPI | **reachable** |

Each alternative was pursued to its end:

1. **Paper and Purpur GitHub releases carry no binary assets.** `GET /repos/PaperMC/Paper/releases`
   and `/repos/PurpurMC/Purpur/releases` return release notes only — Paper/Purpur ship through
   `fill.papermc.io`, which is blocked. There is nothing to download from the API that is reachable.
2. **GitHub release assets of Paper forks exist but are unreachable.** `GaleMC/Gale`
   (`gale-26.2-R2.3.0.jar`, 61 804 785 B), `KaiijuMC/Kaiiju`
   (`kaiiju-paperclip-1.20.1-...-reobf.jar`, 50 448 499 B) and `GlowstoneMC/Glowstone` (2021.8.0,
   23 977 310 B) do publish jars. Their download URLs redirect to `objects.githubusercontent.com`,
   which is blocked — the download fails with `SSLZeroReturnError` after the redirect.
   Even if it had worked, Kaiiju is a **Folia** fork (the plugin explicitly does not support Folia),
   Gale is a 1.20.1-era fork and Glowstone is not Bukkit-compatible at all: none of them is Paper,
   none of them is 1.21.4, and using one would prove nothing about the packaged plugin. Rule 2 of the
   task (never substitute an arbitrary or modified jar while claiming Paper compatibility) therefore
   forbids that path even for a partial run.
3. **npm and PyPI carry no server payload.** A registry search for `papermc`, `minecraft server jar`,
   `flying-squid`, … returns download wrappers and API clients (`papermc-cli`, `papermc-downloader`,
   `minecraft-wrap`); every one of them fetches from the blocked hosts at runtime. The PyPI packages
   `minecraft-server`, `paper-minecraft`, `mcserver`, `minecraft-jar`, … either do not exist or ship
   no jar.
4. **Nothing is already on disk.** `find / -name '*.jar' -size +20M` returns nothing.
   `libs/paper-api.jar` is the compile-time **API** only (2 223 entries, no server, no
   `org/yaml/**`), so not even Bukkit's `YamlConfiguration` can be instantiated here: its static
   initialiser requires SnakeYAML, which is not obtainable (Maven Central blocked).
5. **No container escape hatch.** Neither `docker` nor `podman` is installed, and there is no
   `~/.m2` / `~/.gradle` cache to fall back on.

**Consequence.** No Paper jar, no vanilla server jar, no client protocol library with a server
(`node-minecraft-protocol`/`mineflayer` are not installed and `npm install` cannot reach the hosts they
need beyond the registry mirror), no RCON. Levels **D** (real Paper) and **E** (real clients) of the
table below are therefore *not executed*, and this document does not pretend otherwise.

**What would change the verdict.** On any machine with normal internet access, §7 is a complete,
copy-pasteable procedure. The plugin is packaged, verified and installable; it is the *certification
run* that is missing, not the artifact.

---

## 3. Validation levels — what this release has and has not

| Level | Meaning | v1.3.2 status |
|---|---|---|
| **A. Unit** | pure Java, no Bukkit, no server | **Yes — 1052 assertions, 0 failures** |
| **B. File / integration** | real YAML resources, the built jar, the ZIP read back from disk | **Yes** |
| **C. Mocked / structural** | Bukkit interfaces driven by hand-written fakes; source-level guarantees | **Yes, partially** (see §4) |
| **D. Real Paper** | the packaged jar loaded by a real Paper 1.21.4 server | **NO — blocked (§2)** |
| **E. Real clients** | ≥4 real clients, two concurrent matches | **NO — needs D** |
| **F. Simulated clients** | bot clients through the protocol | **NO — needs D** |

The distinction matters more than usual in this release: the four defects fixed here would have been
found instantly by a level-D run, and were instead found by reading the code against the acceptance
scenarios. That is exactly why they are documented one by one in §5, with the reasoning that exposed
them.

---

## 4. What was verified without a server

### 4.1 Level A — unit (1052 assertions)

Inherited from 1.3.1 (1004): geometry, spawn rings, formations, arena plans, state machines, match
sessions, start policy, combat rules, configuration validation, messages, clone poses/skins, ray
casting, a full match simulation; **multi-arena isolation** (registry identity, matchmaking, packet
audiences, block journals, event routing, player-state snapshots, persistence, commands/GUI, two
parallel matches); and the v1.3.1 experience layer (items, scoreboards, statistics, parties,
transition guard, reconnection, matchmaking, configuration).

New in 1.3.2 (48): the `v1.3.2 regressions` group — see §5. Fifteen of them are *behavioural*
(layout slot parity, `ItemDefaults` conflict-freedom, message presence) and the rest are structural
(source-level invariants read from the repository, so a re-introduction of a bug fails the build).

### 4.2 Level B — file / integration (128 assertions, unchanged)

* every shipped YAML file is parsed with a strict indentation-aware reader and must contain every key
  the code reads;
* `config.yml` defaults must equal `PostGameConfig.defaults()`;
* `items.yml` must reproduce `ItemDefaults` exactly (material, name, lore, slot, action, enabled);
* `scoreboards.yml` must reproduce `ScoreboardDefaults` exactly, and every `%placeholder%` it uses
  must be one the plugin provides;
* `dist/MaceRoulette-1.3.2.jar` must contain the six resources, the plugin class, the service classes,
  a manifest and **no** `.java`, test class or cache;
* `dist/MaceRoulette-1.3.2-ServerPackage.zip` must contain the documented tree, a valid embedded jar,
  no development files, no credentials, a disabled example arena with `REPLACE_` placeholders —
  verified by extracting it into a throwaway directory.

### 4.3 Level C — what a mocked server can and cannot show

| Behaviour | Asserted how | Still not proven |
|---|---|---|
| Play Again / Back to Lobby ordering | the guard, the snapshot-once rule and the "terminate before join" order are asserted; the Play Again path is now also asserted **not** to contain a second inventory reset | that a real client receives the item and the teleport |
| inventory safety | capture-once/restore-once is asserted; `giveLayoutSafe` never overwrites an occupied slot | a packet-level inventory diff |
| GUI read-only | the click/drag guard is asserted to cover all three holders, exactly once each | that Paper delivers the click to the listener |
| cross-arena block isolation | the actor check on break/place and the routed explosions are asserted | that Paper's event actually fires the way the API documents |
| scoreboards | rendering is fully unit tested | that Paper sends the objective without error |
| YAML loading | the shipped text is parsed by the test reader, and `ArenaStore`/`ItemConfig`/`ScoreboardConfig` are exercised on real value trees | Bukkit's `YamlConfiguration` quirks (needs SnakeYAML, blocked §2) |
| `MemorySection` semantics | probed out-of-tree with the real 1.21.4 API jar: sections resolve via `getConfigurationSection`, `getInt` returns `0` for a non-numeric value, `getBoolean` returns `false` for the string `"true"`. The plugin never relies on either behaviour (see below) | — |

A note that came out of that probe, because it is the kind of thing that bites on a real server: the
Bukkit `FileConfiguration` getters are *lenient* in a surprising way — `getInt("x", 5)` returns **0**
(not 5) when `x` is the string `"7"`, and `getBoolean("y", true)` returns **false** when `y` is the
string `"true"`. The plugin is written so that neither can hurt an administrator: every decision in
`ConfigModel`, `PostGameConfig`, `ArenaStore.YamlSource` and `ItemConfig` is taken from the raw value
(`raw`/`resolve`, with an explicit type test), and `BukkitConfigSource.getInt/getDouble/getBoolean` are
never the sole source of a decision.

---

## 5. The four defects found and fixed in 1.3.2

Full narrative in `CHANGELOG.md`. Summary, with the acceptance item each one would have failed:

| # | Defect | Would have failed | Fix | Regression |
|---|---|---|---|---|
| 1 | `playAgain` restored the pre-match inventory and then wiped it with `enterLobbyNeutral` *before* the next join captured it — one click permanently deleted the player's items | "Play Again end-to-end", "snapshot consumed exactly once" | the neutral reset is removed from the Play Again path; the next match's `enterMatchState` (after capture) does the reset | 7 assertions |
| 2 | eliminated/reconnected spectators could end up without a Play Again or Back to Lobby button (disabled teleport entry + `giveLayoutSafe` never overwrites) | "everyone gets options", "post-elimination", "reconnection" | `giveSpectatorButtons` merges the post-match layout on top of the spectator one; living reconnects no longer receive post-match items | 8 assertions |
| 3 | the statistics / spectator-list / party inventories were not cancelled — items could be taken out of them | "GUI protection", "items not duplicable/extractable" | one `isPluginInventory` guard for click *and* drag; menu clicks routed to `handleMenuClick` (re-validated spectator target, working party create) | 9 assertions |
| 4 | a participant of arena A could break/place blocks inside arena B (protection asked only about the *place*); block explosions were not routed to an arena | "block modification + reset isolation", "no cross-arena interaction" | `isProtected(location, actor)` refuses an actor from another (or no) arena, independently of `arena.protect`; `BlockExplodeEvent` routed like `EntityExplodeEvent` | 10 assertions |

Each fix was validated by temporarily reverting it and confirming that the new assertion fails
(defect 1 and defect 3 checked this way; the others use the same mechanism). No existing test was
weakened, deleted or skipped, and no unrelated feature was added.

---

## 6. Acceptance items that remain unverified (all of level D/E)

These are the items of the v1.3.2 acceptance list that **no** offline test can certify. They are listed
explicitly so that nobody mistakes the unit suite for multiplayer acceptance:

* a real Paper 1.21.4 server starts and the packaged jar loads (plugin enable, `plugin.yml`
  `api-version: 1.21`, no init exception);
* `YamlConfiguration` generates `config.yml`, `items.yml`, `scoreboards.yml`, `stats.yml`,
  `arenas.yml` on first start, and `/mr reload` re-reads them;
* real GUI clicks, inventory contents in a real client, item protection against a real player;
* two arenas with ≥4 real clients (or the bot suite), concurrent countdowns, scoreboards, boss bars,
  chat, sounds, clones and eliminations without cross-arena observation;
* Play Again / Back to Lobby as a real client experiences them, parties with real players,
  reconnection after a real network drop, statistics surviving a real restart;
* resource cleanup measured over several real matches (tasks, entities, clones, boss bars,
  scoreboards, snapshots, entity ownership).

---

## 7. Reproducible procedure to complete certification (administrator / maintainer)

On any machine with internet access. Everything is disposable; nothing here touches your production
server.

```bash
# 1. Disposable server, isolated directory
mkdir -p /tmp/mr-acceptance && cd /tmp/mr-acceptance
curl -fsSLO https://api.papermc.io/v2/projects/paper/versions/1.21.4/builds \
  && BUILD=$(curl -fsS https://api.papermc.io/v2/projects/paper/versions/1.21.4/builds \
       | python3 -c 'import json,sys;print(json.load(sys.stdin)["builds"][-1]["build"])')
curl -fsSLO "https://api.papermc.io/v2/projects/paper/versions/1.21.4/builds/$BUILD/downloads/paper-1.21.4-$BUILD.jar"
# record provenance before you run anything
sha256sum paper-1.21.4-$BUILD.jar | tee paper.sha256
java -version   # must be 21+

# 2. Accept the EULA *only here*
printf 'eula=true\n' > eula.txt

# 3. A flat world with room for two arenas 40+ blocks apart
cat > server.properties <<'EOF'
level-type=minecraft\:flat
online-mode=false
enable-rcon=true
rcon.port=25575
rcon.password=change-me
max-players=20
spawn-protection=0
EOF

# 4. The packaged plugin, straight out of the zip
unzip -o /path/to/MaceRoulette-1.3.2-ServerPackage.zip -d pkg
mkdir -p plugins && cp pkg/MaceRoulette-1.3.2/plugins/MaceRoulette-1.3.2.jar plugins/
java -Xmx2G -jar paper-1.21.4-$BUILD.jar nogui | tee startup.log
#   -> expect: [MaceRoulette] Enabling MaceRoulette v1.3.2, no stack trace,
#      plugins/MaceRoulette/{config,items,scoreboards,stats,arenas}.yml created
```

In the console (or as an op player standing in the lobby):

```
/mr setmainlobby
/mr create a1 ; /mr setcenter a1 ; /mr setlobby a1 ; /mr min a1 2 ; /mr max a1 4 ; /mr save a1
# move 40+ blocks away
/mr create a2 ; /mr setcenter a2 ; /mr setlobby a2 ; /mr min a2 2 ; /mr max a2 4 ; /mr save a2
/mr menu            # both arenas listed, both joinable
/mr reload          # both arenas intact afterwards
```

Then, with ≥4 clients (or two clients plus `/mr forcestart` for the second arena):

1. join both arenas (2 humans in each), let both countdowns run, confirm the two matches never see
   each other (no chat, sound, boss bar, scoreboard, clone or elimination crosses over);
2. let one player be eliminated → confirm **Play Again** and **Back to Lobby** are both in the hotbar,
   click Play Again → they join the fullest arena with their pre-match inventory intact after the
   match; click Back to Lobby → main lobby, items, sidebar, inventory intact;
3. try to steal a lobby item: right-click to open the statistics screen, drag/click the paper out of
   it, drop an item, swap hands — all refused;
4. break a block inside arena A while standing in arena B's footprint — refused;
5. invite/accept a party of 2, `/party join` → both in the same arena or both refused;
6. disconnect mid-match, reconnect within the grace window → back in the same arena as a **living**
   player with no post-match items; let the match end while offline → no arena is resumed, the
   snapshot is restored once;
7. finish a match, `/stop`, restart the server: statistics present, arenas intact, no match resumed;
8. `npm --prefix tools/live install && MR_RCON_PASS=change-me node tools/live/lifecycle.js` for the
   bot-driven lifecycle suite (it reports each step, and `SKIPPED` when there is no RCON).

Record the result in this file: Paper build + Java version, startup result, the multi-arena topology,
the number of **real** clients and of simulated ones, and which acceptance items passed. Until that
run exists, this project stays **NOT YET RUNTIME-CERTIFIED**.

---

## 8. Deliberate limitations that no test can remove

* One JVM, one main thread: everything assumes the server thread. **Folia is not supported** (which
  is also why the Folia-based forks in §2 were not an option).
* Two arenas share a world when they are close; the plugin refuses *overlapping definitions* and now
  also refuses block edits across arena footprints, but it cannot stop a player from walking into
  another arena's spectator area.
* The clone renderer uses Paper's player-profile API; on offline-mode servers the default skin is
  chosen client-side, which is why the clone's UUID parity is forced to its owner's.
* A hard server kill loses the in-memory snapshots and rejoin records; the block journal is replayed
  and the players are restored to a **safe neutral state**, not to their exact pre-match inventory.
* Statistics are stored in `stats.yml`, not a database: fine for a network-sized player base, not
  intended for millions of unique players on one instance.
