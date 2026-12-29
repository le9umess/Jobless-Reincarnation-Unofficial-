package dev.joblessreincarnation.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonMusicGameTests {
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty")
    public static void onlyOpenVerifiedOverworldPlaysAtTheSameColdCamp(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var source = level.getChunkSource();
        var atlas = new DemonAtlas(level.getSeed());
        var camp = atlas.marks().getFirst();
        int x = camp.x(), z = camp.z();
        var nether = level.getServer().getLevel(Level.NETHER);
        var end = level.getServer().getLevel(Level.END);
        h.assertTrue(nether != null && end != null, "Expected stock GameTest dimensions");
        h.assertTrue(source.getChunkNow(x >> 4, z >> 4) == null, "The remote camp starts cold");
        h.assertTrue(DemonMusic.onLand(atlas, x, 75, z), "Test a real camp column");
        h.assertTrue(DemonWorlds.phase(level) == Phase.LEGACY && DemonWorlds.active(source.randomState()) == null,
                "Test server must start unbound");
        h.assertFalse(DemonMusic.contains(level, x, 75, z), "Legacy world");
        DemonMusicAdmission.check(level, Phase.INVALID, atlas, false, () ->
                h.assertFalse(DemonMusic.contains(level, x, 75, z), "Rejected world identity"));
        DemonMusicAdmission.check(level, Phase.SEALED, atlas, true, () ->
                h.assertFalse(DemonMusic.contains(level, x, 75, z), "An active atlas is not enough"));
        DemonMusicAdmission.check(level, Phase.OPEN, atlas, false, () ->
                h.assertFalse(DemonMusic.contains(level, x, 75, z), "Missing verified snapshot"));
        var foreign = new DemonAtlas(level.getSeed() ^ 1L);
        var other = foreign.marks().getFirst();
        h.assertTrue(DemonMusic.onLand(foreign, other.x(), 75, other.z()), "Foreign location must be dry");
        DemonMusicAdmission.check(level, Phase.OPEN, foreign, true, () ->
                h.assertFalse(DemonMusic.contains(level, other.x(), 75, other.z()), "Atlas seed mismatch"));
        DemonMusicAdmission.check(level, Phase.OPEN, atlas, true, () -> {
            h.assertTrue(DemonMusic.contains(level, x, 75, z), "Verified open camp");
            h.assertFalse(DemonMusic.contains(level, x, 0, z), "Do not bypass the depth check when open");
            h.assertFalse(DemonMusic.contains(level, atlas.main().x() + atlas.main().gate(), 260,
                    atlas.main().z()), "Do not play over the offshore barrier");
            for (var away : List.of(nether, end)) {
                h.assertTrue(DemonWorlds.phase(away) == Phase.OPEN, "Phase alone sees the overworld");
                h.assertFalse(DemonMusic.contains(away, x, 75, z), "Reject same coordinates in " + away.dimension());
            }
        });
        h.assertTrue(DemonWorlds.phase(level) == Phase.LEGACY && DemonWorlds.active(source.randomState()) == null,
                "No admission left behind");
        h.assertFalse(DemonMusic.contains(level, x, 75, z), "No stale positive result");
        h.assertTrue(source.getChunkNow(x >> 4, z >> 4) == null, "Sampling must leave the remote camp cold");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void dryShoreEndsAtTheActualLastColumnOnStoryAndWildIslands(GameTestHelper h) {
        // Frozen atlas v1. These adjacent water columns are inside the bounding circle.
        shore(h, SEED, 10218, 10219, -3072);
        shore(h, -7129175840844464482L, 12308, 12309, 624);
        shore(h, -42L, -14425, -14426, 2112);
        shore(h, -42L, -33294, -33293, -22784);
        shore(h, -42L, -49190, -49189, -47616);
        shore(h, 0L, 29973335, 29973336, 29972160);
        var changed = new DemonAtlas(42);
        h.assertFalse(DemonMusic.onLand(changed, 10218, 63, -3072), "Same position, different seed");
        h.assertFalse(DemonMusic.onLand(changed, 10888, 300, 624), "Empty island cell");
        for (int n : new int[]{Integer.MIN_VALUE, Integer.MAX_VALUE})
            h.assertFalse(DemonMusic.onLand(changed, n, 75, n), "No coordinate overflow");
        h.succeed();
    }

    private static void shore(GameTestHelper h, long seed, int dry, int wet, int z) {
        var atlas = new DemonAtlas(seed);
        var island = atlas.at(dry, z).orElseThrow();
        var terrain = new IslandTerrain(atlas, island);
        h.assertTrue(Math.abs(wet - island.x()) < island.radius() && island.z() == z
                && !terrain.sample(dry, z).sea() && terrain.sample(wet, z).sea(), "Shore fixture " + dry);
        h.assertTrue(DemonMusic.onLand(atlas, dry, 63, z), "Last dry column " + dry);
        h.assertFalse(DemonMusic.onLand(atlas, wet, 63, z), "First sea column " + wet);
        // Check non-axial bearings at flight height. Recompute the angle after snapping to integer columns.
        for (int deg = 0; deg < 360; deg += 30) {
            double angle = StrictMath.toRadians(deg);
            for (int offset : new int[]{-2, 0, 2}) {
                double radius = island.shore(angle) + offset;
                int dx = (int) StrictMath.rint(StrictMath.cos(angle) * radius);
                int dz = (int) StrictMath.rint(StrictMath.sin(angle) * radius);
                boolean land = StrictMath.hypot(dx, dz) <= island.shore(StrictMath.atan2(dz, dx));
                h.assertTrue(DemonMusic.onLand(atlas, island.x() + dx, 260, island.z() + dz) == land,
                        "Polar coast " + dry + " at " + deg + " degrees, offset " + offset);
            }
        }
    }

    @GameTest(template = "empty")
    public static void rejectWaterBlendOutsideAndIncompleteAtlasEvenAtAltitude(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var transition = terrain.sample(11796, -3072);
        var outside = terrain.sample(11944, -3072);
        h.assertTrue(transition.blend() > 0 && transition.blend() < 1, "Outer blend");
        h.assertTrue(!outside.sea() && outside.blend() == 0, "The exterior sentinel is not land");
        for (int x : new int[]{10408, 10664, 11176, 11688, 11796, 11943, 11944, 11945})
            h.assertFalse(DemonMusic.onLand(atlas, x, 311, -3072), "Offshore x=" + x);
        h.assertFalse(DemonMusic.onLand(atlas, 11944, 311, 512), "Square corner");
        var small = new DemonAtlas(SEED, new DemonAtlas.Limits(-10000, -10000, 10000, 10000));
        h.assertTrue(!small.hasRoom() && small.at(7598, -2952).isPresent(), "Camp fits but island does not");
        h.assertFalse(DemonMusic.onLand(small, 7598, 75, -2952), "Incomplete island");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void drySaltAndAllRegionsUseTheLocalSolidTop(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var island = atlas.main();
        var terrain = new IslandTerrain(atlas, island);
        h.assertTrue(DemonMusic.onLand(atlas, 7598, 75, -2952), "Camp feet");
        h.assertTrue(DemonMusic.onLand(atlas, 7598, 50, -2952), "Camp ground 74 minus 24");
        h.assertFalse(DemonMusic.onLand(atlas, 7598, 49, -2952), "Camp minus 25");
        h.assertFalse(DemonMusic.onLand(atlas, 7598, 0, -2952), "Deep mine");
        h.assertTrue(DemonMusic.onLand(atlas, 10218, 38, -3072), "Coast ground 62 minus 24");
        h.assertFalse(DemonMusic.onLand(atlas, 10218, 37, -3072), "Coast minus 25");
        var missing = EnumSet.allOf(IslandTerrain.Region.class);
        boolean salt = false;
        for (int dx = -island.radius(); dx <= island.radius() && (!missing.isEmpty() || !salt); dx += 64) {
            for (int dz = -island.radius(); dz <= island.radius(); dz += 64) {
                int x = island.x() + dx, z = island.z() + dz;
                var col = terrain.sample(x, z);
                if (col.sea() || col.blend() != 1) continue;
                if (!missing.remove(col.region()) && (salt || !col.salt())) continue;
                salt |= col.salt();
                h.assertTrue(DemonMusic.onLand(atlas, x, 311, z), "Above " + col.region());
                h.assertTrue(DemonMusic.onLand(atlas, x, col.ground() - 24, z), "At depth limit " + col.region());
                h.assertFalse(DemonMusic.onLand(atlas, x, col.ground() - 25, z), "Below " + col.region());
            }
        }
        h.assertTrue(salt && missing.isEmpty(), "Expected dry salt and all regions, missing " + missing);
        h.succeed();
    }
}
