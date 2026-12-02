package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;

/** The sender's connection identifies the student. Only the trial can change its ephemeral selection. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public record GraduationRecallPayload(UUID session, long selectionRevision, int slot, ResourceLocation spell,
                                      int requestId) implements CustomPacketPayload {
    // A player's game listener follows a respawn or dimension transfer. Reconnecting creates a different listener.
    private static final Map<ServerGamePacketListenerImpl, UUID> RETIRING =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static final Type<GraduationRecallPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_recall"));
    public static final StreamCodec<FriendlyByteBuf, GraduationRecallPayload> STREAM_CODEC = StreamCodec.of(
            (buf, v) -> {
                buf.writeUUID(v.session);
                buf.writeVarLong(v.selectionRevision);
                buf.writeVarInt(v.slot);
                buf.writeResourceLocation(v.spell);
                buf.writeVarInt(v.requestId);
            },
            buf -> new GraduationRecallPayload(buf.readUUID(), buf.readVarLong(), buf.readVarInt(),
                    buf.readResourceLocation(), buf.readVarInt()));

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TYPE, STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                long confirmed = GraduationStormCasting.recall(player, payload.session, payload.selectionRevision,
                        payload.slot, payload.spell);
                PacketDistributor.sendToPlayer(player, new Ack(payload.session, payload.selectionRevision,
                        confirmed, payload.requestId));
            }
        });
        registrar.playToClient(Ack.TYPE, Ack.STREAM_CODEC, (payload, context) ->
                dev.joblessreincarnation.client.RecallSelectionRequests.acknowledge(payload));
        registrar.playToServer(Retired.TYPE, Retired.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) payload.accept(player);
        });
    }

    @Override public Type<GraduationRecallPayload> type() { return TYPE; }

    /** Server main thread, immediately before the private END goes out to this connection. */
    public static void retiring(ServerPlayer owner, UUID session) {
        if (owner.connection != null) RETIRING.put(owner.connection, session);
    }

    public static boolean blocksOrdinaryUse(ServerPlayer player) {
        return player.connection != null && RETIRING.containsKey(player.connection);
    }

    /** A new authoritative turn supersedes the previous retirement. */
    public static void opened(ServerPlayer owner) {
        RETIRING.remove(owner.connection);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) RETIRING.remove(player.connection);
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        synchronized (RETIRING) {
            RETIRING.keySet().removeIf(listener -> listener.player.serverLevel().getServer() == event.getServer());
        }
    }

    /** All vanilla uses sent under the departed selection precede this receipt on the same connection. */
    public record Retired(UUID session) implements CustomPacketPayload {
        public static final Type<Retired> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_retired"));
        public static final StreamCodec<FriendlyByteBuf, Retired> STREAM_CODEC = StreamCodec.of(
                (buf, v) -> buf.writeUUID(v.session), buf -> new Retired(buf.readUUID()));

        boolean accept(ServerPlayer player) {
            return RETIRING.remove(player.connection, session);
        }

        @Override public Type<Retired> type() { return TYPE; }
    }

    /** Echo the request scope even on refusal. A missing or retired round has confirmedRevision -1. */
    public record Ack(UUID session, long requestedRevision, long confirmedRevision, int requestId)
            implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_recall_ack"));
        public static final StreamCodec<FriendlyByteBuf, Ack> STREAM_CODEC = StreamCodec.of(
                (buf, v) -> {
                    buf.writeUUID(v.session);
                    buf.writeVarLong(v.requestedRevision);
                    buf.writeVarLong(v.confirmedRevision);
                    buf.writeVarInt(v.requestId);
                },
                buf -> new Ack(buf.readUUID(), buf.readVarLong(), buf.readVarLong(), buf.readVarInt()));

        public boolean answers(@Nullable UUID requestedSession, long revision, int id) {
            return session.equals(requestedSession) && requestedRevision == revision && requestId == id;
        }

        @Override public Type<Ack> type() { return TYPE; }
    }
}
