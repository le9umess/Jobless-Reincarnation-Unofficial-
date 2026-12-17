package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.handler.codec.DecoderException;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A private performance cue. The existing sky payload remains independent. */
public record OmenGesturePayload(Mode mode) implements CustomPacketPayload {
    public enum Mode { STOP, HELD, BORROWED, YEARS }

    public static final Type<OmenGesturePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "omen_gesture"));

    public static final StreamCodec<FriendlyByteBuf, OmenGesturePayload> STREAM_CODEC = StreamCodec.of(
            (buf, cue) -> buf.writeByte(switch (cue.mode()) {
                case STOP -> 0;
                case HELD -> 1;
                case BORROWED -> 2;
                case YEARS -> 3;
            }),
            buf -> switch (buf.readUnsignedByte()) {
                case 0 -> new OmenGesturePayload(Mode.STOP);
                case 1 -> new OmenGesturePayload(Mode.HELD);
                case 2 -> new OmenGesturePayload(Mode.BORROWED);
                case 3 -> new OmenGesturePayload(Mode.YEARS);
                default -> throw new DecoderException("Unknown Roa scene cue");
            });

    public OmenGesturePayload {
        Objects.requireNonNull(mode);
    }

    @Override
    public Type<OmenGesturePayload> type() {
        return TYPE;
    }
}
