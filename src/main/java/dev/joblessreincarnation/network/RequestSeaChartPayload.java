package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** No target or position is ever received from the client. */
public record RequestSeaChartPayload() implements CustomPacketPayload {
    public static final RequestSeaChartPayload INSTANCE = new RequestSeaChartPayload();
    public static final Type<RequestSeaChartPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "request_sea_chart"));
    public static final StreamCodec<ByteBuf, RequestSeaChartPayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
