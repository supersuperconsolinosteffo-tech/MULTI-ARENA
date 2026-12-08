package dev.maceroulette.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The single rule for arena identifiers.
 *
 * <p>Ids are the key of every arena in the registry, in {@code arenas.yml} and in the player index,
 * so they have to be normalised in exactly one place. Ids are lower-case, start with a letter or a
 * digit and may contain letters, digits, {@code -} and {@code _}. Anything else is refused instead
 * of being silently rewritten into something the administrator did not type.</p>
 */
public final class ArenaIds {

    /** Longest accepted identifier (keeps command output and file keys readable). */
    public static final int MAX_LENGTH = 32;

    private static final Pattern VALID = Pattern.compile("^[a-z0-9][a-z0-9_-]*$");

    private ArenaIds() {
    }

    /** Trimmed, lower-cased form of a raw argument ({@code null} becomes an empty string). */
    public static String normalise(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** True when the raw value (after normalisation) is an acceptable arena identifier. */
    public static boolean isValid(String raw) {
        String id = normalise(raw);
        return !id.isEmpty() && id.length() <= MAX_LENGTH && VALID.matcher(id).matches();
    }

    /** Human readable reason a raw identifier is refused, or {@code null} when it is valid. */
    public static String problem(String raw) {
        String id = normalise(raw);
        if (id.isEmpty()) {
            return "an arena id must not be empty";
        }
        if (id.length() > MAX_LENGTH) {
            return "an arena id must be at most " + MAX_LENGTH + " characters";
        }
        if (!VALID.matcher(id).matches()) {
            return "an arena id may only contain a-z, 0-9, '-' and '_' and must start with a letter or digit";
        }
        return null;
    }

    /** Default display name for an id: {@code arena1} becomes {@code Arena1}. */
    public static String defaultDisplayName(String id) {
        String normalised = normalise(id);
        if (normalised.isEmpty()) {
            return "Arena";
        }
        return Character.toUpperCase(normalised.charAt(0)) + normalised.substring(1);
    }
}
