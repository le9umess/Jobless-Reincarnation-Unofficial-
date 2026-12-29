package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChartNavigationGameTests {
    private static final long TRIAL = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("4a76d25f-1379-4cba-a32c-e8d214790101");
    private static final Predicate<Island> NEVER = island -> {
        throw new AssertionError("Unexpected chart lookup for " + island);
    };

    private ChartNavigationGameTests() {}

    @GameTest(template = "empty", batch = "chartNavigation01")
    public static void chartUsesTheActualIslandSurveyPlan(GameTestHelper h) {
        checkSurvey(h, TRIAL, 2, 0, 25240, 1920);
        checkSurvey(h, 0L, 1, 1, 13864, 14384);
        h.succeed();
    }

    private static void checkSurvey(GameTestHelper h, long seed, int col, int row, int x, int z) {
        var atlas = new DemonAtlas(seed);
        var expected = atlas.wild(col, row).orElseThrow();
        h.assertTrue(expected.x() == x && expected.z() == z, "Atlas fixture changed " + seed);
        var enabled = new IslandSurface(atlas, true, WORLD);
        var disabled = new IslandSurface(atlas, false, WORLD);
        var checked = new ArrayList<Island>();
        var found = ChartNavigation.next(atlas, atlas.main(), enabled.structuresEnabled(), i -> false,
                i -> atlas.limits().fits(i.x(), i.z(), i.reach()), i -> {
                    checked.add(i);
                    var plan = IslandSurveyPlan.choose(true, enabled.surveySites(WORLD, i));
                    h.assertValueEqual(plan.stream().map(IslandDiscovery.Site::id).toList(),
                            List.of("bones", "wreck", "mine"), "Frozen core trio " + seed);
                    return plan.size() == 3;
                });
        h.assertTrue(expected.equals(found) && checked.equals(List.of(expected)), "Nearest eligible plan " + seed);
        h.assertTrue(IslandSurveyPlan.choose(false, disabled.surveySites(WORLD, expected)).isEmpty(),
                "Disabled wild island unexpectedly qualified");
        h.assertTrue(ChartNavigation.next(atlas, atlas.main(), disabled.structuresEnabled(), NEVER, NEVER, NEVER) == null,
                "Disabled structures must not start a remote survey");
    }

    @GameTest(template = "empty", batch = "chartNavigation01")
    public static void chartOrdersBeforeSurveyAndSkipsTheOrigin(GameTestHelper h) {
        var a = new DemonAtlas(TRIAL);
        var first = a.wild(2, 0).orElseThrow();
        var second = a.wild(0, -2).orElseThrow();
        var third = a.wild(-1, 1).orElseThrow();
        var fourth = a.wild(2, -2).orElseThrow();
        var visits = new ArrayList<Island>();
        var target = ChartNavigation.next(a, a.main(), true, first::equals, i -> !second.equals(i), i -> {
            visits.add(i);
            return !third.equals(i);
        });
        h.assertTrue(fourth.equals(target) && visits.equals(List.of(third, fourth)), "Survey order or short circuit");
        h.assertTrue(ChartNavigation.next(a, a.main(), true, i -> true, i -> true, NEVER) == null, "All complete");
        h.assertTrue(ChartNavigation.next(a, a.main(), true, i -> false, i -> false, NEVER) == null, "All outside");
        h.assertTrue(a.wild(3, 0).orElseThrow().equals(
                ChartNavigation.next(a, first, true, i -> false, i -> true, i -> true)), "Recenter on completed wild island");
        var corner = a.wild(-6, -6).orElseThrow();
        h.assertTrue(corner.equals(ChartNavigation.next(a, a.main(), true, i -> false, corner::equals, i -> true)),
                "Grid corner at six included even when distance squared exceeds int");
        h.assertTrue(ChartNavigation.next(a, first, true, i -> false, corner::equals, NEVER) == null,
                "Grid outside six from wild origin");
        var limited = new DemonAtlas(TRIAL, new DemonAtlas.Limits(-15000, -15000, 15000, 15000));
        h.assertTrue(limited.hasRoom() && ChartNavigation.next(limited, limited.main(), true, i -> false,
                i -> true, NEVER) == null, "Initial border excludes all destinations");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chartNavigation01")
    public static void chartRealEquidistantIslandsUseGridOrder(GameTestHelper h) {
        var a = new DemonAtlas(693);
        var left = a.wild(-4, 4).orElseThrow();
        var right = a.wild(5, -3).orElseThrow();
        for (var island : List.of(left, right)) {
            long dx = (long) island.x() - a.main().x(), dz = (long) island.z() - a.main().z();
            h.assertTrue(dx * dx + dz * dz == 4_782_334_464L, "Tie fixture changed");
        }
        var pair = List.of(right, left);
        var calls = new ArrayList<Island>();
        var best = ChartNavigation.next(a, a.main(), true, i -> false, pair::contains, i -> {
            calls.add(i);
            return true;
        });
        h.assertTrue(left.equals(best) && calls.equals(List.of(left)), "Equal-distance winner must be deterministic");
        var invalid = new Island(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
                2048, false, 1, 2, 3);
        h.assertTrue(ChartNavigation.next(a, invalid, true, NEVER, NEVER, NEVER) == null, "Wrapped invalid cell");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chartNavigation01")
    public static void chartRelativeBearingsAndNearbyThreshold(GameTestHelper h) {
        for (int points : new int[]{8, 16}) {
            for (int i = 0; i < points; i++) {
                for (double offset : new double[]{-.501, -.499, 0, .499, .501}) {
                    double rad = (i + offset) * (2 * Math.PI / points);
                    int wanted = Math.floorMod(i + (int) Math.round(offset), points) * (16 / points);
                    h.assertTrue(ChartNavigation.direction(StrictMath.sin(rad), -StrictMath.cos(rad), points) == wanted,
                            "Sector " + points + "/" + i + "/" + offset);
                }
            }
        }
        h.assertTrue(ChartNavigation.hint(0, 0) == -2 && ChartNavigation.hint(-48, 0) == -2
                && ChartNavigation.hint(Math.nextUp(48.0), 0) == 4 && ChartNavigation.hint(35, 35) == 6,
                "Horizontal Euclidean threshold or even compass index");
        h.assertTrue(ChartNavigation.direction(0, -0.0, 16) == -1 && ChartNavigation.hint(Double.NaN, 1) == -1
                && ChartNavigation.direction(0, Double.POSITIVE_INFINITY, 8) == -1
                && ChartNavigation.direction(Integer.MIN_VALUE, Integer.MAX_VALUE, 16) == 10,
                "Undefined or extreme heading");
        var a = new DemonAtlas(TRIAL);
        var dst = a.wild(2, 0).orElseThrow();
        var origin = new Vec3(a.main().x(), 70, a.main().z());
        var equivalent = new Vec3(dst.x() / 8.0, 18, (dst.z() - 128) / 8.0);
        h.assertTrue(ChartNavigation.bearing(Level.OVERWORLD, origin, dst) == 5
                && ChartNavigation.bearing(Level.OVERWORLD, new Vec3(88, 70, 352), dst) == 4
                && ChartNavigation.bearing(Level.NETHER, equivalent, dst) == 8
                && ChartNavigation.bearing(Level.END, origin, dst) == -1
                && ChartNavigation.bearing(Level.OVERWORLD, new Vec3(dst.x(), 30, dst.z()), dst) == -1
                && ChartNavigation.bearing(Level.NETHER, new Vec3(Double.MAX_VALUE, 70, 0), dst) == -1,
                "Bearing must reflect current position and supported dimension");
        h.succeed();
    }
}
