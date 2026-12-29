package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Access the real settlement overlay here without exposing its package-private kit to production callers. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireRoadGameTests {
    private static final long PRIMARY = 945601272413284209L;
    private static final long[] SEEDS = {PRIMARY, -7129175840844464482L, -42L, 0L,
            Long.MIN_VALUE, Long.MAX_VALUE, -121604403994119124L, 8318378929448679369L};

    @GameTest(template = "empty")
    public static void firstFireRoadIsRepeatableAndRejectsATruncatedAtlas(GameTestHelper h) {
        var plan = FirstFireRoad.plan(new DemonAtlas(PRIMARY));
        h.assertValueEqual(plan, FirstFireRoad.plan(new DemonAtlas(PRIMARY)), "Repeatable without sharing an atlas");
        var path = plan.path();
        h.assertValueEqual(path.getFirst(), new BlockPos(7598, 75, -2952), "Central landing");
        h.assertValueEqual(path.getLast(), new BlockPos(7988, 97, -3047), "Meeting square");
        for (int n : new int[]{0, plan.warningIndex(), plan.villageIndex(), path.size() - 1}) {
            var aim = path.get(n).getBottomCenter();
            h.assertTrue(plan.nearest(aim.add(.1, 0, -.1)) == n, "Locate feet near a waypoint");
        }
        var far = path.getFirst().getBottomCenter().add(0, 100, 0);
        h.assertTrue(path.get(plan.nearest(far)).getBottomCenter().distanceToSqr(far) > 24 * 24,
                "A nearest index alone must not count as reaching a marker");
        var limits = new DemonAtlas.Limits(-1000, -1000, 1000, 1000);
        var absent = FirstFireRoad.plan(new DemonAtlas(PRIMARY, limits));
        h.assertTrue(absent.path().isEmpty() && absent.warningIndex() == -1 && absent.villageIndex() == -1
                && absent.nearest(Vec3.ZERO) == -1, "No route on an unsupported atlas");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void firstFireRoadMatchesTheKitAndBothStructureModes(GameTestHelper h) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon/village/kit.json");
        VillageKit kit;
        try (var reader = h.getLevel().getServer().getResourceManager().openAsReader(id)) {
            kit = VillageKit.read(reader);
        }
        for (int i = 0; i < SEEDS.length; i++) {
            int n = i;
            h.runAfterDelay(i + 1, () -> {
                verify(h, SEEDS[n], kit);
                if (n == SEEDS.length - 1) h.succeed();
            });
        }
    }

    private static void verify(GameTestHelper h, long seed, VillageKit kit) {
        var atlas = new DemonAtlas(seed);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var on = new IslandSites(atlas, terrain, true);
        var off = new IslandSites(atlas, terrain, false);
        var village = new MigurdPlan(atlas, terrain, kit).plan();
        var meeting = village.meeting();
        var end = new BlockPos(meeting.x(), meeting.y(), meeting.z());
        var route = FirstFireRoad.plan(atlas);
        var path = route.path();
        h.assertTrue(!path.isEmpty() && village.doors().size() == 12, "Road and houses at " + seed);
        h.assertValueEqual(path.getLast(), end, "Use the actual village meeting point");
        h.assertTrue(new HashSet<>(path).size() == path.size(), "No loops");
        var wake = atlas.marks().getFirst();
        h.assertValueEqual(path.getFirst(), new BlockPos(wake.x(), terrain.sample(wake.x(), wake.z()).ground()+1, wake.z()),
                "Start at the real camp, not the fire");
        Map<VillageKit.Point, Character> overlay = new HashMap<>();
        for (var edit : village.edits()) overlay.put(edit.pos(), edit.code());
        for (int i = 0; i < path.size(); i++) {
            var pos = path.get(i);
            int x = pos.getX(), z = pos.getZ();
            int dx = Math.abs(x - wake.x()), dz = z - wake.z();
            h.assertFalse(dz == -3 && (dx == 0 || dx == 2 || dx == 5) || dx == 5 && dz >= -2 && dz <= 0,
                    "Avoid camp fixtures and both companion flanks");
            var raw = terrain.sample(x, z);
            h.assertTrue(raw.trail() && !raw.sea() && raw.blend() == 1 && !raw.salt()
                    && !on.reservedFull(x, z) && !off.reservedFull(x, z)
                    && on.ground(x, z, raw.ground()) + 1 == pos.getY()
                    && off.ground(x, z, raw.ground()) + 1 == pos.getY(), "Natural road " + pos);
            if (i > 0) {
                var previous = path.get(i - 1);
                h.assertTrue(Math.abs(x - previous.getX()) + Math.abs(z - previous.getZ()) == 1
                        && Math.abs(pos.getY() - previous.getY()) <= 1, "One walkable step " + pos);
            }
            if (Math.abs(x - end.getX()) <= MigurdPlan.RX && Math.abs(z - end.getZ()) <= MigurdPlan.RZ) {
                char floor = overlay.getOrDefault(new VillageKit.Point(x, pos.getY() - 1, z), '?');
                h.assertTrue("pcx".indexOf(floor) >= 0, "Actual paving beneath " + pos + " on " + seed);
                for (int dy = 0; dy < 4; dy++)
                    h.assertTrue(overlay.getOrDefault(new VillageKit.Point(x, pos.getY() + dy, z), '.') == '.',
                            "No overhead village obstruction at " + pos);
            }
            if (i < route.villageIndex()) h.assertTrue(pos.distSqr(end) > 18 * 18, "Approach cue at first entry");
        }
        h.assertTrue(path.get(route.villageIndex()).distSqr(end) <= 18 * 18, "Approach precedes the square");
        var halt = path.get(route.warningIndex());
        h.assertTrue(Math.abs(halt.getX() - end.getX()) > MigurdPlan.RX + 1
                || Math.abs(halt.getZ() - end.getZ()) > MigurdPlan.RZ + 1, "Stop outside village");
        for (int x = halt.getX() - 1; x <= halt.getX() + 1; x++)
            for (int z = halt.getZ() - 1; z <= halt.getZ() + 1; z++) {
                var c = terrain.sample(x, z);
                h.assertTrue(c.trail() && !c.sea() && !c.salt() && c.blend() == 1
                        && !on.reservedFull(x, z) && c.ground() + 1 == halt.getY(), "Level 3x3 halt");
            }
    }
}
