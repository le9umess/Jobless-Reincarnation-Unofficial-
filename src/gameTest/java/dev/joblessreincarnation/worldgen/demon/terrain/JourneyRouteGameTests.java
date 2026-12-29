package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.util.HashMap;
import java.util.TreeSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyRouteGameTests {
    private static final long TRIAL = 945601272413284209L;

    private JourneyRouteGameTests() {}

    @GameTest(template = "empty", batch = "journeyRoute")
    public static void journeyRouteKeepsTheExistingRoadAndTheTwoGuardSightlines(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var route = JourneyRoute.plan(atlas);
        h.assertTrue(route != null && route.equals(JourneyRoute.plan(new DemonAtlas(TRIAL))),
                "Reopened atlas changed the layout");
        h.assertTrue(route.scout().equals(new BlockPos(8231, 84, -3226))
                && route.camp().equals(new BlockPos(8435, 87, -3112))
                && route.pass().equals(new BlockPos(8582, 138, -2752)), "The three atlas stops moved");
        // The escort stops two cells farther back on the old bend, still on the trail.
        h.assertTrue(route.cover().equals(new BlockPos(8584, 138, -2768)), "R3 guide halt moved");
        var sights = route.sight(atlas);
        h.assertTrue(sights.size() == 2, "Both watch posts are required");
        checkSurvey(h, sights.getFirst(), new Vec3(8588.50, 132, -2730.30), .95145);
        checkSurvey(h, sights.getLast(), new Vec3(8593.70, 132, -2732.30), .67538);

        // Moving the guards down a step gave the R2 stop just enough cover. Keep the
        // original datum and use a separate forward point for a centre-only false positive.
        var terrain = new IslandTerrain(atlas, atlas.main());
        var boar = sights.getLast().guard();
        double oldDepth = independentWorst(terrain, new BlockPos(8584, 138, -2766), boar, 2.2817);
        h.assertTrue(oldDepth > .50 && oldDepth < .60 && oldDepth < -sights.getLast().fromCover(),
                "Re-evaluate the old placement against the same R3 sentry");
        var forward = new BlockPos(8584, 138, -2764);
        double centre = independentDepth(terrain,forward,boar,2.2817,new double[]{0});
        double edge = independentWorst(terrain,forward,boar,2.2817);
        h.assertTrue(centre >= .50 && edge > 0 && edge < .50, "A centre-only check misses crown exposure");
        var small = new DemonAtlas(TRIAL, new DemonAtlas.Limits(-4096, -4096, 4096, 4096));
        h.assertTrue(JourneyRoute.plan(small) == null, "Fabricated a route on an excluded island");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyRoute")
    public static void journeyStopsUseActualDryFloorsAndTheLocalApproachAcrossSeeds(GameTestHelper h) {
        int bearings = 0;
        for (int i = 0; i < 36; i++) {
            long seed = switch (i) {
                case 0 -> TRIAL;
                case 1 -> Long.MIN_VALUE;
                case 2 -> Long.MAX_VALUE;
                case 3 -> -42L;
                default -> (i - 4L) * 0x9e3779b97f4a7c15L;
            };
            var atlas = new DemonAtlas(seed);
            var terrain = new IslandTerrain(atlas, atlas.main());
            var route = JourneyRoute.plan(atlas);
            h.assertTrue(route != null, "Unusable journey seed " + seed);
            var marks = atlas.marks();
            mark(h, terrain, route.scout(), marks.get(2));
            mark(h, terrain, route.camp(), marks.get(3));
            mark(h, terrain, route.pass(), marks.get(4));
            opening(h, atlas, terrain, route);
            overnight(h, atlas, terrain, route);
            int dx = route.pass().getX() - route.camp().getX();
            int dz = route.pass().getZ() - route.camp().getZ();
            double length = Math.hypot(dx, dz);
            double east = dx / length, south = dz / length;
            bearings |= 1 << ((east < 0 ? 1 : 0) | (south < 0 ? 2 : 0));
            approach(h, atlas, terrain, route, east, south);
        }
        h.assertTrue(bearings == 15, "Missing one or more rotated quadrants");
        h.succeed();
    }

    private static void mark(GameTestHelper h, IslandTerrain terrain, BlockPos p, DemonAtlas.Point mark) {
        var c = terrain.sample(p.getX(), p.getZ());
        h.assertTrue(p.getX() == mark.x() && p.getZ() == mark.z() && c.ground() + 1 == p.getY()
                && c.trail() && !c.sea() && !c.salt(), "Not a foot cell on the v1 trail: " + p);
    }

    private static void opening(GameTestHelper h, DemonAtlas atlas, IslandTerrain terrain, JourneyRoute route) {
        var stop = route.scout();
        var stone = route.quarry();
        double range = stop.distSqr(stone);
        h.assertTrue(range >= 25 && range <= 81 && stop.getY() == stone.getY(), "Encounter range " + atlas.seed());
        for (var p : BlockPos.betweenClosed(stone.offset(-1, 0, -1), stone.offset(1, 0, 1))) {
            var c = terrain.sample(p.getX(), p.getZ());
            h.assertTrue(!c.trail() && !CraterReserve.of(atlas).contains(p.getX(), p.getZ()),
                    "Unfold spans a trail or reserve: " + p);
            headroom(h, atlas, terrain, p);
        }
        for (var p : BlockPos.betweenClosed(stop, stone)) {
            h.assertTrue(terrain.sample(p.getX(), p.getZ()).ground() + 1 == p.getY(), "Step in pickup lane: " + p);
        }
    }

    private static void overnight(GameTestHelper h, DemonAtlas atlas, IslandTerrain terrain, JourneyRoute route) {
        var camp = route.camp();
        double gap = route.hearth().distSqr(route.rack());
        h.assertTrue(gap >= 9 && gap <= 20, "Overlapping or separated fixtures: " + atlas.seed());
        for (var p : List.of(route.hearth(), route.rack())) {
            h.assertTrue(p.getY() == camp.getY() && camp.distSqr(p) >= 16 && camp.distSqr(p) <= 25
                    && !terrain.sample(p.getX(), p.getZ()).trail()
                    && !CraterReserve.of(atlas).contains(p.getX(), p.getZ()), "Fixture in the lane: " + p);
            headroom(h, atlas, terrain, p);
        }
        // Three abreast on either approach, with an open ring to go round the party.
        for (var p : BlockPos.betweenClosed(camp.offset(-2, 0, -2), camp.offset(2, 0, 2))) {
            h.assertTrue(!p.equals(route.hearth()) && !p.equals(route.rack()), "Blocked escort seat");
            headroom(h, atlas, terrain, p);
        }
    }

    // Read the actual unblended strata. No chunk, no decorations, no claim about a player's build.
    private static void headroom(GameTestHelper h, DemonAtlas atlas, IslandTerrain terrain, BlockPos p) {
        var c = terrain.sample(p.getX(), p.getZ());
        h.assertTrue(!c.sea() && !c.salt() && c.blend() == 1 && c.ground() == p.getY() - 1,
                "Wet or uneven floor: " + atlas.seed() + " at " + p);
        var column = IslandStrata.column(atlas.seed(), p.getX(), p.getZ(), c, h.getLevel(), null);
        int y = p.getY();
        var support = column.getBlock(y - 1);
        h.assertTrue(support.isFaceSturdy(EmptyBlockGetter.INSTANCE, p.below(), Direction.UP)
                && support.getFluidState().isEmpty(), "No support: " + p);
        for (int k = 0; k < 3; k++) h.assertTrue(column.getBlock(y + k).isAir(), "Low ceiling: " + p);
    }

    private static void checkSurvey(GameTestHelper h, JourneyRoute.Sight view, Vec3 actual, double depth) {
        h.assertTrue(view.guard().distanceToSqr(actual) < 1e-12, "Snapped guard feet: " + view);
        h.assertTrue(view.fromPass() > .29 && Math.abs(-view.fromCover() - depth) < .0002,
                "The pass or an edge ray differs from the R3 survey: " + view);
    }

    private static void approach(GameTestHelper h, DemonAtlas atlas, IslandTerrain terrain,
                                 JourneyRoute route, double east, double south) {
        var pass = route.pass();
        var cover = route.cover();
        int x = cover.getX() - pass.getX(), z = cover.getZ() - pass.getZ();
        int radius = x * x + z * z;
        h.assertTrue(radius >= 144 && radius <= 289 && x * east + z * south <= -10
                && cover.getY() == pass.getY() && terrain.sample(cover.getX(), cover.getZ()).trail(),
                "The guide missed the approach bend: " + atlas.seed());
        headroom(h, atlas, terrain, cover);
        var views = route.sight(atlas);
        h.assertTrue(views.size() == 2, "Missing a guard: " + atlas.seed());
        for (int i = 0; i < 2; i++) {
            var view = views.get(i);
            var guard = view.guard();
            double dx = guard.x - pass.getX() - .5, dz = guard.z - pass.getZ() - .5;
            // Independent orthonormal projection of the two R3 survey points.
            double ux = i == 0 ? 6 : 11.2, uz = i == 0 ? 21.2 : 19.2;
            double span = Math.hypot(147, 360);
            h.assertTrue(Math.abs(dx * east + dz * south - (147 * ux + 360 * uz) / span) < 1e-8
                    && Math.abs(dz * east - dx * south - (147 * uz - 360 * ux) / span) < 1e-8,
                    "Gate scaled with route length or snapped to a grid centre: " + atlas.seed());
            int highest = Integer.MIN_VALUE;
            for (double a : CORNERS) for (double b : CORNERS) {
                var p = BlockPos.containing(guard.x + a, 0, guard.z + b);
                highest = Math.max(highest, terrain.sample(p.getX(), p.getZ()).ground() + 1);
            }
            h.assertTrue(guard.y == highest, "Guard clipped a natural step: " + atlas.seed());
            h.assertTrue(view.fromPass() > 0 && view.fromCover() <= -.5,
                    "Lost the head margin or player sight: " + atlas.seed() + " " + view);
            if (atlas.seed() == TRIAL || atlas.seed() == Long.MIN_VALUE || atlas.seed() == Long.MAX_VALUE) {
                double worst = independentWorst(terrain, cover, guard, i == 0 ? 2.0573 : 2.2817);
                h.assertTrue(Math.abs(worst + view.fromCover()) < 1e-7,
                        "Independent 81-ray depth mismatch: " + atlas.seed() + " " + view);
            }
        }

        // The raw approach to the closed door must still fit between the two bodies.
        BlockPos previous = pass;
        for (int f = 1; f <= 25; f++) {
            int u = pass.getX() + (int) Math.round(f * east);
            int v = pass.getZ() + (int) Math.round(f * south);
            var here = new BlockPos(u, terrain.sample(u, v).ground() + 1, v);
            h.assertTrue(Math.abs(here.getY() - previous.getY()) <= 1, "Unwalkable gate step: " + here);
            for (var sight : views) {
                var p = sight.guard();
                h.assertTrue(Math.hypot(u + .5 - p.x, v + .5 - p.z) >= 1.5, "Guard blocked the gate: " + here);
            }
            previous = here;
        }
    }

    private static final double[] CORNERS = {-.36, 0, .36};

    /** Reference implementation: split by a sorted set of plane intersections, not the route's DDA. */
    private static double independentWorst(IslandTerrain terrain, BlockPos stop, Vec3 target, double top) {
        return independentDepth(terrain,stop,target,top,CORNERS);
    }

    private static double independentDepth(IslandTerrain terrain, BlockPos stop, Vec3 target, double top, double[] offsets) {
        double least = Double.POSITIVE_INFINITY;
        var heights = new HashMap<Long,Integer>();
        for (double dx : offsets) for (double dz : offsets) {
            var a = stop.getBottomCenter().add(dx, 2.05271491875, dz);
            for (double sx : offsets) for (double sz : offsets) {
                var b = target.add(sx, top, sz);
                var cuts = new TreeSet<Double>();
                cuts.add(1.0);
                split(cuts, a.x, b.x);
                split(cuts, a.z, b.z);
                double enter = 0, depth = Double.NEGATIVE_INFINITY;
                for (double exit : cuts) {
                    if (exit - enter > 1e-8) {
                        var ray = a.lerp(b, (enter + exit) * .5);
                        var x = (int) Math.floor(ray.x);
                        var z = (int) Math.floor(ray.z);
                        int feet = heights.computeIfAbsent(BlockPos.asLong(x, 0, z),
                                key -> terrain.sample(x, z).ground() + 1);
                        depth = Math.max(depth, feet - ray.y);
                    }
                    enter = exit;
                }
                least = Math.min(least, depth);
            }
        }
        return least;
    }

    private static void split(TreeSet<Double> cuts, double a, double b) {
        for (int edge = (int) Math.floor(Math.min(a, b)) + 1; edge < Math.max(a, b); edge++) {
            cuts.add((edge - a) / (b - a));
        }
    }
}
