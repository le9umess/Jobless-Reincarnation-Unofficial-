package dev.joblessreincarnation.worldgen.roa;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.worldgen.ModStructures;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.common.world.ModifiableBiomeInfo;

/** Neighbouring chunks can decorate an already assembled city. Keep the original feature order
 * and check the final candidate after vanilla placement. BuenaVegetation owns the vegetation step. */
public final class RoaTerrainFeatures implements BiomeModifier {
    public static final MapCodec<RoaTerrainFeatures> CODEC = MapCodec.unit(RoaTerrainFeatures::new);
    private final Map<PlacedFeature,Holder<PlacedFeature>> wrapped = new IdentityHashMap<>();

    @Override public void modify(Holder<Biome> biome, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
        if (phase != Phase.AFTER_EVERYTHING) return;
        for (var step : List.of(Decoration.LAKES, Decoration.LOCAL_MODIFICATIONS, Decoration.UNDERGROUND_STRUCTURES,
                Decoration.SURFACE_STRUCTURES, Decoration.UNDERGROUND_ORES, Decoration.FLUID_SPRINGS)) {
            var features = builder.getGenerationSettings().getFeatures(step);
            for (int i = 0; i < features.size(); i++) {
                var placed = features.get(i).value();
                var type = placed.feature().value().feature();
                // Only replace holders for known writers. An arbitrary feature's origin need not be near its writes.
                if (type != Feature.LAKE && type != Feature.ORE && !local(type) && !surface(type)) continue;
                if (placed.placement().contains(Clearance.INSTANCE)) continue;
                features.set(i, wrapped.computeIfAbsent(placed, original -> {
                    var modifiers = new ArrayList<>(original.placement());
                    modifiers.add(Clearance.INSTANCE);
                    return Holder.direct(new PlacedFeature(original.feature(), List.copyOf(modifiers)));
                }));
            }
        }
    }

    private static boolean local(Feature<?> type) {
        return type == Feature.MONSTER_ROOM || type == Feature.SPRING || type == Feature.DISK;
    }

    private static boolean surface(Feature<?> type) {
        return type == Feature.ICEBERG || type == Feature.FOREST_ROCK || type == Feature.ICE_SPIKE || type == Feature.DESERT_WELL;
    }

    @Override public MapCodec<? extends BiomeModifier> codec() { return CODEC; }

    public static final class Clearance extends PlacementFilter {
        private static final int MARGIN = 16;
        static final Clearance INSTANCE = new Clearance();
        public static final MapCodec<Clearance> CODEC = MapCodec.unit(INSTANCE);

        @Override protected boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos pos) {
            if (!(context.generator() instanceof FittoaChunkGenerator fittoa) || fittoa.roaLayoutVersion() != RoaEnvironment.VERSION)
                return true;
            var env = RoaEnvironmentData.active(context.getLevel().getLevel().getChunkSource().randomState());
            return env == null || context.topFeature().isEmpty() || permits(RoaTerrain.of(env), context.topFeature().get(), pos);
        }

        static boolean permits(RoaTerrain terrain, PlacedFeature placed, BlockPos pos) {
            var feature = placed.feature().value();
            var type = feature.feature();
            if (type == Feature.LAKE) return permitsLake(terrain, pos);
            if (type == Feature.ORE && feature.config() instanceof OreConfiguration ore) return permitsOre(terrain, pos, ore.size);

            // Rooms, springs and disks near a foundation get a one-chunk buffer in all three axes.
            // Icebergs instead replace the bottom-section candidate Y with sea level. Rocks, spikes
            // and wells search down for ground. For those surface features only X/Z are reliable.
            boolean onSurface = surface(type);
            if (!onSurface && !local(type)) return true;
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            return !terrain.intersectsAuthored(x - MARGIN, onSurface ? Integer.MIN_VALUE : y - MARGIN, z - MARGIN,
                    x + MARGIN, onSurface ? Integer.MAX_VALUE : y + MARGIN, z + MARGIN);
        }

        static boolean permitsLake(RoaTerrain terrain, BlockPos pos) {
            // LakeFeature lowers the candidate by four, then writes its cavity, liquid and lining
            // in a 16 x 8 x 16 positive-offset box. The candidate itself can be outside the city.
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            return !terrain.intersectsAuthored(x, y - 4, z, x + 15, y + 3, z + 15);
        }

        static boolean permitsOre(RoaTerrain terrain, BlockPos pos, int size) {
            // OreFeature.place computes these bounds from the actual configured vein size.
            int sphere = (size + 23) / 16; // ceil(size / 16 + 0.5)
            int side = (size + 7) / 8 + sphere;
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            return !terrain.intersectsAuthored(x - side, y - 2 - sphere, z - side, x + side, y + sphere, z + side);
        }

        @Override public PlacementModifierType<?> type() { return ModStructures.ROA_FEATURE_CLEARANCE.get(); }
    }
}
