package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Personal presentation choices only. The sender, current page and allowed operation are checked on the server. */
public record TurningPointActionPayload(UUID session, long revision, Action action) implements CustomPacketPayload {
    public enum Action { NEXT, SKIP, REVEALED, REVEAL_TIMEOUT }
    public static final Type<TurningPointActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point_action"));
    public static final StreamCodec<FriendlyByteBuf, TurningPointActionPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.session);
                buf.writeVarLong(p.revision);
                buf.writeEnum(p.action);
            },
            buf -> new TurningPointActionPayload(buf.readUUID(), buf.readVarLong(), buf.readEnum(Action.class)));

    public TurningPointActionPayload {
        Objects.requireNonNull(session);
        Objects.requireNonNull(action);
        if (revision <= 0) throw new IllegalArgumentException("Invalid scene revision");
    }

    @Override public Type<TurningPointActionPayload> type() { return TYPE; }
}
