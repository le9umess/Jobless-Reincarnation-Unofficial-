package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationHandoff0031GameTests {
    @GameTest(
            template = "graduation_road",
            batch = "handoff0031Departure",
            skyAccess = true,
            timeoutTicks = 3500)
    public static void aRealGateWalkHandsItsDepartingStateToTheSecondLeg(GameTestHelper h) {
        run(h, false);
    }

    @GameTest(
            template = "graduation_road",
            batch = "handoff0031LostTeacher",
            skyAccess = true,
            timeoutTicks = 3500)
    public static void theLegacyOriginalReappearingAfterTeacherLostCannotStillBeDeparting(
            GameTestHelper h) {
        run(h, true);
    }

    private static void run(GameTestHelper h, boolean lost) {
        var test = new Road(h, lost);
        try {
            test.start();
        } catch (RuntimeException | Error failure) {
            test.v.close();
            throw failure;
        }
    }

    private enum Leg {
        PREPARE, APPOINTMENT,
        PICKUP,
        OUT,
        RETURN,
        RESTORED
    }

    private static final class Road {
        final GameTestHelper h;
        final ExcursionTestVillage v;
        final boolean lost;
        final UUID owner = UUID.randomUUID(),
                session = UUID.randomUUID(),
                marker = UUID.randomUUID();
        Leg leg = Leg.PREPARE;
        GraduationExamData calendar;
        CompoundTag previousSave;
        Vec3 start;
        UUID teacher, horse;
        long token, restoredAt;
        int realDeparting, secondLegSamples, returnSamples;
        boolean validReload, oldDepartingOnJoin, observedMissing;

        Road(GameTestHelper h, boolean lost) {
            this.h = h;
            this.lost = lost;
            v = new ExcursionTestVillage(h);
        }

        void start() {
            v.pinRoute(v.gate.offset(-14,0,-30), v.gate.offset(14,0,31));
            h.onEachTick(this::tick);
        }

        void book() {
            v.install();
            v.player("JRGateWitness");
            for (int dx = -6; dx <= 6; dx++)
                for (int dz = -30; dz <= 0; dz++)
                    v.world.setBlock(
                            v.gate.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            start = Vec3.atBottomCenterOf(v.gate.north(19));
            v.teacher.moveTo(start);
            v.teacher.setOnGround(true);
            teacher = v.teacher.getUUID();
            horse = v.horse.getUUID();
            v.teacher.getPersistentData().putUUID("jr_gate_original", marker);
            calendar = GraduationExamData.get(v.world);
            h.assertTrue(
                    calendar.inviteOnce(owner)
                            && calendar.accept(
                                    owner, calendar.entry(owner).revision(), v.world.getDayTime()),
                    "A genuine first-stage appointment was booked");
            v.world.setDayTime(calendar.entry(owner).day() * 24000 + 5);
            leg = Leg.APPOINTMENT;
        }

        void tick() {
            if (v.closed) return;
            try {
                if (h.getTick() > 3400) h.fail("Stage handoff timed out " + state());
                switch (leg) {
                    case PREPARE -> { if (v.routeReady()) book(); }
                    case APPOINTMENT -> appointment();
                    case PICKUP -> {
                        if (!GraduationJourney.atGate(v.teacher) && !lost) checkSecondLeg(false);
                        var motion = ExcursionTravel.pickup(v.world, session);
                        h.assertTrue(
                                motion != ExcursionTravel.Motion.BLOCKED,
                                "The tutor can reach the original mare");
                        if (motion == ExcursionTravel.Motion.ARRIVED) leg = Leg.OUT;
                    }
                    case OUT -> {
                        if (!lost) checkSecondLeg(false);
                        var move = ExcursionTravel.walkWaypoint(v.world, session, v.gate.south(8));
                        h.assertTrue(
                                move != ExcursionTravel.Motion.BLOCKED,
                                "Actual S2 walk was blocked");
                        if (move != ExcursionTravel.Motion.ARRIVED) return;
                        GraduationExam.endDeparture(v.world, owner, token);
                        ExcursionTravel.beginReturn(v.world, session);
                        if (lost) {
                            h.assertTrue(
                                    v.horse.leaderId() == v.teacher.getId(),
                                    "The original mare is still led before the native loss event");
                            v.teacher.discard();
                            var data = ExcursionTravelData.existing(v.world);
                            h.assertTrue(
                                    data.teacherLost
                                            && teacher.equals(data.teacher)
                                            && v.world.getEntity(teacher) == null
                                            && calendar.teacherMissing(),
                                    "Real entity removal set teacherLost and removed the resident"
                                            + " from the registry");
                            log(
                                    "original removed teacherLost=true teacherMissing=true trip="
                                            + data.session);
                        }
                        leg = Leg.RETURN;
                    }
                    case RETURN -> {
                        if (lost && !observedMissing) {
                            h.assertTrue(
                                    v.horse.leaderId() < 0 && v.world.getEntity(teacher) == null,
                                    "The surviving mare cleared its lead on the first ordinary tick"
                                            + " after losing her tutor");
                            observedMissing = true;
                        }
                        if (!lost && ExcursionTravel.busy(v.world)) checkSecondLeg(true);
                        if (ExcursionTravel.busy(v.world)) return;
                        h.assertTrue(
                                v.horse.leaderId() < 0
                                        && v.world.getEntity(horse) == v.horse
                                        && ExcursionTravel.returnTicketCount(v.world) == 0,
                                "The original horse completed its return");
                        if (lost) {
                            h.assertTrue(
                                    calendar.teacherMissing()
                                            && v.world.getEntity(teacher) == null
                                            && previousSave.getBoolean("JR_GraduationDeparted"),
                                    "A completed teacherLost receipt precedes the legacy tutor's"
                                            + " reappearance");
                            loadOriginal();
                            oldDepartingOnJoin = GraduationJourney.departing(v.teacher);
                            log(
                                    "legacy joined departedOnJoin="
                                            + oldDepartingOnJoin
                                            + " missing="
                                            + calendar.teacherMissing()
                                            + " original="
                                            + teacher);
                            h.assertTrue(
                                    !oldDepartingOnJoin
                                            && !calendar.teacherMissing()
                                            && !GraduationExam.shouldWaitAtGate(v.teacher),
                                    "An original loaded after teacherLost retained a stale"
                                            + " first-stage departure on its actual join");
                            restoredAt = h.getTick();
                            leg = Leg.RESTORED;
                        } else {
                            h.assertTrue(
                                    secondLegSamples >= 5
                                            && returnSamples >= 5
                                            && !GraduationJourney.departing(v.teacher)
                                            && v.teacher.insideHome(v.teacher.position()),
                                    "S1, S2 and the natural walk home each reached their own"
                                            + " state");
                            pass();
                        }
                    }
                    case RESTORED -> {
                        h.assertTrue(
                                !GraduationJourney.departing(v.teacher)
                                        && v.world.getEntity(teacher) == v.teacher
                                        && v.world.getEntity(horse) == v.horse,
                                "The reappeared canonical tutor stayed out of the old gate"
                                        + " journey");
                        if (h.getTick() - restoredAt >= 30) pass();
                    }
                }
            } catch (RuntimeException | Error error) {
                log("FAIL " + state());
                v.close();
                throw error;
            }
        }

        void appointment() {
            if (GraduationJourney.departing(v.teacher)) {
                realDeparting++;
                if (previousSave == null && v.teacher.position().distanceTo(start) >= 1.5) {
                    previousSave = new CompoundTag();
                    h.assertTrue(
                            v.teacher.save(previousSave)
                                    && previousSave.getBoolean("JR_GraduationDeparted")
                                    && previousSave.getLongArray("JR_GraduationRoad").length > 2,
                            "Native S1 walking produced its genuine legacy entity NBT");
                    if (!lost) {
                        v.teacher.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                        loadOriginal();
                        validReload = GraduationJourney.departing(v.teacher);
                        h.assertTrue(
                                validReload && !calendar.teacherMissing(),
                                "A still-booked original restored on the road keeps its genuine"
                                        + " departure");
                    }
                }
            }
            if (!calendar.entry(owner).teacherArrived()) return;
            h.assertTrue(
                    previousSave != null
                            && realDeparting >= 2
                            && GraduationJourney.atGate(v.teacher),
                    "The original tutor genuinely walked onto her gate");
            h.assertTrue(
                    calendar.meet(owner, v.world.getDayTime(), GraduationJourney.atGate(v.teacher)),
                    "The first-stage gate meeting settled");
            var actualRoad = v.teacher.graduationJourney().realVillageFootsteps();
            h.assertTrue(
                    ExcursionTravel.begin(v.world, session, v.teacher, v.horse),
                    "S2 took control at the actual gate");
            h.assertTrue(
                    !actualRoad.isEmpty()
                            && ExcursionTravelData.existing(v.world).yardRoad.equals(actualRoad),
                    "Taking over preserves the actual first-stage footsteps needed on the way"
                            + " home");
            token = calendar.consumeDeparture(owner, v.world.getDayTime());
            h.assertTrue(
                    token > 0 && v.teacher.underExcursionControl(),
                    "This departure belongs to the same booked owner and real tutor");
            leg = Leg.PICKUP;
        }

        void checkSecondLeg(boolean returning) {
            if (returning) returnSamples++;
            else secondLegSamples++;
            boolean departing = GraduationJourney.departing(v.teacher);
            if (departing) log("stale departing=true at=" + v.teacher.position() + " leg=" + leg);
            h.assertFalse(
                    departing || GraduationJourney.delayed(v.teacher),
                    "S1 departing/delayed remained set while S2 owned the original tutor");
        }

        void loadOriginal() {
            Entity loaded = EntityType.loadEntityRecursive(previousSave.copy(), v.world, e -> e);
            h.assertTrue(
                    loaded instanceof RoxyTutorEntity
                            && teacher.equals(loaded.getUUID())
                            && v.world.getEntity(teacher) == null,
                    "The old serialized original has the same UUID and no competing resident");
            var tutor = (RoxyTutorEntity) loaded;
            h.assertTrue(
                    marker.equals(tutor.getPersistentData().getUUID("jr_gate_original"))
                            && v.world.addFreshEntity(tutor)
                            && v.world.getEntity(teacher) == tutor,
                    "The original re-entered through the normal entity registration hook");
            v.teacher = tutor;
        }

        String state() {
            return "lost="
                    + lost
                    + " leg="
                    + leg
                    + " S1moving="
                    + realDeparting
                    + " validReload="
                    + validReload
                    + " S2samples="
                    + secondLegSamples
                    + " returnSamples="
                    + returnSamples
                    + " oldDepartingOnJoin="
                    + oldDepartingOnJoin
                    + " at="
                    + v.teacher.position()
                    + " teacher="
                    + teacher
                    + " horse="
                    + horse;
        }

        void log(String s) {
            JoblessReincarnation.LOGGER.info("[handoff-0031] {}", s);
        }

        void pass() {
            log("PASS " + state());
            v.close();
            h.succeed();
        }
    }

    private GraduationHandoff0031GameTests() {}
}
