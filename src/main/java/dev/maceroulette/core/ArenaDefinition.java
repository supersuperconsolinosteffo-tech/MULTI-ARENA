package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A persistent arena definition resolved against the global defaults from {@code config.yml}.
 *
 * <p>This is the pure, testable half of "is this arena usable?": it answers which radius, player
 * limits and world apply (per-arena override first, global default second) and it produces every
 * reason the arena cannot be enabled. The Bukkit half ({@code dev.maceroulette.game.Arena}) only
 * adds the checks that need a live server (is the world loaded, can the platform be built).</p>
 */
public final class ArenaDefinition {

    /** Preferred radius bounds (the geometry itself supports more, see {@link CircleGeometry}). */
    public static final int MIN_RADIUS = 4;
    public static final int MAX_RADIUS = 64;
    public static final int MIN_PLAYERS_LIMIT = 2;
    public static final int MAX_PLAYERS_LIMIT = 8;

    private final ArenaSettings settings;
    private final int defaultMinPlayers;
    private final int defaultMaxPlayers;
    private final int defaultRadius;

    public ArenaDefinition(ArenaSettings settings, int defaultMinPlayers, int defaultMaxPlayers,
                           int defaultRadius) {
        this.settings = settings;
        this.defaultMinPlayers = defaultMinPlayers;
        this.defaultMaxPlayers = defaultMaxPlayers;
        this.defaultRadius = defaultRadius;
    }

    public ArenaSettings settings() {
        return settings;
    }

    public String id() {
        return settings.id();
    }

    public String displayName() {
        return settings.displayName();
    }

    /** Effective minimum: the per-arena override or the global default, clamped to the game's limits. */
    public int minPlayers() {
        int raw = settings.minPlayers() > 0 ? settings.minPlayers() : defaultMinPlayers;
        return Math.max(MIN_PLAYERS_LIMIT, Math.min(MAX_PLAYERS_LIMIT, raw));
    }

    /** Effective maximum: the per-arena override or the global default. */
    public int maxPlayers() {
        int raw = settings.maxPlayers() > 0 ? settings.maxPlayers() : defaultMaxPlayers;
        return Math.max(MIN_PLAYERS_LIMIT, Math.min(MAX_PLAYERS_LIMIT, raw));
    }

    /** Effective starting radius: the per-arena override or the global default. */
    public int radius() {
        int raw = settings.radius() > 0 ? settings.radius() : defaultRadius;
        return Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, raw));
    }

    public String world() {
        return settings.effectiveWorld();
    }

    public ArenaPoint center() {
        return settings.center();
    }

    public ArenaPoint waitingLobby() {
        return settings.waitingLobby();
    }

    public boolean enabled() {
        return settings.enabled();
    }

    /**
     * Everything that prevents this arena from being enabled, in the order an administrator should
     * fix it. An empty list means the definition itself is complete and sane; the server layer still
     * has to verify that the world is loaded and the platform can be generated.
     */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        String idProblem = ArenaIds.problem(settings.id());
        if (idProblem != null) {
            problems.add("invalid id: " + idProblem);
        }
        if (world() == null || world().isBlank()) {
            problems.add("no world configured");
        }
        if (center() == null || !center().isComplete()) {
            problems.add("center location is not configured");
        }
        if (waitingLobby() == null || !waitingLobby().isComplete()) {
            problems.add("waiting lobby location is not configured");
        }
        if (minPlayers() > maxPlayers()) {
            problems.add("min-players (" + minPlayers() + ") is greater than max-players (" + maxPlayers() + ")");
        }
        if (settings.radius() > 0 && (settings.radius() < MIN_RADIUS || settings.radius() > MAX_RADIUS)) {
            problems.add("radius " + settings.radius() + " is outside " + MIN_RADIUS + ".." + MAX_RADIUS);
        }
        if (center() != null && waitingLobby() != null
                && !center().world().equalsIgnoreCase(waitingLobby().world())) {
            problems.add("center and waiting lobby are in different worlds");
        }
        return problems;
    }

    /** True when this definition is complete (the world may still be missing on the server). */
    public boolean isComplete() {
        return problems().isEmpty();
    }

    /** Two circles overlap; used for the "arenas must not share space" validation. */
    public static boolean overlaps(ArenaDefinition a, ArenaDefinition b, double margin) {
        if (a.center() == null || b.center() == null) {
            return false;
        }
        if (!a.center().world().equalsIgnoreCase(b.center().world())) {
            return false;
        }
        double distance = a.center().horizontalDistance(b.center());
        double radii = a.radius() + b.radius() + Math.max(0.0, margin);
        return distance < radii;
    }

    /**
     * Geometry conflicts between two definitions.
     *
     * <p>Two arenas in the same world may exist side by side as long as their footprints (the combat
     * circle plus the configured safety margin) do not overlap - a shared world is explicitly
     * supported, but two matches must never share blocks.</p>
     */
    public static List<String> conflicts(ArenaDefinition a, ArenaDefinition b, double margin) {
        List<String> conflicts = new ArrayList<>();
        if (a.id().equalsIgnoreCase(b.id())) {
            return conflicts;
        }
        if (overlaps(a, b, margin)) {
            conflicts.add(String.format(Locale.ROOT,
                    "arenas '%s' and '%s' overlap (%.1f blocks apart, radii %d + %d)",
                    a.id(), b.id(), a.center().horizontalDistance(b.center()), a.radius(), b.radius()));
        }
        if (a.center() != null && b.center() != null && a.center().sameBlock(b.center())) {
            conflicts.add("arenas '" + a.id() + "' and '" + b.id() + "' share the same center");
        }
        if (a.waitingLobby() != null && b.waitingLobby() != null
                && a.waitingLobby().sameBlock(b.waitingLobby())
                && a.center() != null && b.center() != null
                && a.center().world().equalsIgnoreCase(b.center().world())) {
            conflicts.add("arenas '" + a.id() + "' and '" + b.id() + "' share the same waiting lobby");
        }
        return conflicts;
    }

    @Override
    public String toString() {
        return "ArenaDefinition{" + id() + " min=" + minPlayers() + " max=" + maxPlayers()
                + " radius=" + radius() + " world=" + world() + " problems=" + problems() + "}";
    }
}
