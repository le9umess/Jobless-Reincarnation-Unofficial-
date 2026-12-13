package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaTerrainGameTests {
    private static RoaEnvironment example() {
        // Translated off both chunk grids. The northern leg drifts 23 blocks to the east.
        var fork = new BlockPos(-113, 73, -62);
        var west = fork.offset(-150, -2, 0);
        var north = west.offset(23, 3, -701);
        var gate = north.east(245);
        return new RoaEnvironment(1, 123, new UUID(0, 456), fork.getX()-24, fork.getZ()-92,
                "v02", "terrain-geometry-fixture", new RegionLandmarks(BuenaVillageLayout.id("roa_environment_v1"),
                789, Map.of("village_fork", fork, "west_bend", west, "avenue_bend", north,
                "west_gate", gate, "city_origin", gate.offset(0, -4, -87))));
    }

    @GameTest(template="empty")
    public static void translatedRoaRoadReachesEverySavedCorner(GameTestHelper h) {
        var env = example();
        var marks = env.landmarks();
        var terrain = RoaTerrain.of(env);
        var fork = marks.at("village_fork");
        if (RoaBuildStage.OUTER_AND_ROAD) {
            var ends = List.of(fork, marks.at("west_bend"), marks.at("avenue_bend"), marks.at("west_gate"));
            for (int k = 0; k < ends.size() - 1; k++) {
                var a = ends.get(k);
                var b = ends.get(k + 1);
                int dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
                int steps = Math.max(Math.abs(dx), Math.abs(dz));
                int previous = a.getY() - 1;
                for (int i = 0; i <= steps; i++) {
                    int x = a.getX() + (int)Math.round(dx * i / (double)steps);
                    int z = a.getZ() + (int)Math.round(dz * i / (double)steps);
                    var column = terrain.column(x, z);
                    h.assertTrue(column != null && column.road() && Math.abs(column.grade() - previous) <= 1, "Continuous ride at " + x + "," + z);
                    for (int offset = -2; offset <= 2; offset++) {
                        var lane = terrain.column(x + (dz != 0 ? offset : 0), z + (dz == 0 ? offset : 0));
                        h.assertTrue(lane != null && lane.road() && Math.abs(lane.grade() - column.grade()) <= 1, "Five-wide junction and track");
                    }
                    previous = column.grade();
                }
                h.assertTrue(previous == b.getY() - 1, "Road block ends one below the saved feet");
            }
            for (var post : List.of(fork.west(48).north(4), marks.at("west_gate").west(160).north(4))) {
                var shape = terrain.column(post.getX(), post.getZ());
                h.assertTrue(shape != null && shape.level() && !shape.road()
                        && terrain.roadFeetY(post.getX(), post.getZ()).orElseThrow() == shape.grade() + 1, "Firm sign shoulder");
            }
            var villageInterior = terrain.column(fork.getX() - 15, fork.getZ() - 12);
            h.assertTrue(villageInterior == null || !villageInterior.level()
                    && villageInterior.ground(fork.getY() - 1, 63) == fork.getY() - 1, "Preserve the watchtower and Rawls approach");
        } else {
            h.assertTrue(terrain.column(fork.getX(), fork.getZ()) == null, "City-only stage has no village road");
        }
        var origin = marks.at("city_origin");
        var gate = marks.at("west_gate");
        h.assertTrue(terrain.column(gate.getX(), gate.getZ()).grade() + 1 == gate.getY(), "Gate matches local feet Y4");
        for (int z : List.of(0, 71, 143)) for (int x : List.of(0, 87, 175)) {
            var sample = terrain.column(origin.getX() + x, origin.getZ() + z);
            h.assertTrue(sample.level() && sample.grade() == origin.getY() + 3, "City pad has one base grade");
        }
        if (RoaBuildStage.OUTER_AND_ROAD) for (var p : List.of(origin.offset(-125, 0, 86), origin.offset(74, 0, 195), origin.offset(202, 0, 41)))
            h.assertTrue(terrain.column(p.getX(), p.getZ()).level(), "Sparse outer cells use the same reference plain");
        var distant = origin.offset(-800, 0, -850);
        h.assertTrue(terrain.column(distant.getX(), distant.getZ()) == null && !terrain.blocksVegetation(distant.getX(), distant.getZ()), "Distant terrain and vegetation are native");
        h.assertTrue(terrain.touchesSurfaceStructure(new BoundingBox(gate.getX() - 1, gate.getY(), gate.getZ() - 1,
                gate.getX() + 1, gate.getY() + 2, gate.getZ() + 1)), "A structure crossing the gate is reserved");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void cityAndRoadFillToBedAndCutThroughMountain(GameTestHelper h) {
        var exact = new RoaTerrain.Column(72, 0, true);
        var stone = Blocks.STONE.defaultBlockState();
        var blocks = new BlockState[260];
        Arrays.fill(blocks, Blocks.AIR.defaultBlockState());
        Arrays.fill(blocks, 0, 31, stone);
        Arrays.fill(blocks, 31, 65, Blocks.WATER.defaultBlockState());
        var column = new NoiseColumn(0, blocks);
        RoaTerrain.shapeColumn(exact, column, 30, 64, 0, blocks.length, 63, stone);
        for (int y = 31; y <= 72; y++) h.assertTrue(column.getBlock(y).blocksMotion(), "Lake fill joins its bed");
        Arrays.fill(blocks, 0, 200, stone);
        Arrays.fill(blocks, 56, 77, Blocks.CAVE_AIR.defaultBlockState());
        RoaTerrain.shapeColumn(exact, column, 199, 199, 0, blocks.length, 63, stone);
        for (int y = 56; y <= 72; y++) h.assertTrue(column.getBlock(y).blocksMotion(), "Foundation reaches through a cut cave");
        for (int y = 73; y < 200; y++) h.assertTrue(column.getBlock(y).isAir(), "Mountain cut opens to the sky");
        for (int nativeY : List.of(-12, 52, 84, 155, 274)) {
            int previous = 72;
            for (int r = 1; r <= 144; r++) {
                int next = new RoaTerrain.Column(72, r, false).ground(nativeY, 63);
                h.assertTrue(Math.abs(next - previous) <= 4, "No sharp edge alongside a raised plain or deep cut");
                previous = next;
            }
            h.assertTrue(previous == nativeY, "Earthworks rejoin the seeded exterior");
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void slopesMoveTheLocalSurfaceAndKeepWaterLevel(GameTestHelper h) {
        var slope = new RoaTerrain.Column(72, 4, false);
        var stone = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        var blocks = new BlockState[160];
        var column = new NoiseColumn(0, blocks);
        Arrays.fill(blocks, air);
        Arrays.fill(blocks, 0, 70, stone);
        blocks[69] = Blocks.RED_SAND.defaultBlockState();
        blocks[68] = Blocks.RED_SANDSTONE.defaultBlockState();
        blocks[67] = Blocks.ORANGE_TERRACOTTA.defaultBlockState();
        blocks[66] = Blocks.CAVE_AIR.defaultBlockState();
        RoaTerrain.shapeColumn(slope, column, 69, 69, 0, blocks.length, 63, stone);
        h.assertTrue(blocks[70].is(Blocks.RED_SAND) && blocks[69].is(Blocks.RED_SANDSTONE)
                && blocks[68].is(Blocks.ORANGE_TERRACOTTA) && blocks[67].is(Blocks.STONE)
                && blocks[66].is(Blocks.STONE), "An overlapping one-block fill keeps the native cap on solid backing");

        Arrays.fill(blocks, 0, 110, stone);
        blocks[109] = Blocks.SNOW_BLOCK.defaultBlockState();
        blocks[110] = Blocks.POWDER_SNOW.defaultBlockState();
        blocks[111] = Blocks.SNOW.defaultBlockState();
        RoaTerrain.shapeColumn(slope, column, 109, 111, 0, blocks.length, 63, stone);
        h.assertTrue(blocks[74].is(Blocks.SNOW_BLOCK) && blocks[75].is(Blocks.POWDER_SNOW)
                && blocks[76].is(Blocks.SNOW), "A snow cap follows the cut slope");
        for (int y = 77; y <= 111; y++) h.assertTrue(blocks[y].isAir(), "No floating snow or hillside");

        Arrays.fill(blocks, air);
        Arrays.fill(blocks, 0, 46, stone);
        blocks[46] = Blocks.CLAY.defaultBlockState();
        Arrays.fill(blocks, 47, 64, Blocks.WATER.defaultBlockState());
        RoaTerrain.shapeColumn(new RoaTerrain.Column(64, 9, false), column, 46, 63, 0, blocks.length, 63, stone);
        h.assertTrue(blocks[59].is(Blocks.CLAY) && blocks[60].is(Blocks.WATER)
                && blocks[63].is(Blocks.WATER) && blocks[64].isAir(), "The lake bed rises but the waterline does not");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void carvingKeepsTheCutSlopeSealed(GameTestHelper h) {
        var terrain = RoaTerrain.of(example());
        var level = h.getLevel();
        var cut = new BlockPos(-222, 114, -410);
        var neighbour = cut.east();
        var chunk = new ProtoChunk(new ChunkPos(cut), UpgradeData.EMPTY, level,
                level.registryAccess().registryOrThrow(Registries.BIOME), null);
        chunk.setPersistedStatus(ChunkStatus.NOISE);
        int floor = terrain.column(cut.getX(), cut.getZ()).ground(cut.getY(), 63);
        h.assertTrue(floor < cut.getY() && floor > 75, "Fixture intersects the road's eastern cut");
        for (int y = 55; y < cut.getY(); y++) chunk.setBlockState(cut.atY(y), Blocks.STONE.defaultBlockState(), false);
        chunk.setBlockState(cut, Blocks.GRASS_BLOCK.defaultBlockState(), false);
        chunk.setBlockState(neighbour.atY(62), Blocks.CLAY.defaultBlockState(), false);
        var mask = chunk.getOrCreateCarvingMask(GenerationStep.Carving.AIR);
        mask.set(1, 45, 1);
        mask.setAdditionalMask((x, y, z) -> y == 36);
        terrain.buildSurface(chunk, 63, Blocks.STONE.defaultBlockState());

        int x = cut.getX() & 15, z = cut.getZ() & 15;
        h.assertTrue(chunk.getBlockState(cut.atY(floor)).is(Blocks.GRASS_BLOCK)
                && chunk.getBlockState(cut.atY(floor + 1)).isAir(), "The former hillside is cut to the intended grade");
        var restored = new CarvingMask(mask.toArray(), chunk.getMinBuildHeight());
        for (int y = floor - 3; y <= floor; y++) {
            h.assertTrue(mask.get(x, y, z) && restored.get(x, y, z), "Shallow cap survives a worldgen restart");
        }
        h.assertTrue(!mask.get(x, floor - 4, z) && !mask.get(x, floor + 1, z)
                && !mask.get(neighbour.getX() & 15, floor, z), "Deeper caves, open sky and the filled column stay unmasked");
        h.assertTrue(mask.get(1, 45, 1) && mask.get(2, 36, 3), "Existing carving and blending masks survive");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void villageTreeExclusionFollowsTheSavedFork(GameTestHelper h) {
        var env = example();
        var terrain = RoaTerrain.of(env);
        var fork = env.landmarks().at("village_fork");
        int x = fork.getX(), z = fork.getZ();
        h.assertTrue(terrain.intersectsVillageExit(new BoundingBox(x - 21, 70, z - 5, x - 17, 79, z - 1)),
                "The whole birch is omitted even though only its canopy reaches the road");
        h.assertTrue(terrain.intersectsVillageExit(new BoundingBox(x - 34, 70, z + 2, x - 30, 79, z + 6)),
                "A crown just inside the approach is handled consistently across chunks");
        h.assertTrue(!terrain.intersectsVillageExit(new BoundingBox(x - 21, 70, z + 3, x - 17, 79, z + 7))
                && !terrain.intersectsVillageExit(new BoundingBox(x + 1, 70, z, x + 5, 79, z + 4)),
                "Trees clear of the five-block road or east of the fork are kept");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void neighbourLakeAndOreCandidatesRespectTheCityVolume(GameTestHelper h) {
        var env = example();
        var origin = env.landmarks().at("city_origin");
        var terrain = RoaTerrain.of(env);
        // The exact relative root of the R2 west-first lake: six blocks north of the city edge.
        h.assertTrue(!RoaTerrainFeatures.Clearance.permitsLake(terrain, origin.offset(43, 1, -6)), "Lake reaches city from a neighbouring chunk");
        h.assertTrue(RoaTerrainFeatures.Clearance.permitsLake(terrain, origin.offset(43, -4, 0)), "Lake top below the foundation stays native");
        h.assertTrue(!RoaTerrainFeatures.Clearance.permitsOre(terrain, origin.offset(44, 3, -2), 17), "Neighbouring coal candidate can replace andesite");
        h.assertTrue(RoaTerrainFeatures.Clearance.permitsOre(terrain, origin.offset(44, -8, 12), 33), "Fully buried vein stays native");
        h.assertTrue(RoaTerrainFeatures.Clearance.permitsOre(terrain, origin.offset(1000, 3, 12), 33), "Distant vein stays native");
        var plains = h.getLevel().registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS).value();
        for (var step : List.of(GenerationStep.Decoration.LAKES, GenerationStep.Decoration.UNDERGROUND_ORES)) {
            var features = plains.getGenerationSettings().features().get(step.ordinal()).stream().map(holder -> holder.value())
                    .filter(placed -> placed.feature().value().feature() == Feature.LAKE || placed.feature().value().feature() == Feature.ORE).toList();
            h.assertTrue(!features.isEmpty() && features.stream().allMatch(f -> f.placement().getLast() == RoaTerrainFeatures.Clearance.INSTANCE),
                    "Actual native candidate modifiers end in the Roa clearance check at " + step);
        }
        h.succeed();
    }

    private RoaTerrainGameTests() {}
}
