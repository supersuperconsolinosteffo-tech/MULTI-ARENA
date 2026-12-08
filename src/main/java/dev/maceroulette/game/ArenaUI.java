package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.Audience;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.util.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * All player-facing feedback of <em>one</em> arena: chat, action bar, titles, boss bar, sounds and
 * particles.
 *
 * <p>The previous {@code UIManager} was global: it kept one boss bar, broadcast to
 * {@link Bukkit#getOnlinePlayers()} and played sounds with {@code World#playSound}, so a second match
 * would have spoken into the first one. Every method here is scoped twice: it resolves recipients
 * through the arena's own {@link Audience} (never through an online-player collection) and it plays
 * sounds to each of those players individually, so no world-wide sound can leak into another arena
 * that happens to share the same world.</p>
 */
public final class ArenaUI {

    private final MaceRoulettePlugin plugin;
    private final Arena arena;
    private BossBar bossBar;
    private String bossBarText = "";

    public ArenaUI(MaceRoulettePlugin plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    private Messages messages() {
        return plugin.messages();
    }

    private ConfigModel config() {
        return plugin.config();
    }

    /**
     * True for the out-of-arena facade ({@code new ArenaUI(plugin, null)}), which only ever addresses the
     * single player it is asked to send to and never broadcasts.
     */
    public boolean isGlobal() {
        return arena == null;
    }

    /** Recipients of everything this arena says: its own members, nothing else. */
    public Audience audience() {
        return arena == null ? Audience.empty("lobby") : arena.audience();
    }

    // ------------------------------------------------------------------ chat

    /** Sends a prefixed message to every player of this arena (and to the console). */
    public void broadcast(String key, String... placeholders) {
        if (arena == null) {
            // Never a server-wide announcement: the out-of-arena facade must address players one by one.
            return;
        }
        Component message = messages().prefixed(key, placeholders);
        for (Player player : recipients()) {
            player.sendMessage(message);
        }
        plugin.getServer().getConsoleSender().sendMessage(message);
    }

    /** Sends an already rendered component to this arena's players and the console. */
    public void broadcastRaw(Component message) {
        if (message == null || arena == null) {
            return;
        }
        for (Player player : recipients()) {
            player.sendMessage(message);
        }
        plugin.getServer().getConsoleSender().sendMessage(message);
    }

    /** Sends a message to this arena's players without echoing it to the console. */
    public void broadcastQuiet(String key, String... placeholders) {
        if (arena == null) {
            return;
        }
        Component message = messages().prefixed(key, placeholders);
        for (Player player : recipients()) {
            player.sendMessage(message);
        }
    }

    public void send(Player player, String key, String... placeholders) {
        if (player == null) {
            return;
        }
        player.sendMessage(messages().prefixed(key, placeholders));
    }

    public void sendRaw(Player player, String legacyText) {
        if (player != null) {
            player.sendMessage(Text.of(legacyText));
        }
    }

    public void actionBar(Player player, String key, String... placeholders) {
        if (player != null && player.isOnline()) {
            player.sendActionBar(messages().component(key, placeholders));
        }
    }

    public void actionBarRaw(Player player, String legacyText) {
        if (player != null && player.isOnline()) {
            player.sendActionBar(Text.of(legacyText));
        }
    }

    // ------------------------------------------------------------------ titles

    public void title(Player player, String titleKey, String subtitleKey, String... placeholders) {
        title(player, titleKey, subtitleKey, 5, 45, 10, placeholders);
    }

    public void title(Player player, String titleKey, String subtitleKey, int fadeInTicks, int stayTicks,
                      int fadeOutTicks, String... placeholders) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Component main = messages().component(titleKey, placeholders);
        Component sub = messages().component(subtitleKey, placeholders);
        player.showTitle(Title.title(main, sub, Title.Times.times(ticks(fadeInTicks), ticks(stayTicks),
                ticks(fadeOutTicks))));
    }

    static java.time.Duration ticks(int ticks) {
        return java.time.Duration.ofMillis(Math.max(0, ticks) * 50L);
    }

    // ------------------------------------------------------------------ boss bar

    /** Makes sure a player of this arena sees this arena's boss bar. */
    public void showBossBar(Player player, String text) {
        if (arena == null || player == null || !config().bossBarEnabled
                || !arena.containsPlayer(player.getUniqueId())) {
            return;
        }
        if (bossBar == null) {
            bossBar = BossBar.bossBar(Text.of(text), 1.0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
            bossBarText = text;
        } else if (!bossBarText.equals(text)) {
            bossBar.name(Text.of(text));
            bossBarText = text;
        }
        player.showBossBar(bossBar);
    }

    /** Updates this arena's boss bar; only this arena's players are affected. */
    public void updateBossBar(String text, float progress) {
        if (!config().bossBarEnabled || bossBar == null) {
            return;
        }
        if (!bossBarText.equals(text)) {
            bossBar.name(Text.of(text));
            bossBarText = text;
        }
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, progress)));
    }

    public void hideBossBar(Player player) {
        if (player != null && bossBar != null) {
            player.hideBossBar(bossBar);
        }
    }

    /** Hides this arena's boss bar from every player of this arena. */
    public void hideBossBarAll() {
        if (bossBar == null) {
            return;
        }
        for (Player player : recipients()) {
            player.hideBossBar(bossBar);
        }
    }

    public boolean hasBossBar() {
        return bossBar != null;
    }

    /** Drops the boss bar of this arena (reset, deletion, shutdown). Other arenas keep theirs. */
    public void destroyBossBar() {
        hideBossBarAll();
        bossBar = null;
        bossBarText = "";
    }

    // ------------------------------------------------------------------ sound & particles

    /** Plays a sound for one player (never world-wide, so it cannot reach another arena). */
    public void sound(Player player, Sound sound, float volume, float pitch) {
        if (player != null && player.isOnline() && config().soundsEnabled) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    /** Plays a sound to the arena's players that are within earshot of the location. */
    public void sound(Location location, Sound sound, float volume, float pitch) {
        if (location == null || location.getWorld() == null || !config().soundsEnabled) {
            return;
        }
        for (Player player : recipients()) {
            if (player.getWorld() == location.getWorld()
                    && player.getLocation().distanceSquared(location) <= 64.0 * 64.0) {
                player.playSound(location, sound, volume, pitch);
            }
        }
    }

    /** Plays a sound for every player of this arena. */
    public void soundAll(Sound sound, float volume, float pitch) {
        for (Player player : recipients()) {
            sound(player, sound, volume, pitch);
        }
    }

    public void particles(Location location, Particle particle, int count, double spread) {
        particles(location, particle, count, spread, spread, spread, 0.0);
    }

    /**
     * Spawns particles for this arena's players only.
     *
     * <p>A {@code World#spawnParticle} call would be visible to every player in that world - including
     * the players of another arena that shares it - so the effect is sent per player instead.</p>
     */
    public void particles(Location location, Particle particle, int count, double ox, double oy, double oz,
                          double extra) {
        if (!config().particlesEnabled || location == null || location.getWorld() == null) {
            return;
        }
        for (Player player : recipients()) {
            if (player.getWorld() == location.getWorld()
                    && player.getLocation().distanceSquared(location) <= 64.0 * 64.0) {
                player.spawnParticle(particle, location, count, ox, oy, oz, extra);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Sends the swap indicator to a player's action bar (READY / USED). */
    public void swapIndicator(Player player, boolean used) {
        if (!config().swapEnabled || player == null) {
            return;
        }
        player.sendActionBar(messages().component(used ? "swap.used-bar" : "swap.ready"));
    }

    /** Online players of this arena (the only recipients this class ever uses). */
    public List<Player> recipients() {
        List<Player> out = new ArrayList<>();
        if (arena == null) {
            // The out-of-arena facade has no membership: addressing a group is never correct for it,
            // so it deliberately returns nobody and the per-player methods do the work.
            return out;
        }
        for (UUID uuid : arena.players()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                out.add(player);
            }
        }
        return out;
    }

    public MaceRoulettePlugin plugin() {
        return plugin;
    }
}
