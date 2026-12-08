package dev.maceroulette.game;

import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.ArenaSettings;
import dev.maceroulette.core.ArenaStore;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Reads and writes {@code plugins/MaceRoulette/arenas.yml}.
 *
 * <p>Only the file mechanics live here: {@link ArenaStore} owns the schema and the validation, so the
 * same parsing rules are exercised by the headless tests. A malformed file never stops the plugin -
 * the readable arenas are loaded, the rest is reported and nothing is deleted.</p>
 */
public final class ArenaStoreFile {

    private final File file;
    private final Logger logger;

    public ArenaStoreFile(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    public File file() {
        return file;
    }

    public boolean exists() {
        return file.isFile();
    }

    /** Parses the file. A missing file yields an empty result (no warnings). */
    public ArenaStore.LoadResult load() {
        if (!file.isFile()) {
            return new ArenaStore.LoadResult(List.of(), null, ArenaStore.SCHEMA_VERSION, List.of());
        }
        YamlConfiguration yaml;
        try {
            yaml = YamlConfiguration.loadConfiguration(file);
        } catch (RuntimeException ex) {
            logger.severe("[arenas] Could not parse " + file.getName() + ": " + ex.getMessage()
                    + " - no arena is loaded from it until it is fixed.");
            return new ArenaStore.LoadResult(List.of(), null, 0,
                    List.of("unreadable arenas.yml: " + ex.getMessage()));
        }
        ArenaStore.LoadResult result = ArenaStore.read(new YamlSource(yaml));
        for (String warning : result.warnings()) {
            logger.warning("[arenas] " + warning);
        }
        return result;
    }

    /**
     * Writes the given arenas and the main lobby.
     *
     * @param mainLobby        the configured main lobby, or {@code null}
     * @param fallbackLobby    used only when {@code mainLobby} is not configured and no arena exists
     *                         (keeps the classic lobby location from config.yml visible in the file)
     */
    public boolean save(Collection<ArenaSettings> arenas, ArenaPoint mainLobby, ArenaPoint fallbackLobby) {
        Map<String, Object> tree = ArenaStore.toTree(arenas, mainLobby, fallbackLobby);
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            for (Map.Entry<String, Object> entry : tree.entrySet()) {
                yaml.set(entry.getKey(), entry.getValue());
            }
            yaml.options().setHeader(new ArrayList<>(ArenaStore.header()));
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                logger.warning("[arenas] Could not create " + parent);
            }
            yaml.save(file);
            return true;
        } catch (IOException | RuntimeException ex) {
            logger.severe("[arenas] Could not save " + file.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    /** Adapts a Bukkit {@link YamlConfiguration} to the Bukkit-free {@link ArenaStore.Source}. */
    public static final class YamlSource implements ArenaStore.Source {

        private final ConfigurationSection root;

        public YamlSource(ConfigurationSection root) {
            this.root = root;
        }

        @Override
        public boolean isSet(String path) {
            return root.isSet(path);
        }

        @Override
        public String string(String path, String fallback) {
            String value = root.getString(path);
            return value == null ? fallback : value;
        }

        @Override
        public double number(String path, double fallback) {
            Object raw = root.get(path);
            if (raw instanceof Number number) {
                return number.doubleValue();
            }
            if (raw instanceof String text) {
                try {
                    return Double.parseDouble(text.trim());
                } catch (NumberFormatException ex) {
                    return fallback;
                }
            }
            return fallback;
        }

        @Override
        public int integer(String path, int fallback) {
            Object raw = root.get(path);
            if (raw instanceof Number number) {
                return number.intValue();
            }
            if (raw instanceof String text) {
                try {
                    return Integer.parseInt(text.trim());
                } catch (NumberFormatException ex) {
                    return fallback;
                }
            }
            return fallback;
        }

        @Override
        public boolean bool(String path, boolean fallback) {
            Object raw = root.get(path);
            if (raw instanceof Boolean value) {
                return value;
            }
            if (raw instanceof String text) {
                return Boolean.parseBoolean(text.trim());
            }
            return fallback;
        }

        @Override
        public List<String> keys(String path) {
            ConfigurationSection section = root.getConfigurationSection(path);
            return section == null ? List.of() : new ArrayList<>(section.getKeys(false));
        }
    }
}
