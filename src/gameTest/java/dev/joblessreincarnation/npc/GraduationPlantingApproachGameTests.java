package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationPlantingApproachGameTests {
    @GameTest(template = "graduation_road", batch = "graduationPlantingApproach", skyAccess = true, timeoutTicks = 420)
    public static void seed42PlantingEdgeWaitsForTheOriginalTutorAndAnIndependentPlayerToClearTheTrunk(GameTestHelper h) {
        var visit = new Visit(h);
        try {
            visit.start();
            h.onEachTick(visit::observe);
            h.runAfterDelay(400, () -> {
                if (!visit.v.closed) {
                    visit.close();
                    h.fail("The planted oak visit stalled during " + visit.stage);
                }
            });
        } catch (RuntimeException | Error failure) {
            visit.close();
            throw failure;
        }
    }

    private enum Stage { PICKUP, LOOSE_APPROACH, PLANTING_MARKS, OCCUPIED_ROOT }

    private static final class Visit {
        final ExcursionTestVillage v;
        final GameTestHelper h;
        final ServerLevel world;
        final GraduationField.Memory oldField;
        final UUID trip = UUID.randomUUID();
        final BlockPos centre;
        final GraduationField.Search looseLanding, landing;
        BuenaVillagePlan plan;
        GraduationField.Site site;
        FakePlayer student, witness;
        Stage stage = Stage.PICKUP;
        long looseSince = -1, witnessSince;
        Vec3 previousTutor, previousHorse;
        int tutorSteps, horseSteps;

        Visit(GameTestHelper h) {
            this.h = h;
            v = new ExcursionTestVillage(h);
            world = v.world;
            oldField = GraduationField.Memory.read(world);
            centre = v.gate.south(90);
            looseLanding = new GraduationField.Search(v.gate, List.of(centre));
            landing = new GraduationField.Search(v.gate, List.of(centre));
        }

        void start() {
            v.install();
            world.getDataStorage().set("jobless_graduation_field", null);
            plan = BuenaVillageData.get(world).plan();
            student = v.player("PlantingStudent");
            student.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
            student.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            student.moveTo(v.teacher.position().add(1.5, 0, 0));
            var calendar = GraduationExamData.get(world);
            h.assertTrue(calendar.inviteOnce(student.getUUID())
                            && calendar.accept(student.getUUID(), calendar.entry(student.getUUID()).revision(), world.getDayTime()),
                    "The visiting student has a real appointment with the planned tutor");
            world.setDayTime(calendar.entry(student.getUUID()).day() * 24_000L + 50);
            h.assertTrue(GraduationExam.meet(student, v.teacher) && GraduationExam.canDepart(student, v.teacher)
                            && ExcursionTravel.begin(world, trip, v.teacher, v.horse) && GraduationExam.consumeDeparture(student, v.teacher) > 0,
                    "The gate hands this student's original teacher and horse to native excursion travel");

            // Seed 42's surveyed minimum is one block below the level grass around the planting marks.
            GraduationFieldGameTests.meadow(world, centre.above());
            for (int x = -12; x <= -4; x++) for (int z = -12; z <= 12; z++) {
                world.setBlock(centre.offset(x, 0, z), Blocks.AIR.defaultBlockState(), 2);
                world.setBlock(centre.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            }
            site = GraduationField.survey(world, student, plan, centre, GraduationField.RULES).site();
            BlockPos root = centre.east(2).above();
            h.assertTrue(site != null && site.plant() && site.centre().equals(centre) && site.root().equals(root)
                            && site.face() == Direction.EAST && site.approach().equals(root.east().north())
                            && site.horse().equals(root.east(2).south()),
                    "The survey supplies the seed 42 east-facing root, approach and horse marks on treeless grass");
            witness = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "PlantBystander"));
            witness.moveTo(Vec3.atBottomCenterOf(root.north(8)));
            world.addNewPlayer(witness);
        }

        void observe() {
            if (v.closed) return;
            try {
                switch (stage) {
                    case PICKUP -> {
                        var motion = ExcursionTravel.pickup(world, trip);
                        h.assertFalse(motion == ExcursionTravel.Motion.BLOCKED, "The original tutor can collect the pasture horse");
                        if (motion == ExcursionTravel.Motion.ARRIVED) placeRecordedApproach();
                    }
                    case LOOSE_APPROACH -> checkLooseArrival();
                    case PLANTING_MARKS -> walkToPlantingMarks();
                    case OCCUPIED_ROOT -> checkBystander();
                }
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void placeRecordedApproach() {
            // Replay the tutor offset; the horse starts clear of the trunk but still inside the loose arrival radius.
            Vec3 tutor = Vec3.atLowerCornerOf(site.root()).add(.343588, 0, -.283030);
            Vec3 horse = Vec3.atBottomCenterOf(site.horse()).add(.65, 0, 0);
            settle(v.teacher, tutor);
            settle(v.horse, horse);
            student.moveTo(Vec3.atBottomCenterOf(centre.west(8)));
            var trunk = new AABB(site.root());
            double overlap = v.teacher.getBoundingBox().maxZ - trunk.minZ;
            h.assertTrue(Math.abs(overlap - .016970) < .0001 && v.teacher.getBoundingBox().intersects(trunk)
                            && !v.horse.getBoundingBox().intersects(trunk) && !student.getBoundingBox().intersects(trunk)
                            && !witness.getBoundingBox().intersects(trunk),
                    "Only the tutor's near edge overlaps the future log by about 0.017 blocks");
            stage = Stage.LOOSE_APPROACH;
        }

        void settle(Mob actor, Vec3 mark) {
            ExcursionFeet.stop(actor);
            actor.setDeltaMovement(Vec3.ZERO);
            actor.moveTo(mark.add(0, .25, 0));
            actor.move(MoverType.SELF, new Vec3(0, -.5, 0));
            h.assertTrue(actor.onGround() && actor.position().distanceToSqr(mark) < .000001,
                    "The recorded pose is supported by the world's collision surface");
        }

        void checkLooseArrival() {
            var loose = ExcursionTravel.walk(world, trip, site.approach(), site.horse());
            h.assertFalse(loose == ExcursionTravel.Motion.BLOCKED, "The two ordinary travel marks are reachable");
            if (loose != ExcursionTravel.Motion.ARRIVED) return;
            long now = world.getGameTime();
            if (looseSince < 0) looseSince = now;
            h.assertTrue(v.teacher.getBoundingBox().intersects(new AABB(site.root())) && world.getBlockState(site.root()).isAir(),
                    "The loose arrival still leaves the tutor in the future log");
            var attempt = looseLanding.land(student, plan, site, now);
            h.assertTrue(attempt.site() == null && !attempt.missingTerrain() && GraduationField.Memory.read(world) == null,
                    "No oak or field has been committed at the occupied root");
            if (now - looseSince < 60) {
                h.assertTrue(attempt.waitingForSpace(), "The real landing waits for the tutor throughout its grace period");
                return;
            }
            h.assertTrue(!attempt.waitingForSpace() && world.getBlockState(site.root()).isAir(),
                    "Sixty ticks of loose arrival defer this root without planting through the tutor");
            previousTutor = v.teacher.position();
            previousHorse = v.horse.position();
            stage = Stage.PLANTING_MARKS;
        }

        void walkToPlantingMarks() {
            double tutorStep = v.teacher.position().distanceTo(previousTutor);
            double horseStep = v.horse.position().distanceTo(previousHorse);
            h.assertTrue(tutorStep < .5 && horseStep < .5 && world.getBlockState(site.root()).isAir(),
                    "The original pair take physical steps and no log appears during the approach");
            if (tutorStep > .001) tutorSteps++;
            if (horseStep > .001) horseSteps++;
            previousTutor = v.teacher.position();
            previousHorse = v.horse.position();
            var movement = ExcursionTravel.walkToPlantingMarks(world, trip, site);
            h.assertFalse(movement == ExcursionTravel.Motion.BLOCKED, "Clear grass permits both final walks");
            if (movement != ExcursionTravel.Motion.ARRIVED) return;
            var trunk = new AABB(site.root());
            h.assertTrue(tutorSteps >= 2 && horseSteps >= 2
                            && v.teacher.position().distanceTo(Vec3.atBottomCenterOf(site.approach())) <= .15
                            && v.horse.position().distanceTo(Vec3.atBottomCenterOf(site.horse())) <= .15
                            && !v.teacher.getBoundingBox().intersects(trunk) && !v.horse.getBoundingBox().intersects(trunk)
                            && trip.equals(ExcursionTravel.sessionId(world)) && ExcursionTravel.teacher(world) == v.teacher
                            && ExcursionTravel.horse(world) == v.horse,
                    "Both original actors reach their own marks and clear the trunk before planting");
            witness.moveTo(Vec3.atBottomCenterOf(site.root()));
            witnessSince = world.getGameTime();
            h.assertTrue(witness.getBoundingBox().intersects(trunk) && world.getEntity(witness.getUUID()) == witness
                            && landing.land(student, plan, site, witnessSince).waitingForSpace() && world.getBlockState(site.root()).isAir(),
                    "On arrival a separate, present player alone can still prevent planting");
            stage = Stage.OCCUPIED_ROOT;
        }

        void checkBystander() {
            long now = world.getGameTime(), elapsed = now - witnessSince;
            if (elapsed == 10) {
                h.assertTrue(landing.land(student, plan, site, now).waitingForSpace() && world.getBlockState(site.root()).isAir(),
                        "A fresh occupancy check still waits on the bystander");
                witness.moveTo(Vec3.atBottomCenterOf(site.root().north(8)));
            }
            if (elapsed < 20) return;
            var established = landing.land(student, plan, site, now).site();
            var memory = GraduationField.Memory.read(world);
            h.assertTrue(established != null && established.root().equals(site.root())
                            && world.getBlockState(site.root()).is(Blocks.OAK_LOG)
                            && memory != null && site.root().equals(memory.root),
                    "The same oak establishes only after the bystander leaves");
            for (BlockPos block : BlockPos.betweenClosed(site.root().offset(-2, 0, -2), site.root().offset(2, 7, 2))) {
                var state = world.getBlockState(block);
                if (state.is(Blocks.OAK_LOG) || state.is(Blocks.OAK_LEAVES)) {
                    var solid = new AABB(block);
                    h.assertFalse(solid.intersects(v.teacher.getBoundingBox()) || solid.intersects(v.horse.getBoundingBox())
                                    || solid.intersects(student.getBoundingBox()) || solid.intersects(witness.getBoundingBox()),
                            "Every planted block is clear of both actors and both students");
                }
            }
            close();
            h.succeed();
        }

        void close() {
            if (v.closed) return;
            if (witness != null) witness.discard();
            world.getDataStorage().set("jobless_graduation_field", oldField);
            v.close();
        }
    }

    private GraduationPlantingApproachGameTests() {}
}
