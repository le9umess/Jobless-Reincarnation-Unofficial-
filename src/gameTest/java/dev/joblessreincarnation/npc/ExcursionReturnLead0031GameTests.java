package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ExcursionReturnLead0031GameTests {
    private enum Course {
        STRAIGHT,
        PASTURE_EDGE,
        BEND,
        SEPARATED,
        FOREIGN
    }

    private enum Leg {
        PREPARE,
        PICKUP,
        OUT,
        BACK,
        HOME
    }

    private static Trial active;
    private static final TicketType<UUID> FOREIGN_SETUP =
            TicketType.create("jr_return_lead_test", UUID::compareTo);

    @GameTest(
            template = "graduation_road",
            batch = "lead0031Straight",
            skyAccess = true,
            timeoutTicks = 4400)
    public static void straightReturnWaitsAndTheOriginalHorseCatchesUp(GameTestHelper h) {
        start(h, Course.STRAIGHT);
    }

    @GameTest(template="graduation_road",batch="releasedPastureEdge",skyAccess=true,timeoutTicks=4400)
    public static void releasedHorseWalksBackFromPastureEdgeWithoutRelinking(GameTestHelper h) {
        start(h, Course.PASTURE_EDGE);
    }

    // Place the already released original at a legal grazing corner on the tick the tutor
    // reaches her house. The normal return clock runs after entity ticks and owns the correction.
    @SubscribeEvent
    public static void atHouse(EntityTickEvent.Post event) {
        var trial=active;
        if (trial==null || trial.course!=Course.PASTURE_EDGE || !trial.handed || trial.edgeStart!=null
                || event.getEntity()!=trial.v.teacher || trial.v.teacher.graduationJourney().away()
                || !trial.v.teacher.insideHome(trial.v.teacher.position())) return;
        var grass=trial.d.pasture.offset(2,0,2);
        trial.edgeStart=Vec3.atBottomCenterOf(grass);
        ExcursionFeet.stop(trial.v.horse);
        trial.v.horse.moveTo(trial.edgeStart);
        trial.v.horse.setDeltaMovement(Vec3.ZERO);
        trial.v.horse.setOnGround(true);
        // Exercise the normal grass-eating pose without waiting for vanilla's random roll.
        trial.v.horse.setEating(true);
        trial.grazingAtEdge = trial.v.horse.isEating() && trial.v.horse.leaderId() < 0;
    }

    @GameTest(
            template = "graduation_road",
            batch = "lead0031Bend",
            skyAccess = true,
            timeoutTicks = 4400)
    public static void returningAroundARightAngleKeepsTheLeadWhileTheHorseCatchesUp(
            GameTestHelper h) {
        start(h, Course.BEND);
    }

    @GameTest(
            template = "graduation_road",
            batch = "lead0031Separated",
            skyAccess = true,
            timeoutTicks = 4400)
    public static void aRealDistanceBreakReleasesTheLeadAndThePastureHandoffEndsIt(
            GameTestHelper h) {
        start(h, Course.SEPARATED);
    }

    @GameTest(
            template = "graduation_road",
            batch = "lead0031Foreign",
            skyAccess = true,
            timeoutTicks = 16400)
    public static void theSameHorseInAnotherDimensionCannotKeepTheOverworldLead(GameTestHelper h) {
        start(h, Course.FOREIGN);
    }

    @GameTest(template = "empty", batch = "lead0031SimulationEdge", timeoutTicks = 16000)
    public static void nearbyRegisteredTutorOutsideEntitySimulationImmediatelyLosesHerLead(
            GameTestHelper h) {
        var world = h.getLevel();
        var origin = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        var cell = new ChunkPos(origin.x + 550, origin.z - 660);
        var v = new ExcursionTestVillage(h, cell.getBlockAt(10, 110, 8));
        UUID owner = UUID.randomUUID(), session = UUID.randomUUID();
        var trial =
                new Object() {
                    int phase;
                    boolean strong = true, closed;
                    long armed;
                    final BlockPos horseFeet = cell.getBlockAt(14, 110, 8);
                    final BlockPos tutorFeet = cell.getBlockAt(17, 110, 8);

                    void close() {
                        if (closed) return;
                        closed = true;
                        v.close();
                        if (strong)
                            world.getChunkSource()
                                    .removeRegionTicket(FOREIGN_SETUP, cell, 3, owner);
                        world.getChunkSource().removeRegionTicket(FOREIGN_SETUP, cell, 2, owner);
                    }

                    void tick() {
                        if (closed) return;
                        try {
                            if (h.getTick() >= 15500)
                                h.fail("Simulation boundary did not settle in phase " + phase);
                            if (phase == 0) {
                                if (!world.isPositionEntityTicking(horseFeet)
                                        || !world.isPositionEntityTicking(tutorFeet)
                                        || !world.areEntitiesLoaded(
                                                new ChunkPos(tutorFeet).toLong())) return;
                                v.install();
                                // An active Overworld with its only player at the distant GameTest
                                // arena.
                                v.viewer =
                                        new net.neoforged.neoforge.common.util.FakePlayer(
                                                world,
                                                new com.mojang.authlib.GameProfile(
                                                        UUID.randomUUID(), "JRSimBoundary"));
                                v.viewer.moveTo(h.absoluteVec(new Vec3(2, 2, 2)));
                                world.addNewPlayer(v.viewer);
                                h.assertTrue(
                                        ExcursionTravel.begin(world, session, v.teacher, v.horse),
                                        "Both originals began the trip on simulated terrain");
                                phase = 1;
                            } else if (phase == 1) {
                                var result = ExcursionTravel.pickup(world, session);
                                h.assertTrue(
                                        result != ExcursionTravel.Motion.BLOCKED,
                                        "The registered tutor can collect the mare");
                                if (result != ExcursionTravel.Motion.ARRIVED) return;
                                ExcursionFeet.stop(v.teacher);
                                ExcursionFeet.stop(v.horse);
                                v.teacher.moveTo(Vec3.atBottomCenterOf(tutorFeet));
                                v.horse.moveTo(Vec3.atBottomCenterOf(horseFeet));
                                v.teacher.setOnGround(true);
                                v.horse.setOnGround(true);
                                h.assertTrue(
                                        v.horse.leaderId() == v.teacher.getId()
                                                && world.isPositionEntityTicking(tutorFeet)
                                                && world.isPositionEntityTicking(horseFeet),
                                        "The real nearby pair was visibly linked before withdrawing"
                                            + " higher simulation");
                                world.getChunkSource()
                                        .removeRegionTicket(FOREIGN_SETUP, cell, 3, owner);
                                strong = false;
                                phase = 2;
                            } else if (phase == 2) {
                                if (world.isPositionEntityTicking(v.teacher.blockPosition())
                                        || world.getGameTime() % 5 != 1) return;
                                h.assertTrue(
                                        world.isPositionEntityTicking(v.horse.blockPosition())
                                                && world.getEntity(v.teacher.getUUID()) == v.teacher
                                                && world.getEntity(v.horse.getUUID()) == v.horse
                                                && v.teacher.distanceTo(v.horse) <= 4,
                                        "Both original entities remain indexed within four blocks"
                                            + " while only the horse is entity-ticking");
                                ExcursionTravel.beginReturn(world, session);
                                armed = world.getGameTime();
                                phase = 3;
                            } else {
                                h.assertTrue(
                                        world.getGameTime() == armed + 1
                                                && !world.isPositionEntityTicking(
                                                        v.teacher.blockPosition())
                                                && world.isPositionEntityTicking(
                                                        v.horse.blockPosition())
                                                && world.getEntity(v.teacher.getUUID()) == v.teacher
                                                && v.horse.leaderId() < 0
                                                && session.equals(ExcursionTravel.sessionId(world)),
                                        "The first return post must clear the close, registered,"
                                                + " non-simulated tutor from the original mare");
                                JoblessReincarnation.LOGGER.info(
                                        "[lead-0031] PASS simulationEdge gap={} after={}"
                                                + " tutorTicking=false horseTicking=true leader={}"
                                                + " registered=true",
                                        v.teacher.distanceTo(v.horse),
                                        world.getGameTime() - armed,
                                        v.horse.leaderId());
                                close();
                                h.succeed();
                            }
                        } catch (RuntimeException | Error failure) {
                            close();
                            throw failure;
                        }
                    }
                };
        world.getChunkSource().addRegionTicket(FOREIGN_SETUP, cell, 2, owner);
        world.getChunkSource().addRegionTicket(FOREIGN_SETUP, cell, 3, owner);
        h.onEachTick(trial::tick);
    }

    private static void start(GameTestHelper h, Course course) {
        var trial = new Trial(h, course);
        try {
            trial.start();
        } catch (RuntimeException | Error e) {
            trial.close();
            throw e;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void post(ServerTickEvent.Post event) {
        var trial = active;
        if (trial != null
                && trial.v.world.getServer() == event.getServer()
                && trial.leg == Leg.BACK) trial.observe();
    }

    private static final class Trial {
        final GameTestHelper h;
        final ExcursionTestVillage v;
        final Course course;
        final UUID session = UUID.randomUUID();
        final BlockPos bend;
        final List<BlockPos> goals;
        Leg leg = Leg.PREPARE;
        ExcursionTravelData d;
        Vec3 returnStart, initialHorse, waitPoint, previousTeacher, previousHorse, edgeStart;
        boolean grazingAtEdge, stoppedGrazing, correctingEdge, edgeReturned;
        ServerLevel foreign;
        final ChunkPos foreignChunk = new ChunkPos(0, 0);
        final Map<BlockPos, BlockState> foreignFloor = new HashMap<>();
        boolean challenge, closed, hadLead, caught, handed, unsafeHandoff;
        boolean missingNearLead, linkedTooFar, linkedAfterHandoff, revokedHandoff, sawHandoff;
        int waypoint, pauseTicks, horsePursuitTicks, splitTicks, intermediateHandoff, returnPosts;
        double maxWaitDrift,
                maxHorseWalk,
                maxBackX,
                maxBackZ,
                initialGap,
                catchGap,
                firstDropGap = -1;
        double horsePath, cornerX, cornerZ;
        long challengeAt, handedAt, catchAt, started;

        Trial(GameTestHelper h, Course course) {
            this.h = h;
            v = new ExcursionTestVillage(h);
            this.course = course;
            bend = v.gate.south(22);
            goals =
                    course == Course.BEND
                            ? List.of(
                                    v.gate.south(7),
                                    v.gate.south(14),
                                    bend,
                                    bend.east(6),
                                    bend.east(13))
                            : List.of(v.gate.south(7), v.gate.south(14), bend, v.gate.south(27));
        }

        void start() {
            if (course == Course.BEND) v.pinRoute(v.gate.offset(-14,0,-12), v.gate.offset(34,0,36));
            if (course == Course.FOREIGN) {
                foreign = v.world.getServer().getLevel(Level.END);
                foreign.getChunkSource().addRegionTicket(FOREIGN_SETUP, foreignChunk, 3, session);
            }
            active = this;
            h.onEachTick(this::tick);
        }

        void prepare() {
            if (!v.routeReady()) return;
            if (foreign != null
                    && (!foreign.isPositionEntityTicking(foreignChunk.getMiddleBlockPosition(200))
                            || !foreign.areEntitiesLoaded(foreignChunk.toLong()))) {
                if (h.getTick() > 12000) h.fail("Foreign entity section did not finish preparing");
                return;
            }
            v.install();
            v.player("JRLeadWitness");
            for (int x = -14; x <= 34; x++)
                for (int z = -12; z <= 36; z++)
                    v.world.setBlock(
                            v.gate.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            h.assertTrue(
                    ExcursionTravel.begin(v.world, session, v.teacher, v.horse),
                    "Village tutor and original mare started together");
            d = ExcursionTravelData.existing(v.world);
            started = h.getTick();
            leg = Leg.PICKUP;
        }

        void tick() {
            if (closed) return;
            try {
                if (leg != Leg.PREPARE && h.getTick() - started >= 4250)
                    h.fail("Return course timed out " + state());
                switch (leg) {
                    case PREPARE -> prepare();
                    case PICKUP -> {
                        var move = ExcursionTravel.pickup(v.world, session);
                        h.assertTrue(
                                move != ExcursionTravel.Motion.BLOCKED,
                                "Actual pickup was blocked");
                        if (move == ExcursionTravel.Motion.ARRIVED) leg = Leg.OUT;
                    }
                    case OUT -> {
                        var move =
                                ExcursionTravel.walkWaypoint(v.world, session, goals.get(waypoint));
                        h.assertTrue(
                                move != ExcursionTravel.Motion.BLOCKED,
                                "Outward walk blocked at " + waypoint);
                        if (move != ExcursionTravel.Motion.ARRIVED || ++waypoint < goals.size())
                            return;
                        h.assertTrue(
                                v.horse.leaderId() == v.teacher.getId() && d.trail.size() > 5,
                                "Both actors walked and recorded their own outward footprints");
                        returnStart = v.teacher.position();
                        ExcursionTravel.beginReturn(v.world, session);
                        leg = Leg.BACK;
                    }
                    case BACK -> {
                        if (!challenge) {
                            boolean atChallenge =
                                    course == Course.BEND
                                            ? maxBackX > 8 && v.teacher.getZ() < bend.getZ() - 1.3
                                            : v.teacher.getZ() < returnStart.z - 3.0;
                            if (atChallenge && d.teacherStep > 0 && d.horseStep > 0 && hadLead)
                                perturb();
                        }
                        if (course == Course.FOREIGN
                                && challenge
                                && v.world.getGameTime() - challengeAt >= 5) {
                            h.assertTrue(
                                    foreign.getEntity(v.horse.getUUID()) == v.horse
                                            && v.world.getEntity(v.horse.getUUID()) == null
                                            && v.horse.leaderId() < 0
                                            && d.horseLast.dimension() == Level.END
                                            && !d.tripHorseLost
                                            && session.equals(d.session),
                                    "The foreign original has no Overworld leader and keeps its"
                                            + " receipt");
                            log(
                                    "foreign sample dimension="
                                            + foreign.dimension().location()
                                            + " leader="
                                            + v.horse.leaderId()
                                            + " entityTicking="
                                            + foreign.isPositionEntityTicking(
                                                    v.horse.blockPosition())
                                            + " receipt="
                                            + d.horseLast);
                            pass();
                            return;
                        }
                        if (challenge
                                && v.world.getGameTime() - challengeAt > 350
                                && !caught
                                && course != Course.FOREIGN)
                            h.fail("The horse did not reunite with its waiting tutor " + state());
                        if (handed && !ExcursionTravel.busy(v.world)) leg = Leg.HOME;
                    }
                    case HOME -> {
                        if (v.horse.leaderId() >= 0) linkedAfterHandoff = true;
                        if (v.world.getGameTime() - handedAt < 25) return;
                        h.assertTrue(
                                challenge
                                        && caught
                                        && hadLead
                                        && sawHandoff
                                        && !unsafeHandoff
                                        && !linkedAfterHandoff
                                        && !revokedHandoff
                                        && v.world.getEntity(v.teacher.getUUID()) == v.teacher
                                        && v.world.getEntity(v.horse.getUUID()) == v.horse
                                        && v.teacher.insideHome(v.teacher.position())
                                        && ExcursionTravel.returnTicketCount(v.world) == 0,
                                "Both originals completed the recorded walk, handed the horse to"
                                        + " grass and withdrew the lead "
                                        + state());
                        if (course == Course.PASTURE_EDGE) {
                            h.assertTrue(grazingAtEdge && stoppedGrazing,
                                    "The released horse was eating and stopped while its final step was under control");
                            h.assertTrue(correctingEdge && edgeReturned,
                                    "The same unled horse took its final step back onto settled pasture " + state());
                        }
                        if (course == Course.SEPARATED) {
                            h.assertTrue(
                                    splitTicks > 0 && !linkedTooFar,
                                    "A truly separated original cannot retain its lead " + state());
                        } else {
                            h.assertTrue(
                                    !missingNearLead && firstDropGap < 0,
                                    "The lead disappeared on an ordinary return " + state());
                            h.assertTrue(
                                    pauseTicks >= 3
                                            && horsePursuitTicks >= 3
                                            && maxHorseWalk >= 3
                                            && maxWaitDrift <= .65,
                                    "The tutor actually waited while the mare walked the gap down "
                                            + state());
                            h.assertTrue(
                                    intermediateHandoff > 0,
                                    "The lead was still attached while only one actor had finished"
                                            + " its village footstep");
                            if (course == Course.BEND)
                                h.assertTrue(
                                        maxBackX > 8 && maxBackZ > 10,
                                        "Both axes of the return corner were traversed");
                        }
                        pass();
                    }
                }
            } catch (RuntimeException | Error error) {
                log("FAIL " + state());
                close();
                throw error;
            }
        }

        void perturb() {
            Vec3 t = v.teacher.position();
            h.assertTrue(
                    ExcursionFeet.standing(v.teacher) && v.horse.leaderId() == v.teacher.getId(),
                    "The measured interval starts with a live lead");
            if (course == Course.FOREIGN) {
                BlockPos pos = foreignChunk.getMiddleBlockPosition(200);
                if (!foreign.isPositionEntityTicking(pos)
                        || !foreign.areEntitiesLoaded(foreignChunk.toLong())) return;
                for (int x = -1; x <= 1; x++)
                    for (int z = -1; z <= 1; z++) {
                        var floor = pos.offset(x, -1, z);
                        foreignFloor.put(floor, foreign.getBlockState(floor));
                        foreign.setBlock(floor, Blocks.END_STONE.defaultBlockState(), 2);
                    }
                h.assertTrue(
                        v.horse.returnSameHorse(foreign, Vec3.atBottomCenterOf(pos)),
                        "The original was registered in the End");
                challenge = true;
                challengeAt = v.world.getGameTime();
                return;
            }
            // One reproducible displacement, then ordinary navigation only. The straight trial
            // uses the observed gt=64280 horizontal offset. The bend starts just inside the old
            // cutoff, on the lateral side of the tutor after she has actually changed direction.
            Vec3 proposed =
                    switch (course) {
                        case STRAIGHT, PASTURE_EDGE -> t.add(-7.21, 0, 5.83);
                        case BEND -> t.add(8.95, 0, -.10);
                        case SEPARATED -> t.add(18.5, 0, 1.5);
                        default -> throw new AssertionError(course);
                    };
            Vec3 safe = ExcursionFeet.surface(v.world, v.horse, proposed);
            h.assertTrue(
                    safe != null && v.world.isPositionEntityTicking(BlockPos.containing(safe)),
                    "Perturbation has real full-width support");
            ExcursionFeet.stop(v.horse);
            v.horse.moveTo(safe);
            v.horse.setDeltaMovement(Vec3.ZERO);
            v.horse.setOnGround(true);
            challenge = true;
            challengeAt = v.world.getGameTime();
            initialHorse = safe;
            initialGap = safe.distanceTo(t);
            if (course != Course.SEPARATED) waitPoint = t;
            cornerX = Math.abs(t.x - returnStart.x);
            cornerZ = Math.abs(t.z - returnStart.z);
            previousTeacher = t;
            previousHorse = safe;
            log(
                    "challenge course="
                            + course
                            + " tick="
                            + challengeAt
                            + " initialGap="
                            + initialGap
                            + " teacher="
                            + t
                            + " horse="
                            + safe);
        }

        void observe() {
            if (v.horse.level() != v.world) return;
            Vec3 t = v.teacher.position(), horse = v.horse.position();
            double gap = t.distanceTo(horse);
            boolean linked = v.horse.leaderId() == v.teacher.getId();
            returnPosts++;
            maxBackX = Math.max(maxBackX, Math.abs(t.x - returnStart.x));
            maxBackZ = Math.max(maxBackZ, Math.abs(t.z - returnStart.z));
            if (!challenge && linked) hadLead = true;
            if (challenge && !caught && course != Course.FOREIGN) {
                horsePath += horse.distanceTo(previousHorse);
                if (gap > 16) {
                    splitTicks++;
                    if (linked) linkedTooFar = true;
                }
                if (gap > 5 && gap <= 16) {
                    if (waitPoint == null) waitPoint = t;
                    maxWaitDrift = Math.max(maxWaitDrift, t.distanceTo(waitPoint));
                    if (t.distanceTo(previousTeacher) < .05) pauseTicks++;
                    if (horse.distanceTo(previousHorse) > .025 && t.distanceTo(previousHorse) > gap)
                        horsePursuitTicks++;
                }
                maxHorseWalk = Math.max(maxHorseWalk, horse.distanceTo(initialHorse));
                if (gap <= 5 && linked && maxHorseWalk > 2) {
                    caught = true;
                    catchAt = v.world.getGameTime();
                    catchGap = gap;
                }
            }
            boolean given = d.horseHome || d.session == null;
            if (handed && !given && !revokedHandoff) {
                revokedHandoff = true;
                log("pasture handoff revoked at tick=" + v.world.getGameTime() + " pasture=" + d.pasture
                        + " teacher=" + t + " horse=" + horse + " gap=" + gap + " leader=" + v.horse.leaderId());
            }
            if (!given && hadLead && gap < 15.8 && !linked) {
                missingNearLead = true;
                if (firstDropGap < 0) firstDropGap = gap;
            }
            if (!given && (d.teacherStep < 0) != (d.horseStep < 0) && linked) intermediateHandoff++;
            if (given) {
                if (!handed) {
                    handed = true;
                    handedAt = v.world.getGameTime();
                    sawHandoff = d.horseHome;
                    unsafeHandoff = !ExcursionTravel.atVillageReturnMark(v.horse, d.pasture, true);
                    log(
                            "handoff course="
                                    + course
                                    + " tick="
                                    + handedAt
                                    + " grass="
                                    + !unsafeHandoff
                                    + " leader="
                                    + v.horse.leaderId()
                                    + " teacher="
                                    + t
                                    + " horse="
                                    + horse);
                }
            }
            if (edgeStart != null && !linked) {
                if (d.horseHome && d.horseStep == 0) {
                    correctingEdge = true;
                    if (!v.horse.isEating()) stoppedGrazing = true;
                }
                if (correctingEdge && d.session == null && horse.distanceTo(edgeStart) > .25
                        && ExcursionTravel.atVillageReturnMark(v.horse,d.pasture,true)) edgeReturned = true;
            }
            if (handed && linked) linkedAfterHandoff = true;
            previousTeacher = t;
            previousHorse = horse;
            if (Boolean.getBoolean("jr.lead.trace"))
                JoblessReincarnation.LOGGER.info(
                        "[lead-tick] {} {} {} {} {} {} {} {} {} {} {} {} {} {}",
                        course,
                        v.world.getGameTime(),
                        t.x,
                        t.y,
                        t.z,
                        horse.x,
                        horse.y,
                        horse.z,
                        gap,
                        v.horse.leaderId(),
                        v.teacher.getId(),
                        d.teacherStep,
                        d.horseStep,
                        given);
        }

        String state() {
            return "course="
                    + course
                    + " leg="
                    + leg
                    + " waypoint="
                    + waypoint
                    + " initial="
                    + initialGap
                    + " firstDrop="
                    + firstDropGap
                    + " waitTicks="
                    + pauseTicks
                    + " waitDrift="
                    + maxWaitDrift
                    + " pursuitTicks="
                    + horsePursuitTicks
                    + " walked="
                    + maxHorseWalk
                    + " caught="
                    + caught
                    + " catchGap="
                    + catchGap
                    + " catchAfter="
                    + (catchAt - challengeAt)
                    + " splitTicks="
                    + splitTicks
                    + " path="
                    + horsePath
                    + " leadInX="
                    + cornerX
                    + " leadInZ="
                    + cornerZ
                    + " heldOnLastLeg="
                    + intermediateHandoff
                    + " handed="
                    + handed
                    + " revoked=" + revokedHandoff + " relinked=" + linkedAfterHandoff
                    + " correctingEdge=" + correctingEdge + " edgeReturned=" + edgeReturned
                    + (course == Course.PASTURE_EDGE ? " grazingAtEdge=" + grazingAtEdge
                            + " stoppedGrazing=" + stoppedGrazing + " eatingNow=" + v.horse.isEating() : "")
                    + " xTravel="
                    + maxBackX
                    + " zTravel="
                    + maxBackZ
                    + " posts="
                    + returnPosts;
        }

        void log(String msg) {
            JoblessReincarnation.LOGGER.info("[lead-0031] {}", msg);
        }

        void pass() {
            log(
                    "PASS "
                            + state()
                            + " teacher="
                            + v.teacher.getUUID()
                            + " horse="
                            + v.horse.getUUID());
            close();
            h.succeed();
        }

        void close() {
            if (closed) return;
            closed = true;
            if (active == this) active = null;
            v.close();
            if (foreign != null) {
                foreignFloor.forEach((at, state) -> foreign.setBlock(at, state, 2));
                foreign.getChunkSource()
                        .removeRegionTicket(FOREIGN_SETUP, foreignChunk, 3, session);
            }
        }
    }

    private ExcursionReturnLead0031GameTests() {}
}
