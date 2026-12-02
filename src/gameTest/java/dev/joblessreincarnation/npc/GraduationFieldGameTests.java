package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.BuriedTreasurePieces;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationFieldGameTests {
    @GameTest(template = "empty")
    public static void fieldBoundaryAndAbsoluteDusk(GameTestHelper h) {
        BlockPos exit = new BlockPos(-300, 70, -900);
        var original = new GraduationField.Rules(GraduationField.Arc.SOUTH_CONE,200,false,0);
        h.assertFalse(
                GraduationField.inBand(exit, exit.south(79)),
                "A field before 80 blocks is inside the exclusion zone");
        h.assertTrue(
                GraduationField.inBand(exit, exit.south(80))
                        && GraduationField.inBand(exit, exit.south(200)),
                "Both edges of the southern search band are included");
        h.assertFalse(
                GraduationField.inBand(exit, exit.south(201),original)
                        || GraduationField.inBand(exit, exit.north(100),original),
                "The original production band ended at 200 and excluded the northern side");
        var all = new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0);
        h.assertTrue(GraduationField.inBand(exit,exit.east(300),all) && GraduationField.inBand(exit,exit.north(100),all)
                        && !GraduationField.inBand(exit,exit.east(301),all)
                        && !GraduationField.inBand(exit,exit.west(79),all),
                "The larger band uses the same horizontal minimum and inclusive outer radius on every bearing");
        h.assertTrue(
                GraduationExcursion.beforeDusk(4, 4 * 24000L + 11999), "Last arrival before dusk");
        h.assertFalse(
                GraduationExcursion.beforeDusk(4, 4 * 24000L + 12000)
                        || GraduationExcursion.beforeDusk(4, 5 * 24000L + 500)
                        || GraduationExcursion.beforeDusk(4, 3 * 24000L + 11999),
                "Dusk, skipped days and a clock rolled back to another day cannot begin a"
                        + " demonstration");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldVillageBoundary", skyAccess = true)
    public static void northThroughTheVillageIsNotAFieldOrAScoutShortcut(GameTestHelper h) {
        var world=h.getLevel();
        var gate=h.absolutePos(new BlockPos(20,2,36));
        var plan=village(h,gate);
        var owner=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"VillageBoundary"));
        var all=new GraduationField.Rules(GraduationField.Arc.ALL,300,true,4);
        h.assertTrue(GraduationField.survey(world,owner,plan,gate.north(80),all).finding()==GraduationField.Finding.VILLAGE
                        && GraduationField.survey(world,owner,plan,gate.east(100),all).finding()==GraduationField.Finding.VILLAGE,
                "Both a site inside (88,95) and an outside centre whose ten-block footprint overlaps the saved village are excluded");
        var route=new MeadowScoutRoute(gate);
        var target=gate.north(230);
        h.assertTrue(route.surveyHeading(gate.east(24).north(2),target).equals(target)
                        && route.surveyHeading(gate.west(32).south(16),target).equals(gate.atY(0)),
                "A lateral lane already inside the village continues north; a separate southern apron can rejoin the known entrance");
        var from=route.toward(gate,target);
        h.assertTrue(route.outside(from) && from.getZ()>gate.getZ() && route.scoutLeg(gate,from),
                "The existing south gate is used even for a northern field");
        int corners=0;
        while (!from.equals(target) && corners++<4) {
            var waypoint=route.toward(from,target);
            h.assertTrue(route.open(from,waypoint) && !waypoint.equals(from),"The party can follow this leg clear of the village footprint");
            from=waypoint;
        }
        h.assertTrue(from.equals(target) && corners>=2,"The northern approach reaches the far side by the perimeter");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationPrivateScoutLandmark", skyAccess = true)
    public static void blindSurveySkirtsSavedPrivatePlotsAndKeepsThePublicRoad(GameTestHelper h) {
        var w=h.getLevel(); var gate=h.absolutePos(new BlockPos(20,2,34)); var plan=village(h,gate);
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var home=layout.byKey.get("greyrat_home").rect(); var square=layout.byKey.get("village_square").rect();
        h.assertTrue(plan.hasPart("greyrat_home") && plan.hasPart("village_square"),"Use the saved V01 house and public square");
        int homeX=plan.originX+(home.x0()+home.x1())/2, homeZ=plan.originZ+(home.z0()+home.z1())/2;
        var inside=new BlockPos(homeX,gate.getY(),homeZ); var from=inside.south(48); var north=gate.north(300);
        var route=new MeadowScoutRoute(gate); route.mapLandmarks(plan,layout);
        h.assertTrue(home.contains(from.getX()-plan.originX,from.getZ()-48-plan.originZ),
                "The old 48-block geographic projection points into a real private building");
        var first=route.surveyLandmark(from,north,p->true);
        h.assertTrue(first!=null && Math.abs(first.getX()-homeX)>(home.x1()-home.x0())/2
                        && GraduationField.horizontalDistanceSquared(from,first)<=48*48
                        && first.equals(route.surveyLandmark(from.north(),north,p->true)),
                "Follow an actual bounded lateral waypoint until its shoulder is reached");
        h.assertTrue(route.tryOtherShoulder(from,north),"One failed shoulder can release the other side");
        var other=route.surveyLandmark(from,north,p->true);
        h.assertTrue(other!=null && (long)(first.getX()-homeX)*(other.getX()-homeX)<0 && !route.tryOtherShoulder(from,north)
                        && route.surveyLandmark(from,north,p->true)==null,
                "Two distinct sides are possible; exhausting both cannot send the party into the house");

        var data=new ExcursionTravelData();
        var door=new BlockPos(homeX,gate.getY(),plan.originZ+home.z1()+4);
        var privateFoot=door.north(8); data.yardRoad.add(privateFoot);
        h.assertTrue(!route.roadSteps(layout,door,north,data,true).contains(privateFoot) && route.roadSteps(layout,door,north,data,false).contains(privateFoot),
                "A tutor-only historic footstep does not turn a private yard into the pair's geographical landmark");
        var paving=new BlockPos(gate.getX(),gate.getY(),plan.originZ+square.z1()-1);
        data.yardRoad.add(paving);
        h.assertTrue(layout.road(paving.getX()-plan.originX,paving.getZ()-plan.originZ)
                        && north.equals(route.surveyLandmark(paving.south(48),north,p->true))
                        && route.roadSteps(layout,paving.south(10),north,data,true).contains(paving),
                "The actual public road across the square remains available for the original pair's normal collision checks");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldRotate", skyAccess = true, timeoutTicks = 300)
    public static void oneFailedBearingRotatesAndKeepsAnotherWayOut(GameTestHelper h) {
        var w=h.getLevel();
        var guide=h.absolutePos(new BlockPos(20,2,38));
        var gate=guide.north(96);
        var rules=new GraduationField.Rules(GraduationField.Arc.ALL,200,false,0);
        var edge=gate.east(96);
        var plan=village(h,gate);
        var student=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"BearingWitness"));
        h.assertTrue(GraduationField.survey(w,student,plan,edge,rules).finding()==GraduationField.Finding.VILLAGE,
                "One block past the eastern village boundary still overlaps the reserved ten-block field footprint");
        var search=new GraduationField.Search(gate,List.of(gate.south(96),edge,gate.east(120)),rules);
        meadow(w,guide.south(10)); meadow(w,guide.east(8));
        long now=w.getGameTime();
        for (int i=0;i<3;i++) {
            var step=search.scoutStep(w,guide,now+i);
            h.assertTrue(step!=null && step.getZ()>guide.getZ(),"Distinct issued southern legs precede the change of direction");
            search.scoutBlocked(w,guide,step,now+i);
            search.scoutBlocked(w,guide,step,now+i); // The same issued receipt cannot count twice.
            if(i<2) h.assertTrue(search.direction(guide).getX()==gate.getX()
                            && search.direction(guide).getZ()>guide.getZ(),
                    "A single bad leg does not discard the remaining native southern alternatives");
        }
        var east=search.direction(guide);
        h.assertTrue(!search.exhausted() && east.getX()>guide.getX(),"Three distinct blocked legs finish the southern bearing only");
        h.onEachTick(()->{
            var side=search.scoutStep(w,guide,w.getGameTime());
            if (side!=null) {
                h.assertTrue(side.getX()>guide.getX(),"The next reachable short leg advances east");
                h.succeed();
            }
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationRepeatedNativeLeg", skyAccess = true)
    public static void reissuedBlockedLegsAtOnePositionHaveAFiniteBudget(GameTestHelper h) {
        var w=h.getLevel(); BlockPos guide=h.absolutePos(new BlockPos(20,2,38)), gate=guide.north(96);
        var search=new GraduationField.Search(gate,List.of(gate.south(96),gate.east(120)),
                new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0));
        meadow(w,guide.south(12));
        long now=w.getGameTime();
        var first=search.scoutStep(w,guide,now);
        h.assertTrue(first!=null,"The dry southern waypoint is actually issued");
        search.scoutBlocked(w,guide,first,now);
        search.scoutBlocked(w,guide,first,now+601);
        h.assertTrue(search.direction(guide).getX()==gate.getX(),"A stale report or elapsed planning time alone cannot rotate the guide");
        var again=search.scoutStep(w,guide,now+601);
        h.assertTrue(first.equals(again),"After the local avoidance expires, this is the same reissued physical leg");
        search.scoutBlocked(w,guide,again,now+601);
        h.assertTrue(!search.exhausted() && search.direction(guide).getX()>guide.getX(),
                "A second measured failure at the unchanged position after a long interval releases this bearing");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationSharedScoutEntrance", skyAccess = true)
    public static void changingBearingDoesNotReissueTheSameBlockedPhysicalEntrance(GameTestHelper h) {
        var w=h.getLevel(); var gate=h.absolutePos(new BlockPos(20,2,34)); meadow(w,gate.south(12));
        var search=new GraduationField.Search(gate,List.of(gate.south(96),gate.north(240)));
        var stopped=new java.util.LinkedHashSet<BlockPos>();
        long now=w.getGameTime();
        for(int i=0;i<3;i++) {
            var leg=search.scoutStep(w,gate,now+i);
            h.assertTrue(leg!=null && stopped.add(leg),"The first entrance supplies three different loaded walking attempts");
            search.scoutBlocked(w,gate,leg,now+i);
        }
        // Without a live pair's village route the north and south bearings share the same first fan.
        var alternative=search.scoutStep(w,gate,now+800);
        h.assertTrue(!search.exhausted() && alternative!=null && !stopped.contains(alternative),
                "Time and a new compass label do not cause the same stationary opening to be counted again");
        search.scoutStep(w,gate.south(5),now+801);
        h.assertTrue(stopped.contains(search.scoutStep(w,gate,now+802)),
                "Actual displacement releases local route evidence without permanently blacklisting those feet");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationStationaryFieldChange", skyAccess = true, timeoutTicks = 2200)
    public static void realBlockedFirstLegSurvivesChangingMeasuredFieldsAtTheSameFeet(GameTestHelper h) {
        var w=h.getLevel(); var feet=h.absolutePos(new BlockPos(20,2,34)); var gate=feet.north(70);
        var a=feet.south(26); var b=feet.south(54); var c=feet.south(78);
        var plan=village(h,gate); var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"SharedFirstLeg"));
        meadow(w,feet); meadow(w,feet.south(13)); meadow(w,a); meadow(w,b); meadow(w,c);
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0 || z!=0) for(int y=0;y<4;y++)
            w.setBlock(feet.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        var search=new GraduationField.Search(gate,List.of(a,b,c)); var walker=new ExcursionWalker();
        var tutor=ModContent.ROXY_TUTOR.get().create(w); h.assertTrue(tutor!=null,"Create a real native walker");
        tutor.moveTo(Vec3.atBottomCenterOf(feet)); tutor.setOnGround(true);
        h.assertTrue(w.addFreshEntity(tutor),"The tutor stands inside the real four-block enclosure"); tutor.claimExcursionMovement();
        class Probe implements Runnable {
            final java.util.LinkedHashSet<BlockPos> stopped=new java.util.LinkedHashSet<>();
            BlockPos leg; boolean second,done; long lastFailure;
            void close(){done=true;tutor.releaseExcursionMovement();tutor.discard();}
            public void run(){
                if(done) return;
                try {
                    var at=tutor.blockPosition(); long now=w.getGameTime();
                    h.assertTrue(at.equals(feet) && search.poll(w,owner,plan,at)==null,
                            "An unchanged seventy-block origin cannot hand a field over to the final approach");
                    var site=search.steeringSite(); if(site==null) return;
                    if(second && now<lastFailure+600) return;
                    if(leg==null) leg=search.scoutStep(w,at,now);
                    if(leg==null) return;
                    if(site.centre().equals(a)){
                        var motion=walker.move(tutor,leg,null);
                        h.assertFalse(motion==ExcursionTravel.Motion.ARRIVED,"The tutor cannot cross the four-block wall");
                        if(motion==ExcursionTravel.Motion.BLOCKED){
                            h.assertTrue(stopped.add(leg),"A distinct issued leg physically failed on A");
                            search.scoutBlocked(w,at,leg,now); leg=null; lastFailure=now;
                        }
                    } else if(!second){
                        h.assertTrue(site.centre().equals(b) && stopped.size()==3 && now-lastFailure<600 && !stopped.contains(leg),
                                "Changing to B from the same feet reissued a measured blocked leg: "+leg+" among "+stopped);
                        search.deferRoute(site,at); leg=null; second=true;
                    } else {
                        h.assertTrue(site.centre().equals(c) && leg.equals(stopped.getFirst()),
                                "After the 600-tick lifetime the original direct leg can be tested again from the same position");
                        close();h.succeed();
                    }
                }catch(RuntimeException|Error e){close();throw e;}
            }
        }
        var probe=new Probe();h.onEachTick(probe);
        h.runAfterDelay(2160,()->{if(!probe.done){var detail="blocked="+probe.stopped+", leg="+probe.leg+", second="+probe.second;
            probe.close();h.fail("No stationary-field control result: "+detail);}});
    }

    @GameTest(template="graduation_road",batch="graduationInFlightFieldChange",skyAccess=true,timeoutTicks=1500)
    public static void lateBlockedWalkKeepsItsPhysicalReceiptButNotTheNewFieldsFailureCount(GameTestHelper h) {
        var w=h.getLevel(); var feet=h.absolutePos(new BlockPos(20,2,34)); var gate=feet.north(70);
        var a=feet.south(86); var b=feet.south(26); var plan=village(h,gate);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"InFlightWalk"));
        meadow(w,feet); meadow(w,feet.south(12)); meadow(w,b); meadow(w,a);
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0 || z!=0)
            for(int y=0;y<4;y++) w.setBlock(feet.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        var chunk=w.getChunkAt(b); var previous=new HashMap<>(chunk.getAllReferences());
        var missing=new HashMap<>(previous); var remote=new ChunkPos(b.offset(900000,0,900000));
        var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        missing.put(structure,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{remote.toLong()}));
        var search=new GraduationField.Search(gate,List.of(a,b)); var walker=new ExcursionWalker();
        var tutor=ModContent.ROXY_TUTOR.get().create(w);
        h.assertTrue(tutor!=null,"The enclosure has a real native walker");
        tutor.moveTo(Vec3.atBottomCenterOf(feet)); tutor.setOnGround(true);
        h.assertTrue(w.addFreshEntity(tutor),"The tutor starts at seventy blocks"); tutor.claimExcursionMovement();
        chunk.setAllReferences(missing);
        class Probe implements Runnable {
            BlockPos leg,firstLeg; boolean released,oldReceipt,done; int bFailures;
            void close(){done=true; chunk.setAllReferences(previous); tutor.releaseExcursionMovement(); tutor.discard();}
            public void run() {
                if(done) return;
                try {
                    var at=tutor.blockPosition(); long now=w.getGameTime();
                    // The director polls first and keeps servicing the outstanding step while it has no final site.
                    h.assertTrue(at.equals(feet) && search.poll(w,owner,plan,at)==null,"The moving survey has not handed a field over");
                    var selected=search.steeringSite();
                    if(leg==null) {
                        if(selected==null && firstLeg==null) return;
                        h.assertTrue(selected!=null && selected.centre().equals(oldReceipt ? b : a),
                                "A must issue the first walk; B must retain its full allowance of independent legs");
                        leg=search.scoutStep(w,at,now);
                        if(leg==null) return;
                        if(firstLeg==null) firstLeg=leg;
                        else {
                            h.assertFalse(leg.equals(firstLeg),"B reissued A's late, physically blocked foot from the same position: "+leg);
                            if(bFailures==2){close(); h.succeed(); return;}
                        }
                    }
                    var motion=walker.move(tutor,leg,null);
                    h.assertFalse(motion==ExcursionTravel.Motion.ARRIVED,"The tutor cannot cross the enclosure");
                    if(motion==ExcursionTravel.Motion.BLOCKED) {
                        h.assertTrue(selected!=null && selected.centre().equals(b),"This tick's poll already selected the nearer B before the native receipt");
                        search.scoutBlocked(w,at,leg,now);
                        if(oldReceipt) bFailures++; else oldReceipt=true;
                        leg=null;
                    } else if(!released && motion==ExcursionTravel.Motion.MOVING) {
                        // Only now can the formal survey discover B. A's actual walk remains in flight.
                        chunk.setAllReferences(previous); released=true;
                    }
                } catch(RuntimeException|Error e){close(); throw e;}
            }
        }
        var probe=new Probe(); h.onEachTick(probe);
        h.runAfterDelay(1450,()->{if(!probe.done){probe.close();h.fail("Late walk timed out: A="+probe.firstLeg+", B failures="+probe.bFailures);}});
    }

    @GameTest(template = "graduation_road", batch = "graduationStepWitnessRecovery", skyAccess = true)
    public static void clearedFootmarkOrChangedStanceCanReopenALegBeforeItsTimer(GameTestHelper h) {
        var w=h.getLevel(); var at=h.absolutePos(new BlockPos(20,2,36)); var gate=at.north(70);
        meadow(w,at.south(12));
        var search=new GraduationField.Search(gate,List.of(gate.south(96),gate.east(120))); long now=w.getGameTime();
        var step=search.scoutStep(w,at,now);
        h.assertTrue(step!=null && step.equals(search.scoutStep(w,at,now+1)),"Polling without a BLOCKED receipt never blacklists a mark");
        var pig=EntityType.PIG.create(w); pig.setNoAi(true); pig.moveTo(Vec3.atBottomCenterOf(step));
        h.assertTrue(w.addFreshEntity(pig),"A living body actually occupies the issued footmark");
        try {
            search.scoutBlocked(w,at,step,now+2);
            h.assertFalse(step.equals(search.scoutStep(w,at,now+3)),"The body and the stationary receipt remain on the original mark");
        } finally {pig.discard();}
        h.assertTrue(step.equals(search.scoutStep(w,at,now+25)),"The observed body actually left, allowing a fresh check before timeout");
        w.setBlock(step,Blocks.STONE.defaultBlockState(),2);
        search.scoutBlocked(w,at,step,now+26);
        w.setBlock(step,Blocks.AIR.defaultBlockState(),2);
        h.assertTrue(step.equals(search.scoutStep(w,at,now+49)),"A genuine blocked standing box cleared at the same coordinates");
        search.scoutBlocked(w,at,step,now+50);
        h.assertFalse(step.equals(search.scoutStep(w,at,now+51)),"The new unchanged receipt is retained");
        search.scoutStep(w,at.east(5),now+52);
        h.assertTrue(step.equals(search.scoutStep(w,at,now+53)),"A materially different physical stance releases its old local receipt");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldUnknownStart", skyAccess = true, timeoutTicks = 160)
    public static void missingStructureOriginCanBeRecheckedOnTheSameTrip(GameTestHelper h) {
        var w=h.getLevel();
        var field=h.absolutePos(new BlockPos(20,2,36));
        var gate=field.north(80);
        var plan=village(h,gate);
        var student=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"UnknownOrigin"));
        meadow(w,field);
        var local=w.getChunkAt(field);
        var remote=new ChunkPos(field.offset(900000,0,900000));
        var previous=new HashMap<>(local.getAllReferences());
        var decorated=new HashMap<>(previous);
        var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        decorated.put(structure,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{remote.toLong()}));
        var search=new GraduationField.Search(gate,List.of(field));
        local.setAllReferences(decorated);
        try {
            h.assertTrue(GraduationField.survey(w,student,plan,field,GraduationField.RULES).finding()==GraduationField.Finding.UNKNOWN
                            && search.poll(w,student,plan,field)==null && !search.waitingForTerrain()
                            && !search.exhausted() && w.getChunkSource().getChunkNow(remote.x,remote.z)==null,
                    "A missing distant structure is inconclusive. Its cold origin does not issue a scout cue for a loaded local leg");
        } finally { local.setAllReferences(previous); }
        h.runAfterDelay(41,()->{
            h.assertTrue(search.poll(w,student,plan,field)!=null && w.getChunkSource().getChunkNow(remote.x,remote.z)==null,
                    "Once the local reference resolves, this same search can accept the previously unknown meadow");
            h.succeed();
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldLastFrontier", skyAccess = true, timeoutTicks = 700)
    public static void lastBearingGivesASideUnknownOneBoundedLook(GameTestHelper h) {
        var w=h.getLevel(); BlockPos guide=h.absolutePos(new BlockPos(15,2,50)), gate=guide.north(300);
        var field=guide.east(12).north(12);
        var plan=village(h,gate); var p=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"FinalFrontier"));
        var rules=new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0);
        var villageOnly=gate.north(96); var search=new GraduationField.Search(gate,List.of(villageOnly,field),rules);
        meadow(w,field);
        var chunk=w.getChunkAt(field); var remote=new ChunkPos(field.offset(900000,0,900000));
        var old=new HashMap<>(chunk.getAllReferences());
        var refs=new HashMap<>(old);
        var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        refs.put(structure,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{remote.toLong()}));
        var memory=GraduationField.Memory.read(w); w.getDataStorage().set("jobless_graduation_field",null);
        chunk.setAllReferences(refs);
        class LastLook implements Runnable {
            int tick; boolean closed;
            void close() { closed=true; chunk.setAllReferences(old); w.getDataStorage().set("jobless_graduation_field",memory); }
            public void run() {
                if (closed) return;
                try {
                    tick++;
                    var selected=search.poll(w,p,plan,guide);
                    if (tick==1) {
                        h.assertTrue(GraduationField.survey(w,p,plan,villageOnly,rules).finding()==GraduationField.Finding.VILLAGE
                                        && selected==null && !search.exhausted() && !search.waitingForTerrain()
                                        && search.direction(guide).atY(0).equals(field.atY(0)),
                                "On its last measuring bearing the field guide points to the real side unknown, not the village or her own position");
                    }
                    if(search.exhausted()) {
                        h.assertTrue(tick>60 && tick<620 && w.getChunkSource().getChunkNow(remote.x,remote.z)==null
                                        && GraduationField.Memory.read(w)==null && !search.waitingForTerrain(),
                                "A stationary last attempt ends this trip without filing the cold site as bad or creating a chunk");
                        close();h.succeed();return;
                    }
                    search.scoutStep(w,guide,w.getGameTime()); // An active but physically stationary witness.
                } catch (RuntimeException|Error e) { close();throw e; }
            }
        }
        var look=new LastLook(); h.onEachTick(look);
        h.runAfterDelay(650,()->{if(!look.closed){look.close();h.fail("A cold last frontier stranded the guide");}});
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldFringe", skyAccess = true)
    public static void limitedSceneryIsConfinedToTheOuterRing(GameTestHelper h) {
        var w=h.getLevel(); var field=h.absolutePos(new BlockPos(20,2,36)); var plan=village(h,field.north(80));
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"FringeSurvey"));
        var strict=new GraduationField.Rules(GraduationField.Arc.ALL,200,true,0);
        var relaxed=new GraduationField.Rules(GraduationField.Arc.ALL,200,true,4);
        meadow(w,field); oak(w,field.east(2));
        for (int dz=-2;dz<2;dz++) w.setBlock(field.offset(-9,-1,dz),Blocks.GRAVEL.defaultBlockState(),2);
        h.assertTrue(GraduationField.survey(w,owner,plan,field,strict).finding()==GraduationField.Finding.GROUND
                        && GraduationField.survey(w,owner,plan,field,relaxed).site()!=null,
                "Four peripheral natural columns are available only in the measured fringe profile");
        w.setBlock(field.offset(-9,-1,2),Blocks.STONE.defaultBlockState(),2);
        h.assertTrue(GraduationField.survey(w,owner,plan,field,relaxed).finding()==GraduationField.Finding.GROUND,
                "The fifth exception exceeds the budget");
        w.setBlock(field.offset(-9,-1,2),Blocks.GRASS_BLOCK.defaultBlockState(),2);
        w.setBlock(field.below(),Blocks.GRAVEL.defaultBlockState(),2);
        h.assertTrue(GraduationField.survey(w,owner,plan,field,relaxed).finding()==GraduationField.Finding.GROUND,
                "The same material in the centre is always refused");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldOffsetTree", skyAccess = true, timeoutTicks = 210)
    public static void anOffGridNaturalTreeGetsABoundedFreshInspection(GameTestHelper h) {
        var w=h.getLevel(); BlockPos tile=h.absolutePos(new BlockPos(18,2,36)), gate=tile.north(96);
        var plan=village(h,gate); var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"OffsetTree"));
        var rules=new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0);
        BlockPos root=tile.east().north(), offset=root.east(6).south(6);
        meadow(w,tile); meadow(w,offset); oak(w,root);
        for (int dx : new int[]{-6,6}) for (int dz : new int[]{-6,6}) {
            if (dx!=6 || dz!=6) w.setBlock(root.offset(dx,-1,dz),Blocks.FARMLAND.defaultBlockState(),2);
        }
        BlockPos cultivated=tile.west(8).below();
        w.setBlock(cultivated,Blocks.FARMLAND.defaultBlockState(),2);
        owner.moveTo(Vec3.atBottomCenterOf(tile.west(6)));
        var hints=GraduationField.refinements(w,plan,tile,rules);
        h.assertTrue(GraduationField.survey(w,owner,plan,tile,rules).site()==null && hints.size()==1
                        && hints.contains(offset.atY(0)) && GraduationField.survey(w,owner,plan,offset,rules).site()!=null,
                "A coarse centre fails, but an offset from its single natural trunk passes the unmodified full survey");
        var search=new GraduationField.Search(gate,List.of(tile),rules);
        var memory=GraduationField.Memory.read(w);
        var chunk=w.getChunkAt(offset); var refs=new HashMap<>(chunk.getAllReferences());
        var cold=new ChunkPos(offset.offset(900000,0,900000));
        var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        var unresolved=new HashMap<>(refs);
        unresolved.put(structure,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{cold.toLong()}));
        w.getDataStorage().set("jobless_graduation_field",null);
        h.assertTrue(search.poll(w,owner,plan,tile)==null,"Discovering the tree cannot also approve a different centre in the same call");
        class Visit implements Runnable {
            GraduationField.Site first; long blockedAt; boolean restored,done;
            void close() { done=true; chunk.setAllReferences(refs); w.getDataStorage().set("jobless_graduation_field",memory); }
            public void run() {
                if (done) return;
                long now=w.getGameTime();
                try {
                    var site=search.poll(w,owner,plan,tile);
                    if (first==null) {
                        if (site==null) return;
                        first=site; blockedAt=now;
                        h.assertTrue(!site.plant() && root.equals(site.root()) && hints.contains(site.centre().atY(0)),
                                "A later physical search tick selects the genuinely valid offset");
                        chunk.setAllReferences(unresolved);
                        h.assertTrue(search.land(owner,plan,first,now).missingTerrain() && GraduationField.Memory.read(w)==null,
                                "A structure origin disappeared at the landing; no site or tree was committed");
                    } else if (!restored) {
                        h.assertTrue(site==null && !search.exhausted() && w.getChunkSource().getChunkNow(cold.x,cold.z)==null,
                                "An unobserved structure origin neither certifies a landing nor loads its chunk");
                        if (now-blockedAt>=15) { chunk.setAllReferences(refs); restored=true; }
                    } else if(site!=null) {
                        h.assertTrue(now-blockedAt>=40 && site.equals(first) && search.land(owner,plan,site,now).site().equals(first)
                                        && w.getChunkSource().getChunkNow(cold.x,cold.z)==null && w.getBlockState(cultivated).is(Blocks.FARMLAND),
                                "After the bounded retry, the same off-grid tree, marks and dome can really be established");
                        close(); h.succeed();
                    }
                } catch (RuntimeException|Error e) { close();throw e; }
            }
        }
        var visit=new Visit(); h.onEachTick(visit);
        h.runAfterDelay(190,()->{if(!visit.done){visit.close();h.fail("The original off-grid landing did not recover");}});
    }

    @GameTest(template = "graduation_road", batch = "graduationDiagonalCrop", skyAccess = true)
    public static void horseHoofprintChecksTheSegmentBetweenClearDiagonalNodes(GameTestHelper h) {
        var w=h.getLevel(); var p=h.absolutePos(new BlockPos(14,2,20)); meadow(w,p);
        var feet=new Vec3(p.getX(),p.getY(),p.getZ());
        var hoof=ModContent.CARAVAGGIO.get().getDimensions().makeBoundingBox(feet);
        var diagonal=new Vec3(1,0,1); var corner=p.offset(1,-1,-1);
        w.setBlock(corner,Blocks.FARMLAND.defaultBlockState(),2);
        h.assertTrue(ExcursionFeet.cropFreeTravel(w,hoof,Vec3.ZERO) && ExcursionFeet.cropFreeTravel(w,hoof.move(diagonal),Vec3.ZERO)
                        && !ExcursionFeet.cropFreeTravel(w,hoof,diagonal),
                "Both native nodes are dry yet the horse's flank crosses the diagonal cultivated corner");
        w.setBlock(corner,Blocks.GRASS_BLOCK.defaultBlockState(),2);
        w.setBlock(p.offset(2,-1,-1),Blocks.FARMLAND.defaultBlockState(),2);
        h.assertTrue(ExcursionFeet.cropFreeTravel(w,hoof,diagonal.scale(3)),
                "A crop in the enclosing rectangle but outside the actual swept hoofprint stays clear");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationRememberedColdLanding", skyAccess = true, timeoutTicks = 220)
    public static void rememberedColdLandingRegainsPriorityOverABetterAlternative(GameTestHelper h) {
        var w=h.getLevel();
        BlockPos b=h.absolutePos(new BlockPos(18,2,36)), a=b.south(32), gate=b.north(80);
        var plan=village(h,gate);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"OldLandmark"));
        owner.moveTo(Vec3.atBottomCenterOf(a.west(7)));
        var rules=new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0);
        var previous=GraduationField.Memory.read(w);
        var chunk=w.getChunkAt(a); var refs=new HashMap<>(chunk.getAllReferences());
        var remote=new ChunkPos(a.offset(900000,0,900000));
        var type=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        var missing=new HashMap<>(refs); missing.put(type,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{remote.toLong()}));
        try {
            w.getDataStorage().set("jobless_graduation_field",null);
            meadow(w,a); oak(w,a.east(2)); meadow(w,b); oak(w,b.east(2));
            w.setBlock(a.west(7),Blocks.DIRT.defaultBlockState(),2);
            w.setBlock(a.west(7).above(),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            var old=GraduationField.survey(w,owner,plan,a,rules).site();
            var better=GraduationField.survey(w,owner,plan,b,rules).site();
            h.assertTrue(old!=null && old.relief()==2 && better!=null && better.relief()==0
                            && GraduationField.tryEstablish(owner,plan,old,false).site()!=null,
                    "Record the real landmark A; the closer, flatter natural landmark B also qualifies");
            var recorded=GraduationField.Memory.read(w).save(new CompoundTag(),w.registryAccess());
            var search=new GraduationField.Search(gate,List.of(b,a),rules);
            var first=search.poll(w,owner,plan,a);
            h.assertTrue(old.equals(first),"The saved tree wins on a fresh trip before the cold boundary");
            chunk.setAllReferences(missing);
            long lostAt=w.getGameTime();
            h.assertTrue(search.land(owner,plan,first,lostAt).missingTerrain(),"The selected original becomes inconclusive at landing");
            class Recovery implements Runnable {
                boolean closed,restored;
                void close(){closed=true; chunk.setAllReferences(refs);w.getDataStorage().set("jobless_graduation_field",previous);}
                public void run(){
                    if(closed) return;
                    try {
                        long now=w.getGameTime();
                        var offer=search.poll(w,owner,plan,a);
                        if (!restored) {
                            h.assertTrue(offer==null && !search.exhausted() && search.land(owner,plan,better,now).site()==null
                                            && recorded.equals(GraduationField.Memory.read(w).save(new CompoundTag(),w.registryAccess())),
                                    "B can be surveyed while A is unknown but cannot replace A's saved tree or promise a landing");
                            if(now-lostAt>=15){chunk.setAllReferences(refs);restored=true;}
                        } else if(offer!=null){
                            var landed=search.land(owner,plan,offer,now);
                            h.assertTrue(old.equals(offer) && old.equals(landed.site()) && recorded.equals(
                                            GraduationField.Memory.read(w).save(new CompoundTag(),w.registryAccess()))
                                            && w.getChunkSource().getChunkNow(remote.x,remote.z)==null,
                                    "A regains its exact original centre, root, face and dome in preference to the healthy B");
                            close();h.succeed();
                        }
                    } catch(RuntimeException|Error e){close();throw e;}
                }
            }
            var recovery=new Recovery();h.onEachTick(recovery);
            h.runAfterDelay(190,()->{if(!recovery.closed){recovery.close();h.fail("Saved landmark did not recover after the reference cleared");}});
        } catch(RuntimeException|Error e){
            chunk.setAllReferences(refs);w.getDataStorage().set("jobless_graduation_field",previous);throw e;
        }
    }

    @GameTest(template = "graduation_road", batch = "graduationMovingFieldChoice", skyAccess = true)
    public static void movingGuideKeepsItsSiteUntilANewRouteIsMuchShorter(GameTestHelper h) {
        var w=h.getLevel();
        BlockPos a=h.absolutePos(new BlockPos(18,2,32)), b=a.south(32), c=a.south(96), gate=a.north(80);
        var plan=village(h,gate);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"FieldChoices"));
        var previous=GraduationField.Memory.read(w);
        try {
            w.getDataStorage().set("jobless_graduation_field",null);
            meadow(w,a); meadow(w,b); oak(w,b.east(2)); meadow(w,c); oak(w,c.east(2));
            var search=new GraduationField.Search(gate,List.of(a,b,c));
            h.assertTrue(search.searchingUnseenSector(),"Only the initial search without a measured or saved field uses blind landmarks");
            var first=search.poll(w,owner,plan,a);
            h.assertTrue(first!=null && first.plant() && first.centre().equals(a),"The first observed safe site is A");
            var second=search.poll(w,owner,plan,b);
            h.assertTrue(first.equals(second) && GraduationField.survey(w,owner,plan,b,GraduationField.RULES).site()!=null,
                    "Walking past a natural tree that saves only 32 blocks does not reverse a settled choice");
            var third=search.poll(w,owner,plan,c);
            h.assertTrue(third!=null && !third.plant() && third.centre().equals(c),
                    "A confirmed field saving nearly 96 blocks can replace the previous destination");
            search.deferRoute(third,c);
            h.assertTrue(search.steeringSite()==null && !search.searchingUnseenSector(),
                    "Temporarily releasing the active route among measured alternatives does not switch them to blind village landmarks");
        } finally { w.getDataStorage().set("jobless_graduation_field",previous); }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationDeferredFieldEntrance", skyAccess = true)
    public static void routeDeferralNeedsANewEntranceAndPreservesTheRecordedTree(GameTestHelper h) {
        var w=h.getLevel();
        BlockPos b=h.absolutePos(new BlockPos(18,2,36)), a=b.south(32), gate=b.north(80);
        var plan=village(h,gate);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"SiteEntrance"));
        owner.moveTo(Vec3.atBottomCenterOf(a.west(7)));
        var saved=GraduationField.Memory.read(w);
        try {
            w.getDataStorage().set("jobless_graduation_field",null);
            meadow(w,a); oak(w,a.east(2)); meadow(w,b); oak(w,b.east(2));
            var old=GraduationField.survey(w,owner,plan,a,GraduationField.RULES).site();
            h.assertTrue(old!=null && GraduationField.tryEstablish(owner,plan,old,false).site()!=null,"Record the original tree A");
            var recorded=GraduationField.Memory.read(w).save(new CompoundTag(),w.registryAccess());
            var search=new GraduationField.Search(gate,List.of(b,a));
            BlockPos south=old.approach().south(32), east=old.approach().east(32), west=old.approach().west(32);
            h.assertTrue(old.equals(search.poll(w,owner,plan,south)),"A is the first real offer");
            search.deferRoute(old,south);
            var other=survey(search,w,owner,plan,south);
            h.assertTrue(other!=null && other.centre().equals(b) && other.equals(search.poll(w,owner,plan,south.south(26))),
                    "The same entrance and retreating farther down the same corridor keep A deferred and B available");
            search.deferRoute(old,south.south(26));
            search.deferRoute(old,south.south(53).east(6));
            h.assertTrue(old.equals(search.poll(w,owner,plan,east)) && other.equals(search.poll(w,owner,plan,south)),
                    "Repeated reports along one southern lane do not spend other entrances. East can retry A, south still cannot");
            h.assertTrue(old.equals(search.poll(w,owner,plan,east)),"Walk back to the actual second entrance before reporting it blocked");
            search.deferRoute(old,east);
            h.assertTrue(old.equals(search.poll(w,owner,plan,west)),"A third independently reached side still restores A's priority");
            search.deferRoute(old,west);
            h.assertTrue(other.equals(search.poll(w,owner,plan,old.approach().north(24)))
                            && recorded.equals(GraduationField.Memory.read(w).save(new CompoundTag(),w.registryAccess())),
                    "Three deferred entrances bound this trip without replacing the saved centre, trunk, face or shelter");
        } finally { w.getDataStorage().set("jobless_graduation_field",saved); }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationMeasuredVillageLane", skyAccess = true, timeoutTicks = 360)
    public static void knownSideApproachCanUseAMeasuredVillageLane(GameTestHelper h) {
        var w=h.getLevel(); BlockPos gate=h.absolutePos(new BlockPos(8,2,32)), goal=gate.east(22);
        var plan=village(h,gate);
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var ground=new MeadowVillageGround(plan,layout);
        for(int x=-2;x<=24;x++) for(int z=-4;z<=4;z++) {
            var p=gate.offset(x,-1,z);
            w.setBlock(p,(Math.abs(z)<=1 ? Blocks.DIRT_PATH : Blocks.FARMLAND).defaultBlockState(),2);
            for(int dy=1;dy<=4;dy++) w.setBlock(p.above(dy),Blocks.AIR.defaultBlockState(),2);
        }
        var horse=ModContent.CARAVAGGIO.get().getDimensions();
        Vec3 start=Vec3.atBottomCenterOf(gate).add(0,-.0625,0), finish=Vec3.atBottomCenterOf(goal).add(0,-.0625,0);
        h.assertTrue(!new MeadowScoutRoute(gate).open(gate,goal) && ground.physical(w,horse,start,finish),
                "An interior three-wide lane has actual dry supported hoof space although the perimeter shortcut is forbidden");
        var shoulder=gate.east(8).south().above();
        w.setBlock(shoulder,Blocks.OAK_LEAVES.defaultBlockState(),2);
        h.assertFalse(ground.physical(w,horse,start,finish),"Low foliage over the edge of the lane clips the horse's head");
        w.removeBlock(shoulder,false);
        var crops=gate.east(7).north().below();
        w.setBlock(crops,Blocks.FARMLAND.defaultBlockState(),2);
        h.assertFalse(ground.physical(w,horse,start,finish),"A cultivated column at the shoulder prevents using the lane");
        w.setBlock(crops,Blocks.DIRT_PATH.defaultBlockState(),2);
        var route=new MeadowApproach(gate,goal,java.util.Set.of(),ground);
        class Local implements Runnable {
            BlockPos at=gate;
            public void run(){
                route.survey(w);
                BlockPos leg;
                while ((leg=route.next())!=null) {
                    h.assertTrue(ground.physical(w,horse,Vec3.atBottomCenterOf(at),Vec3.atBottomCenterOf(leg))
                                    && Math.abs(leg.getZ()-gate.getZ())<=1,
                            "Every emitted interior leg lies on the measured lane");
                    at=leg;
                }
                if(GraduationField.horizontalDistanceSquared(at,goal)<=49) { h.succeed();return; }
                h.assertFalse(route.failed(),"The actual width-certified lane should supply a usable approach");
            }
        }
        h.onEachTick(new Local());
    }

    @GameTest(template = "graduation_road", batch = "graduationLiveSurveyPrefix", skyAccess = true, timeoutTicks = 1800)
    public static void measuredLocalPrefixCanMoveTheOriginalPairBeforeFinishingADistantSearch(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install(); f.player("PrefixWitness");
            var w=f.world;
            for (int x=-6;x<=22;x++) for (int z=-4;z<=4;z++)
                w.setBlock(f.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            UUID id=UUID.randomUUID();h.assertTrue(ExcursionTravel.begin(w,id,f.teacher,f.horse),"Acquire the original pair");
            class Prefix implements Runnable {
                MeadowApproach plan; BlockPos prefix; boolean picked;
                Vec3 tutorStart,horseStart;
                public void run() {
                    if(f.closed) return;
                    try{
                        if(!picked) {
                            var step=ExcursionTravel.pickup(w,id);
                            h.assertTrue(step!=ExcursionTravel.Motion.BLOCKED,"The original horse can join at the gate");
                            picked=step==ExcursionTravel.Motion.ARRIVED;
                            return;
                        }
                        if(plan==null){
                            tutorStart=f.teacher.position(); horseStart=f.horse.position();
                            plan=new MeadowApproach(f.teacher.blockPosition(),f.gate.east(300),java.util.Set.of(),ExcursionTravel.villageWalk(w));
                        }
                        if(prefix==null) {
                            plan.survey(w);
                            h.assertTrue(plan.next()==null && !plan.failed(),"Take a proven near prefix before a full end-to-end route is returned");
                            prefix=plan.shortPrefix(p->ExcursionTravel.canWalkPrefix(w,p));
                            if(prefix==null) return;
                            double step=Vec3.atBottomCenterOf(prefix).distanceTo(tutorStart);
                            h.assertTrue(step>=3 && step<=16,"Both real native navigators accept a useful short prefix");
                        }
                        var movement=ExcursionTravel.walkWaypoint(w,id,prefix);
                        h.assertTrue(movement!=ExcursionTravel.Motion.BLOCKED,"The chosen first prefix must be physically walkable");
                        if(movement==ExcursionTravel.Motion.ARRIVED) {
                            h.assertTrue(f.teacher.position().distanceToSqr(tutorStart)>4 && f.horse.position().distanceToSqr(horseStart)>1
                                            && w.getEntity(f.teacher.getUUID())==f.teacher && w.getEntity(f.horse.getUUID())==f.horse,
                                    "Both original actors actually advanced before the distant search was finished");
                            f.close();h.succeed();
                        }
                    }catch(RuntimeException|Error e){f.close();throw e;}
                }
            }
            var probe=new Prefix();h.onEachTick(probe);
            h.runAfterDelay(1750,()->{if(!f.closed){var name=probe.prefix;f.close();h.fail("A measured prefix did not walk: "+name);}});
        }catch(RuntimeException|Error e){f.close();throw e;}
    }

    @GameTest(template = "empty")
    public static void walkedInteriorBoundaryReplansBeforePausingAndNeedsFreshEntranceEvidence(GameTestHelper h) {
        var origin=BlockPos.ZERO; var goal=origin.east(120); var edge=origin.north(80); var cold=edge.north();
        var inner=new MeadowScoutRoute.Interior();
        inner.enter(origin); inner.startPlan(origin);
        inner.arrived(goal,origin,edge);
        h.assertTrue(inner.walkedPlan() && !inner.pauseIncomplete(goal,edge,cold,p->true) && inner.available(goal,edge,p->true),
                "A truly walked partial leg at a cold boundary leaves the interior route available from its new feet");
        inner.startPlan(edge);
        h.assertTrue(!inner.walkedPlan() && inner.pauseIncomplete(goal,edge,cold,p->true),
                "The new plan produced no walking leg here, so its genuinely cold entrance may pause");
        h.assertFalse(inner.available(goal,origin,p->true) || inner.available(goal,origin.west(30),p->true),
                "Walking more than 24 blocks back to or along the original corridor cannot reopen that entrance");
        h.assertTrue(inner.available(goal,goal.east(32),p->true) && inner.available(goal,origin,p->false),
                "A different physical side or the actual missing column becoming ready can restore the route");
        inner.enter(origin); inner.startPlan(origin); inner.pauseIncomplete(goal,edge,null,p->false);
        h.assertFalse(inner.available(goal,origin,p->false),"An exhausted loaded entrance cannot be revived by a clock or chunk check");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void interiorLoopCountsThreeRealReturnsAndIgnoresWaiting(GameTestHelper h) {
        var route=new MeadowScoutRoute.Interior(); var a=BlockPos.ZERO; var b=a.east(7); var goal=a.east(120);
        route.enter(a); route.startPlan(a);
        for(int i=0;i<300;i++) h.assertFalse(route.arrived(goal,a,a),"A stationary wait creates no visit");
        for(int i=0;i<3;i++) {
            h.assertFalse(route.arrived(goal,a,b),"The walk to the other cell remains available");
            h.assertTrue(route.arrived(goal,b,a)==(i==2),"Only the third actual return to this area reports a loop");
        }
        h.assertFalse(route.arrived(goal,a,a.east(30)),"Genuine forward progress starts a new return count");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationActiveGateSurvey", skyAccess = true, timeoutTicks = 1400)
    public static void gateObservationCountsOnlyActiveSurveyTicks(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install(); var owner=f.player("GateSurveyTime"); var w=f.world;
            var plan=GraduationJourney.villagePlan(w); var search=new GraduationField.Search(plan);
            var id=UUID.randomUUID(); h.assertTrue(ExcursionTravel.begin(w,id,f.teacher,f.horse),"Acquire the real pair at the gate");
            class Observe implements Runnable {
                boolean picked; long begun=-1;
                public void run() {
                    if(f.closed) return;
                    try {
                        if(!picked) {
                            var result=ExcursionTravel.pickup(w,id);
                            h.assertTrue(result!=ExcursionTravel.Motion.BLOCKED,"The tutor reaches her horse");
                            picked=result==ExcursionTravel.Motion.ARRIVED; return;
                        }
                        long now=w.getGameTime();
                        if(begun<0) {
                            begun=now; search.poll(w,owner,plan,f.teacher.blockPosition());
                            h.assertTrue(search.observingGate(),"The first genuine survey call starts observation");
                        } else if(now-begun>260) {
                            search.poll(w,owner,plan,f.teacher.blockPosition());
                            h.assertTrue(search.observingGate(),"A long student pause between two survey calls cannot consume 240 active ticks");
                            f.close(); h.succeed();
                        }
                    } catch(RuntimeException|Error e){f.close();throw e;}
                }
            }
            h.onEachTick(new Observe());
            h.runAfterDelay(1350,()->{if(!f.closed){f.close();h.fail("The pair did not enter its survey window");}});
        } catch(RuntimeException|Error e){f.close();throw e;}
    }

    @GameTest(template = "graduation_road", batch = "graduationUnsurveyedVillageExit", skyAccess = true, timeoutTicks = 1800)
    public static void blockedSouthernShoreLeavesAnIndependentNorthernRoadForTheOriginalPair(GameTestHelper h) {
        walkIndependentExit(h,false);
    }

    @GameTest(template = "graduation_road", batch = "graduationSurveyedSharedDoor", skyAccess = true, timeoutTicks = 1800)
    public static void commonFloodedDoorKeepsItsSurveyedMeadowWhileThePairTakesAnotherEntrance(GameTestHelper h) {
        walkIndependentExit(h,true);
    }

    private static void walkIndependentExit(GameTestHelper h,boolean measured) {
        var f=new ExcursionTestVillage(h,h.absolutePos(new BlockPos(20,1,44)));
        try {
            f.install(); var owner=f.player("NorthernRoad");
            var w=f.world;
            for (int x=-7;x<=7;x++) for(int z=-45;z<=8;z++)
                w.setBlock(f.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for (int x=-12;x<=12;x++) for (int z=8;z<=18;z++)
                w.setBlock(f.gate.offset(x,-1,z),Blocks.WATER.defaultBlockState(),2);
            var first=f.gate.south(80); var second=f.gate.south(104);
            var plan=GraduationJourney.villagePlan(w);
            if(measured) { meadow(w,first); meadow(w,second); oak(w,first.east(2)); }
            var search=new GraduationField.Search(f.gate,measured ? List.of(first,second) : List.of(f.gate.south(96),f.gate.north(240)));
            var id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w,id,f.teacher,f.horse),"Claim the real tutor and pasture horse");
            class Walk implements Runnable {
                boolean picked;
                int southProbes,walkedLegs;
                BlockPos step;
                Vec3 lastTutor=f.teacher.position(),lastHorse=f.horse.position();
                public void run() {
                    if (f.closed) return;
                    try {
                        h.assertTrue(lastTutor.distanceToSqr(f.teacher.position())<2.25 && lastHorse.distanceToSqr(f.horse.position())<2.25,
                                "Neither original can skip the closed shore or the northern road");
                        lastTutor=f.teacher.position(); lastHorse=f.horse.position();
                        if (!picked) {
                            var move=ExcursionTravel.pickup(w,id);
                            h.assertTrue(move!=ExcursionTravel.Motion.BLOCKED,"Pick up the original horse before scouting");
                            picked=move==ExcursionTravel.Motion.ARRIVED;
                            return;
                        }
                        var at=f.teacher.blockPosition();
                        if(measured) {
                            search.poll(w,owner,plan,at);
                            if(search.steeringSite()!=null) h.assertTrue(search.steeringSite().centre().equals(first),
                                    "A shared wet fan does not remove A and consume the next valid centre from the same position");
                        }
                        if (at.getZ()<=f.gate.getZ()-30 && f.horse.getZ()<f.gate.getZ()-22) {
                            h.assertTrue(southProbes>=60 && walkedLegs>=2 && w.getEntity(f.teacher.getUUID())==f.teacher
                                            && w.getEntity(f.horse.getUUID())==f.horse && (!measured || search.steeringSite()!=null),
                                    "The original pair really tries a separate entrance and preserves any valid incumbent meadow");
                            f.close(); h.succeed(); return;
                        }
                        if (step==null) {
                            if(search.direction(at).getZ()>at.getZ()) southProbes++;
                            step=search.scoutStep(w,at,w.getGameTime());
                            h.assertFalse(search.exhausted(),"Water on the southern leg cannot close the known village road behind the party");
                            if (step==null) return;
                            h.assertTrue(step.getZ()<f.gate.getZ()+8 && ExcursionTravel.canWalkPrefix(w,step),
                                    "Each issued short leg fits both actual native navigators and avoids the shore");
                        }
                        var move=ExcursionTravel.walkWaypoint(w,id,step);
                        if (move==ExcursionTravel.Motion.BLOCKED) search.scoutBlocked(w,at,step,w.getGameTime());
                        if (move==ExcursionTravel.Motion.ARRIVED) walkedLegs++;
                        if (move==ExcursionTravel.Motion.BLOCKED || move==ExcursionTravel.Motion.ARRIVED) step=null;
                    } catch(RuntimeException|Error e) { f.close(); throw e; }
                }
            }
            var walk=new Walk(); h.onEachTick(walk);
            h.runAfterDelay(1750,()->{if(!f.closed){String detail="tutor="+f.teacher.blockPosition()+", horse="+f.horse.blockPosition()
                    +", probes="+walk.southProbes+", legs="+walk.walkedLegs+", step="+walk.step; f.close(); h.fail(detail);}});
        } catch(RuntimeException|Error e) { f.close(); throw e; }
    }

    @GameTest(template = "graduation_road", batch = "graduationUnreachedSurveyFrontier", skyAccess = true, timeoutTicks = 800)
    public static void localShoreBeforeEightyDoesNotRetireAnUnseenField(GameTestHelper h) {
        var w=h.getLevel();
        var guide=h.absolutePos(new BlockPos(20,2,34)); var gate=guide.north(48); var field=gate.south(80);
        var owner=new FakePlayer(w,new GameProfile(UUID.randomUUID(),"EarlyFrontier"));
        var plan=village(h,gate); meadow(w,field);
        for(int x=-8;x<=8;x++) for(int z=11;z<=14;z++) w.setBlock(guide.offset(x,-1,z),Blocks.WATER.defaultBlockState(),2);
        var chunk=w.getChunkAt(field);
        var previous=new HashMap<>(chunk.getAllReferences()); var refs=new HashMap<>(previous);
        var remote=new ChunkPos(field.offset(900000,0,900000));
        var type=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        refs.put(type,new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{remote.toLong()}));
        chunk.setAllReferences(refs);
        var search=new GraduationField.Search(gate,List.of(field));
        class LastLook implements Runnable {
            boolean checked,closed; int ticks;
            void close(){closed=true;chunk.setAllReferences(previous);}
            public void run(){
                if(closed) return;
                try {
                    ticks++;
                    h.assertTrue(search.poll(w,owner,plan,guide)==null,"A cold structure origin must never certify this field");
                    if(search.exhausted()) {
                        h.assertTrue(checked && ticks>60 && w.getChunkSource().getChunkNow(remote.x,remote.z)==null,
                                "A separate bounded frontier attempt really ran before release; the missing chunk was never requested");
                        close();h.succeed();return;
                    }
                    checked|=search.direction(guide).atY(0).equals(field.atY(0));
                    search.scoutStep(w,guide,w.getGameTime());
                }catch(RuntimeException|Error e){close();throw e;}
            }
        }
        var check=new LastLook(); h.onEachTick(check);
        h.runAfterDelay(760,()->{if(!check.closed){check.close();h.fail("The early final frontier did not retire within its bounded work");}});
    }

    @GameTest(template = "graduation_road", batch = "graduationMeasuredVillageExit", skyAccess = true, timeoutTicks = 1800)
    public static void originalPairWalksOutAfterAnInteriorApproachIsAbandoned(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install();
            var student=f.player("VillageRetreat");
            var w=f.world;
            for (int x=-4;x<=23;x++) for (int z=-4;z<=18;z++)
                w.setBlock(f.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            // The nearest boundary is across this cultivated strip. Only a physically clear exit or
            // a safe return over the actual approach is acceptable.
            for (int x=8;x<=23;x++) {
                w.setBlock(f.gate.offset(x,-1,4),Blocks.FARMLAND.defaultBlockState(),2);
                w.setBlock(f.gate.offset(x,0,4),Blocks.WHEAT.defaultBlockState(),2);
            }
            UUID id=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w,id,f.teacher,f.horse),"Claim the village's original tutor and horse");
            var route=new MeadowScoutRoute(f.gate);
            var search=new GraduationField.Search(f.gate,List.of(f.gate.south(96)));
            var plan=GraduationJourney.villagePlan(w);
            class Retreat implements Runnable {
                boolean picked;
                BlockPos inside,leg;
                Vec3 previousTutor,previousHorse;
                int attempts;
                public void run() {
                    if(f.closed) return;
                    try {
                        if (!picked) {
                            var motion=ExcursionTravel.pickup(w,id);
                            h.assertTrue(motion!=ExcursionTravel.Motion.BLOCKED,"The original pair can meet");
                            picked=motion==ExcursionTravel.Motion.ARRIVED;
                            return;
                        }
                        var at=f.teacher.blockPosition();
                        if (inside==null) {
                            var motion=ExcursionTravel.walkWaypoint(w,id,f.gate.east(15));
                            h.assertTrue(motion!=ExcursionTravel.Motion.BLOCKED,"Enter the village lane on actual recorded feet");
                            if (motion==ExcursionTravel.Motion.ARRIVED) {
                                inside=at;
                                h.assertTrue(route.needsExit(at) && !route.scoutLeg(at,at.south(10)),
                                        "The ordinary southern fan cannot leave from this interior position");
                                previousTutor=f.teacher.position(); previousHorse=f.horse.position();
                            }
                            return;
                        }
                        var tutorMove=f.teacher.position().subtract(previousTutor);
                        var horseMove=f.horse.position().subtract(previousHorse);
                        h.assertTrue(tutorMove.lengthSqr()<2.25 && horseMove.lengthSqr()<2.25
                                        && ExcursionFeet.cropFreeTravel(w,f.teacher.getDimensions(f.teacher.getPose()).makeBoundingBox(previousTutor),tutorMove)
                                        && ExcursionFeet.cropFreeTravel(w,f.horse.getDimensions(f.horse.getPose()).makeBoundingBox(previousHorse),horseMove),
                                "Both real bodies stay off the cultivated strip on every exit tick");
                        previousTutor=f.teacher.position(); previousHorse=f.horse.position();
                        if (leg==null && !route.needsExit(at)) {
                            h.assertTrue(attempts>0 && GraduationField.horizontalDistanceSquared(inside,at)>=16
                                            && w.getEntity(f.teacher.getUUID())==f.teacher && w.getEntity(f.horse.getUUID())==f.horse
                                            && f.teacher.distanceToSqr(f.horse)<=25 && w.getBlockState(f.gate.offset(15,-1,4)).is(Blocks.FARMLAND),
                                    "The same pair really reaches the exterior or its familiar southern lane");
                            f.close(); h.succeed(); return;
                        }
                        search.poll(w,student,plan,at);
                        if (leg==null) {
                            leg=search.scoutStep(w,at,w.getGameTime());
                            h.assertFalse(search.exhausted(),"A traversable recorded approach still exists");
                            if (leg==null) return;
                            h.assertTrue(ExcursionTravel.canWalkPrefix(w,leg),"Both native navigators accept this exit leg");
                            attempts++;
                        }
                        var move=ExcursionTravel.walkWaypoint(w,id,leg);
                        if (move==ExcursionTravel.Motion.BLOCKED) search.scoutBlocked(w,at,leg,w.getGameTime());
                        if (move==ExcursionTravel.Motion.BLOCKED || move==ExcursionTravel.Motion.ARRIVED) leg=null;
                    } catch (RuntimeException|Error e) { f.close(); throw e; }
                }
            }
            var probe=new Retreat();
            h.onEachTick(probe);
            h.runAfterDelay(1750,()->{
                if (!f.closed) {
                    String detail="inside="+probe.inside+", tutor="+f.teacher.blockPosition()+", horse="+f.horse.blockPosition()+", leg="+probe.leg;
                    f.close(); h.fail("The original pair did not find its way out: "+detail);
                }
            });
        } catch (RuntimeException|Error e) { f.close(); throw e; }
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldRidgePair", skyAccess = true, timeoutTicks = 4200)
    public static void originalPairDetoursBeforeEightyTowardAnObservedSafeMeadow(GameTestHelper h) {
        var f=new ExcursionTestVillage(h);
        try {
            f.install();
            var student=f.player("RidgeWitness");
            var w=f.world;
            var field=f.gate.south(96).east(8);
            for (int x=-16;x<=18;x++) for (int z=0;z<=110;z++)
                w.setBlock(f.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            meadow(w,field); oak(w,field.east(2));
            w.setBlock(field.west(7),Blocks.DIRT.defaultBlockState(),2);
            w.setBlock(field.west(7).above(),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for (int x=-7;x<=7;x++) for (int z=31;z<=42;z++) for (int y=0;y<6;y++)
                w.setBlock(f.gate.offset(x,y,z),Blocks.DIRT.defaultBlockState(),2);
            var plan=GraduationJourney.villagePlan(w);
            var rules=new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0);
            BlockPos unusable=f.gate.south(80);
            w.setBlock(unusable.west(7).below(),Blocks.FARMLAND.defaultBlockState(),2);
            var search=new GraduationField.Search(f.gate,List.of(unusable,field),rules);
            var inspected=GraduationField.survey(w,student,plan,field,rules).site();
            h.assertTrue(inspected!=null && inspected.relief()==2,"The measured field is safe but would previously be deferred until the outer marker");
            var other=ModContent.CARAVAGGIO.get().create(w);
            var id=UUID.randomUUID();
            h.assertTrue(other!=null && !ExcursionTravel.protectsOutboundCrops(w,f.horse)
                            && ExcursionTravel.begin(w,id,f.teacher,f.horse) && ExcursionTravel.protectsOutboundCrops(w,f.teacher)
                            && ExcursionTravel.protectsOutboundCrops(w,f.horse) && !ExcursionTravel.protectsOutboundCrops(w,other),
                    "Only the two identified actors on this live trip acquire the extra crop check");
            BlockPos shoulder=f.gate.offset(-12,0,14);
            w.setBlock(shoulder.east().below(),Blocks.FARMLAND.defaultBlockState(),2);
            var feet=Vec3.atBottomCenterOf(shoulder);
            h.assertTrue(!ExcursionFeet.cropFreeTravel(w,f.horse.getDimensions(f.horse.getPose()).makeBoundingBox(feet),Vec3.ZERO)
                            && ExcursionFeet.cropFreeTravel(w,f.teacher.getDimensions(f.teacher.getPose()).makeBoundingBox(feet),Vec3.ZERO),
                    "The standing horse covers the adjacent cultivated column even though the tutor fits");
            class Walk implements Runnable {
                boolean picked, checkedGate, early, tutorAround, horseAround;
                BlockPos step;
                Vec3 lastTutor=f.teacher.position(),lastHorse=f.horse.position();
                boolean crossed(Vec3 position) {
                    double z=position.z-f.gate.getZ();
                    return z>=32 && z<=41 && Math.abs(position.x-f.gate.getX()-.5)>7.5 && position.y<f.gate.getY()+2;
                }
                @Override public void run(){
                    if (f.closed) return;
                    try {
                        h.assertTrue(lastTutor.distanceToSqr(f.teacher.position())<2.25 && lastHorse.distanceToSqr(f.horse.position())<2.25,
                                "The real pair never skips a piece of the ridge route");
                        lastTutor=f.teacher.position(); lastHorse=f.horse.position();
                        tutorAround|=crossed(lastTutor); horseAround|=crossed(lastHorse);
                        if (!picked) {
                            var pickup=ExcursionTravel.pickup(w,id);
                            h.assertTrue(pickup!=ExcursionTravel.Motion.BLOCKED,"The original horse is reachable at its pasture");
                            picked=pickup==ExcursionTravel.Motion.ARRIVED;
                            return;
                        }
                        var at=f.teacher.blockPosition();
                        var site=search.poll(w,student,plan,at);
                        if (!checkedGate) {
                            h.assertTrue(site==null && search.scoutStep(w,at,w.getGameTime())==null && !search.waitingForTerrain(),
                                    "After pickup the first measured site can fail while the originals stay at the gate to inspect the next one");
                            checkedGate=true;
                            return;
                        }
                        if (site!=null) {
                            h.assertTrue(site.root().equals(inspected.root()) && early && tutorAround && horseAround
                                            && GraduationField.horizontalDistanceSquared(at,site.centre())>8*8
                                            && GraduationField.horizontalDistanceSquared(at,site.approach())<=32*32
                                            && w.getEntity(f.teacher.getUUID())==f.teacher && w.getEntity(f.horse.getUUID())==f.horse,
                                    "Both originals skirted the ridge. Their locked relief-two approach is handed off outside the eight-block centre circle");
                            ExcursionTravel.beginReturn(w,id);
                            h.assertFalse(ExcursionTravel.protectsOutboundCrops(w,f.horse),"The saved return uses its ordinary walking rules");
                            f.close();h.succeed();return;
                        }
                        if (at.getZ()>f.gate.getZ()+15 && GraduationField.horizontalDistanceSquared(f.gate,at)<80*80)
                            early|=search.direction(at).getX()==field.getX();
                        if (step==null) step=search.scoutStep(w,at,w.getGameTime());
                        if (step==null) return;
                        var move=ExcursionTravel.walkWaypoint(w,id,step);
                        if (move==ExcursionTravel.Motion.BLOCKED) search.scoutBlocked(w,at,step,w.getGameTime());
                        if (move==ExcursionTravel.Motion.BLOCKED || move==ExcursionTravel.Motion.ARRIVED) step=null;
                    } catch (RuntimeException|Error e) { f.close();throw e; }
                }
            }
            var walk=new Walk();h.onEachTick(walk);
            h.runAfterDelay(4150,()->{if(!f.closed){String detail=" tutor="+f.teacher.position()+" horse="+f.horse.position()
                    +" step="+walk.step+" early="+walk.early+" around="+walk.tutorAround+"/"+walk.horseAround;
                f.close();h.fail("The real ridge walk did not reach its surveyed field"+detail);}});
        } catch (RuntimeException|Error e) { f.close();throw e; }
    }

    @GameTest(template = "graduation_road", batch = "graduationMeadowPlacement", skyAccess = true)
    public static void savedMeadowAndAtomicTreePlacement(GameTestHelper h) {
        ServerLevel w = h.getLevel();
        BlockPos centre = h.absolutePos(new BlockPos(20, 2, 36));
        FakePlayer p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "FieldSurvey"));
        var former = GraduationField.Memory.read(w);
        try {
            w.getDataStorage().set("jobless_graduation_field", null);
            p.moveTo(centre.getCenter());
            meadow(w, centre);
            BlockPos gate = centre.north(80);
            var village = village(h, gate);
            var search = new GraduationField.Search(gate, List.of(centre));
            GraduationField.Site selected = search.poll(w, p, village, centre);
            var chunk = w.getChunkSource().getChunkNow(centre.getX() >> 4, centre.getZ() >> 4);
            var teacher = GraduationField.surface(w, centre.getX() + 7, centre.getZ() + 1);
            h.assertTrue(
                    selected != null && selected.plant(),
                    "A bare dry meadow is selected for a single tree: at="
                            + centre
                            + ", ready="
                            + NpcLoadedChunks.ready(
                                    w, new net.minecraft.world.phys.AABB(centre).inflate(13, 0, 13))
                            + ", surface="
                            + GraduationField.surface(w, centre.getX(), centre.getZ())
                            + ", teacher="
                            + teacher
                            + ", sky="
                            + (teacher != null && w.canSeeSky(teacher))
                            + ", permission="
                            + w.mayInteract(p, centre)
                            + ", structureRefs="
                            + (chunk == null ? "absent" : chunk.getAllReferences().keySet())
                            + ", direct="
                            + GraduationField.inspect(w, p, centre, null));
            BlockPos edge = selected.root().offset(2, 5, 1);
            w.setBlockAndUpdate(edge, Blocks.CHEST.defaultBlockState());
            h.assertTrue(
                    GraduationField.tryEstablish(p, village, selected, true).site() == null
                            && w.getBlockState(edge).is(Blocks.CHEST)
                            && w.getBlockState(selected.root()).isAir(),
                    "A new chest at crown height survives, and no part of the tree is planted");
            w.removeBlock(edge, false);
            Consumer<BlockEvent.EntityMultiPlaceEvent> cancel =
                    e -> {
                        if (e.getEntity() == p) e.setCanceled(true);
                    };
            NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, cancel);
            try {
                h.assertTrue(
                        GraduationField.tryEstablish(p, village, selected, true).site() == null
                                && w.getBlockState(selected.root()).isAir()
                                && w.getBlockState(selected.strike()).isAir()
                                && !w.captureBlockSnapshots,
                        "A protected plot cancels the whole tree");
            } finally {
                NeoForge.EVENT_BUS.unregister(cancel);
            }
            var live = GraduationField.tryEstablish(p, village, selected, true).site();
            h.assertTrue(
                    live != null && w.getBlockState(live.strike()).is(Blocks.OAK_LOG),
                    "The complete authored tree is available");
            var revisit = new GraduationField.Search(village).poll(w, p, village, centre);
            h.assertTrue(
                    revisit != null && !revisit.plant() && revisit.root().equals(live.root()),
                    "The recorded landmark is reused without placing another oak");
            w.removeBlock(live.strike(), false);
            BlockPos next = centre.south(16);
            meadow(w, next);
            var replacement = new GraduationField.Search(gate, List.of(centre, next));
            var other = survey(replacement, w, p, village, next);
            h.assertTrue(other != null && other.centre().equals(next) && other.plant()
                            && w.getBlockState(live.strike()).isAir() && w.getBlockState(live.root()).is(Blocks.OAK_LOG),
                    "An altered landmark is left as-is; the next visit can select another meadow");
            h.succeed();
        } finally {
            w.getDataStorage().set("jobless_graduation_field", former);
        }
    }

    @GameTest(template = "graduation_road", batch = "graduationMeadowHazards", skyAccess = true)
    public static void meadowRejectsUnsafeGroundAndUnloadedTerrain(GameTestHelper h) {
        ServerLevel w = h.getLevel();
        BlockPos centre = h.absolutePos(new BlockPos(20, 2, 36));
        FakePlayer p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "MeadowSafety"));
        p.moveTo(centre.getCenter());
        meadow(w, centre);
        for (var forbidden :
                new net.minecraft.world.level.block.Block[] {
                    Blocks.FARMLAND, Blocks.DIRT_PATH, Blocks.WATER, Blocks.LAVA, Blocks.BRICKS
                }) {
            w.setBlockAndUpdate(centre.below(), forbidden.defaultBlockState());
            h.assertTrue(
                    GraduationField.inspect(w, p, centre, null) == null, "Refuses " + forbidden);
            w.setBlockAndUpdate(centre.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        }
        BlockPos buried = centre.offset(3, -2, 2);
        var formerSoil = w.getBlockState(buried);
        w.setBlockAndUpdate(buried, Blocks.CHEST.defaultBlockState());
        h.assertTrue(w.getBlockEntity(buried) != null && GraduationField.inspect(w, p, centre, null) == null,
                "A buried block entity rejects an otherwise natural meadow");
        w.setBlockAndUpdate(buried, formerSoil);
        BlockPos roof = centre.offset(-5, 8, 0);
        w.setBlockAndUpdate(roof, Blocks.GLASS.defaultBlockState());
        h.assertTrue(GraduationField.inspect(w, p, centre, null) == null, "Rejects a roof over the meadow");
        w.removeBlock(roof, false);
        var structure = w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
        var chunk = w.getChunkAt(centre);
        var starts = new HashMap<>(chunk.getAllStarts());
        var refs = new HashMap<>(chunk.getAllReferences());
        try {
            var start = new StructureStart(structure, chunk.getPos(), 0, new PiecesContainer(List.of(
                    new BuriedTreasurePieces.BuriedTreasurePiece(centre.offset(-3, -1, 2)))));
            var withRef = new HashMap<>(refs);
            withRef.put(structure, new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[]{chunk.getPos().toLong()}));
            chunk.setStartForStructure(structure, start);
            chunk.setAllReferences(withRef);
            h.assertTrue(GraduationField.inspect(w, p, centre, null) == null,
                    "A real intersecting structure start rejects a bare meadow with no visible building");
        } finally {
            chunk.setAllStarts(starts);
            chunk.setAllReferences(refs);
        }
        h.assertTrue(GraduationField.inspect(w, p, centre, null) != null, "Removing the hazards restores the control");
        for (int y = 0; y < 5; y++)
            w.setBlockAndUpdate(centre.above(y), Blocks.DIRT.defaultBlockState());
        h.assertTrue(
                GraduationField.inspect(w, p, centre, null) == null,
                "Rejects an abrupt five-block rise");
        BlockPos far = centre.offset(900000, 0, 900000);
        h.assertTrue(
                w.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) == null
                        && GraduationField.inspect(w, p, far, null) == null
                        && w.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) == null,
                "Surveying an unloaded field does not create a chunk");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldTreeVolume", skyAccess = true)
    public static void treeVolumeCheckedAtSurveyAndWithLiveOccupantsAtCommit(GameTestHelper h) {
        var w = h.getLevel();
        BlockPos centre = h.absolutePos(new BlockPos(20, 2, 36));
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "OakSafety"));
        BlockPos root = centre.east(2);
        p.moveTo(Vec3.atBottomCenterOf(centre.west(6)));
        meadow(w, centre);
        var plan = village(h, centre.north(80));
        var before = GraduationField.Memory.read(w);
        try {
            // This is only a one-block grassy rise. It meets the scenic relief limit but
            // occupies an authored air cell at the edge of the lowest tree layer.
            BlockPos bump = root.offset(-2, 0, -2);
            w.setBlockAndUpdate(bump, Blocks.GRASS_BLOCK.defaultBlockState());
            h.assertTrue(GraduationField.inspect(w, p, centre, null) == null && w.getBlockState(root).isAir(),
                    "The survey itself rejects an occupied template cell without writing a log");
            w.removeBlock(bump, false);
            var site = GraduationField.inspect(w, p, centre, null);
            h.assertTrue(site != null && site.plant() && site.root().equals(root),
                    "The proposed root is exactly the authored planting column");
            var search = new GraduationField.Search(centre.north(80), List.of(centre));
            long now = w.getGameTime();
            p.moveTo(Vec3.atBottomCenterOf(root));
            h.assertTrue(search.land(p, plan, site, now).waitingForSpace() && noOak(w, root),
                    "A student who stepped into the trunk after survey prevents every write");
            p.moveTo(Vec3.atBottomCenterOf(centre.west(6)));
            var sheep = h.spawnWithNoFreeWill(EntityType.SHEEP, new BlockPos(10, 2, 36));
            var horse = h.spawnWithNoFreeWill(EntityType.HORSE, new BlockPos(9, 2, 36));
            // FakePlayer can't mount anything. The vanilla GameTest player can ride the real horse.
            var rider = h.makeMockPlayer(GameType.SURVIVAL);
            try {
                sheep.moveTo(Vec3.atBottomCenterOf(root.offset(2, 4, 0)));
                h.assertTrue(w.getEntity(sheep.getUUID()) == sheep, "The sheep is in the live level");
                var selectedWithSheep = search.poll(w, p, plan, centre);
                h.assertTrue(selectedWithSheep != null && selectedWithSheep.root().equals(root)
                                && search.land(p, plan, selectedWithSheep, now + 10).waitingForSpace() && noOak(w, root),
                        "A live sheep is ignored by the survey but prevents the entire crown and trunk at landing");
                sheep.discard();
                horse.moveTo(Vec3.atBottomCenterOf(root).add(1, 0, 0));
                h.assertTrue(w.getEntity(horse.getUUID()) == horse && rider.startRiding(horse, true)
                                && rider.getVehicle() == horse && !horse.blockPosition().equals(root)
                                && horse.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(site.root())),
                        "A mounted horse in the live level actually overlaps the proposed root from the next cell");
                h.assertTrue(search.land(p, plan, site, now + 20).waitingForSpace() && noOak(w, root),
                        "The student's horse overlaps the trunk with its shoulder, even with its feet in the next cell");
                rider.stopRiding();
                p.moveTo(Vec3.atBottomCenterOf(site.approach()));
                horse.moveTo(Vec3.atBottomCenterOf(site.horse()));
                h.assertTrue(search.land(p, plan, site, now + 30).site() != null && w.getBlockState(root).is(Blocks.OAK_LOG),
                        "Once clear, the same root can be planted with the horse and student in authored air");
            } finally {
                rider.stopRiding();
                sheep.discard();
                horse.discard();
            }
        } finally {
            w.getDataStorage().set("jobless_graduation_field", before);
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldOccupiedRetry", skyAccess = true, timeoutTicks = 330)
    public static void occupiedRootGetsGraceThenAnotherPlotAndCanBeTriedAgain(GameTestHelper h) {
        var w = h.getLevel();
        var centre = h.absolutePos(new BlockPos(20, 2, 36));
        var other = centre.south(16);
        var gate = centre.north(80);
        var plan = village(h, gate);
        var search = new GraduationField.Search(gate, List.of(centre, other));
        meadow(w, centre);
        meadow(w, other);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "RootOccupant"));
        p.moveTo(Vec3.atBottomCenterOf(centre.east(2)));
        var site = survey(search, w, p, plan, centre);
        h.assertTrue(site != null && site.centre().equals(centre), "Survey keeps the occupied but suitable plot");
        h.assertTrue(search.land(p, plan, site, w.getGameTime()).waitingForSpace() && noOak(w, site.root()),
                "The first occupied landing waits without writing");
        h.runAfterDelay(20, () -> h.assertTrue(search.land(p, plan, site, w.getGameTime()).waitingForSpace()
                && noOak(w, site.root()), "Still within the grace period"));
        h.runAfterDelay(65, () -> {
            var delayed = search.land(p, plan, site, w.getGameTime());
            h.assertTrue(!delayed.waitingForSpace() && delayed.site() == null && noOak(w, site.root()),
                    "Persistent obstruction ends this landing without writing any part of the tree");
            p.moveTo(Vec3.atBottomCenterOf(centre.west(6)));
            var alternative = survey(search, w, p, plan, centre);
            h.assertTrue(alternative != null && alternative.centre().equals(other),
                    "The search offers another plot instead of immediately returning to the busy foot");
        });
        h.runAfterDelay(275, () -> {
            var continuing=survey(search,w,p,plan,centre);
            h.assertTrue(continuing!=null && continuing.centre().equals(other),
                    "Expiry at the first plot does not turn an existing route around to save sixteen blocks");
            // The far edge belongs to B only. An actual failed landing now releases this incumbent.
            w.setBlock(other.south(6).below(),Blocks.FARMLAND.defaultBlockState(),2);
            var saved=GraduationField.Memory.read(w);
            try {
                w.getDataStorage().set("jobless_graduation_field",null);
                var invalid=search.land(p,plan,continuing,w.getGameTime());
                h.assertTrue(invalid.site()==null && !invalid.waitingForSpace() && !invalid.missingTerrain(),
                        "A fresh terrain check rules out the alternative without placing its oak");
                var firstAgain=survey(search,w,p,plan,centre);
                h.assertTrue(firstAgain!=null && firstAgain.root().equals(site.root()) && noOak(w,site.root()),
                        "After its temporary deferral the original meadow is eligible again and has never been written early");
                h.assertTrue(search.land(p,plan,firstAgain,w.getGameTime()).site()!=null && w.getBlockState(site.root()).is(Blocks.OAK_LOG),
                        "With the body clear, the original plot passes an actual landing and receives its tree");
            } finally { w.getDataStorage().set("jobless_graduation_field",saved); }
            h.succeed();
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldCoast", skyAccess = true, timeoutTicks = 200)
    public static void loadedCoastStopsScoutingWithMeasuredFailures(GameTestHelper h) {
        var w = h.getLevel();
        var centre = h.absolutePos(new BlockPos(20,2,36));
        var gate = centre.north(80);
        var guide = centre.south(16);
        var plan = village(h, gate);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "CoastScout"));
        p.moveTo(Vec3.atBottomCenterOf(guide));
        meadow(w, centre);
        meadow(w, guide.south(12));
        w.setBlock(centre.west(6), Blocks.DIRT.defaultBlockState(), 2);
        w.setBlock(centre.west(6).above(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        for (int x = -8; x <= 8; x++) for (int z = 11; z <= 13; z++)
            w.setBlock(guide.offset(x,-1,z), Blocks.WATER.defaultBlockState(), 2);
        var search = new GraduationField.Search(gate, List.of(centre));
        var tooClose = new GraduationField.Search(guide.north(79), List.of(guide.south(1)));
        h.assertTrue(survey(search, w, p, plan, guide) == null, "Slope two is only a fallback");
        long start = w.getGameTime();
        h.onEachTick(() -> {
            long now = w.getGameTime();
            long elapsed = now - start;
            if (elapsed < 30) {
                h.assertTrue(survey(search,w,p,plan,guide) == null && !search.exhausted(),
                        "Repeated polling while waiting for the group does not end scouting");
                return;
            }
            h.assertTrue(search.scoutStep(w,guide,now) == null && tooClose.scoutStep(w,guide,now) == null,
                    "The whole loaded forward fan is really water");
            for (int i=0; i<5; i++) search.scoutStep(w,guide,now);
            if (elapsed < 89) {
                h.assertTrue(survey(search,w,p,plan,guide)==null && !tooClose.exhausted(),
                        "Same-tick probes cannot consume multiple blocked movement ticks");
                return;
            }
            var fallback = survey(search,w,p,plan,guide);
            h.assertTrue(fallback != null && fallback.centre().equals(centre) && fallback.relief()==2,
                    "After 60 real blocked probes at 96 blocks, the earlier safe meadow is used");
            h.assertTrue(tooClose.exhausted() && survey(tooClose,w,p,plan,guide)==null,
                    "The same real coast reached before 80 ends with no_site, never an early landing");
            w.setBlock(centre.below(), Blocks.FARMLAND.defaultBlockState(), 2);
            var unsafe = search.land(p,plan,fallback,now);
            h.assertTrue(!unsafe.waitingForSpace() && unsafe.site()==null && noOak(w,fallback.root())
                            && survey(search,w,p,plan,guide)==null && search.exhausted(),
                    "A change to farmland remains a hard rejection, including on a dead-end fallback");
            h.succeed();
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldCliff", skyAccess = true)
    public static void blockedRoutesMustBeIssuedDistinctAndWithoutProgress(GameTestHelper h) {
        var w = h.getLevel();
        var centre = h.absolutePos(new BlockPos(20,2,36));
        var gate = centre.north(80);
        var guide = centre.south(16);
        var plan = village(h, gate);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "CliffScout"));
        var search = new GraduationField.Search(gate,List.of(centre));
        meadow(w, centre);
        meadow(w, guide.south(12));
        w.setBlock(centre.west(6), Blocks.DIRT.defaultBlockState(), 2);
        w.setBlock(centre.west(6).above(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        // Loaded dry tops exist on the cliff. Unlike a water fan, these failures come back
        // from the caller's attempted walking legs, so just asking for directions is insufficient.
        for (int x=-8; x<=8; x++) for (int z=12; z<=18; z++)
            for (int y=0; y<5; y++) w.setBlock(guide.offset(x,y,z), Blocks.DIRT.defaultBlockState(), 2);
        long now=w.getGameTime();
        h.assertTrue(survey(search,w,p,plan,guide)==null,"Rough meadow waits for fallback");
        for (int i=0; i<2; i++) {
            var step=search.scoutStep(w,guide,++now);
            h.assertTrue(step!=null && step.getY()>guide.getY(),"A dry cliff-top waypoint was actually proposed");
            search.scoutBlocked(w,guide,step,now);
            search.scoutBlocked(w,guide,step,now); // A repeated report for the same leg is ignored.
        }
        h.assertTrue(survey(search,w,p,plan,guide)==null,"Two blocked choices do not give up the road");
        var advanced=guide.south(5);
        for (int i=0; i<3; i++) {
            var step=search.scoutStep(w,advanced,++now);
            h.assertTrue(step!=null && step.getY()>advanced.getY(),"Another real loaded destination");
            search.scoutBlocked(w,advanced,step,now);
            if (i<2) h.assertTrue(survey(search,w,p,plan,advanced)==null,
                    "Physical movement reset the earlier evidence");
        }
        var best=survey(search,w,p,plan,advanced);
        h.assertTrue(best!=null && best.centre().equals(centre),"Three distinct blocked legs at the new spot enable fallback");

        BlockPos far=guide.offset(900000,0,900000);
        var unknown=new GraduationField.Search(far.north(96),List.of(far));
        var remote=new ChunkPos(far.south(12));
        for(int i=0;i<75;i++) {
            h.assertTrue(unknown.scoutStep(w,far,++now)==null,"A cold scout probe cannot produce a step");
            unknown.scoutBlocked(w,far,far.south(12).east(i%3),now);
        }
        h.assertTrue(survey(unknown,w,p,plan,far)==null && unknown.waitingForTerrain() && !unknown.exhausted()
                        && w.getChunkSource().getChunkNow(remote.x,remote.z)==null,
                "Cold probes do not produce failure evidence, request a chunk or consume the fallback");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void progressAroundAVillageCornerUsesTheCurrentLeg(GameTestHelper h) {
        BlockPos gate=h.absolutePos(new BlockPos(0,1,0)), northernSite=gate.north(245);
        var route=new MeadowScoutRoute(gate);
        var from=gate.south(14);
        var corner=route.toward(from,northernSite);
        var dx=Integer.signum(corner.getX()-from.getX());
        h.assertTrue(dx!=0 && corner.getZ()==from.getZ(),"The first exterior turn for this northern site runs along the southern edge");
        var along=from.offset(6*dx,0,0);
        h.assertTrue(GraduationField.horizontalDistanceSquared(along,northernSite)>GraduationField.horizontalDistanceSquared(from,northernSite)
                        && MeadowScoutRoute.advancedAlong(from,corner,along) && !MeadowScoutRoute.advancedAlong(from,corner,from.south(6))
                        && !MeadowScoutRoute.advancedAlong(from,corner,from.offset(2*dx,0,0)),
                "Six blocks along the actual perimeter leg count, while lateral displacement and two blocks of sway do not");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldRealCliff", skyAccess = true, timeoutTicks = 2200)
    public static void actualWalkerFailuresAtACliffSelectAnEarlierMeadow(GameTestHelper h) {
        var w = h.getLevel();
        BlockPos centre = h.absolutePos(new BlockPos(20,2,36)), gate = centre.north(80), guide = centre.south(24);
        var plan = village(h, gate);
        var search = new GraduationField.Search(gate, List.of(centre));
        meadow(w, centre);
        meadow(w, guide.south(8));
        w.setBlock(centre.west(6), Blocks.DIRT.defaultBlockState(), 2);
        w.setBlock(centre.west(6).above(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        // All five possible scout marks have a dry top, but no entity can ascend these sheer sides.
        for (int x=-12; x<=12; x++) for (int z=2; z<=28; z++)
            for (int y=0; y<7; y++) w.setBlock(guide.offset(x,y,z), Blocks.DIRT.defaultBlockState(), 2);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "WalkerWitness"));
        p.moveTo(Vec3.atBottomCenterOf(guide.west(2)));
        var originalField = GraduationField.inspect(w, p, centre, null);
        h.assertTrue(originalField != null && originalField.relief() == 2,
                "A previously visited safe fallback field exists before walking toward the cliff");
        var tutor = ModContent.ROXY_TUTOR.get().create(w);
        h.assertTrue(tutor != null, "Fixture can create the real tutor");
        tutor.moveTo(Vec3.atBottomCenterOf(guide));
        tutor.setOnGround(true);
        h.assertTrue(w.addFreshEntity(tutor) && tutor.blockPosition().equals(guide),
                "The actual tutor starts on the measured approach to this cliff");
        tutor.claimExcursionMovement();
        var walker = new ExcursionWalker();
        class Walk implements Runnable {
            BlockPos step, firstBlocked, secondBlocked;
            int blocked, emptyProbes;
            long firstFailureTick, firstToSecond;
            boolean done;
            void close() { done=true; tutor.releaseExcursionMovement(); tutor.discard(); }
            @Override public void run() {
                if (done) return;
                try {
                    var at = tutor.blockPosition();
                    var field = search.poll(w,p,plan,at);
                    if (field != null) {
                        double radius=Math.hypot(at.getX()-gate.getX(),at.getZ()-gate.getZ());
                        JoblessReincarnation.LOGGER.info("Exam cliff walk: blocked={}, centre={}, expected={}, relief={}, radius={}, emptyProbes={}, first={}, second={}, interval={}",
                                blocked,field.centre(),centre,field.relief(),radius,emptyProbes,firstBlocked,secondBlocked,firstToSecond);
                        h.assertTrue(blocked >= 3 && field.centre().equals(centre) && field.relief()==2
                                        && radius < 200,
                                "Only actual failed native walks release the safe field short of 200: blocked="+blocked
                                        +", centre="+field.centre()+", expected="+centre+", relief="+field.relief()
                                        +", walked radius="+radius+", empty probes="+emptyProbes);
                        close(); h.succeed(); return;
                    }
                    if (step == null) step=search.scoutStep(w,at,w.getGameTime());
                    if (step == null) {
                        emptyProbes++;
                        h.assertFalse(search.exhausted(), "No site despite the safe fallback; actor="+at+", blocked legs="+blocked);
                        return;
                    }
                    var movement=walker.move(tutor,step,null);
                    if (movement == ExcursionTravel.Motion.BLOCKED) {
                        blocked++;
                        if (blocked==1) { firstBlocked=step; firstFailureTick=w.getGameTime(); }
                        if (blocked==2) { secondBlocked=step; firstToSecond=w.getGameTime()-firstFailureTick; }
                        search.scoutBlocked(w,tutor.blockPosition(),step,w.getGameTime());
                        step=null;
                    } else {
                        h.assertTrue(movement != ExcursionTravel.Motion.ARRIVED, "An unscalable cliff is not a successful leg");
                    }
                } catch (RuntimeException | Error e) { close(); throw e; }
            }
        }
        var walk = new Walk();
        h.onEachTick(walk);
        h.runAfterDelay(2180, () -> {
            if (!walk.done) {
                String detail="actor="+tutor.blockPosition()+", guide="+guide+", step="+walk.step
                        +", blocked legs="+walk.blocked+", empty probes="+walk.emptyProbes+", explore="+search.waitingForTerrain();
                walk.close(); h.fail("Cliff walker did not finish: "+detail);
            }
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldBoundaries", skyAccess = true)
    public static void preferSuitableLoneTreeOnlyAfterTheTeacherHasWalkedEighty(GameTestHelper h) {
        var w = h.getLevel();
        BlockPos first = h.absolutePos(new BlockPos(20, 2, 36)), second = first.south(16), gate = first.north(80);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "FieldGuide"));
        p.moveTo(Vec3.atBottomCenterOf(second)); // The scout is ahead of the actual leader.
        var plan = village(h, gate);
        var saved = GraduationField.Memory.read(w);
        try {
            w.getDataStorage().set("jobless_graduation_field", null);
            meadow(w, first);
            meadow(w, second);
            oak(w, second.east(2));
            var search = new GraduationField.Search(gate, List.of(first, second));
            h.assertTrue(survey(search, w, p, plan, gate.south(79)) == null && !search.exhausted(),
                    "The scout and a complete survey pass cannot stop the teacher at 79");
            var at80 = survey(search, w, p, plan, first);
            h.assertTrue(at80 != null && !at80.plant() && at80.root().equals(second.east(2)),
                    "At 80 a qualifying lone tree wins over an already-surveyed equally suitable bare plot");
            w.setBlockAndUpdate(second.offset(-5, 0, 3), Blocks.DIRT.defaultBlockState());
            w.setBlockAndUpdate(second.offset(-5, 1, 3), Blocks.GRASS_BLOCK.defaultBlockState());
            var flat = survey(new GraduationField.Search(gate, List.of(first, second)), w, p, plan, second);
            h.assertTrue(flat != null && flat.plant() && flat.centre().equals(first),
                    "The steeper natural tree does not bypass the same scenic threshold as a planted oak");
        } finally {
            w.getDataStorage().set("jobless_graduation_field", saved);
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldFallback", skyAccess = true)
    public static void safeFallbackAtTwoHundredOrFinishWithNoSite(GameTestHelper h) {
        var w = h.getLevel();
        BlockPos first = h.absolutePos(new BlockPos(20, 2, 36)), gate = first.north(80);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "FieldLimit"));
        p.moveTo(Vec3.atBottomCenterOf(first));
        var plan = village(h, gate);
        var saved = GraduationField.Memory.read(w);
        try {
            w.getDataStorage().set("jobless_graduation_field", null);
            meadow(w, first);
            w.setBlockAndUpdate(first.west(6), Blocks.DIRT.defaultBlockState());
            w.setBlockAndUpdate(first.west(6).above(), Blocks.GRASS_BLOCK.defaultBlockState());
            var band=new GraduationField.Rules(GraduationField.Arc.SOUTH_CONE,200,false,0);
            var search = new GraduationField.Search(gate, List.of(first),band);
            h.assertTrue(survey(search, w, p, plan, gate.south(199)) == null && !search.exhausted(),
                    "Finishing all survey rows at 199 does not release a safe but less scenic fallback");
            h.assertTrue(search.direction(gate.south(199)).getZ() > gate.getZ()+200,
                    "The next walking leg can cross 200 despite navigation arrival tolerance");
            var fallback = survey(search, w, p, plan, gate.south(200));
            h.assertTrue(fallback != null && fallback.relief() == 2 && fallback.centre().equals(first),
                    "At exactly 200 a previously observed safe fallback is available");
            w.setBlockAndUpdate(first.below(), Blocks.FARMLAND.defaultBlockState());
            h.assertTrue(GraduationField.tryEstablish(p, plan, fallback, true).site() == null && noOak(w, fallback.root()),
                    "Even the fallback must pass a fresh safety check");
            search.reject(fallback);
            h.assertTrue(survey(search, w, p, plan, gate.south(200)) == null && search.exhausted(),
                    "Exhaustion after the last unsafe fallback releases the caller through no_site");

            var farGate = gate.offset(900000, 0, 900000);
            var farSite = farGate.south(80);
            var unseen = new GraduationField.Search(farGate, List.of(farSite),band);
            var remote = new ChunkPos(farSite);
            h.assertTrue(w.getChunkSource().getChunkNow(remote.x,remote.z) == null
                            && survey(unseen, w, p, plan, farGate.south(199)) == null
                            && unseen.waitingForTerrain() && !unseen.exhausted(),
                    "Before the outer marker, unknown terrain leaves time for the scout to explore");
            h.assertTrue(survey(unseen, w, p, plan, farGate.south(200)) == null && unseen.waitingForTerrain() && !unseen.exhausted()
                            && w.getChunkSource().getChunkNow(remote.x,remote.z) == null,
                    "Reaching the range limit cannot certify an unseen field unsafe or request its chunk");
        } finally {
            w.getDataStorage().set("jobless_graduation_field", saved);
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationFieldStances", skyAccess = true)
    public static void offsetTreeUsesACompleteSafeStandingFootprint(GameTestHelper h) {
        var w = h.getLevel();
        BlockPos centre = h.absolutePos(new BlockPos(20, 2, 36)), root = centre.offset(6, 0, -6);
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "FieldStances"));
        meadow(w, centre);
        var flat = GraduationField.inspect(w, p, centre, null);
        h.assertTrue(flat != null && flat.face() == Direction.EAST, "Flat control uses its first face");
        BlockPos hoof = flat.horse().offset(1, -1, 1);
        w.setBlock(hoof.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        w.removeBlock(hoof, false);
        var supported = GraduationField.inspect(w, p, centre, null);
        h.assertTrue(supported != null && supported.face() != flat.face()
                        && w.getBlockState(flat.horse().below()).is(Blocks.GRASS_BLOCK),
                "One unsupported corner of the horse's real footprint changes its mark even with a safe centre");
        w.setBlock(hoof, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        oak(w, root);
        // The old preferred east face places the demonstration mark (+9,-9) outside the surveyed disk.
        BlockPos path = centre.offset(9, -1, -9);
        w.setBlockAndUpdate(path, Blocks.DIRT_PATH.defaultBlockState());
        var site = GraduationField.inspect(w, p, centre, root);
        h.assertTrue(site != null && !site.plant() && site.face() != Direction.EAST
                        && site.teacher().distToLowCornerSqr(centre.getX(), centre.getY(), centre.getZ()) <= 100
                        && w.getBlockState(site.teacher().below()).is(Blocks.GRASS_BLOCK)
                        && w.getBlockState(path).is(Blocks.DIRT_PATH),
                "A lone tree near the edge uses a different safe face without altering the path");
        h.succeed();
    }

    /** Only the fixture owns these expiring leases. Keep the root's chunk and unload its neighbour
     * after a successful survey; neither inspect nor establish is allowed to bring the neighbour back. */
    private static final TicketType<ChunkPos> FIELD_FIXTURE =
            TicketType.create("jr_field_unload_test", Comparator.comparingLong(ChunkPos::toLong), 20000);

    @GameTest(template = "empty", batch = "graduationFieldUnload", skyAccess = true, timeoutTicks = 20000)
    public static void unloadedCrownNeighbourPreventsAllWrites(GameTestHelper h) {
        var w = h.getLevel();
        var chunks = w.getChunkSource();
        var test = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        var rootChunk = new ChunkPos(test.x + 32, test.z);
        var crownChunk = new ChunkPos(rootChunk.x + 1, rootChunk.z);
        BlockPos centre = new BlockPos(rootChunk.getMaxBlockX() - 2, h.absolutePos(new BlockPos(0,2,0)).getY(),
                rootChunk.getMiddleBlockZ());
        var p = new FakePlayer(w, new GameProfile(UUID.randomUUID(), "CrownBorder"));
        p.moveTo(Vec3.atBottomCenterOf(centre.west(6)));
        var plan = village(h, centre.north(80));
        var former = GraduationField.Memory.read(w);
        class Fixture implements Runnable {
            GraduationField.Site selected;
            final HashMap<BlockPos, BlockState> retained = new HashMap<>();
            boolean done;

            void close() {
                done = true;
                chunks.removeRegionTicket(FIELD_FIXTURE, rootChunk, 2, rootChunk);
                chunks.removeRegionTicket(FIELD_FIXTURE, rootChunk, 0, rootChunk);
                w.getDataStorage().set("jobless_graduation_field", former);
            }

            @Override public void run() {
                if (done) return;
                try {
                    if (selected == null) {
                        if (!NpcLoadedChunks.ready(w, new net.minecraft.world.phys.AABB(centre).inflate(15,0,15))) return;
                        meadow(w, centre);
                        selected = GraduationField.inspect(w, p, centre, null);
                        h.assertTrue(selected != null && selected.plant()
                                        && selected.root().getX() == rootChunk.getMaxBlockX(),
                                "Both chunks are live and this particular tree straddles the boundary");
                        w.setBlockAndUpdate(selected.root().offset(1,4,0), Blocks.CHEST.defaultBlockState());
                        for (BlockPos at : BlockPos.betweenClosed(selected.root().offset(-2,0,-2), selected.root().offset(0,7,2)))
                            retained.put(at.immutable(), w.getBlockState(at));
                        chunks.removeRegionTicket(FIELD_FIXTURE, rootChunk, 2, rootChunk);
                    } else {
                        if (chunks.getChunkNow(crownChunk.x, crownChunk.z) != null) return;
                        var kept = chunks.getChunkNow(rootChunk.x, rootChunk.z);
                        h.assertTrue(kept != null, "The root side stays fully loaded");
                        h.assertTrue(GraduationField.tryEstablish(p, plan, selected, true).site() == null,
                                "Losing the inspected neighbour invalidates the old proposal");
                        h.assertTrue(retained.entrySet().stream().allMatch(e -> kept.getBlockState(e.getKey()).equals(e.getValue()))
                                        && chunks.getChunkNow(crownChunk.x, crownChunk.z) == null,
                                "The loaded half is unchanged and checking the crown never reloads the missing half");
                        close();
                        h.succeed();
                    }
                } catch (RuntimeException | Error e) { close(); throw e; }
            }
        }
        var fixture = new Fixture();
        chunks.addRegionTicket(FIELD_FIXTURE, rootChunk, 0, rootChunk);
        chunks.addRegionTicket(FIELD_FIXTURE, rootChunk, 2, rootChunk);
        h.onEachTick(fixture);
        h.runAfterDelay(19950, () -> {
            if (!fixture.done) {
                boolean rootLoaded = chunks.getChunkNow(rootChunk.x, rootChunk.z) != null;
                boolean crownLoaded = chunks.getChunkNow(crownChunk.x, crownChunk.z) != null;
                fixture.close();
                h.fail("Field boundary fixture timed out: surveyed=" + (fixture.selected != null)
                        + ", root FULL=" + rootLoaded + ", crown FULL=" + crownLoaded);
            }
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationOverland", skyAccess = true)
    public static void sampledRouteFindsDryWayAroundAPond(GameTestHelper h) {
        ServerLevel w = h.getLevel();
        BlockPos start = h.absolutePos(new BlockPos(10, 2, 12));
        BlockPos finish = start.south(64);
        for (int x = -8; x <= 26; x++) {
            for (int z = -4; z <= 70; z++) {
                boolean pond = z >= 25 && z <= 34 && x <= 12;
                var pos = start.offset(x, -1, z);
                w.setBlock(pos, (pond ? Blocks.WATER : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
            }
        }
        var route = new MeadowApproach(start, finish, java.util.Set.of());
        boolean detoured = false, reached = false;
        for (int tick = 0; tick < 200 && !reached && !route.failed(); tick++) {
            route.survey(w);
            BlockPos at;
            while ((at = route.next()) != null) {
                if (at.getZ() >= start.getZ() + 20
                        && at.getZ() <= start.getZ() + 40
                        && (at.getX() > start.getX() + 12 || at.getX() < start.getX() - 8))
                    detoured = true;
                h.assertTrue(
                        w.getFluidState(at.below()).isEmpty(), "The waypoint is on dry ground");
                reached |= at.distManhattan(finish) <= 9;
            }
        }
        h.assertTrue(
                detoured && reached,
                "Routes across a dry bank instead of aiming the horse straight through the pond");
        h.succeed();
    }

    static void meadow(ServerLevel w, BlockPos centre) {
        for (int x = -12; x <= 12; x++)
            for (int z = -12; z <= 12; z++) {
                BlockPos floor = centre.offset(x, -1, z);
                w.setBlock(floor, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                for (int y = 1; y <= 11; y++)
                    w.setBlock(floor.above(y), Blocks.AIR.defaultBlockState(), 2);
            }
    }

    static BuenaVillagePlan village(GameTestHelper h, BlockPos gate) {
        ServerLevel w = h.getLevel();
        var result = BuenaVillagePlan.assess(14, gate.getX() - 88, gate.getZ() - 175, BlockPos.ZERO,
                BuenaVillageLayout.load(w.getServer().getResourceManager(), w.getStructureManager()),
                (x,z) -> new BuenaVillagePlan.Column(gate.getY() - 1, true), w.getMinBuildHeight(), w.getMaxBuildHeight());
        h.assertTrue(result != null, "Flat fixture has a valid village");
        return result;
    }

    private static GraduationField.Site survey(GraduationField.Search search, ServerLevel w, FakePlayer p,
                                                BuenaVillagePlan plan, BlockPos teacher) {
        GraduationField.Site site = null;
        for (int i = 0; i < 8 && site == null && !search.exhausted(); i++)
            site = search.poll(w, p, plan, teacher);
        return site;
    }

    static void oak(ServerLevel w, BlockPos root) {
        w.setBlock(root.below(), Blocks.DIRT.defaultBlockState(), 2);
        for (int y = 0; y < 4; y++) w.setBlock(root.above(y), Blocks.OAK_LOG.defaultBlockState(), 2);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            // The four-log trunk supports this 3x3 crown at vanilla leaf distances 1, 2 and 3.
            w.setBlock(root.offset(x,4,z), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.DISTANCE,1+Math.abs(x)+Math.abs(z)), 2);
    }

    private static boolean noOak(ServerLevel w, BlockPos root) {
        for (BlockPos pos : BlockPos.betweenClosed(root.offset(-2,0,-2), root.offset(2,7,2))) {
            var state = w.getBlockState(pos);
            if (state.is(Blocks.OAK_LOG) || state.is(Blocks.OAK_LEAVES)) return false;
        }
        return true;
    }

    private GraduationFieldGameTests() {}
}
