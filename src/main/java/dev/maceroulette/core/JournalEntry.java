package dev.maceroulette.core;

/**
 * One remembered block: where it is and what it looked like before the plugin changed it.
 *
 * <p>Stored as the {@code BlockData} string ({@code minecraft:quartz_block} plus its properties) so a
 * restore reproduces the exact original block, not just its material.</p>
 */
public record JournalEntry(String world, int x, int y, int z, String data) {

    public JournalEntry {
        world = world == null ? "" : world;
        data = data == null ? "minecraft:air" : data;
    }

    /** Stable key for one block in one world (independent of restore order). */
    public long key() {
        return BlockPos.key(x, y, z) ^ ((long) world.hashCode() << 20);
    }

    /** Column key: the x/z column, used for the "same column, different y" ordering. */
    public long columnKey() {
        return BlockPos.key(x, 0, z) ^ ((long) world.hashCode() << 20);
    }

    /** Serialised form written to the journal file: {@code world;x;y;z;data}. */
    public String toLine() {
        return world + ";" + x + ";" + y + ";" + z + ";" + data;
    }

    /** Parses {@link #toLine()}; returns {@code null} for a malformed line. */
    public static JournalEntry parse(String line) {
        if (line == null) {
            return null;
        }
        String[] parts = line.split(";", 5);
        if (parts.length != 5 || parts[0].isBlank()) {
            return null;
        }
        try {
            return new JournalEntry(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3]), parts[4]);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @Override
    public String toString() {
        return world + " " + x + "/" + y + "/" + z + " = " + data;
    }
}
