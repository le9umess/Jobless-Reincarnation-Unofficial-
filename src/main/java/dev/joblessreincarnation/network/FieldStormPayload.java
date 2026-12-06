package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Public, dimension-local field. startTick is the paid release, including on a late viewer's snapshot. */
public record FieldStormPayload(UUID id, ResourceLocation dimension, Vec3 centre, long startTick, long sentAt,
                                Phase phase, int radius) implements CustomPacketPayload {
    public static final int FORMING_TICKS = 40, RAIN_TICKS = 180, CLEARING_TICKS = 60;
    public static final int LIFETIME_TICKS = FORMING_TICKS + RAIN_TICKS + CLEARING_TICKS;
    public static final int RADIUS = 16;
    public enum Phase { FORMING, RAIN, CLEARING, END }

    public static Phase phaseAt(long age) {
        if (age < FORMING_TICKS) return Phase.FORMING;
        if (age < FORMING_TICKS + RAIN_TICKS) return Phase.RAIN;
        return age < LIFETIME_TICKS ? Phase.CLEARING : Phase.END;
    }

    public static final Type<FieldStormPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "field_storm"));
    public static final StreamCodec<FriendlyByteBuf, FieldStormPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.id);
                buf.writeResourceLocation(p.dimension);
                buf.writeVec3(p.centre);
                buf.writeVarLong(p.startTick);
                buf.writeVarLong(p.sentAt);
                buf.writeEnum(p.phase);
                buf.writeVarInt(p.radius);
            },
            buf -> new FieldStormPayload(buf.readUUID(), buf.readResourceLocation(), buf.readVec3(),
                    buf.readVarLong(), buf.readVarLong(), buf.readEnum(Phase.class), buf.readVarInt()));

    public FieldStormPayload {
        if (id == null || dimension == null || phase == null || !finite(centre) || sentAt < startTick || radius != RADIUS)
            throw new IllegalArgumentException("Invalid field storm snapshot");
    }

    static boolean finite(Vec3 point) {
        return point != null && Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    @Override public Type<FieldStormPayload> type() { return TYPE; }
}
