package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionCarrierGameTests {
    @GameTest(
            template = "graduation_road",
            batch = "excursionBoatCollision",
            skyAccess = true,
            timeoutTicks = 170)
    public static void anEmptyBoatBoardsTheIdleTutorAndReleasesHerForDeparture(GameTestHelper h) {
        boarding(h, false);
    }

    @GameTest(
            template = "graduation_road",
            batch = "excursionCartCollision",
            skyAccess = true,
            timeoutTicks = 170)
    public static void aMovingMinecartCannotTakeTheTutorDuringTheTrip(GameTestHelper h) {
        boarding(h, true);
    }

    // Tick the vanilla vehicle with an overlapping, registered tutor. Both vehicles perform their
    // own collision query and call Entity.startRiding. The first collision is the idle control.
    private static void boarding(GameTestHelper h, boolean rail) {
        try (var v = new ExcursionTestVillage(h)) {
            v.install();
            var vehicle = carrier(v, rail);
            try {
                collide(v, vehicle, rail);
                h.assertTrue(
                        v.teacher.getVehicle() == vehicle && vehicle.hasPassenger(v.teacher),
                        "The vanilla "
                                + vehicle.getType()
                                + " collision actually boarded the idle tutor");
                UUID id = UUID.randomUUID();
                h.assertTrue(
                        ExcursionTravel.begin(v.world, id, v.teacher, v.horse),
                        "The original tutor mounted on the actual gate starts this trip");
                h.assertTrue(
                        !v.teacher.isPassenger() && vehicle.getPassengers().isEmpty(),
                        "Departure cleared both ends of the existing passenger link");
                Vec3 landing = v.teacher.position();
                h.assertTrue(
                        ExcursionFeet.standing(v.teacher)
                                && !vehicle.getBoundingBox().intersects(v.teacher.getBoundingBox()),
                        "The dismount lands on supported ground clear of the vehicle");
                collide(v, vehicle, rail);
                h.assertTrue(
                        !v.teacher.isPassenger() && vehicle.getPassengers().isEmpty(),
                        "A second real vehicle collision during the trip cannot board the tutor");
                h.assertFalse(
                        v.teacher.startRiding(vehicle, true) || v.horse.startRiding(vehicle, true),
                        "The forced startRiding overload also respects control of both registered"
                            + " actors");
                JoblessReincarnation.LOGGER.info(
                        "[return-audit] carrier={} idleBoarded=true departureDismounted=true"
                            + " sameTickStart=true landing={} gate={} controlledBoarded=false"
                            + " teacher={} horse={}",
                        vehicle.getType(),
                        landing,
                        v.gate,
                        v.teacher.getUUID(),
                        v.horse.getUUID());
                h.succeed();
            } finally {
                vehicle.discard();
            }
        }
    }

    @GameTest(
            template = "graduation_road",
            batch = "excursionAlreadyMountedOnRestore",
            skyAccess = true,
            timeoutTicks = 100)
    public static void restoringALegacyReturnTakesAnAlreadyMountedTutorOffHerVehicle(
            GameTestHelper h) {
        var v = new ExcursionTestVillage(h);
        try {
            v.install();
            v.player("JRReturnWitness");
            UUID id = UUID.randomUUID();
            h.assertTrue(
                    ExcursionTravel.begin(v.world, id, v.teacher, v.horse), "The real trip began");
            ExcursionTravel.beginReturn(v.world, id);
            CompoundTag saved =
                    ExcursionTravelData.get(v.world)
                            .save(new CompoundTag(), v.world.registryAccess());
            ExcursionTravel.unload(v.world);
            v.world.getDataStorage().set(ExcursionTravelData.NAME, new ExcursionTravelData());
            var vehicle = carrier(v, true);
            try {
                collide(v, vehicle, true);
                h.assertTrue(
                        vehicle.hasPassenger(v.teacher),
                        "A vanilla cart actually carries the original before takeover");
                UUID marker = UUID.randomUUID();
                v.teacher.getPersistentData().putUUID("jr_mounted_witness", marker);
                var tree = new CompoundTag();
                h.assertTrue(
                        vehicle.save(tree) && tree.getList("Passengers", 10).size() == 1,
                        "Vanilla saved the actual passenger tree");
                vehicle.discard();
                v.teacher.discard();
                v.world
                        .getDataStorage()
                        .set(
                                ExcursionTravelData.NAME,
                                ExcursionTravelData.load(saved, v.world.registryAccess()));
                var restored = EntityType.loadEntityRecursive(tree, v.world, e -> e);
                h.assertTrue(
                        restored != null && restored.getFirstPassenger() instanceof RoxyTutorEntity,
                        "The old return receipt preserves the original passenger during vanilla"
                            + " recursive loading");
                var passenger = (RoxyTutorEntity) restored.getFirstPassenger();
                h.assertTrue(
                        v.world.tryAddFreshEntityWithPassengers(restored)
                                && passenger.getUUID().equals(saved.getUUID("teacher"))
                                && marker.equals(
                                        passenger
                                                .getPersistentData()
                                                .getUUID("jr_mounted_witness")),
                        "The original marked tutor and her cart re-entered the entity registry"
                            + " together");
                v.teacher = passenger;
                h.runAfterDelay(
                        8,
                        () -> {
                            try {
                                h.assertTrue(
                                        !v.teacher.isPassenger()
                                                && restored.getPassengers().isEmpty()
                                                && v.world.getEntity(saved.getUUID("teacher"))
                                                        == v.teacher,
                                        "The restored obligation dismounted the same tutor on"
                                            + " ordinary server ticks");
                                JoblessReincarnation.LOGGER.info(
                                        "[return-audit] mountedRestore={} dismounted=true"
                                            + " teacher={}",
                                        id,
                                        v.teacher.getUUID());
                                h.succeed();
                            } finally {
                                restored.discard();
                                v.close();
                            }
                        });
            } catch (RuntimeException | Error error) {
                vehicle.discard();
                throw error;
            }
        } catch (RuntimeException | Error error) {
            v.close();
            throw error;
        }
    }

    private static Entity carrier(ExcursionTestVillage v, boolean rail) {
        Vec3 p = v.teacher.position();
        if (rail) {
            for (int dz = -3; dz <= 3; dz++)
                v.world.setBlock(
                        v.teacher.blockPosition().offset(0, 0, dz),
                        Blocks.RAIL.defaultBlockState(),
                        2);
        }
        Entity vehicle =
                rail ? new Minecart(v.world, p.x, p.y, p.z) : new Boat(v.world, p.x, p.y, p.z);
        v.h.assertTrue(
                v.world.addFreshEntity(vehicle), "Empty vanilla vehicle registered in the world");
        return vehicle;
    }

    private static void collide(ExcursionTestVillage v, Entity vehicle, boolean rail) {
        Vec3 p = v.teacher.position();
        vehicle.moveTo(p.x, p.y, p.z - .15, 0, 0);
        vehicle.setDeltaMovement(0, 0, rail ? .35 : 0);
        vehicle.tick();
    }

    @GameTest(
            template = "graduation_road",
            batch = "excursionRestingHorseGoals",
            skyAccess = true,
            timeoutTicks = 440)
    public static void aRestingTripHorseLeavesThePastureGoalToAnIdleHorse(GameTestHelper h) {
        var v = new ExcursionTestVillage(h);
        try {
            v.install();
            v.player("JRHorseWitness");
            UUID id = UUID.randomUUID();
            h.assertTrue(
                    ExcursionTravel.begin(v.world, id, v.teacher, v.horse),
                    "The original pair began its real trip");
            var data = ExcursionTravelData.get(v.world);
            BlockPos pasture = data.pasture;
            for (int dx = -3; dx <= 3; dx++)
                for (int dz = 0; dz <= 36; dz++)
                    v.world.setBlock(
                            pasture.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            Vec3 parked = Vec3.atBottomCenterOf(pasture.south(30));
            v.horse.moveTo(parked);
            v.horse.setOnGround(true);
            ExcursionTravel.beginReturn(v.world, id);
            var saved = data.save(new CompoundTag(), v.world.registryAccess());
            saved.putInt("return_ticks", 11760);
            saved.putInt("rest", 240);
            ExcursionTravel.unload(v.world);
            var restored = ExcursionTravelData.load(saved, v.world.registryAccess());
            v.world.getDataStorage().set(ExcursionTravelData.NAME, restored);
            h.assertTrue(
                    id.equals(restored.session)
                            && restored.returnTicks == 12000
                            && restored.rest > 0,
                    "The v1 receipt was loaded in its exhausted rest interval");
            Vec3[] previous = {parked};
            boolean[] idlePasture = {false};
            long start = h.getTick();
            h.onEachTick(
                    () -> {
                        if (v.closed) return;
                        try {
                            long tick = h.getTick() - start;
                            boolean pastureRunning =
                                    v.horse.goalSelector.getAvailableGoals().stream()
                                            .anyMatch(
                                                    g ->
                                                            g.isRunning()
                                                                    && g.getGoal()
                                                                            .getClass()
                                                                            .getSimpleName()
                                                                            .equals(
                                                                                    "ReturnToPastureGoal"));
                            if (tick <= 70) {
                                h.assertTrue(
                                        id.equals(restored.session)
                                                && restored.rest > 0
                                                && !pastureRunning
                                                && v.horse.position().distanceToSqr(parked) < .25,
                                        "Resting trip horse started its idle pasture walk at tick "
                                                + tick
                                                + " position="
                                                + v.horse.position());
                                if (tick == 70) {
                                    // Same horse, same grass and distance, but return its ledger to
                                    // the ordinary idle state.
                                    ExcursionTravel.unload(v.world);
                                    restored.clearTrip();
                                }
                            } else {
                                idlePasture[0] |= pastureRunning;
                                h.assertTrue(
                                        v.horse.position().distanceToSqr(previous[0]) < 2.25,
                                        "Idle recovery walks individual steps");
                                if (idlePasture[0]
                                        && v.horse
                                                        .position()
                                                        .distanceTo(Vec3.atBottomCenterOf(pasture))
                                                < 26) {
                                    JoblessReincarnation.LOGGER.info(
                                            "[return-audit] horse={} restingTicks=70"
                                                + " idlePastureRan=true idleWalk={}",
                                            v.horse.getUUID(),
                                            parked.distanceTo(v.horse.position()));
                                    v.close();
                                    h.succeed();
                                    return;
                                }
                            }
                            previous[0] = v.horse.position();
                            if (tick >= 400)
                                h.fail("The same idle horse never walked towards its pasture");
                        } catch (RuntimeException | Error error) {
                            v.close();
                            throw error;
                        }
                    });
        } catch (RuntimeException | Error error) {
            v.close();
            throw error;
        }
    }

    private ExcursionCarrierGameTests() {}
}
