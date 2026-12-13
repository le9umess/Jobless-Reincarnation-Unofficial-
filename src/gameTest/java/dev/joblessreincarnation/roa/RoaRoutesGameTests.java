package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaRoutesGameTests {
    private static final long FINGERPRINT = -1472187851768969766L;

    static RoaEnvironment sample(BlockPos shift) {
        var points = Map.of(
                "village_fork", new BlockPos(24, 75, 92).offset(shift),
                "west_bend", new BlockPos(-107, 74, 92).offset(shift),
                "avenue_bend", new BlockPos(-114, 76, -564).offset(shift),
                "west_gate", new BlockPos(177, 76, -564).offset(shift),
                "city_origin", new BlockPos(177, 72, -651).offset(shift));
        var marks = new RegionLandmarks(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
                "roa_environment_v1"), FINGERPRINT, points);
        return new RoaEnvironment(1, 945601272413284209L, UUID.fromString("281118f9-fc93-3c99-80f0-94e7c3154ad3"),
                shift.getX(), shift.getZ(), "v02", "99a0f4305062cbb4c48daf3d5df9563d0d40fc514924ec76b61f76a37a9241b3", marks);
    }

    @GameTest(template = "empty")
    public static void savedRoadSignAndRoutesHaveCorrectStops(GameTestHelper h) {
        var env = sample(BlockPos.ZERO);
        h.assertValueEqual(RoaRoutes.villageSign(env), new BlockPos(-24, 75, 88), "The sign uses the same shoulder and planned grade");
        var escort = RoaRoutes.build(env, false, true);
        var inbound = RoaRoutes.build(env, false, false);
        var returning = RoaRoutes.build(env, true, false);
        h.assertValueEqual(escort.points().size(), 16, "Escort includes the public market and mansion approach");
        h.assertValueEqual(inbound.points().size(), 7, "Public journey ends at the west gate stop");
        h.assertValueEqual(escort.skipIndex(), 5, "First trip skips only to the outside of the gate");
        h.assertValueEqual(inbound.skipIndex(), 6, "Public inbound skip lands at the stop");
        h.assertValueEqual(returning.skipIndex(), 6, "Public return skip lands beside the village sign");
        h.assertValueEqual(escort.points().get(0), new Vec3(-23.5, 74.9375, 92.5), "The start is south of the sign on the path top");
        h.assertValueEqual(escort.points().get(1), new Vec3(-101.5, 73.9375, 92.5), "Approach the first turn on the road top");
        h.assertValueEqual(escort.points().get(2), new Vec3(-106.5, 74, 87.5), "Leave the first turn on the graded shoulder");
        h.assertValueEqual(escort.points().get(3), new Vec3(-113.5, 75.9375, -558.5), "Approach the second turn on the road top");
        h.assertValueEqual(escort.points().get(4), new Vec3(-108.5, 75.9375, -563.5), "Leave the second turn on the graded shoulder");
        h.assertValueEqual(escort.points().get(5), new Vec3(169.5, 76, -563.5), "Skip remains outside the west gate");
        h.assertValueEqual(escort.points().get(6), new Vec3(201.5, 76, -563.5), "Coach stop is on the avenue, away from the guard");
        h.assertValueEqual(escort.points().getLast(), new Vec3(268.5, 76, -575.5), "Escort stops outside the mansion gate");
        var reversed = new ArrayList<>(inbound.points());
        Collections.reverse(reversed);
        h.assertValueEqual(returning.points(), reversed, "Return uses the exact public route in reverse");
        h.assertValueEqual(escort.points().subList(0, inbound.points().size()), inbound.points(), "Both outbound routes share the road and stop");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void routeUsesSavedCoordinatesAndRejectsReverseEscort(GameTestHelper h) {
        var original = sample(BlockPos.ZERO);
        var shifted = sample(new BlockPos(37, 5, -11));
        var a = RoaRoutes.build(original, false, true).points();
        var b = RoaRoutes.build(shifted, false, true).points();
        h.assertValueEqual(RoaRoutes.villageSign(shifted), RoaRoutes.villageSign(original).offset(37, 5, -11), "Sign follows the saved environment");
        for (int i = 0; i < a.size(); i++) {
            var old = a.get(i);
            var next = b.get(i);
            h.assertTrue(Math.abs(next.x - old.x - 37) < 1.0e-8 && Math.abs(next.z - old.z + 11) < 1.0e-8,
                    "Waypoint " + i + " translates with saved anchors");
            // Paving is hashed by world X/Z; changing location can switch path versus full-block top.
            h.assertTrue(Math.abs(next.y - old.y - 5) <= 1.0 / 16.0 + 1.0e-8,
                    "Waypoint " + i + " respects the translated grade and path top");
        }
        boolean rejected = false;
        try { RoaRoutes.build(original, true, true); }
        catch (IllegalArgumentException expected) { rejected = true; }
        h.assertTrue(rejected, "Do not silently interpret a reverse escort as a public trip");
        h.succeed();
    }

    private RoaRoutesGameTests() {}
}
