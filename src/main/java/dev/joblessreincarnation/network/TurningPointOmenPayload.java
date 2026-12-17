package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Personal-only 028 Turning Point sky anomaly trigger. Sent solely to the viewing player;
 * never alters world weather, time, or blocks, and clears cleanly when finished or on disconnect.
 */
public record TurningPointOmenPayload(boolean active, int holdTicks, BlockPos focalPos)
        implements CustomPacketPayload {
    public static final int MIN_HOLD_TICKS = 40;
    public static final int DEFAULT_HOLD_TICKS = 180;
    public static final int MAX_HOLD_TICKS = 600;

    public static final Type<TurningPointOmenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point_omen"));

    public static final StreamCodec<FriendlyByteBuf, TurningPointOmenPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBoolean(payload.active());
                buf.writeVarInt(payload.holdTicks());
                buf.writeBlockPos(payload.focalPos());
            },
            buf -> new TurningPointOmenPayload(
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readBlockPos()));

    public TurningPointOmenPayload {
        // A stop never carries a location. Snapshot mutable positions before queued encoding.
        focalPos = active ? Objects.requireNonNull(focalPos, "focalPos").immutable() : BlockPos.ZERO;
        holdTicks = active ? Math.clamp(holdTicks, MIN_HOLD_TICKS, MAX_HOLD_TICKS) : 0;
    }

    public static TurningPointOmenPayload start(BlockPos focalPos) {
        return start(DEFAULT_HOLD_TICKS, focalPos);
    }

    public static TurningPointOmenPayload start(int holdTicks, BlockPos focalPos) {
        return new TurningPointOmenPayload(true, holdTicks, focalPos);
    }

    public static TurningPointOmenPayload stop() {
        return new TurningPointOmenPayload(false, 0, BlockPos.ZERO);
    }

    @Override
    public Type<TurningPointOmenPayload> type() {
        return TYPE;
    }
}
