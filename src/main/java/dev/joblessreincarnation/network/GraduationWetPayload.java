package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** Purely cosmetic droplets on a tracked actor, including the observer's own avatar. */
public record GraduationWetPayload(ResourceLocation dimension, int entityId, UUID entityUuid, long until)
        implements CustomPacketPayload {
    public static final Type<GraduationWetPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_wet"));
    public static final StreamCodec<FriendlyByteBuf, GraduationWetPayload> STREAM_CODEC = StreamCodec.of(
            (b, v) -> {
                b.writeResourceLocation(v.dimension);
                b.writeVarInt(v.entityId);
                b.writeUUID(v.entityUuid);
                b.writeVarLong(v.until);
            }, b -> new GraduationWetPayload(b.readResourceLocation(), b.readVarInt(), b.readUUID(), b.readVarLong()));

    @Override public Type<GraduationWetPayload> type() { return TYPE; }
}
