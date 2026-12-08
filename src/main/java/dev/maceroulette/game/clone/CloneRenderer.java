package dev.maceroulette.game.clone;

import dev.maceroulette.core.Audience;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Strategy used to display a mirrored clone. Two implementations exist:
 * a packet based fake player (best visual quality, uses the real skin) and an
 * armor-stand mannequin fallback for environments where packets are unavailable.
 *
 * <p>A renderer never decides who may see a clone. Every instance is bound to exactly one arena and
 * resolves its recipients through {@link #audience()}, which is the arena's own player list; a renderer
 * is never allowed to fall back to "all online players".</p>
 */
public interface CloneRenderer {

    /** Stable identifier used in logs and /maceroulette info. */
    String name();

    /**
     * The only players that may receive anything for the clones of this renderer: the members of the
     * arena that owns it. Recomputed on demand so a player who left stops receiving clone packets.
     */
    Audience audience();

    /** Creates the visual representation for the given player. */
    void spawn(Player owner);

    /** Moves/rotates the clone to the mirrored location. Called on a fixed tick interval. */
    void update(Player owner, Location mirrored);

    /** Removes the clone and every entity/packet it owns. */
    void remove(Player owner);

    /**
     * Removes every clone this renderer owns, including clones of players who already left.
     * Used on match cleanup and plugin disable so no visual can survive the match.
     */
    default void removeAll() { }

    /**
     * Plays the arm-swing animation on the clone.
     *
     * <p>Purely cosmetic: this must never feed back into gameplay (no damage, no hit detection, no
     * attempt accounting). Renderers that cannot animate a body simply do nothing.</p>
     */
    default void animateSwing(Player owner) { }

    /**
     * True when the visual body is itself a valid {@code clone_hitbox} entity, so the clone manager
     * does not need to spawn a second invisible hitbox on top of it.
     */
    default boolean providesHitbox() {
        return false;
    }

    /** True when this renderer successfully created at least one clone. */
    boolean isActive();

    /** Human readable diagnostics for /maceroulette info. */
    String status();
}
