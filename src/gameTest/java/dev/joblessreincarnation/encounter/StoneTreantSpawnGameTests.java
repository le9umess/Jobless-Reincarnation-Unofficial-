package dev.joblessreincarnation.encounter;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantSpawnGameTests {
    private static final ResourceLocation ID = id("stone_treant");
    private static final ResourceKey<Biome> CANYON = biome("demon_rift_canyon");
    private static final List<String> ISLANDS = List.of("demon_salt_coast", "demon_salt_badlands",
            "demon_ochre_mesa", "demon_rift_canyon", "demon_blackridge_rim");

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static ResourceKey<Biome> biome(String path) {
        return ResourceKey.create(Registries.BIOME, id(path));
    }

    private static void onlyTreant(GameTestHelper h, List<MobSpawnSettings.SpawnerData> entries) {
        h.assertTrue(entries.size() == 2 && entries.get(1).type == ModContent.ACID_WOLF.get()
                && entries.get(1).getWeight().asInt() == 1 && entries.get(1).minCount == 1 && entries.get(1).maxCount == 1,
                "Canyon has one treant entry and one solitary acid wolf entry");
        var e = entries.getFirst();
        h.assertTrue(e.type == ModContent.STONE_TREANT.get() && e.getWeight().asInt() == 1
                && e.minCount == 1 && e.maxCount == 1, "Expected weight 1 and one treant per selected group");
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void treantRegistryAndNativePlacement(GameTestHelper h) {
        EntityType<StoneTreantEntity> type = ModContent.STONE_TREANT.get();
        h.assertTrue(BuiltInRegistries.ENTITY_TYPE.getOptional(ID).orElseThrow() == type, "Registry id mismatch");
        h.assertTrue(type.getCategory() == MobCategory.MONSTER && type.canSummon() && !type.canSpawnFarFromPlayer(),
                "NaturalSpawner requires a summonable, ordinary-range monster");
        h.assertTrue(SpawnPlacements.hasPlacement(type)
                && SpawnPlacements.getPlacementType(type) == SpawnPlacementTypes.ON_GROUND
                && SpawnPlacements.getHeightmapType(type) == Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                "Missing native spawn placement or wrong ground/heightmap");
        // Construct without joining the world. A persistent mob would escape vanilla population accounting.
        var mob = type.create(h.getLevel());
        h.assertTrue(mob != null && mob.getType() == type && !mob.isPersistenceRequired()
                && !mob.requiresCustomPersistence(), "Detached treant must use the vanilla mob cap");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void treantNativeGroundCheckIsNotIslandPermission(GameTestHelper h) {
        var type = ModContent.STONE_TREANT.get();
        var level = h.getLevel();
        var cell = new BlockPos(2, 2, 2);
        var feet = h.absolutePos(cell);
        h.setBlock(cell.below(), DemonBlocks.get("gravel_wash_stone"));
        h.setBlock(cell, Blocks.AIR);
        h.setBlock(cell.above(), Blocks.AIR);
        h.assertTrue(SpawnPlacements.isSpawnPositionOk(type, level, feet),
                "Real dry gravel and two air blocks must pass the ON_GROUND phase");
        rejects(h, level, MobSpawnType.NATURAL, feet);
        h.setBlock(cell.above(), Blocks.STONE);
        h.assertFalse(SpawnPlacements.isSpawnPositionOk(type, level, feet), "Solid head obstruction");
        h.setBlock(cell.above(), Blocks.AIR);
        h.setBlock(cell, Blocks.WATER);
        h.assertFalse(SpawnPlacements.isSpawnPositionOk(type, level, feet), "Fluid in the feet cell");
        h.setBlock(cell, Blocks.AIR);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void treantOnlyInOneActualBiomeTable(GameTestHelper h) {
        var level = h.getLevel();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (var entry : biomes.entrySet()) {
            var biome = entry.getValue();
            for (var settings : List.of(biome.modifiableBiomeInfo().getOriginalBiomeInfo().mobSpawnSettings(),
                    biome.getMobSettings())) {
                for (var category : MobCategory.values()) {
                    var entries = settings.getMobs(category).unwrap();
                    if (entry.getKey().equals(CANYON) && category == MobCategory.MONSTER) onlyTreant(h, entries);
                    else h.assertFalse(entries.stream().anyMatch(e -> e.type == ModContent.STONE_TREANT.get()),
                            "Treant leaked into " + entry.getKey() + "/" + category);
                }
            }
        }
        for (String name : ISLANDS) {
            var b = biomes.getHolderOrThrow(biome(name)).value();
            var original = b.modifiableBiomeInfo().getOriginalBiomeInfo().mobSpawnSettings();
            h.assertTrue(original.getEntityTypes().isEmpty(), "Unexpected biome spawn costs in " + name);
            for (var category : MobCategory.values())
                if ((name.equals("demon_salt_badlands") || name.equals("demon_ochre_mesa")) && category == ModContent.GREAT_TORTOISE.get().getCategory())
                    h.assertTrue(rows(original,category).equals(List.of(id("great_tortoise") + "/1/3/3")), "Three site attempts for one grazer");
                else if (name.equals("demon_salt_badlands") && category == MobCategory.MONSTER)
                    h.assertTrue(rows(original,category).equals(List.of(id("acid_wolf") + "/1/1/1")), "Salt wash predator");
                else if (name.equals("demon_ochre_mesa") && category == MobCategory.MONSTER)
                    h.assertTrue(rows(original, category).equals(List.of(id("pax_coyote") + "/1/1/1",
                            id("acid_wolf") + "/1/1/1")), "One wild pack seed and one acid wolf");
                else if (!biome(name).equals(CANYON) || category != MobCategory.MONSTER)
                    h.assertTrue(original.getMobs(category).isEmpty(), "Changed island table " + name + "/" + category);
        }
        var meadow = biomes.getHolderOrThrow(biome("fittoa_meadow")).value()
                .modifiableBiomeInfo().getOriginalBiomeInfo().mobSpawnSettings();
        h.assertTrue(rows(meadow, MobCategory.MONSTER).equals(List.of(
                "spider/100/4/4", "zombie/95/4/4", "zombie_villager/5/1/1", "skeleton/100/4/4",
                "creeper/100/4/4", "slime/100/4/4", "enderman/10/1/4", "witch/5/1/1")),
                "The original Fittoa meadow monster pool changed");
        h.assertTrue(rows(meadow, MobCategory.CREATURE).equals(List.of("sheep/12/4/4", "pig/10/4/4",
                "chicken/10/4/4", "cow/8/4/4", "horse/5/2/6", "donkey/1/1/3"))
                && rows(meadow, MobCategory.AMBIENT).equals(List.of("bat/10/8/8"))
                && rows(meadow, MobCategory.UNDERGROUND_WATER_CREATURE).equals(List.of("glow_squid/10/4/6")),
                "The original Fittoa meadow wildlife changed");
        // Exercise the same generator and NeoForge list lookup as the ordinary branch of
        // NaturalSpawner.mobsAt. Supply a canyon holder in a loaded test cell; never spawn a mob.
        var feet = h.absolutePos(new BlockPos(2, 2, 2));
        var category = MobCategory.MONSTER;
        var list = level.getChunkSource().getGenerator().getMobsAt(biomes.getHolderOrThrow(CANYON),
                level.structureManager(), category, feet);
        onlyTreant(h, EventHooks.getPotentialSpawns(level, category, feet, list).unwrap());
        h.succeed();
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void greatTortoiseHasAnIndependentFriendlyBudget(GameTestHelper h) {
        var type = ModContent.GREAT_TORTOISE.get();
        var kind = type.getCategory();
        String name = id("great_tortoise").toString();
        // NaturalSpawner tries lateral offsets until the first success, then checks the cluster cap.
        var tortoise = type.create(h.getLevel());
        h.assertTrue(tortoise != null && tortoise.getMaxSpawnClusterSize() == 1
                && EventHooks.getMaxSpawnClusterSize(tortoise) == 1, "Each native pass must stop at one tortoise");
        h.assertTrue(kind != MobCategory.CREATURE && kind.getSerializedName().equals(name)
                && kind.isFriendly() && kind.isPersistent()
                && kind.getMaxInstancesPerChunk() == 4 && kind.getDespawnDistance() == 128
                && kind.getNoDespawnDistance() == 32, "Independent friendly population with vanilla cadence");
        var encoded = MobCategory.CODEC.encodeStart(JsonOps.INSTANCE, kind).getOrThrow();
        h.assertTrue(encoded.getAsString().equals(name) && MobCategory.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow() == kind,
                "The category must round-trip through biome data");
        h.assertTrue(EntityType.SHEEP.getCategory() == MobCategory.CREATURE
                && MobCategory.CREATURE.getMaxInstancesPerChunk() == 10, "Never borrow the farm animal pool");
        var level = h.getLevel();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var feet = h.absolutePos(new BlockPos(2, 2, 2));
        for (var entry : biomes.entrySet()) {
            var key = entry.getKey();
            boolean permitted = key.equals(biome("demon_salt_badlands")) || key.equals(biome("demon_ochre_mesa"));
            for (var settings : List.of(entry.getValue().modifiableBiomeInfo().getOriginalBiomeInfo().mobSpawnSettings(),
                    entry.getValue().getMobSettings())) {
                h.assertTrue(rows(settings, kind).equals(permitted ? List.of(name + "/1/3/3") : List.of()),
                        "Unexpected tortoise pool in " + key);
                for (var other : MobCategory.values()) {
                    if (other != kind) h.assertFalse(settings.getMobs(other).unwrap().stream().anyMatch(e -> e.type == type),
                            "Tortoise still appears in another pool " + key + " / " + other);
                }
            }
            if (permitted) {
                var pool = level.getChunkSource().getGenerator().getMobsAt(biomes.getHolderOrThrow(key),
                        level.structureManager(), kind, feet);
                var actual = EventHooks.getPotentialSpawns(level, kind, feet, pool).unwrap();
                h.assertTrue(actual.size() == 1 && actual.getFirst().type == type
                        && actual.getFirst().minCount == 3 && actual.getFirst().maxCount == 3,
                        "Generator lost grazer attempts in " + key);
            }
        }
        h.succeed();
    }

    private static List<String> rows(MobSpawnSettings settings, MobCategory category) {
        return settings.getMobs(category).unwrap().stream().map(e -> {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(e.type);
            return (id.getNamespace().equals("minecraft") ? id.getPath() : id.toString())
                    + "/" + e.getWeight().asInt() + "/" + e.minCount + "/" + e.maxCount;
        }).toList();
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void treantVanillaAndPreAtlasPresetsHaveNoCanyon(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        var presets = access.registryOrThrow(Registries.WORLD_PRESET);
        var normal = presets.getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().overworld();
        var preset = ResourceKey.create(Registries.WORLD_PRESET, id("fittoa"));
        var current = (FittoaChunkGenerator) presets.getHolderOrThrow(preset).value().createWorldDimensions().overworld();
        var ops = RegistryOps.create(JsonOps.INSTANCE, access);
        var serialized = ChunkGenerator.CODEC.encodeStart(ops, current).getOrThrow().getAsJsonObject();
        h.assertTrue(serialized.remove("demon_atlas") != null, "Expected a current atlas field");
        var legacy = (FittoaChunkGenerator) ChunkGenerator.CODEC.parse(ops, serialized).getOrThrow();
        h.assertTrue(legacy.atlasVersion() == 0 && current.atlasVersion() == DemonAtlas.VERSION,
                "Missing field must decode as the pre-atlas generator");
        for (var g : List.of(normal, legacy))
            h.assertFalse(g.getBiomeSource().possibleBiomes().stream().anyMatch(b -> b.is(CANYON)),
                    "Canyon on the ordinary or pre-atlas biome source");
        h.assertTrue(current.getBiomeSource().possibleBiomes().stream().anyMatch(b -> b.is(CANYON)),
                "New atlas generator must advertise the canyon");
        h.succeed();
    }

    private static void rejects(GameTestHelper h, ServerLevel level, MobSpawnType reason, BlockPos feet) {
        var type = ModContent.STONE_TREANT.get();
        h.assertFalse(StoneTreantSpawns.allowed(type, level, reason, feet, RandomSource.create(47L)),
                "Direct predicate accepted " + reason + " in " + level.dimension());
        h.assertFalse(SpawnPlacements.checkSpawnRules(type, level, reason, feet, RandomSource.create(47L)),
                "Native dispatch accepted " + reason + " in " + level.dimension());
    }

    @GameTest(template = "empty", batch = "treantSpawn04")
    public static void treantRejectsForeignReasonsAndColdOrUnverifiedWorlds(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var server = level.getServer();
        h.assertTrue(server instanceof GameTestServer && server.isSameThread() && level == server.overworld()
                && DemonWorlds.phase(level) == Phase.LEGACY, "Only run in the detached test overworld");
        var rule = level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING);
        boolean previous = rule.get();
        var atlas = new DemonAtlas(level.getSeed());
        var at = atlas.marks().getFirst();
        var cold = new BlockPos(at.x(), 75, at.z());
        var source = level.getChunkSource();
        var near = h.absolutePos(new BlockPos(2, 2, 2));
        h.assertTrue(source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null, "Expected a cold distant column");
        try {
            // GameTestServer normally disables doMobSpawning. Never leave a changed rule across ticks.
            rule.set(false, null);
            rejects(h, level, MobSpawnType.NATURAL, near);
            rule.set(true, null);
            rejects(h, level, MobSpawnType.NATURAL, near);
            rejects(h, level, MobSpawnType.NATURAL, cold);
            for (var phase : List.of(Phase.INVALID, Phase.SEALED, Phase.OPEN)) {
                DemonMusicAdmission.check(level, phase, atlas, phase == Phase.SEALED, () ->
                        rejects(h, level, MobSpawnType.NATURAL, cold));
            }
            DemonMusicAdmission.check(level, Phase.OPEN, new DemonAtlas(level.getSeed() ^ 1L), true, () ->
                    rejects(h, level, MobSpawnType.NATURAL, cold));
            DemonMusicAdmission.check(level, Phase.OPEN, atlas, true, () -> {
                for (var reason : MobSpawnType.values())
                    if (reason != MobSpawnType.NATURAL) rejects(h, level, reason, near);
                rejects(h, level, MobSpawnType.NATURAL, near);
                rejects(h, level, MobSpawnType.NATURAL, cold);
                for (var key : List.of(Level.NETHER, Level.END)) {
                    var other = server.getLevel(key);
                    h.assertTrue(other != null, "Expected stock dimensions");
                    rejects(h, other, MobSpawnType.NATURAL, near);
                }
            });
        } finally {
            rule.set(previous, null);
        }
        h.assertTrue(rule.get() == previous && DemonWorlds.phase(level) == Phase.LEGACY, "Restore isolated gates");
        h.assertTrue(source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null, "A predicate fetched a remote chunk");
        h.succeed();
    }
}
