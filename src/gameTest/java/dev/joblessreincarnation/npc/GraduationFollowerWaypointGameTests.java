package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationFollowerWaypointGameTests {
    @GameTest(template = "graduation_road", batch = "graduationSharedHorseWaypoint", skyAccess = true, timeoutTicks = 500)
    public static void nearbyWalkersCanReachTheirCommonDryWaypointWithoutANearbyHorseMark(GameTestHelper h) {
        run(h, Scenario.JOINING_PATHS);
    }

    @GameTest(template = "graduation_road", batch = "graduationLongHorseWaypoint", skyAccess = true, timeoutTicks = 500)
    public static void aLongScoutWaypointCanUseTheNativeShortLegBothActorsCanReach(GameTestHelper h) {
        run(h, Scenario.SHORT_LEG);
    }

    @GameTest(template = "graduation_road", batch = "graduationWetHorseWaypoint", skyAccess = true, timeoutTicks = 500)
    public static void aDryTutorFootstepBetweenWaterColumnsCannotCarryTheHorse(GameTestHelper h) {
        run(h, Scenario.WET_WAYPOINT);
    }

    @GameTest(template = "graduation_road", batch = "graduationDistantHorseWaypoint", skyAccess = true, timeoutTicks = 500)
    public static void genuineSeparationKeepsThePairWaitingEvenWithADryForwardWaypoint(GameTestHelper h) {
        run(h, Scenario.DISTANT_HORSE);
    }

    @GameTest(template = "graduation_road", batch = "graduationBlockedTutorWaypoint", skyAccess = true, timeoutTicks = 500)
    public static void anExhaustedTutorPathIsNotHiddenByAnotherHorseWaitBudget(GameTestHelper h) {
        run(h, Scenario.BLOCKED_TUTOR);
    }

    @GameTest(template = "graduation_road", batch = "graduationTeacherRejoinsHeldHorse", skyAccess = true, timeoutTicks = 500)
    public static void aTutorWalksBackToTheOriginalHorseAndRejectsTheOldForwardWaypoint(GameTestHelper h) {
        run(h, Scenario.REJOIN_HORSE);
    }

    @GameTest(template = "graduation_road", batch = "graduationTeacherRejoinsNearHorse", skyAccess = true, timeoutTicks = 500)
    public static void aLostRendezvousAlsoRecoversInsideTheFiveBlockWaitThreshold(GameTestHelper h) {
        run(h, Scenario.REJOIN_NEAR);
    }

    @GameTest(template = "graduation_road", batch = "graduationNoSafeTeacherReturn", skyAccess = true, timeoutTicks = 500)
    public static void aTeacherCannotRecoverAcrossASealedPassageToTheHorse(GameTestHelper h) {
        run(h, Scenario.NO_REJOIN_ROUTE);
    }

    @GameTest(template = "graduation_road", batch = "graduationOccupiedTeacherReturn", skyAccess = true, timeoutTicks = 500)
    public static void aWaitingStudentCannotBePushedOutOfTheReturnPassage(GameTestHelper h) {
        run(h, Scenario.OCCUPIED_PASSAGE);
    }

    @GameTest(template = "graduation_road", batch = "graduationRendezvous366", skyAccess = true, timeoutTicks = 500)
    public static void aTutorDescendsOneBlockToRejoinAtThreePointSixSix(GameTestHelper h) {
        run(h, Scenario.GAP_366);
    }

    @GameTest(template = "graduation_road", batch = "graduationRendezvous446", skyAccess = true, timeoutTicks = 500)
    public static void aTutorClimbsOneStepToTheOriginalHorseAtFourPointFourSix(GameTestHelper h) {
        run(h, Scenario.GAP_446);
    }

    @GameTest(template = "graduation_road", batch = "graduationRendezvousTwoHigh", skyAccess = true, timeoutTicks = 500)
    public static void aTwoBlockHeightDifferenceAlreadyInSightAndWithinReachNeedsNoReunion(GameTestHelper h) {
        run(h, Scenario.TWO_HIGH_CLOSE);
    }

    @GameTest(template = "graduation_road", batch = "graduationRendezvousThreeHigh", skyAccess = true, timeoutTicks = 500)
    public static void anUnscalableThreeBlockFaceReturnsAnUnableResultWithoutAFalseReunion(GameTestHelper h) {
        run(h, Scenario.THREE_HIGH_CLIFF);
    }

    @GameTest(template = "graduation_road", batch = "graduationRendezvousBeyondReach", skyAccess = true, timeoutTicks = 500)
    public static void aHorseBeyondTheReunionBandIsNotChasedOverTheThreeBlockFace(GameTestHelper h) {
        run(h, Scenario.THREE_HIGH_FAR);
    }

    private enum Scenario {
        JOINING_PATHS, SHORT_LEG, WET_WAYPOINT, DISTANT_HORSE, BLOCKED_TUTOR,
        REJOIN_HORSE, REJOIN_NEAR, NO_REJOIN_ROUTE, OCCUPIED_PASSAGE,
        GAP_366, GAP_446, TWO_HIGH_CLOSE, THREE_HIGH_CLIFF, THREE_HIGH_FAR;

        boolean grade() { return this == GAP_366 || this == GAP_446 || this == TWO_HIGH_CLOSE || this == THREE_HIGH_CLIFF || this == THREE_HIGH_FAR; }
        boolean backtracks() {
            return this == REJOIN_HORSE || this == REJOIN_NEAR || this == NO_REJOIN_ROUTE || this == OCCUPIED_PASSAGE || grade();
        }
        boolean walks() { return this == JOINING_PATHS || this == SHORT_LEG; }
    }

    private static void run(GameTestHelper h, Scenario scenario) {
        var visit = new Visit(h, scenario);
        try {
            visit.start();
            h.onEachTick(visit::tick);
            h.runAfterDelay(470, () -> {
                if (!visit.v.closed) {
                    String where = " tutor=" + visit.v.teacher.position() + " horse=" + visit.v.horse.position();
                    visit.close();
                    h.fail("The shared waypoint did not resolve for " + scenario + where);
                }
            });
        } catch (RuntimeException | Error failure) {
            visit.close();
            throw failure;
        }
    }

    private static final class Visit {
        final GameTestHelper h;
        final Scenario scenario;
        final ExcursionTestVillage v;
        final UUID trip = UUID.randomUUID();
        final BlockPos lane, goal;
        Horse privateHorse;
        Vec3 tutorStart, horseStart, lastTutor, lastHorse;
        long departed;
        int tutorSteps, horseSteps;

        Visit(GameTestHelper h, Scenario scenario) {
            this.h = h;
            this.scenario = scenario;
            v = new ExcursionTestVillage(h);
            lane = scenario.backtracks() ? v.gate.west(3).north() : v.gate.south(12);
            goal = scenario.backtracks() ? lane.east(12).south() : lane.south(scenario == Scenario.SHORT_LEG ? 18 : scenario == Scenario.WET_WAYPOINT ? 7 : 11);
        }

        void start() {
            v.install();
            var owner = v.player("HorseLeadOwner");
            privateHorse = EntityType.HORSE.create(v.world);
            privateHorse.setNoAi(true);
            privateHorse.moveTo(Vec3.atBottomCenterOf(v.home.east(2)));
            h.assertTrue(v.world.addFreshEntity(privateHorse), "A separate village horse is present");
            privateHorse.setLeashedTo(owner, true);
            h.assertTrue(privateHorse.getLeashHolder() == owner && ExcursionTravel.begin(v.world, trip, v.teacher, v.horse),
                    "The original tutor and Caravaggio take the trip while the villager keeps their own lead");
        }

        void tick() {
            if (v.closed) return;
            try {
                if (tutorStart == null) {
                    var pickup = ExcursionTravel.pickup(v.world, trip);
                    h.assertFalse(pickup == ExcursionTravel.Motion.BLOCKED, "The real tutor can collect the original horse");
                    if (pickup == ExcursionTravel.Motion.ARRIVED) {
                        if (scenario.grade()) setUpGrade();
                        else if (scenario.backtracks()) setUpReturnPassage();
                        else setUpLanes();
                    }
                    return;
                }
                Vec3 tutor = v.teacher.position(), horse = v.horse.position();
                Vec3 tutorStep = tutor.subtract(lastTutor), horseStep = horse.subtract(lastHorse);
                h.assertTrue(tutorStep.horizontalDistance() < .6 && horseStep.horizontalDistance() < .6
                                && Math.abs(tutorStep.y) <= 1 && Math.abs(horseStep.y) <= 1,
                        "Both bodies must walk between samples: tutor=" + tutorStep + ", horse=" + horseStep);
                if (tutorStep.horizontalDistance() > .001) tutorSteps++;
                if (horseStep.horizontalDistance() > .001) horseSteps++;
                lastTutor = tutor;
                lastHorse = horse;
                var motion = ExcursionTravel.walkWaypoint(v.world, trip, goal);
                long age = v.world.getGameTime() - departed;
                if (scenario == Scenario.SHORT_LEG && (age <= 4 || age % 40 == 0 || motion == ExcursionTravel.Motion.BLOCKED)) {
                    var nav = v.teacher.getNavigation();
                    var target = nav.getTargetPos();
                    JoblessReincarnation.LOGGER.info("Long horse waypoint at {}: motion={} tutor={} horse={} gap={} sight={} "
                                    + "waiting={} tutorNavDone={} lastNativeTarget={} targetReachableByBoth={} horseNavTarget={}",
                            age, motion, tutor, horse, tutor.distanceTo(horse), v.teacher.hasLineOfSight(v.horse),
                            ExcursionTravel.isWaitingForHorse(v.world, trip), nav.isDone(), target,
                            target != null && ExcursionTravel.canWalkPrefix(v.world, target), v.horse.getNavigation().getTargetPos());
                }
                h.assertTrue(trip.equals(ExcursionTravel.sessionId(v.world)) && ExcursionTravel.teacher(v.world) == v.teacher
                                && ExcursionTravel.horse(v.world) == v.horse && privateHorse.getLeashHolder() == v.viewer
                                && !v.teacher.isInWater() && !v.horse.isInWater(),
                        "Each tick retains both registered actors, the bystander's lead and dry travel");
                if (motion != ExcursionTravel.Motion.BLOCKED)
                    h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, trip, goal) == ExcursionTravel.RendezvousResult.NONE,
                            "No reunion notice precedes the physical outcome");
                if (scenario.backtracks()) {
                    observeReturn(motion, age);
                } else if (scenario.walks()) {
                    h.assertFalse(motion == ExcursionTravel.Motion.BLOCKED, "The verified dry pair route blocked at tick " + age
                            + ", tutor=" + tutor + ", horse=" + horse + ", tutorSteps=" + tutorSteps + ", horseSteps=" + horseSteps);
                    if (motion == ExcursionTravel.Motion.ARRIVED) {
                        h.assertTrue(tutorSteps >= 2 && horseSteps >= 2 && tutor.distanceTo(tutorStart) > 2 && horse.distanceTo(horseStart) > 1
                                        && ExcursionFeet.near(v.teacher, goal) && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse)
                                        && v.teacher.distanceToSqr(v.horse) <= 16 && v.teacher.hasLineOfSight(v.horse)
                                        && v.horse.leaderId() == v.teacher.getId(),
                                "Both real walkers reach the waypoint together in sight with the original lead");
                        succeed();
                    }
                } else {
                    h.assertTrue(motion != ExcursionTravel.Motion.ARRIVED && tutor.distanceTo(tutorStart) < .25 && horse.distanceTo(horseStart) < .25,
                            "A wet horse route or a separated pair must hold at the start of the narrow lane");
                    if (motion == ExcursionTravel.Motion.BLOCKED) {
                        checkNotice(scenario == Scenario.DISTANT_HORSE ? ExcursionTravel.RendezvousResult.UNABLE
                                : ExcursionTravel.RendezvousResult.NONE);
                        long elapsed = v.world.getGameTime() - departed;
                        if (scenario == Scenario.BLOCKED_TUTOR) {
                            h.assertTrue(elapsed >= 240 && elapsed <= 245,
                                    "A genuinely blocked teacher returns the native stall result immediately at tick " + elapsed);
                        } else {
                            h.assertTrue(elapsed >= 160, "The missing rendezvous gets its normal retry window");
                        }
                        succeed();
                    }
                }
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void setUpGrade() {
            int horseY = switch (scenario) {
                case GAP_366 -> 0;
                case GAP_446 -> 1;
                case TWO_HIGH_CLOSE -> 2;
                default -> 3;
            };
            int teacherY = scenario == Scenario.GAP_366 ? 1 : 0;
            double gap = switch (scenario) {
                case GAP_366 -> 3.66;
                case GAP_446 -> 4.46;
                case TWO_HIGH_CLOSE -> 3.43;
                case THREE_HIGH_CLIFF -> 4.13;
                case THREE_HIGH_FAR -> 5.64;
                default -> throw new IllegalStateException();
            };
            // The horse stands on a real two-by-two landing. Only the tutor fits the one-wide stone-sided approach.
            for (int x = -3; x <= 13; x++) for (int z = -3; z <= 4; z++) {
                boolean landing = (x == 0 || x == 1) && (z == 0 || z == 1);
                boolean corridor = z == 1 && x >= 2;
                int height = landing ? horseY : corridor ? switch (scenario) {
                    case GAP_366 -> x >= 4 ? 1 : 0;
                    case GAP_446 -> x <= 3 ? 1 : 0;
                    default -> 0;
                } : 10;
                for (int y = 0; y < height; y++)
                    v.world.setBlock(lane.offset(x, y, z), (landing || corridor ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 2);
            }
            // Give the walkable slopes a full lower cell past the edge before the tutor's contact mark.
            double horseX = scenario == Scenario.GAP_366 || scenario == Scenario.GAP_446 ? .95 : 1;
            Vec3 horseFoot = Vec3.atLowerCornerOf(lane).add(horseX, horseY, 1);
            double dy = teacherY - horseY;
            double dx = Math.sqrt(gap * gap - dy * dy - .25);
            settle(v.horse, horseFoot);
            settle(v.teacher, horseFoot.add(dx, dy, .5));
            tutorStart = lastTutor = v.teacher.position();
            horseStart = lastHorse = v.horse.position();
            departed = v.world.getGameTime();
            Vec3 preferred = tutorStart.add(horseStart.subtract(tutorStart).multiply(1, 0, 1).normalize().scale(1.8));
            h.assertTrue(Math.abs(tutorStart.distanceTo(horseStart) - gap) < .00001
                            && v.teacher.hasLineOfSight(v.horse) && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse)
                            && new ExcursionWalker().followerCell(v.horse, v.teacher, preferred) == null,
                    "The real feet, visibility and missing broad follower mark reproduce the graded case " + scenario);
        }

        void setUpReturnPassage() {
            // This strip admits the tutor at her recorded gate foot, but none of the horse's broad approach marks fit.
            // A sight opening in each divider keeps the original horse visible on real dry ground.
            for (int x = 2; x <= 12; x++) for (int z = -4; z <= 4; z++) {
                if (z == 1 && !(scenario == Scenario.NO_REJOIN_ROUTE && (x == 4 || x == 10))) continue;
                BlockPos side = lane.offset(x, 0, z);
                v.world.setBlock(side, Blocks.STONE.defaultBlockState(), 2);
                for (int y = 2; y <= 5; y++) v.world.setBlock(side.above(y), Blocks.STONE.defaultBlockState(), 2);
            }
            if (scenario == Scenario.OCCUPIED_PASSAGE) v.viewer.moveTo(Vec3.atBottomCenterOf(v.gate));
            double east = scenario == Scenario.REJOIN_NEAR ? 3.8 : 5.1;
            settle(v.teacher, v.horse.position().add(east, 0, 1));
            tutorStart = lastTutor = v.teacher.position();
            horseStart = lastHorse = v.horse.position();
            departed = v.world.getGameTime();
            Vec3 preferred = tutorStart.add(horseStart.subtract(tutorStart).multiply(1, 0, 1).normalize().scale(1.8));
            h.assertTrue(new ExcursionWalker().followerCell(v.horse, v.teacher, preferred) == null
                            && ExcursionTravelData.existing(v.world).trail.stream().anyMatch(s -> s.teacher().equals(v.gate))
                            && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse) && v.teacher.hasLineOfSight(v.horse)
                            && tutorStart.distanceTo(horseStart) > 3.5 && tutorStart.distanceTo(horseStart) <= 5.5,
                    "The original pair are outside contact range with a recorded tutor foot near the horse and no horse route back");
            h.assertTrue(ExcursionWalker.canReachFootstep(v.teacher, v.gate) == (scenario != Scenario.NO_REJOIN_ROUTE),
                    "Native navigation distinguishes the original gate foot from the sealed control");
        }

        void observeReturn(ExcursionTravel.Motion motion, long age) {
            h.assertTrue(motion != ExcursionTravel.Motion.ARRIVED && v.horse.position().distanceTo(horseStart) < .25
                            && v.horse.leaderId() == v.teacher.getId(), "Returning to the horse never completes the forward waypoint");
            if (age < 160)
                h.assertTrue(v.teacher.position().distanceTo(tutorStart) < .25, "The original horse first gets its full normal follower window");
            if (motion != ExcursionTravel.Motion.BLOCKED) return;
            boolean canReturn = scenario == Scenario.REJOIN_HORSE || scenario == Scenario.REJOIN_NEAR
                    || scenario == Scenario.GAP_366 || scenario == Scenario.GAP_446;
            checkNotice(canReturn ? ExcursionTravel.RendezvousResult.REJOINED : scenario == Scenario.TWO_HIGH_CLOSE
                    ? ExcursionTravel.RendezvousResult.NONE : ExcursionTravel.RendezvousResult.UNABLE);
            if (canReturn) {
                h.assertTrue(tutorSteps > 1 && v.teacher.position().distanceTo(tutorStart) > .5
                                && v.teacher.distanceToSqr(v.horse) <= 12.25 && v.teacher.hasLineOfSight(v.horse)
                                && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse)
                                && !ExcursionFeet.near(v.teacher, goal),
                        "The real tutor rejoins the original horse on foot and returns the untraversed leg to the planner");
            } else {
                if (scenario == Scenario.TWO_HIGH_CLOSE)
                    h.assertTrue(v.teacher.distanceToSqr(v.horse) <= 12.25, "Being already in reach is not a new rendezvous");
                else h.assertTrue(v.teacher.distanceToSqr(v.horse) > 12.25 || !v.teacher.hasLineOfSight(v.horse),
                        "An inaccessible or occupied passage cannot grant a reunion");
                if (scenario == Scenario.OCCUPIED_PASSAGE) {
                    h.assertTrue(v.viewer.position().equals(Vec3.atBottomCenterOf(v.gate))
                                    && !v.teacher.getBoundingBox().intersects(v.viewer.getBoundingBox()),
                            "The student remains on the occupied foot, clear of the tutor");
                } else if (scenario == Scenario.THREE_HIGH_CLIFF) {
                    h.assertTrue(ExcursionFeet.standing(v.teacher) && v.teacher.getY() == tutorStart.y,
                            "The tutor stays on the lower ground even if a side below the cliff was investigated");
                } else h.assertTrue(v.teacher.position().distanceTo(tutorStart) < .25, "The tutor stays clear of the sealed exit");
            }
            h.assertTrue(age >= 160 && age < 410, "The physical rendezvous resolved after actual retry ticks: " + age);
            succeed();
        }

        void checkNotice(ExcursionTravel.RendezvousResult expected) {
            h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, UUID.randomUUID(), goal) == ExcursionTravel.RendezvousResult.NONE
                            && ExcursionTravel.takeRendezvousResult(v.world, trip, goal.north()) == ExcursionTravel.RendezvousResult.NONE,
                    "Neither another trip nor a different waypoint can take this result");
            h.assertValueEqual(ExcursionTravel.takeRendezvousResult(v.world, trip, goal), expected,
                    "This exact forward waypoint receives its physical result");
            h.assertTrue(ExcursionTravel.takeRendezvousResult(v.world, trip, goal) == ExcursionTravel.RendezvousResult.NONE,
                    "The director can consume a result only once");
        }

        void setUpLanes() {
            if (scenario == Scenario.WET_WAYPOINT) {
                // One dry column crosses the water. Only the narrower tutor fits at the requested footstep.
                for (int x = -5; x <= 2; x++) for (int z = -4; z <= 11; z++)
                    if (x != 0) v.world.setBlock(lane.offset(x, -1, z), Blocks.WATER.defaultBlockState(), 2);
            } else if (scenario != Scenario.BLOCKED_TUTOR) {
                // Both lanes are dry. The opening at eye height lets the actors see across the divider;
                // its lower block and low ceiling keep a horse from walking in the tutor's one-wide lane.
                for (int x = -5; x <= 2; x++) for (int z = -4; z <= 3; z++) {
                    if (x == 0) continue;
                    BlockPos side = lane.offset(x, 0, z);
                    v.world.setBlock(side, Blocks.STONE.defaultBlockState(), 2);
                    for (int y = 2; y <= 5; y++) v.world.setBlock(side.above(y), Blocks.STONE.defaultBlockState(), 2);
                }
            }
            Vec3 horseFeet = Vec3.atBottomCenterOf(lane).add(scenario == Scenario.DISTANT_HORSE ? 8.5 : 3.3, 0, 0);
            if (scenario == Scenario.BLOCKED_TUTOR) {
                // The actual horse spans four dry blocks. None of the nearby block centres fits a 1.396-wide body.
                for (int x = -6; x <= 6; x++) for (int z = -6; z <= 7; z++) {
                    boolean footing = x == 0 && z == 0 || (x == 2 || x == 3) && (z == -1 || z == 0);
                    v.world.setBlock(lane.offset(x, -1, z), (footing ? Blocks.GRASS_BLOCK : Blocks.WATER).defaultBlockState(), 2);
                }
                horseFeet = Vec3.atLowerCornerOf(lane).add(3, 0, 0);
            }
            settle(v.teacher, Vec3.atBottomCenterOf(lane));
            settle(v.horse, horseFeet);
            tutorStart = lastTutor = v.teacher.position();
            horseStart = lastHorse = v.horse.position();
            departed = v.world.getGameTime();

            Vec3 behind = horseStart.subtract(tutorStart).multiply(1, 0, 1).normalize().scale(1.8);
            h.assertTrue(new ExcursionWalker().followerCell(v.horse, v.teacher, tutorStart.add(behind)) == null,
                    "No native horse route qualifies for a follower mark immediately beside this tutor in " + scenario);
            BlockPos proof = goal;
            if (scenario == Scenario.SHORT_LEG) {
                h.assertFalse(ExcursionTravel.canWalkPrefix(v.world, goal), "The final scout waypoint exceeds the native short-leg bound");
                proof = lane.south(10);
            }
            boolean tutorCanReach = ExcursionWalker.canReachFootstep(v.teacher, proof);
            boolean horseCanReach = ExcursionWalker.canReachFootstep(v.horse, proof);
            h.assertTrue(tutorCanReach == (scenario != Scenario.BLOCKED_TUTOR)
                            && horseCanReach == (scenario.walks() || scenario == Scenario.DISTANT_HORSE)
                            && v.teacher.hasLineOfSight(v.horse) && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse),
                    "Native reachability: tutor=" + tutorCanReach + ", horse=" + horseCanReach + ", case=" + scenario
                            + ", tutorPath=" + nativePath(v.teacher, proof) + ", horsePath=" + nativePath(v.horse, proof));
        }

        String nativePath(Mob actor, BlockPos destination) {
            var path = new net.minecraft.world.entity.ai.navigation.GroundPathNavigation(actor, v.world).createPath(destination, 0);
            if (path == null) return "none";
            var nodes = new StringBuilder("reachable=" + path.canReach());
            for (int i = 0; i < path.getNodeCount(); i++) {
                Vec3 point = path.getEntityPosAtNode(actor, i);
                nodes.append(" ").append(path.getNode(i).type).append("@").append(path.getNodePos(i).subtract(lane))
                        .append(ExcursionFeet.surface(v.world, actor, point) != null ? "/supported" : "/unsafe");
            }
            return nodes.toString();
        }

        void settle(Mob actor, Vec3 position) {
            ExcursionFeet.stop(actor);
            actor.setDeltaMovement(Vec3.ZERO);
            actor.moveTo(position.add(0, .25, 0));
            actor.move(MoverType.SELF, new Vec3(0, -.5, 0));
            h.assertTrue(actor.onGround() && actor.position().distanceToSqr(position) < .000001, "The initial feet have real support");
        }

        void succeed() { close(); h.succeed(); }

        void close() {
            if (v.closed) return;
            if (privateHorse != null) privateHorse.discard();
            v.close();
        }
    }

    private GraduationFollowerWaypointGameTests() {}
}
