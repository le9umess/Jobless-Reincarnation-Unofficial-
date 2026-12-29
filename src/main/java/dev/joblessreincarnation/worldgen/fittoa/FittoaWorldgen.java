package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class FittoaWorldgen {
    private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> GENERATORS=DeferredRegister.create(Registries.CHUNK_GENERATOR,JoblessReincarnation.MOD_ID);
    private static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOMES=DeferredRegister.create(Registries.BIOME_SOURCE,JoblessReincarnation.MOD_ID);
    private static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITIES=DeferredRegister.create(Registries.DENSITY_FUNCTION_TYPE,JoblessReincarnation.MOD_ID);
    public static void register(IEventBus bus) {
        GENERATORS.register("fittoa",()->FittoaChunkGenerator.TYPE);
        BIOMES.register("fittoa",()->FittoaBiomes.CODEC);
        DENSITIES.register("fittoa_surface",()->FittoaDensity.TYPE);
        DENSITIES.register("atlas_temperature",()->AtlasTemperature.TYPE);
        GENERATORS.register(bus); BIOMES.register(bus); DENSITIES.register(bus);
    }
    private FittoaWorldgen(){}
}
