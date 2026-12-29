package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

/**
 * The closed gate at P4 and the broken skyline behind it. Coordinates are absolute,
 * including Y, with the last natural solid preserved in every column. A plan is never
 * evidence that a chunk actually generated the landmark.
 */
public final class RikarisuLayout {
    public static final int GATE = 1, KEEP = 2;
    private static final int LIMIT = 120; // P4 to keep 94, furthest corner <= 26
    private static final Map<DemonAtlas, RikarisuLayout> PLANS =
            Collections.synchronizedMap(new WeakHashMap<>());

    public record Run(int lo, int hi, String id, @Nullable Direction facing) {}
    public record Column(int x, int z, int ground, List<Run> runs, int site) {
        public Column { runs = List.copyOf(runs); }
    }

    private final BlockPos pass, gate, keep, threshold;
    private final int xx, xz, zx, zz;
    private final List<Column> columns;
    private final Map<Long,List<Column>> chunks;

    /** No world, chunk, sampler or weak key retained by a completed plan. */
    public static RikarisuLayout plan(DemonAtlas atlas) {
        return PLANS.computeIfAbsent(atlas, RikarisuLayout::new);
    }

    public static boolean near(DemonAtlas atlas, ChunkPos pos) {
        if (!atlas.hasRoom()) return false;
        var p = atlas.marks().get(4);
        return Math.abs(16L * pos.x + 7.5 - p.x()) <= LIMIT + 7.5
                && Math.abs(16L * pos.z + 7.5 - p.z()) <= LIMIT + 7.5;
    }

    /** Reserve the two rock shoulders. The existing vista exclusion already covers
     * the keep, the road and the sentries. No need to prepare a building for flora. */
    static boolean shoulder(DemonAtlas atlas, int x, int z) {
        var p = atlas.marks().get(4);
        int dx = x - p.x(), dz = z - p.z();
        if (Math.abs(dx) > 90 || Math.abs(dz) > 90) return false;
        var c = atlas.marks().get(3);
        double a = p.x() - c.x(), b = p.z() - c.z(), length = Math.sqrt(a*a + b*b);
        double forward = (dx*a + dz*b) / length;
        return forward >= 3 && forward <= 52 && Math.abs(dz*a - dx*b) <= 73*length;
    }

    private RikarisuLayout(DemonAtlas atlas) {
        var terrain = new IslandTerrain(atlas, atlas.main());
        var c = atlas.marks().get(3);
        var p = atlas.marks().get(4);
        pass = feet(terrain, p.x(), p.z());
        double dx = p.x() - c.x(), dz = p.z() - c.z(), length = Math.hypot(dx, dz);
        double east = dx / length, south = dz / length;
        // Snap the masonry to the nearest cardinal face, keeping the tall tower on
        // the same side of the breach. Only the rock and the sight line follow the true chord.
        boolean alongZ = Math.abs(dz) >= Math.abs(dx);
        zx = alongZ ? 0 : (dx < 0 ? -1 : 1);
        zz = alongZ ? (dz < 0 ? -1 : 1) : 0;
        xx = alongZ ? (dx < 0 ? -1 : 1) : 0;
        xz = alongZ ? 0 : (dz < 0 ? -1 : 1);
        gate = project(terrain, east, south, 27);
        keep = project(terrain, east, south, 94);
        int sill = gate.getY();
        for (int x = -5; x <= 5; x++) {
            var base = offset(gate, x, 0);
            sill = Math.max(sill, terrain.sample(base.getX(), base.getZ()).ground() + 1);
        }
        threshold = new BlockPos(gate.getX(), sill, gate.getZ());
        columns = new RikarisuMasonry(this, terrain, atlas.seed(), east, south).build();
        var grouped = new HashMap<Long,List<Column>>();
        for (var col : columns) {
            long key = ChunkPos.asLong(col.x >> 4, col.z >> 4);
            grouped.computeIfAbsent(key, unused -> new ArrayList<>()).add(col);
        }
        grouped.replaceAll((pos, list) -> List.copyOf(list));
        chunks = Map.copyOf(grouped);
    }

    private static BlockPos feet(IslandTerrain terrain, int x, int z) {
        return new BlockPos(x, terrain.sample(x,z).ground() + 1, z);
    }

    private BlockPos project(IslandTerrain terrain, double east, double south, int distance) {
        return feet(terrain, pass.getX() + (int)Math.round(east * distance),
                pass.getZ() + (int)Math.round(south * distance));
    }

    BlockPos offset(BlockPos origin, int x, int z) {
        return origin.offset(xx*x + zx*z, 0, xz*x + zz*z);
    }

    Direction facing() { return Direction.fromDelta(-zx, 0, -zz); }

    public BlockPos pass() { return pass; }
    public BlockPos gate() { return gate; }
    public BlockPos keep() { return keep; }
    public BlockPos threshold() { return threshold; }
    public BlockPos atDoor(int x, int z) { return offset(threshold, x, z); }
    @Nullable Column columnAt(int x, int z) {
        var part = chunks.get(ChunkPos.asLong(x >> 4, z >> 4));
        if (part != null) for (var col : part) if (col.x==x && col.z==z) return col;
        return null;
    }
    public List<Column> columns() { return columns; }
    public List<Column> columns(ChunkPos chunk) { return chunks.getOrDefault(chunk.toLong(), List.of()); }
}
