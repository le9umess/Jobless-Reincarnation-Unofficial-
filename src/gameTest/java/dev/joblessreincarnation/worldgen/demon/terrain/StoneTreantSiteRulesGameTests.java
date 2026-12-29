package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Column;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Region;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantSiteRulesGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("63e41ba3-ec73-4523-986e-50b35e47bc0b");

    @GameTest(template = "empty")
    public static void campRadiusUsesTheHearthAndKeepsTheVillageAndAllAnchorsClear(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var camp = atlas.marks().getFirst();
        int x = camp.x(), z = camp.z() - 3;
        h.assertTrue(StoneTreantHabitat.inBand(atlas, x, z + 520)
                && StoneTreantHabitat.inBand(atlas, x, z - 1360)
                && !StoneTreantHabitat.inBand(atlas, x, z - 519)
                && !StoneTreantHabitat.inBand(atlas, x, z + 1361), "Closed radius around the hearth, not the seat");
        for (int i = 1; i < atlas.marks().size(); i++) {
            var mark = atlas.marks().get(i);
            int radius = i == 1 ? 180 : 48;
            h.assertTrue(StoneTreantHabitat.nearBand(atlas, mark.x() + radius, mark.z(), 0)
                    && !StoneTreantHabitat.inBand(atlas, mark.x() + radius, mark.z())
                    && StoneTreantHabitat.inBand(atlas, mark.x() + radius + 1, mark.z()), "Anchor boundary " + i);
        }
        var spawn = new BlockPos(-3345, 86, -8217);
        h.assertTrue(StoneTreantHabitat.nearReturn(-3333, -8205, spawn, 0)
                && StoneTreantHabitat.nearReturn(-3323, -8195, spawn, 10)
                && !StoneTreantHabitat.nearReturn(-3322, -8195, spawn, 10), "Spawn spread plus escape space");
        h.assertTrue(!StoneTreantHabitat.inBand(atlas, Integer.MIN_VALUE, Integer.MAX_VALUE), "No integer wrapping");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void curvedRoadGapUsesActualColumnsAndAllowsExactlyTwelve(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var mask = new StoneTreantTrail(atlas, terrain);
        h.assertTrue(!terrain.sample(8140, -3181).trail() && terrain.sample(8139, -3181).trail()
                && !mask.clear(8140, -3181), "One column off the road is unsafe");
        for (int[] point : new int[][]{{8371, -3110, 121}, {8371, -3109, 144}, {8168, -3177, 320}}) {
            int min = Integer.MAX_VALUE;
            for (int u = -18; u <= 18; u++) for (int v = -18; v <= 18; v++) {
                if (terrain.sample(point[0] + u, point[1] + v).trail()) min = Math.min(min, u*u + v*v);
            }
            h.assertTrue(min == point[2] && mask.clear(point[0], point[1])
                    == (min >= 144), "Squared distance to the nearest actual trail column: " + min);
        }
        var negative = new DemonAtlas(-42);
        h.assertTrue(new StoneTreantTrail(negative, new IslandTerrain(negative, negative.main())).clear(-3345, -8217),
                "Canyon on a negative grid");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void treantRoadMaskMatchesTheFullDiskAcrossTileEdgesAndEviction(GameTestHelper h) {
        for (long seed : new long[]{SEED, -42}) {
            var atlas = new DemonAtlas(seed);
            var land = new IslandTerrain(atlas, atlas.main());
            var mask = new StoneTreantTrail(atlas, land);
            int originX = seed == -42 ? -3345 : 8140, originZ = seed == -42 ? -8232 : -3181;
            for (int pass : new int[]{0, 512, 0}) for (int offset = -20; offset <= 20; offset += 2) {
                int x = originX + pass + offset;
                int z = originZ - pass + offset / 2;
                boolean ok = true;
                for (int u = -11; u <= 11; u++) for (int v = -11; v <= 11; v++) {
                    if (u*u + v*v < 144 && land.sample(x + u, z + v).trail()) ok = false;
                }
                h.assertTrue(mask.clear(x,z) == ok && mask.clear(x,z) == ok, "Cached and direct trail masks " + x + "," + z);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coldPlansAndMissingOwnersCannotBeFilledByASpawnCheck(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas, true, WORLD);
        var feet = new BlockPos(8168, 86, -3177);
        Function<ChunkPos, ChunkAccess> forbidden = owner -> { throw new AssertionError("Cold read " + owner); };
        h.assertTrue(surface.treantWorld(atlas, WORLD)
                && !surface.treantWorld(atlas, new UUID(2, 3)) && !surface.treantWorld(new DemonAtlas(SEED), WORLD),
                "A same-seed impostor must not use another surface");
        h.assertTrue(!StoneTreantHabitat.permitsTerrain(surface, feet, forbidden)
                && !StoneTreantHabitat.canUnfoldTerrain(surface, feet, forbidden)
                && !surface.treantMarginsClear(feet.getX(), feet.getZ())
                && surface.treantTerrain() == null, "No cold plan construction or negative cache entry");
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        surface.prepareSettlement();
        h.assertTrue(surface.treantTerrain() != null && surface.treantMarginsClear(feet.getX(), feet.getZ()),
                "The same point becomes eligible once the owner's plan is ready");
        h.assertTrue(!StoneTreantHabitat.permitsTerrain(surface, BlockPos.ZERO, forbidden), "Distant world rejected first");
        var owner = new ChunkPos(feet);
        var calls = new AtomicInteger();
        h.assertTrue(!StoneTreantHabitat.canUnfoldTerrain(surface, feet, pos -> {
            h.assertTrue(owner.equals(pos), "Only ask for the centre owner");
            calls.incrementAndGet();
            return null;
        }) && calls.get() == 1, "A missing centre is never retried or force-loaded");
        var wrong = new ProtoChunk(new ChunkPos(owner.x - 1, owner.z), UpgradeData.EMPTY, h.getLevel(),
                h.getLevel().registryAccess().registryOrThrow(Registries.BIOME), null);
        h.assertTrue(!StoneTreantHabitat.permitsTerrain(surface, feet, ignored -> wrong), "No wrong owner alias");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyUnblendedDryGroundAtTheActualFeetHeightCanSupportUnfolding(GameTestHelper h) {
        var c = new Column(Region.CANYON, 85, false, false, 1, false);
        h.assertTrue(StoneTreantHabitat.dry(c, 86) && !StoneTreantHabitat.dry(c, 85)
                && !StoneTreantHabitat.dry(c, 87), "Static solid top is one below the feet");
        h.assertTrue(!StoneTreantHabitat.dry(new Column(Region.CANYON, 85, true, false, 1, false), 86)
                && !StoneTreantHabitat.dry(new Column(Region.CANYON, 85, false, true, 1, false), 86)
                && !StoneTreantHabitat.dry(new Column(Region.CANYON, 85, false, false, 1, true), 86)
                && !StoneTreantHabitat.dry(new Column(Region.CANYON, 85, false, false, .999, false), 86),
                "No salt crust, road, sea or blended shelf");
        h.succeed();
    }

    private StoneTreantSiteRulesGameTests() {}
}
