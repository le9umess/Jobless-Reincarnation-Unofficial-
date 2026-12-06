package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationReturnRescueGameTests {
    @GameTest(template = "graduation_road", batch = "graduationWitnessedReturnRescue", skyAccess = true, timeoutTicks = 1600)
    public static void aWitnessedBlockedReturnMovesOnlyTheTwoOriginalsAndQueuesOneHomeNotice(GameTestHelper h) {
        runReturn(h, ReturnCase.DRY_PEN);
    }

    @GameTest(template = "graduation_road", batch = "graduationQuietReturn", skyAccess = true, timeoutTicks = 1600)
    public static void anOrdinaryReturnLeavesTheStudentsRescueMailboxEmpty(GameTestHelper h) {
        runReturn(h, ReturnCase.ORDINARY);
    }

    @GameTest(template = "graduation_road", batch = "graduationShallowWaterReturn", skyAccess = true, timeoutTicks = 1600)
    public static void aHorseTrappedInShallowWaterCanReturnToDryVillageGround(GameTestHelper h) {
        runReturn(h, ReturnCase.WATER_PEN);
    }

    @GameTest(template = "graduation_road", batch = "graduationMovingActorWaterReturn", skyAccess = true, timeoutTicks = 1600)
    public static void aMovingTutorRestartsTheStallWhileTheHorseRemainsInShallowWater(GameTestHelper h) {
        runReturn(h, ReturnCase.TUTOR_PROGRESS);
    }

    @GameTest(template = "graduation_road", batch = "graduationFloodedRescuePasture", skyAccess = true, timeoutTicks = 1600)
    public static void aFloodedPastureCannotReceiveEvenAWitnessedShallowWaterRescue(GameTestHelper h) {
        runReturn(h, ReturnCase.WET_PASTURE);
    }

    @GameTest(template="graduation_road", batch="graduationReturnLava", skyAccess=true, timeoutTicks=1600)
    public static void aLivingOriginalTrappedInLavaReturnsOnlyToDryGround(GameTestHelper h) {
        runReturn(h, ReturnCase.LAVA_PEN);
    }

    @GameTest(template="graduation_road", batch="graduationReturnSnow", skyAccess=true, timeoutTicks=1600)
    public static void aHorseStuckInPowderSnowCanFinishTheSameReturn(GameTestHelper h) {
        runReturn(h, ReturnCase.SNOW_PEN);
    }

    @GameTest(template="graduation_road", batch="graduationClimbingOrigin", skyAccess=true)
    public static void onlyActualClimbableContactAdmitsASuspendedOriginal(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.start();
            var horse=f.v.horse;
            var origin=f.v.gate.south(4).above(4);
            var world=f.v.world;
            for(var type : java.util.List.of(Blocks.LADDER, Blocks.VINE)) {
                origin=origin.east(2);
                world.setBlock(origin.north(),Blocks.STONE.defaultBlockState(),2);
                if(type==Blocks.LADDER)
                    world.setBlock(origin,Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING,
                            net.minecraft.core.Direction.SOUTH),2);
                else world.setBlock(origin,Blocks.VINE.defaultBlockState().setValue(net.minecraft.world.level.block.VineBlock.NORTH,true),2);
                horse.moveTo(Vec3.atBottomCenterOf(origin));
                horse.setOnGround(false);
                h.assertTrue(world.getBlockState(horse.blockPosition()).is(type) && !ExcursionFeet.standing(horse)
                        && ExcursionTravel.returnStallSource(world,horse,horse.getUUID()),"An indexed original suspended on "+type);
                h.assertFalse(ExcursionTravel.returnStallSource(world,horse,UUID.randomUUID()),"A different identity is never eligible");
            }
            horse.moveTo(Vec3.atBottomCenterOf(origin.above(2)));
            horse.setOnGround(false);
            h.assertFalse(ExcursionTravel.returnStallSource(world,horse,horse.getUUID()),"Air above the climbable is not a trapped origin");
            h.succeed();
        } finally { f.close(); }
    }

    private enum ReturnCase {
        ORDINARY, DRY_PEN, WATER_PEN, TUTOR_PROGRESS, WET_PASTURE, LAVA_PEN, SNOW_PEN;
        boolean inWater() { return this == WATER_PEN || this == TUTOR_PROGRESS || this == WET_PASTURE; }
    }

    private static void runReturn(GameTestHelper h, ReturnCase mode) {
        boolean blocked = mode != ReturnCase.ORDINARY;
        var f = new Fixture(h);
        try {
            f.start();
            BlockPos pasture = ExcursionTravelData.existing(f.v.world).pasture;
            Vec3 witness = f.v.viewer.position();
            BlockPos tutorPen = mode == ReturnCase.TUTOR_PROGRESS ? f.v.gate.south(24).east(4) : f.v.gate.south(23);
            BlockPos horsePen = mode == ReturnCase.TUTOR_PROGRESS ? f.v.gate.south(22) : tutorPen.east(5);
            if (blocked) {
                settle(f.v.teacher, Vec3.atBottomCenterOf(tutorPen));
                settle(f.v.horse, Vec3.atBottomCenterOf(horsePen));
                pen(f, tutorPen, 1);
                pen(f, horsePen, 2);
                if (mode==ReturnCase.LAVA_PEN || mode==ReturnCase.SNOW_PEN) {
                    // Keep damage from ending the test before the 400 attempted ticks can elapse.
                    f.v.horse.setInvulnerable(true);
                    for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++) {
                        var at=horsePen.offset(x,0,z);
                        var trap=mode==ReturnCase.LAVA_PEN ? Blocks.LAVA : Blocks.POWDER_SNOW;
                        f.v.world.setBlock(at,trap.defaultBlockState(),2);
                        f.v.world.setBlock(at.above(2),Blocks.STONE.defaultBlockState(),2);
                    }
                }
                if (mode.inWater()) {
                    // Two blocks of headroom admit the real horse, while its feet remain in one block of water.
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                        f.v.world.setBlock(horsePen.offset(x, 0, z), Blocks.WATER.defaultBlockState(), 2);
                        f.v.world.setBlock(horsePen.offset(x, 2, z), Blocks.STONE.defaultBlockState(), 2);
                    }
                }
                if (mode == ReturnCase.WET_PASTURE) {
                    for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                        BlockPos at = pasture.offset(x, 0, z);
                        f.v.world.setBlock(at, Math.max(Math.abs(x),Math.abs(z)) == 3
                                ? Blocks.STONE.defaultBlockState() : Blocks.WATER.defaultBlockState(), 2);
                    }
                }
                // The dry control deliberately requires a different grass landing. During the flooding control only the water changes.
                if (mode == ReturnCase.DRY_PEN) f.v.world.setBlock(pasture.below(), Blocks.FARMLAND.defaultBlockState(), 2);
            }
            var water = new WaterObservations();
            int[] hazardTicks = {0};
            ExcursionTravel.beginReturn(f.v.world, f.trip);
            long started = f.v.world.getGameTime();
            f.afterReturnDirector(() -> {
                if (!f.v.closed && f.arrival == null && !ExcursionTravel.busy(f.v.world)) {
                    f.arrival = new Arrival(f.v.world.getGameTime(), f.v.teacher.position(), f.v.horse.position(),
                            f.v.world.getEntity(f.v.teacher.getUUID()) == f.v.teacher, f.v.world.getEntity(f.v.horse.getUUID()) == f.v.horse,
                            f.v.teacher.insideHome(f.v.teacher.position()), ExcursionFeet.standing(f.v.teacher),
                            ExcursionFeet.standing(f.v.horse), ExcursionTravel.atVillageReturnMark(f.v.horse,pasture,true));
                }
            });
            h.onEachTick(() -> {
                if (f.v.closed) return;
                try {
                    var data = ExcursionTravelData.existing(f.v.world);
                    var arrival = f.arrival;
                    long age = (arrival == null ? f.v.world.getGameTime() : arrival.tick()) - started;
                    h.assertTrue(f.v.viewer.position().equals(witness), "The student observes the return from their original feet");
                    if (arrival == null) {
                        if (mode==ReturnCase.LAVA_PEN && f.v.horse.isInLava()
                                || mode==ReturnCase.SNOW_PEN && f.v.horse.isInPowderSnow) hazardTicks[0]++;
                        if (mode.inWater()) water.observe(f,mode,tutorPen,horsePen,pasture,data,age);
                        if (age < 399 || !blocked) h.assertTrue(data.returnBreak == null, "No premature or ordinary return assist");
                        return;
                    }
                    h.assertTrue(arrival.indexedTutor() && arrival.indexedHorse() && arrival.inside() && arrival.tutorStanding()
                                    && arrival.horseStanding() && arrival.grazing(),
                            "Both originals must stand at their correct destinations when the debt closes: age=" + age
                                    + ", post=" + arrival + ", anchor=" + f.v.teacher.getTutorAnchor() + ", pasture=" + pasture
                                    + ", nextTutor=" + f.v.teacher.position() + ", nextHorse=" + f.v.horse.position()
                                    + ", completed=" + (data.completedRescue != null));
                    var tag = data.save(new CompoundTag(), f.v.world.registryAccess());
                    var notices = tag.getList("assisted_return_notices", Tag.TAG_COMPOUND);
                    if (blocked) {
                        if (mode==ReturnCase.LAVA_PEN || mode==ReturnCase.SNOW_PEN)
                            h.assertTrue(hazardTicks[0]>=390,"The trapped original occupied the actual hazard through its stall window: "+hazardTicks[0]);
                        if (mode.inWater()) {
                            h.assertTrue(water.wetTicks >= 400 && !f.v.horse.isInLava() && arrival.horseStanding() && arrival.grazing(),
                                    "At least 400 observed water ticks preceded the dry standing pasture: wet=" + water.wetTicks + ", age=" + age);
                            if (mode == ReturnCase.TUTOR_PROGRESS)
                                h.assertTrue(water.tutorAdvanced && age - water.openedAt >= 400,
                                        "Actual travel by just the tutor required a fresh window: opened=" + water.openedAt
                                                + ", tutorAdvanced=" + water.tutorAdvanced + ", rescued=" + age);
                            if (mode == ReturnCase.WET_PASTURE)
                                h.assertTrue(water.drained && age > 550, "Only the drained destination could receive the pair");
                        }
                        h.assertTrue(age >= 400 && age < 1500 && notices.size() == 1
                                        && notices.getCompound(0).getUUID("student").equals(f.student)
                                        && notices.getCompound(0).getUUID("trip").equals(f.trip)
                                        && (mode != ReturnCase.DRY_PEN || !BlockPos.containing(arrival.horse()).below().equals(pasture.below())),
                                "A visible, genuinely stuck pair used safe separate landings and recorded only the original student's home line");
                        var roundTrip = ExcursionTravelData.load(tag, f.v.world.registryAccess());
                        h.assertTrue(roundTrip.session == null && roundTrip.save(new CompoundTag(), f.v.world.registryAccess())
                                        .getList("assisted_return_notices", Tag.TAG_COMPOUND).size() == 1,
                                "Clearing and reopening the return debt preserves exactly one mail receipt");
                    } else h.assertTrue(notices.isEmpty(), "Ordinary walking keeps the assisted-return mailbox empty");
                    f.close();
                    h.succeed();
                } catch (RuntimeException | Error failure) { f.close(); throw failure; }
            });
            h.runAfterDelay(1550, () -> {
                if (!f.v.closed) {
                    String state = "teacher=" + f.v.teacher.position() + ", horse=" + f.v.horse.position()
                            + ", ledger=" + ExcursionTravelData.existing(f.v.world).save(new CompoundTag(), f.v.world.registryAccess());
                    f.close();
                    h.fail("The returning originals did not finish: " + state);
                }
            });
        } catch (RuntimeException | Error failure) { f.close(); throw failure; }
    }

    private static final class WaterObservations {
        int wetTicks;
        long openedAt = -1;
        boolean tutorAdvanced, drained;

        void observe(Fixture f, ReturnCase mode, BlockPos tutorPen, BlockPos horsePen, BlockPos pasture,
                     ExcursionTravelData data, long age) {
            if (f.v.horse.isInWater() && !ExcursionFeet.standing(f.v.horse)) wetTicks++;
            if (mode == ReturnCase.TUTOR_PROGRESS) {
                if (openedAt < 0 && age >= 200) {
                    // Open real terrain. The production return walker alone moves the tutor.
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                        if (Math.max(Math.abs(x), Math.abs(z)) == 1)
                            for (int y = 0; y < 5; y++) f.v.world.setBlock(tutorPen.offset(x,y,z), Blocks.AIR.defaultBlockState(), 2);
                    openedAt = age;
                }
                if (openedAt >= 0 && !tutorAdvanced && f.v.teacher.position().distanceTo(Vec3.atBottomCenterOf(tutorPen)) > 2.25) {
                    f.h.assertTrue(f.v.horse.position().distanceTo(Vec3.atBottomCenterOf(horsePen)) < 2 && f.v.horse.isInWater(),
                            "Only the tutor has advanced past the original two-block area");
                    tutorAdvanced = true;
                }
                if (openedAt >= 0 && age - openedAt < 400)
                    f.h.assertTrue(data.returnBreak == null, "The waiting horse alone cannot trigger a move while the tutor advances");
            } else if (mode == ReturnCase.WET_PASTURE && !drained) {
                f.h.assertTrue(data.returnBreak == null && !data.returnAssisted,
                        "A flooded destination cannot acquire a rescue intent, even with a real water-bound pair");
                if (age > 550) {
                    f.h.assertTrue(wetTicks >= 400 && f.v.world.getFluidState(pasture).is(net.minecraft.tags.FluidTags.WATER),
                            "The occupied source and the flooded destination have both been observed beyond the full stall window");
                    for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                        f.v.world.setBlock(pasture.offset(x,0,z), Blocks.AIR.defaultBlockState(), 2);
                    drained = true;
                }
            }
        }
    }

    @GameTest(template = "graduation_road", batch = "graduationPersistedRescueBreak", skyAccess = true)
    public static void aPartialSaveFindsBothEndsByUuidWithoutMakingADiscontinuousWalkingTrail(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.start();
            var w = f.v.world;
            var old = ExcursionTravelData.existing(w);
            int walked = old.trail.size();
            Vec3 tFrom = f.v.teacher.position(), hFrom = f.v.horse.position();
            Vec3 tTo = Vec3.atBottomCenterOf(f.v.gate.south(24)), hTo = tTo.add(3, 0, 0);
            h.assertTrue(ExcursionTravel.prepareRescue(w, f.trip, false, f.v.teacher, f.v.horse, tTo, hTo),
                    "The four possible sections and original identities are durably recorded before movement");
            var persisted = f.readTravel();
            var restored = ExcursionTravelData.load(persisted, w.registryAccess());
            h.assertTrue(restored.readable() && f.student.equals(restored.student) && f.trip.equals(restored.session)
                            && restored.outboundBreak.teacherFrom().equals(tFrom) && restored.outboundBreak.teacherTo().equals(tTo)
                            && restored.outboundBreak.horseFrom().equals(hFrom) && restored.outboundBreak.horseTo().equals(hTo),
                    "The durable intent names both actual source and destination poses for both original actors");
            // Simulate entity storage reaching the destination for the tutor before the horse's source section was saved.
            settle(f.v.teacher, tTo);
            ExcursionTravel.observeRescue(w, f.trip, false);
            ExcursionTravel.beginReturn(w, f.trip);
            h.assertTrue(old.trail.size() == walked && old.teacherLast.pos().equals(BlockPos.containing(tTo))
                            && old.horseLast.pos().equals(BlockPos.containing(hFrom)), "Actual last positions update without inventing a walked edge");
            ExcursionTravel.unload(w);
            w.getDataStorage().set(ExcursionTravelData.NAME, restored);
            h.assertTrue(ExcursionTravel.returning(w) && ExcursionTravel.teacher(w) == f.v.teacher && ExcursionTravel.horse(w) == f.v.horse
                            && restored.searchFeet(w, true).contains(GlobalPos.of(w.dimension(), BlockPos.containing(tTo)))
                            && restored.searchFeet(w, false).contains(GlobalPos.of(w.dimension(), BlockPos.containing(hFrom)))
                            && !restored.returnAssisted && !restored.save(new CompoundTag(), w.registryAccess()).contains("assisted_return_notices"),
                    "Reopening a partial move restores a return for the originals, without replay, replacement or a home notice");
            var legacy = persisted.copy();
            legacy.remove("student");
            legacy.remove("outbound_break");
            var previousFormat = ExcursionTravelData.load(legacy, w.registryAccess());
            h.assertTrue(previousFormat.readable() && previousFormat.student == null && f.trip.equals(previousFormat.session),
                    "A returning old trip keeps its obligation without inventing an owner");
        } finally { f.close(); }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationShelterRescueBreak", skyAccess = true)
    public static void aLocalShelterHorseMoveKeepsTheLongJumpAndNeverIssuesAReturnNotice(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.start();
            var w = f.v.world;
            var d = ExcursionTravelData.existing(w);
            Vec3 tTo = Vec3.atBottomCenterOf(f.v.gate.south(20)), hTo = tTo.add(3, 0, 0);
            h.assertTrue(ExcursionTravel.prepareRescue(w, f.trip, false, f.v.teacher, f.v.horse, tTo, hTo), "The original pair owns the field crossing");
            settle(f.v.teacher, tTo);
            settle(f.v.horse, hTo);
            ExcursionTravel.observeRescue(w, f.trip, true);
            var longJump = d.outboundBreak;
            Vec3 shelter = hTo.add(0, 0, 3);
            h.assertTrue(ExcursionTravel.prepareShelterHorseShift(w, f.trip, f.v.horse, shelter), "Only the registered horse gets the local intent");
            ExcursionTravel.observeShelterHorseShift(w, f.trip, false);
            h.assertTrue(d.shelterHorseBreak == null && d.outboundBreak == longJump
                            && ExcursionTravel.prepareShelterHorseShift(w, f.trip, f.v.horse, shelter), "A cancelled local move preserves the original long crossing");
            settle(f.v.horse, shelter);
            ExcursionTravel.observeShelterHorseShift(w, f.trip, true);
            h.assertFalse(ExcursionTravel.prepareShelterHorseShift(w, f.trip, f.v.horse, shelter.add(1, 0, 0)), "One committed shelter shift cannot be repeated");
            var saved = ExcursionTravelData.load(f.readTravel(), w.registryAccess());
            h.assertTrue(saved.readable() && saved.outboundBreak.equals(longJump) && saved.shelterHorseBreak.from().equals(hTo)
                            && saved.shelterHorseBreak.to().equals(shelter) && saved.returnBreak == null && !saved.returnAssisted
                            && saved.searchFeet(w, false).contains(GlobalPos.of(w.dimension(), BlockPos.containing(shelter))),
                    "Both independent discontinuities survive on disk without implying arrival at the village");
        } finally { f.close(); }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationReturnSaveOrder", skyAccess = true)
    public static void aCompletedWorldRecordAndAnOlderOriginalEntitySectionRecoverOnlyTheirMatchingDebt(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.start();
            var v = f.v;
            var world = v.world;
            v.viewer.moveTo(Vec3.atBottomCenterOf(v.gate.east(4)));
            Vec3 oldTutor = Vec3.atBottomCenterOf(v.gate.south(22)), oldHorse = oldTutor.add(4, 0, 0);
            settle(v.teacher, oldTutor);
            settle(v.horse, oldHorse);
            ExcursionTravel.beginReturn(world,f.trip);
            var oldTeacherNBT = new CompoundTag();
            h.assertTrue(v.teacher.save(oldTeacherNBT), "Vanilla captured the original teacher's pre-assist entity NBT");
            var data = ExcursionTravelData.existing(world);
            Vec3 toTutor = Vec3.atBottomCenterOf(v.home), toHorse = null;
            for (int dx = -2; dx <= 2 && toHorse == null; dx++) for (int dz = -2; dz <= 2; dz++) {
                Vec3 feet = Vec3.atBottomCenterOf(data.pasture.offset(dx,0,dz));
                if (GraduationPairRescue.safeReturnFoot(world,v.horse,feet)) { toHorse = feet; break; }
            }
            var move = toHorse == null ? null : GraduationPairRescue.prepareReturn(world,f.trip,v.teacher,v.horse,toTutor,toHorse);
            h.assertTrue(move != null && GraduationPairRescue.move(move), "The production mover actually landed both original objects");
            ExcursionTravel.clock(new ServerTickEvent.Post(() -> true, world.getServer()));
            CompoundTag committed = f.readTravel();
            h.assertTrue(!committed.hasUUID("trip") && committed.contains("completed_rescue")
                            && committed.getList("assisted_return_notices", Tag.TAG_COMPOUND).size() == 1,
                    "The newer durable world file retired the trip while retaining the terminal witness and exactly one notice");
            var homeHorseNBT = new CompoundTag();
            h.assertTrue(v.horse.save(homeHorseNBT), "The horse's newer entity file really contains its post-assist state");

            // A real later departure puts its own identity into both entity files. A stale world snapshot cannot take them.
            settle(v.teacher, Vec3.atBottomCenterOf(v.gate));
            UUID newer = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(world,newer,v.teacher,v.horse) && ExcursionTravel.bindStudent(world,newer,f.student),
                    "A later genuine gate departure supersedes the terminal witness");
            ExcursionTravel.unload(world);
            settle(v.teacher,oldTutor);
            world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(committed,world.registryAccess()));
            h.assertFalse(ExcursionTravel.busy(world), "The old world snapshot cannot recall the later trip's teacher");

            // Reapply actual vanilla save bytes instead of creating a duplicate entity. The stale teacher is back at the old source.
            world.getDataStorage().set(ExcursionTravelData.NAME,new ExcursionTravelData());
            v.teacher.load(oldTeacherNBT.copy());
            v.horse.load(homeHorseNBT.copy());
            h.assertTrue(v.teacher.reanchor(), "A legal later administrative reanchor is distinguishable from the older saved home");
            world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(committed,world.registryAccess()));
            h.assertFalse(ExcursionTravel.busy(world), "An independently reanchored original teacher is never pulled to the old house");

            world.getDataStorage().set(ExcursionTravelData.NAME,new ExcursionTravelData());
            v.teacher.load(oldTeacherNBT.copy());
            settle(v.teacher,Vec3.atBottomCenterOf(v.gate.south(15)));
            world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(committed,world.registryAccess()));
            h.assertFalse(ExcursionTravel.busy(world), "An unexplained location without the actor stamp cannot revive the old debt");
            v.teacher.load(oldTeacherNBT.copy());
            world.getDataStorage().set(ExcursionTravelData.NAME,ExcursionTravelData.load(committed,world.registryAccess()));
            h.assertTrue(v.teacher.position().equals(oldTutor) && v.horse.position().equals(toHorse)
                            && ExcursionTravel.returning(world) && f.trip.equals(ExcursionTravel.sessionId(world))
                            && ExcursionTravel.teacher(world) == v.teacher && ExcursionTravel.horse(world) == v.horse,
                    "Only the matching original entity file at the known source reopens that same already-notified return");
            var repaired = f.readTravel();
            h.assertTrue(repaired.getUUID("trip").equals(f.trip) && repaired.getBoolean("repair_from_completed")
                            && repaired.getList("assisted_return_notices", Tag.TAG_COMPOUND).size() == 1,
                    "The repaired obligation and single receipt survive another save boundary");
        } finally { f.close(); }
        h.succeed();
    }

    private static void settle(Mob actor, Vec3 feet) {
        ExcursionFeet.stop(actor);
        actor.setDeltaMovement(Vec3.ZERO);
        actor.moveTo(feet.add(0, .25, 0));
        actor.move(MoverType.SELF, new Vec3(0, -.5, 0));
    }

    private static void pen(Fixture f, BlockPos centre, int radius) {
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++)
            if (Math.max(Math.abs(x), Math.abs(z)) == radius)
                for (int y = 0; y < 5; y++) f.v.world.setBlock(centre.offset(x, y, z), Blocks.STONE.defaultBlockState(), 2);
    }

    private record Arrival(long tick, Vec3 tutor, Vec3 horse, boolean indexedTutor, boolean indexedHorse,
                           boolean inside, boolean tutorStanding, boolean horseStanding, boolean grazing) {}

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ExcursionTestVillage v;
        final UUID trip = UUID.randomUUID();
        final Path travelFile;
        final byte[] oldFile;
        UUID student;
        Arrival arrival;
        Consumer<ServerTickEvent.Post> observer;

        void afterReturnDirector(Runnable check) {
            observer = event -> { if (event.getServer() == v.world.getServer()) check.run(); };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ServerTickEvent.Post.class, observer);
        }

        Fixture(GameTestHelper h) {
            this.h = h;
            v = new ExcursionTestVillage(h);
            if (!(v.world.getServer() instanceof GameTestServer)) throw new IllegalStateException("Disposable GameTest storage required");
            travelFile = v.world.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(ExcursionTravelData.NAME + ".dat");
            IOUtilities.waitUntilIOWorkerComplete();
            try { oldFile = Files.exists(travelFile) ? Files.readAllBytes(travelFile) : null; }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        }

        void start() {
            v.install();
            student = v.player("ReturnStudent").getUUID();
            h.assertTrue(ExcursionTravel.begin(v.world, trip, v.teacher, v.horse)
                            && ExcursionTravel.bindStudent(v.world, trip, student)
                            && !ExcursionTravel.bindStudent(v.world, trip, UUID.randomUUID()), "Only one original student owns this native trip");
        }

        CompoundTag readTravel() {
            try { return NbtIo.readCompressed(travelFile, NbtAccounter.unlimitedHeap()).getCompound("data"); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        }

        @Override public void close() {
            if (v.closed) return;
            if (observer != null) NeoForge.EVENT_BUS.unregister(observer);
            try { v.close(); } finally {
                IOUtilities.waitUntilIOWorkerComplete();
                try {
                    if (oldFile == null) Files.deleteIfExists(travelFile);
                    else Files.write(travelFile, oldFile);
                } catch (IOException failure) { throw new UncheckedIOException(failure); }
            }
        }
    }

    private GraduationReturnRescueGameTests() {}
}
