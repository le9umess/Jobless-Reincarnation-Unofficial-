package dev.joblessreincarnation.worldgen.roa;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaBiomeGameTests {
    // Seed 42 translated west. Both the grade - 24 threshold and the last meadow column
    // on the west avenue are quart origins in the middle of a section.
    private static final BlockPos ORIGIN = new BlockPos(-255,77,-719);
    private static final BlockPos EDGE = ORIGIN.offset(-125 - 72,3 - 24,87);

    private static RoaEnvironment environment() {
        var gate = ORIGIN.offset(0,4,87);
        return new RoaEnvironment(1,42,new UUID(0,42),-418,0,"v02","biome-fixture",
                new RegionLandmarks(BuenaVillageLayout.id("roa_environment_v1"),42,Map.of(
                        "village_fork",new BlockPos(-394,77,92), "west_bend",new BlockPos(-544,79,92),
                        "avenue_bend",gate.west(305), "west_gate",gate, "city_origin",ORIGIN)));
    }

    @GameTest(template="empty", batch="roaBiome")
    public static void meadowFollowsTheOuterEdgeButNotTheVillageRoad(GameTestHelper h) {
        var terrain = RoaTerrain.of(environment());
        int x = EDGE.getX(), y = EDGE.getY(), z = EDGE.getZ();
        h.assertTrue(terrain.meadowAt(ORIGIN.getX(),y,ORIGIN.getZ()) && !terrain.meadowAt(ORIGIN.getX(),y-1,ORIGIN.getZ()),
                "Interior climate starts at grade minus 24");
        h.assertTrue(terrain.meadowAt(x,y,z) && !terrain.meadowAt(x-1,y,z) && !terrain.meadowAt(x,y-1,z),
                "West avenue includes offset 72 but not 73 or the deeper cave");
        h.assertTrue(terrain.touchesMeadow(new ChunkPos(EDGE)) && !terrain.touchesMeadow(new ChunkPos(EDGE.west(16)))
                && terrain.column(x-16,z).road(), "Road continues west beyond the biome overlay");
        int east = ORIGIN.getX()+175+31+72;
        h.assertTrue(terrain.meadowAt(east,y,z) && !terrain.meadowAt(east+1,y,z), "East outer shoulder plus 72");
        int knoll = ORIGIN.getZ()+176+21+72;
        h.assertTrue(terrain.meadowAt(ORIGIN.getX()+74,y,knoll) && !terrain.meadowAt(ORIGIN.getX()+74,y,knoll+1),
                "Southern knoll uses its own radius");
        h.succeed();
    }

    private static ProtoChunk fresh(ServerLevel level, ChunkPos at) {
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var cave = registry.getHolderOrThrow(Biomes.LUSH_CAVES);
        var snow = registry.getHolderOrThrow(Biomes.SNOWY_SLOPES);
        var chunk = new ProtoChunk(at,UpgradeData.EMPTY,level,registry,null) {
            @Override public void fillBiomesFromNoise(BiomeResolver resolver, Climate.Sampler sampler) {
                // Distinct sentinel rows model a blended palette that cannot be reproduced by
                // re-querying the biome source. All other samples come from the real generator.
                super.fillBiomesFromNoise((x,y,z,climate) -> {
                    if (y == QuartPos.fromBlock(EDGE.getY())-1) return cave;
                    if (x == QuartPos.fromBlock(EDGE.getX())-1) return snow;
                    return resolver.getNoiseBiome(x,y,z,climate);
                },sampler);
            }
        };
        chunk.setPersistedStatus(ChunkStatus.STRUCTURE_REFERENCES);
        return chunk;
    }

    @GameTest(template="empty", batch="roaBiome")
    @SuppressWarnings("unchecked")
    public static void nativeBiomeFillKeepsCavesAndBlendedQuartsAcrossNegativeCoordinates(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var access = level.registryAccess();
        var preset = access.registryOrThrow(Registries.WORLD_PRESET)
                .getHolderOrThrow(ResourceKey.create(Registries.WORLD_PRESET,BuenaVillageLayout.id("fittoa")));
        var generator = (FittoaChunkGenerator)preset.value().createWorldDimensions().overworld();
        var ops = RegistryOps.create(JsonOps.INSTANCE,access);
        var old = ChunkGenerator.CODEC.encodeStart(ops,generator).getOrThrow().getAsJsonObject();
        old.remove("roa_layout_version");
        var legacy = ChunkGenerator.CODEC.parse(ops,old).getOrThrow();
        var meadow = ResourceKey.create(Registries.BIOME,BuenaVillageLayout.id("fittoa_meadow"));
        var settings = generator.generatorSettings().value();
        var noises = access.lookupOrThrow(Registries.NOISE);
        var active = RandomState.create(settings,noises,42);
        var inactive = RandomState.create(settings,noises,42);
        // No level chunk lookups from the noise worker, including Beardifier's structure query.
        var structures = new StructureManager(level,level.getServer().getWorldData().worldGenOptions(),null) {
            @Override public List<StructureStart> startsForStructure(ChunkPos at, Predicate<Structure> predicate) {
                return List.of();
            }
        };
        // Scope the live registration to a new fixture state, never the server level's state.
        var field = RoaEnvironmentData.class.getDeclaredField("ACTIVE");
        field.setAccessible(true);
        var registry = (Map<RandomState,RoaEnvironment>)field.get(null);
        registry.put(active,environment());
        try {
            for (var pos : List.of(EDGE,EDGE.west(16),ORIGIN.offset(80,0,80))) {
                var at = new ChunkPos(pos);
                var changed = fresh(level,at);
                var unbound = fresh(level,at);
                var previous = fresh(level,at);
                var overlaid = generator.createBiomes(active,Blender.empty(),structures,changed);
                var control = generator.createBiomes(inactive,Blender.empty(),structures,unbound);
                var oldWorld = legacy.createBiomes(active,Blender.empty(),structures,previous);
                h.assertTrue(overlaid.join()==changed && control.join()==unbound && oldWorld.join()==previous,
                        "Each future completes its own chunk");
                for (var chunk : List.of(changed,unbound,previous)) chunk.setPersistedStatus(ChunkStatus.BIOMES);
                int cells = 0;
                for (int x=at.getMinBlockX();x<=at.getMaxBlockX();x+=4)
                    for (int z=at.getMinBlockZ();z<=at.getMaxBlockZ();z+=4)
                        for (int y=changed.getMinBuildHeight();y<changed.getMaxBuildHeight();y+=4) {
                            int qx=QuartPos.fromBlock(x), qy=QuartPos.fromBlock(y), qz=QuartPos.fromBlock(z);
                            var original=unbound.getNoiseBiome(qx,qy,qz);
                            var result=changed.getNoiseBiome(qx,qy,qz);
                            // These three chunks lie on the avenue's flat west edge, its continuation, or in the city.
                            boolean inside = x >= EDGE.getX() && y >= EDGE.getY();
                            if (inside) cells++;
                            h.assertTrue(previous.getNoiseBiome(qx,qy,qz).equals(original) && !original.is(meadow)
                                    && (inside ? result.is(meadow) : result.equals(original)),
                                    "Unexpected quart at "+x+","+y+","+z);
                        }
                if (pos.equals(EDGE)) h.assertTrue(cells>0 && cells<16*(changed.getHeight()/4), "Boundary chunk contains both climates");
            }

            for (var status : List.of(ChunkStatus.BIOMES,ChunkStatus.FULL,ChunkStatus.STRUCTURE_REFERENCES)) {
                var protectedChunk = fresh(level,new ChunkPos(EDGE));
                protectedChunk.setPersistedStatus(status);
                if (status==ChunkStatus.STRUCTURE_REFERENCES) protectedChunk.setData(ModAttachments.ROA_CHUNK,new CompoundTag());
                var section = protectedChunk.getSection(protectedChunk.getSectionIndex(EDGE.getY()));
                var original = section.getBiomes();
                generator.createBiomes(active,Blender.empty(),structures,protectedChunk).join();
                h.assertTrue(section.getBiomes()==original,"Already generated or receipted section was left intact");
            }
        } finally {
            registry.remove(active);
        }
        h.succeed();
    }

    private RoaBiomeGameTests() {}
}
