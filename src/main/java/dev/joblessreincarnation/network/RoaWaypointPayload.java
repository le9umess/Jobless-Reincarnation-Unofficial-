package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Owner-only travel state. The marker and its localized label are withdrawn together. */
public record RoaWaypointPayload(UUID sessionId, long revision, ResourceLocation dimension,
                                 BlockPos target, Component label, boolean clear, Kind kind) implements CustomPacketPayload {
    public enum Kind { ROUTE, START, STEP }
    public static final Type<RoaWaypointPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_waypoint"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RoaWaypointPayload> STREAM_CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.sessionId);
                buf.writeVarLong(value.revision);
                buf.writeResourceLocation(value.dimension);
                buf.writeBlockPos(value.target);
                ComponentSerialization.STREAM_CODEC.encode(buf, value.label);
                buf.writeBoolean(value.clear);
                buf.writeEnum(value.kind);
            },
            buf -> new RoaWaypointPayload(buf.readUUID(), buf.readVarLong(), buf.readResourceLocation(),
                    buf.readBlockPos(), ComponentSerialization.STREAM_CODEC.decode(buf), buf.readBoolean(),
                    buf.readEnum(Kind.class)));

    public RoaWaypointPayload(UUID sessionId, long revision, ResourceLocation dimension,
                              BlockPos target, Component label, boolean clear) {
        this(sessionId, revision, dimension, target, label, clear, Kind.ROUTE);
    }

    public RoaWaypointPayload {
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(dimension);
        target = target.immutable();
        Objects.requireNonNull(label);
        Objects.requireNonNull(kind);
        if (revision < 0) throw new IllegalArgumentException("Negative waypoint revision");
    }

    @Override public Type<RoaWaypointPayload> type() { return TYPE; }
}
