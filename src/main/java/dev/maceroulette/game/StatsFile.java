package dev.maceroulette.game;

import dev.maceroulette.core.StatsStore;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Persists the statistics in {@code plugins/MaceRoulette/stats.yml}.
 *
 * <p>The file is a YAML list of records rather than a Bukkit-serialised object, because the plain text
 * format survives a partial write, a manual edit and a version upgrade. Saving writes through a
 * temporary file and then moves it into place, so a crash during the save cannot truncate the real file
 * and lose every player's history.</p>
 */
public final class StatsFile {

    private final File file;
    private final Logger logger;

    public StatsFile(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    public File file() {
        return file;
    }

    /** Reads the store; a broken file yields an empty store plus warnings, never an exception. */
    public StatsStore load() {
        StatsStore store = new StatsStore();
        if (!file.isFile()) {
            return store;
        }
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            List<String> lines = yaml.getStringList("players");
            String version = yaml.getString("format", "1");
            if (!String.valueOf(StatsStore.FORMAT_VERSION).equals(version)) {
                logger.info("[stats] Reading format " + version + " (this build writes "
                        + StatsStore.FORMAT_VERSION + ").");
            }
            store.load(lines);
        } catch (RuntimeException ex) {
            logger.severe("[stats] Could not read " + file.getName() + ": " + ex.getMessage()
                    + " - starting with empty statistics (the file is left untouched).");
            return new StatsStore();
        }
        for (String warning : store.warnings()) {
            logger.warning("[stats] " + warning);
        }
        return store;
    }

    /** Writes the store atomically. Returns false when the write failed (logged). */
    public boolean save(StatsStore store) {
        if (store == null) {
            return false;
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                logger.warning("[stats] Could not create " + parent);
                return false;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("format", StatsStore.FORMAT_VERSION);
            yaml.set("players", new ArrayList<>(store.toLines()));
            yaml.options().setHeader(new ArrayList<>(StatsStore.header()));
            File temp = new File(file.getParentFile(), file.getName() + ".tmp");
            yaml.save(temp);
            // Replace in one step: the previous content stays readable until the new file is complete.
            Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | RuntimeException ex) {
            logger.severe("[stats] Could not save " + file.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    /** Writes the bundled header even when there is no data, so the file is discoverable. */
    public void ensureExists() {
        if (file.isFile()) {
            return;
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            List<String> lines = new ArrayList<>(StatsStore.header());
            lines.add("format: " + StatsStore.FORMAT_VERSION);
            lines.add("players: []");
            Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            logger.warning("[stats] Could not create " + file.getName() + ": " + ex.getMessage());
        }
    }
}
