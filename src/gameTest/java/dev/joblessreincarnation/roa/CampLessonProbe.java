package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** In-memory connection, following VoyageVoteGameTests. No ticket, voyage or world data. */
public final class CampLessonProbe extends ServerPlayer implements AutoCloseable {
    private static final String PREFIX = "dialogue.jobless_reincarnation.roa.lesson.";
    private final EmbeddedChannel wire;
    private final List<CustomPacketPayload> packets = new ArrayList<>();
    private final List<ClientboundSystemChatPacket> hints = new ArrayList<>();
    private final List<ClientboundSystemChatPacket> system = new ArrayList<>();

    public CampLessonProbe(ServerLevel level, Vec3 feet) {
        super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "Camp" + UUID.randomUUID().toString().substring(0, 8)),
                ClientInformation.createDefault());
        var link = new Connection(PacketFlow.SERVERBOUND);
        wire = new EmbeddedChannel(link);
        NetworkRegistry.configureMockConnection(link);
        connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                CommonListenerCookie.createInitial(getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) { capture(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
        };
        stand(feet, 180);
        setNoGravity(true);
        level.addNewPlayer(this);
    }

    public static RoaActor companion(ServerLevel level, Vec3 feet) {
        var actor = ModContent.ROA_ERIS.get().create(level);
        if (actor == null) throw new AssertionError("Cannot create the camp companion");
        actor.grow();
        actor.moveTo(feet);
        actor.setOnGround(true);
        if (!level.addFreshEntity(actor)) throw new AssertionError("Cannot add companion");
        return actor;
    }

    public static RoaActor traveller(ServerLevel level, Vec3 feet) {
        var actor = companion(level, feet);
        actor.campPose(CampPose.STAND);
        return actor;
    }

    private void capture(Packet<?> packet) {
        if (packet instanceof ClientboundCustomPayloadPacket c) packets.add(c.payload());
        if (packet instanceof ClientboundSystemChatPacket c) (c.overlay() ? hints : system).add(c);
    }

    public <P extends CustomPacketPayload> List<P> received(Class<P> type) {
        return packets.stream().filter(type::isInstance).map(type::cast).toList();
    }

    public void stand(Vec3 pos, float yaw) {
        moveTo(pos);
        setYRot(yaw);
        setXRot(0);
        setOnGround(true);
    }

    public boolean saw(String key) {
        return received(NpcDialoguePayload.class).stream().anyMatch(m -> DialogueChannelChecks.hasPage(m, PREFIX + key));
    }

    long notices(String key) {
        return system.stream().filter(m -> DialogueChannelChecks.contains(m.content(), key)).count();
    }

    public boolean hinted(String key) {
        return hints.stream().anyMatch(m -> DialogueChannelChecks.contains(m.content(), PREFIX + key));
    }

    public NpcDialoguePayload lastTurn() {
        return received(NpcDialoguePayload.class).getLast();
    }

    public void answer(NpcDialoguePayload turn, int index) {
        NpcDialogues.answer(this, new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), index));
    }

    public void choose(String key) {
        var turn = lastTurn();
        for (int i = 0; i < turn.choices().size(); i++) {
            if (DialogueChannelChecks.contains(turn.choices().get(i), PREFIX + key)) {
                answer(turn, i);
                return;
            }
        }
        throw new AssertionError("No choice " + key + " on " + turn);
    }

    @Override public void close() {
        var logout = new PlayerEvent.PlayerLoggedOutEvent(this);
        RoaLessons.logout(logout);
        NpcDialogues.logout(logout);
        serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
        getAdvancements().stopListening();
        wire.finishAndReleaseAll();
    }
}
