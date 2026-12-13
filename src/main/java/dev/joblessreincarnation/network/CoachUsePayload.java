package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A click, never a fare, destination, actor or story transition. */
public record CoachUsePayload(int coach) implements CustomPacketPayload {
    public static final Type<CoachUsePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "coach_use"));
    public static final StreamCodec<ByteBuf, CoachUsePayload> STREAM_CODEC =
            ByteBufCodecs.VAR_INT.map(CoachUsePayload::new, CoachUsePayload::coach);
    @Override public Type<CoachUsePayload> type() { return TYPE; }
}
