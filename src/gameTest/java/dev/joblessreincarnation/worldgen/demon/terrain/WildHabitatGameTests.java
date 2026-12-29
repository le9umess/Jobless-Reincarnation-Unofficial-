package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat.Kind;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual story-island fill and decoration, detached from the flat test world's chunk source. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WildHabitatGameTests {
    private static final long TRIAL = 945601272413284209L;
    private static final String BATCH = "wildHabitat01";
    private static final BlockPos OUTER = new BlockPos(7096, 87, -2823);
    private static final BlockPos GULLY = new BlockPos(7310, 77, -2086);

    @GameTest(template = "empty", batch = BATCH)
    public static void wildOpenSlopeAndDryChannelWithBothStructureSettings(GameTestHelper h) {
        for (boolean structures : new boolean[]{true, false}) {
            var surface = surface(h, TRIAL, structures);
            var slope = patch(h, surface, OUTER, 3);
            h.assertTrue(slope.spread(3) == 1 && slope.spread(2) == 0, "One-block shoulder beyond the adult body");
            h.assertTrue(!StoneTreantHabitat.inBand(surface.atlas(), OUTER.getX(), OUTER.getZ())
                    && slope.admits(Kind.TORTOISE) && slope.admits(Kind.ADULT), "Outer B slope, structures=" + structures);
            h.assertFalse(slope.admits(Kind.ACID_WOLF), "No salt hunter in the village belt");
            var salt = patch(h, surface, GULLY, 1);
            h.assertTrue(salt.state(GULLY.below()).is(DemonBlocks.get("dry_salt_crust"))
                    && salt.admits(Kind.ACID_WOLF), "Real C channel, structures=" + structures);
            h.assertFalse(salt.admits(Kind.TORTOISE), "Do not seed a grazers' pad in the salt bed");
            h.assertFalse(WildHabitat.accepts(Kind.ACID_WOLF, h.getLevel().registryAccess()
                    .registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS)), "Foreign biome");
            h.assertFalse(WildHabitat.habitat(Kind.ACID_WOLF, surface.treantTerrain().sample(8168, -3177)),
                    "Ordinary canyon gravel is not a salt channel");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void adultNeedsAllContactColumnsAndTheEntireSevenBySeven(GameTestHelper h) {
        var surface = surface(h, TRIAL, true);
        var level = patch(h, surface, new BlockPos(6955, 94, -3752), 3);
        var feet = level.feet();
        h.assertTrue(level.admits(Kind.ADULT) && level.admits(Kind.TORTOISE), "C mesa");
        level.reject(h, Kind.ADULT, feet.east(2).south(2).below(), Blocks.AIR);
        level.reject(h, Kind.ADULT, feet.west(2).above(2), Blocks.GLASS);
        level.reject(h, Kind.ADULT, feet.south(3).below(), Blocks.FARMLAND);
        level.reject(h, Kind.TORTOISE, feet.below(), Blocks.STONE);
        level.reject(h, Kind.TORTOISE, feet.east(), Blocks.WATER);
        level.reject(h, Kind.TORTOISE, feet.above(6), Blocks.GLASS);
        var extraStep = patch(h, surface, new BlockPos(7532, 102, -2101), 3);
        h.assertTrue(extraStep.spread(2) == 0 && extraStep.spread(3) == 2, "Isolate the outer rim only");
        h.assertTrue(extraStep.admits(Kind.TORTOISE) && !extraStep.admits(Kind.ADULT),
                "Only the adult needs the outer shoulder");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void wildRefusesMissingOrChangedNegativeSeamNeighbours(GameTestHelper h) {
        var surface = surface(h, -42L, true);
        var big = patch(h, surface, new BlockPos(-5091, 88, -7671), 3);
        var acid = patch(h, surface, new BlockPos(-4433, 76, -7251), 1);
        for (var sample : new Patch[]{big, acid}) {
            var kind = sample == big ? Kind.ADULT : Kind.ACID_WOLF;
            h.assertTrue(sample.admits(kind) && sample.chunks().size() == 2, "Two real chunks for " + kind);
            var owner = new ChunkPos(sample.feet());
            h.assertFalse(WildHabitat.spawnTerrain(surface, sample.feet(), kind,
                    pos -> pos.equals(owner) ? sample.chunks().get(owner) : null), "No cold neighbour fallback");
            h.assertFalse(WildHabitat.spawnTerrain(surface, sample.feet(), kind,
                    pos -> sample.chunks().get(owner)), "Do not wrap another chunk's coordinates");
            var edge = sample.feet().east(kind.radius);
            h.assertFalse(owner.equals(new ChunkPos(edge)), "The challenge must touch the adjacent chunk");
            var ground = edge.atY(surface.treantTerrain().sample(edge.getX(), edge.getZ()).ground());
            sample.reject(h, kind, ground, Blocks.AIR);
            sample.reject(h, kind, ground.above(), Blocks.WATER);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void wildTravelProtectsTheRouteEvenForAnAirborneColumn(GameTestHelper h) {
        var surface = surface(h, TRIAL, true);
        for (Kind kind : Kind.values()) {
            h.assertFalse(WildHabitat.safeColumn(surface, 0, 0, kind), "Do not resolve a cold island");
            h.assertFalse(WildHabitat.spawnTerrain(surface, GULLY, kind, p -> {
                throw new AssertionError("Cold plan queried " + p);
            }), "Cold plan");
        }
        h.assertTrue(surface.treantTerrain() == null && surface.coyoteDen() == null, "Synchronous cold layout");
        patch(h, surface, GULLY, 1);
        var den = Objects.requireNonNull(surface.coyoteDen());
        for (Kind kind : Kind.values()) {
            for (var mark : surface.atlas().marks())
                h.assertFalse(WildHabitat.safeColumn(surface, mark.x(), mark.z(), kind), "Story mark");
            h.assertFalse(WildHabitat.safeColumn(surface, den.x() + 64, den.z(), kind), "Den radius");
            h.assertFalse(WildHabitat.safeColumn(surface, 8121, -3178, kind), "Near a curved public trail");
            h.assertTrue(WildHabitat.safeColumn(surface, 8168, -3177, kind),
                    "Pursuit does not require the spawn surface");
        }
        var world = h.getLevel();
        var cold = new BlockPos(923456, 91, -911234);
        var source = world.getChunkSource();
        int before = source.getLoadedChunksCount();
        h.assertTrue(source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null, "Expected cold fixture");
        for (Kind kind : Kind.values()) {
            h.assertFalse(WildHabitat.maySpawn(world, cold, kind, null)
                    || WildHabitat.mayStay(world, cold.above(6), kind), "Flat world was not admitted");
        }
        h.assertTrue(source.getLoadedChunksCount() == before
                && source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null, "Cold query loaded terrain");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void wildRealBodyClearanceUsesDifferentSizes(GameTestHelper h) {
        var level = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var feet = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 16, chunk.getMinBlockZ() + 7);
        var pig = Objects.requireNonNull(EntityType.PIG.create(level));
        try {
            var middle = feet.getBottomCenter();
            pig.moveTo(middle.add(2.2, 0, 0));
            h.assertTrue(level.addFreshEntity(pig) && level.getEntity(pig.getUUID()) == pig, "Live obstacle");
            h.assertTrue(WildHabitat.bodyClear(level, feet, Kind.TORTOISE, null)
                    && !WildHabitat.bodyClear(level, feet, Kind.ADULT, null), "Adult body overlaps a live entity");
            pig.moveTo(middle.add(1.5, 0, 0));
            h.assertTrue(WildHabitat.bodyClear(level, feet, Kind.ACID_WOLF, null)
                    && !WildHabitat.bodyClear(level, feet, Kind.TORTOISE, null), "Small tortoise width");
            pig.moveTo(middle);
            h.assertTrue(!WildHabitat.bodyClear(level, feet, Kind.ACID_WOLF, null)
                    && WildHabitat.bodyClear(level, feet, Kind.ACID_WOLF, pig), "Exclude only the supplied actor");
        } finally {
            pig.discard();
        }
        h.succeed();
    }

    private static IslandSurface surface(GameTestHelper h, long seed, boolean structures) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        return new IslandSurface(new DemonAtlas(seed), structures, UUID.randomUUID());
    }

    private static Patch patch(GameTestHelper h, IslandSurface surface, BlockPos feet, int r) {
        var level = h.getLevel();
        var seed = surface.atlas().seed();
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> seed;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        for (int x = (feet.getX() - r) >> 4; x <= (feet.getX() + r) >> 4; x++) {
            for (int z = (feet.getZ() - r) >> 4; z <= (feet.getZ() + r) >> 4; z++) {
                var at = new ChunkPos(x, z);
                var part = new ProtoChunk(at, UpgradeData.EMPTY, level, registry, null);
                var filled = surface.fill(part);
                h.assertTrue(filled != null && filled.join() == part, "Island fill at " + at);
                part.setPersistedStatus(ChunkStatus.CARVERS);
                h.assertTrue(surface.decorate(world, part), "Island FEATURES at " + at);
                part.setPersistedStatus(ChunkStatus.FEATURES);
                chunks.put(at, part);
            }
        }
        var badlands = registry.getHolderOrThrow(ResourceKey.create(Registries.BIOME,
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon_salt_badlands")));
        var mesa = registry.getHolderOrThrow(CoyoteHabitat.MESA);
        var canyon = registry.getHolderOrThrow(ResourceKey.create(Registries.BIOME,
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon_rift_canyon")));
        var other = registry.getHolderOrThrow(Biomes.PLAINS);
        var selector = new BiomeManager((x, y, z) -> switch (surface.region(x << 2, z << 2)) {
            case BADLANDS -> badlands;
            case MESA -> mesa;
            case CANYON -> canyon;
            default -> other;
        }, BiomeManager.obfuscateSeed(seed));
        return new Patch(surface, feet, chunks, selector);
    }

    private record Patch(IslandSurface surface, BlockPos feet, Map<ChunkPos, ProtoChunk> chunks, BiomeManager selector) {
        boolean admits(Kind kind) {
            return WildHabitat.accepts(kind, selector.getBiome(feet))
                    && WildHabitat.spawnTerrain(surface, feet, kind, chunks::get);
        }

        BlockState state(BlockPos pos) {
            return chunks.get(new ChunkPos(pos)).getBlockState(pos);
        }

        int spread(int radius) {
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                var pos = feet.offset(dx, 0, dz);
                int y = surface.treantTerrain().sample(pos.getX(), pos.getZ()).ground();
                min = Math.min(min, y);
                max = Math.max(max, y);
            }
            return max - min;
        }

        void reject(GameTestHelper h, Kind kind, BlockPos pos, Block replacement) {
            var original = state(pos);
            var part = chunks.get(new ChunkPos(pos));
            h.assertTrue(!original.is(replacement) && admits(kind), "Missing positive control before " + pos);
            try {
                part.setBlockState(pos, replacement.defaultBlockState(), false);
                h.assertFalse(admits(kind), "Accepted " + replacement + " at " + pos);
            } finally {
                part.setBlockState(pos, original, false);
            }
            h.assertTrue(admits(kind), "Stale rejection after restoring " + pos);
        }
    }

    private WildHabitatGameTests() {}
}
