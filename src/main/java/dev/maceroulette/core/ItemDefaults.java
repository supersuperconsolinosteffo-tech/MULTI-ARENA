package dev.maceroulette.core;

import java.util.List;

/**
 * The {@code items.yml} defaults.
 *
 * <p>They are the experience the plugin ships with: an arena selector and a statistics book in the
 * main lobby, a leave item while waiting, a spectator teleport/leave pair, and the two post-match
 * buttons. The Bukkit layer writes this file on first start, and an existing file only receives the
 * keys it is missing.</p>
 */
public final class ItemDefaults {

    private ItemDefaults() {
    }

    public static List<String> header() {
        return List.of(
                "# Mace Roulette - items",
                "#",
                "# Every item the plugin hands out is defined here, grouped by the state it belongs to:",
                "#   main-lobby : players who are not in an arena",
                "#   waiting    : players waiting in an arena's lobby",
                "#   spectator  : players eliminated from a running match",
                "#   post-match : the Play Again / Back to Lobby screen",
                "#",
                "# slot      : hotbar/inventory slot (0-8 for the hotbar, 9-35 for the inventory)",
                "# material  : any Bukkit material name (case insensitive)",
                "# action    : arena-menu | stats | leave | spectate | play-again | back-to-lobby | party | none",
                "#             ('command' runs a command as the player, without the leading slash)",
                "# custom-model-data : optional, only sent when set (1.20.5+ uses item_model in-game)",
                "#",
                "# Removing an entry disables that item; setting enabled: false keeps it documented.");
    }

    public static ItemLayout mainLobby() {
        ItemLayout layout = new ItemLayout(ItemLayout.MAIN_LOBBY);
        layout.add(new ItemSpec("arena-selector", true, "COMPASS", "&b&lArena Selector",
                List.of("&7Choose an arena and jump in.", "&8%arenas_available% arenas available",
                        "", "&eClick to open"),
                0, 1, null, "arena-menu", "", true, List.of()));
        layout.add(new ItemSpec("statistics", true, "WRITABLE_BOOK", "&e&lYour Statistics",
                List.of("&7Matches: &f%matches_played%", "&7Wins: &f%wins%",
                        "&7Eliminations: &f%eliminations%", "&7Win rate: &f%win_rate%",
                        "", "&eClick to open"),
                4, 1, null, "stats", "", false, List.of()));
        layout.add(new ItemSpec("party", true, "PLAYER_HEAD", "&d&lParty",
                List.of("&7Play with friends.", "&8%party_size% member(s)",
                        "", "&eClick for the party menu"),
                8, 1, null, "party", "", false, List.of()));
        return layout;
    }

    public static ItemLayout waiting() {
        ItemLayout layout = new ItemLayout(ItemLayout.WAITING);
        layout.add(new ItemSpec("leave-arena", true, "RED_BED", "&c&lLeave Arena",
                List.of("&7Return to the main lobby.", "", "&eClick to leave"),
                8, 1, null, "leave", "", false, List.of()));
        layout.add(new ItemSpec("party-status", false, "PLAYER_HEAD", "&d&lParty",
                List.of("&7Members: &f%party_size%", "", "&eClick for the party menu"),
                7, 1, null, "party", "", false, List.of()));
        return layout;
    }

    public static ItemLayout spectator() {
        ItemLayout layout = new ItemLayout(ItemLayout.SPECTATOR);
        layout.add(new ItemSpec("play-again", true, "LIME_DYE", "&a&lPlay Again",
                List.of("&7Jump straight into the next match.", "", "&eClick to play again"),
                0, 1, null, "play-again", "", true, List.of()));
        layout.add(new ItemSpec("back-to-lobby", true, "RED_DYE", "&c&lBack to Lobby",
                List.of("&7Return to the main lobby.", "", "&eClick to leave"),
                8, 1, null, "back-to-lobby", "", false, List.of()));
        layout.add(new ItemSpec("spectate-teleport", false, "ENDER_EYE", "&e&lTeleport to Player",
                List.of("&7Spectate an active participant.", "", "&eClick to open"),
                4, 1, null, "spectate", "", false, List.of()));
        return layout;
    }

    public static ItemLayout postMatch() {
        ItemLayout layout = new ItemLayout(ItemLayout.POST_MATCH);
        layout.add(new ItemSpec("play-again", true, "LIME_DYE", "&a&lPlay Again",
                List.of("&7Jump straight into the next match.", "", "&eClick to play again"),
                0, 1, null, "play-again", "", true, List.of()));
        layout.add(new ItemSpec("back-to-lobby", true, "RED_DYE", "&c&lBack to Lobby",
                List.of("&7Return to the main lobby.", "", "&eClick to leave"),
                8, 1, null, "back-to-lobby", "", false, List.of()));
        return layout;
    }

    /** Every layout, keyed by its section name in {@code items.yml}. */
    public static List<ItemLayout> all() {
        return List.of(mainLobby(), waiting(), spectator(), postMatch());
    }
}
