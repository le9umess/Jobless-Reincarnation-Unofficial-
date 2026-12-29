package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Inspect the first seated update itself, before a second director order can repair the gaze. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyFirstSeatGameTests {
    private JourneyFirstSeatGameTests() {}

    @GameTest(template = "empty", batch = "journeyFirstSeat")
    public static void newlyPlacedPairFacesTheHearthOnTheInitialOrder(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var stove = f.at().north(4);
            var seats = placeHearth(h, f, stove);
            h.assertTrue(f.party().settle(seats.guide(), seats.eris(), true, f.player(), stove),
                    "Both exact seats should be available immediately");
            assertFacing(h, f.party(), seats, stove);
        });
    }

    @GameTest(template = "empty", batch = "journeyFirstSeat")
    public static void lastArrivalFacesTheHearthBeforeTheNextDirectorOrder(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var stove = f.at().north(4);
            var seats = placeHearth(h, f, stove);
            var party = f.party();
            h.assertTrue(party.settle(seats.guide().south(), seats.eris(), false, f.player()),
                    "Start the same guide one block short, with Eris already in position");
            var guide = (RuijerdActor) party.guide();
            var eris = party.eris();
            h.assertFalse(party.settle(seats.guide(), seats.eris(), true, f.player(), stove),
                    "A pending order must not count as a seated arrival");
            h.assertTrue(guide.campPose() == CampPose.STAND && eris.campPose() == CampPose.STAND,
                    "No sitting until both have arrived");

            // Compress the last unobstructed step on the existing synchronous fixture. The downward
            // component establishes real floor contact; no teleport, yaw write or forced onGround.
            guide.move(MoverType.SELF, new Vec3(0, -.08, -1));
            h.assertTrue(guide.onGround() && guide.position().distanceToSqr(seats.guide().getBottomCenter()) < 1e-6,
                    "Guide did not take the final step on the test floor");
            h.assertTrue(party.tickAt(List.of(f.player()), f.level().getGameTime()+1),
                    "Lost the active journey lease");
            h.assertTrue(party.guide() == guide && party.eris() == eris, "Arrival must retain both actors");
            // Do not issue settle again, or call faceFire: this is the first SITTING update.
            assertFacing(h, party, seats, stove);
        });
    }

    private static JourneyCamp.FireSeats placeHearth(GameTestHelper h, JourneyPartyGameTests.Stage f, BlockPos stove) {
        // Same north-facing camp geometry as P3. The fixture owns and restores the whole test pad.
        var at = f.at();
        var route = new JourneyRoute(at.north(40), at.north(35), at, stove, stove.east(4),
                at.south(36), at.south(40));
        var hearth = DemonBlocks.get("camp_stone_hearth").defaultBlockState().setValue(BlockStateProperties.LIT, false);
        h.assertTrue(f.level().setBlock(stove, hearth, 2), "Expected a real stone hearth");
        var seats = JourneyCamp.fireSeats(f.level(), route, stove, null, null);
        h.assertTrue(seats != null && seats.guide().equals(stove.west(2).south())
                && seats.eris().equals(stove.east(2).south()), "Expected two offset seats, not a straight line");
        return seats;
    }

    private static void assertFacing(GameTestHelper h, JourneyParty party, JourneyCamp.FireSeats seats, BlockPos stove) {
        var guide = (RuijerdActor) party.guide();
        var eris = party.eris();
        h.assertTrue(guide.campPose() == CampPose.SITTING && eris.campPose() == CampPose.STAND,
                "Only Ruijerd sits at this stop");
        checkYaw(h, guide, seats.guide(), stove, eris, "Ruijerd");
        checkYaw(h, eris, seats.eris(), stove, guide, "Eris");
    }

    private static void checkYaw(GameTestHelper h, Mob actor, BlockPos feet, BlockPos stove, Mob other, String name) {
        h.assertTrue(actor.onGround() && actor.position().distanceToSqr(feet.getBottomCenter()) < 1e-6,
                name + " changed feet on arrival");
        var toFire = stove.getBottomCenter().subtract(actor.position()).normalize();
        var toPeer = other.position().subtract(actor.position()).normalize();
        h.assertTrue(toFire.dot(toPeer) < .90, "The test must distinguish the other actor from the fire");
        // Minecraft yaw 0 looks south. Facing the other seat would be off by 26.565 degrees.
        for (float yaw : new float[]{actor.getYRot(), actor.yBodyRot, actor.getYHeadRot()}) {
            // Minecraft samples sin/cos independently. Compare directions without the lookup table's
            // small length error (e.g. the correct -116.56505 degrees has length 0.99996165).
            var facing = Vec3.directionFromRotation(0, yaw).normalize();
            h.assertTrue(facing.dot(toFire) > .99999 && facing.dot(toPeer) < .90,
                    name + " faced the wrong point on the first seated update: yaw=" + yaw
                            + " body=" + actor.yBodyRot + " head=" + actor.getYHeadRot());
        }
    }
}
