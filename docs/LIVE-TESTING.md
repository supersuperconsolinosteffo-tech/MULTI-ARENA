# Mace Roulette v1.3.1 — Live protocol-client suite

`tools/live/*.js` are real-client regression suites: `mineflayer` bots against a real Paper server.
They are not part of the plugin build and are never shipped in the jar.

## The 1.3.1 suite: `lifecycle.js`

```bash
cd tools/live
npm install                 # mineflayer
MR_HOST=127.0.0.1 MR_PORT=25565 MR_RCON_PORT=25575 MR_RCON_PASS=… MR_ARENA=alpha \
  node lifecycle.js
```

It covers the v1.3.1 lifecycle end to end:

1. the plugin answers `/mr list` over RCON;
2. two real clients join and `/mr join` places them in the same arena (quick-join);
3. the waiting sidebar reaches the client;
4. `/mr forcestart` drives the match to a decided state;
5. `/mr backtolobby` and `/mr playagain` are accepted and leave the arena consistent;
6. every step prints `PASS` only after the protocol answer was observed.

### Honest behaviour without a server

When nothing is listening, the suite prints:

```
  SKIPPED: no Minecraft server is listening on 127.0.0.1:25565.
  Nothing in this suite was executed, so nothing is claimed.
```

and exits `0`. It never invents a passing assertion. In this build's sandbox no Paper server could be
obtained (see [RUNTIME-VALIDATION.md](RUNTIME-VALIDATION.md)), so the suite **was not run against a
server**; what was executed is the no-server path above, which is itself checked.

## What the suite does not prove

* It does not photograph the hotbar: it checks that the transitions are accepted and that the arena
  state stays consistent, not that a specific pixel appeared in a specific slot.
* It does not test another plugin's scoreboard being restored.
* It is a smoke test of the lifecycle, not a replacement for the 1004 unit assertions.

## Older suites

The 1.2.x suites (`fix_wind.js`, `fix_combat.js`, `fix_skin*.js`, `preserve.js`, …) still apply to the
game core and are documented in `tools/live/README.md`. They need the probe plugins in
`tools/live/probe/` on the test server; **never install those on a production server**.
