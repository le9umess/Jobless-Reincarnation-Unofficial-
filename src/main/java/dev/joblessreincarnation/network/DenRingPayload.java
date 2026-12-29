package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One-way preview/lease in the overworld. This packet cannot enroll anyone. */
public record DenRingPayload(BlockPos centre, int ticks) implements CustomPacketPayload {
    public static final Type<DenRingPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "den_ring"));
    public static final StreamCodec<RegistryFriendlyByteBuf,DenRingPayload> CODEC = StreamCodec.of(
            (out,ring) -> { out.writeBlockPos(ring.centre); out.writeByte(ring.ticks); },
            in -> new DenRingPayload(in.readBlockPos(),in.readUnsignedByte()));

    public DenRingPayload {
        centre = centre.immutable();
        if (ticks < 0 || ticks > 200 || Math.abs((long)centre.getX()) >= 30_000_000
                || Math.abs((long)centre.getZ()) >= 30_000_000 || centre.getY() < -64 || centre.getY() > 319)
            throw new IllegalArgumentException("Invalid den preview");
    }

    @Override public Type<DenRingPayload> type() { return TYPE; }
}
