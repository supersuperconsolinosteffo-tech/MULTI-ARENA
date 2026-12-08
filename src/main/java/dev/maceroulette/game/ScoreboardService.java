package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ScoreboardContext;
import dev.maceroulette.core.ScoreboardTemplate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * Renders the configured sidebar and restores the player's original scoreboard afterwards.
 *
 * <p>Each player gets their own scoreboard that only this plugin writes to, so one arena's sidebar can
 * never leak into another arena or into the lobby, and another plugin's sidebar is restored untouched
 * when the player leaves. The previous scoreboard is remembered and put back on {@link #clear(Player)},
 * which is what makes "Back to Lobby" leave no plugin UI behind.</p>
 *
 * <p>Lines are made unique with an invisible suffix because the scoreboard API identifies a line by its
 * text: two identical lines would otherwise collapse into one and shift every score below.</p>
 */
public final class ScoreboardService {

    private static final char[] SUFFIX = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e'};

    private final MaceRoulettePlugin plugin;
    private final Map<UUID, Scoreboard> previous = new HashMap<>();
    private final Map<UUID, String> rendered = new HashMap<>();

    public ScoreboardService(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    /** Applies a template to a player. An invisible template restores the previous scoreboard. */
    public void apply(Player player, ScoreboardTemplate template, ScoreboardContext context) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (template == null || !template.visible()) {
            clear(player);
            return;
        }
        List<String> lines = template.renderLines(context);
        String title = template.renderTitle(context, plugin.config() == null ? "Arena" : "MACE ROULETTE");
        String key = title + "\u0000" + String.join("\u0000", lines);
        if (key.equals(rendered.get(player.getUniqueId()))) {
            return; // nothing changed: do not rebuild the scoreboard every tick
        }
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = board.registerNewObjective("maceroulette", Criteria.DUMMY,
                dev.maceroulette.util.Text.of(title));
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        int score = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String entry = unique(lines.get(i), i);
            objective.getScore(entry).setScore(score--);
        }
        previous.putIfAbsent(player.getUniqueId(), player.getScoreboard());
        player.setScoreboard(board);
        rendered.put(player.getUniqueId(), key);
    }

    /** Removes the plugin sidebar and restores the scoreboard the player had before. */
    public void clear(Player player) {
        if (player == null) {
            return;
        }
        rendered.remove(player.getUniqueId());
        Scoreboard original = previous.remove(player.getUniqueId());
        if (original == null) {
            return;
        }
        if (player.isOnline() && player.getScoreboard() != null
                && player.getScoreboard().getObjective("maceroulette") != null) {
            player.setScoreboard(original);
        }
    }

    /** Drops a player's bookkeeping without touching their client (used on quit). */
    public void forget(UUID player) {
        if (player != null) {
            rendered.remove(player);
            previous.remove(player);
        }
    }

    public boolean hasSidebar(Player player) {
        return player != null && player.getScoreboard().getObjective("maceroulette") != null;
    }

    public int tracked() {
        return rendered.size();
    }

    /** Makes a line unique and keeps it inside the 32767 character entry limit. */
    static String unique(String line, int index) {
        String base = line == null ? "" : line;
        if (base.length() > 200) {
            base = base.substring(0, 200);
        }
        char suffix = SUFFIX[Math.floorMod(index, SUFFIX.length)];
        // A trailing reset plus a distinct invisible character: identical visible text, distinct entries.
        return base + "\u00a7r\u00a7" + suffix;
    }
}
