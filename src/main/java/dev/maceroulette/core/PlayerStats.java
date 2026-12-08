package dev.maceroulette.core;

/**
 * One player's statistics, keyed by UUID and never by name.
 *
 * <p>Counters are only ever incremented through methods that encode the game rule (a match counted
 * once, a win implies a match, an elimination counted once per elimination), so a repeated event can
 * not award the same statistic twice. The record is immutable and the store replaces the value, which
 * keeps "read, mutate, write back" from losing a concurrent update on the server thread.</p>
 */
public record PlayerStats(
        java.util.UUID uuid,
        String lastName,
        int matchesPlayed,
        int wins,
        int eliminations,
        int deaths,
        int rounds,
        long firstSeen,
        long lastSeen) {

    /** An empty entry for a player the plugin has never seen. */
    public static PlayerStats empty(java.util.UUID uuid, String name) {
        long now = System.currentTimeMillis();
        return new PlayerStats(uuid, name == null ? "" : name, 0, 0, 0, 0, 0, now, now);
    }

    /** A defensive copy with the current timestamp, so every mutation touches {@code lastSeen}. */
    public PlayerStats touch(String name) {
        return new PlayerStats(uuid, name == null || name.isBlank() ? lastName : name, matchesPlayed,
                wins, eliminations, deaths, rounds, firstSeen, System.currentTimeMillis());
    }

    /** Counts one finished match. A player counts as "played" whether they won or lost. */
    public PlayerStats withMatchPlayed(boolean winner) {
        return new PlayerStats(uuid, lastName, matchesPlayed + 1, wins + (winner ? 1 : 0),
                eliminations, deaths, rounds, firstSeen, System.currentTimeMillis());
    }

    /** Counts one elimination the player scored (the mace connect that removed somebody). */
    public PlayerStats withElimination() {
        return new PlayerStats(uuid, lastName, matchesPlayed, wins, eliminations + 1, deaths, rounds,
                firstSeen, System.currentTimeMillis());
    }

    /** Counts one time the player was eliminated. */
    public PlayerStats withDeath() {
        return new PlayerStats(uuid, lastName, matchesPlayed, wins, eliminations, deaths + 1, rounds,
                firstSeen, System.currentTimeMillis());
    }

    /** Counts one finished round the player took part in. */
    public PlayerStats withRound() {
        return new PlayerStats(uuid, lastName, matchesPlayed, wins, eliminations, deaths, rounds + 1,
                firstSeen, System.currentTimeMillis());
    }

    /**
     * Win rate in {@code 0..100}.
     *
     * <p>Calculated from the counters, never stored, so it cannot drift out of sync. A player with no
     * matches has a rate of zero instead of a division by zero.</p>
     */
    public double winRate() {
        return matchesPlayed <= 0 ? 0.0 : (wins * 100.0) / matchesPlayed;
    }

    /** Win rate formatted the way the GUI and the scoreboard show it. */
    public String winRateText() {
        return String.format(java.util.Locale.ROOT, "%.1f%%", winRate());
    }

    /** K/D-ish ratio shown as "eliminations / deaths"; kept simple and honest. */
    public String eliminationRatioText() {
        return String.format(java.util.Locale.ROOT, "%.2f", deaths <= 0 ? (double) eliminations : eliminations / (double) deaths);
    }
}
