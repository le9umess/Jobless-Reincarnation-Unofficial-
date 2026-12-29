package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A roster-free private reminder. It carries neither a destination nor an acceptance action. */
public record TurningPointCountdownPayload(UUID session, long revision, Stage stage, int remainingTicks,
                                           int waiting, Component caller) implements CustomPacketPayload {
    public enum Stage { COUNTDOWN, WAITING, GATHERING, CLEAR }

    public static final Type<TurningPointCountdownPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point_countdown"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TurningPointCountdownPayload> STREAM_CODEC = StreamCodec.of(
            (buf, cue) -> {
                buf.writeUUID(cue.session);
                buf.writeVarLong(cue.revision);
                buf.writeEnum(cue.stage);
                buf.writeVarInt(cue.remainingTicks);
                buf.writeVarInt(cue.waiting);
                ComponentSerialization.STREAM_CODEC.encode(buf, cue.caller);
            },
            buf -> new TurningPointCountdownPayload(buf.readUUID(), buf.readVarLong(), buf.readEnum(Stage.class),
                    buf.readVarInt(), buf.readVarInt(), ComponentSerialization.STREAM_CODEC.decode(buf)));

    public TurningPointCountdownPayload {
        Objects.requireNonNull(session);
        Objects.requireNonNull(stage);
        Objects.requireNonNull(caller);
        int maxTicks = switch (stage) {
            case COUNTDOWN -> 300;
            case WAITING -> 600;
            case GATHERING, CLEAR -> 0;
        };
        if (revision <= 0 || remainingTicks < 0 || remainingTicks > maxTicks || waiting < 0 || waiting > 65535)
            throw new IllegalArgumentException("Invalid gathering snapshot");
        caller = Component.literal(caller.getString(24));
    }

    /** A private handoff has no progress bar. Zero waiting seats denotes a solo question.
     * A party handoff has one pending group, independent of the size of the hidden roster. */
    public static TurningPointCountdownPayload handoff(UUID id, boolean start, boolean solo) {
        return new TurningPointCountdownPayload(id, start ? 1 : 2, start ? Stage.GATHERING : Stage.CLEAR,
                0, start && !solo ? 1 : 0, Component.empty());
    }

    public boolean prefetchOnly() { return stage == Stage.GATHERING && waiting == 0; }

    @Override public Type<TurningPointCountdownPayload> type() { return TYPE; }
}
