package dev.joblessreincarnation.gametest;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

/** Observes private course packets and submits choices through the registered server listener. */
final class TutorDialogueTestPackets {
    static final String ROXY = "dialogue.jobless_reincarnation.roxy.";
    private static final List<Component> COURSE_CHOICES = List.of(Component.translatable(ROXY + "choice.practice"),
            Component.translatable(ROXY + "choice.progress"), Component.translatable(ROXY + "choice.done"));

    static final class Reader extends FakePlayer implements AutoCloseable {
        final List<NpcDialoguePayload> talks = new ArrayList<>();
        private final List<NpcDialoguePayload> closes = new ArrayList<>();
        private final EmbeddedChannel channel;
        boolean spectator;

        Reader(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "Tutor" + UUID.randomUUID().toString().substring(0, 8)));
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { capture(packet); }
            };
            getAbilities().instabuild = false;
            setNoGravity(true);
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload turn) {
                switch (turn.mode()) {
                    case TALK -> talks.add(turn);
                    case CLOSE -> {
                        if (talks.isEmpty() || !talks.getLast().sessionId().equals(turn.sessionId()))
                            throw new AssertionError("A CLOSE reached a learner who did not receive that conversation");
                        closes.add(turn);
                    }
                    case NARRATION -> throw new AssertionError("An ordinary course consultation sent narration");
                }
            }
            // Other game tests broadcast their pass/fail reports to registered level players.
            if (packet instanceof ClientboundSystemChatPacket chat && chat.content().getContents() instanceof TranslatableContents text) {
                String key = text.getKey();
                if (key.startsWith("message.jobless_reincarnation.tutor.") || key.startsWith("message.jobless_reincarnation.fire_tutor.")
                        || key.startsWith("message.jobless_reincarnation.basic_tutor.") || key.startsWith("message.jobless_reincarnation.icicle.lesson.")
                        || key.startsWith(ROXY)) throw new AssertionError("Course consultation also reached chat: " + key);
            }
        }

        private void select(GameTestHelper h, NpcDialoguePayload turn, int index) {
            var choice = new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), index);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
            try {
                NpcDialogueChoicePayload.STREAM_CODEC.encode(buffer, choice);
                var decoded = NpcDialogueChoicePayload.STREAM_CODEC.decode(buffer);
                h.assertTrue(choice.equals(decoded) && !buffer.isReadable(), "The wire choice identifies this session, revision and index");
                connection.handleCustomPayload(new ServerboundCustomPayloadPacket(decoded));
            } finally {
                buffer.release();
            }
        }

        void choosePage(GameTestHelper h, RoxyTutorEntity tutor, int index, Component expected) {
            var previous = talks.getLast();
            int talkCount = talks.size(), closeCount = closes.size();
            select(h, previous, index);
            h.assertTrue(talks.size() == talkCount + 1 && closes.size() == closeCount, "A page choice sends one turn in the open conversation");
            var next = talks.getLast();
            expectNext(h, previous, next);
            expectCourse(h, tutor, next, expected);
        }

        void chooseToClose(GameTestHelper h, int index) {
            var previous = talks.getLast();
            int talkCount = talks.size(), closeCount = closes.size();
            select(h, previous, index);
            h.assertTrue(talks.size() == talkCount && closes.size() == closeCount + 1, "The server closes the offered turn without another page");
            var close = closes.getLast();
            expectNext(h, previous, close);
            h.assertTrue(close.pages().isEmpty() && close.choices().isEmpty(), "A closed turn has no text or actions");
            verifyCodec(h, close);
            select(h, previous, 0);
            h.assertTrue(talks.size() == talkCount && closes.size() == closeCount + 1, "A choice from the closed turn is ignored");
        }

        @Override public boolean isSpectator() { return spectator || super.isSpectator(); }

        @Override public void close() {
            try {
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(this));
                discard();
            } finally {
                channel.finishAndReleaseAll();
            }
        }
    }

    static void expectCourse(GameTestHelper h, RoxyTutorEntity tutor, NpcDialoguePayload turn, Component line) {
        expectPage(h, tutor, turn, line, COURSE_CHOICES);
    }

    static void expectPage(GameTestHelper h, RoxyTutorEntity tutor, NpcDialoguePayload turn, Component line, List<Component> choices) {
        h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && turn.revision() > 0, "A private TALK identifies an active turn");
        h.assertTrue(turn.npcId() == tutor.getId() && turn.npcUuid().equals(tutor.getUUID())
                        && turn.dimension().equals(tutor.level().dimension().location()) && turn.speaker().equals(tutor.getName()),
                "The recipient sees the identity and speaker of the tutor they consulted");
        h.assertValueEqual(turn.pages(), List.of(line), "The tutor sends only the requested line");
        h.assertValueEqual(turn.choices(), choices, "The learner sees the available choices in wire order");
        verifyCodec(h, turn);
    }

    private static void expectNext(GameTestHelper h, NpcDialoguePayload previous, NpcDialoguePayload next) {
        h.assertTrue(next.sessionId().equals(previous.sessionId()) && next.revision() == previous.revision() + 1
                        && next.npcId() == previous.npcId() && next.npcUuid().equals(previous.npcUuid())
                        && next.dimension().equals(previous.dimension()) && next.speaker().equals(previous.speaker()),
                "The answer belongs to the next revision of this private conversation");
    }

    private static void verifyCodec(GameTestHelper h, NpcDialoguePayload turn) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            NpcDialoguePayload.STREAM_CODEC.encode(buffer, turn);
            h.assertTrue(NpcDialoguePayload.STREAM_CODEC.decode(buffer).equals(turn) && !buffer.isReadable(),
                    "The dialogue packet retains its speaker, pages, options and private turn identifier");
        } finally {
            buffer.release();
        }
    }

    private TutorDialogueTestPackets() {}
}
