package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationShelterGameTests {
    @GameTest(template = "graduation_road", batch = "graduationShelterTerrain", skyAccess = true)
    public static void oldTreeGetsASurveyedShelterAndTheRecordedPatchIsRechecked(GameTestHelper test) {
        var world = test.getLevel();
        BlockPos centre = test.absolutePos(new BlockPos(20,2,36)), gate = centre.north(80), root = centre.east(2);
        var student = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"ShelterSurvey"));
        student.moveTo(Vec3.atBottomCenterOf(centre.west(6)));
        var village = GraduationFieldGameTests.village(test,gate);
        var previous = GraduationField.Memory.read(world);
        try {
            GraduationFieldGameTests.meadow(world,centre);
            GraduationFieldGameTests.oak(world,root);
            var old = new CompoundTag();
            old.putInt("format",1);
            old.putUUID("village",village.id);
            old.putLong("field",centre.asLong());
            old.putLong("tree",root.asLong());
            world.getDataStorage().set("jobless_graduation_field",GraduationField.Memory.load(old,world.registryAccess()));
            var search = new GraduationField.Search(gate,List.of(centre));
            var site = search.poll(world,student,village,centre);
            test.assertTrue(site != null && !site.plant() && root.equals(site.root()),"The old oak is reused in situ");
            var shelter = site.shelter();
            long distance = GraduationField.horizontalDistanceSquared(root,shelter.ground());
            test.assertTrue(distance >= 25 && distance <= 64 && shelter.teacherFeet().getY() == shelter.ground().getY()+1
                    && shelter.horseFeet().distSqr(shelter.teacherFeet()) == 4
                    && world.getBlockState(shelter.ground()).is(Blocks.GRASS_BLOCK),"Two separate feet marks share the measured dry floor");
            world.setBlock(shelter.teacherFeet(),Blocks.SHORT_GRASS.defaultBlockState(),2);
            test.assertTrue(GraduationShelterGround.valid(world,site,shelter),"Replaceable grass fits under the dome");

            BlockPos route = BlockPos.containing(site.tetherPose().lerp(Vec3.atBottomCenterOf(shelter.teacherFeet()),.30));
            world.setBlock(route,Blocks.BRICKS.defaultBlockState(),2);
            test.assertTrue(GraduationShelterGround.clear(world,site,shelter) && !GraduationShelterGround.valid(world,site,shelter)
                    && world.getBlockState(route).is(Blocks.BRICKS),"A good destination cannot justify a blocked walk from the knot");
            world.removeBlock(route,false);
            var bystander = test.spawnWithNoFreeWill(EntityType.SHEEP,new BlockPos(2,2,2));
            try {
                bystander.moveTo(Vec3.atBottomCenterOf(shelter.horseFeet()));
                test.assertTrue(GraduationField.tryEstablish(student,village,site,false).waitingForSpace(),
                        "A live occupant delays committing even an existing natural tree");
            } finally {
                bystander.discard();
            }
            var established = GraduationField.tryEstablish(student,village,site,false).site();
            test.assertTrue(established != null && established.shelter().equals(shelter)
                    && world.getBlockState(shelter.teacherFeet()).is(Blocks.SHORT_GRASS),"The established dome has changed no blocks");
            var saved = GraduationField.Memory.read(world).save(new CompoundTag(),world.registryAccess());
            var loaded = GraduationField.Memory.load(saved,world.registryAccess());
            test.assertValueEqual(loaded.shelterGround,shelter.ground(),"The record contains the ground block, including its height");
            world.getDataStorage().set("jobless_graduation_field",loaded);
            var other = centre.south(24);
            GraduationFieldGameTests.meadow(world,other);
            var rebook = new GraduationField.Search(gate,List.of(centre,other));
            var revisit = rebook.poll(world,student,village,centre);
            test.assertTrue(revisit != null && revisit.shelter().equals(shelter),"A new session restores the identical footprint");
            student.moveTo(Vec3.atBottomCenterOf(shelter.teacherFeet()));
            long now = world.getGameTime();
            test.assertTrue(rebook.land(student,village,revisit,now).waitingForSpace()
                    && rebook.land(student,village,revisit,now+61).site() == null,"A student can temporarily occupy the old pad");
            GraduationField.Site vacant = null;
            for (int i = 0; i < 12 && vacant == null; i++) vacant = rebook.poll(world,student,village,other);
            test.assertTrue(vacant != null && vacant.centre().equals(other) && rebook.mayPlant(vacant),
                    "Even a remembered busy tree allows a different bare field to establish its own tree");
            student.moveTo(Vec3.atBottomCenterOf(centre.west(6)));

            BlockPos roof = shelter.ground().offset(2,6,2);
            world.setBlock(roof,Blocks.GLASS.defaultBlockState(),2);
            test.assertTrue(!GraduationShelterGround.clear(world,site,shelter)
                    && GraduationField.tryEstablish(student,village,site,false).site() == null
                    && world.getBlockState(roof).is(Blocks.GLASS),"A high transparent roof over a peripheral column invalidates the site");
            world.removeBlock(roof,false);
            world.setBlock(shelter.ground().offset(2,0,2),Blocks.WATER.defaultBlockState(),2);
            test.assertFalse(GraduationShelterGround.clear(world,site,shelter),"Flooding a corner of the pad vetoes both dry centre marks");
            var replacement = new GraduationField.Search(gate,List.of(centre,other));
            GraduationField.Site next = null;
            for (int i = 0; i < 12 && next == null; i++) next = replacement.poll(world,student,village,other);
            test.assertTrue(next != null && next.centre().equals(other) && world.getBlockState(root).is(Blocks.OAK_LOG),
                    "A changed recorded shelter yields another meadow and leaves the original landmark alone");
            var far = shelter.ground().offset(900000,0,900000);
            var chunk = new ChunkPos(far);
            test.assertTrue(world.getChunkSource().getChunkNow(chunk.x,chunk.z) == null
                    && !GraduationShelterGround.clear(world,site,new GraduationField.Shelter(far,shelter.teacherSide()))
                    && world.getChunkSource().getChunkNow(chunk.x,chunk.z) == null,"A cold patch is never loaded by a clearance check");
        } finally {
            world.getDataStorage().set("jobless_graduation_field",previous);
        }
        test.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationShelterHardPass", skyAccess = true, timeoutTicks = 1600)
    public static void originalPairWalksToShelterAndTutorWalksOut(GameTestHelper test) {
        shelterTrip(test,false,false);
    }

    @GameTest(template = "graduation_road", batch = "graduationShelterEarlyPass", skyAccess = true, timeoutTicks = 1600)
    public static void earlyPassRunsToStudentAndHandsBackTheSameHorse(GameTestHelper test) {
        shelterTrip(test,true,false);
    }

    @GameTest(template = "graduation_road", batch = "graduationShelterDisplaced", skyAccess = true, timeoutTicks = 1600)
    public static void displacedHorseCannotReceiveAFalseShelterReceipt(GameTestHelper test) {
        shelterTrip(test,false,true);
    }

    @GameTest(template="graduation_road", batch="graduationRepeatedHorseRecovery", skyAccess=true, timeoutTicks=1800)
    public static void recoveredTetherMarkRefundsOnlyTheCompletedCorrection(GameTestHelper test) {
        shelterTrip(test,false,false,true);
    }

    private enum Step { PICKUP, TREE, TIE, RECOVER, ENTER, HOLD, EXIT, RETURN }

    @GameTest(template = "graduation_road", batch = "graduationShelterTerrace", skyAccess = true)
    public static void oneStepWalkStillRequiresAFlatDomeAndRoomForTheWholeHorse(GameTestHelper test) {
        var w=test.getLevel();
        BlockPos centre=test.absolutePos(new BlockPos(20,2,36)), root=centre.east(2);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"TerraceSurvey"));
        GraduationFieldGameTests.meadow(w,centre);
        GraduationFieldGameTests.oak(w,root);
        var site=GraduationField.inspect(w,owner,centre,root);
        test.assertTrue(site!=null,"The real tree has safe starting marks");
        var flat=GraduationShelterGround.defaultMark(root,site.face());
        test.assertTrue(GraduationShelterGround.valid(w,site,flat,false),"The unchanged flat footpath is the positive control");
        Direction across=site.face().getClockWise();
        for (int change : new int[]{1,-1}) {
            terrace(w,root,across,change);
            var raised=new GraduationField.Shelter(flat.ground().above(change),flat.teacherSide());
            var before=blocks(w,root);
            test.assertTrue(GraduationShelterGround.clear(w,site,raised) && !GraduationShelterGround.valid(w,site,raised,false)
                            && GraduationShelterGround.valid(w,site,raised,true),
                    "One natural level between the tree and a level dome can be traversed in this direction: "+change);
            test.assertTrue(before.equals(blocks(w,root)),"Surveying the terrain leaves every block in place");
            BlockPos shoulder=site.horse().relative(site.face()).above();
            w.setBlock(shoulder,Blocks.BRICKS.defaultBlockState(),2);
            test.assertTrue(GraduationShelterGround.clear(w,site,raised) && !GraduationShelterGround.valid(w,site,raised,true),
                    "A block beside the horse's centre clips its shoulder and makes the walk unsafe");
            w.removeBlock(shoulder,false);
            BlockPos rim=raised.ground().relative(site.face(),2);
            w.removeBlock(rim,false);
            test.assertFalse(GraduationShelterGround.clear(w,site,raised),"A step in the actual dome floor is still rejected");
            w.setBlock(rim,Blocks.GRASS_BLOCK.defaultBlockState(),2);
        }
        terrace(w,root,across,2);
        var two=new GraduationField.Shelter(flat.ground().above(2),flat.teacherSide());
        test.assertTrue(GraduationShelterGround.clear(w,site,two) && !GraduationShelterGround.valid(w,site,two,true),
                "A level destination two blocks above the tree exceeds the whole-walk limit");
        test.succeed();
    }

    private static void terrace(ServerLevel w,BlockPos root,Direction across,int height) {
        for (int x=-10;x<=10;x++) for (int z=-10;z<=10;z++) {
            if (x*across.getStepX()+z*across.getStepZ()<3) continue;
            for (int y=-2;y<=1;y++) w.setBlock(root.offset(x,y,z),
                    (y<height-1 ? Blocks.DIRT : y==height-1 ? Blocks.GRASS_BLOCK : Blocks.AIR).defaultBlockState(),2);
        }
    }

    private static java.util.Map<BlockPos,BlockState> blocks(ServerLevel w,BlockPos root) {
        var result=new java.util.HashMap<BlockPos,BlockState>();
        for (BlockPos p:BlockPos.betweenClosed(root.offset(-10,-2,-10),root.offset(10,5,10)))
            result.put(p.immutable(),w.getBlockState(p));
        return result;
    }

    private static void shelterTrip(GameTestHelper test, boolean clever, boolean displace) {
        shelterTrip(test,clever,displace,false);
    }

    private static void shelterTrip(GameTestHelper test, boolean clever, boolean displace, boolean repeatRecovery) {
        var f = new ExcursionTestVillage(test);
        try {
            f.install();
            var student = f.player("ShelterStudent");
            BlockPos centre = f.gate.south(13), root = centre.east(2);
            GraduationFieldGameTests.meadow(f.world,centre);
            GraduationFieldGameTests.oak(f.world,root);
            var site = GraduationField.inspect(f.world,student,centre,root);
            test.assertTrue(site != null,"A loaded open field has two real marks for the pair");
            var shelter = site.shelter();
            Vec3 tutorMark = Vec3.atBottomCenterOf(shelter.teacherFeet()), horseMark = Vec3.atBottomCenterOf(shelter.horseFeet());
            var originalGround=blocks(f.world,root);
            UUID id = UUID.randomUUID();
            test.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse)
                    && ExcursionTravel.enterShelter(f.world,id,site) == ExcursionTravel.Motion.BLOCKED,
                    "The original pair must first pick up and tie the horse at the actual landmark");
            class Visit implements Runnable {
                Step step = Step.PICKUP;
                Vec3 lastTutor = f.teacher.position(), lastHorse = f.horse.position();
                boolean ledToShelter;
                int held, pushes, recoveries;
                void returning() {
                    ExcursionTravel.beginReturn(f.world,id);
                    test.assertTrue(ExcursionTravel.returning(f.world) && id.equals(ExcursionTravel.sessionId(f.world)),
                            "The existing village-return obligation still owns this session");
                    step = Step.RETURN;
                }

                @Override public void run() {
                    if (f.closed) return;
                    try {
                        if (step.ordinal() >= Step.ENTER.ordinal()) {
                            test.assertTrue(f.teacher.position().distanceToSqr(lastTutor) < 1.5 && f.horse.position().distanceToSqr(lastHorse) < 1.5,
                                    "Each new shelter/exit/return footstep is a real short displacement");
                        }
                        lastTutor = f.teacher.position(); lastHorse = f.horse.position();
                        ExcursionTravel.Motion motion = ExcursionTravel.Motion.MOVING;
                        switch (step) {
                            case PICKUP -> {
                                motion = ExcursionTravel.pickup(f.world,id);
                                if (motion == ExcursionTravel.Motion.ARRIVED) step = Step.TREE;
                            }
                            case TREE -> {
                                motion = ExcursionTravel.walk(f.world,id,site.approach(),site.horse());
                                if (motion == ExcursionTravel.Motion.ARRIVED) step = Step.TIE;
                            }
                            case TIE -> {
                                motion = ExcursionTravel.stageTether(f.world,id,site);
                                if (motion != ExcursionTravel.Motion.ARRIVED) break;
                                test.assertTrue(f.horse.leaderId() < 0,"The horse really went from the tutor to the tree");
                                BlockPos obstruction = shelter.ground().above(2);
                                f.world.setBlock(obstruction,Blocks.GLASS.defaultBlockState(),2);
                                test.assertTrue(ExcursionTravel.enterShelter(f.world,id,site) == ExcursionTravel.Motion.BLOCKED
                                        && f.world.getBlockState(obstruction).is(Blocks.GLASS)
                                        && f.horse.leaderId() < 0,"Ingress checks today's dome before releasing the tree rope");
                                f.world.removeBlock(obstruction,false);
                                step = repeatRecovery ? Step.RECOVER : Step.ENTER;
                            }
                            case RECOVER -> {
                                Vec3 tether = Vec3.atBottomCenterOf(site.horse());
                                if (pushes < 45) {
                                    f.horse.moveTo(tether.add(Vec3.atLowerCornerOf(site.face().getNormal()).scale(.7)));
                                    f.horse.setDeltaMovement(Vec3.ZERO);
                                    f.horse.setOnGround(true);
                                    test.assertTrue(ExcursionFeet.standing(f.horse), "Each push begins a real, supported correction");
                                    pushes++;
                                }
                                motion = ExcursionTravel.holdTether(f.world,id,site);
                                if (pushes == 45 && motion == ExcursionTravel.Motion.ARRIVED) {
                                    test.assertTrue(f.horse.position().distanceTo(tether)<=.14, "The original horse reached its knot unaided");
                                    if (++recoveries == 5) {
                                        f.close();
                                        test.succeed();
                                        return;
                                    }
                                    pushes = 0;
                                }
                            }
                            case ENTER -> {
                                motion = ExcursionTravel.enterShelter(f.world,id,site);
                                ledToShelter |= f.horse.leaderId() == f.teacher.getId()
                                        && f.horse.position().distanceToSqr(Vec3.atBottomCenterOf(site.horse())) > 1;
                                if (motion != ExcursionTravel.Motion.ARRIVED) break;
                                test.assertTrue(ledToShelter && f.horse.leaderId() < 0 && f.teacher.position().distanceTo(tutorMark) <= .16
                                        && f.horse.position().distanceTo(horseMark) <= .16,"Both originals walked and settled inside; the horse is untied");
                                step = Step.HOLD;
                            }
                            case HOLD -> {
                                motion = ExcursionTravel.holdShelter(f.world,id,site);
                                if (motion != ExcursionTravel.Motion.ARRIVED || ++held < 8) break;
                                if (displace) {
                                    // Inject an outside push as a negative control. The director must leave the animal there.
                                    lastHorse = f.horse.position().add(0,0,4);
                                    f.horse.moveTo(lastHorse);
                                    f.horse.setOnGround(true);
                                    test.assertTrue(ExcursionTravel.holdShelter(f.world,id,site) == ExcursionTravel.Motion.BLOCKED
                                            && f.horse.position().equals(lastHorse),"Displacement never snaps the horse back into a visual dome");
                                    returning();
                                } else {
                                    student.moveTo(Vec3.atBottomCenterOf(shelter.ground().above().relative(shelter.teacherSide(),10)));
                                    step = Step.EXIT;
                                }
                            }
                            case EXIT -> {
                                motion = ExcursionTravel.exitShelter(f.world,id,site,student,clever);
                                test.assertTrue(f.horse.position().distanceTo(horseMark) < .2 && f.horse.leaderId() < 0,
                                        "The horse stays parked while its tutor walks");
                                if (motion != ExcursionTravel.Motion.ARRIVED) break;
                                var fromCentre = f.teacher.position().subtract(Vec3.atBottomCenterOf(shelter.ground().above()));
                                test.assertTrue(fromCentre.horizontalDistanceSqr() > 9
                                        && (!clever || f.teacher.distanceToSqr(student) <= 9),
                                        "The tutor crossed the real rim and the early-pass tutor reached the student");
                                returning();
                            }
                            case RETURN -> {
                                if (f.horse.position().distanceToSqr(horseMark) <= 2 && !displace) break;
                                for (var entry : originalGround.entrySet()) {
                                    var after=f.world.getBlockState(entry.getKey());
                                    if (!after.equals(entry.getValue())) test.fail("Shelter visit changed "+entry.getKey()
                                            +" from "+entry.getValue()+" to "+after);
                                }
                                test.assertTrue(f.world.getEntity(f.teacher.getUUID()) == f.teacher && f.world.getEntity(f.horse.getUUID()) == f.horse
                                        && ExcursionTravelData.existing(f.world).trail.stream().anyMatch(p ->
                                                p.horse().distSqr(shelter.horseFeet()) <= 2),
                                        "The return receives the original living entities and their walked shelter trail");
                                f.close(); test.succeed(); return;
                            }
                        }
                        test.assertTrue(motion != ExcursionTravel.Motion.BLOCKED,"Reachable flat shelter fixture stopped during " + step);
                    } catch (RuntimeException | Error failure) { f.close(); throw failure; }
                }
            }
            var visit = new Visit();
            test.onEachTick(visit);
            test.runAfterDelay(1570,() -> {
                if (!f.closed) {
                    String at = visit.step + " tutor=" + f.teacher.position() + " horse=" + f.horse.position() + " target=" + shelter;
                    f.close(); test.fail("The original shelter pair did not finish " + at);
                }
            });
        } catch (RuntimeException | Error failure) { f.close(); throw failure; }
    }

    private GraduationShelterGameTests() {}
}
