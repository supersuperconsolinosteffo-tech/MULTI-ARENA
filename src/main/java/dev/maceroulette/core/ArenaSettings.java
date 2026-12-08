package dev.maceroulette.core;

/**
 * The persistent definition of one arena: what an administrator configures and what
 * {@code arenas.yml} stores. Immutable - an edit produces a new instance, so a running match can
 * never observe a half-applied configuration change.
 *
 * <p>Every value that has a global default in {@code config.yml} is stored as an override that may
 * be absent ({@code null} / {@code -1}): resolving the effective value is the job of
 * {@link ArenaDefinition}. This keeps "not configured" distinguishable from "configured to the
 * value that happens to equal the default".</p>
 */
public final class ArenaSettings {

    private final String id;
    private final String displayName;
    private final boolean enabled;
    private final String world;
    private final ArenaPoint center;
    private final ArenaPoint waitingLobby;
    private final int minPlayers;
    private final int maxPlayers;
    private final int radius;

    /** @param minPlayers {@code -1} to inherit {@code match.min-players} */
    /** @param maxPlayers {@code -1} to inherit {@code match.max-players} */
    /** @param radius     {@code -1} to inherit {@code arena.starting-radius} */
    public ArenaSettings(String id, String displayName, boolean enabled, String world,
                         ArenaPoint center, ArenaPoint waitingLobby, int minPlayers, int maxPlayers,
                         int radius) {
        this.id = ArenaIds.normalise(id);
        this.displayName = displayName == null ? ArenaIds.defaultDisplayName(this.id) : displayName;
        this.enabled = enabled;
        this.world = world == null ? "" : world.trim();
        this.center = center;
        this.waitingLobby = waitingLobby;
        this.minPlayers = minPlayers;
        this.maxPlayers = maxPlayers;
        this.radius = radius;
    }

    /** A new arena: valid id, disabled, nothing configured yet. */
    public static ArenaSettings blank(String id) {
        return new ArenaSettings(id, ArenaIds.defaultDisplayName(id), false, "", null, null, -1, -1, -1);
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public boolean enabled() {
        return enabled;
    }

    public String world() {
        return world;
    }

    public ArenaPoint center() {
        return center;
    }

    public ArenaPoint waitingLobby() {
        return waitingLobby;
    }

    public int minPlayers() {
        return minPlayers;
    }

    public int maxPlayers() {
        return maxPlayers;
    }

    public int radius() {
        return radius;
    }

    /** True when the world used by the centrepoint is the configured world. */
    public String effectiveWorld() {
        if (world != null && !world.isBlank()) {
            return world;
        }
        return center == null ? "" : center.world();
    }

    public ArenaSettings withDisplayName(String value) {
        return new ArenaSettings(id, value, enabled, world, center, waitingLobby, minPlayers, maxPlayers, radius);
    }

    public ArenaSettings withEnabled(boolean value) {
        return new ArenaSettings(id, displayName, value, world, center, waitingLobby, minPlayers, maxPlayers, radius);
    }

    public ArenaSettings withWorld(String value) {
        return new ArenaSettings(id, displayName, enabled, value, center, waitingLobby, minPlayers, maxPlayers, radius);
    }

    public ArenaSettings withCenter(ArenaPoint value) {
        String world = value != null && !value.world().isBlank() ? value.world() : this.world;
        return new ArenaSettings(id, displayName, enabled, world, value, waitingLobby, minPlayers, maxPlayers, radius);
    }

    public ArenaSettings withWaitingLobby(ArenaPoint value) {
        return new ArenaSettings(id, displayName, enabled, world, center, value, minPlayers, maxPlayers, radius);
    }

    public ArenaSettings withMinPlayers(int value) {
        return new ArenaSettings(id, displayName, enabled, world, center, waitingLobby, value, maxPlayers, radius);
    }

    public ArenaSettings withMaxPlayers(int value) {
        return new ArenaSettings(id, displayName, enabled, world, center, waitingLobby, minPlayers, value, radius);
    }

    public ArenaSettings withRadius(int value) {
        return new ArenaSettings(id, displayName, enabled, world, center, waitingLobby, minPlayers, maxPlayers, value);
    }

    /** The world the arena actually needs loaded ({@code null} when nothing is configured). */
    public String requiredWorld() {
        String effective = effectiveWorld();
        return effective == null || effective.isBlank() ? null : effective;
    }

    @Override
    public String toString() {
        return "ArenaSettings{" + id + " name=" + displayName + " enabled=" + enabled
                + " world=" + world + " center=" + center + " lobby=" + waitingLobby
                + " min=" + minPlayers + " max=" + maxPlayers + " radius=" + radius + "}";
    }
}
