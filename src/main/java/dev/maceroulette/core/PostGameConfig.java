package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parsed settings for the post-match screen, reconnection and parties - all read from {@code config.yml}.
 *
 * <p>Grouped in one record because they are one feature set: what happens to a player between "the
 * match is over for me" and "I am in the next match".</p>
 */
public record PostGameConfig(
        boolean playAgainEnabled,
        boolean backToLobbyEnabled,
        int postMatchSeconds,
        int clickCooldownMillis,
        boolean quickJoinFromPostMatch,
        boolean requireMinPlayersOnPlayAgain,
        int[] postMatchSlots,
        int[] postMatchDelays,
        boolean announcePlayAgain,
        String postMatchSound,
        String playAgainSound,
        String backToLobbySound,
        boolean titlesEnabled,
        int titleFadeIn,
        int titleStay,
        int titleFadeOut,
        boolean actionBarsEnabled,
        int reconnectGraceSeconds,
        boolean reconnectToArena,
        boolean reconnectRestoreInventory,
        boolean statsEnabled,
        boolean statsScoreboard,
        boolean statsGuiEnabled,
        int statsGuiSize,
        boolean partyEnabled,
        int partyMaxSize,
        boolean partyQuickJoin,
        boolean partyAnnounceInvites,
        int partyInviteExpirySeconds) {

    public PostGameConfig {
        postMatchSeconds = clamp(postMatchSeconds, 0, 120);
        clickCooldownMillis = clamp(clickCooldownMillis, 0, 30_000);
        postMatchSlots = postMatchSlots == null || postMatchSlots.length == 0
                ? new int[] {0, 8} : postMatchSlots.clone();
        postMatchDelays = postMatchDelays == null || postMatchDelays.length == 0
                ? new int[] {0, 0} : postMatchDelays.clone();
        titleFadeIn = clamp(titleFadeIn, 0, 200);
        titleStay = clamp(titleStay, 1, 400);
        titleFadeOut = clamp(titleFadeOut, 0, 200);
        reconnectGraceSeconds = clamp(reconnectGraceSeconds, 0, 3600);
        statsGuiSize = normaliseGuiSize(statsGuiSize);
        partyMaxSize = clamp(partyMaxSize, 2, 16);
        partyInviteExpirySeconds = clamp(partyInviteExpirySeconds, 0, 3600);
        postMatchSound = blankTo(postMatchSound, "ui.button.click");
        playAgainSound = blankTo(playAgainSound, "entity.player.levelup");
        backToLobbySound = blankTo(backToLobbySound, "block.note_block.bass");
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** Bukkit chest inventories are multiples of 9 rows; anything else is rounded up. */
    public static int normaliseGuiSize(int requested) {
        int clamped = clamp(requested, 9, 54);
        return ((clamped + 8) / 9) * 9;
    }

    /** Defaults matching the shipped {@code config.yml}. */
    public static PostGameConfig defaults() {
        return new PostGameConfig(true, true, 15, 750, true, false, new int[] {0, 8}, new int[] {0, 0},
                true, "ui.button.click", "entity.player.levelup", "block.note_block.bass",
                true, 10, 40, 10, true, 60, true, true, true, false, true, 54, true, 4, true, true, 0);
    }

    /** Reads the {@code post-game.*}, {@code reconnect.*}, {@code stats.*} and {@code party.*} sections. */
    public static PostGameConfig read(ConfigSource src, List<String> warnings) {
        PostGameConfig defaults = defaults();
        boolean playAgain = bool(src, warnings, "post-game.play-again.enabled", defaults.playAgainEnabled());
        boolean backToLobby = bool(src, warnings, "post-game.back-to-lobby.enabled", defaults.backToLobbyEnabled());
        int seconds = intIn(src, warnings, "post-game.menu-seconds", defaults.postMatchSeconds(), 0, 120);
        int cooldown = intIn(src, warnings, "post-game.click-cooldown-millis", defaults.clickCooldownMillis(),
                0, 30_000);
        boolean quickJoin = bool(src, warnings, "post-game.quick-join", defaults.quickJoinFromPostMatch());
        boolean requireMin = bool(src, warnings, "post-game.require-min-players",
                defaults.requireMinPlayersOnPlayAgain());
        int[] slots = intList(src, warnings, "post-game.slots", defaults.postMatchSlots(), 0, 53);
        int[] delays = intList(src, warnings, "post-game.delays", defaults.postMatchDelays(), 0, 200);
        boolean announce = bool(src, warnings, "post-game.announce", defaults.announcePlayAgain());
        String menuSound = string(src, "post-game.sounds.menu", defaults.postMatchSound());
        String playAgainSound = string(src, "post-game.sounds.play-again", defaults.playAgainSound());
        String backSound = string(src, warnings, "post-game.sounds.back-to-lobby", defaults.backToLobbySound());
        boolean titles = bool(src, warnings, "post-game.titles.enabled", defaults.titlesEnabled());
        int fadeIn = intIn(src, warnings, "post-game.titles.fade-in-ticks", defaults.titleFadeIn(), 0, 200);
        int stay = intIn(src, warnings, "post-game.titles.stay-ticks", defaults.titleStay(), 1, 400);
        int fadeOut = intIn(src, warnings, "post-game.titles.fade-out-ticks", defaults.titleFadeOut(), 0, 200);
        boolean actionBars = bool(src, warnings, "post-game.action-bar", defaults.actionBarsEnabled());

        int grace = intIn(src, warnings, "reconnect.grace-seconds", defaults.reconnectGraceSeconds(), 0, 3600);
        boolean toArena = bool(src, warnings, "reconnect.rejoin-arena", defaults.reconnectToArena());
        boolean restoreInventory = bool(src, warnings, "reconnect.restore-inventory",
                defaults.reconnectRestoreInventory());

        boolean stats = bool(src, warnings, "stats.enabled", defaults.statsEnabled());
        boolean statsBoard = bool(src, warnings, "stats.scoreboard", defaults.statsScoreboard());
        boolean statsGui = bool(src, warnings, "stats.gui", defaults.statsGuiEnabled());
        int guiSize = intIn(src, warnings, "stats.gui-size", defaults.statsGuiSize(), 9, 54);

        boolean party = bool(src, warnings, "party.enabled", defaults.partyEnabled());
        int partyMax = intIn(src, warnings, "party.max-size", defaults.partyMaxSize(), 2, 16);
        boolean partyQuick = bool(src, warnings, "party.quick-join-together", defaults.partyQuickJoin());
        boolean partyAnnounce = bool(src, warnings, "party.announce-invites", defaults.partyAnnounceInvites());
        int expiry = intIn(src, warnings, "party.invite-expiry-seconds", defaults.partyInviteExpirySeconds(),
                0, 3600);

        return new PostGameConfig(playAgain, backToLobby, seconds, cooldown, quickJoin, requireMin, slots,
                delays, announce, menuSound, playAgainSound, backSound, titles, fadeIn, stay, fadeOut,
                actionBars, grace, toArena, restoreInventory, stats, statsBoard, statsGui, guiSize, party,
                partyMax, partyQuick, partyAnnounce, expiry);
    }

    /** True when at least one of the two mandatory buttons is usable. */
    public boolean anyButtonEnabled() {
        return playAgainEnabled || backToLobbyEnabled;
    }

    /** The configured slot for the Play Again button (index 0) or Back to Lobby (index 1). */
    public int slotFor(int index) {
        if (index < 0 || index >= postMatchSlots.length) {
            return index == 0 ? 0 : 8;
        }
        return postMatchSlots[index];
    }

    public int delayFor(int index) {
        if (index < 0 || index >= postMatchDelays.length) {
            return 0;
        }
        return postMatchDelays[index];
    }

    private static boolean bool(ConfigSource src, List<String> warnings, String path, boolean fallback) {
        Object raw = src.raw(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean value) {
            return value;
        }
        String text = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("false")) {
            return Boolean.parseBoolean(text);
        }
        warnings.add("Invalid value for '" + path + "' (" + raw + "): expected true or false. Using "
                + fallback + ".");
        return fallback;
    }

    private static String string(ConfigSource src, String path, String fallback) {
        String value = src.getString(path, fallback);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String string(ConfigSource src, List<String> warnings, String path, String fallback) {
        Object raw = src.raw(path);
        if (raw != null && !(raw instanceof String)) {
            warnings.add("Invalid value for '" + path + "' (" + raw + "): expected a string. Using "
                    + fallback + ".");
            return fallback;
        }
        return string(src, path, fallback);
    }

    private static int intIn(ConfigSource src, List<String> warnings, String path, int fallback, int min,
                             int max) {
        Object raw = src.raw(path);
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof Number number)) {
            warnings.add("Invalid value for '" + path + "' (" + raw + "): expected an integer. Using "
                    + fallback + ".");
            return fallback;
        }
        int value = number.intValue();
        if (value < min || value > max) {
            int clamped = Math.max(min, Math.min(max, value));
            warnings.add("'" + path + "' (" + value + ") is outside " + min + ".." + max + "; using " + clamped + ".");
            return clamped;
        }
        return value;
    }

    /** Reads a list of integers (or a single integer) and keeps the values inside {@code min..max}. */
    private static int[] intList(ConfigSource src, List<String> warnings, String path, int[] fallback,
                                 int min, int max) {
        Object raw = src.raw(path);
        List<Integer> values = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object entry : list) {
                if (entry instanceof Number number) {
                    int value = number.intValue();
                    values.add(Math.max(min, Math.min(max, value)));
                } else {
                    warnings.add("Invalid entry in '" + path + "': " + entry + " is not an integer.");
                }
            }
        } else if (raw instanceof Number number) {
            values.add(Math.max(min, Math.min(max, number.intValue())));
        } else if (raw != null) {
            warnings.add("Invalid value for '" + path + "': expected a list of integers. Using the default.");
            return fallback.clone();
        } else {
            return fallback.clone();
        }
        if (values.isEmpty()) {
            return fallback.clone();
        }
        int[] out = new int[values.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = values.get(i);
        }
        return out;
    }
}
