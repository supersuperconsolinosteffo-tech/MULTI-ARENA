package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaPlan;
import dev.maceroulette.core.ArenaPoint;
import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.BlockRole;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.PlannedBlock;
import dev.maceroulette.core.SpawnPoint;
import dev.maceroulette.core.Vec2;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * The physical circle of one arena: generation, shrinking, restoration and the geometric queries the
 * rest of the match needs (spawn ring, bounds, "is this inside the arena").
 *
 * <p>This used to be the global {@code ArenaManager}, which is exactly what made a second match
 * impossible: one journal, one "built" flag, one centre. Every arena now owns its own instance, its
 * own {@link BlockJournal} file ({@code journals/<arena>.yml}) and its own radius, so building,
 * shrinking or restoring one arena can never touch another one - even when both use the same
 * Minecraft world.</p>
 */
public final class ArenaPlatform {

    private final MaceRoulettePlugin plugin;
    private final String arenaId;
    private final Map<BlockRole, BlockData> roleData = new EnumMap<>(BlockRole.class);
    private BlockJournal journal;
    private boolean built;
    private double currentRadius;

    public ArenaPlatform(MaceRoulettePlugin plugin, String arenaId) {
        this.plugin = plugin;
        this.arenaId = arenaId;
    }

    private ConfigModel config() {
        return plugin.config();
    }

    // ------------------------------------------------------------------ definition

    /** The centre this platform works around (comes from the arena definition). */
    private ArenaPoint center() {
        return plugin.arenas().definition(arenaId)
                .map(definition -> definition.center())
                .orElse(null);
    }

    private String worldName() {
        ArenaPoint center = center();
        return center == null ? null : center.world();
    }

    public World world() {
        String name = worldName();
        return name == null ? null : plugin.getServer().getWorld(name);
    }

    public Vec2 flatCenter() {
        ArenaPoint center = center();
        return center == null ? new Vec2(0, 0) : new Vec2(center.x(), center.z());
    }

    /** Y of the walkable floor layer (the centre's block Y). */
    public int floorY() {
        ArenaPoint center = center();
        return center == null ? 0 : (int) Math.floor(center.y());
    }

    /** The configured difficulty/material palette (shared, read-only, from config.yml). */
    private void buildPalette() {
        roleData.clear();
        ConfigModel cfg = config();
        put(BlockRole.FLOOR_PRIMARY, cfg.matPrimary, Material.QUARTZ_BLOCK);
        put(BlockRole.FLOOR_SECONDARY, cfg.matSecondary, Material.SMOOTH_QUARTZ);
        put(BlockRole.RING_MARKER, cfg.matRing, Material.LIGHT_BLUE_CONCRETE);
        put(BlockRole.CENTER_INLAY, cfg.matCenter, Material.AMETHYST_BLOCK);
        put(BlockRole.CENTER_CORE, cfg.matCore, Material.SEA_LANTERN);
        put(BlockRole.RIM, cfg.matRim, Material.POLISHED_BLACKSTONE);
        put(BlockRole.UNDERSIDE, cfg.matUnderside, Material.SMOOTH_STONE);
    }

    private void put(BlockRole role, String name, Material fallback) {
        Material material = Material.matchMaterial(name == null ? "" : name);
        if (material == null || !material.isBlock()) {
            material = fallback;
        }
        roleData.put(role, material.createBlockData());
    }

    /** Loads the journal of this arena and restores anything a previous run left behind. */
    public void prepare() {
        buildPalette();
        journal = BlockJournal.load(fileFor(arenaId), plugin.getLogger());
        if (!journal.isEmpty()) {
            plugin.getLogger().warning("[arena:" + arenaId + "] Found " + journal.size()
                    + " un-restored block(s) from a previous run - restoring them now.");
            int restored = journal.restore();
            plugin.getLogger().info("[arena:" + arenaId + "] Restored " + restored + " block(s).");
            journal.save();
        }
        built = false;
        currentRadius = 0;
    }

    /** Journals live next to the arena definitions, one file per arena. */
    public static File fileFor(String arenaId) {
        return new File(new File(dev.maceroulette.MaceRoulettePlugin.dataFolder(),
                "journals"), arenaId + ".yml");
    }

    // ------------------------------------------------------------------ locations

    public Location centerLocation() {
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null) {
            return null;
        }
        return new Location(world, center.x(), floorY() + 1.0, center.z(), 0.0f, 0.0f);
    }

    /** The arena's own pre-game waiting spawn. */
    public Location waitingLobbyLocation() {
        ArenaPoint spawn = plugin.arenas().definition(arenaId)
                .map(definition -> definition.waitingLobby())
                .orElse(null);
        if (spawn == null) {
            return centerLocation();
        }
        World world = plugin.getServer().getWorld(spawn.world());
        if (world == null) {
            return null;
        }
        return new Location(world, spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch());
    }

    /** Location of the decorative mace floating above the exact center. */
    public Location displayLocation() {
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null) {
            return null;
        }
        return new Location(world, center.x(), floorY() + 2.6, center.z(), 0.0f, 0.0f);
    }

    /** Safe observation point above the arena used for eliminated players. */
    public Location spectatorLocation() {
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null) {
            return null;
        }
        return new Location(world, center.x(), floorY() + 12.0, center.z(), 0.0f, 60.0f);
    }

    public boolean isBuilt() {
        return built;
    }

    public double currentRadius() {
        return built ? currentRadius : plugin.arenas().definition(arenaId)
                .map(definition -> (double) definition.radius())
                .orElse(config().startingRadius);
    }

    // ------------------------------------------------------------------ generation

    /** Builds (or rebuilds) the platform at the given radius. */
    public boolean build(double radius) {
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null) {
            return false;
        }
        buildPalette();
        if (journal == null) {
            journal = BlockJournal.load(fileFor(arenaId), plugin.getLogger());
        }
        ConfigModel cfg = config();
        int floorY = floorY();
        List<PlannedBlock> platform = ArenaPlan.buildPlatform(center.x(), center.z(), radius, floorY,
                cfg.ringEvery, cfg.floorThickness);
        for (PlannedBlock planned : platform) {
            Block block = world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z());
            journal.record(block);
            BlockData data = roleData.get(planned.role());
            if (data != null && !block.getBlockData().matches(data)) {
                block.setBlockData(data, false);
            }
        }
        clearAbove(world, center, radius, floorY);
        journal.save();
        built = true;
        currentRadius = radius;
        plugin.getLogger().info("[arena:" + arenaId + "] Built circular arena (radius " + radius
                + ", " + platform.size() + " blocks) at " + center);
        return true;
    }

    private void clearAbove(World world, ArenaPoint center, double radius, int floorY) {
        int height = config().clearAboveHeight;
        if (height <= 0) {
            return;
        }
        int minX = (int) Math.floor(center.x() - radius);
        int maxX = (int) Math.ceil(center.x() + radius);
        int minZ = (int) Math.floor(center.z() - radius);
        int maxZ = (int) Math.ceil(center.z() + radius);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!CircleGeometry.inside(x + 0.5, z + 0.5, center.x(), center.z(), radius)) {
                    continue;
                }
                for (int y = floorY + 1; y <= floorY + height; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir()) {
                        continue;
                    }
                    journal.record(block);
                    block.setBlockData(Material.AIR.createBlockData(), false);
                }
            }
        }
    }

    /** Shrinks the arena, removing only the annulus between the old and the new radius. */
    public boolean shrink(double newRadius) {
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null || !built) {
            return false;
        }
        ConfigModel cfg = config();
        double effective = Math.max(cfg.minRadius, Math.min(newRadius, currentRadius));
        if (effective >= currentRadius - 1.0E-4) {
            return false;
        }
        List<BlockPos> removal = ArenaPlan.shrinkRemoval(center.x(), center.z(), currentRadius,
                effective, floorY(), cfg.floorThickness);
        for (BlockPos pos : removal) {
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            journal.record(block);
            if (!block.getType().isAir()) {
                block.setBlockData(Material.AIR.createBlockData(), false);
            }
        }
        for (PlannedBlock planned : ArenaPlan.rimRing(center.x(), center.z(), effective, floorY())) {
            Block block = world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z());
            journal.record(block);
            BlockData data = roleData.get(BlockRole.RIM);
            if (data != null) {
                block.setBlockData(data, false);
            }
        }
        journal.save();
        currentRadius = effective;
        plugin.getLogger().info("[arena:" + arenaId + "] Shrunk to radius " + effective + " ("
                + removal.size() + " blocks removed)");
        return true;
    }

    /** Restores the world to exactly the state before this arena was generated. */
    public boolean restore() {
        if (journal == null) {
            journal = BlockJournal.load(fileFor(arenaId), plugin.getLogger());
        }
        if (journal.isEmpty()) {
            built = false;
            currentRadius = 0;
            return false;
        }
        int restored = journal.restore();
        journal.save();
        built = false;
        currentRadius = 0;
        plugin.getLogger().info("[arena:" + arenaId + "] Restored " + restored
                + " block(s) to the original world state.");
        return true;
    }

    /** Number of blocks this arena's journal still owns (diagnostics). */
    public int journalSize() {
        return journal == null ? 0 : journal.size();
    }

    /** Number of blocks that the next shrink would remove (used for diagnostics). */
    public int plannedRemovalSize(double newRadius) {
        ArenaPoint center = center();
        if (center == null) {
            return 0;
        }
        return ArenaPlan.shrinkRemoval(center.x(), center.z(), currentRadius, newRadius,
                floorY(), config().floorThickness).size();
    }

    // ------------------------------------------------------------------ queries

    public boolean isInsideArena(Location location) {
        ArenaPoint center = center();
        if (location == null || location.getWorld() == null || center == null) {
            return false;
        }
        if (!location.getWorld().getName().equalsIgnoreCase(center.world())) {
            return false;
        }
        return CircleGeometry.inside(location.getX(), location.getZ(), center.x(), center.z(),
                currentRadius() + 0.75);
    }

    /** True when the given location is inside the arena footprint but above/below the platform. */
    public boolean isInsideArenaColumns(Location location) {
        ArenaPoint center = center();
        if (location == null || location.getWorld() == null || center == null) {
            return false;
        }
        if (!location.getWorld().getName().equalsIgnoreCase(center.world())) {
            return false;
        }
        if (Math.abs(location.getY() - floorY()) > 40) {
            return false;
        }
        return CircleGeometry.inside(location.getX(), location.getZ(), center.x(), center.z(),
                currentRadius() + 6.0);
    }

    public boolean isBelowVoidThreshold(Location location) {
        return location != null && location.getY() < floorY() - 8.0;
    }

    /** Horizontal distance from the arena centre, or {@link Double#MAX_VALUE} on another world. */
    public double distanceFromCenter(Location location) {
        ArenaPoint center = center();
        if (location == null || location.getWorld() == null || center == null
                || !location.getWorld().getName().equalsIgnoreCase(center.world())) {
            return Double.MAX_VALUE;
        }
        return CircleGeometry.distance(new Vec2(location.getX(), location.getZ()),
                new Vec2(center.x(), center.z()));
    }

    /** Evenly distributed spawn locations for {@code count} players. */
    public List<Location> spawnLocations(int count, double radiusForRound) {
        List<Location> out = new ArrayList<>();
        World world = world();
        ArenaPoint center = center();
        if (world == null || center == null) {
            return out;
        }
        double spawnRadius = config().spawnRadiusFor(radiusForRound);
        List<SpawnPoint> points = CircleGeometry.spawnLayout(count, flatCenter(), spawnRadius);
        for (SpawnPoint point : points) {
            out.add(new Location(world, point.x(), floorY() + 1.0, point.z(), point.yaw(), 0.0f));
        }
        return out;
    }

    /** A randomised round formation converted to world locations. */
    public CircleGeometry.Formation formation(List<UUID> playerIds, double radiusForRound,
                                              java.util.Random random) {
        double spawnRadius = config().spawnRadiusFor(radiusForRound);
        return CircleGeometry.formation(playerIds.size(), flatCenter(), spawnRadius, playerIds, random);
    }

    /** The world location of one slot of a formation. */
    public Location locationOf(CircleGeometry.Formation formation, int slotIndex) {
        if (formation == null || slotIndex < 0 || slotIndex >= formation.slots().size()) {
            return null;
        }
        SpawnPoint point = formation.slots().get(slotIndex);
        World world = world();
        if (world == null) {
            return null;
        }
        return new Location(world, point.x(), floorY() + 1.0, point.z(), point.yaw(), 0.0f);
    }

    /** The world location of {@code player} in this formation, or {@code null}. */
    public Location locationOf(CircleGeometry.Formation formation, UUID player) {
        if (formation == null || player == null) {
            return null;
        }
        int index = formation.playerOrder().indexOf(player);
        return index < 0 ? null : locationOf(formation, index);
    }

    /** Mirror location (horizontal reflection through the arena center). */
    public Location mirrorOf(Location location) {
        ArenaPoint center = center();
        if (location == null || center == null) {
            return null;
        }
        Vec2 mirrored = CircleGeometry.mirror(new Vec2(location.getX(), location.getZ()),
                new Vec2(center.x(), center.z()));
        Location out = location.clone();
        out.setX(mirrored.x());
        out.setZ(mirrored.z());
        out.setYaw(CircleGeometry.mirrorYaw(location.getYaw()));
        out.setPitch(CircleGeometry.mirrorPitch(location.getPitch()));
        return out;
    }

    /** Keeps a player inside the playable area after a shrink. */
    public Location clampInsideArena(Location location, double margin) {
        if (location == null) {
            return null;
        }
        Vec2 clamped = CircleGeometry.clampInside(new Vec2(location.getX(), location.getZ()),
                flatCenter(), Math.max(1.0, currentRadius() - 0.2), margin);
        Location out = location.clone();
        out.setX(clamped.x());
        out.setZ(clamped.z());
        return out;
    }

    public String arenaId() {
        return arenaId;
    }
}
