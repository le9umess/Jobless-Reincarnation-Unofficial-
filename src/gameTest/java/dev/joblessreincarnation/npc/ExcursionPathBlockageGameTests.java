package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionPathBlockageGameTests {
    private static final class Student extends FakePlayer {
        static final String STEP_ASIDE = "message.jobless_reincarnation.graduation.trip.step_aside";
        int hudHints, chatHints;
        Student(ServerLevel level, String name) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
        }
        void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload d
                    && d.mode() == NpcDialoguePayload.Mode.NARRATION && DialogueChannelChecks.hasPage(d, STEP_ASIDE)) hudHints++;
        }
        @Override public void sendSystemMessage(Component message) {
            if (DialogueChannelChecks.contains(message, STEP_ASIDE)) chatHints++;
        }
    }

    @GameTest(template = "empty", batch = "excursionBlockage")
    public static void theTutorWaitsForTheStudentOnTheActualScoutBearing(GameTestHelper h) {
        Vec3 tutor = new Vec3(10.5, 80, 12.5);
        BlockPos column = BlockPos.containing(tutor).atY(0);
        Vec3 north = tutor.add(0, 0, -16);
        h.assertFalse(GraduationExcursion.shouldWaitForStudent(tutor, north, column.north(12)),
                "The student can scout north even when the waypoint has no ground elevation yet");
        h.assertTrue(GraduationExcursion.shouldWaitForStudent(tutor, north, column.south(12)),
                "On a southbound leg the same student is behind");
        h.assertFalse(GraduationExcursion.shouldWaitForStudent(tutor, tutor.add(16, 0, 0), column.east(12)),
                "An eastbound scout can bring the next chunks into range");
        h.assertTrue(GraduationExcursion.shouldWaitForStudent(tutor, north, column.east(12)),
                "Wandering off to the side does not lead the group");
        h.assertFalse(GraduationExcursion.shouldWaitForStudent(tutor, tutor.add(-12, 0, 0), column.east(12)),
                "The tutor keeps walking with a student still within twelve blocks");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "excursionBlockage")
    public static void slowPushedStudentGetsOnePrivateHintAndSteppingAsideReleasesImmediately(GameTestHelper h) {
        var world = h.getLevel();
        var tutor = ModContent.ROXY_TUTOR.get().create(world);
        var owner = new Student(world, "G01InTheWay");
        var observer = new Student(world, "G01LookingOn");
        Vec3 start = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(6, 2, 3)));
        BlockPos goal = h.absolutePos(new BlockPos(6, 2, 14));
        var check = new ExcursionPathBlockage();
        try {
            tutor.moveTo(start);
            world.addFreshEntity(tutor);
            owner.moveTo(start.add(0,0,.75));
            observer.moveTo(start.add(1,0,0));
            world.addNewPlayer(owner);
            world.addNewPlayer(observer);
            boolean paused = false, retried = false;
            double progress = 0;
            long tick = 0;
            for (; tick < 320; tick++) {
                // 0.23 blocks/sec is the measured playtest trajectory. Only forward movement
                // ticks recreate a wanted position; an actual pause discards the active path.
                if (!paused) progress += .23 / 20;
                tutor.setPos(start.add(0,0,progress));
                owner.setPos(tutor.position().add(0,0,.75));
                if (!paused) tutor.getMoveControl().setWantedPosition(tutor.getX(),tutor.getY(),tutor.getZ()+1,1);
                boolean wasPaused = paused;
                paused = check.shouldWait(tutor,owner,goal,tick,false);
                if (tick < 23) h.assertFalse(paused, "A passing student has not blocked a full observation window");
                if (paused) tutor.stopWalking();
                if (wasPaused && !paused) retried = true;
                if (tick > 235 && paused) break;
            }
            h.assertTrue(paused && retried, "The teacher briefly yields and periodically retries the real walk");
            h.assertValueEqual(owner.hudHints, 1, "Continuous crowding receives one private HUD instruction");
            h.assertTrue(owner.chatHints == 0 && observer.hudHints == 0 && observer.chatHints == 0,
                    "The instruction stays off chat and the nearby observer's HUD");
            owner.setPos(tutor.position().add(1.3,0,.4));
            h.assertFalse(check.shouldWait(tutor,owner,goal,tick+1,false), "One step sideways immediately lets the existing route resume");
        } finally {
            owner.discard(); observer.discard(); tutor.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "excursionBlockage")
    public static void normalWalkingOtherElevationsAndTheInsideOfABendNeverTriggerAStop(GameTestHelper h) {
        var world = h.getLevel();
        var tutor = ModContent.ROXY_TUTOR.get().create(world);
        var owner = new Student(world, "G01WalkingAhead");
        var bystander = new Student(world, "G01Bystander");
        Vec3 start = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4,2,3)));
        BlockPos goal = h.absolutePos(new BlockPos(4,2,14));
        try {
            tutor.moveTo(start);
            world.addFreshEntity(tutor);
            owner.moveTo(start);
            bystander.moveTo(start);
            world.addNewPlayer(owner);
            world.addNewPlayer(bystander);
            for (int mode=0;mode<7;mode++) {
                var check = new ExcursionPathBlockage();
                tutor.stopWalking();
                for (int tick=0;tick<55;tick++) {
                    tutor.setPos(start.add(0,0,mode==0 ? tick*.08 : 0));
                    Vec3 offset = switch (mode) {
                        case 1 -> new Vec3(1.2,0,.5); // Only the bystander is ahead.
                        case 2 -> new Vec3(0,0,-.4);
                        case 3 -> new Vec3(0,2.2,.4);
                        case 6 -> new Vec3(0,0,1.45); // Someone up the road is not in pushing contact.
                        default -> new Vec3(0,0,.75);
                    };
                    owner.setPos(tutor.position().add(offset));
                    bystander.setPos(tutor.position().add(0,0,.75));
                    if (mode==4) {
                        // Goal is south, but vanilla's next physical step around the bend is east.
                        BlockPos east=tutor.blockPosition().east();
                        tutor.getNavigation().moveTo(new Path(List.of(new Node(east.getX(),east.getY(),east.getZ())),east,true),1);
                    } else tutor.getMoveControl().setWantedPosition(tutor.getX(),tutor.getY(),tutor.getZ()+1,1);
                    h.assertFalse(check.shouldWait(tutor,owner,goal,tick,mode==5), "Unobstructed walk/horse wait control "+mode);
                }
            }
            h.assertTrue(owner.hudHints == 0 && owner.chatHints == 0, "Walking normally or standing off the active segment causes no messages");
            h.assertTrue(bystander.hudHints == 0 && bystander.chatHints == 0, "A bystander cannot trigger an instruction");
        } finally {
            owner.discard(); bystander.discard(); tutor.discard();
        }
        h.succeed();
    }
    private ExcursionPathBlockageGameTests() {}
}
