# Mace Roulette v1.3.2 — Commands and permissions

`/maceroulette` — aliases `/mr`, `/mace`.

## Player commands

| Command | What it does |
|---|---|
| `/mr join` | quick-join: the **fullest** arena that is enabled, joinable and has room |
| `/mr join <id>` | join one named arena (with a clear reason when it cannot) |
| `/mr leave` | leave your arena / return to the main lobby |
| `/mr menu` (or `/mr gui`) | the paginated arena selector |
| `/mr stats` | your statistics and the top players |
| `/mr playagain` | the same transition as the Play Again item |
| `/mr backtolobby` | the same transition as the Back to Lobby item |
| `/mr party …` | opens the party menu, or forwards to `/party` |
| `/swap` | swap places with your mirrored clone (once per match) |

## Party commands (`/party`, alias `/p`)

| Command | What it does |
|---|---|
| `/party create` | create a party (you are the leader) |
| `/party invite <player>` | invite one player (leader only) |
| `/party accept` / `/party deny` | accept or refuse an invitation (each invitation is consumed once) |
| `/party leave` | leave; a leader leaving hands leadership to the oldest remaining member |
| `/party disband` | delete the party (leader only) |
| `/party kick <player>` | remove a member (leader only) |
| `/party list` | members, leader and pending invitations |
| `/party join` | put the **whole** party into one arena, or nobody at all |

A party is never split: the arena must have as many free slots as there are online members, checked
before the first player moves. If no arena fits, the leader gets the reason (and the best free-slot
count) instead of a partial teleport.

## Arena administration

| Command | What it does |
|---|---|
| `/mr create <id> [display name…]` | register a new arena |
| `/mr delete <id>` | stop, restore and remove an arena |
| `/mr setcenter <id>` | centre = where you stand |
| `/mr setlobby <id>` | waiting lobby = where you stand |
| `/mr setmin <id> <2…8>` / `/mr setmax <id> <2…8>` | player limits |
| `/mr setradius <id> <4…48>` | combat radius |
| `/mr save <id>` | validate, build and enable the arena |
| `/mr info <id>` | the full checklist for one arena |
| `/mr list` | every arena with state, players and world |
| `/mr start <id>` / `/mr forcestart <id>` | start (forced = ignore the minimum) |
| `/mr stop <id>` | stop the match and clean up |
| `/mr buildarena <id>` / `/mr resetarena <id>` | generate / restore the platform |
| `/mr skindiag <id>` | which skin every clone is rendered with |

## Server administration

| Command | What it does |
|---|---|
| `/mr setmainlobby` | main lobby = where you stand (used by Back to Lobby) |
| `/mr setup` | build the lobby plaza and every enabled arena's platform |
| `/mr buildlobby` / `/mr removelobby` | generate / remove the lobby plaza |
| `/mr reload` | re-read `config.yml`, `messages.yml`, `items.yml`, `scoreboards.yml`, `arenas.yml` |
| `/mr help` | the command list |

## Permissions

| Node | Default | Grants |
|---|---|---|
| `maceroulette.play` | `true` (everybody) | join and leave an arena |
| `maceroulette.swap` | `true` | `/swap` |
| `maceroulette.stats` | `true` | the statistics screen |
| `maceroulette.party` | `true` | `/party` |
| `maceroulette.playagain` | `true` | the Play Again transition |
| `maceroulette.admin` | `op` | every administrative command below |
| `maceroulette.admin.start` | `op` | `/mr start` |
| `maceroulette.admin.forcestart` | `op` | `/mr forcestart` |
| `maceroulette.admin.stop` | `op` | `/mr stop` |
| `maceroulette.admin.reload` | `op` | `/mr reload` |
| `maceroulette.admin.setup` | `op` | create/delete/configure arenas, main lobby |
| `maceroulette.admin.skindiag` | `op` | `/mr skindiag` |

An `items.yml` entry may also declare `permissions: [...]`: the item is then only given to (and only
usable by) a player holding one of them.

## Console

Everything except the location-based commands (`setcenter`, `setlobby`, `setmainlobby`) and the
player transitions works from the console: `list`, `info`, `start`, `forcestart`, `stop`,
`buildarena`, `resetarena`, `reload`, `setup`.
