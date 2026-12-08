package dev.maceroulette.core;

/**
 * The lifecycle state of one arena, as seen from the outside.
 *
 * <p>It is deliberately coarser than {@link GameState}: {@code GameState} drives the round machine
 * inside a match, while this enum describes what an administrator and the matchmaker need to know
 * about the arena as a whole. An arena can only be joined in {@link #WAITING} and {@link #STARTING};
 * every other state is either busy or unavailable.</p>
 */
public enum ArenaState {

    /** Not configured completely, disabled by an administrator, or not initialised yet. */
    DISABLED(false, false, "GRAY_WOOL"),
    /** Enabled and accepting players (no match running). */
    WAITING(true, false, "LIME_WOOL"),
    /** Countdown finished, the match is being prepared - late joiners are still accepted. */
    STARTING(true, false, "YELLOW_WOOL"),
    /** A match is running. */
    INGAME(false, true, "RED_WOOL"),
    /** The match decided a winner and the result screen is showing. */
    ENDING(false, true, "RED_TERRACOTTA"),
    /** The arena is restoring its world and cleaning up; nothing may be joined or started. */
    RESTARTING(false, true, "RED_TERRACOTTA");

    private final boolean joinable;
    private final boolean inMatch;
    private final String icon;

    ArenaState(boolean joinable, boolean inMatch, String icon) {
        this.joinable = joinable;
        this.inMatch = inMatch;
        this.icon = icon;
    }

    /** True when a player may be added to this arena right now (capacity is checked separately). */
    public boolean isJoinable() {
        return joinable;
    }

    /** True while players are standing in this arena's own match. */
    public boolean isInMatch() {
        return inMatch;
    }

    /** True when quick-join may consider this arena (waiting or already starting). */
    public boolean isMatchmakingEligible() {
        return this == WAITING || this == STARTING;
    }

    /** Bukkit material name used by the arena menu; {@code available} marks a full/busy arena. */
    public String icon(boolean available) {
        if (!available && (this == WAITING || this == STARTING)) {
            return "RED_WOOL";
        }
        return icon;
    }

    /** Bukkit material name as configured for this state. */
    public String icon() {
        return icon;
    }
}
