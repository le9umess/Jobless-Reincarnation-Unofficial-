package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.IntTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointSiteGameTests {
    private static final BlockPos CITY = new BlockPos(-413, 64, 97);

    @GameTest(template = "empty")
    public static void directionsNeverAuthorizeRemoteOrIndoorStaging(GameTestHelper h) {
        var north = CITY.offset(-10, 4, 72);
        var south = CITY.offset(-14, 4, 99);
        h.assertValueEqual(TurningPointSite.meeting(CITY, null), north, "Default meeting");
        h.assertValueEqual(TurningPointSite.meeting(CITY, SceneSite.STUDY), north, "Never navigate to the estate");
        h.assertValueEqual(TurningPointSite.meeting(CITY, SceneSite.SOUTH), south, "Return to last field");
        Vec3 at = Vec3.atBottomCenterOf(north);
        for (var remote : List.of(at.add(6.001, 0, 0), at.add(0, 1.501, 0),
                Vec3.atBottomCenterOf(SceneSite.STUDY.destination(CITY)))) {
            h.assertTrue(TurningPointSite.plan(CITY, remote, SceneSite.NORTH, p -> {
                throw new AssertionError("Remote positions must not probe " + p);
            }) == null, "No remote authorization");
        }
        h.assertTrue(TurningPointSite.plan(CITY, at.add(-6, 0, 0), null, p -> true) != null, "Omen radius is inclusive");
        h.assertTrue(TurningPointSite.plan(CITY, at, SceneSite.NORTH, p -> {
            h.assertTrue(SceneSite.NORTH.near(CITY, Vec3.atBottomCenterOf(p), 8), "No distant fallback probes");
            return false;
        }) == null, "No usable place means no proposal");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void theAxisTracksTheSavedCityAndNotTheViewersHeadOrOffset(GameTestHelper h) {
        for (var field : List.of(SceneSite.NORTH, SceneSite.SOUTH)) {
            var city = CITY.mutable();
            var at = Vec3.atBottomCenterOf(field.destination(city));
            var site = TurningPointSite.plan(city, at, field == SceneSite.NORTH ? SceneSite.SOUTH : null, p -> true);
            city.set(0, 0, 0);
            h.assertTrue(site != null && site.field() == field && site.city().equals(CITY), "Use actual nearby meadow");
            h.assertTrue(site.fits(at, p -> true), "The default composition must be playable");
            h.assertTrue(site.guard().getY() == site.performer().getY() && site.guard().distSqr(site.performer()) >= 4
                    && site.guard().distSqr(site.performer()) <= 9, "A single clash on one level");
            h.assertTrue(site.guard().getX() > site.centre().getX() && site.performer().getX() > site.centre().getX()
                    && site.companion().getX() < site.guard().getX(), "Stage to the east and shelter the companion");
            h.assertValueEqual(site.focus(), CITY.offset(88, 4, 72), "Original omen focus");
            var expected = field == SceneSite.NORTH ? new Vec3(-1, 0, 0) : new Vec3(-102, 0, 27).normalize();
            h.assertTrue(site.axis().distanceToSqr(expected) < 1e-16 && Math.abs(site.axis().length() - 1) < 1e-12,
                    "Wave must travel from city to meadow");
            var displaced = TurningPointSite.plan(CITY, Vec3.atBottomCenterOf(site.companion()), field, p -> true);
            h.assertTrue(displaced != null && !displaced.companion().equals(site.companion())
                    && displaced.axis().equals(site.axis()), "A viewer on the old mark changes positions but never the axis");
            h.assertFalse(site.fits(Vec3.atBottomCenterOf(site.companion()), p -> true), "Viewer entered a reserved column");
            h.assertFalse(site.fits(at, p -> !p.equals(site.performer())), "Reject a changed set instead of replanning");
            h.assertTrue(site.fits(at, p -> true), "No scene lock or camera required for the same safe proposal");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void displacedViewersGetAStableFrontRowAndOnlyOneProbePerColumn(GameTestHelper h) {
        for (var field : List.of(SceneSite.NORTH, SceneSite.SOUTH)) {
            var centre = field.destination(CITY);
            for (Vec3 delta : List.of(new Vec3(-2.7, 0, .41), new Vec3(2.83, 0, -.7),
                    new Vec3(1.1, 0, 2.63), new Vec3(.27, 0, -2.5))) {
                var viewer = Vec3.atBottomCenterOf(centre).add(delta);
                var seen = new HashSet<BlockPos>();
                var site = TurningPointSite.plan(CITY, viewer, field, p -> {
                    h.assertTrue(seen.add(p), "Repeated probe " + p);
                    return true;
                });
                h.assertTrue(site != null && site.fits(viewer, p -> true), "Offset " + delta);
                for (var mark : List.of(site.guard(), site.performer()))
                    h.assertTrue(Vec3.atBottomCenterOf(mark).subtract(viewer).dot(site.axis()) <= -1.5,
                            "Keep the action forward of the actual viewer");
                h.assertValueEqual(TurningPointSite.plan(CITY, viewer, field, p -> true), site, "Stable ordering");
            }
        }
        h.succeed();
    }

    private static TurningPointSite formation(BlockPos c, BlockPos g, BlockPos p) {
        return new TurningPointSite(SceneSite.NORTH, CITY, SceneSite.NORTH.destination(CITY), c, g, p,
                CITY.offset(88, 4, 72), new Vec3(-1, 0, 0));
    }

    @GameTest(template = "empty")
    public static void diagonalContactIncludesBothMiddleColumnsAndTheForwardClearance(GameTestHelper h) {
        var o = SceneSite.NORTH.destination(CITY);
        var viewer = Vec3.atBottomCenterOf(o);
        var guard = o.offset(3, 0, 1);
        var companion = o.offset(2, 0, 2);
        var diagonal = formation(companion, guard, o.offset(4, 0, -1));
        h.assertTrue(diagonal.fits(viewer, p -> true), "Two by one diagonal");
        h.assertTrue(formation(companion, guard, o.offset(5, 0, 0)).fits(viewer, p -> true), "Swapped axes");
        for (var wall : List.of(o.east(3), o.east(4), o.offset(5, 0, -1), o.offset(5, 0, -2), o.east(2)))
            h.assertFalse(diagonal.fits(viewer, p -> !wall.equals(p)), "Contact, approach, exit or sight blocked " + wall);
        h.assertFalse(diagonal.fits(viewer, p -> p.getX() < o.getX() + 5), "No entry through a solid wall");
        h.assertFalse(formation(companion, guard, o.offset(4, 1, -1)).fits(viewer, p -> true), "Mixed heights");
        h.assertFalse(formation(companion, guard, o.offset(3, 0, -3)).fits(viewer, p -> true), "Four blocks apart");
        h.assertFalse(formation(o.offset(-2, 0, 1), o.west(), o.east()).fits(viewer, p -> true),
                "Never sandwich the viewer");
        h.assertFalse(formation(o.offset(4, 0, -1), guard, o.offset(3, 0, -1)).fits(viewer, p -> true),
                "Do not place the companion ahead of the guard");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void theClashIsRecheckedWithoutMovingTheChosenMarks(GameTestHelper h) {
        var o = SceneSite.NORTH.destination(CITY);
        var viewer = Vec3.atBottomCenterOf(o);
        var original = TurningPointSite.plan(CITY, viewer, null, p -> true);
        h.assertTrue(original != null, "Open field");
        var contact = Vec3.atBottomCenterOf(original.guard()).lerp(Vec3.atBottomCenterOf(original.performer()), .5);
        var wall = BlockPos.containing(contact);
        h.assertFalse(original.fits(viewer, p -> !p.equals(wall)), "A new obstacle invalidates the original clash");
        var replacement = TurningPointSite.plan(CITY, viewer, null, p -> !p.equals(wall));
        h.assertTrue(replacement != null && !replacement.equals(original)
                && replacement.fits(viewer, p -> !p.equals(wall)), "Only a fresh search may use a different lane");
        h.assertTrue(TurningPointSite.plan(CITY, viewer, null, p -> p.getX() != o.getX() + 1) == null,
                "A wall across the front must not be bypassed by moving behind it");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyAnActualPersonalOmenInASealedWorldCanStart(GameTestHelper h) {
        var history = new RoaProgress(RoaProgress.Stage.TUTOR, true, true, RoaStudy.COURSES,
                Optional.empty(), Optional.empty(), 0);
        var birthday = new RoaStudy(0, RoaStudy.Checkpoint.BIRTHDAY, true, true, false, null, null);
        var done = birthday.claim().omen();
        for (var phase : Phase.values())
            h.assertTrue(TurningPointSite.witnessed(phase, history, done) == (phase == Phase.SEALED), "Phase " + phase);
        for (var incomplete : List.of(RoaStudy.EMPTY, birthday, birthday.claim(),
                new RoaStudy(0, RoaStudy.Checkpoint.OMEN, true, true, false, null, null),
                new RoaStudy(0, RoaStudy.Checkpoint.OMEN, true, true, true, null, IntTag.valueOf(7))))
            h.assertFalse(TurningPointSite.witnessed(Phase.SEALED, history, incomplete), "Incomplete or unreadable");
        h.assertFalse(TurningPointSite.witnessed(Phase.SEALED, RoaProgress.EMPTY, done), "No borrowed progress");
        var riding = history.board(new RoaProgress.Ride(UUID.randomUUID(), RoaProgress.Line.TO_BUENA));
        h.assertTrue(riding.ride().isPresent() && !TurningPointSite.witnessed(Phase.SEALED, riding, done),
                "Existing carriage ticket");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMeet", skyAccess = true)
    public static void aClearSkyAndDryFullSupportAreRequiredWithoutLoadingColdGround(GameTestHelper h) {
        var world = h.getLevel();
        var feet = h.absolutePos(new BlockPos(3, 2, 3));
        var roof = feet.above(3);
        var floor = feet.below();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        var originalFloor = world.getBlockState(floor);
        var originalFeet = world.getBlockState(feet);
        var originalRoof = world.getBlockState(roof);
        try {
            world.setBlock(floor, Blocks.GRASS_BLOCK.defaultBlockState(), flags);
            h.assertTrue(TurningPointSite.clear(world, feet), "Open ground");
            world.setBlock(roof, Blocks.GLASS.defaultBlockState(), flags);
            h.assertFalse(TurningPointSite.clear(world, feet), "A transparent roof still covers the stage");
            h.assertTrue(world.getBlockState(roof).is(Blocks.GLASS), "Never clear the roof");
            world.setBlock(roof, originalRoof, flags);
            for (var hazard : List.of(Blocks.AIR, Blocks.MAGMA_BLOCK, Blocks.CAMPFIRE)) {
                world.setBlock(floor, hazard.defaultBlockState(), flags);
                h.assertFalse(TurningPointSite.clear(world, feet), "Unsafe ground " + hazard);
            }
            world.setBlock(floor, Blocks.STONE.defaultBlockState(), flags);
            for (var obstruction : List.of(Blocks.WATER, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH, Blocks.STONE)) {
                world.setBlock(feet, obstruction.defaultBlockState(), flags);
                h.assertFalse(TurningPointSite.clear(world, feet), "No blocked or wet mark " + obstruction);
            }
        } finally {
            world.setBlock(roof, originalRoof, flags);
            world.setBlock(feet, originalFeet, flags);
            world.setBlock(floor, originalFloor, flags);
        }
        var cold = feet.offset(1_000_000, 0, 0);
        int x = cold.getX() >> 4, z = cold.getZ() >> 4;
        h.assertTrue(world.getChunkSource().getChunkNow(x, z) == null && !TurningPointSite.clear(world, cold)
                && world.getChunkSource().getChunkNow(x, z) == null, "A cold column stays cold");
        h.succeed();
    }
}
