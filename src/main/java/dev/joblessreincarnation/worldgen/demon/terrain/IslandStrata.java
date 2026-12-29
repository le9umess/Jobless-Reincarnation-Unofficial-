package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/** Shared base-column, height and generation math for the dry interior, coast
 * and deep shelf. Feature caves and buildings deliberately follow base heights. */
final class IslandStrata {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState BED = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState DEEP = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState EARTH = state("dry_red_earth"), CRACK = state("cracked_red_earth");
    private static final BlockState PATH = state("sunbaked_earth"), SAND = state("windblown_sand");
    private static final BlockState RUST = state("coarse_red_sand"), WASH = state("gravel_wash_stone");
    private static final BlockState CRUST = state("dry_salt_crust"), SALT = state("halite_stone");
    private static final BlockState SHALE = state("ochre_shale"), CHALK = state("chalkstone");
    private static final BlockState DARK = state("charcoal_basalt"), SLATE = state("stagnant_violetstone");
    private static final BlockState DUST = state("crystal_dust_earth"), ORE = state("coarse_salt_ore");
    private static final BlockState IRON = state("ochre_iron_ore"), GLOW = state("afterglow_schist");

    private IslandStrata() {}

    /** Same unblended top as fill(), without generating a column or reading a neighbouring chunk. */
    static BlockState naturalTop(long seed, int x, int z, IslandTerrain.Column c, LevelHeightAccessor span) {
        return Stack.at(seed, x, z, span.getMinBuildHeight(), span.getMaxBuildHeight(), c, c.ground()).get(c.ground());
    }

    private static BlockState state(String name) { return DemonBlocks.get(name).defaultBlockState(); }

    private static int hash(long seed, int x, int y, int z) {
        long h = seed ^ (long)x * 0x9e3779b97f4a7c15L ^ (long)z * 0xc6a4a7935bd1e995L ^ (long)y * 0x632be59bd9b4e019L;
        h = (h ^ (h >>> 30))*0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27))*0x94d049bb133111ebL;
        return (int)(h ^ (h >>> 31));
    }

    // Continuous sediment rather than one random accent per exposed cell.
    private static double band(long seed, int x, int z, int span) {
        int x0 = Math.floorDiv(x,span), z0 = Math.floorDiv(z,span);
        double tx = Math.floorMod(x,span)/(double)span, tz = Math.floorMod(z,span)/(double)span;
        tx = tx*tx*(3 - 2*tx);
        tz = tz*tz*(3 - 2*tz);
        double a = hash(seed,x0,0,z0) / 2147483648.0;
        double b = hash(seed,x0+1,0,z0) / 2147483648.0;
        double c = hash(seed,x0,0,z0+1) / 2147483648.0;
        double d = hash(seed,x0+1,0,z0+1) / 2147483648.0;
        return (a + tx*(b-a))*(1-tz) + (c + tx*(d-c))*tz;
    }

    private record Stack(IslandTerrain.Column c, int x, int z, int ground, int top, int bottom,
                         long seed, int fleck, int bend, BlockState surface) {
        static Stack at(long seed, int x, int z, int min, int max, IslandTerrain.Column c, int base) {
            int y = c.blend() >= 1 ? c.ground() : (int)Math.round(base+(c.ground()-base)*c.blend());
            int ground = Math.clamp(y,min,max-1);
            int water = c.sea() ? Math.min(max-1,62) : min-1;
            int grain = hash(seed,x,0,z);
            int bend = (int)Math.round(3*StrictMath.sin((x+(seed&255))*.041)
                    + 2*StrictMath.cos((z+((seed>>>8)&255))*.036));
            return new Stack(c,x,z,ground,Math.max(water,ground),min,seed,grain,bend,skin(c,grain,bend,ground,seed,x,z));
        }

        private static BlockState skin(IslandTerrain.Column c, int grain, int bend, int ground, long seed, int x, int z) {
            if (c.salt()) return CRUST;
            if (c.sea()) return ground < 52 ? (bend < -1 ? DARK : WASH) : bend < -2 ? WASH : SAND;
            double patch = band(seed^0x38C992EF,x,z,6), fold = band(seed^0x7282EA1A,x,z,19);
            if (c.trail()) {
                // From the salt basin, red clay trails gradually give way to
                // muted gravel and broken shale near the black ridge.
                if (c.region() == IslandTerrain.Region.BLACKRIDGE || ground > 114 + 7*fold) {
                    if (patch+.4*fold > .46) return SHALE;
                    return patch<-.56 && (grain&7)<4 ? DARK : WASH;
                }
                return patch+.28*fold > .52 ? CRACK : patch < -.54 ? WASH : PATH;
            }
            if (c.washEdge() >= 0 && c.washEdge() < 2.4 + patch + .48*fold) {
                if (c.washEdge() < .80 + .69*fold && (grain&3) != 0) return SALT;
                return patch > .43 ? CHALK : WASH;
            }
            int layer = Math.floorMod(ground+bend+(int)Math.round(fold*3),17);
            return switch (c.region()) {
                case COAST -> ground < 68 ? (bend > 2 && patch > -.25 ? RUST : SAND)
                        : bend+patch > 1 ? CHALK : SHALE;
                case BLACKRIDGE -> ground > 124+8*fold
                        ? layer<3 && patch>.06 || fold>.62 ? WASH : DARK
                        : bend+2*fold < -1 ? WASH : SHALE;
                case CANYON -> {
                    if (layer <= 1 && patch + .28*fold > .30) yield RUST;
                    if (layer < 4 && fold > -.28) yield SHALE;
                    if (ground > 108 && patch < -.42) yield DARK;
                    yield bend+3*fold+1.3*patch < 1 ? WASH : SHALE;
                }
                case MESA -> bend+patch > 3 ? RUST : patch+fold*.35 > .65 ? CRACK : EARTH;
                case BADLANDS -> ground < 82 && patch+.35*fold > .18 ? CRACK : bend+fold > 3 ? RUST : EARTH;
            };
        }

        BlockState get(int y) {
            if (y < bottom || y > top) return AIR;
            if (y > ground) return WATER;
            if (y == bottom || y < bottom+5 && (hash(seed,x,y,z) & 7) >= (y-bottom)*2) return BED;
            int depth = ground-y;
            if (depth == 0) return surface;
            if ((c.salt() || surface == SALT) && depth <= 4) {
                if (depth >= 2 && ((fleck >>> 3) & 31) == 1 && depth == 2 + (fleck & 1)) return ORE;
                return SALT;
            }
            if (depth < 4) {
                if (surface == SAND || surface == WASH || surface == RUST) return depth < 2 ? surface : SHALE;
                if (surface == DARK || surface == CHALK || surface == SHALE) return surface;
                return EARTH;
            }
            if (y < bottom+10) return DEEP;
            if (!c.sea() && depth >= 55 && y < 28+bend) {
                int seam = Math.floorMod(y-bend,23);
                if (seam == 3 && (hash(seed,x>>1,y,z) & 63) == 0 && (x&3) != 3 && (z&1)==1) return GLOW;
                return seam < 8 ? SLATE : seam == 8 && (fleck&7) < 2 ? DUST : DARK;
            }
            if (!c.sea() && depth >= 20 && depth <= 60 && (hash(seed,x>>2,(y+bend)>>1,z>>1)&511) == 17
                    && (hash(seed,x,y,z)&3) != 0) return IRON;
            int layer = Math.floorMod(y+bend,31);
            return y < 15 ? DEEP : layer < 5 ? DARK : layer == 11 || layer == 12 ? CHALK : SHALE;
        }
    }

    @FunctionalInterface interface Grade {
        IslandTerrain.Column at(int x, int z, IslandTerrain.Column natural);
    }

    static void fill(long seed, IslandTerrain terrain, Grade grade, ChunkAccess chunk) {
        var height = chunk.getHeightAccessorForGeneration();
        int min = height.getMinBuildHeight(), max = height.getMaxBuildHeight();
        var floor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        var surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        var pos = chunk.getPos();
        int first = chunk.getSectionIndex(min), end = chunk.getSectionIndex(max-1)+1, acquired = first;
        try {
            for (; acquired<end; acquired++) chunk.getSection(acquired).acquire();
            for (int z=0; z<16; z++) for (int x=0; x<16; x++) {
                int wx = pos.getMinBlockX()+x, wz = pos.getMinBlockZ()+z;
                var c = grade.at(wx,wz,terrain.sample(wx,wz));
                var s = Stack.at(seed,wx,wz,min,max,c,c.ground());
                for (int y=min; y<=s.top; y++)
                    chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x,y&15,z,s.get(y),false);
                floor.update(x,s.ground,z,s.get(s.ground));
                surface.update(x,s.top,z,s.get(s.top));
            }
        } finally {
            while (acquired > first) chunk.getSection(--acquired).release();
        }
    }

    /** Outer transition: use the actual unmodified NOISE bed and preserve its deeper
     * strata near the vanilla end. Both the in-world pass and getBaseColumn use this cut. */
    private static int cut(Stack stack, int original) {
        int transition = (int)Math.ceil(stack.c.blend() * Math.max(1,original-stack.bottom));
        return Math.max(stack.bottom, Math.min(stack.ground-3,original-transition));
    }

    static void blend(long seed, IslandTerrain terrain, ChunkAccess chunk) {
        var span = chunk.getHeightAccessorForGeneration();
        int min = span.getMinBuildHeight(), max = span.getMaxBuildHeight();
        var p = chunk.getPos();
        var at = new BlockPos.MutableBlockPos();
        for (int z=p.getMinBlockZ(); z<=p.getMaxBlockZ(); z++)
            for (int x=p.getMinBlockX(); x<=p.getMaxBlockX(); x++) {
                var c = terrain.sample(x,z);
                if (c.blend() <= 0) continue;
                int floor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x&15,z&15);
                int roof = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x&15,z&15);
                var stack = Stack.at(seed,x,z,min,max,c,floor);
                int cut = cut(stack,floor);
                // Bottom-up changes only touch this chunk before SURFACE. Remove a
                // displaced cap only where the interpolated column actually fell.
                for (int y=cut; y<=Math.max(stack.top,roof); y++) {
                    var state = stack.get(y);
                    at.set(x,y,z);
                    if (chunk.getBlockState(at) != state) chunk.setBlockState(at,state,false);
                }
            }
    }

    static NoiseColumn column(long seed, int x, int z, IslandTerrain.Column c,
                              LevelHeightAccessor span, @Nullable NoiseColumn natural) {
        int min = span.getMinBuildHeight(), max = span.getMaxBuildHeight();
        int floor = c.ground();
        if (natural != null) {
            floor = max-1;
            while (floor >= min && !Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(natural.getBlock(floor))) floor--;
        }
        var stack = Stack.at(seed,x,z,min,max,c,floor);
        int start = natural == null ? min : cut(stack,floor);
        var blocks = new BlockState[max-min];
        for (int y=min; y<start; y++) blocks[y-min] = natural.getBlock(y);
        for (int y=start; y<=stack.top; y++) blocks[y-min] = stack.get(y);
        Arrays.fill(blocks,stack.top+1-min,blocks.length,AIR);
        return new NoiseColumn(min,blocks);
    }
}
