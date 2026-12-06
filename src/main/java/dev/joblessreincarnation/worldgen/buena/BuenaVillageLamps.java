package dev.joblessreincarnation.worldgen.buena;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Public lamps belong to the village layout. Their heights come from the new world's actual ground. */
final class BuenaVillageLamps {
    enum Kind { ROAD, FIELD, HAY, MOSS }
    record Fixture(int x, int z, Kind kind) {}

    static List<Fixture> read(JsonObject layout) {
        if (!layout.has("publicLights")) return List.of();
        var fixtures = new ArrayList<Fixture>();
        var positions = new HashSet<Integer>();
        for (JsonElement element : layout.getAsJsonArray("publicLights")) {
            var row = element.getAsJsonArray();
            if (row.size() != 3) throw new IllegalArgumentException("Expected public light [x,z,kind]");
            int x = row.get(0).getAsBigDecimal().intValueExact();
            int z = row.get(1).getAsBigDecimal().intValueExact();
            Kind kind = Kind.valueOf(row.get(2).getAsString().toUpperCase(Locale.ROOT));
            if (x < 0 || x >= 176 || z < 0 || z >= 176 || !positions.add(176*z+x))
                throw new IllegalArgumentException("Out of bounds or duplicate public light at " + x + "," + z);
            fixtures.add(new Fixture(x, z, kind));
        }
        return List.copyOf(fixtures);
    }

    static void place(WorldGenLevel world, ChunkAccess chunk, BoundingBox clip, BuenaVillagePlan plan, BuenaVillageLayout layout) {
        for (Fixture fixture : layout.publicLights) {
            int x = fixture.x(), z = fixture.z();
            int wx = plan.originX + x, wz = plan.originZ + z;
            if ((wx >> 4) != chunk.getPos().x || (wz >> 4) != chunk.getPos().z) continue;
            if (layout.road(x,z) || layout.mud.contains(x,z) || layout.sparring(x,z)) continue;
            if (x>=81 && x<=95 && z>=175) continue; // The exam party leaves through the south gate.
            if (layout.parts.stream().anyMatch(p -> p.kind()==BuenaVillageLayout.Kind.BUILDING && p.rect().contains(x,z))) continue;
            int y = plan.height(x,z);
            for (int dy : GROUND_OFFSETS) {
                BlockPos base = new BlockPos(wx, y+dy, wz);
                if (placeOnTurf(world,chunk,clip,base,fixture.kind())) break;
            }
        }
    }

    private static final int[] GROUND_OFFSETS = {0,1,-1,2,-2};

    private static boolean placeOnTurf(WorldGenLevel world, ChunkAccess chunk, BoundingBox clip, BlockPos base, Kind kind) {
        int height = kind == Kind.ROAD ? 3 : 2;
        if (world.isOutsideBuildHeight(base) || world.isOutsideBuildHeight(base.above(height))
                || !clip.isInside(base) || !clip.isInside(base.above(height))) return false;
        BlockState turf = chunk.getBlockState(base);
        if (!(turf.is(Blocks.GRASS_BLOCK) || turf.is(Blocks.DIRT) || turf.is(Blocks.COARSE_DIRT) || turf.is(Blocks.ROOTED_DIRT)))
            return false;
        for (int dy=1;dy<=height;dy++) {
            BlockState old = chunk.getBlockState(base.above(dy));
            if (!old.isAir() && !(dy==1 && old.is(Blocks.SHORT_GRASS))) return false;
        }
        switch (kind) {
            case ROAD -> {
                world.setBlock(base.above(), Blocks.COBBLESTONE_WALL.defaultBlockState(), 2);
                world.setBlock(base.above(2), Blocks.SPRUCE_FENCE.defaultBlockState(), 2);
            }
            case FIELD -> world.setBlock(base.above(), Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState(), 2);
            case HAY -> world.setBlock(base.above(), Blocks.HAY_BLOCK.defaultBlockState(), 2);
            case MOSS -> {
                world.setBlock(base.above(), Blocks.MOSS_CARPET.defaultBlockState(), 2);
                world.setBlock(base.above(2), Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL,7), 2);
                return true;
            }
        }
        world.setBlock(base.above(height), Blocks.LANTERN.defaultBlockState(), 2);
        return true;
    }

    private BuenaVillageLamps() {}
}
