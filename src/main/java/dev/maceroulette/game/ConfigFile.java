package dev.maceroulette.game;

import dev.maceroulette.config.BukkitConfigSource;
import dev.maceroulette.core.ConfigSource;
import dev.maceroulette.core.ItemConfig;
import dev.maceroulette.core.ItemLayout;
import dev.maceroulette.core.ItemSpec;
import dev.maceroulette.core.ScoreboardConfig;
import dev.maceroulette.core.ScoreboardDefaults;
import dev.maceroulette.core.ScoreboardTemplate;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * File mechanics for the auxiliary configuration files ({@code items.yml}, {@code scoreboards.yml}).
 *
 * <p>The schema and the validation live in the Bukkit-free {@link ItemConfig} and
 * {@link ScoreboardConfig}; this class only reads and writes YAML and implements the additive
 * migration rule: a key the file does not contain is appended with its shipped default, a key the owner
 * has changed is never rewritten, and a file that cannot be parsed leaves the previous (or default)
 * configuration in place with a clear console error.</p>
 */
public final class ConfigFile {

    private final File folder;
    private final Logger logger;

    public ConfigFile(File folder, Logger logger) {
        this.folder = folder;
        this.logger = logger;
    }

    public File file(String name) {
        return new File(folder, name);
    }

    // ------------------------------------------------------------------ items

    public ItemConfig loadItems() {
        File file = file("items.yml");
        YamlConfiguration yaml = readOrCreate(file, ItemDefaultsTree.items(), dev.maceroulette.core.ItemDefaults.header());
        if (yaml == null) {
            return ItemConfig.defaults();
        }
        ItemConfig config = ItemConfig.read(new BukkitConfigSource(yaml));
        for (String warning : config.warnings()) {
            logger.warning("[items] " + warning);
        }
        return config;
    }

    // ------------------------------------------------------------------ scoreboards

    public ScoreboardConfig loadScoreboards() {
        File file = file("scoreboards.yml");
        YamlConfiguration yaml = readOrCreate(file, ItemDefaultsTree.scoreboards(),
                ScoreboardDefaults.header());
        if (yaml == null) {
            return ScoreboardConfig.defaults();
        }
        ScoreboardConfig config = ScoreboardConfig.read(new BukkitConfigSource(yaml));
        for (String warning : config.warnings()) {
            logger.warning("[scoreboards] " + warning);
        }
        return config;
    }

    // ------------------------------------------------------------------ mechanics

    /**
     * Loads a YAML file, creating it from {@code defaults} when it does not exist.
     *
     * <p>When the file exists, every default path that is missing is added (a shallow recursive merge
     * that never overwrites a present value), so an upgraded jar gains the new options on an existing
     * installation without the administrator having to diff two files.</p>
     */
    YamlConfiguration readOrCreate(File file, Map<String, Object> defaults, List<String> header) {
        if (!file.isFile()) {
            YamlConfiguration created = new YamlConfiguration();
            apply(created, defaults);
            save(created, file, header);
            return created;
        }
        YamlConfiguration yaml;
        try {
            yaml = YamlConfiguration.loadConfiguration(file);
        } catch (RuntimeException ex) {
            logger.severe("[" + baseName(file) + "] Could not parse " + file.getName() + ": "
                    + ex.getMessage() + " - the shipped defaults are used until the file is fixed.");
            YamlConfiguration fallback = new YamlConfiguration();
            apply(fallback, defaults);
            return fallback;
        }
        int added = mergeDefaults(yaml, defaults, "");
        if (added > 0) {
            save(yaml, file, header);
            logger.info("[" + baseName(file) + "] Added " + added + " new option(s) to " + file.getName()
                    + " (existing values were kept).");
        }
        return yaml;
    }

    /** Recursively adds missing keys. Returns how many leaves were added. */
    static int mergeDefaults(ConfigurationSection target, Map<String, Object> defaults, String prefix) {
        int added = 0;
        for (Map.Entry<String, Object> entry : defaults.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) map;
                ConfigurationSection section = target.getConfigurationSection(entry.getKey());
                if (section == null) {
                    section = target.createSection(entry.getKey());
                }
                added += mergeDefaults(section, child, path);
            } else if (!target.isSet(entry.getKey())) {
                target.set(entry.getKey(), value);
                added++;
            }
        }
        return added;
    }

    private static void apply(ConfigurationSection target, Map<String, Object> defaults) {
        mergeDefaults(target, defaults, "");
    }

    private void save(YamlConfiguration yaml, File file, List<String> header) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                logger.warning("[" + baseName(file) + "] Could not create " + parent);
                return;
            }
            if (header != null && !header.isEmpty()) {
                yaml.options().setHeader(new ArrayList<>(header));
            }
            yaml.save(file);
        } catch (IOException | RuntimeException ex) {
            logger.severe("[" + baseName(file) + "] Could not save " + file.getName() + ": "
                    + ex.getMessage());
        }
    }

    private static String baseName(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    /** Adapts a {@link YamlConfiguration} for the Bukkit-free loaders (shared with the tests). */
    public static ConfigSource source(ConfigurationSection section) {
        return new BukkitConfigSource((org.bukkit.configuration.file.FileConfiguration) section);
    }

    /** Defaults tree for {@code items.yml}, derived from {@link ItemConfig}'s shipped layouts. */
    public static final class ItemDefaultsTree {

        private ItemDefaultsTree() {
        }

        public static Map<String, Object> items() {
            Map<String, Object> root = new LinkedHashMap<>();
            for (ItemLayout layout : dev.maceroulette.core.ItemDefaults.all()) {
                Map<String, Object> section = new LinkedHashMap<>();
                for (ItemSpec spec : layout.all()) {
                    section.put(spec.id(), describe(spec));
                }
                root.put(layout.name(), section);
            }
            // A disabled placeholder documents the spectator teleport menu without enabling it.
            Map<String, Object> postMatchNotice = new LinkedHashMap<>();
            postMatchNotice.put("material", "PAPER");
            postMatchNotice.put("name", "&7This screen closes in &f%seconds%s");
            postMatchNotice.put("lore", List.of("&7Pick an option above."));
            postMatchNotice.put("slot", -1);
            postMatchNotice.put("enabled", false);
            root.putIfAbsent("notice", postMatchNotice);
            return root;
        }

        public static Map<String, Object> scoreboards() {
            Map<String, Object> root = new LinkedHashMap<>();
            Map<String, Object> wrapper = new LinkedHashMap<>();
            for (ScoreboardTemplate template : ScoreboardDefaults.all()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("enabled", template.enabled());
                entry.put("title", template.title());
                entry.put("lines", template.lines());
                wrapper.put(template.state(), entry);
            }
            root.put("scoreboards", wrapper);
            return root;
        }

        private static Map<String, Object> describe(ItemSpec spec) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("material", spec.material());
            item.put("name", spec.name());
            item.put("lore", spec.lore());
            item.put("slot", spec.slot());
            item.put("amount", spec.amount());
            item.put("action", spec.action());
            if (!spec.command().isBlank()) {
                item.put("command", spec.command());
            }
            if (spec.customModelData() != null) {
                item.put("custom-model-data", spec.customModelData());
            }
            item.put("glowing", spec.glowing());
            item.put("enabled", spec.enabled());
            if (spec.requiresPermission()) {
                item.put("permissions", spec.permissions());
            }
            return item;
        }
    }
}
