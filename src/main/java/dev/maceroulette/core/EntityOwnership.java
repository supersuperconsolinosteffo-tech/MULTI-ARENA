package dev.maceroulette.core;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * "Which arena does this entity belong to?" - the ownership half of cross-arena isolation.
 *
 * <p>Damage, explosions, projectiles, wind charges and entity interactions never trust the acting
 * player alone: the source and the target of an interaction both have to belong to the same arena.
 * This registry is the authoritative answer, filled by the entity-spawning code paths (clone
 * hitboxes, mannequins, the decorative mace) and by the projectile tracking in the listener.</p>
 *
 * <p>It is generic on purpose: it stores {@code <E>} so the pure part stays free of Bukkit types and
 * can be tested with plain objects, while production code instantiates it with {@code UUID}.</p>
 */
public final class EntityOwnership<E> {

    private static final int MAX_ENTRIES = 4096;

    private final Map<E, String> owners = new LinkedHashMap<>();
    private final Map<String, Integer> counts = new HashMap<>();

    /** Registers (or re-registers) an entity as belonging to an arena. */
    public void claim(E entity, String arenaId) {
        if (entity == null) {
            return;
        }
        String key = ArenaIds.normalise(arenaId);
        String previous = owners.put(entity, key);
        if (previous != null) {
            decrement(previous);
        }
        counts.merge(key, 1, Integer::sum);
        trim();
    }

    /** Forgets an entity (despawn, removal, cleanup). */
    public void release(E entity) {
        if (entity == null) {
            return;
        }
        String previous = owners.remove(entity);
        if (previous != null) {
            decrement(previous);
        }
    }

    /** Arena that owns the entity, or {@link Optional#empty()} when it is unowned. */
    public Optional<String> ownerOf(E entity) {
        if (entity == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(owners.get(entity));
    }

    /** True when the entity belongs to exactly this arena. */
    public boolean belongsTo(E entity, String arenaId) {
        String owner = entity == null ? null : owners.get(entity);
        return owner != null && owner.equals(ArenaIds.normalise(arenaId));
    }

    /** True when the entity belongs to an arena and that arena is not {@code arenaId}. */
    public boolean belongsToOtherArena(E entity, String arenaId) {
        String owner = entity == null ? null : owners.get(entity);
        return owner != null && !owner.equals(ArenaIds.normalise(arenaId));
    }

    /** Number of entities currently owned by the arena (diagnostics and leak checks). */
    public int countOf(String arenaId) {
        return counts.getOrDefault(ArenaIds.normalise(arenaId), 0);
    }

    /** Forgets everything an arena owns (arena reset, deletion, shutdown). */
    public int releaseAll(String arenaId) {
        String key = ArenaIds.normalise(arenaId);
        int before = owners.size();
        owners.values().removeIf(key::equals);
        int removed = before - owners.size();
        counts.remove(key);
        if (removed > 0) {
            recount();
        }
        return removed;
    }

    public void clear() {
        owners.clear();
        counts.clear();
    }

    public int size() {
        return owners.size();
    }

    /** A snapshot of the known owners, for a {@code /mr list} style diagnostic. */
    public Map<E, String> snapshot() {
        return Map.copyOf(owners);
    }

    private void decrement(String arenaId) {
        counts.computeIfPresent(arenaId, (key, value) -> value <= 1 ? null : value - 1);
    }

    /** Recomputes the per-arena counters from the owner map (cheap, only on bulk removal). */
    private void recount() {
        counts.clear();
        for (String arena : owners.values()) {
            counts.merge(arena, 1, Integer::sum);
        }
    }

    /** Keeps the map bounded if a spawn path ever fails to release an entity. */
    private void trim() {
        if (owners.size() <= MAX_ENTRIES) {
            return;
        }
        while (owners.size() > MAX_ENTRIES) {
            E eldest = owners.keySet().iterator().next();
            release(eldest);
        }
        recount();
    }

    /**
     * Static helper used by the Bukkit listeners for object identities they cannot type: a
     * projectile's shooter or the owner of an armour stand. Kept here so the rule ("same arena")
     * exists once, not in every handler.
     */
    public static <T> Optional<String> ownerOfIdentity(EntityOwnership<String> byIdentity, T entity,
                                                       java.util.function.Function<T, String> keyOf) {
        if (entity == null) {
            return Optional.empty();
        }
        String key = keyOf.apply(entity);
        return key == null ? Optional.empty() : byIdentity.ownerOf(key);
    }

    /** Removes ownership entries whose entity is no longer valid. */
    public int prune(java.util.function.Predicate<E> stillValid) {
        int before = owners.size();
        owners.keySet().removeIf(entity -> !stillValid.test(entity));
        int removed = before - owners.size();
        if (removed > 0) {
            recount();
        }
        return removed;
    }

    /** Convenience for diagnostics: ids of every arena with at least one owned entity. */
    public Collection<String> ownedArenas() {
        return counts.keySet();
    }

    /**
     * Reflection-free identity helper: a stable key for an object that has a UUID accessor. Used for
     * Bukkit entities so the registry stores {@code String} keys and never leaks entity references
     * across arenas.
     */
    public static String identityOf(Object entity) {
        if (entity == null) {
            return null;
        }
        try {
            Method method = entity.getClass().getMethod("getUniqueId");
            Object value = method.invoke(entity);
            return value == null ? null : value.toString();
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return null;
        }
    }

    /** Identity key of a {@link UUID}-bearing object, or {@code null}. */
    public static String identityOf(UUID uuid) {
        return uuid == null ? null : uuid.toString();
    }
}
