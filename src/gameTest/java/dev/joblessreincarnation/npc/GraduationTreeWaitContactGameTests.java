package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationTreeWaitContactGameTests {
    private enum Case { INTERMITTENT, PLAYERS, DUSK }

    @GameTest(template="graduation_road",batch="graduationTreeWaitContact",skyAccess=true,timeoutTicks=1200)
    public static void recoveredShovesDoNotAddUpButAContinuousLostKnotReturnsThePair(GameTestHelper h) {
        run(h,Case.INTERMITTENT);
    }

    @GameTest(template="graduation_road",batch="graduationTreeWaitPlayers",skyAccess=true,timeoutTicks=1200)
    public static void onlyThePeopleStandingOnTheTwoMarksAreAskedToMoveBeforeNormalConfirmation(GameTestHelper h) {
        run(h,Case.PLAYERS);
    }

    @GameTest(template="graduation_road",batch="graduationTreeWaitDusk",skyAccess=true,timeoutTicks=700)
    public static void anOccupiedKnotStillExpiresAtTheOriginalSunset(GameTestHelper h) { run(h,Case.DUSK); }

    private static void run(GameTestHelper h,Case which) {
        GraduationGroupRecoveryGameTests.run(h,new Visit(h,which),which==Case.DUSK ? 660 : 1150);
    }

    private static final class Visit extends GraduationGroupRecoveryGameTests.Recovery {
        final Case which;
        Messages ownerMessages,witnessMessages;
        boolean placed,waiting;
        int ticks,pulses,held,aligned;
        BlockState original;

        Visit(GameTestHelper h,Case which) { super(h,false,false); this.which=which; }

        @Override void start() {
            super.start();
            ownerMessages=new Messages(owner);
            witnessMessages=new Messages(witness);
        }

        @Override void tick() {
            if(!session.pickedUp) { session.outbound(w,owner,v.teacher,v.horse,w.getGameTime()); return; }
            if(!placed) {
                // Controlled start at the real saved oak. The pair transfer is exercised separately;
                // this fixture retains the original actors and the actual park, tie and waiting code.
                session.site=remembered;
                var pair=GraduationPairRescue.prepareField(w,trip,v.teacher,v.horse,remembered,
                        ()->session.site==remembered && session.search.matchesForAssistance(owner,session.village,remembered,false));
                h.assertTrue(pair!=null && session.search.assistedLanding(owner,session.village,remembered,
                                ()->ExcursionTravel.positionForAssistedTether(w,trip,remembered,pair)).site()!=null,
                        "The actual original pair reached the two revalidated marks");
                session.tree=new GraduationScenePayload.Tree(remembered.strike(),remembered.face(),
                        Block.getId(w.getBlockState(remembered.strike())),remembered.knot());
                session.treeMeeting=GraduationExcursion.TreeMeeting.TYING;
                placed=true; return;
            }
            if(!waiting) {
                tickDirector();
                if(session.treeMeeting!=GraduationExcursion.TreeMeeting.WAITING) return;
                h.assertTrue(owner.atTree==1 && witness.atTree==0 && owner.distanceToSqr(v.teacher)>48*48 && v.horse.leaderId()<0,
                        "The original horse is tied and only the distant examinee has the coordinates");
                witness.moveTo(aside());
                waiting=true; return;
            }
            if(which==Case.INTERMITTENT) testContact(); else testPlayers();
        }

        private void tickDirector() {
            Vec3 studentFeet=owner.position(),witnessFeet=witness.position();
            session.tick(w);
            h.assertTrue(studentFeet.equals(owner.position()) && witnessFeet.equals(witness.position()) && witness.atTree==0,
                    "The director cannot relocate the student or bystander or disclose the tree coordinates to the bystander");
        }

        private boolean onMarks() {
            return v.teacher.position().distanceTo(remembered.tetherPose())<=.034 && ExcursionFeet.standing(v.teacher)
                    && v.horse.position().distanceTo(Vec3.atBottomCenterOf(remembered.horse()))<=.14 && ExcursionFeet.standing(v.horse);
        }

        private Vec3 aside() { return remembered.tetherPose().relative(remembered.face().getCounterClockWise(),2.7); }

        private void check(boolean condition,String message) {
            if (!condition) h.fail(message+"; case="+which+", tick="+ticks+", pulse="+pulses+", held="+held+", phase="+session.phase
                    +", contact="+session.lostContactTicks+", tutor="+v.teacher.position()+", horse="+v.horse.position()
                    +", studentCues="+ownerMessages.aside+", witnessCues="+witnessMessages.aside);
        }

        private void displace(Mob actor,Direction direction,double distance) {
            actor.move(MoverType.SELF,Vec3.atLowerCornerOf(direction.getNormal()).scale(distance));
            actor.setDeltaMovement(Vec3.ZERO);
        }

        private void testContact() {
            tickDirector();
            h.assertTrue(ownerMessages.aside==0 && witnessMessages.aside==0 && owner.atTree==1,
                    "A nearby observer beside a blocked or recovering knot is never blamed");
            if(original==null) {
                h.assertTrue(session.phase==Phase.LEADING,"Intermittent shoves cannot end the appointment");
                aligned=onMarks() ? aligned+1 : 0;
                if(aligned<4) return; // The ordinary fine approach also needs three standing samples.
                check(session.lostContactTicks==0 && remembered.root().equals(session.waitingTree(owner)),
                        "Every genuine reacquisition clears all preceding lost contact ticks");
                displace(v.teacher,remembered.face().getCounterClockWise(),1.1);
                h.assertTrue(v.teacher.position().distanceTo(remembered.tetherPose())>.7,"The tutor physically left the exact knot");
                original=w.getBlockState(remembered.tetherFeet());
                w.setBlock(remembered.tetherFeet(),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
                held=aligned=0;
                return;
            }
            held++;
            if(pulses<6 && held==12) {
                check(session.phase==Phase.LEADING && session.lostContactTicks==12,"Only this twelve-tick physical interruption is pending");
                restoreMark(); pulses++; return;
            }
            if(pulses==6 && held==60) {
                check(session.phase==Phase.RETURNING && ExcursionTravel.returning(w) && ownerMessages.blocked==1
                                && witnessMessages.blocked==0 && calendar.canRebook(owner.getUUID(),w.getDayTime()),
                        "After 72 earlier interrupted ticks, only the new 60 uninterrupted ticks close the trip and release the booking");
                close(); h.succeed();
            } else h.assertTrue(session.phase==Phase.LEADING && held<60,"Every shorter continuous obstruction keeps the original pair waiting");
        }

        private void testPlayers() {
            ticks++;
            if(ticks==9) {
                displace(v.teacher,remembered.face().getCounterClockWise(),.86);
                witness.moveTo(remembered.tetherPose());
            }
            if(which==Case.PLAYERS) {
                if(ticks==90) {
                    displace(v.horse,remembered.face(),1.18);
                    owner.moveTo(Vec3.atBottomCenterOf(remembered.horse()));
                }
                if(ticks==161) witness.moveTo(aside());
                if(ticks>=175 && ticks<=188)
                    owner.move(MoverType.SELF,Vec3.atLowerCornerOf(remembered.face().getClockWise().getNormal()).scale(.25));
            }
            if(which==Case.DUSK && ticks==81) w.setDayTime(session.day*24000+12000);
            tickDirector();
            check(witnessMessages.aside==(ticks>=9 ? 1 : 0) && ownerMessages.aside==(which==Case.PLAYERS && ticks>=90 ? 1 : 0)
                            && owner.atTree==1 && witnessMessages.blocked==0 && ownerMessages.blocked==0,
                    "Only actual occupants get their own throttled request; no coordinates or blocked ending leak to the witness");
            if(which==Case.DUSK && ticks==81) {
                h.assertTrue(session.phase==Phase.RETURNING && session.waitingTree(owner)==null && calendar.canRebook(owner.getUUID(),w.getDayTime()),
                        "More than sixty occupied ticks cannot extend the original 18:00 deadline");
                close(); h.succeed(); return;
            }
            if(ticks<=174) {
                check(session.phase==Phase.LEADING && session.treeMeeting==GraduationExcursion.TreeMeeting.WAITING && session.lostContactTicks==0
                                && session.waitingTree(witness)==null,
                        "A body on a required mark pauses contact attempts while an unrelated nearby body does not enter the budget");
            } else if(session.phase==Phase.AWAITING_READY && session.readyPromptAt>=0) {
                h.assertTrue(!session.confirmed && !calendar.demonstrationSeen(owner.getUUID()) && session.waitingTree(owner)==null,
                        "After both people step aside the tutor and horse reacquire their marks and await the student's original manual confirmation");
                close(); h.succeed();
            }
        }

        private void restoreMark() {
            if(original!=null) { w.setBlock(remembered.tetherFeet(),original,Block.UPDATE_CLIENTS); original=null; }
        }

        @Override void close() { restoreMark(); super.close(); }
    }

    private static final class Messages {
        int aside,blocked;
        Messages(ServerPlayer player) {
            var original=player.connection;
            player.connection=new ServerGamePacketListenerImpl(player.serverLevel().getServer(),new Connection(PacketFlow.SERVERBOUND),player,
                    CommonListenerCookie.createInitial(player.getGameProfile(),false)) {
                @Override public void send(Packet<?> packet) { count(packet); original.send(packet); }
                @Override public void send(Packet<?> packet,PacketSendListener listener) { count(packet); original.send(packet,listener); }
            };
        }

        void count(Packet<?> packet) {
            if(packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload message
                    && message.mode()==NpcDialoguePayload.Mode.NARRATION) {
                if(DialogueChannelChecks.hasPage(message,"message.jobless_reincarnation.graduation.trip.step_aside")) aside++;
                if(DialogueChannelChecks.hasPage(message,"message.jobless_reincarnation.graduation.trip.field_blocked")) blocked++;
            }
        }
    }
}
