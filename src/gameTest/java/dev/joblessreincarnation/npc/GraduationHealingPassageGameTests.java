package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.NpcDialoguePayload;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationHealingPassageGameTests {
    private enum Case { STUDENT, LAST_STEP, WALL, DEADLINE, TOWARD_TREE, AWAY_TREE, HEAL_PLAYER, HEAL_WALL, HEAL_DEADLINE;
        boolean duringHealing() { return this==TOWARD_TREE || this==AWAY_TREE || this==HEAL_PLAYER || this==HEAL_WALL || this==HEAL_DEADLINE; }
        boolean shove() { return this==TOWARD_TREE || this==AWAY_TREE; }
    }
    private enum Stage { PICKUP, WALK, TIE, DEMONSTRATE, RESCUE }

    @GameTest(template="graduation_road",batch="graduationHealingStudent",skyAccess=true,timeoutTicks=1800)
    public static void studentClearsTheActualHorseFlankAndTheTutorThenHeals(GameTestHelper h) { run(h,Case.STUDENT); }

    @GameTest(template="graduation_road",batch="graduationHealingLastStep",skyAccess=true,timeoutTicks=1800)
    public static void onlyTheBystanderInTheFinalWalkingLineIsAskedToMove(GameTestHelper h) { run(h,Case.LAST_STEP); }

    @GameTest(template="graduation_road",batch="graduationHealingWall",skyAccess=true,timeoutTicks=1800)
    public static void aChangedHealingSurfaceCannotBeClassifiedAsAWaitingStudent(GameTestHelper h) { run(h,Case.WALL); }

    @GameTest(template="graduation_road",batch="graduationHealingDeadline",skyAccess=true,timeoutTicks=1800)
    public static void persistentOccupancyDoesNotExtendTheAbsoluteLessonDeadline(GameTestHelper h) { run(h,Case.DEADLINE); }

    @GameTest(template="graduation_road",batch="graduationHealingTreewardShove",skyAccess=true,timeoutTicks=1800)
    public static void horsePushedTowardItsTreeCanTurnBackAndCompleteHealing(GameTestHelper h) { run(h,Case.TOWARD_TREE); }

    @GameTest(template="graduation_road",batch="graduationHealingOutwardShove",skyAccess=true,timeoutTicks=1800)
    public static void horsePushedAwayFromItsTreeAlsoCorrectsOnItsFeet(GameTestHelper h) { run(h,Case.AWAY_TREE); }

    @GameTest(template="graduation_road",batch="graduationHealingContactPlayer",skyAccess=true,timeoutTicks=1800)
    public static void realMidHealingOccupancyPausesContactAndTheOwnerThenFinishes(GameTestHelper h) { run(h,Case.HEAL_PLAYER); }

    @GameTest(template="graduation_road",batch="graduationHealingContactWall",skyAccess=true,timeoutTicks=1800)
    public static void aSolidWallDuringHealingStillAbortsWithoutCredit(GameTestHelper h) { run(h,Case.HEAL_WALL); }

    @GameTest(template="graduation_road",batch="graduationHealingContactDeadline",skyAccess=true,timeoutTicks=1800)
    public static void anOccupiedHealingPhaseStillHonoursItsAbsoluteDeadline(GameTestHelper h) { run(h,Case.HEAL_DEADLINE); }

    private static final class Student extends FakePlayer {
        int prompts, blockedMessages;
        Student(ServerLevel w,String name) {
            super(w,new GameProfile(UUID.randomUUID(),name));
            connection=new ServerGamePacketListenerImpl(server,new Connection(PacketFlow.SERVERBOUND),this,
                    CommonListenerCookie.createInitial(getGameProfile(),false)) {
                @Override public void send(Packet<?> packet) { read(packet); }
                @Override public void send(Packet<?> packet,PacketSendListener listener) { read(packet); }
            };
        }
        private void read(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof NpcDialoguePayload d
                    && d.mode()==NpcDialoguePayload.Mode.NARRATION) {
                if (DialogueChannelChecks.hasPage(d,"message.jobless_reincarnation.graduation.trip.step_aside")) prompts++;
                if (DialogueChannelChecks.hasPage(d,"message.jobless_reincarnation.graduation.trip.field_blocked")) blockedMessages++;
            }
        }
    }

    private static void run(GameTestHelper h,Case variant) {
        var f=new ExcursionTestVillage(h);
        var w=f.world;
        var student=new Student(w,"FlankStudent");
        var observer=new Student(w,"FlankWitness");
        try {
            f.install();
            f.viewer=student;
            student.moveTo(Vec3.atBottomCenterOf(f.home));
            observer.moveTo(Vec3.atBottomCenterOf(f.home.west(2)));
            w.addNewPlayer(student);
            w.addNewPlayer(observer);
            var centre=f.gate.south(14);
            GraduationFieldGameTests.meadow(w,centre);
            var root=centre.east(2);
            GraduationFieldGameTests.oak(w,root);
            var site=GraduationField.inspect(w,student,centre,root);
            h.assertTrue(site!=null,"A real oak and its original horse/tutor marks must pass the survey");
            var calendar=GraduationExamData.get(w);
            long token=1;
            if (variant.duringHealing()) {
                var who=student.getUUID();
                h.assertTrue(calendar.inviteOnce(who) && calendar.accept(who,calendar.entry(who).revision(),w.getDayTime()),
                        "Book the owner of this healing demonstration");
                w.setDayTime(calendar.entry(who).day()*24000+20);
                h.assertTrue(calendar.meet(who,w.getDayTime(),GraduationJourney.atGate(f.teacher)),
                        "The owner meets the original tutor at the actual gate");
                token=calendar.consumeDeparture(who,w.getDayTime());
                h.assertTrue(token>0,"Final credit requires the actual departure token");
            }
            var trip=UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w,trip,f.teacher,f.horse),"Acquire the original pair");
            var director=new GraduationExcursion.Session(w,GraduationJourney.villagePlan(w),trip,student.getUUID(),token);
            director.site=site;
            director.tree=new GraduationScenePayload.Tree(site.strike(),site.face(),Block.getId(w.getBlockState(site.strike())),site.knot());

            class Visit implements Runnable {
                Stage stage=Stage.PICKUP;
                Vec3 mark;
                int waiting, attemptsAtWait, wallTicks;
                boolean placed, cleared;
                boolean rainImpulse, sampledShove, contactNudge, corrected;
                int lostAtWait;
                long enteredCure=-1, occupiedAt=-1, clearedAt=-1;
                final Vec3 tether=Vec3.atBottomCenterOf(site.horse());
                BlockPos wall;
                final Student blocker=variant==Case.LAST_STEP ? observer : student;
                final Student clearPlayer=blocker==student ? observer : student;

                void close() {
                    if(wall!=null) for(int dy=0;dy<3;dy++) w.removeBlock(wall.above(dy),false);
                    observer.discard(); f.close();
                }
                void next(ExcursionTravel.Motion motion, Stage next) {
                    h.assertTrue(motion!=ExcursionTravel.Motion.BLOCKED,"The real setup walk must reach "+next);
                    if(motion==ExcursionTravel.Motion.ARRIVED) stage=next;
                }
                Vec3 aside(double offset) {
                    return mark.relative(site.face(),offset).relative(site.face().getCounterClockWise().getOpposite(),1.4);
                }
                Vec3 liveMark() {
                    return new Vec3(f.horse.getX(),ExcursionFeet.feet(f.horse).getY(),f.horse.getZ())
                            .relative(site.face().getCounterClockWise(),(f.horse.getBbWidth()+f.teacher.getBbWidth())*.5+.062);
                }
                @Override public void run() {
                    if(f.closed) return;
                    try {
                        switch(stage) {
                            case PICKUP -> next(ExcursionTravel.pickup(w,trip),Stage.WALK);
                            case WALK -> next(ExcursionTravel.walk(w,trip,site.approach(),site.horse()),Stage.TIE);
                            case TIE -> next(ExcursionTravel.stageTether(w,trip,site),Stage.DEMONSTRATE);
                            case DEMONSTRATE -> {
                                next(ExcursionTravel.takeDemonstrationMark(w,trip,site),Stage.RESCUE);
                                if(stage!=Stage.RESCUE) return;
                                mark=liveMark();
                                clearPlayer.moveTo(aside(1.9));
                                blocker.moveTo(aside(2.9));
                                director.rescueFrom=f.teacher.position();
                                if (variant.duringHealing()) {
                                    // Standardise the starting tether pose, then apply a real velocity impulse in RAIN.
                                    f.horse.moveTo(tether);
                                    f.horse.setDeltaMovement(Vec3.ZERO);
                                    f.horse.setOnGround(true);
                                    director.phase(Phase.RAIN,w.getGameTime()-GraduationScenePayload.RAIN_TICKS+12);
                                } else director.phase(Phase.RESCUE,w.getGameTime());
                            }
                            case RESCUE -> { if (variant.duringHealing()) checkHealing(); else check(); }
                        }
                    } catch(RuntimeException|Error failure) { close(); throw failure; }
                }
                void checkHealing() {
                    long now=w.getGameTime();
                    var flank=site.face().getCounterClockWise();
                    var shoveSide=variant==Case.TOWARD_TREE ? site.face().getOpposite() : site.face();
                    if (director.phase==Phase.RAIN && variant.shove() && !rainImpulse) {
                        director.perform(w,student,f.teacher,f.horse,now);
                        f.horse.setDeltaMovement(Vec3.atLowerCornerOf(shoveSide.getNormal()).scale(.41));
                        rainImpulse=true;
                        return;
                    }
                    if (rainImpulse && !sampledShove && f.horse.position().distanceTo(tether)>.32) {
                        double signed=f.horse.position().subtract(tether).dot(Vec3.atLowerCornerOf(shoveSide.getNormal()));
                        h.assertTrue(signed>.32 && signed<=.50,"Rain physically displaced the original horse in the required direction: "+signed);
                        f.horse.setDeltaMovement(0,f.horse.getDeltaMovement().y,0);
                        sampledShove=true;
                    }
                    boolean curing=director.phase==Phase.HEALING;
                    if (curing && enteredCure<0) enteredCure=director.phaseStart;
                    if (curing && !variant.shove() && occupiedAt<0 && now-enteredCure>=18) {
                        mark=liveMark();
                        Vec3 side=Vec3.atLowerCornerOf(site.face().getNormal());
                        if (f.teacher.position().subtract(mark).dot(side)<0) side=side.scale(-1);
                        student.moveTo(f.teacher.position().add(side.scale(.62)));
                        h.assertTrue(!f.teacher.getBoundingBox().intersects(student.getBoundingBox())
                                        && !ExcursionTravel.healingApproachPlayers(w,trip,site,f.teacher,f.horse).contains(student),
                                "A student with a 0.02-block gap beside the settled tutor does not stop healing");
                        student.moveTo(f.teacher.position().add(side.scale(.58)));
                        h.assertTrue(f.teacher.getBoundingBox().intersects(student.getBoundingBox())
                                        && ExcursionTravel.healingApproachPlayers(w,trip,site,f.teacher,f.horse).contains(student),
                                "A 0.02-block overlap of the actual bodies is a real healing obstruction");
                        occupiedAt=now;
                        lostAtWait=director.lostContactTicks;
                    } else if (occupiedAt>=0 && clearedAt<0 && wall==null) {
                        if (variant==Case.HEAL_WALL && now-occupiedAt==5) {
                            wall=BlockPos.containing(liveMark());
                            for(int dy=0;dy<3;dy++) w.setBlock(wall.above(dy),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
                        } else if (variant==Case.HEAL_DEADLINE && now-occupiedAt==5) {
                            director.phaseStart=now-GraduationStormCasting.TURN_TICKS;
                        } else if (now-occupiedAt<225) {
                            // This student continues to stand on the mark even if ordinary entity
                            // pushing has edged the tutor outside her contact tolerance.
                            student.moveTo(liveMark().relative(site.face(),.35));
                            student.setDeltaMovement(Vec3.ZERO);
                        } else {
                            student.moveTo(aside(3.1));
                            clearedAt=now;
                        }
                    }

                    director.perform(w,student,f.teacher,f.horse,now);
                    if (variant.shove() && director.phase==Phase.RESCUE && now==director.phaseStart) {
                        h.assertTrue(sampledShove && f.horse.position().distanceTo(tether)>.32
                                        && ExcursionFeet.standing(f.horse),
                                "The original horse has settled on the offset, supported feet before the tutor approaches");
                    }
                    if (director.phase==Phase.RETURNING) {
                        h.assertTrue((variant==Case.HEAL_WALL || variant==Case.HEAL_DEADLINE) && student.blockedMessages==1
                                        && !calendar.demonstrationSeen(student.getUUID()) && observer.prompts==0,
                                "Real terrain failure or the hard deadline ends healing without awarding the demonstration: "+variant);
                        close(); h.succeed(); return;
                    }
                    if (curing && occupiedAt>=0 && clearedAt<0 && wall==null) {
                        waiting++;
                        h.assertTrue(director.phase==Phase.HEALING && director.lostContactTicks==lostAtWait
                                        && !calendar.demonstrationSeen(student.getUUID()) && observer.prompts==0
                                        && student.prompts==1+(waiting-1)/200,
                                "Waiting for the actual student spends no lost-contact ticks, gives no credit and throttles the private hint");
                    }
                    if (wall!=null) {
                        wallTicks++;
                        h.assertTrue(director.phase==Phase.HEALING && director.lostContactTicks>lostAtWait
                                        && wallTicks<=60 && student.prompts==1 && !calendar.demonstrationSeen(student.getUUID()),
                                "A stone pillar spends the physical contact budget even with a player present");
                    }
                    if (curing && variant.shove() && !contactNudge && now-enteredCure>=10) {
                        h.assertTrue(sampledShove && f.horse.position().distanceTo(tether)>.3
                                        && f.teacher.position().distanceTo(liveMark())<=.05 && f.teacher.hasLineOfSight(f.horse)
                                        && ExcursionFeet.standing(f.teacher) && ExcursionFeet.standing(f.horse),
                                "The original tutor can maintain real contact with the safe, slightly displaced horse");
                        // Move the tutor away from that actual flank so replacement contact really
                        // requires the horse's own corrective turn and walk before she can resume.
                        f.teacher.setDeltaMovement(Vec3.atLowerCornerOf(flank.getNormal()).scale(.38));
                        contactNudge=true;
                    }
                    if (contactNudge && f.horse.position().distanceTo(tether)<=.14) corrected=true;
                    if (director.phase==Phase.HANDOFF) {
                        h.assertTrue(calendar.demonstrationSeen(student.getUUID()) && !calendar.demonstrationSeen(observer.getUUID())
                                        && f.teacher.position().distanceTo(liveMark())<=.05 && f.teacher.hasLineOfSight(f.horse)
                                        && Math.abs(f.teacher.getY()-f.horse.getY())<=.35 && ExcursionFeet.standing(f.teacher)
                                        && ExcursionFeet.standing(f.horse) && w.getEntity(f.horse.getUUID())==f.horse
                                        && w.getEntity(f.teacher.getUUID())==f.teacher && observer.prompts==0,
                                "Only the living owner receives credit after the original pair physically reconnects");
                        if (variant.shove()) h.assertTrue(sampledShove && contactNudge && corrected && student.prompts==0,
                                "The original horse really recovered its displaced axis before handoff: "+variant+", horse="+f.horse.position());
                        else h.assertTrue(waiting==225 && clearedAt>=0 && student.prompts==2
                                        && now-enteredCure>=GraduationScenePayload.HEAL_TICKS+waiting,
                                "The occupied interval cannot replace any of the 110 actual healing ticks");
                        close(); h.succeed();
                    }
                }

                void check() {
                    long now=w.getGameTime();
                    if(!placed) {
                        double gap=f.teacher.position().distanceTo(mark);
                        if(variant!=Case.LAST_STEP || gap>1.25 && gap<=1.9) {
                            Vec3 point=variant==Case.LAST_STEP
                                    ? mark.add(f.teacher.position().subtract(mark).normalize().scale(.91))
                                    : mark.relative(site.face().getOpposite(),.514).relative(site.face().getCounterClockWise(),.053);
                            blocker.moveTo(point);
                            placed=true;
                            attemptsAtWait=director.rescueAttempts;
                        }
                    }
                    if(placed && !cleared && waiting==225 && (variant==Case.STUDENT || variant==Case.LAST_STEP)) {
                        blocker.moveTo(aside(3.1));
                        cleared=true;
                    }
                    if(placed && waiting==5 && variant==Case.WALL && wall==null) {
                        wall=BlockPos.containing(mark);
                        for(int dy=0;dy<3;dy++) w.setBlock(wall.above(dy),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
                    }
                    if(wall!=null) wallTicks++;
                    if(placed && waiting==5 && variant==Case.DEADLINE)
                        director.phaseStart=now-GraduationStormCasting.TURN_TICKS;
                    director.perform(w,student,f.teacher,f.horse,now);
                    if(director.phase==Phase.RETURNING) {
                        h.assertTrue((variant==Case.WALL && wallTicks<=181 || variant==Case.DEADLINE) && waiting==5 && student.blockedMessages==1,
                                "A real wall or the absolute deadline still sends the original pair home");
                        close(); h.succeed(); return;
                    }
                    if(wall!=null) {
                        h.assertTrue(director.phase==Phase.RESCUE && director.rescueAttempts==attemptsAtWait+wallTicks
                                        && director.rescueAttempts<=180 && blocker.prompts==1 && clearPlayer.prompts==0,
                                "A solid pillar spends the ordinary physical budget and produces no further player-wait cues");
                        return;
                    }
                    if(placed && !cleared) {
                        waiting++;
                        h.assertTrue(director.phase==Phase.RESCUE && director.rescueAttempts==attemptsAtWait
                                        && blocker.prompts==1+(waiting-1)/200 && clearPlayer.prompts==0,
                                "Only the blocking player gets throttled cues and occupied ticks do not exhaust the 180 active attempts: "
                                        +variant+", wait="+waiting+", attempts="+director.rescueAttempts+", expected="+attemptsAtWait
                                        +", blockerCues="+blocker.prompts+", bystanderCues="+clearPlayer.prompts);
                    }
                    if(director.phase==Phase.HEALING) {
                        h.assertTrue(cleared && waiting==225 && clearPlayer.prompts==0 && blocker.prompts==2
                                        && f.teacher.position().distanceTo(mark)<=.05 && f.teacher.hasLineOfSight(f.horse)
                                        && f.teacher.position().subtract(director.rescueFrom).horizontalDistance()>=1.8
                                        && w.getEntity(f.teacher.getUUID())==f.teacher && w.getEntity(f.horse.getUUID())==f.horse,
                                "After the player moves, the original tutor walks to her real 0.05-block contact before healing");
                        close(); h.succeed(); return;
                    }
                    h.assertTrue(director.phase==Phase.RESCUE,"No handoff or healing can skip the contact walk");
                }
            }
            var visit=new Visit();
            h.onEachTick(visit);
            h.runAfterDelay(1750,()->{if(!f.closed){var stage=visit.stage;visit.close();h.fail("Healing obstruction: "+variant+", stage="+stage);}});
        } catch(RuntimeException|Error failure) { observer.discard(); f.close(); throw failure; }
    }

    private GraduationHealingPassageGameTests() {}
}
