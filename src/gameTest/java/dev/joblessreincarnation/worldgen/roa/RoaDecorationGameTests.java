package dev.joblessreincarnation.worldgen.roa;

import static dev.joblessreincarnation.worldgen.roa.RoaTerrainFeatures.Clearance.permits;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVegetation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.placement.CavePlacements;
import net.minecraft.data.worldgen.placement.MiscOverworldPlacements;
import net.minecraft.data.worldgen.placement.OrePlacements;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaDecorationGameTests {
    private static RoaEnvironment example() {
        // Seed 42's saved V1 geometry. The city and both road bends are off the chunk grid.
        var gate = new BlockPos(163, 81, -632);
        return new RoaEnvironment(1, 42, new UUID(0, 42), 0, 0, "v02", "decoration-fixture",
                new RegionLandmarks(BuenaVillageLayout.id("roa_environment_v1"), 42, Map.of(
                        "village_fork", new BlockPos(24, 77, 92), "west_bend", new BlockPos(-126, 79, 92),
                        "avenue_bend", gate.west(305), "west_gate", gate, "city_origin", gate.offset(0, -4, -87))));
    }

    /** Compare the live modifier chain with the registered one at its original index, including
     * placements which share a configured feature but sample different height ranges. */
    private static PlacedFeature guarded(GameTestHelper h, ResourceKey<Biome> biomeKey, Decoration step,
            ResourceKey<PlacedFeature> key) {
        var biome = h.getLevel().registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(biomeKey).value();
        var before = biome.modifiableBiomeInfo().getOriginalBiomeInfo().generationSettings().features().get(step.ordinal());
        var after = biome.getGenerationSettings().features().get(step.ordinal());
        h.assertTrue(before.size() == after.size(), "Same number of placements at " + step);
        for (int i = 0; i < before.size(); i++) {
            if (!before.get(i).is(key)) continue;
            var original = before.get(i).value();
            var effective = after.get(i).value();
            int count = original.placement().size();
            h.assertTrue(effective.feature() == original.feature() && effective.placement().size() == count + 1
                    && effective.placement().subList(0, count).equals(original.placement())
                    && effective.placement().getLast() == RoaTerrainFeatures.Clearance.INSTANCE,
                    "One final Roa filter after the vanilla placements for " + key);
            return effective;
        }
        throw new GameTestAssertException("Missing vanilla feature " + key + " in " + biomeKey + " at " + step);
    }

    @GameTest(template="empty")
    public static void nearbyRoomsSpringsAndDisksRespectTheAuthoredVolume(GameTestHelper h) {
        var env = example();
        var terrain = RoaTerrain.of(env);
        var origin = env.landmarks().at("city_origin");
        var base = origin.offset(85, 0, 70);
        var east = origin.offset(RoaBuildStage.OUTER_AND_ROAD ? 206 : 175, 3, 70);
        var room = guarded(h, Biomes.PLAINS, Decoration.UNDERGROUND_STRUCTURES, CavePlacements.MONSTER_ROOM);
        h.assertTrue(room == guarded(h, Biomes.RIVER, Decoration.UNDERGROUND_STRUCTURES, CavePlacements.MONSTER_ROOM),
                "Shared vanilla features retain a single identity across biomes");
        for (var placed : List.of(room,
                guarded(h, Biomes.PLAINS, Decoration.UNDERGROUND_STRUCTURES, CavePlacements.MONSTER_ROOM_DEEP),
                guarded(h, Biomes.PLAINS, Decoration.FLUID_SPRINGS, MiscOverworldPlacements.SPRING_WATER),
                guarded(h, Biomes.PLAINS, Decoration.FLUID_SPRINGS, MiscOverworldPlacements.SPRING_LAVA),
                guarded(h, Biomes.SNOWY_SLOPES, Decoration.FLUID_SPRINGS, MiscOverworldPlacements.SPRING_LAVA_FROZEN),
                guarded(h, Biomes.PLAINS, Decoration.UNDERGROUND_ORES, MiscOverworldPlacements.DISK_CLAY),
                guarded(h, Biomes.ICE_SPIKES, Decoration.SURFACE_STRUCTURES, MiscOverworldPlacements.ICE_PATCH))) {
            h.assertTrue(!permits(terrain, placed, east.east(16)) && permits(terrain, placed, east.east(17)),
                    "The eastern edge has a 16-block buffer for " + placed);
            h.assertTrue(!permits(terrain, placed, base.below(16)) && permits(terrain, placed, base.below(17)),
                    "Deep candidates under the foundation stay native");
            h.assertTrue(!permits(terrain, placed, base.above(47 + 16)) && permits(terrain, placed, base.above(47 + 17)),
                    "The last city layer also has clearance");
            if (RoaBuildStage.OUTER_AND_ROAD) {
                var shoulder = env.landmarks().at("avenue_bend").east(72).north(5);
                h.assertTrue(!permits(terrain, placed, shoulder.north(16)) && permits(terrain, placed, shoulder.north(17)),
                        "The long road protects its shoulder without reserving the surrounding plain");
            }
        }
        var lake = guarded(h, Biomes.PLAINS, Decoration.LAKES, MiscOverworldPlacements.LAKE_LAVA_SURFACE);
        var coal = guarded(h, Biomes.PLAINS, Decoration.UNDERGROUND_ORES, OrePlacements.ORE_COAL_UPPER);
        h.assertTrue(!permits(terrain, lake, east) && permits(terrain, lake, east.east(1)),
                "Lake offsets are positive, so a lake immediately east cannot reach the edge");
        h.assertTrue(!permits(terrain, coal, east.east(5)) && permits(terrain, coal, east.east(6)),
                "A size-17 vein retains its own five-block horizontal envelope");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void surfaceDecorationMayChooseAnotherHeight(GameTestHelper h) {
        var env = example();
        var terrain = RoaTerrain.of(env);
        var edge = env.landmarks().at("city_origin").east(90).north(RoaBuildStage.OUTER_AND_ROAD ? 31 : 0);
        for (var placed : List.of(
                guarded(h, Biomes.FROZEN_OCEAN, Decoration.LOCAL_MODIFICATIONS, MiscOverworldPlacements.ICEBERG_PACKED),
                guarded(h, Biomes.FROZEN_OCEAN, Decoration.LOCAL_MODIFICATIONS, MiscOverworldPlacements.ICEBERG_BLUE),
                guarded(h, Biomes.OLD_GROWTH_SPRUCE_TAIGA, Decoration.LOCAL_MODIFICATIONS, MiscOverworldPlacements.FOREST_ROCK),
                guarded(h, Biomes.ICE_SPIKES, Decoration.SURFACE_STRUCTURES, MiscOverworldPlacements.ICE_SPIKE),
                guarded(h, Biomes.DESERT, Decoration.SURFACE_STRUCTURES, MiscOverworldPlacements.DESERT_WELL))) {
            for (int y : List.of(h.getLevel().getMinBuildHeight(), edge.getY() + 110)) {
                var pos = edge.atY(y);
                h.assertTrue(!permits(terrain, placed, pos.north(16)) && permits(terrain, placed, pos.north(17)),
                        "Only the horizontal candidate is reliable for " + placed);
            }
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void unaffectedFeaturesAndUnboundWorldsKeepNativeBehavior(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        var plains = access.registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS).value().getGenerationSettings();
        h.assertTrue(plains.features().get(Decoration.LOCAL_MODIFICATIONS.ordinal()).stream().anyMatch(p -> p.is(CavePlacements.AMETHYST_GEODE))
                && plains.features().get(Decoration.TOP_LAYER_MODIFICATION.ordinal()).stream().anyMatch(p -> p.is(MiscOverworldPlacements.FREEZE_TOP_LAYER)),
                "Geodes and top-layer processing retain their original holders");
        var vegetation = plains.features().get(Decoration.VEGETAL_DECORATION.ordinal());
        h.assertTrue(vegetation.size() > 0 && vegetation.stream().allMatch(p ->
                        p.value().placement().getLast() == BuenaVegetation.Clearance.INSTANCE
                        && !p.value().placement().contains(RoaTerrainFeatures.Clearance.INSTANCE)),
                "Buena vegetation keeps its own guard");
        var presets = access.registryOrThrow(Registries.WORLD_PRESET);
        var vanilla = presets.getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().overworld();
        var fittoa = presets.getHolderOrThrow(ResourceKey.create(Registries.WORLD_PRESET, BuenaVillageLayout.id("fittoa")))
                .value().createWorldDimensions().overworld();
        var ops = RegistryOps.create(JsonOps.INSTANCE, access);
        var legacyJson = ChunkGenerator.CODEC.encodeStart(ops, fittoa).getOrThrow().getAsJsonObject();
        legacyJson.remove("roa_layout_version");
        var legacy = ChunkGenerator.CODEC.parse(ops, legacyJson).getOrThrow();
        var candidate = guarded(h, Biomes.PLAINS, Decoration.UNDERGROUND_STRUCTURES, CavePlacements.MONSTER_ROOM);
        var pos = example().landmarks().at("west_gate");
        for (var generator : List.of(vanilla, legacy, fittoa)) {
            var context = new PlacementContext(h.getLevel(), generator, Optional.of(candidate));
            var random = RandomSource.create(42);
            h.assertTrue(RoaTerrainFeatures.Clearance.INSTANCE.getPositions(context, random, pos).toList().equals(List.of(pos))
                    && random.nextLong() == RandomSource.create(42).nextLong(), "Inactive worlds pass candidates without consuming randomness");
        }
        h.succeed();
    }

    private RoaDecorationGameTests() {}
}
