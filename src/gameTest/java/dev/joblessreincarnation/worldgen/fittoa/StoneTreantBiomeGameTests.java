package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.MobSpawnSettings;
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

/** Detached Fittoa BIOMES palettes; the live GameTest world's generator and RandomState are never bound. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantBiomeGameTests {
    private static final ResourceKey<Biome> CANYON = ResourceKey.create(Registries.BIOME, id("demon_rift_canyon"));

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    @GameTest(template = "empty", batch = "treantBiomes")
    public static void primaryGravelBankUsesTheGeneratedCanyonMonsterTable(GameTestHelper h) {
        var survey = new Survey(h, 945601272413284209L, new BlockPos(8168, 86, -3177));
        survey.check(h, survey.feet, new BlockPos(2041, 21, -795));
        h.succeed();
    }

    @GameTest(template = "empty", batch = "treantBiomes")
    public static void negativeGravelBankUsesTheCorrectQuartAcrossTheSeam(GameTestHelper h) {
        var survey = new Survey(h, -42L, new BlockPos(-3345, 88, -8217));
        var selected = new BlockPos(-837, 21, -2055);
        survey.check(h, survey.feet, selected);
        // One block east the feet belong to chunk -209 but the winning sample still belongs to -210.
        var east = survey.feet.east();
        h.assertFalse(new ChunkPos(east).equals(new ChunkPos(survey.feet)), "Exercise a real negative seam");
        survey.check(h, east, selected);
        h.succeed();
    }

    private static final class Survey implements BiomeManager.NoiseBiomeSource {
        final long seed;
        final BlockPos feet;
        final FittoaChunkGenerator generator;
        final RandomState state;
        final RandomState unbound;
        final BiomeManager manager;
        final Map<ChunkPos, ProtoChunk> chunks = new HashMap<>();
        final StructureManager structures;
        BlockPos selected;

        Survey(GameTestHelper h, long seed, BlockPos feet) {
            this.seed = seed;
            this.feet = feet;
            var level = h.getLevel();
            var access = level.registryAccess();
            var preset = access.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolderOrThrow(ResourceKey.create(Registries.WORLD_PRESET, id("fittoa")));
            var template = preset.value().createWorldDimensions().overworld();
            var ops = RegistryOps.create(JsonOps.INSTANCE, access);
            var json = ChunkGenerator.CODEC.encodeStart(ops, template).getOrThrow();
            generator = (FittoaChunkGenerator) ChunkGenerator.CODEC.parse(ops, json).getOrThrow();
            h.assertTrue(generator != template && generator != level.getChunkSource().getGenerator()
                    && generator.atlasVersion() == DemonAtlas.VERSION, "Independent current Fittoa preset");
            var settings = generator.generatorSettings().value();
            var noises = access.lookupOrThrow(Registries.NOISE);
            state = RandomState.create(settings, noises, seed);
            unbound = RandomState.create(settings, noises, seed);
            var surface = new IslandSurface(new DemonAtlas(seed), true, new UUID(0x545245414E54L, seed));
            generator.bindContinent(state, surface);
            h.assertTrue(generator.islands(state) == surface && generator.islands(unbound) == null
                    && state != level.getChunkSource().randomState(), "Only the fixture state carries this atlas");

            var column = generator.getBaseColumn(feet.getX(), feet.getZ(), level, state);
            h.assertTrue(column.getBlock(feet.getY() - 1).is(DemonBlocks.get("gravel_wash_stone"))
                    && column.getBlock(feet.getY()).isAir(), "Actual gravel surface at " + feet);
            var origin = new ChunkPos(feet);
            var biomes = access.registryOrThrow(Registries.BIOME);
            for (int x = origin.x - 1; x <= origin.x + 1; x++) {
                for (int z = origin.z - 1; z <= origin.z + 1; z++) {
                    var at = new ChunkPos(x, z);
                    var chunk = new ProtoChunk(at, UpgradeData.EMPTY, level, biomes, null);
                    chunk.setPersistedStatus(ChunkStatus.STRUCTURE_REFERENCES);
                    chunks.put(at, chunk);
                }
            }
            structures = new LocalStructures(level, chunks);
            for (var chunk : chunks.values()) {
                var filled = generator.createBiomes(state, Blender.empty(), structures, chunk).join();
                h.assertTrue(filled == chunk, "BIOMES must populate the requested chunk " + chunk.getPos());
                chunk.setPersistedStatus(ChunkStatus.BIOMES);
            }
            manager = new BiomeManager(this, BiomeManager.obfuscateSeed(seed));
        }

        @Override public Holder<Biome> getNoiseBiome(int x, int y, int z) {
            selected = new BlockPos(x, y, z);
            var at = new ChunkPos(QuartPos.toBlock(x) >> 4, QuartPos.toBlock(z) >> 4);
            var chunk = chunks.get(at);
            if (chunk == null) throw new AssertionError("Quart outside the detached palette " + selected);
            return chunk.getNoiseBiome(x, y, z);
        }

        void check(GameTestHelper h, BlockPos pos, BlockPos expected) {
            selected = null;
            var biome = manager.getBiome(pos);
            String where = "seed=" + seed + " feet=" + pos + " quart=" + selected + " biome=" + biome.unwrapKey();
            h.assertValueEqual(selected, expected, where);
            h.assertTrue(biome.is(CANYON), where);
            h.assertTrue(chunks.size() == 9 && chunks.values().stream().allMatch(chunk ->
                    chunk.getPersistedStatus().isOrAfter(ChunkStatus.BIOMES)), "Missing neighbouring BIOMES palettes");
            var source = generator.getBiomeSource();
            int x = selected.getX(), y = selected.getY(), z = selected.getZ();
            h.assertTrue(source.getNoiseBiome(x, y, z, state.sampler()).value() == biome.value(), "Source vs palette " + where);
            h.assertFalse(source.getNoiseBiome(x, y, z, unbound.sampler()).is(CANYON), "Atlas leaked " + where);
            checkTable(h, biome.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap(), where);
            checkTable(h, generator.getMobsAt(biome, structures, MobCategory.MONSTER, pos).unwrap(), where);
        }
    }

    private static void checkTable(GameTestHelper h, List<MobSpawnSettings.SpawnerData> entries, String where) {
        h.assertTrue(entries.size() == 2, "Unexpected monster pool " + where);
        var wolf = entries.get(1);
        h.assertTrue(wolf.type == BuiltInRegistries.ENTITY_TYPE.getOptional(id("acid_wolf")).orElseThrow()
                && wolf.type.getCategory() == MobCategory.MONSTER && wolf.getWeight().asInt() == 1
                && wolf.minCount == 1 && wolf.maxCount == 1, "Wrong acid wolf entry " + where);
        var treant = BuiltInRegistries.ENTITY_TYPE.getOptional(id("stone_treant")).orElseThrow();
        var row = entries.getFirst();
        h.assertTrue(row.type == treant && row.type.getCategory() == MobCategory.MONSTER
                && row.getWeight().asInt() == 1 && row.minCount == 1 && row.maxCount == 1, "Wrong treant entry " + where);
    }

    /** Keep Beardifier and spawn override queries inside the same structure-free detached chunks. */
    private static final class LocalStructures extends StructureManager {
        private final Map<ChunkPos, ProtoChunk> chunks;

        LocalStructures(ServerLevel level, Map<ChunkPos, ProtoChunk> chunks) {
            super(level, level.getServer().getWorldData().worldGenOptions(), null);
            this.chunks = chunks;
        }

        @Override public List<StructureStart> startsForStructure(ChunkPos pos, Predicate<Structure> predicate) {
            var chunk = chunks.get(pos);
            if (chunk == null || !chunk.getAllReferences().isEmpty()) throw new AssertionError("Unexpected references " + pos);
            return chunk.getAllStarts().entrySet().stream().filter(e -> predicate.test(e.getKey()))
                    .map(Map.Entry::getValue).filter(StructureStart::isValid).toList();
        }

        @Override public Map<Structure, LongSet> getAllStructuresAt(BlockPos pos) {
            return chunks.get(new ChunkPos(pos)).getAllReferences();
        }
    }
}
