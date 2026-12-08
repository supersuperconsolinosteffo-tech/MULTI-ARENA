package dev.maceroulette.core;

/** Block coordinate (immutable, hashable, ordering-independent). */
public record BlockPos(int x, int y, int z) {

    public long key() {
        return key(x, y, z);
    }

    /**
     * Static form of {@link #key()}: the same packing for any coordinates, so a journal entry that is
     * not a {@code BlockPos} (or has not been created yet) can be keyed consistently.
     */
    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }
}
