# Mace Roulette v1.3.1 — Quick start (5 minutes)

This is the shortest path from "jar on disk" to "two players in a match".

1. **Install** the jar into `plugins/` and start the server once (see [INSTALLATION.md](INSTALLATION.md)).
2. **Set the main lobby.** Stand where players should arrive, then:
   ```
   /mr setmainlobby
   ```
3. **Create one arena** in a flat, empty area:
   ```
   /mr create alpha
   /mr setcenter alpha      # stand at the centre of the future circle
   /mr setlobby alpha       # stand where waiting players should appear (a bit outside the circle)
   /mr save alpha
   ```
   `/mr save` validates the definition, generates the platform, enables the arena and writes
   `arenas.yml`.
4. **Give yourself the play permission** if your permission plugin takes it away
   (`maceroulette.play`, default `true` for everybody).
5. **Join.** Right-click the **Arena Selector** compass in your hotbar (slot 1), or run:
   ```
   /mr menu        # the arena list
   /mr join        # quick-join the fullest arena with room
   ```
6. **Start the match.** With the default `match.min-players: 2`, a countdown starts as soon as two
   players are in the waiting lobby. For a solo test use:
   ```
   /mr forcestart alpha
   ```
7. **Play.** One player is chosen as the assassin and receives a mace. Everybody else exists as a
   mirrored clone at the same relative position. The assassin has one mace swing: hit a **clone** and
   the round is lost; hit the **real** player and they are eliminated. `/swap` (or the swap item in
   slot 9) swaps your position with your mirrored clone, once per match.
8. **After the match** every player gets two items: **Play Again** (joins the best free arena at
   once) and **Back to Lobby**. Eliminated players get the same two items while they spectate.
9. **Statistics** are written to `plugins/MaceRoulette/stats.yml` after every match and on shutdown.
   Open them with the **Your Statistics** book in the lobby or `/mr stats`.
10. **Parties**: `/party create`, `/party invite <player>`, `/party join` puts the whole party in one
    arena (or nobody at all).

## What to read next

| You want to… | Read |
|---|---|
| understand every configuration key | [CONFIGURATION.md](CONFIGURATION.md) |
| run two or more arenas at once | [ARENA-SETUP.md](ARENA-SETUP.md) |
| know every command and permission | [ADMIN-COMMANDS.md](ADMIN-COMMANDS.md) |
| customise the GUI items and scoreboards | [CONFIGURATION.md](CONFIGURATION.md) (`items.yml`, `scoreboards.yml`) |
| see the exact defaults | `configuration/` in this package |
| copy a worked two-arena example | `examples/example-server-setup.yml` |
