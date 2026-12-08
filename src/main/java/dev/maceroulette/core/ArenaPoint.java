package dev.maceroulette.core;

import java.util.Locale;

/**
 * A location without any Bukkit dependency, so arena definitions can be validated, serialised,
 * compared and tested headlessly. The Bukkit layer converts it to a {@code Location} once the
 * world is known to be loaded.
 */
public record ArenaPoint(String world, double x, double y, double z, float yaw, float pitch) {

    public ArenaPoint {
        world = world == null ? "" : world.trim();
    }

    public static ArenaPoint of(String world, double x, double y, double z) {
        return new ArenaPoint(world, x, y, z, 0.0f, 0.0f);
    }

    /** True when every coordinate is a finite number and a world name is present. */
    public boolean isComplete() {
        return world != null && !world.isBlank()
                && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Float.isFinite(yaw) && Float.isFinite(pitch);
    }

    /** Horizontal (x/z) distance to another point; {@link Double#MAX_VALUE} on different worlds. */
    public double horizontalDistance(ArenaPoint other) {
        if (other == null || !world.equalsIgnoreCase(other.world)) {
            return Double.MAX_VALUE;
        }
        double dx = x - other.x;
        double dz = z - other.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Same block position (ignores yaw/pitch). */
    public boolean sameBlock(ArenaPoint other) {
        return other != null
                && world.equalsIgnoreCase(other.world)
                && Math.abs(x - other.x) < 1.0E-6
                && Math.abs(y - other.y) < 1.0E-6
                && Math.abs(z - other.z) < 1.0E-6;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%s %.1f/%.1f/%.1f", world, x, y, z);
    }
}
