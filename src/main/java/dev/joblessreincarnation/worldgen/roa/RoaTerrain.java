package dev.joblessreincarnation.worldgen.roa;

import java.util.OptionalInt;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

/** Immutable geometry for one admitted V1 environment. Coordinates below measure the solid ground block. */
public final class RoaTerrain {
    private static final int TRANSITION = 144;
    private static final int MEADOW_MARGIN = TRANSITION / 2;
    private static final int SURFACE_DEPTH = 4;
    private static final int TREE_MARGIN = 14;
    private static final int VILLAGE_EXIT = 32;
    private static final double PAVING = 2.5;
    private record Cached(RoaEnvironment environment, RoaTerrain terrain) {}
    private static volatile Cached cached;
    private final BlockPos origin, fork;
    private final long seed;
    private final Leg[] legs;
    private final int minX, minZ, maxX, maxZ;

    private RoaTerrain(RoaEnvironment env) {
        var marks = env.landmarks();
        origin = marks.at("city_origin");
        fork = marks.at("village_fork");
        var west = marks.at("west_bend");
        var avenue = marks.at("avenue_bend");
        var gate = marks.at("west_gate");
        legs = new Leg[] {new Leg(fork, west), new Leg(west, avenue), new Leg(avenue, gate)};
        seed = marks.fingerprint();
        minX = RoaBuildStage.OUTER_AND_ROAD ? Math.min(origin.getX() - 125, Math.min(west.getX(), avenue.getX()) - 5) : origin.getX();
        minZ = origin.getZ() - (RoaBuildStage.OUTER_AND_ROAD ? 31 : 0);
        maxX = origin.getX() + (RoaBuildStage.OUTER_AND_ROAD ? 206 : 175);
        maxZ = RoaBuildStage.OUTER_AND_ROAD ? Math.max(origin.getZ() + 197, fork.getZ() + 5) : origin.getZ() + 143;
    }

    public static RoaTerrain of(RoaEnvironment environment) {
        var last = cached;
        if (last != null && last.environment == environment) return last.terrain;
        var terrain = new RoaTerrain(environment);
        cached = new Cached(environment, terrain);
        return terrain;
    }

    private static final class Leg {
        final BlockPos start, end;
        final int dx, dz;
        final double lengthSquared;

        Leg(BlockPos start, BlockPos end) {
            this.start = start;
            this.end = end;
            dx = end.getX() - start.getX();
            dz = end.getZ() - start.getZ();
            lengthSquared = (double)dx * dx + (double)dz * dz;
        }

        double progress(int x, int z) {
            return Math.clamp(((x - start.getX()) * (double)dx + (z - start.getZ()) * (double)dz) / lengthSquared, 0, 1);
        }

        double distance(int x, int z, double progress) {
            return Math.hypot(x - start.getX() - dx * progress, z - start.getZ() - dz * progress);
        }

        boolean near(int minX, int minZ, int maxX, int maxZ, int margin) {
            // V1's northern leg deviates at most 24 blocks along X. Use its exact X at this Z range
            // so a structure touching an unrelated column alongside the long road remains eligible.
            if (maxZ < Math.min(start.getZ(), end.getZ()) - margin || minZ > Math.max(start.getZ(), end.getZ()) + margin)
                return false;
            double x1 = start.getX(), x2 = end.getX();
            if (dz != 0) {
                x1 = start.getX() + dx * Math.clamp((minZ - margin - start.getZ()) / (double)dz, 0, 1);
                x2 = start.getX() + dx * Math.clamp((maxZ + margin - start.getZ()) / (double)dz, 0, 1);
            }
            return maxX >= Math.min(x1, x2) - margin && minX <= Math.max(x1, x2) + margin;
        }

        int ground(double t, boolean villageExit) {
            // The first 32 blocks share the established village foundation, including the fork.
            if (villageExit) t = Math.clamp((t * -dx - VILLAGE_EXIT) / (-dx - VILLAGE_EXIT), 0, 1);
            t = t * t * (3 - 2 * t);
            return start.getY() - 1 + (int)Math.round((end.getY() - start.getY()) * t);
        }
    }

    private static double intervalGap(int a, int b, int low, int high) {
        return Math.max(0, Math.max(low - b, a - high));
    }

    private static double rectGap(int x0, int z0, int x1, int z1, int left, int north, int right, int south) {
        return Math.hypot(intervalGap(x0, x1, left, right), intervalGap(z0, z1, north, south));
    }

    private double cityGap(int minX, int minZ, int maxX, int maxZ) {
        int x0 = minX - origin.getX(), z0 = minZ - origin.getZ();
        int x1 = maxX - origin.getX(), z1 = maxZ - origin.getZ();
        double city = rectGap(x0, z0, x1, z1, 0, 0, 175, 143);
        if (!RoaBuildStage.OUTER_AND_ROAD) return city;
        // 6f02a1193b96 has sparse tiles. Only the apron/ditch, west avenue (including its
        // fading ruts), and the southern knoll need the reference plain at relative Y3.
        double avenue = rectGap(x0, z0, x1, z1, -125, 77, -20, 97);
        double knoll = rectGap(x0, z0, x1, z1, 74, 176, 74, 176) - 21;
        return Math.min(city - 31, Math.min(avenue, knoll));
    }

    /** Only the city and its authored surroundings have a prescribed climate. */
    public boolean touchesMeadow(ChunkPos chunk) {
        return cityGap(chunk.getMinBlockX(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), chunk.getMaxBlockZ()) <= MEADOW_MARGIN;
    }

    public boolean meadowAt(int blockX, int blockY, int blockZ) {
        return blockY >= origin.getY() + 3 - 24 && cityGap(blockX, blockZ, blockX, blockZ) <= MEADOW_MARGIN;
    }

    private boolean near(int minX, int minZ, int maxX, int maxZ, int margin) {
        if (outside(minX, minZ, maxX, maxZ, margin)) return false;
        if (cityGap(minX, minZ, maxX, maxZ) <= margin) return true;
        if (RoaBuildStage.OUTER_AND_ROAD) for (var leg : legs)
            if (leg.near(minX, minZ, maxX, maxZ, margin + 5)) return true;
        return false;
    }

    private boolean outside(int x0, int z0, int x1, int z1, int margin) {
        return x1 < minX - margin || z1 < minZ - margin || x0 > maxX + margin || z0 > maxZ + margin;
    }

    public boolean touchesSurfaceStructure(BoundingBox box) {
        int low = Math.min(origin.getY(), Math.min(fork.getY(), legs[0].end.getY())) - 6;
        return box.maxY() >= low && near(box.minX(), box.minZ(), box.maxX(), box.maxZ(), 3);
    }

    public boolean blocksVegetation(int x, int z) {
        return near(x, z, x, z, TREE_MARGIN);
    }

    /** Decide for the entire village tree, including any canopy in the next chunk. */
    public boolean intersectsVillageExit(BoundingBox tree) {
        return RoaBuildStage.OUTER_AND_ROAD && tree.maxX() >= fork.getX() - VILLAGE_EXIT && tree.minX() <= fork.getX()
                && tree.maxZ() >= fork.getZ() - PAVING && tree.minZ() <= fork.getZ() + PAVING;
    }

    /** Tests a candidate's write volume, including writes crossing a chunk boundary. Caves and
     * ore wholly below the lowest authored layer are free to generate under foundations. */
    boolean intersectsAuthored(int x0, int y0, int z0, int x1, int y1, int z1) {
        if (outside(x0, z0, x1, z1, 0)) return false;
        if (y1 >= origin.getY() && y0 <= origin.getY() + 47 && x1 >= origin.getX() && x0 <= origin.getX() + 175
                && z1 >= origin.getZ() && z0 <= origin.getZ() + 143) return true;
        if (!RoaBuildStage.OUTER_AND_ROAD) return false;
        if (y1 >= origin.getY() && y0 <= origin.getY() + 12 && cityGap(x0, z0, x1, z1) <= 0) return true;
        for (var leg : legs) {
            int low = Math.min(leg.start.getY(), leg.end.getY()) - 4;
            int high = Math.max(leg.start.getY(), leg.end.getY()) + 4;
            if (y1 >= low && y0 <= high && leg.near(x0, z0, x1, z1, 5)) return true;
        }
        return false;
    }

    private boolean near(ChunkPos chunk, int margin) {
        return near(chunk.getMinBlockX(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), chunk.getMaxBlockZ(), margin);
    }

    /** Negative distance is inside a level shoulder or an authored template. All terrain beyond the
     * earthwork envelope keeps its native column. The seed still supplies that column, including caves. */
    public record Column(int grade, double distance, boolean road) {
        public boolean level() { return distance <= 0; }

        public int ground(int natural, int seaLevel) {
            if (level()) return grade;
            int allowance = (int)Math.round(distance * (.4 + .014 * distance));
            int target = Math.clamp(natural, grade - allowance, grade + allowance);
            // A lower grade in a customized preset gets a dry bank before meeting the exterior water.
            int deficit = Math.max(0, seaLevel - grade);
            if (deficit > 0 && distance < 2 * deficit + 5) {
                int bank = (int)Math.floor(Math.min(distance, 2 * deficit + 5 - distance));
                target = Math.max(target, grade + Math.min(deficit, bank));
            }
            return target;
        }

        public boolean dry(int seaLevel) { return distance <= Math.max(0, seaLevel - grade) + 2; }
    }

    public @Nullable Column column(int x, int z) {
        if (outside(x, z, x, z, TRANSITION)) return null;
        double best = cityGap(x, z, x, z);
        int grade = origin.getY() + 3;
        boolean paved = false;
        if (RoaBuildStage.OUTER_AND_ROAD) {
            for (int i = 0; i < legs.length; i++) {
                var leg = legs[i];
                if (!leg.near(x, z, x, z, TRANSITION + 5)) continue;
                double t = leg.progress(x, z), side = leg.distance(x, z, t);
                // At the village only the westbound track punches through the existing woodland.
                // The Rawls spur, tower, lights and crops continue to use their frozen terrain.
                if (i == 0 && x > fork.getX()) continue;
                boolean inVillage = i == 0 && x >= fork.getX() - VILLAGE_EXIT;
                double roadGap = side - (inVillage ? PAVING : 5);
                if (i == 0 && roadGap > Math.max(0, fork.getX() - VILLAGE_EXIT - x)) continue;
                if (roadGap < best) {
                    best = roadGap;
                    grade = leg.ground(t, i == 0);
                }
                if (side <= PAVING) paved = true;
            }
        }
        return best < TRANSITION ? new Column(grade, best, paved) : null;
    }

    /** Includes the supported shoulders for road furniture. Result is the integer feet coordinate. */
    public OptionalInt roadFeetY(int x, int z) {
        if (!RoaBuildStage.OUTER_AND_ROAD || cityGap(x, z, x, z) <= 0) return OptionalInt.empty();
        var sample = column(x, z);
        return sample != null && sample.level() ? OptionalInt.of(sample.grade() + 1) : OptionalInt.empty();
    }

    private BlockState paving(int x, int z) {
        int variation = Math.floorMod(Mth.getSeed(x, 19, z) ^ seed, 17);
        return (variation < 3 ? Blocks.COARSE_DIRT : variation == 3 ? Blocks.GRAVEL : Blocks.DIRT_PATH).defaultBlockState();
    }

    /** Shared by base-column queries and SURFACE. Returns the resulting solid ground height. */
    public static int shapeColumn(Column sample, BlockColumn column, int natural, int top, int min, int max,
            int seaLevel, BlockState stone) {
        int target = Math.clamp(sample.ground(natural, seaLevel), min + 1, max - 1);
        boolean dry = sample.dry(seaLevel);
        boolean wet = top > natural && !column.getBlock(natural + 1).getFluidState().isEmpty();
        if (!sample.level() && natural == target && !(dry && wet)) return target;
        // Capture before cutting or filling. Even a one-block move overlaps the old surface.
        BlockState[] cover = sample.level() ? null : slopeCover(column, natural, wet ? natural : top, min, stone);
        var fluid = wet && !dry ? column.getBlock(natural + 1).getFluidState().createLegacyBlock() : Blocks.AIR.defaultBlockState();
        // Cut upwards. Heightmaps then rescan the top just once, even for a deep hillside cut.
        for (int y = target + 1; y <= top; y++) column.setBlock(y, fluid);
        for (int y = Math.max(min + 1, natural + 1); y <= target - SURFACE_DEPTH; y++) column.setBlock(y, stone);
        support(column, target, min, stone);
        int base = target + 1 - SURFACE_DEPTH;
        if (cover != null) {
            for (int i = Math.max(0, min + 1 - base); i < cover.length && base + i < max; i++) {
                column.setBlock(base + i, cover[i]);
            }
        } else {
            for (int y = Math.max(min + 1, base); y < target; y++) column.setBlock(y, Blocks.DIRT.defaultBlockState());
            column.setBlock(target, Blocks.GRASS_BLOCK.defaultBlockState());
        }
        return target;
    }

    /** The surface stage has the actual biome cap. Keep its solid layers and any loose snow above
     * them. Liquids stay at their original elevation and cavities below the cap need solid backing. */
    private static BlockState[] slopeCover(BlockColumn column, int floor, int top, int min, BlockState stone) {
        int base = floor + 1 - SURFACE_DEPTH;
        var cover = new BlockState[SURFACE_DEPTH + top - floor];
        for (int i = 0; i < cover.length; i++) {
            var state = base + i < min ? stone : column.getBlock(base + i);
            if (state.hasBlockEntity() || !state.getFluidState().isEmpty() || i < SURFACE_DEPTH && !state.blocksMotion()) {
                state = i < SURFACE_DEPTH ? stone : Blocks.AIR.defaultBlockState();
            }
            cover[i] = state;
        }
        return cover;
    }

    /** A cut reaching a noise cave and a fill over a lake both get a load-bearing footing. */
    private static void support(BlockColumn column, int target, int min, BlockState stone) {
        for (int y = target - SURFACE_DEPTH; y > min && !column.getBlock(y).blocksMotion(); y--) column.setBlock(y, stone);
    }

    private static final class ChunkColumn implements BlockColumn {
        private final ProtoChunk chunk;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        ChunkColumn(ProtoChunk chunk) { this.chunk = chunk; }
        void at(int x, int z) { pos.set(x, 0, z); }
        @Override public BlockState getBlock(int y) { return chunk.getBlockState(pos.setY(y)); }
        @Override public void setBlock(int y, BlockState state) {
            var old = chunk.setBlockState(pos.setY(y), state, false);
            if (old != null && old.hasBlockEntity() && !state.hasBlockEntity()) chunk.removeBlockEntity(pos);
        }
    }

    public void buildSurface(ProtoChunk chunk, int seaLevel, BlockState stone) {
        var at = chunk.getPos();
        if (!near(at, TRANSITION)) return;
        var blocks = new ChunkColumn(chunk);
        for (int z = at.getMinBlockZ(); z <= at.getMaxBlockZ(); z++) for (int x = at.getMinBlockX(); x <= at.getMaxBlockX(); x++) {
            var sample = column(x, z);
            if (sample == null) continue;
            blocks.at(x, z);
            int natural = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x & 15, z & 15);
            int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15);
            int target = shapeColumn(sample, blocks, natural, top, chunk.getMinBuildHeight(), chunk.getMaxBuildHeight(), seaLevel, stone);
            if (natural > target) {
                // CARVERS runs later and can reopen a buried aquifer at the new slope surface.
                // Reserve just the relocated cap. Preserve the existing mask and old-chunk blending.
                var mask = chunk.getOrCreateCarvingMask(GenerationStep.Carving.AIR);
                int base = Math.max(chunk.getMinBuildHeight() + 1, target + 1 - SURFACE_DEPTH);
                for (int y = base; y <= target; y++) mask.set(x & 15, y, z & 15);
            }
        }
    }

    /** Final pass uses the live FEATURES heightmap, after carvers, structures, Buena templates and
     * native vegetation. Every write is to the supplied protochunk and precedes city placement. */
    public void finishSurface(ProtoChunk chunk, BlockState stone) {
        var at = chunk.getPos();
        if (!near(at, 0)) return;
        var blocks = new ChunkColumn(chunk);
        for (int z = at.getMinBlockZ(); z <= at.getMaxBlockZ(); z++) for (int x = at.getMinBlockX(); x <= at.getMaxBlockX(); x++) {
            var sample = column(x, z);
            if (sample == null || !sample.level()) continue;
            int y = sample.grade();
            if (y <= chunk.getMinBuildHeight() || y >= chunk.getMaxBuildHeight()) continue;
            blocks.at(x, z);
            int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            for (int h = y + 1; h <= top; h++) blocks.setBlock(h, Blocks.AIR.defaultBlockState());
            support(blocks, y, chunk.getMinBuildHeight(), stone);
            for (int h = Math.max(chunk.getMinBuildHeight() + 1, y - 3); h < y; h++)
                if (!blocks.getBlock(h).blocksMotion()) blocks.setBlock(h, Blocks.DIRT.defaultBlockState());
            blocks.setBlock(y, sample.road() ? paving(x, z) : Blocks.GRASS_BLOCK.defaultBlockState());
        }
    }
}
