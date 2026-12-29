package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantEntity;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Detached FEATURES samples. Measures terrain clearance, not spawn attempts, attacks or victims. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantSwingSurveyGameTests {
    private static final UUID WORLD = UUID.fromString("9c10b662-8670-42d9-b8e6-13d15c3de9c5");
    private static final long BASIN_SEED = -6229984293899263288L;

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void treantSixteenHeadingsOverDecoratedWash(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        // Three fixed spatial quantiles per seed, chosen before measuring their sweep.
        var total = new Counts();
        survey(h, total, 945601272413284209L, new BlockPos(7431, 81, -2408),
                new BlockPos(8135, 90, -1768), new BlockPos(8425, 81, -2217));
        survey(h, total, -42L, new BlockPos(-4377, 91, -7784),
                new BlockPos(-3449, 81, -8138), new BlockPos(-3144, 95, -7464));
        survey(h, total, 0L, new BlockPos(5638, 83, 6616),
                new BlockPos(6152, 91, 6376), new BlockPos(6711, 92, 5192));
        survey(h, total, BASIN_SEED, new BlockPos(3049, 93, -8008),
                new BlockPos(3464, 85, -6679), new BlockPos(4713, 90, -6743));
        JoblessReincarnation.LOGGER.info("TreantSwing terrain-only seeds=4 planned=12 admitted={} skipped={} "
                        + "open={}/{} mean={}/16 belowHalf={} zero={}",
                total.n, 12 - total.n, total.open, 16 * total.n, (double) total.open / total.n,
                total.belowHalf, total.zero);
        h.succeed();
    }

    private static void survey(GameTestHelper h, Counts total, long seed, BlockPos... samples) {
        var surface = new IslandSurface(new DemonAtlas(seed), true, WORLD);
        int before = total.n;
        for (var feet : samples) {
            int mask = measure(h, surface, seed, feet, "sample");
            if (mask < 0) continue; // Keep a legal zero in the denominator.
            int open = Integer.bitCount(mask);
            total.n++;
            total.open += open;
            if (open < 8) total.belowHalf++;
            if (open == 0) total.zero++;
        }
        h.assertTrue(total.n > before, "No admitted decorated sample for seed " + seed);
        // Deliberately selected all-blocked bare basin. Never mix it into the spatial sample.
        if (seed == BASIN_SEED) measure(h, surface, seed, new BlockPos(4674, 87, -6764), "separate-basin");
    }

    private static int measure(GameTestHelper h, IslandSurface surface, long seed, BlockPos feet, String label) {
        var patch = generate(h, surface, seed, feet);
        boolean base = StoneTreantHabitat.permitsTerrain(surface, feet, patch.chunks()::get);
        boolean expanded = StoneTreantHabitat.canUnfoldTerrain(surface, feet, patch.chunks()::get);
        h.assertTrue(!expanded || base, "Unfold passed without base terrain at " + feet);
        if (!base || !expanded) {
            JoblessReincarnation.LOGGER.info("TreantSwing {} seed={} feet={} skipped base={} unfold={}",
                    label, seed, feet, base, expanded);
            return -1;
        }
        int mask = 0;
        Vec3 centre = Vec3.atBottomCenterOf(feet);
        for (int i = 0; i < 16; i++) {
            if (StoneTreantEntity.swingSpace(patch, centre, i * 22.5F)) mask |= 1 << i;
        }
        JoblessReincarnation.LOGGER.info("TreantSwing {} seed={} feet={} yaw0=South step=22.5 mask=0x{} open={}/16",
                label, seed, feet, Integer.toHexString(mask), Integer.bitCount(mask));
        return mask;
    }

    private static Patch generate(GameTestHelper h, IslandSurface surface, long seed, BlockPos feet) {
        var level = h.getLevel();
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> seed;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        // At most 3.21 + .91 horizontally from the block centre, plus one neighbour for shapes.
        for (int x = (feet.getX() - 5) >> 4; x <= (feet.getX() + 5) >> 4; x++) {
            for (int z = (feet.getZ() - 5) >> 4; z <= (feet.getZ() + 5) >> 4; z++) {
                var pos = new ChunkPos(x, z);
                var part = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
                var fill = surface.fill(part);
                h.assertTrue(fill != null && fill.join() == part, "Missing main island fill at " + pos);
                part.setPersistedStatus(ChunkStatus.CARVERS);
                h.assertTrue(surface.decorate(world, part), "Missing island FEATURES at " + pos);
                part.setPersistedStatus(ChunkStatus.FEATURES);
                chunks.put(pos, part);
            }
        }
        return new Patch(chunks, level.getMinBuildHeight(), level.getHeight());
    }

    private record Patch(Map<ChunkPos, ProtoChunk> chunks, int bottom, int height) implements BlockGetter {
        private ProtoChunk owner(BlockPos pos) {
            var part = chunks.get(new ChunkPos(pos));
            if (part == null) throw new AssertionError("Read beyond generated sweep patch at " + pos);
            return part;
        }

        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return owner(pos).getBlockEntity(pos); }
        @Override public BlockState getBlockState(BlockPos pos) { return owner(pos).getBlockState(pos); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getMinBuildHeight() { return bottom; }
        @Override public int getHeight() { return height; }
    }

    private static final class Counts {
        int n, open, belowHalf, zero;
    }

    private StoneTreantSwingSurveyGameTests() {}
}
