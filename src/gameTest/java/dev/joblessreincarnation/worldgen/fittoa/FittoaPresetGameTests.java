package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.WorldPresetTags;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FittoaPresetGameTests {
    private static final ResourceKey<WorldPreset> PRESET=ResourceKey.create(Registries.WORLD_PRESET,BuenaVillageLayout.id("fittoa"));

    @GameTest(template="empty")
    public static void optionalPresetUsesNewProfileAndReopensOldGenerators(GameTestHelper h) {
        var registries=h.getLevel().registryAccess();
        var registry=registries.registryOrThrow(Registries.WORLD_PRESET);
        var chosen=registry.getHolderOrThrow(PRESET);
        var vanilla=registry.getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions();
        var dimensions=chosen.value().createWorldDimensions();
        var ops=RegistryOps.create(JsonOps.INSTANCE,registries);
        h.assertTrue(chosen.is(WorldPresetTags.NORMAL) && registry.getTagOrEmpty(WorldPresetTags.NORMAL).iterator().next().is(WorldPresets.NORMAL)
                        && !(vanilla.overworld() instanceof FittoaChunkGenerator), "Fittoa is selectable in addition to the default Overworld");
        for(var key:List.of(LevelStem.NETHER,LevelStem.END)) {
            h.assertTrue(LevelStem.CODEC.encodeStart(ops,dimensions.get(key).orElseThrow()).getOrThrow().equals(
                    LevelStem.CODEC.encodeStart(ops,vanilla.get(key).orElseThrow()).getOrThrow()),"Unchanged vanilla "+key);
        }
        var json=ChunkGenerator.CODEC.encodeStart(ops,dimensions.overworld()).getOrThrow().getAsJsonObject();
        h.assertTrue(json.get("surface_version").getAsInt()==4 && json.get("farmstead_version").getAsInt()==2,"New world uses v4 and R2");
        var restored=(FittoaChunkGenerator)ChunkGenerator.CODEC.parse(ops,json).getOrThrow();
        var noises=registries.lookupOrThrow(Registries.NOISE);
        long seed=4885453929466243787L;
        var wired=RandomState.create(restored.generatorSettings().value(),noises,seed);
        var layout=restored.layout(wired);
        var first=(FittoaChunkGenerator)dimensions.overworld();
        var saved=first.layout(RandomState.create(first.generatorSettings().value(),noises,seed)).landmarks();
        restored.restoreLandmarks(wired,saved);
        h.assertTrue(saved.equals(layout.landmarks()) && (layout.field().getZ()-175)%8==0,"Reread preset reproduces its landmark grid");
        json.remove("roa_layout_version");
        json.addProperty("surface_version",3);
        for(int version=0;version<=2;version++) {
            if(version==0)json.remove("farmstead_version");else json.addProperty("farmstead_version",version);
            var old=(FittoaChunkGenerator)ChunkGenerator.CODEC.parse(ops,json).getOrThrow();
            var oldState=RandomState.create(old.generatorSettings().value(),noises,seed);
            var terrain=old.layout(oldState);
            h.assertTrue(terrain.field().equals(new BlockPos(137,82,289)) && terrain.spawn().equals(new BlockPos(73,71,354)),
                    "Surface v3 retains historical geography independently of farm version");
            var farms=old.farmsteads(oldState);
            if(version==0)h.assertTrue(farms.isEmpty(),"Pre-farm save stays off");
            else h.assertTrue(farms.size()==1 && farms.getFirst().gate().equals(version==1?new BlockPos(33,75,191):new BlockPos(14,69,299)),
                    "Historical farm version "+version+" keeps its real gate");
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void distantSurfaceAndBiomeUseVanillaSeed(GameTestHelper h) {
        var level=h.getLevel();
        var access=level.registryAccess();
        var presets=access.registryOrThrow(Registries.WORLD_PRESET);
        var fixed=(FittoaChunkGenerator)presets.getHolderOrThrow(PRESET).value().createWorldDimensions().overworld();
        var vanilla=(NoiseBasedChunkGenerator)presets.getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().overworld();
        for(long seed:List.of(42L,945601272413284209L)) {
            var a=RandomState.create(fixed.generatorSettings().value(),access.lookupOrThrow(Registries.NOISE),seed);
            var b=RandomState.create(vanilla.generatorSettings().value(),access.lookupOrThrow(Registries.NOISE),seed);
            for(var point:List.of(new BlockPos(900,72,520),new BlockPos(-640,72,-724))) {
                int x=point.getX(),z=point.getZ();
                h.assertTrue(fixed.region().weight(x,z)==0 && fixed.getBaseHeight(x,z,Heightmap.Types.WORLD_SURFACE_WG,level,a)
                        ==vanilla.getBaseHeight(x,z,Heightmap.Types.WORLD_SURFACE_WG,level,b),"Exterior height matches default generator");
                h.assertTrue(fixed.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),18,QuartPos.fromBlock(z),a.sampler())
                        .equals(vanilla.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),18,QuartPos.fromBlock(z),b.sampler())),
                        "Exterior biome matches default generator");
            }
        }
        h.succeed();
    }
}
