package dev.maceroulette.game;

import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.JournalCore;
import dev.maceroulette.core.JournalEntry;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Records the original state of every block <em>one arena</em> modifies so the world can be restored
 * exactly - nothing outside the managed arena is ever touched, and a crash between "build" and
 * "reset" is recovered on the next start because the journal is persisted.
 *
 * <p>Every arena owns its own journal file ({@code plugins/MaceRoulette/journals/<arena>.yml}) and its
 * own {@link JournalCore}. That is the block-level isolation guarantee: two arenas - even in the same
 * world - restore exactly the blocks they changed themselves, in reverse modification order, and a
 * reset of one arena cannot restore (or wipe) a block of another.</p>
 */
public final class BlockJournal {

    private static final String HEADER = "# MaceRoulette block journal - one file per arena. Delete only after restoring.";
    private static final int FORMAT = 2;

    private final File file;
    private final Logger logger;
    private final JournalCore core = new JournalCore();

    public BlockJournal(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** Memorises the current state of a block (only the first time it is touched). */
    public void record(Block block) {
        if (block == null || block.getWorld() == null) {
            return;
        }
        BlockPos pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        core.record(new JournalEntry(block.getWorld().getName(), pos.x(), pos.y(), pos.z(),
                block.getBlockData().getAsString()));
    }

    public int size() {
        return core.size();
    }

    public boolean isEmpty() {
        return core.isEmpty();
    }

    public boolean isDirty() {
        return core.isDirty();
    }

    public void markSaved() {
        core.markSaved();
    }

    public File file() {
        return file;
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> list = core.toLines();
        yaml.set("format", FORMAT);
        yaml.set("count", list.size());
        yaml.set("blocks", list);
        yaml.options().setHeader(List.of(HEADER));
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                logger.warning("[journal] Could not create directory " + parent);
            }
            yaml.save(file);
            core.markSaved();
        } catch (IOException | RuntimeException ex) {
            logger.severe("[journal] Could not save " + file.getName() + ": " + ex.getMessage());
        }
    }

    /** Loads a persisted journal (used to recover from an unclean shutdown). */
    public static BlockJournal load(File file, Logger logger) {
        BlockJournal journal = new BlockJournal(file, logger);
        if (!file.isFile()) {
            return journal;
        }
        YamlConfiguration yaml;
        try {
            yaml = YamlConfiguration.loadConfiguration(file);
        } catch (RuntimeException ex) {
            logger.severe("[journal] Could not read " + file.getName() + ": " + ex.getMessage());
            return journal;
        }
        JournalCore.Result parsed = JournalCore.parse(yaml.getStringList("blocks"));
        if (parsed.skipped() > 0) {
            logger.warning("[journal] Skipped " + parsed.skipped() + " malformed entr(ies) in "
                    + file.getName());
        }
        journal.core.load(parsed.entries());
        return journal;
    }

    /**
     * Restores every recorded block, newest modification first.
     *
     * @return number of blocks restored
     */
    public int restore() {
        int restored = 0;
        for (JournalEntry entry : core.restoreOrder()) {
            World world = Bukkit.getWorld(entry.world());
            if (world == null) {
                logger.warning("[journal] World '" + entry.world() + "' is not loaded - cannot restore "
                        + entry.x() + "," + entry.y() + "," + entry.z());
                continue;
            }
            if (!world.isChunkLoaded(entry.x() >> 4, entry.z() >> 4)) {
                world.loadChunk(entry.x() >> 4, entry.z() >> 4, false);
            }
            try {
                Block block = world.getBlockAt(entry.x(), entry.y(), entry.z());
                BlockData data = Bukkit.createBlockData(entry.data());
                block.setBlockData(data, false);
                restored++;
            } catch (IllegalArgumentException ex) {
                logger.warning("[journal] Invalid stored block data '" + entry.data() + "': "
                        + ex.getMessage());
            }
        }
        core.clear();
        return restored;
    }

    public void clear() {
        core.clear();
    }

    /** Entries currently journaled, in record order (tests and diagnostics). */
    public List<JournalEntry> entries() {
        return new ArrayList<>(core.entries());
    }
}
