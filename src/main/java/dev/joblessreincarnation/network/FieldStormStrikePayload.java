package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** One cosmetic flash at the impact point of a server-resolved strike. */
public record FieldStormStrikePayload(UUID id, ResourceLocation dimension, long tick, Vec3 point)
        implements CustomPacketPayload {
    public static final Type<FieldStormStrikePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "field_storm_strike"));
    public static final StreamCodec<FriendlyByteBuf, FieldStormStrikePayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.id);
                buf.writeResourceLocation(p.dimension);
                buf.writeVarLong(p.tick);
                buf.writeVec3(p.point);
            },
            buf -> new FieldStormStrikePayload(buf.readUUID(), buf.readResourceLocation(), buf.readVarLong(), buf.readVec3()));

    public FieldStormStrikePayload {
        if (id == null || dimension == null || !FieldStormPayload.finite(point))
            throw new IllegalArgumentException("Invalid field storm strike");
    }

    @Override public Type<FieldStormStrikePayload> type() { return TYPE; }
}
