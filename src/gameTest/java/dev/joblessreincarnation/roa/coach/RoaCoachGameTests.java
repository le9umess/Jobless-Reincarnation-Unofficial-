package dev.joblessreincarnation.roa.coach;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity.Result;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity.Route;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.RoaProgress;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaCoachGameTests {
    private static Vec3 feet(GameTestHelper h, int x, int z) {
        // GameTestHelper uses the structure block as its origin. The template is one
        // block above it, so local stone Y0 occupies helper Y1 and the wheels rest on Y2.
        var floor=h.absolutePos(new BlockPos(x,1,z));
        h.assertTrue(h.getLevel().getBlockState(floor).is(Blocks.STONE)
                && h.getLevel().getBlockState(floor.above()).isAir(),"Expected empty-template stone under air at "+floor);
        return Vec3.atBottomCenterOf(floor.above());
    }

    @GameTest(template="empty", batch="roaCoach", timeoutTicks=120)
    public static void onlyTheOwnerAndOriginalEscortCanSkipInTheSameCoach(GameTestHelper h) {
        var level=h.getLevel();
        UUID trip=UUID.randomUUID();
        var start=feet(h,4,4);
        var gate=feet(h,4,8);
        var station=feet(h,10,8);
        var route=new Route(List.of(start,gate,station),1);
        try (var rider=new MountedTestPlayer(level,feet(h,1,2));var peer=new MountedTestPlayer(level,feet(h,14,14))) {
            var coach=ModContent.ROA_COACH.get().create(level);
            var guide=ModContent.ROA_GHISLAINE.get().create(level);
            guide.setNoAi(true);
            guide.setPos(start);
            h.assertTrue(level.addFreshEntity(guide),"Admit the actual escort before boarding");
            try {
                h.assertTrue(coach.begin(rider,trip,route,guide) && coach.getPassengers().size()==2,"Both original occupants board");
                h.assertTrue(rider.getVehicle()==coach && guide.getVehicle()==coach && rider.getZ()<start.z && guide.getZ()>start.z,
                        "Rear player and facing escort have distinct physical seats");
                h.assertTrue(!peer.startRiding(coach,true) && !coach.requestSkip(peer,trip) && !coach.cancel(peer,trip)
                        && !coach.requestSkip(rider,UUID.randomUUID()) && RoaCoachEntity.find(peer,trip)==null,
                        "Even a forced mount or another journey cannot take a passenger slot or operate the coach");
                h.assertTrue(coach.drive(rider,trip,false)==Result.WAITING && coach.position().equals(start),"Paused reading cannot move the coach");
                var approaching=ModContent.ROA_COACH.get().create(level);
                var opposing=new Route(List.of(feet(h,4,12),feet(h,4,9)),1);
                h.assertTrue(!approaching.begin(peer,UUID.randomUUID(),opposing,null) && !peer.isPassenger(),
                        "Two opposing horse noses overlap despite disjoint vehicle pick boxes");
                rider.setYRot(11);
                h.assertTrue(coach.requestSkip(rider,trip) && !coach.requestSkip(rider,trip),"One pending skip");
                var saved=rider.saveWithoutId(new CompoundTag()).getCompound("RootVehicle");
                h.assertTrue(saved.hasUUID("Attach") && saved.getUUID("Attach").equals(coach.getUUID()),"Native player root vehicle identity");
                Entity restored=EntityType.loadEntityRecursive(saved.getCompound("Entity"),level,e->e);
                h.assertTrue(restored instanceof RoaCoachEntity loaded && loaded.matches(rider,trip)
                        && loaded.nextIndex()==1 && !loaded.canSkip() && loaded.getPassengers().size()==1
                        && loaded.getFirstPassenger().getUUID().equals(guide.getUUID()),"Persisted journey, pending intent and original companion survive native decode");
                h.assertTrue(coach.drive(rider,trip,true)==Result.SKIPPED && coach.position().equals(gate) && coach.nextIndex()==2,
                        "Skip lands at the gate rather than completing the last leg");
                h.assertTrue(Math.abs(rider.getYRot()+79)<.01 && Math.abs(coach.getYRot()+90)<.01,
                        "A quarter turn on skip keeps the owner's eleven-degree viewing offset");
                h.assertTrue(rider.getVehicle()==coach && guide.getVehicle()==coach && RoaCoachEntity.find(rider,trip)==coach,
                        "Owner, escort and coach remain the same physical entities");
                h.assertTrue(coach.drive(rider,trip,true)==Result.WAITING && coach.position().equals(gate),"Repeated call cannot execute another leg this tick");
                h.assertTrue(coach.cancel(rider,trip) && !rider.isPassenger() && !guide.isPassenger() && coach.isRemoved(),
                        "One safe dismount retires the vehicle");
                h.assertTrue(!guide.getBoundingBox().intersects(rider.getBoundingBox()) && level.noCollision(rider)
                        && level.noCollision(guide),"Passengers have separate dry landing space");
            } finally {
                coach.discard();
                guide.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="roaCoach", timeoutTicks=200)
    public static void aBlockedNoseWaitsThenRescuesWithoutCrossingSolidTerrain(GameTestHelper h) {
        var level=h.getLevel();
        var start=feet(h,2,7);
        var stop=feet(h,10,7);
        var wall=h.absolutePos(new BlockPos(7,3,7));
        var original=level.getBlockState(wall);
        var rider=new MountedTestPlayer(level,feet(h,1,1));
        var coach=ModContent.ROA_COACH.get().create(level);
        UUID id=UUID.randomUUID();
        class TestDrive implements Runnable {
            int waits;
            boolean rescued;
            boolean closed;
            void close() {
                if (closed) return;
                closed=true;
                level.setBlock(wall,original,2);
                coach.discard();
                rider.close();
            }
            @Override public void run() {
                if (closed) return;
                try {
                    var result=coach.drive(rider,id,true);
                    if (result==Result.WAITING) {
                        waits++;
                        h.assertTrue(coach.getX()<start.x+.01 && rider.getVehicle()==coach,"The nose must wait outside the obstruction");
                    } else if (result==Result.RESCUED) {
                        rescued=true;
                        h.assertTrue(waits>=100 && coach.position().equals(stop) && rider.getVehicle()==coach,
                                "Real obstruction timeout moves the same occupied vehicle to a validated station");
                    } else if (result==Result.ARRIVED) {
                        h.assertTrue(rescued && !rider.isPassenger() && coach.isRemoved() && level.getBlockState(wall).is(Blocks.STONE),
                                "Arrival after rescue neither edits the wall nor leaves a passenger attached");
                        close();
                        h.succeed();
                        return;
                    } else h.fail("Unexpected blocked drive result "+result);
                    h.assertTrue(waits<160 && h.getTick()<180,"Obstruction did not resolve: gameTick="+h.getTick()
                            +" waits="+waits+" rescued="+rescued+" result="+result+" next="+coach.nextIndex()
                            +" coach="+coach.position()+" mounted="+(rider.getVehicle()==coach)
                            +" wall="+level.getBlockState(wall)+" ready="+CoachGround.loaded(level,stop));
                } catch (RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
            }
        }
        var test=new TestDrive();
        if (!coach.begin(rider,id,new Route(List.of(start,stop),1),null)) {
            test.close();
            h.fail("Failed to board the public coach");
        }
        rider.setData(ModAttachments.ROA,RoaProgress.EMPTY.visit().board(new RoaProgress.Ride(id,RoaProgress.Line.TO_ROA)));
        level.setBlock(wall,Blocks.STONE.defaultBlockState(),2);
        h.onEachTick(test);
    }

    @GameTest(template="empty", batch="roaCoach", timeoutTicks=190)
    public static void aRealBendAndSealedDoorsEndSafelyWithoutFalseArrival(GameTestHelper h) {
        var level=h.getLevel();
        var start=feet(h,3,4);
        var bend=feet(h,7,4);
        var stop=feet(h,7,9);
        var rider=new MountedTestPlayer(level,feet(h,1,1));
        var coach=ModContent.ROA_COACH.get().create(level);
        var guide=ModContent.ROA_GHISLAINE.get().create(level);
        guide.setNoAi(true);
        guide.setPos(start);
        UUID trip=UUID.randomUUID();
        class Trip implements Runnable {
            int waiting;
            boolean crossed;
            boolean closed;
            final List<BlockPos> barriers=new java.util.ArrayList<>();

            void close() {
                if (closed) return;
                closed=true;
                for (var cell : barriers) level.setBlock(cell,Blocks.AIR.defaultBlockState(),2);
                coach.discard();
                guide.discard();
                rider.close();
            }

            void blockDoors() {
                for (int z=7;z<=11;z++) {
                    barriers.add(h.absolutePos(new BlockPos(5,3,z)));
                    barriers.add(h.absolutePos(new BlockPos(9,3,z)));
                }
                barriers.add(h.absolutePos(new BlockPos(7,3,6)));
                for (var cell : barriers) level.setBlock(cell,Blocks.STONE.defaultBlockState(),2);
            }

            @Override public void run() {
                if (closed) return;
                try {
                    var previous=coach.position();
                    var result=coach.drive(rider,trip,true);
                    if (result==Result.RIDING) {
                        h.assertTrue(previous.distanceToSqr(coach.position())<=.37*.37 && rider.getVehicle()==coach
                                && guide.getVehicle()==coach,"All movement is ordinary seated travel");
                        if (coach.position().distanceToSqr(bend)<1.0e-6) crossed=true;
                        if (coach.nextIndex()==3) {
                            h.assertTrue(crossed && coach.position().distanceToSqr(stop)<1.0e-6,"The two legs meet at the real bend");
                            blockDoors();
                        }
                    } else if (result==Result.WAITING) {
                        h.assertTrue(!barriers.isEmpty() && ++waiting<=60,"Wait only at the obstructed station");
                    } else {
                        h.assertTrue(result==Result.INTERRUPTED && waiting>0 && coach.isRemoved()
                                && !guide.isPassenger() && !rider.isPassenger() && !guide.getBoundingBox().intersects(rider.getBoundingBox())
                                && level.noCollision(guide) && level.noCollision(rider),
                                "A blocked exit releases both at separate safe positions without granting arrival");
                        close();
                        h.succeed();
                        return;
                    }
                    h.assertTrue(h.getTick()<175,"Stalled bend or dismount: result="+result+" next="+coach.nextIndex()
                            +" waiting="+waiting+" crossed="+crossed+" coach="+coach.position()
                            +" riders="+coach.getPassengers().size());
                } catch (RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
            }
        }
        var run=new Trip();
        if (!level.addFreshEntity(guide) || !coach.begin(rider,trip,new Route(List.of(start,bend,stop),-1),guide)) {
            run.close();
            h.fail("Failed to board the two-leg test coach");
        }
        rider.setData(ModAttachments.ROA,RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(trip,RoaProgress.Line.ESCORT)));
        h.onEachTick(run);
    }

    private RoaCoachGameTests() {}
}
