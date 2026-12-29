package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteHabitatGameTests {
    private static final long SEED = 945601272413284209L;
    private static final BlockPos FIRST = new BlockPos(7974, 100, -2026);
    private static final List<BlockPos> FOUR = List.of(FIRST, FIRST.east(3), FIRST.south(3), FIRST.east(3).south(3));

    @GameTest(template = "empty", batch = "coyoteHabitat04")
    public static void coyoteFourNaturalFeetAcrossStructureModes(GameTestHelper h) {
        for (boolean structures : new boolean[]{true, false}) {
            var patch = patch(h, structures);
            var answer = patch.find(FIRST.mutable(), patch.biome);
            h.assertTrue(answer.equals(FOUR), "Expected the +X,+Z natural square, structures=" + structures + " got " + answer);
            for (var p : answer) {
                h.assertTrue(patch.chunk.getPos().equals(new ChunkPos(p)) && p.getY() == 100
                        && CoyoteHabitat.safeColumn(patch.surface, p.getX(), p.getZ()), "Unsafe member " + p);
            }
            h.assertTrue(answer.equals(patch.find(FIRST, patch.biome)), "Formation changed without world edits");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "coyoteHabitat04")
    public static void coyoteDeniesBadSupportWaterRoofAndFourthMember(GameTestHelper h) {
        var patch = patch(h, true);
        var last = FOUR.getLast();
        requireSquare(h, patch);
        // Enforce just this quartet so that an independent valid second formation cannot hide a rejection.
        for (var member : FOUR) {
            h.assertTrue(patch.find(FIRST, p -> FOUR.contains(p) && !p.equals(member)).isEmpty(),
                    "One denied live member must prevent a partial pack");
        }
        patch.deny(h, last.below(), Blocks.STONE);
        patch.deny(h, last.east().below(), Blocks.AIR);
        patch.deny(h, last, Blocks.WATER);
        patch.deny(h, last.above(), Blocks.GLASS);
        patch.deny(h, last.above(6), Blocks.STONE);
        h.assertTrue(patch.find(FIRST.below(), patch.biome).isEmpty() && patch.find(FIRST.above(), patch.biome).isEmpty(),
                "Wrong native height");
        h.assertTrue(patch.find(new BlockPos(FIRST.getX(), 91, FIRST.getZ()), p -> true).isEmpty(), "Floor below 91");
        h.assertTrue(patch.find(FIRST.east(16), p -> true).isEmpty(), "Wrong owner must not wrap local offsets");
        h.assertFalse(patch.biome.test(new BlockPos(7038, 99, -3231)), "Canyon quart is not a mesa");
        requireSquare(h, patch);
        h.succeed();
    }

    private static void requireSquare(GameTestHelper h, Patch patch) {
        h.assertTrue(patch.find(FIRST, p -> FOUR.contains(p) && patch.biome.test(p)).equals(FOUR),
                "Expected the original square with four real mesa samples");
    }

    @GameTest(template = "empty", batch = "coyoteHabitat04")
    public static void coyoteNoProtectionBypassOnMovement(GameTestHelper h) {
        var f = patch(h, false);
        var s = f.surface;
        var den = s.coyoteDen();
        h.assertTrue(den != null && den.x() == 7234 && den.z() == -2710, "Missing known den in structures-off mode");
        h.assertFalse(CoyoteHabitat.outsideDen(null, 0, 0), "A missing plan must not authorize a pack");
        h.assertFalse(CoyoteHabitat.outsideDen(den, den.x() - 64, den.z()), "Inclusive 64-block boundary");
        h.assertTrue(CoyoteHabitat.outsideDen(den, den.x() - 64, den.z() + 1), "Distance 4097 must pass the den gate");
        h.assertFalse(CoyoteHabitat.safeColumn(s, den.x(), den.z()), "Den centre");
        for (var m : s.atlas().marks()) h.assertFalse(CoyoteHabitat.safeColumn(s, m.x(), m.z()), "Story point");
        h.assertFalse(CoyoteHabitat.safeColumn(s, 8121, -3178), "Road buffer");
        h.assertTrue(CoyoteHabitat.safeColumn(s, 8168, -3177), "A protected-area check must allow a safe canyon");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "coyoteHabitat04")
    public static void coyoteColdAndLegacyStayCold(GameTestHelper h) {
        var level = h.getLevel();
        var cold = new IslandSurface(new DemonAtlas(SEED), true, UUID.randomUUID());
        h.assertFalse(CoyoteHabitat.safeColumn(cold, FIRST.getX(), FIRST.getZ()), "Missing terrain cache");
        h.assertTrue(cold.treantTerrain() == null && cold.coyoteDen() == null, "Cold query warmed the map");
        var at = new ChunkPos(FIRST);
        h.assertTrue(DemonWorlds.phase(level) == DemonWorlds.Phase.LEGACY
                && level.getChunkSource().getChunkNow(at.x, at.z) == null, "Requires the unbound GameTest level");
        h.assertTrue(CoyoteHabitat.formation(level, FIRST, null).isEmpty() && !CoyoteHabitat.safe(level, FIRST),
                "Unbound level cannot borrow real island coordinates");
        h.assertTrue(level.getChunkSource().getChunkNow(at.x, at.z) == null, "Unexpected cold chunk request");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "coyoteHabitat04")
    public static void coyoteBoundedSearchAndNegativeOwnerSeams(GameTestHelper h) {
        var at = new BlockPos(-6, 96, -7);
        var chunk = new ChunkPos(at);
        var allowed = List.of(at, at.west(3), at.north(3), at.west(3).north(3));
        var seen = new HashSet<BlockPos>();
        var cursor = at.mutable();
        var actual = CoyoteHabitat.square(cursor, pos -> {
            if (!seen.add(pos)) throw new AssertionError("Duplicate probe at " + pos);
            return allowed.contains(pos);
        });
        cursor.set(0, 0, 0);
        h.assertTrue(actual.equals(allowed) && seen.size() <= 9, "Wrong order or leaked mutable position");
        h.assertTrue(CoyoteHabitat.square(at, p -> CoyoteHabitat.inside(chunk, p)).size() == 4,
                "Negative quadrant square");
        h.assertFalse(CoyoteHabitat.inside(chunk, new BlockPos(-1, 96, -7)), "Pad crosses east seam");
        h.assertFalse(CoyoteHabitat.inside(chunk, new BlockPos(-16, 96, -7)), "Pad crosses west seam");
        try {
            actual.clear();
            h.fail("Mutable formation");
        } catch (UnsupportedOperationException expected) {
            h.succeed();
        }
    }

    private record Patch(IslandSurface surface, ProtoChunk chunk, Predicate<BlockPos> biome) {
        List<BlockPos> find(BlockPos first, Predicate<BlockPos> live) {
            return CoyoteHabitat.formationOn(surface, chunk, first, live);
        }
        void deny(GameTestHelper h, BlockPos pos, net.minecraft.world.level.block.Block replacement) {
            var original = chunk.getBlockState(pos);
            try {
                chunk.setBlockState(pos, replacement.defaultBlockState(), false);
                h.assertTrue(find(FIRST, p -> FOUR.contains(p) && biome.test(p)).isEmpty(), "Accepted edit at " + pos);
            } finally {
                chunk.setBlockState(pos, original, false);
            }
        }
    }

    private static Patch patch(GameTestHelper h, boolean structures) {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas, structures, UUID.randomUUID());
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunk = new ProtoChunk(new ChunkPos(FIRST), UpgradeData.EMPTY, level, registry, null);
        var fill = surface.fill(chunk);
        h.assertTrue(fill != null && fill.join() == chunk, "Detached island fill");
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        h.assertTrue(surface.decorate(world, chunk), "Detached island decoration");
        chunk.setPersistedStatus(ChunkStatus.FEATURES);
        // Exercise vanilla's 3-D quart selection against the generator's X/Z profile.
        var mesa = registry.getHolderOrThrow(CoyoteHabitat.MESA);
        var other = registry.getHolderOrThrow(Biomes.PLAINS);
        var selector = new BiomeManager((x, y, z) -> surface.region(x << 2, z << 2) == IslandTerrain.Region.MESA
                ? mesa : other, BiomeManager.obfuscateSeed(SEED));
        return new Patch(surface, chunk, pos -> selector.getBiome(pos).is(CoyoteHabitat.MESA));
    }
}
