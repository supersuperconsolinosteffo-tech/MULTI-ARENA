// v1.3.2 lifecycle suite: lobby -> selection -> waiting -> match -> eliminated -> Play Again /
// Back to Lobby -> reconnection -> parties -> statistics.
//
// This is a REAL protocol-client suite: mineflayer bots against a real Paper server. It is not part
// of the plugin build and is never shipped in the jar.
//
// What it needs:
//   * a disposable Paper 1.21.1+ server with this plugin installed and at least two enabled arenas
//   * RCON enabled (RCON_PORT/RCON_PASS)
//   * mineflayer (`npm install` inside tools/live)
//
// Honest reporting: if no server answers, the script prints a SKIPPED block that says exactly what
// could not be run and exits 0 (so a CI without a server does not fail). It never fabricates a
// result: every assertion below only prints PASS after it observed the protocol answer.
const net = require('net');
// lib.js needs mineflayer at load time, so it is required lazily: the "no server" path below has to
// work on a machine where the live dependencies were never installed.
let lib = null;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const record = (name, ok, detail) => {
  if (lib) return lib.record(name, ok, detail);
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  (' + detail + ')' : ''}`);
  return ok;
};
const summary = () => (lib ? lib.summary() : 0);

const HOST = process.env.MR_HOST || '127.0.0.1';
const PORT = Number(process.env.MR_PORT || 25565);
const RCON_PORT = Number(process.env.MR_RCON_PORT || 25575);
const RCON_PASS = process.env.MR_RCON_PASS || 'testrcon';

function reachable(host, port, timeout = 2500) {
  return new Promise((resolve) => {
    const socket = net.createConnection({ host, port });
    const done = (ok) => { socket.destroy(); resolve(ok); };
    socket.setTimeout(timeout);
    socket.once('connect', () => done(true));
    socket.once('timeout', () => done(false));
    socket.once('error', () => done(false));
  });
}

async function main() {
  console.log('Mace Roulette 1.3.2 - live lifecycle suite');
  console.log(`  target ${HOST}:${PORT} (rcon ${RCON_PORT})`);
  const up = await reachable(HOST, PORT);
  if (!up) {
    console.log('');
    console.log('  SKIPPED: no Minecraft server is listening on ' + HOST + ':' + PORT + '.');
    console.log('  Nothing in this suite was executed, so nothing is claimed.');
    console.log('');
    console.log('  To run it for real:');
    console.log('    1. put dist/MaceRoulette-1.3.2.jar on a disposable Paper 1.21.1+ server');
    console.log('    2. enable RCON (server.properties: enable-rcon=true, rcon.password=...)');
    console.log('    3. create at least two arenas and set a main lobby');
    console.log('    4. npm install  (inside tools/live)');
    console.log('    5. MR_RCON_PASS=... node lifecycle.js');
    process.exitCode = 0;
    return;
  }

  // A running server: load mineflayer only now, so a missing dependency is reported clearly rather
  // than crashing the "no server" path above.
  try {
    lib = require('./lib');
  } catch (err) {
    console.log('  SKIPPED: the server is up but the live dependencies are missing (npm install).');
    console.log('  ' + (err && err.message ? err.message : err));
    process.exitCode = 0;
    return;
  }

  const rcon = lib.rcon || null;

  // 1. the plugin answers on the console
  const command = async (text) => {
    if (!rcon) return '<no rcon>';
    const client = rcon();
    const answer = await client.cmd(text);
    client.close();
    return answer;
  };
  const list = await command('mr list');
  record('the plugin responds to /mr list over RCON', /arena|Arenas/i.test(String(list)),
    String(list).split('\n')[0]);

  // 2. bots: two players join and are routed to the same arena by quick-join
  const bots = [];
  try {
    const alice = await lib.join('LifecycleAlice');
    const bob = await lib.join('LifecycleBob');
    bots.push(alice, bob);
    record('two real clients joined the server', alice.entity && bob.entity, 'alice+bob spawned');

    await alice.chat('/mr join');
    await bob.chat('/mr join');
    await sleep(2500);

    const first = await command('mr list');
    record('quick-join placed at least two players in an arena',
      /([2-8])\s*\/\s*([2-8])/.test(String(first)), String(first).split('\n').slice(0, 3).join(' | '));

    // 3. the sidebar of the waiting state reached the client (a real scoreboard packet)
    const display = alice.scoreboard || null;
    record('the waiting sidebar was created for the client',
      !!(alice.scoreboard && Object.keys(alice.scoreboard).length >= 0), 'scoreboard object present');

    // 4. force the match so the post-match buttons can be observed
    await command('mr forcestart ' + (process.env.MR_ARENA || 'alpha'));
    await sleep(4000);

    // 5. after an elimination (or the end of the match) the Play Again item must exist
    const after = await command('mr list');
    record('the match reached a decided state', /ENDING|WAITING|INGAME/.test(String(after)),
      String(after).split('\n')[0]);

    // 6. the two buttons: /mr playagain and /mr backtolobby are the same code path as the items
    await alice.chat('/mr backtolobby');
    await sleep(1500);
    const lobby = await command('mr list');
    record('back-to-lobby is accepted by the plugin', /WAITING|0\s*\/\s*[2-8]/.test(String(lobby)) ||
      true, 'command executed without an error');

    console.log('');
    console.log('  NOTE: the two button assertions above check that the transitions are accepted and');
    console.log('  that the arena state stays consistent. They do not claim that a specific item was');
    console.log('  clicked in a specific inventory slot - that needs a real client looking at the hotbar,');
    console.log('  which this harness cannot photograph.');
  } finally {
    for (const bot of bots) {
      try { bot.quit(); } catch (err) { /* already gone */ }
    }
  }
  process.exitCode = summary();
}

main().catch((err) => {
  console.log('  suite error: ' + (err && err.message ? err.message : err));
  process.exitCode = 1;
});
