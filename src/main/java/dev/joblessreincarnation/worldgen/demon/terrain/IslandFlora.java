package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.block.DemonTrees;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Column;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Region;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.RandomSupport;

/** Deterministic land decoration. The reservation function must be a pure absolute-column query. */
public final class IslandFlora {
    private static final Direction[] BEARINGS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int GROUP_REACH = 15;
    private final IslandTerrain terrain;
    private final BiPredicate<Integer, Integer> reserved;
    private final long seed;
    private final DemonAtlas.Point wake, village, pass;
    private final double passX, passZ;

    public IslandFlora(DemonAtlas atlas, IslandTerrain terrain, BiPredicate<Integer, Integer> reserved) {
        this.terrain = terrain;
        this.reserved = java.util.Objects.requireNonNull(reserved);
        var island = terrain.island();
        seed = mix(atlas.seed() ^ 0x4d4d32b61e280085L ^ ((long) island.col() << 32) ^ (island.row() & 0xffffffffL));
        if (island.story()) {
            wake = atlas.marks().getFirst();
            village = atlas.marks().get(1);
            pass = atlas.marks().get(4);
            var previous = atlas.marks().get(3);
            double dx = pass.x() - previous.x(), dz = pass.z() - previous.z();
            double length = Math.sqrt(dx * dx + dz * dz);
            passX = dx / length;
            passZ = dz / length;
        } else {
            wake = village = pass = null;
            passX = passZ = 0;
        }
    }

    private static long mix(long value) { return RandomSupport.mixStafford13(value); }

    private long draw(int x, int z, long domain) {
        return mix(seed ^ domain ^ ((long) x << 32) ^ (z & 0xffffffffL));
    }

    private boolean clear(int x, int z, Column c) {
        if (c.sea() || c.blend() < 1 || c.trail() || c.salt()) return false;
        if (wake != null) {
            if (Math.abs(x - wake.x()) <= 25 && Math.abs(z - wake.z()) <= 25) return false;
            if (Math.abs(x - village.x()) <= 110 && Math.abs(z - village.z()) <= 96) return false;
            // Leave the approach and its widening sight line to the next chapter open.
            double dx = x - pass.x(), dz = z - pass.z();
            double along = dx * passX + dz * passZ;
            if (along >= -20 && along <= 220 && Math.abs(dz * passX - dx * passZ) <= 11 + .35 * Math.max(0, along))
                return false;
        }
        return !reserved.test(x, z);
    }

    /** Evaluate only a candidate's small footprint plus one clear column, never a neighbouring chunk. */
    private Site site(int x, int z, int reach, int tolerance) {
        Column centre = terrain.sample(x, z);
        if (!clear(x, z, centre) || centre.region() == Region.COAST) return null;
        int span = 2 * reach + 1;
        int[] floors = new int[span * span];
        for (int dz = -reach - 1; dz <= reach + 1; dz++) {
            for (int dx = -reach - 1; dx <= reach + 1; dx++) {
                Column c = dx == 0 && dz == 0 ? centre : terrain.sample(x + dx, z + dz);
                if (!clear(x + dx, z + dz, c)) return null;
                if (Math.abs(dx) > reach || Math.abs(dz) > reach) continue;
                if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1 && Math.abs(c.ground() - centre.ground()) > tolerance)
                    return null;
                floors[(dz + reach) * span + dx + reach] = c.ground();
            }
        }
        return new Site(new BlockPos(x, centre.ground() + 1, z), reach, floors);
    }

    private record Site(BlockPos root, int reach, int[] floors) {
        int ground(BlockPos p) {
            return floors[(p.getZ() - root.getZ() + reach) * (2 * reach + 1) + p.getX() - root.getX() + reach];
        }
    }

    public void place(ProtoChunk chunk) {
        if (chunk instanceof ImposterProtoChunk || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return;
        scatter(chunk.getPos(), new Sink() {
            @Override public boolean accepts(BlockPos pos, boolean foot) {
                if (chunk.isOutsideBuildHeight(pos) || !chunk.getBlockState(pos).isAir()) return false;
                if (!foot) return true;
                var support = pos.below();
                return chunk.getBlockState(support).isFaceSturdy(chunk, support, Direction.UP);
            }

            @Override public void put(BlockPos pos, BlockState state, boolean foot) {
                chunk.setBlockState(pos, state, false);
            }

            @Override public boolean supports(BlockPos pos, String id) {
                BlockState floor = chunk.getBlockState(pos.below());
                if (id.equals("rockfilm_lichen")) return true;
                if (floor.is(DemonBlocks.get("dry_red_earth")) || floor.is(DemonBlocks.get("cracked_red_earth"))
                        || floor.is(DemonBlocks.get("windblown_sand")) || floor.is(DemonBlocks.get("coarse_red_sand"))) return true;
                if (id.equals("hookthorn_bush")) return floor.is(DemonBlocks.get("ochre_shale")) || floor.is(DemonBlocks.get("gravel_wash_stone"));
                return id.equals("salt_whisker") && (floor.is(DemonBlocks.get("dry_salt_crust"))
                        || floor.is(DemonBlocks.get("halite_stone")) || floor.is(DemonBlocks.get("gravel_wash_stone")));
            }
        });
    }

    @FunctionalInterface
    interface Sink {
        default boolean accepts(BlockPos pos, boolean foot) { return true; }
        default boolean supports(BlockPos pos, String id) { return true; }
        void put(BlockPos pos, BlockState state, boolean foot);
    }

    /** The 64-block lattice is chunk-aligned. Centres stay 16 in from the rim,
     * satellites offset by at most 11 and span two more. Tree anchors have a
     * five-block inset and stay within their half, so no neighbouring key is needed. */
    void scatter(ChunkPos chunk, Sink sink) {
        int x0 = chunk.getMinBlockX(), z0 = chunk.getMinBlockZ();
        var island = terrain.island();
        if (island.distanceSquared(x0, z0, x0 + 15, z0 + 15) > (long) island.radius() * island.radius()) return;
        int bx = x0 & ~63, bz = z0 & ~63;
        long cell = draw(bx, bz, 0x8346fdf6ffb14697L);
        int cx = bx + 16 + (int) ((cell >>> 9) & 31);
        int cz = bz + 16 + (int) ((cell >>> 16) & 31);
        boolean cluster = (cell & 255) < (island.story() ? 154 : 175);
        if (cluster && touches(cx, cz, GROUP_REACH, x0, z0)) {
            rock(cx, cz, mix(cell + 1), false, x0, z0, sink);
            int sign = (cell & (1L << 22)) != 0 ? 1 : -1;
            int along = 8 + (int) ((cell >>> 25) & 3);
            int across = 2 + (int) ((cell >>> 29) & 3);
            boolean diagonal = (cell & (1L << 32)) != 0;
            int dx = diagonal ? along : across, dz = diagonal ? across : along;
            rock(cx + dx, cz + sign * dz, mix(cell + 2), true, x0, z0, sink);
            if ((cell >>> 34 & 3) == 0)
                rock(cx - dx + 1, cz - sign * dz, mix(cell + 3), true, x0, z0, sink);
        }

        // One candidate in each 32x64 half. Reject close pairs independently of generation order.
        for (int half = 0; half < 2; half++) {
            long tree = mix(cell ^ (0x722823596470bdc7L + half));
            if ((tree & 255) >= (island.story() ? 126 : 114)) continue;
            int x = bx + half * 32 + 5 + (int) ((tree >>> 8) % 22);
            int z = bz + 5 + (int) ((tree >>> 17) % 54);
            if (!touches(x, z, DemonTrees.WINDBENT_RADIUS, x0, z0)) continue;
            if (cluster && Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= GROUP_REACH + 5) continue;
            Region r = terrain.sample(x, z).region();
            boolean wind = r == Region.MESA || r == Region.BADLANDS;
            if (r == Region.COAST || r == Region.BLACKRIDGE && (tree & 512) == 0) continue;
            Site site = site(x, z, wind ? DemonTrees.WINDBENT_RADIUS : DemonTrees.STONEBARK_RADIUS, 1);
            if (site == null) continue;
            // Exposed windbents on one island lean with the same prevailing wind.
            int facing = wind ? (int) (seed & 3) : stonebarkBearing(site, tree);
            if (facing < 0) continue;
            emit(site, DemonTrees.plan(site.root, wind, (tree & ~3L) | facing), true, x0, z0, sink);
        }
        scree(x0, z0, sink);
        scatterPlants(x0, z0, sink);
    }

    // The stonebark's second foot extends sideways. Prefer a level contour over a hanging root.
    private static int stonebarkBearing(Site site, long tree) {
        for (int turn = 0; turn < 4; turn++) {
            int index = ((int) tree + turn) & 3;
            Direction side = (tree & 16) == 0 ? BEARINGS[index].getClockWise() : BEARINGS[index].getCounterClockWise();
            if (site.ground(site.root.relative(side)) == site.root.getY() - 1) return index;
        }
        return -1;
    }

    private static boolean touches(int x, int z, int r, int x0, int z0) {
        return x + r >= x0 && x - r <= x0 + 15 && z + r >= z0 && z - r <= z0 + 15;
    }

    private static void emit(Site site, Map<BlockPos, BlockState> shape, boolean tree, int x0, int z0, Sink sink) {
        // Project the entire object against the same terrain in every slice before committing it.
        for (BlockPos pos : shape.keySet()) {
            int floor = site.ground(pos);
            if (pos.getY() <= floor || (tree && pos.getY() == site.root.getY() && floor != pos.getY() - 1)) return;
            if (touches(pos.getX(), pos.getZ(), 0, x0, z0) && !sink.accepts(pos, pos.getY() == floor + 1)) return;
        }
        for (var e : shape.entrySet()) {
            BlockPos p = e.getKey();
            if (touches(p.getX(), p.getZ(), 0, x0, z0)) sink.put(p, e.getValue(), p.getY() == site.ground(p) + 1);
        }
    }

    private void rock(int x, int z, long key, boolean satellite, int x0, int z0, Sink sink) {
        int reach = satellite ? 2 : 4;
        if (!touches(x, z, reach, x0, z0)) return;
        Site site = site(x, z, reach, 2);
        if (site == null) return;
        int height = satellite ? 4 + (int) ((key >>> 9) % 5) : 9 + (int) ((key >>> 9) % 12);
        var dir = BEARINGS[(int) key & 3];
        var cross = (key & 4) == 0 ? dir.getClockWise() : dir.getCounterClockWise();
        var shape = new LinkedHashMap<BlockPos, BlockState>();
        var rock = DemonBlocks.get("branched_monolith").defaultBlockState();
        var shale = DemonBlocks.get("ochre_shale").defaultBlockState();
        var chalk = DemonBlocks.get("chalkstone").defaultBlockState();
        int fork = Math.max(4, height * 2 / 5 + (int) (key >>> 18 & 1));
        int seam = height / 4;
        // A broad, eroded foot, one steep leeward fin and a much lower windward talus.
        // Every column starts on the actual bank. Only one face retains a broken dipping seam.
        for (int a = -reach; a <= reach; a++) {
            for (int b = -2; b <= 2; b++) {
                int rough = (int) (mix(key + 23 * a + b) & 3);
                int radius = Math.abs(a) + Math.abs(b);
                int tip;
                if (radius == 0) tip = height - 1;
                else if (a == -1 && b == 0) tip = (height - 1) * 4 / 5 + rough / 2;
                else if (a == 0 && b == -1) tip = height * 2 / 3;
                else if (a == 1 && b == 0) tip = fork - 1;
                else if (radius == 1) tip = height / 3 + rough / 2;
                else if (radius == 2) tip = height / 4 + (a < 0 ? 1 : 0) - rough / 2;
                else if (!satellite && radius == 3 && rough != 0) tip = rough - 2;
                else continue;
                BlockPos column = site.root.relative(dir, a).relative(cross, b);
                int base = site.ground(column) + 1 - site.root.getY();
                if (base < -3 || base > 3 || tip < base) continue;
                for (int y = base; y <= tip; y++) {
                    BlockState material = y < 1 + rough / 2 && radius > 0 ? shale : rock;
                    if (!satellite && b == -1 && Math.abs(a) <= 1 && y == seam - a && y > base
                            && (key & 32) != 0) material = chalk;
                    shape.put(column.above(y), material);
                }
            }
        }
        if (!satellite) {
            // Skew the two heels independently. Leave air between each finger and the central fin.
            int length = 3 + (int) (key >>> 23 & 1);
            arm(shape, site.root.above(fork), dir, length, Math.min(height - fork - 3, height / 4 + 1), rock);
            if (height >= 12 && (key & 64) != 0)
                arm(shape, site.root.above(fork + 2), cross, 3, 1 + (int) (key >>> 21 & 1), rock);
        }
        emit(site, shape, false, x0, z0, sink);
    }

    private static void arm(Map<BlockPos, BlockState> shape, BlockPos elbow, Direction d, int length,
                            int lift, BlockState rock) {
        var horizontal = rock.setValue(RotatedPillarBlock.AXIS, d.getAxis());
        for (int n = 1; n <= length; n++) {
            var step = elbow.relative(d, n);
            if (n <= 2) shape.put(step, horizontal);
            if (n >= 2) shape.put(step.above(), horizontal);
        }
        BlockPos tip = elbow.relative(d, length).above();
        for (int n = 1; n <= lift; n++) shape.put(tip.above(n), rock);
    }

    /** A short lip at an existing step, with a lower broken toe. Always inside the current slice. */
    private void scree(int x0, int z0, Sink sink) {
        long key = draw(x0, z0, 0x57caa04d1c66aef7L);
        if ((key & 7) > 2) return;
        int x = x0 + 4 + (int) (key >>> 8 & 7), z = z0 + 4 + (int) (key >>> 13 & 7);
        Column c = terrain.sample(x, z);
        if (!clear(x, z, c) || c.region() == Region.COAST) return;
        Direction uphill = null;
        for (int i = 0; i < 4; i++) {
            Direction d = BEARINGS[(i + (int) (key >>> 17)) & 3];
            int nx = x + d.getStepX(), nz = z + d.getStepZ();
            Column next = terrain.sample(nx, nz);
            if (!clear(nx, nz, next)) return;
            if (next.ground() > c.ground()) uphill = d;
        }
        if (uphill == null) return;
        var tangent = (key & 128) == 0 ? uphill.getClockWise() : uphill.getCounterClockWise();
        String id = switch (c.region()) {
            case BLACKRIDGE -> "charcoal_basalt";
            case CANYON -> (key & 16) == 0 ? "stagnant_violetstone" : "gravel_wash_stone";
            default -> "ochre_shale";
        };
        var lip = DemonBlocks.get(id).defaultBlockState();
        var toe = DemonBlocks.get("gravel_wash_stone").defaultBlockState();
        int length = 1 + (int) ((key >>> 24) % 3);
        for (int a = -1; a <= length; a++) {
            int offset = a >= 2 ? 1 : 0;
            int px = x + tangent.getStepX() * a - uphill.getStepX() * offset;
            int pz = z + tangent.getStepZ() * a - uphill.getStepZ() * offset;
            Column bed = terrain.sample(px, pz);
            if (!clear(px, pz, bed) || Math.abs(bed.ground() - c.ground()) > 1) continue;
            if (a != 0 && !clearRim(px, pz)) continue;
            var foot = new BlockPos(px, bed.ground() + 1, pz);
            if (!sink.accepts(foot, true)) continue;
            sink.put(foot, a == length ? toe : lip, true);
            if (a == 0 && (key & 32) != 0 && sink.accepts(foot.above(), false))
                sink.put(foot.above(), lip, false);
        }
    }

    private boolean clearRim(int x, int z) {
        for (Direction d : BEARINGS) {
            int u = x + d.getStepX(), v = z + d.getStepZ();
            if (!clear(u, v, terrain.sample(u, v))) return false;
        }
        return true;
    }

    private void scatterPlants(int x0, int z0, Sink sink) {
        // Broken drifts in the lee, separated by mostly bare ground. One hash per patch.
        for (int bz = z0; bz < z0 + 16; bz += 8) {
            for (int bx = x0; bx < x0 + 16; bx += 8) {
                long patch = draw(bx, bz, 0x36a93bc567aad1d3L);
                if ((patch & 7) < 3) continue;
                int cx = bx + 2 + (int) (patch >>> 8 & 3), cz = bz + 2 + (int) (patch >>> 13 & 3);
                boolean alongX = (patch & 32) == 0;
                for (int a = -2; a <= 2; a++) {
                    for (int b = -1; b <= 1; b++) {
                        long h = mix(patch + a * 7 + b + 18);
                        if ((h & 255) >= 82 - 18 * Math.abs(a) - 29 * Math.abs(b)) continue;
                        int x = cx + (alongX ? a : b), z = cz + (alongX ? b : a);
                        Column c = terrain.sample(x, z);
                        if (!clear(x, z, c)) continue;
                        String id = switch (c.region()) {
                            case COAST -> "salt_whisker";
                            case CANYON, BLACKRIDGE -> (patch & 2048) == 0 ? "rockfilm_lichen" : "hookthorn_bush";
                            case MESA, BADLANDS -> (patch & 3072) == 0 ? "hookthorn_bush" : "withered_tuft";
                        };
                        var pos = new BlockPos(x, c.ground() + 1, z);
                        if (!sink.accepts(pos, true) || !sink.supports(pos, id)) continue;
                        var state = DemonBlocks.get(id).defaultBlockState();
                        if (id.equals("rockfilm_lichen"))
                            state = state.setValue(MultifaceBlock.getFaceProperty(Direction.DOWN), true);
                        sink.put(pos, state, true);
                    }
                }
            }
        }
    }
}
