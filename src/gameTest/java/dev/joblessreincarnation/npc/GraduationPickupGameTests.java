package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationPickupGameTests {
    @GameTest(template = "graduation_road", batch = "graduationPickupApproach", skyAccess = true, timeoutTicks = 1500)
    public static void theTutorWalksToAnotherOriginalSideWhenTheNearestPickupSideCannotMakeContact(GameTestHelper h) {
        run(h, Scenario.BLOCKED_SIGHT, 1480);
    }

    @GameTest(template = "graduation_road", batch = "graduationPickupStalledSide", skyAccess = true, timeoutTicks = 1800)
    public static void aStandableButSealedFirstSideRetriesAfterTheNativeWalkStalls(GameTestHelper h) {
        run(h, Scenario.SEALED_FIRST, 1780);
    }

    @GameTest(template = "graduation_road", batch = "graduationPickupEnclosed", skyAccess = true, timeoutTicks = 2400)
    public static void allEightBlockedPickupSidesEndWithoutLeadingTheHorseThroughAWall(GameTestHelper h) {
        run(h, Scenario.SEALED_HORSE, 2380);
    }

    private enum Scenario { BLOCKED_SIGHT, SEALED_FIRST, SEALED_HORSE }

    private static void run(GameTestHelper h, Scenario scenario, int deadline) {
        var visit = new Visit(h, scenario);
        try {
            visit.start();
            h.onEachTick(visit::tick);
            h.runAfterDelay(deadline, () -> {
                if (!visit.v.closed) {
                    var last = visit.v.teacher.position();
                    visit.v.close();
                    h.fail("Pickup did not finish for " + scenario + ", teacher at " + last);
                }
            });
        } catch (RuntimeException | Error failure) {
            visit.v.close();
            throw failure;
        }
    }

    private static final class Visit {
        final GameTestHelper h;
        final Scenario scenario;
        final ExcursionTestVillage v;
        final UUID trip = UUID.randomUUID();
        List<BlockPos> sides;
        BlockPos horseCell, first;
        Vec3 teacherStart, lastTeacher, horseStart, lastHorse;
        BlockPos pasture;
        int walkingTicks, blindTicksAtFirst;
        boolean loggedMovement, touchedHorse;
        long started;

        Visit(GameTestHelper h, Scenario scenario) {
            this.h = h;
            this.scenario = scenario;
            v = new ExcursionTestVillage(h);
        }

        void start() {
            v.install();
            // The original resident stays within the existing pasture receipt. Its full body clears the east wall.
            horseCell = v.gate.west(scenario == Scenario.BLOCKED_SIGHT ? 2 : 4);
            Vec3 grazing = Vec3.atBottomCenterOf(horseCell).add(-.25, 0, 0);
            v.horse.moveTo(grazing.add(0, .25, 0));
            v.horse.move(MoverType.SELF, new Vec3(0, -.5, 0));
            first = horseCell.east(2);
            sides = pickupSides(horseCell);
            if (scenario == Scenario.BLOCKED_SIGHT) {
                pillar(horseCell.east());
            } else {
                // A solid ring has no diagonal gap, and its top lies above the original side's floor scan.
                int radius = scenario == Scenario.SEALED_FIRST ? 1 : 2;
                BlockPos centre = scenario == Scenario.SEALED_FIRST ? first : horseCell;
                for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++)
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == radius) pillar(centre.offset(dx, 0, dz));
            }
            h.assertTrue(ExcursionTravel.availableHorse(v.world) == v.horse && ExcursionFeet.standing(v.horse)
                            && !v.teacher.hasLineOfSight(v.horse) && v.horse.leaderId() < 0,
                    "The original horse can stand in the pasture, but the tutor cannot see it through the stone");
            if (scenario == Scenario.SEALED_HORSE) {
                h.assertTrue(ExcursionFeet.safe(v.teacher, horseCell.east().south()),
                        "A diagonal original foot position is standable inside the enclosed pasture");
            } else {
                double distance = v.teacher.position().distanceToSqr(Vec3.atBottomCenterOf(first));
                h.assertTrue(ExcursionFeet.safe(v.teacher, first) && sides.stream().skip(1).allMatch(
                                p -> v.teacher.position().distanceToSqr(Vec3.atBottomCenterOf(p)) > distance),
                        "The obstructed east side is a real floor and the unique nearest original candidate");
                if (scenario == Scenario.BLOCKED_SIGHT)
                    h.assertTrue(ExcursionFeet.near(v.teacher, first) && v.teacher.distanceToSqr(v.horse) <= 12.25,
                            "The first mark is already reached inside interaction distance, with sight still blocked");
            }
            h.assertTrue(ExcursionTravel.begin(v.world, trip, v.teacher, v.horse), "The original pair starts a live gate trip");
            teacherStart = lastTeacher = v.teacher.position();
            horseStart = lastHorse = v.horse.position();
            pasture = ExcursionTravelData.existing(v.world).pasture;
            started = v.world.getGameTime();
        }

        List<BlockPos> pickupSides(BlockPos cell) {
            return List.of(cell.east(2), cell.west(2), cell.south(2), cell.north(2),
                    cell.east().south(), cell.west().south(), cell.east().north(), cell.west().north());
        }

        void pillar(BlockPos foot) {
            for (int y = 0; y < 6; y++) v.world.setBlock(foot.above(y), Blocks.STONE.defaultBlockState(), 2);
        }

        void tick() {
            if (v.closed) return;
            try {
                Vec3 teacher = v.teacher.position(), horse = v.horse.position();
                Vec3 tutorStep = teacher.subtract(lastTeacher), horseStep = horse.subtract(lastHorse);
                long elapsed = v.world.getGameTime() - started;
                touchedHorse |= v.teacher.getBoundingBox().intersects(v.horse.getBoundingBox());
                // Keep a reading of the old combined check so the replay identifies the movement it observed.
                if (!loggedMovement && (tutorStep.length() >= .6 || horse.distanceToSqr(horseStart) >= .01)) {
                    loggedMovement = true;
                    JoblessReincarnation.LOGGER.info("Pickup movement {} at {}: tutorStep={}, horseStep={}, horseDrift={}, "
                                    + "bodiesOverlapped={}, horseNavDone={}, leader={}", scenario, elapsed, tutorStep, horseStep,
                            horse.distanceTo(horseStart), touchedHorse, v.horse.getNavigation().isDone(), v.horse.leaderId());
                }
                if (tutorStep.horizontalDistance() >= .6 || Math.abs(tutorStep.y) > 1)
                    h.fail("Tutor moved beyond a walking step at " + elapsed + ": " + lastTeacher + " -> " + teacher);
                if (horseStep.horizontalDistance() >= .6 || Math.abs(horseStep.y) > 1)
                    h.fail("Horse moved beyond a walking step at " + elapsed + ": " + lastHorse + " -> " + horse);
                if (!v.horse.getNavigation().isDone() || horse.distanceToSqr(Vec3.atBottomCenterOf(pasture)) >= 36)
                    h.fail("The waiting horse left its pasture or started a path at " + elapsed + ": horse=" + horse
                            + ", pasture=" + pasture + ", navigationDone=" + v.horse.getNavigation().isDone());
                if (tutorStep.horizontalDistance() > .001) walkingTicks++;
                lastTeacher = teacher;
                lastHorse = horse;
                boolean canSee = v.teacher.hasLineOfSight(v.horse);
                if (!canSee && ExcursionFeet.near(v.teacher, first)) blindTicksAtFirst++;

                var motion = ExcursionTravel.pickup(v.world, trip);
                h.assertTrue(trip.equals(ExcursionTravel.sessionId(v.world)) && ExcursionTravel.teacher(v.world) == v.teacher
                                && ExcursionTravel.horse(v.world) == v.horse,
                        "Every retry belongs to the same trip and the original registered residents");
                if (scenario == Scenario.SEALED_HORSE) {
                    h.assertTrue(!canSee && motion != ExcursionTravel.Motion.ARRIVED && v.horse.leaderId() < 0,
                            "An impassable pasture wall never grants the lead");
                    if (motion == ExcursionTravel.Motion.BLOCKED) {
                        h.assertTrue(v.world.getGameTime() - started >= 240,
                                "Standable but enclosed sides receive a real native walking attempt");
                        ExcursionTravel.beginReturn(v.world, trip);
                        h.assertTrue(ExcursionTravel.returning(v.world) && v.horse.leaderId() < 0,
                                "Exhausting the original sides releases pickup into the return of this trip");
                        succeed();
                    }
                    return;
                }
                h.assertFalse(motion == ExcursionTravel.Motion.BLOCKED, "One failed side cannot end a pickup with open alternatives");
                if (motion != ExcursionTravel.Motion.ARRIVED) {
                    h.assertTrue(v.horse.leaderId() < 0, "The waiting horse has no leader before contact is made");
                    return;
                }
                if (scenario == Scenario.BLOCKED_SIGHT)
                    h.assertTrue(blindTicksAtFirst >= 3, "Standing close behind the wall did not acquire the reins");
                else
                    h.assertTrue(v.world.getGameTime() - started >= 240, "The sealed first target exhausted its native stall budget");
                h.assertTrue(walkingTicks >= 2 && teacher.subtract(teacherStart).horizontalDistance() > .5,
                        "The tutor reached the reins on foot: walking ticks=" + walkingTicks + ", start=" + teacherStart + ", end=" + teacher);
                var currentSides = pickupSides(ExcursionFeet.feet(v.horse));
                h.assertTrue(!v.teacher.blockPosition().equals(first) && currentSides.stream().anyMatch(p -> !p.equals(first)
                                && ExcursionFeet.near(v.teacher, p) && ExcursionFeet.safe(v.teacher, p)),
                        "The tutor occupies another of the eight sides at actual contact: tutor=" + teacher + ", horse=" + horse);
                h.assertTrue(canSee && v.teacher.distanceToSqr(v.horse) <= 12.25 && v.horse.onGround()
                                && v.horse.leaderId() == v.teacher.getId() && !v.horse.isLeashed(),
                        "The registered horse has its original tutor's lead after a grounded pickup in range and in sight");
                succeed();
            } catch (RuntimeException | Error failure) {
                v.close();
                throw failure;
            }
        }

        void succeed() {
            v.close();
            h.succeed();
        }
    }

    private GraduationPickupGameTests() {}
}
