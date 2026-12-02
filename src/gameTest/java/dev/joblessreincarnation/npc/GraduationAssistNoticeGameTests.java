package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationAssistNoticeGameTests {
    @GameTest(template = "graduation_road", batch = "graduationAssistNotices")
    public static void onlyTheStudentGetsTheTrueTreeAndOneReturnNoticeAcrossRejoins(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        var data = ExcursionTravelData.get(world);
        var priorMail = new CompoundTag();
        data.assistMail.save(priorMail);
        UUID trip = UUID.randomUUID(), ownerId = UUID.randomUUID();
        var owner = new Reader(world, ownerId, "NoticeStudent");
        var witness = new Reader(world, UUID.randomUUID(), "NoticeWitness");
        var nextLogin = new Reader(world, ownerId, "NoticeStudent");
        try {
            BlockPos root = new BlockPos(-12345, 128, -54321);
            GraduationAssistNotices.atTree(owner, trip, root);
            assertNoticeKeys(helper, owner, List.of(GraduationAssistNotices.TREE));
            var tree = owner.notices.getFirst();
            var words = (TranslatableContents) tree.pages().getFirst().getContents();
            helper.assertTrue(java.util.Arrays.equals(words.getArgs(), new Object[]{root.getX(), root.getY(), root.getZ()}),
                    "The private narration carries the actual signed tree XYZ in order");
            helper.assertTrue(tree.npcId() < 0 && tree.choices().isEmpty() && tree.mode() == NpcDialoguePayload.Mode.NARRATION,
                    "A distant tutor remains readable without binding a tracked entity or requiring an answer");

            helper.assertTrue(GraduationAssistNotices.returned(world, null, trip), "Unowned legacy debt can complete without a recipient");
            helper.assertTrue(GraduationAssistNotices.returned(world, ownerId, trip), "Offline student's private receipt is durable");
            var disk = data.save(new CompoundTag(), world.registryAccess());
            var restored = ExcursionTravelData.load(disk, world.registryAccess());
            helper.assertTrue(restored.readable(), "The optional mailbox survives a saved travel-data round trip");
            var restoredMail = new CompoundTag();
            restored.assistMail.save(restoredMail);
            data.assistMail.load(restoredMail);
            helper.assertTrue(GraduationAssistNotices.deliver(witness), "Other players have no pending return message");
            owner.setGameMode(GameType.SPECTATOR);
            helper.assertFalse(GraduationAssistNotices.deliver(owner), "Keep the notice while the private dialogue HUD is unavailable");
            owner.setGameMode(GameType.SURVIVAL);
            helper.assertTrue(GraduationAssistNotices.deliver(owner), "The original student can receive it on rejoin");
            assertNoticeKeys(helper, owner, List.of(GraduationAssistNotices.TREE, GraduationAssistNotices.HOME));
            helper.assertTrue(!tree.sessionId().equals(owner.notices.getLast().sessionId()), "Tree and home have distinct playback IDs");
            helper.assertTrue(owner.notices.getLast().npcId() < 0, "The home notice does not require a nearby tutor");

            var delivered = data.save(new CompoundTag(), world.registryAccess());
            data.assistMail.load(delivered);
            helper.assertTrue(GraduationAssistNotices.returned(world, ownerId, trip) && GraduationAssistNotices.deliver(nextLogin),
                    "Replaying the same trip cannot requeue an already delivered notice");
            helper.assertTrue(witness.notices.isEmpty() && nextLogin.notices.isEmpty(), "Neither a bystander nor a second login gets another copy");
        } finally {
            owner.channel.finishAndReleaseAll();
            witness.channel.finishAndReleaseAll();
            nextLogin.channel.finishAndReleaseAll();
            data.assistMail.load(priorMail);
            helper.assertTrue(data.checkpoint(world), "Restore this test's original private receipts");
        }
        helper.succeed();
    }

    private static void assertNoticeKeys(GameTestHelper helper, Reader reader, List<String> keys) {
        var actual = reader.notices.stream().map(packet -> (TranslatableContents)packet.pages().getFirst().getContents())
                .map(TranslatableContents::getKey).toList();
        helper.assertTrue(actual.equals(keys), "Private arrival notices expected " + keys + ", received " + actual);
    }

    private static final class Reader extends FakePlayer {
        final List<NpcDialoguePayload> notices = new ArrayList<>();
        final EmbeddedChannel channel;

        Reader(ServerLevel world, UUID id, String name) {
            super(world, new GameProfile(id, name));
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(server, link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { capture(packet); }
            };
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket wrapped && wrapped.payload() instanceof NpcDialoguePayload dialogue)
                notices.add(dialogue);
        }
    }
}
