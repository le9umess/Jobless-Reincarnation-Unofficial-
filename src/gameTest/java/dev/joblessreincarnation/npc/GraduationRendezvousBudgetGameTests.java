package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationRendezvousBudgetGameTests {
    @GameTest(template = "graduation_road", batch = "graduationHorseRendezvousBudget", skyAccess = true, timeoutTicks = 2000)
    public static void onlyNetTravelByTheOriginalHorseRenewsTheRendezvousBudget(GameTestHelper h) {
        run(h, false);
    }

    @GameTest(template = "graduation_road", batch = "graduationCancelledRendezvous", skyAccess = true, timeoutTicks = 600)
    public static void switchingTheWaypointDuringARealReturnCannotPublishAReunion(GameTestHelper h) {
        run(h, true);
    }

    private enum Stage { PICKUP, LEAVE_HORSE, WALK_WAYPOINT, TRANSFER }

    private static void run(GameTestHelper h, boolean interrupt) {
        var journey = new Journey(h, interrupt);
        try {
            journey.v.install();
            h.assertTrue(ExcursionTravel.begin(journey.v.world, journey.id, journey.v.teacher, journey.v.horse),
                    "The original registered pair starts a gate trip");
            h.onEachTick(journey::tick);
            h.runAfterDelay(interrupt ? 570 : 1950, () -> {
                if (!journey.v.closed) {
                    var t = journey.v.teacher.position();
                    var horse = journey.v.horse.position();
                    journey.v.close();
                    h.fail("Rendezvous did not finish: stage=" + journey.stage + ", round=" + journey.round + ", tutor=" + t + ", horse=" + horse);
                }
            });
        } catch (RuntimeException | Error failure) {
            journey.v.close();
            throw failure;
        }
    }

    private static final class Journey {
        final GameTestHelper h;
        final ExcursionTestVillage v;
        final boolean interrupt;
        final UUID id = UUID.randomUUID();
        final ExcursionWalker tutorWalk = new ExcursionWalker(), horseWalk = new ExcursionWalker();
        Stage stage = Stage.PICKUP;
        BlockPos first, second, anchor, waypoint;
        Vec3 previousTutor, previousHorse, horseAtStart, tutorAtStart;
        int round, returnSteps;
        boolean nudged;
        long started;

        Journey(GameTestHelper h, boolean interrupt) {
            this.h = h;
            this.interrupt = interrupt;
            v = new ExcursionTestVillage(h);
        }

        void tick() {
            if (v.closed) return;
            try {
                Vec3 tutor = v.teacher.position(), horse = v.horse.position();
                if (previousTutor != null) {
                    h.assertTrue(tutor.distanceTo(previousTutor) < .7 && horse.distanceTo(previousHorse) < .7,
                            "Every approach, transfer and return uses ordinary physical steps");
                    if (stage == Stage.WALK_WAYPOINT && tutor.distanceToSqr(previousTutor) > .000001) returnSteps++;
                }
                previousTutor = tutor;
                previousHorse = horse;
                h.assertTrue(ExcursionTravel.teacher(v.world) == v.teacher && ExcursionTravel.horse(v.world) == v.horse,
                        "All attempts belong to the trip's original tutor and horse");
                switch (stage) {
                    case PICKUP -> {
                        var pickup = ExcursionTravel.pickup(v.world, id);
                        h.assertFalse(pickup == ExcursionTravel.Motion.BLOCKED, "The original horse is reachable at its pasture");
                        if (pickup != ExcursionTravel.Motion.ARRIVED) return;
                        first = ExcursionFeet.feet(v.horse);
                        second = first.south(12);
                        buildPassage(first);
                        buildPassage(second);
                        anchor = first;
                        stage = Stage.LEAVE_HORSE;
                    }
                    case LEAVE_HORSE -> separateOnFoot();
                    case WALK_WAYPOINT -> tryWaypoint();
                    case TRANSFER -> transferOnFoot();
                }
            } catch (RuntimeException | Error failure) {
                v.close();
                throw failure;
            }
        }

        void buildPassage(BlockPos base) {
            for (int x = 2; x <= 12; x++) for (int z = -4; z <= 4; z++) {
                if (z == 1) continue;
                var side = base.offset(x, 0, z);
                v.world.setBlock(side, Blocks.STONE.defaultBlockState(), 2);
                for (int y = 2; y <= 5; y++) v.world.setBlock(side.above(y), Blocks.STONE.defaultBlockState(), 2);
            }
        }

        void separateOnFoot() {
            Vec3 grazing = Vec3.atBottomCenterOf(anchor).add(.43, 0, 0);
            var horse = horseWalk.pose(v.horse, grazing, .08, .85);
            var tutor = tutorWalk.pose(v.teacher, grazing.add(5.1, 0, 1), .12, .85);
            h.assertTrue(horse != ExcursionTravel.Motion.BLOCKED && tutor != ExcursionTravel.Motion.BLOCKED,
                    "Both dry starting marks have native walks at stop " + anchor);
            if (horse != ExcursionTravel.Motion.ARRIVED || tutor != ExcursionTravel.Motion.ARRIVED) return;
            tutorAtStart = v.teacher.position();
            horseAtStart = v.horse.position();
            var behind = tutorAtStart.add(horseAtStart.subtract(tutorAtStart).multiply(1, 0, 1).normalize().scale(1.8));
            h.assertTrue(v.teacher.hasLineOfSight(v.horse) && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse)
                            && tutorAtStart.distanceTo(horseAtStart) > 3.5 && tutorAtStart.distanceTo(horseAtStart) <= 5.5
                            && new ExcursionWalker().followerCell(v.horse, v.teacher, behind) == null,
                    "Only the narrower tutor can return through this passage");
            waypoint = anchor.east(9 + round).south();
            started = v.world.getGameTime();
            returnSteps = 0;
            stage = Stage.WALK_WAYPOINT;
        }

        void tryWaypoint() {
            var motion = ExcursionTravel.walkWaypoint(v.world, id, waypoint);
            h.assertTrue(motion != ExcursionTravel.Motion.ARRIVED && v.horse.position().distanceTo(horseAtStart) < .4
                            && v.horse.leaderId() == v.teacher.getId(), "This unresolved forward mark cannot cost the original horse its lead");
            boolean returning = v.world.getGameTime() - started > 160 && returnSteps > 1 && motion != ExcursionTravel.Motion.BLOCKED;
            if (!interrupt && round == 0 && !nudged && returning) {
                int cell = v.horse.getBlockX();
                double edge = Math.rint(v.horse.getX()) - v.horse.getX();
                double push = edge + (edge > 0 ? .02 : -.02);
                h.assertTrue(Math.abs(push) < .25, "The actual hoof is near the cell edge");
                v.horse.move(net.minecraft.world.entity.MoverType.PLAYER, new Vec3(push, -.05, 0));
                Vec3 horseSurface = ExcursionFeet.surface(v.world, v.horse,
                        new Vec3(v.horse.getX(), ExcursionFeet.feet(v.horse).getY(), v.horse.getZ()));
                h.assertTrue(Math.abs(v.horse.getBlockX() - cell) == 1 && v.horse.position().distanceTo(horseAtStart) < .4
                                && horseSurface != null && Math.abs(horseSurface.y - v.horse.getY()) < .001,
                        "The small physical nudge crosses a cell edge on the same real grass surface: horse="
                                + v.horse.position() + ", support=" + horseSurface + ", onGround=" + v.horse.onGround());
                JoblessReincarnation.LOGGER.info("Rendezvous nudge at {}: horse={} support={} horseGround={} tutorGround={}",
                        v.world.getGameTime()-started,v.horse.position(),horseSurface,v.horse.onGround(),v.teacher.onGround());
                nudged = true;
            }
            if (interrupt && returning) {
                BlockPos changed = waypoint.south();
                ExcursionTravel.walkWaypoint(v.world, id, changed);
                h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, id, waypoint) == ExcursionTravel.RendezvousResult.NONE
                                && ExcursionTravel.takeRendezvousResult(v.world, id, changed) == ExcursionTravel.RendezvousResult.NONE,
                        "Changing the requested footstep invalidates the incomplete physical attempt");
                ExcursionTravel.beginReturn(v.world, id);
                h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, id, waypoint) == ExcursionTravel.RendezvousResult.NONE,
                        "Cancelling the trip cannot manufacture a completed rendezvous");
                succeed();
                return;
            }
            if (motion != ExcursionTravel.Motion.BLOCKED) return;
            h.assertFalse(interrupt, "The changed-goal control must intercept a tutor already walking back");
            h.assertTrue(v.world.getGameTime() - started >= 160, "The horse receives the effective follow checks before a decision");
            var result = ExcursionTravel.takeRendezvousResult(v.world, id, waypoint);
            var replay = ExcursionTravel.walkWaypoint(v.world, id, waypoint);
            JoblessReincarnation.LOGGER.info("Graduation rendezvous budget: round={} age={} result={} replay={} steps={} "
                            + "tutorStart={} tutor={} horseStart={} horse={} tutorGround={} horseGround={} tutorStanding={} horseStanding={} gap={} sight={} nudged={}", round,
                    v.world.getGameTime()-started,result,replay,returnSteps,tutorAtStart,v.teacher.position(),horseAtStart,v.horse.position(),
                    v.teacher.onGround(),v.horse.onGround(),ExcursionFeet.standing(v.teacher),ExcursionFeet.standing(v.horse),
                    v.teacher.distanceTo(v.horse),v.teacher.hasLineOfSight(v.horse),nudged);
            h.assertTrue(replay == ExcursionTravel.Motion.BLOCKED,
                    "A duplicate blocked request changed result during round " + round + ": replay=" + replay + ", receipt=" + result);
            h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, id, waypoint) == ExcursionTravel.RendezvousResult.NONE,
                    "One failed forward leg has only one consumable result");
            if (round == 3) {
                h.assertTrue(nudged && anchor.equals(first) && result == ExcursionTravel.RendezvousResult.UNABLE
                                && returnSteps == 0 && v.teacher.position().distanceTo(tutorAtStart) < .25,
                        "Revisiting the twice-used original hoof position under a new waypoint cannot buy a third return");
                succeed();
                return;
            }
            h.assertTrue(result == ExcursionTravel.RendezvousResult.REJOINED && returnSteps >= 2
                            && v.teacher.distanceToSqr(v.horse) <= 12.25 && v.teacher.hasLineOfSight(v.horse),
                    "Round " + round + " records the actual reunion at " + anchor + ", result=" + result);
            round++;
            if (round == 1) {
                stage = Stage.LEAVE_HORSE;
            } else {
                anchor = round == 2 ? second : first;
                stage = Stage.TRANSFER;
            }
        }

        void transferOnFoot() {
            var transfer = ExcursionTravel.walkWaypoint(v.world, id, anchor.west(2));
            h.assertFalse(transfer == ExcursionTravel.Motion.BLOCKED, "The wide grass between the two stops is passable");
            if (transfer != ExcursionTravel.Motion.ARRIVED) return;
            h.assertTrue(v.horse.position().distanceTo(horseAtStart) > 2 && ExcursionFeet.standing(v.horse),
                    "The original horse really travelled beyond the footprint interval before visiting the other stop");
            stage = Stage.LEAVE_HORSE;
        }

        void succeed() { v.close(); h.succeed(); }
    }

    private GraduationRendezvousBudgetGameTests() {}
}
