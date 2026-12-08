package dev.maceroulette.core;

import java.util.List;

/** The shipped {@code scoreboards.yml} layout: one sidebar per player state. */
public final class ScoreboardDefaults {

    private ScoreboardDefaults() {
    }

    public static List<String> header() {
        return List.of(
                "# Mace Roulette - scoreboards",
                "#",
                "# One sidebar per player state. Set 'enabled: false' or empty 'lines' to hide it.",
                "# Up to 15 lines (Paper's limit; extra lines are dropped with a warning).",
                "#",
                "# Placeholders: %player% %arena% %arena_id% %players% %max_players% %min_players%",
                "#               %state% %countdown% %eliminations% %wins% %matches_played% %win_rate%",
                "#               %round% %alive% %radius% %world% %party_size% %free_slots%",
                "# Both {name} and %name% spellings work.",
                "#",
                "# Real lines are padded with colour codes so identical text never collapses into one");
    }

    public static List<ScoreboardTemplate> all() {
        return List.of(
                new ScoreboardTemplate("main-lobby", true, "&b&lMACE&f&lROULETTE", List.of(
                        "&8&m                      ",
                        "&7Welcome, &f%player%",
                        "",
                        "&7Arenas: &a%free_slots% &7free",
                        "&7Available: &f%arenas_available%",
                        "",
                        "&7Wins: &f%wins%",
                        "&7Matches: &f%matches_played%",
                        "&7Eliminations: &f%eliminations%",
                        "",
                        "&8&m                      ",
                        "&e/mr menu &7to play",
                        "&8play.maceroulette.example")),
                new ScoreboardTemplate("waiting", true, "&b&lWAITING", List.of(
                        "&8&m                      ",
                        "&7Arena: &f%arena%",
                        "&7State: &e%state%",
                        "",
                        "&7Players: &f%players%&7/&f%max_players%",
                        "&7Needed: &f%min_players%",
                        "",
                        "&7Countdown: &f%countdown%",
                        "",
                        "&8&m                      ",
                        "&eLeave with the red bed",
                        "&8play.maceroulette.example")),
                new ScoreboardTemplate("starting", true, "&b&lSTARTING", List.of(
                        "&8&m                      ",
                        "&7Arena: &f%arena%",
                        "",
                        "&7Players: &f%players%&7/&f%max_players%",
                        "&7Starting in &f%countdown%&7s",
                        "",
                        "&8&m                      ",
                        "&8play.maceroulette.example")),
                new ScoreboardTemplate("ingame", true, "&b&lMACE ROULETTE", List.of(
                        "&8&m                      ",
                        "&7Arena: &f%arena%",
                        "&7Round: &f%round%",
                        "&7Alive: &f%alive%",
                        "&7Radius: &f%radius%",
                        "",
                        "&7Your eliminations: &f%eliminations%",
                        "",
                        "&8&m                      ",
                        "&8play.maceroulette.example")),
                new ScoreboardTemplate("spectator", true, "&8SPECTATING", List.of(
                        "&8&m                      ",
                        "&7Arena: &f%arena%",
                        "&7Round: &f%round%",
                        "&7Alive: &f%alive%",
                        "",
                        "&7You were eliminated.",
                        "",
                        "&ePlay Again &7or &eBack to Lobby",
                        "&7use the items in your hotbar",
                        "&8play.maceroulette.example")),
                new ScoreboardTemplate("ending", true, "&6&lMATCH OVER", List.of(
                        "&8&m                      ",
                        "&7Arena: &f%arena%",
                        "&7Winner: &6%winner%",
                        "",
                        "&7Your wins: &f%wins%",
                        "&7Your matches: &f%matches_played%",
                        "",
                        "&eChoose your next step below",
                        "&8play.maceroulette.example")));
    }
}
