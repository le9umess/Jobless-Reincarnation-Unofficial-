package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModAttachments;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationGroupRecoveryGameTests {
    @GameTest(template="graduation_road",batch="graduationGroupRejoined",skyAccess=true,timeoutTicks=1200)
    public static void directorKeepsTheMeadowAndBearingAfterTheTutorWalksBack(GameTestHelper h) { run(h,false,false); }

    @GameTest(template="graduation_road",batch="graduationGroupConfirmedSite",skyAccess=true,timeoutTicks=3600)
    public static void aReunionAfterTheRealFieldHandoffKeepsTheConfirmedSite(GameTestHelper h) { run(h,false,true); }

    @GameTest(template="graduation_road",batch="graduationGroupRaisedLeg",skyAccess=true,timeoutTicks=1200)
    public static void theRejoinedPairCanUseANewReachableFloorInTheSameColumn(GameTestHelper h) {
        var test=new Recovery(h,false,false);
        test.raisedApproach=true;
        run(h,test,1160);
    }

    @GameTest(template="graduation_road",batch="graduationGroupSeparated",skyAccess=true,timeoutTicks=1200)
    public static void directorPrivatelyReturnsTheSeparatedPairWithoutStartingTheLesson(GameTestHelper h) { run(h,true,false); }

    private static void run(GameTestHelper h,boolean sealed,boolean afterHandoff) {
        run(h,new Recovery(h,sealed,afterHandoff),afterHandoff ? 3540 : 1160);
    }

    static void run(GameTestHelper h,Recovery test,int timeout) {
        try {
            test.start();
            h.onEachTick(()->{
                if(test.v.closed) return;
                try { test.tick(); } catch(RuntimeException|Error e) { test.close(); throw e; }
            });
            h.runAfterDelay(timeout,()->{
                if (!test.v.closed) {
                    String state=test.stage+" tutor="+test.v.teacher.position()+" horse="+test.v.horse.position()+" leg="+test.session.step;
                    test.close(); h.fail("The director did not resolve the held group: "+state);
                }
            });
        } catch(RuntimeException|Error e) { test.close(); throw e; }
    }

    enum Stage { PICKUP, FOLLOW_TO_FIELD, CENTRE_HORSE, ENTER_LANE, ISSUE, WAIT, ALTERNATE, RETURN }

    static class Recovery {
        final GameTestHelper h;
        final ExcursionTestVillage v;
        final ServerLevel w;
        final boolean sealed,afterHandoff;
        final UUID trip=UUID.randomUUID();
        final ExcursionWalker approach=new ExcursionWalker();
        final ExcursionWalker horseApproach=new ExcursionWalker();
        final GraduationField.Memory oldMemory;
        Stage stage=Stage.PICKUP;
        boolean raisedApproach;
        Student owner,witness;
        GraduationExamData calendar;
        GraduationExcursion.Session session;
        GraduationField.Site remembered,handedSite;
        BlockPos lane,abandoned,alternate;
        Vec3 waitingTutor,waitingHorse,lastTutor,lastHorse,reunited,horseAtReunion;
        long waitStarted;
        SearchState before;

        Recovery(GameTestHelper h,boolean sealed,boolean afterHandoff) {
            this.h=h; this.sealed=sealed; this.afterHandoff=afterHandoff; v=new ExcursionTestVillage(h); w=v.world;
            oldMemory=GraduationField.Memory.read(w);
        }

        void start() {
            v.install();
            w.getDataStorage().set("jobless_graduation_field",null);
            owner=new Student(w,"GroupExaminee"); witness=new Student(w,"GroupWitness");
            owner.moveTo(Vec3.atBottomCenterOf(v.gate.south(2))); witness.moveTo(Vec3.atBottomCenterOf(v.gate.west(8).south(4)));
            v.viewer=owner;
            w.addNewPlayer(owner); w.addNewPlayer(witness);
            owner.setData(ModAttachments.ICICLE_COURSE,new IcicleCourse(4,6));
            owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            calendar=GraduationExamData.get(w);
            var who=owner.getUUID();
            h.assertTrue(calendar.inviteOnce(who) && calendar.accept(who,calendar.entry(who).revision(),w.getDayTime()),"The student has an accepted appointment");
            w.setDayTime(calendar.entry(who).day()*24000+200);
            h.assertTrue(GraduationJourney.atGate(v.teacher) && calendar.markTeacherArrived(who,w.getDayTime())
                            && calendar.meet(who,w.getDayTime(),GraduationJourney.atGate(v.teacher)) && GraduationExam.canDepart(owner,v.teacher),
                    "The original tutor is physically at the gate and only the qualified owner has the departure");
            var plan=GraduationJourney.villagePlan(w);
            BlockPos meadow=v.gate.south(afterHandoff ? 128 : 96);
            if(afterHandoff) for(int x=-11;x<=11;x++) for(int z=27;z<=132;z++)
                w.setBlock(v.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            GraduationFieldGameTests.meadow(w,meadow); GraduationFieldGameTests.oak(w,meadow.east(2));
            remembered=GraduationField.survey(w,owner,plan,meadow,new GraduationField.Rules(GraduationField.Arc.ALL,300,false,0)).site();
            h.assertTrue(remembered!=null && !remembered.plant() && GraduationField.tryEstablish(owner,plan,remembered,false).site()!=null,
                    "A real surveyed natural oak is available as the trip's existing landmark");
            h.assertTrue(ExcursionTravel.begin(w,trip,v.teacher,v.horse),"The registered pair took the outbound trip");
            long token=GraduationExam.consumeDeparture(owner,v.teacher);
            h.assertTrue(token>0 && ExcursionTravel.bindStudent(w,trip,who) && !calendar.canRebook(who,w.getDayTime()),
                    "The one real departure is bound to this student");
            session=new GraduationExcursion.Session(w,plan,trip,who,token);
            owner.moveTo(Vec3.atBottomCenterOf(v.gate.west(6).south(3)));
            lastTutor=v.teacher.position(); lastHorse=v.horse.position();
        }

        void tick() {
            h.assertTrue(lastTutor.distanceToSqr(v.teacher.position())<1.5*1.5 && lastHorse.distanceToSqr(v.horse.position())<1.5*1.5
                            && w.getEntity(v.teacher.getUUID())==v.teacher && w.getEntity(v.horse.getUUID())==v.horse,
                    "The same registered bodies move continuously from the gate");
            lastTutor=v.teacher.position(); lastHorse=v.horse.position();
            long now=w.getGameTime();
            switch(stage) {
                case PICKUP -> {
                    session.outbound(w,owner,v.teacher,v.horse,now);
                    if(session.pickedUp) {
                        lane=ExcursionFeet.feet(v.horse);
                        waitingHorse=v.horse.position();
                        stage=afterHandoff ? Stage.FOLLOW_TO_FIELD : Stage.ENTER_LANE;
                    }
                }
                case FOLLOW_TO_FIELD -> {
                    owner.moveTo(v.teacher.position().add(-5,0,-2));
                    session.outbound(w,owner,v.teacher,v.horse,now);
                    if(session.site==null || session.step==null) return;
                    h.assertTrue(session.site.root().equals(remembered.root()) && session.companionStep==null && session.tree==null
                                    && GraduationField.horizontalDistanceSquared(v.gate,v.teacher.blockPosition())>=80*80
                                    && GraduationField.horizontalDistanceSquared(session.site.approach(),v.teacher.blockPosition())>15*15,
                            "The original group reached the outer marker and the director itself handed over the distant site and its first waypoint");
                    handedSite=session.site;
                    ExcursionTravel.pause(w,trip);
                    lane=ExcursionFeet.feet(v.horse);
                    stage=Stage.CENTRE_HORSE;
                }
                case CENTRE_HORSE -> {
                    // Centre the horse on its own current dry cell by its native fine approach.
                    var result=horseApproach.pose(v.horse,Vec3.atBottomCenterOf(lane),.05,.85);
                    h.assertFalse(result==ExcursionTravel.Motion.BLOCKED,"The original horse can settle on its own current cell");
                    if(result==ExcursionTravel.Motion.ARRIVED) {
                        waitingHorse=v.horse.position();
                        owner.moveTo(Vec3.atBottomCenterOf(lane.west(5).south(3)));
                        stage=Stage.ENTER_LANE;
                    }
                }
                case ENTER_LANE -> {
                    // Stage the separation by an actual native walk after pickup. The test never
                    // repositions either actor or substitutes a synthetic rendezvous receipt.
                    ExcursionFeet.stop(v.horse);
                    var result=approach.pose(v.teacher,Vec3.atBottomCenterOf(lane.east(5).south()),.08,.9);
                    h.assertFalse(result==ExcursionTravel.Motion.BLOCKED,"The tutor can walk from the pickup to the future narrow passage");
                    if (result==ExcursionTravel.Motion.ARRIVED) stage=Stage.ISSUE;
                }
                case ISSUE -> {
                    if(!afterHandoff) session.outbound(w,owner,v.teacher,v.horse,now);
                    if(session.step==null) return;
                    abandoned=session.step;
                    h.assertTrue(session.site==handedSite && session.tree==null && !ExcursionFeet.near(v.teacher,abandoned)
                                    && remembered.centre().atY(0).equals(read(session.search,"steering")),
                            "The director issued the actual approach step and retained the surveyed meadow");
                    ExcursionFeet.stop(v.teacher); ExcursionFeet.stop(v.horse);
                    passage(true);
                    w.setBlock(abandoned,Blocks.STONE.defaultBlockState(),2); w.setBlock(abandoned.above(),Blocks.STONE.defaultBlockState(),2);
                    waitingTutor=v.teacher.position(); before=SearchState.of(session.search); waitStarted=now;
                    var preferred=waitingTutor.add(waitingHorse.subtract(waitingTutor).multiply(1,0,1).normalize().scale(1.8));
                    h.assertTrue(waitingTutor.distanceTo(waitingHorse)>3.5 && waitingTutor.distanceTo(waitingHorse)<=5.5
                                    && v.teacher.hasLineOfSight(v.horse) && ExcursionFeet.standing(v.teacher) && ExcursionFeet.standing(v.horse)
                                    && new ExcursionWalker().followerCell(v.horse,v.teacher,preferred)==null
                                    && ExcursionWalker.canReachFootstep(v.teacher,lane.east(3).south())!=sealed,
                            "The narrower return passage has the intended native route only in the open control");
                    checkSelectedField();
                    stage=Stage.WAIT;
                }
                case WAIT -> {
                    h.assertTrue(v.horse.position().distanceTo(waitingHorse)<.25 && !ExcursionFeet.near(v.teacher,abandoned),
                            "The held horse remains at the original feet and nobody completes the abandoned forward leg");
                    session.outbound(w,owner,v.teacher,v.horse,now);
                    if(session.phase==Phase.LEADING && abandoned.equals(session.step)) return;
                    h.assertTrue(now-waitStarted>=160 && before.equals(SearchState.of(session.search))
                                    && remembered.root().equals(GraduationField.Memory.read(w).root),
                            "The original meadow, rejection counts and compass bearing survive the complete follower window");
                    if (sealed) {
                        h.assertTrue(session.phase==Phase.RETURNING && ExcursionTravel.returning(w) && owner.blocked==1 && witness.blocked==0
                                        && v.teacher.position().distanceTo(waitingTutor)<.3 && v.teacher.distanceToSqr(v.horse)>12.25
                                        && calendar.canRebook(owner.getUUID(),w.getDayTime()),
                                "Unreachable reunion privately ends this departure as blocked and starts the normal return");
                        stage=Stage.RETURN;
                    } else {
                        h.assertTrue(session.phase==Phase.LEADING && !ExcursionTravel.returning(w) && session.step==null && session.site==handedSite
                                        && (!afterHandoff || session.detours.contains(abandoned) && session.approach==null)
                                        && ((Map<?,?>)read(session.search,"failedSteps")).containsKey(abandoned)
                                        && v.teacher.position().distanceTo(waitingTutor)>.5 && v.teacher.distanceToSqr(v.horse)<=12.25
                                        && v.teacher.hasLineOfSight(v.horse) && ExcursionFeet.standing(v.teacher) && !calendar.canRebook(owner.getUUID(),w.getDayTime()),
                                "The tutor genuinely walked back; the director abandoned only that step and kept the same departure");
                        reunited=v.teacher.position(); horseAtReunion=v.horse.position(); stage=Stage.ALTERNATE;
                        if(!afterHandoff) JoblessReincarnation.LOGGER.info("Graduation group recovery reunited trip={} gate={} originalStep={} tutor={} horse={} search={}",trip,v.gate,abandoned,reunited,horseAtReunion,before);
                    }
                    passage(false); // Reopen the side route after the outcome, leaving the abandoned step obstructed.
                    if (raisedApproach) {
                        for(int dx=-2;dx<=2;dx++) for(int dz=-4;dz<=2;dz++) {
                            var tile=abandoned.offset(dx,0,dz);
                            w.setBlock(tile,Blocks.STONE.defaultBlockState(),2);
                            if(dz>=-1) w.setBlock(tile.above(),Blocks.STONE.defaultBlockState(),2);
                        }
                        h.assertTrue(ExcursionTravel.canWalkPrefix(w,abandoned.above(2)),
                                "Two broad one-block steps make the new floor genuinely reachable by both original navigators");
                    }
                }
                case ALTERNATE -> {
                    owner.moveTo(v.teacher.position().add(-5,0,-2));
                    var issued=session.step;
                    session.outbound(w,owner,v.teacher,v.horse,now);
                    if(alternate==null && session.step!=null) {
                        alternate=session.step;
                        if(!afterHandoff) JoblessReincarnation.LOGGER.info("Graduation group recovery alternative issued trip={} tick={} step={} tutor={} horse={} stage={}",trip,now,alternate,v.teacher.position(),v.horse.position(),session.phase);
                        h.assertTrue(session.site==handedSite && !alternate.equals(abandoned) && before.equals(SearchState.of(session.search)),
                                "The same scout issues a different leg toward the same real meadow");
                        if (!afterHandoff) {
                            boolean sameColumn=alternate.getX()==abandoned.getX() && alternate.getZ()==abandoned.getZ();
                            h.assertTrue(raisedApproach ? alternate.equals(abandoned.above(2)) : !sameColumn,
                                    "The new native leg skirts a two-high pillar, while a reachable raised street in that column stays available");
                        }
                    }
                    if(alternate!=null && !alternate.equals(session.step)) {
                        var runtime=((Map<?,?>)read(ExcursionTravel.class,null,"RUNTIME")).get(w);
                        JoblessReincarnation.LOGGER.info("Graduation group recovery leg transition trip={} tick={} phase={} previouslyIssued={} observedAlternative={} currentStep={} lastNativeCallTick={} lastNativeBlocked={} nativeGoal={} tutor={} horse={} near={} gapSquared={} standingHorse={} tutorDisplacement={} horseDisplacement={} returning={} privateBlocked={} sameSite={} search={} treeState={}",
                                trip,now,session.phase,issued,alternate,session.step,read(runtime,"lastOutboundTick"),read(runtime,"lastOutboundBlocked"),read(runtime,"teacherTarget"),
                                v.teacher.position(),v.horse.position(),ExcursionFeet.near(v.teacher,alternate),v.teacher.distanceToSqr(v.horse),
                                ExcursionFeet.standing(v.horse),v.teacher.position().distanceTo(reunited),v.horse.position().distanceTo(horseAtReunion),
                                ExcursionTravel.returning(w),owner.blocked,session.site==handedSite,SearchState.of(session.search),session.treeMeeting);
                        h.assertTrue(session.phase==Phase.LEADING && !ExcursionTravel.returning(w) && owner.blocked==0
                                        && ExcursionFeet.near(v.teacher,alternate) && v.teacher.distanceToSqr(v.horse)<=16
                                        && ExcursionFeet.standing(v.horse) && v.teacher.position().distanceTo(reunited)>2
                                        && v.horse.position().distanceTo(horseAtReunion)>.5,
                                "Both original walkers have actually covered the alternate leg and the director has accepted their arrival");
                        succeed();
                    }
                }
                case RETURN -> {
                    session.tick(w);
                    var debt=ExcursionTravelData.existing(w);
                    if(session.phase==Phase.END || debt!=null && debt.returnTicks>0 && v.teacher.position().distanceTo(waitingTutor)>.5) succeed();
                }
            }
        }

        void checkSelectedField() {
            if (!sealed) return;
            // The tree remains, but somebody turned the meadow into a field. This is a
            // definite rejection, unlike an inconclusive cold structure reference.
            w.setBlock(remembered.centre().west(7).below(),Blocks.FARMLAND.defaultBlockState(),2);
            h.assertTrue(session.search.assistanceGround(owner,session.village,remembered,false)==GraduationField.Finding.GROUND,
                    "The old coordinates cannot authorize an assisted move onto cultivated land");
        }

        void passage(boolean build) {
            for(int x=2;x<=12;x++) for(int z=-4;z<=4;z++) {
                if(z==1 && !(sealed && (x==4 || x==10))) continue;
                BlockPos p=lane.offset(x,0,z);
                for(int y=0;y<=5;y++) {
                    if(y==1 || !build && (p.above(y).equals(abandoned) || p.above(y).equals(abandoned.above()))) continue;
                    w.setBlock(p.above(y),(build ? Blocks.STONE : Blocks.AIR).defaultBlockState(),2);
                }
            }
        }

        void succeed() {
            h.assertTrue(owner.noSite==0 && witness.noSite==0 && witness.blocked==0 && session.tree==null
                            && !calendar.demonstrationSeen(owner.getUUID()) && !calendar.passed(owner.getUUID()),
                    "There is no no-site, demonstration, pass or private failure message for a bystander");
            close(); h.succeed();
        }

        void close() {
            if(v.closed) return;
            if(witness!=null) witness.discard();
            w.getDataStorage().set("jobless_graduation_field",oldMemory);
            v.close();
        }
    }

    // A single erroneous failure need not rotate the needle immediately. Observe the director's
    // counters without altering them so the old 'charged once but still looks fine' path fails.
    private record SearchState(int bearing,int failures,int blocked,int completed,int blockedBearings,boolean deferred,BlockPos steering,BlockPos root) {
        static SearchState of(GraduationField.Search s) {
            var steering=(BlockPos)read(s,"steering");
            var retained=(GraduationField.Site)read(s,"remembered");
            return new SearchState((int)read(s,"bearingIndex"),(int)read(s,"failedLegCount"),((Set<?>)read(s,"blockedRoutes")).size(),
                    ((Set<?>)read(s,"completedBearings")).size(),((Set<?>)read(s,"blockedBearings")).size(),
                    ((Map<?,?>)read(s,"routeDeferrals")).containsKey(steering),steering,retained==null ? null : retained.root());
        }
    }

    private static Object read(Object object,String name) {
        return read(object.getClass(),object,name);
    }

    private static Object read(Class<?> type,Object object,String name) {
        try {
            var field=type.getDeclaredField(name); field.setAccessible(true); return field.get(object);
        } catch(ReflectiveOperationException e) { throw new AssertionError(name,e); }
    }

    static final class Student extends FakePlayer {
        int blocked,noSite,atTree;
        NpcDialoguePayload treeNotice;
        Student(ServerLevel level,String name) {
            super(level,new GameProfile(UUID.randomUUID(),name));
            connection=new ServerGamePacketListenerImpl(server,new Connection(PacketFlow.SERVERBOUND),this,
                    CommonListenerCookie.createInitial(getGameProfile(),false)) {
                @Override public void send(Packet<?> p) { record(p); }
                @Override public void send(Packet<?> p,PacketSendListener listener) { record(p); }
            };
        }
        private void record(Packet<?> packet) {
            if(packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload msg
                    && msg.mode()==NpcDialoguePayload.Mode.NARRATION) {
                if(DialogueChannelChecks.hasPage(msg,"message.jobless_reincarnation.graduation.trip.blocked")) blocked++;
                if(DialogueChannelChecks.hasPage(msg,"message.jobless_reincarnation.graduation.trip.no_site")) noSite++;
                if(DialogueChannelChecks.hasPage(msg,GraduationAssistNotices.TREE)) { atTree++; treeNotice=msg; }
            }
        }
    }
}
