package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** The sender can only answer for themself. The server selects the date and teacher. */
public record GraduationAnswerPayload(Action action, long revision, int requestId) implements CustomPacketPayload {
    public GraduationAnswerPayload(Action action, long revision) { this(action, revision, 0); }
    public enum Action { ACCEPT, POSTPONE, CANCEL, REINVITE, REBOOK }
    public static final Type<GraduationAnswerPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_answer"));
    public static final StreamCodec<FriendlyByteBuf, GraduationAnswerPayload> STREAM_CODEC = StreamCodec.of(
            (buf, answer) -> { buf.writeEnum(answer.action); buf.writeVarLong(answer.revision); buf.writeVarInt(answer.requestId); },
            buf -> new GraduationAnswerPayload(buf.readEnum(Action.class), buf.readVarLong(), buf.readVarInt()));

    @Override public Type<GraduationAnswerPayload> type() { return TYPE; }
}
