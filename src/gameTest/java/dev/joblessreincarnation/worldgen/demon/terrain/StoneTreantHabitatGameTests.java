package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantHabitatGameTests {
    private static final long TRIAL_SEED = 945601272413284209L;
    private static final BlockPos TRIAL = new BlockPos(8168, 86, -3177);
    private static final BlockPos TRIAL_BACKUP = new BlockPos(8248, 85, -3165);
    private static final BlockPos NEGATIVE_SEAM = new BlockPos(-3345, 88, -8217);
    private static final BlockPos NEGATIVE_BACKUP = new BlockPos(-3713, 88, -8061);
    private static final BlockPos NEAR_TRAIL = new BlockPos(8140, 93, -3181);
    private static final BlockPos TRAIL_WITNESS = new BlockPos(8139, 93, -3181);
    private static final UUID WORLD = UUID.fromString("591ff787-b64a-4bda-8a3c-5bc66ae92b2a");

    @GameTest(template = "empty")
    public static void treantCanUnfoldOnDecoratedCanyonWashWithStructuresOnAndOff(GameTestHelper h) {
        for (boolean structures : new boolean[]{true, false}) {
            Patch spot = trialPatch(h, structures);
            requireNaturalWash(spot, "Trial seed, structures=" + structures);
            expectPositive(spot);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void treantUnfoldUsesBothRealChunksAtTheNegativeCoordinateSeam(GameTestHelper h) {
        Patch spot = positiveSample(h, -42L, true, NEGATIVE_SEAM, NEGATIVE_BACKUP);
        BlockPos east = spot.feet().east();
        h.assertTrue(spot.feet().getX() < 0 && !new ChunkPos(spot.feet()).equals(new ChunkPos(east)),
                "The expansion really crosses the signed chunk boundary");
        requireNaturalWash(spot, "Negative seam");
        expectPositive(spot);

        spot.withBlock(east.below(), Blocks.AIR.defaultBlockState(), () ->
                h.assertFalse(spot.canUnfold(), "Missing support in an independently decorated neighbour chunk"));
        spot.withBlock(east, Blocks.WATER.defaultBlockState(), () ->
                h.assertFalse(spot.canUnfold(), "A water cell on the far side of the boundary is not expansion space"));
        expectPositive(spot);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void treantRejectsEditsToDecoratedWashAndKeepsTheActualBlocksUntouched(GameTestHelper h) {
        Patch spot = trialPatch(h, true);
        BlockPos feet = spot.feet();
        BlockState natural = spot.getBlockState(feet.below());
        expectPositive(spot);

        expectEditedSiteDenied(h, spot, feet.below(), Blocks.RED_BED.defaultBlockState(), "Bed rather than dry support");
        expectEditedSiteDenied(h, spot, feet.below(), Blocks.OAK_PLANKS.defaultBlockState(), "Artificial level floor");
        expectEditedSiteDenied(h, spot, feet.below(), Blocks.STONE.defaultBlockState(), "Wrong full natural-looking block");
        expectEditedSiteDenied(h, spot, feet, Blocks.WATER.defaultBlockState(), "Centre fluid");
        expectEditedSiteDenied(h, spot, feet.above(4), Blocks.STONE.defaultBlockState(), "Roof above the body");
        BlockState lamp = DemonBlocks.get("directional_mine_lamp").defaultBlockState();
        spot.withBlock(feet.east(), lamp, () -> {
            h.assertFalse(spot.canUnfold(), "A placed mine lamp intersects the expansion boundary");
            h.assertValueEqual(spot.getBlockState(feet.east()), lamp, "The check does not disturb the lamp");
        });
        spot.withBlock(feet, natural, () -> {
            BlockPos raised = feet.above();
            h.assertFalse(spot.canUnfold(raised) || spot.permits(raised),
                    "Even a matching stone on a raised artificial floor is at the wrong terrain height");
            h.assertValueEqual(spot.getBlockState(feet), natural, "Do not change the raised floor");
        });
        expectPositive(spot);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void treantDoesNotTurnTheCampOrTheNearTrailWashIntoAnEncounter(GameTestHelper h) {
        Patch near = generate(h, TRIAL_SEED, true, NEAR_TRAIL, 1);
        var atlas = near.surface().atlas();
        var main = atlas.marks().getFirst();
        var terrain = new IslandTerrain(atlas, atlas.main());
        h.assertTrue(terrain.sample(TRAIL_WITNESS.getX(), TRAIL_WITNESS.getZ()).trail()
                        && near.feet().distSqr(TRAIL_WITNESS) == 1
                        && !terrain.sample(NEAR_TRAIL.getX(), NEAR_TRAIL.getZ()).trail(),
                "Near-trail negative is off the road itself, but within the safety margin");
        h.assertTrue(near.getBlockState(near.feet().below()).is(DemonBlocks.get("gravel_wash_stone")),
                "The near-trail negative still has actual wash support");
        h.assertFalse(near.permits() || near.canUnfold(), "Even suitable stone must not ambush the nearby road");

        var camp = new BlockPos(main.x(), terrain.sample(main.x(), main.z()).ground() + 1, main.z());
        Patch campPatch = generate(h, TRIAL_SEED, true, camp, 4);
        h.assertTrue(campPatch.getBlockState(camp.north(3)).is(DemonBlocks.get("camp_stone_hearth")),
                "This is the actual generated first hearth");
        h.assertFalse(campPatch.permits() || campPatch.canUnfold(), "Do not use the first-fire landing");

        var route = FirstFireRoad.plan(atlas);
        h.assertTrue(!route.path().isEmpty() && route.villageIndex() > 0, "Expected the actual escort route");
        for (BlockPos pos : route.path().subList(0, route.villageIndex() + 1)) {
            double dx = pos.getX() - camp.getX(), dz = pos.getZ() - camp.north(3).getZ();
            h.assertTrue(dx * dx + dz * dz < 520.0 * 520.0,
                    "The existing escort leg must stay inside the excluded inner ring at " + pos);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void treantSpawnGateRespondsToDifficultyAndMobSpawningInTheSameAdmittedWorld(GameTestHelper h)
            throws ReflectiveOperationException {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        var source = level.getChunkSource();
        var chunk = new ChunkPos(TRIAL);
        h.assertTrue(server instanceof GameTestServer && server.isSameThread() && level == server.overworld()
                        && DemonWorlds.phase(level) == DemonWorlds.Phase.LEGACY && source.getChunkNow(chunk.x, chunk.z) == null,
                "The switches may be touched only within one tick of the isolated GameTest overworld");
        h.assertFalse(StoneTreantHabitat.permits(level, TRIAL)
                        || StoneTreantHabitat.canUnfold(level, TRIAL, null),
                "Matching coordinates alone never admit a vanilla/legacy world");

        // The spawn owner is in a different package. Test its actual switch before any biome or terrain checks.
        var gate = Class.forName("dev.joblessreincarnation.encounter.StoneTreantSpawns")
                .getDeclaredMethod("enabled", ServerLevel.class);
        gate.setAccessible(true);
        var worldData = server.getWorldData();
        var mobSpawning = level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING);
        var oldDifficulty = worldData.getDifficulty();
        boolean oldRule = mobSpawning.get();
        try {
            worldData.setDifficulty(Difficulty.NORMAL);
            mobSpawning.set(true, null);
            h.assertFalse(spawnEnabled(gate, level), "Normal difficulty alone does not admit the map");
            var atlas = new DemonAtlas(level.getSeed());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                h.assertTrue(spawnEnabled(gate, level), "Normal difficulty with mob spawning enables the verified world");
                worldData.setDifficulty(Difficulty.PEACEFUL);
                h.assertFalse(spawnEnabled(gate, level), "Peaceful alone disables the spawn owner");
                worldData.setDifficulty(Difficulty.NORMAL);
                h.assertTrue(spawnEnabled(gate, level), "Restoring difficulty restores the gate");
                mobSpawning.set(false, null);
                h.assertFalse(spawnEnabled(gate, level), "Mob spawning off alone disables the spawn owner");
                mobSpawning.set(true, null);
                h.assertTrue(spawnEnabled(gate, level), "A changed rule must not leave a cached refusal");
            });
        } finally {
            worldData.setDifficulty(oldDifficulty);
            mobSpawning.set(oldRule, null);
        }
        h.assertTrue(oldDifficulty == worldData.getDifficulty() && oldRule == mobSpawning.get()
                        && DemonWorlds.phase(level) == DemonWorlds.Phase.LEGACY
                        && source.getChunkNow(chunk.x, chunk.z) == null,
                "Restore original switches and admission without fetching a distant chunk");
        h.succeed();
    }

    private static boolean spawnEnabled(Method gate, ServerLevel level) {
        try {
            return (Boolean) gate.invoke(null, level);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot invoke the Stone Treant spawn owner", failure);
        }
    }

    private static void expectEditedSiteDenied(GameTestHelper h, Patch spot, BlockPos pos, BlockState block, String reason) {
        spot.withBlock(pos, block, () -> {
            h.assertFalse(spot.permits() || spot.canUnfold(), reason);
            h.assertValueEqual(spot.getBlockState(pos), block, "Do not modify the rejected state: " + reason);
        });
    }

    private static void requireNaturalWash(Patch spot, String label) {
        String obstruction = spot.obstruction();
        if (obstruction != null) throw new AssertionError(label + ": " + spot.feet() + ": " + obstruction);
    }

    private static void expectPositive(Patch spot) {
        if (!spot.permits() || !spot.canUnfold())
            throw new AssertionError("Real generated wash and clear expansion denied at " + spot.feet());
    }

    @GameTest(template = "empty", batch = "explorationHabitat")
    public static void explorationTreantUsesRealStoneAcrossAColdSeam(GameTestHelper h) {
        var west = new BlockPos(-24961,103,38598);
        var east = new ChunkPos(west.east());
        for (boolean structures : new boolean[]{true,false}) {
            var patch = generate(h,TRIAL_SEED,structures,west,1);
            h.assertFalse(patch.canUnfold(),"Generating terrain cannot synchronously admit a cold island");
            var island = patch.surface().atlas().wild(-2,3).orElseThrow();
            h.assertTrue(java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> patch.surface().prepareHabitat(island),net.minecraft.Util.backgroundExecutor()).join(),
                    "Prepare the actual owning island");
            h.assertTrue(patch.permits() && patch.canUnfold() && patch.obstruction() == null,
                    "The same decorated wild wash is usable on both sides of the seam");
            h.assertFalse(StoneTreantHabitat.canUnfoldTerrain(patch.surface(),west,
                    pos -> east.equals(pos) ? null : patch.chunks().get(pos)), "Unfold cannot borrow a cold neighbour");
        }
        h.succeed();
    }

    private static Patch trialPatch(GameTestHelper h, boolean structures) {
        return positiveSample(h, TRIAL_SEED, structures, TRIAL, TRIAL_BACKUP);
    }

    private static Patch positiveSample(GameTestHelper h, long seed, boolean structures, BlockPos primary, BlockPos backup) {
        Patch first = generate(h, seed, structures, primary, 1);
        String obstruction = first.obstruction();
        if (obstruction == null) return first;

        // Keep a genuine negative if natural decoration makes the first planned point unsafe.
        h.assertFalse(first.canUnfold(), "Planned point has an actual obstruction: " + obstruction);
        Patch fallback = generate(h, seed, structures, backup, 1);
        requireNaturalWash(fallback, "Backup after " + primary + " / " + obstruction);
        JoblessReincarnation.LOGGER.info("Stone Treant fixture uses backup {} after {}: {}",
                fallback.feet(), first.feet(), obstruction);
        return fallback;
    }

    private static Patch generate(GameTestHelper h, long seed, boolean structures, BlockPos feet, int margin) {
        ServerLevel level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var surface = new IslandSurface(new DemonAtlas(seed), structures, WORLD);
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> seed;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (int x = (feet.getX() - margin) >> 4; x <= (feet.getX() + margin) >> 4; x++) {
            for (int z = (feet.getZ() - margin) >> 4; z <= (feet.getZ() + margin) >> 4; z++) {
                var pos = new ChunkPos(x, z);
                var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
                var fill = surface.fill(chunk);
                h.assertTrue(fill != null && fill.join() == chunk, "Run real island fill for " + pos);
                chunk.setPersistedStatus(ChunkStatus.CARVERS);
                h.assertTrue(surface.decorate(world, chunk), "Run real island FEATURES for " + pos);
                chunk.setPersistedStatus(ChunkStatus.FEATURES);
                chunks.put(pos, chunk);
            }
        }
        return new Patch(surface, feet, level.getMinBuildHeight(), level.getHeight(), chunks);
    }

    private record Patch(IslandSurface surface, BlockPos feet, int bottom, int height,
                         Map<ChunkPos, ProtoChunk> chunks) implements BlockGetter {
        boolean permits() {
            return permits(feet);
        }

        boolean permits(BlockPos pos) {
            return StoneTreantHabitat.permitsTerrain(surface, pos, chunks::get);
        }

        boolean canUnfold() {
            return canUnfold(feet);
        }

        boolean canUnfold(BlockPos pos) {
            return StoneTreantHabitat.canUnfoldTerrain(surface, pos, chunks::get);
        }

        // Independently read the generated palette, dry air and support rather than asking the habitat predicate.
        @Nullable String obstruction() {
            BlockState ground = getBlockState(feet.below());
            if (!ground.is(DemonBlocks.get("gravel_wash_stone"))) return problem(feet.below(), ground);
            for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, -1, 1))) {
                BlockState state = getBlockState(pos);
                if (!state.getFluidState().isEmpty() || !state.isFaceSturdy(this, pos, Direction.UP))
                    return problem(pos, state);
            }
            for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 2, 1))) {
                BlockState state = getBlockState(pos);
                if (!state.isAir() || !state.getFluidState().isEmpty())
                    return problem(pos, state);
            }
            for (int y = feet.getY() + 3; y < getMaxBuildHeight(); y++) {
                var above = feet.atY(y);
                BlockState state = getBlockState(above);
                if (!state.isAir() || !state.getFluidState().isEmpty())
                    return problem(above, state);
            }
            return null;
        }

        private static String problem(BlockPos pos, BlockState state) {
            return pos + " " + BuiltInRegistries.BLOCK.getKey(state.getBlock());
        }

        void withBlock(BlockPos pos, BlockState changed, Runnable test) {
            var owner = owner(pos);
            var original = owner.getBlockState(pos);
            owner.setBlockState(pos, changed, false);
            try { test.run(); }
            finally { owner.setBlockState(pos, original, false); }
        }

        private ProtoChunk owner(BlockPos pos) {
            var found = chunks.get(new ChunkPos(pos));
            if (found == null) throw new AssertionError("The fixture attempted to read a missing chunk at " + pos);
            return found;
        }

        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return owner(pos).getBlockEntity(pos); }
        @Override public BlockState getBlockState(BlockPos pos) { return owner(pos).getBlockState(pos); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return height; }
        @Override public int getMinBuildHeight() { return bottom; }
    }

    private StoneTreantHabitatGameTests() {}
}
