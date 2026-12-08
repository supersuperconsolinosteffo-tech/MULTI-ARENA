package dev.maceroulette.core;

/**
 * Placeholder substitution shared by the Bukkit-free configuration models.
 *
 * <p>Both the classic {@code {name}} form and the {@code %name%} form are supported so the shipped
 * default files can use either style and an administrator never has to guess which one a given file
 * expects.</p>
 */
public final class Messages0 {

    private Messages0() {
    }

    public static String apply(String template, String... pairs) {
        if (template == null) {
            return "";
        }
        String out = template;
        if (pairs == null) {
            return out;
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String name = pairs[i];
            if (name == null || name.isEmpty()) {
                continue;
            }
            String value = pairs[i + 1] == null ? "" : pairs[i + 1];
            out = out.replace("{" + name + "}", value).replace("%" + name + "%", value);
        }
        return out;
    }
}
