package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record OpenGraduationInvitePayload(long revision, int requestId) implements CustomPacketPayload {
    public OpenGraduationInvitePayload(long revision) { this(revision, 0); }
    public static final Type<OpenGraduationInvitePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "open_graduation_invite"));
    public static final StreamCodec<FriendlyByteBuf, OpenGraduationInvitePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, OpenGraduationInvitePayload::revision,
            ByteBufCodecs.VAR_INT, OpenGraduationInvitePayload::requestId, OpenGraduationInvitePayload::new);

    @Override public Type<OpenGraduationInvitePayload> type() { return TYPE; }
}
