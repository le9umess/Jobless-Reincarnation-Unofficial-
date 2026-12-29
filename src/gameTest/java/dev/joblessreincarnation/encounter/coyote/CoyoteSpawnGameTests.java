package dev.joblessreincarnation.encounter.coyote;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real registry, dispatch, entity index and death checks. No atlas substitution or forced chunks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteSpawnGameTests {
    private static final String BATCH = "paxCoyoteSpawn01";
    private static final BlockPos CELL = new BlockPos(2, 2, 2);
    private static final ResourceKey<Biome> MESA = ResourceKey.create(Registries.BIOME, id("demon_ochre_mesa"));

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteRegistersOneNaturalSeed(GameTestHelper h) {
        EntityType<PaxCoyoteEntity> type = ModContent.PAX_COYOTE.get();
        h.assertTrue(BuiltInRegistries.ENTITY_TYPE.getOptional(id("pax_coyote")).orElseThrow() == type
                && type.getCategory() == MobCategory.MONSTER && type.canSummon() && !type.canSpawnFarFromPlayer(),
                "Expected a summonable ordinary-range monster");
        h.assertTrue(SpawnPlacements.hasPlacement(type)
                && SpawnPlacements.getPlacementType(type) == SpawnPlacementTypes.ON_GROUND
                && SpawnPlacements.getHeightmapType(type) == Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                "Missing on-ground registration or wrong heightmap");
        var mob = type.create(h.getLevel());
        h.assertTrue(mob != null && mob.getType() == type && mob.getMaxSpawnClusterSize() == 1,
                "Vanilla must select one seed, not four independent entities");
        h.succeed();
    }

    private static void onlySeed(GameTestHelper h, List<MobSpawnSettings.SpawnerData> pool) {
        h.assertTrue(pool.size() == 2 && pool.get(1).type == ModContent.ACID_WOLF.get()
                && pool.get(1).getWeight().asInt() == 1 && pool.get(1).minCount == 1 && pool.get(1).maxCount == 1,
                "Mesa must contain one coyote seed and one solitary acid wolf entry");
        var entry = pool.getFirst();
        h.assertTrue(entry.type == ModContent.PAX_COYOTE.get() && entry.minCount == 1
                && entry.maxCount == 1 && entry.getWeight().asInt() == 1, "Wrong mesa seed or pack count");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteStaysInTheMesaMonsterPool(GameTestHelper h) {
        var level = h.getLevel();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var mesa = biomes.getHolderOrThrow(MESA);
        for (var entry : biomes.entrySet()) {
            var biome = entry.getValue();
            for (var settings : List.of(biome.modifiableBiomeInfo().getOriginalBiomeInfo().mobSpawnSettings(),
                    biome.getMobSettings())) {
                for (var category : MobCategory.values()) {
                    var list = settings.getMobs(category).unwrap();
                    if (entry.getKey().equals(MESA) && category == MobCategory.MONSTER) onlySeed(h, list);
                    else h.assertFalse(list.stream().anyMatch(row -> row.type == ModContent.PAX_COYOTE.get()),
                            "Coyote in " + entry.getKey() + "/" + category);
                }
            }
        }
        // Native table lookup in a loaded cell. This does not claim the flat test world is a mesa.
        var pos = h.absolutePos(CELL);
        var pool = level.getChunkSource().getGenerator().getMobsAt(mesa, level.structureManager(),
                MobCategory.MONSTER, pos);
        onlySeed(h, EventHooks.getPotentialSpawns(level, MobCategory.MONSTER, pos, pool).unwrap());
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteMesaIsAbsentFromTheNormalPreset(GameTestHelper h) {
        var presets = h.getLevel().registryAccess().registryOrThrow(Registries.WORLD_PRESET);
        var normal = presets.getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().overworld();
        var fittoa = presets.getHolderOrThrow(ResourceKey.create(Registries.WORLD_PRESET, id("fittoa")))
                .value().createWorldDimensions().overworld();
        h.assertFalse(normal.getBiomeSource().possibleBiomes().stream().anyMatch(b -> b.is(MESA)),
                "The ordinary preset acquired the coyote mesa");
        h.assertTrue(fittoa.getBiomeSource().possibleBiomes().stream().anyMatch(b -> b.is(MESA)),
                "The shipped Fittoa preset cannot supply the mesa");
        h.succeed();
    }

    private static void denied(GameTestHelper h, ServerLevel world, BlockPos point, MobSpawnType reason) {
        var type = ModContent.PAX_COYOTE.get();
        String where = reason + " " + world.dimension() + " " + point;
        h.assertFalse(CoyoteSpawns.allowed(type, world, reason, point, RandomSource.create(31L)), "Direct " + where);
        h.assertFalse(SpawnPlacements.checkSpawnRules(type, world, reason, point, RandomSource.create(31L)),
                "Registered " + where);
    }

    private static void cold(GameTestHelper h, ServerLevel world) {
        var point = new BlockPos(986423, 103, -978531);
        var source = world.getChunkSource();
        var chunk = new ChunkPos(point);
        int before = source.getLoadedChunksCount();
        h.assertTrue(source.getChunkNow(chunk.x, chunk.z) == null, "Cold fixture was already loaded");
        for (var reason : MobSpawnType.values()) denied(h, world, point, reason);
        h.assertTrue(source.getChunkNow(chunk.x, chunk.z) == null && source.getLoadedChunksCount() == before,
                "A rejected placement loaded chunks in " + world.dimension());
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteNativeGroundCannotAuthorizeForeignWorlds(GameTestHelper h) {
        var level = h.getLevel();
        var server = level.getServer();
        h.assertTrue(server instanceof GameTestServer && server.isSameThread() && level == server.overworld()
                && DemonWorlds.phase(level) == DemonWorlds.Phase.LEGACY, "Use the untouched GameTest overworld");
        var type = ModContent.PAX_COYOTE.get();
        var feet = h.absolutePos(CELL);
        h.setBlock(CELL, Blocks.AIR);
        h.setBlock(CELL.above(), Blocks.AIR);
        var rule = level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING);
        boolean old = rule.get();
        try {
            rule.set(true, null);
            for (String name : List.of("dry_red_earth", "cracked_red_earth", "coarse_red_sand")) {
                h.setBlock(CELL.below(), DemonBlocks.get(name));
                h.assertTrue(SpawnPlacements.isSpawnPositionOk(type, level, feet), "Expected legal ground: " + name);
                for (var reason : MobSpawnType.values()) denied(h, level, feet, reason);
            }
            h.setBlock(CELL.above(), Blocks.STONE);
            h.assertFalse(SpawnPlacements.isSpawnPositionOk(type, level, feet), "Head obstruction");
            h.setBlock(CELL.above(), Blocks.AIR);
            h.setBlock(CELL, Blocks.WATER);
            h.assertFalse(SpawnPlacements.isSpawnPositionOk(type, level, feet), "Water in feet cell");
            h.setBlock(CELL, Blocks.AIR);
            for (var dimension : List.of(Level.OVERWORLD, Level.NETHER, Level.END)) {
                var world = server.getLevel(dimension);
                h.assertTrue(world != null, "Missing standard dimension " + dimension);
                cold(h, world);
            }
            rule.set(false, null);
            denied(h, level, feet, MobSpawnType.NATURAL);
        } finally {
            rule.set(old, null);
        }
        h.assertTrue(DemonWorlds.phase(level) == DemonWorlds.Phase.LEGACY, "A spawn query admitted the world");
        h.succeed();
    }

    /** Keep every real entity high in one ticking chunk. Move only the query centre for edge cases. */
    private static final class Field implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel world;
        final Vec3 centre;
        final List<Mob> owned = new ArrayList<>();

        Field(GameTestHelper h) {
            this.h = h;
            world = h.getLevel();
            var chunk = new ChunkPos(h.absolutePos(CELL));
            centre = new Vec3(chunk.getMinBlockX() + 7.5, world.getMaxBuildHeight() - 12, chunk.getMinBlockZ() + 7.5);
            h.assertTrue(world.getServer() instanceof GameTestServer && world.getServer().isSameThread()
                    && world.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                    && world.isPositionEntityTicking(BlockPos.containing(centre)), "Expected an active test chunk");
            h.assertTrue(CoyoteSpawns.roomForPack(world, centre, null), "Test population already crowded");
        }

        <T extends Mob> T add(EntityType<T> type, int x, int z) {
            T mob = type.create(world);
            if (mob == null) throw new AssertionError("Failed to construct " + type);
            owned.add(mob);
            mob.setNoGravity(true);
            mob.setNoAi(true);
            mob.setSilent(true);
            mob.moveTo(centre.add(x, 0, z));
            h.assertTrue(world.addFreshEntity(mob) && world.getEntity(mob.getUUID()) == mob && mob.isAlive(),
                    "Entity was not admitted into the test index " + type);
            return mob;
        }

        void dead(Mob mob) {
            mob.setHealth(0);
            h.assertTrue(!mob.isAlive() && !mob.isRemoved() && world.getEntity(mob.getUUID()) == mob
                    && world.getEntitiesOfClass(Mob.class, mob.getBoundingBox(), entity -> entity == mob).contains(mob),
                    "Zero-health control must still be indexed");
        }

        @Override public void close() {
            for (var mob : owned) if (!mob.isRemoved()) mob.discard();
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyotePackRadiusIncludesSixtyFourButNotBoxCorners(GameTestHelper h) {
        try (var f = new Field(h)) {
            var seed = f.add(ModContent.PAX_COYOTE.get(), 0, 0);
            var at = seed.position();
            for (var centre : List.of(at, at.add(64, 0, 0), at.add(0, 0, -64), at.add(0, -64, 0)))
                h.assertFalse(CoyoteSpawns.roomForPack(f.world, centre, null), "Missed live peer at " + centre);
            for (var centre : List.of(at.add(64.000005, 0, 0), at.add(0, -64.000005, 0),
                    at.add(46, 0, 46), at.add(60, -24, 0)))
                h.assertTrue(CoyoteSpawns.roomForPack(f.world, centre, null), "AABB widened the sphere at " + centre);
            h.assertTrue(CoyoteSpawns.roomForPack(f.world, at, seed), "Seed blocked itself");
            var other = f.add(ModContent.PAX_COYOTE.get(), 3, 0);
            h.assertFalse(CoyoteSpawns.roomForPack(f.world, at, seed), "One extra coyote must deny the group");
            f.dead(other);
            h.assertTrue(CoyoteSpawns.roomForPack(f.world, at, seed), "Dead peer still blocked the seed");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteReservesCapacityForAllFour(GameTestHelper h) {
        try (var f = new Field(h)) {
            f.add(EntityType.PIG, -4, -4);
            for (int i = 0; i < 4; i++) f.add(EntityType.HUSK, -4 + i * 2, 4);
            h.assertTrue(CoyoteSpawns.roomForPack(f.world, f.centre, null), "Four enemies and a pig must allow");
            var seed = f.add(ModContent.PAX_COYOTE.get(), 0, 0);
            h.assertTrue(CoyoteSpawns.roomForPack(f.world, f.centre, seed), "Counted the seed twice");
            var fifth = f.add(EntityType.HUSK, 4, 4);
            h.assertFalse(CoyoteSpawns.roomForPack(f.world, f.centre, seed), "Five enemies cannot fit four more");
            f.dead(seed);
            h.assertFalse(CoyoteSpawns.roomForPack(f.world, f.centre, null), "Five must also stop initial selection");
            f.dead(fifth);
            h.assertTrue(CoyoteSpawns.roomForPack(f.world, f.centre, null), "Only living monsters count");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyoteCommandSummonGivesNoPackLootOrExperience(GameTestHelper h) {
        try (var f = new Field(h)) {
            var world = f.world;
            var area = AABB.ofSize(f.centre, 14, 12, 14);
            var attacker = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "CoyoteLootQA"));
            attacker.setPos(f.centre.add(0, 0, 3));
            h.assertTrue(world.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)
                    && attacker.getInventory().isEmpty() && attacker.totalExperience == 0,
                    "Need normal loot rules and an empty attacker");
            h.assertTrue(world.getEntitiesOfClass(PaxCoyoteEntity.class, area).isEmpty()
                    && world.getEntitiesOfClass(ItemEntity.class, area).isEmpty()
                    && world.getEntitiesOfClass(ExperienceOrb.class, area).isEmpty(), "Expected an empty test volume");
            try {
                var target = ModContent.PAX_COYOTE.get().spawn(world, null, BlockPos.containing(f.centre),
                        MobSpawnType.COMMAND, false, false);
                h.assertTrue(target != null && target.isAlive() && world.getEntity(target.getUUID()) == target,
                        "Command summon did not reach the server entity index");
                f.owned.add(target);
                h.assertTrue(target.getSpawnType() == MobSpawnType.COMMAND, "Missing command spawn provenance");
                h.assertTrue(world.getEntitiesOfClass(PaxCoyoteEntity.class, area).equals(List.of(target)),
                        "Command summon created extra pack members");
                h.assertTrue(target.hurt(world.damageSources().playerAttack(attacker), 1000)
                        && target.isDeadOrDying(), "Reward check needs a real player-attributed death");
                h.assertTrue(world.getEntitiesOfClass(ItemEntity.class, area).isEmpty()
                        && world.getEntitiesOfClass(ExperienceOrb.class, area).isEmpty()
                        && attacker.getInventory().isEmpty() && attacker.totalExperience == 0,
                        "Unrostered command summon granted items or experience");
                h.assertTrue(world.getEntitiesOfClass(PaxCoyoteEntity.class, area, Entity::isAlive).isEmpty(),
                        "Ordinary death produced a replacement coyote");
            } finally {
                // Empty before this synchronous callback. Leave nothing behind even on failure.
                world.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
                world.getEntitiesOfClass(ExperienceOrb.class, area).forEach(Entity::discard);
                world.getEntitiesOfClass(PaxCoyoteEntity.class, area).forEach(Entity::discard);
            }
        }
        h.succeed();
    }

    private CoyoteSpawnGameTests() {}
}
