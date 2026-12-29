package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server-owned scene timing. A cue is not a travel instruction or a durable chapter receipt. */
public record TurningPointPayload(UUID session, long revision, Stage stage, int elapsed, int duration, long gameTime,
                                  BlockPos centre, BlockPos focus, BlockPos companion, BlockPos guard, BlockPos performer)
        implements CustomPacketPayload {
    public enum Stage { OUTSIDE, DREAM, CROSSING, WAKE, CLEAR }

    public static final Type<TurningPointPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point_scene"));

    public static final StreamCodec<FriendlyByteBuf, TurningPointPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.session);
                buf.writeVarLong(p.revision);
                buf.writeEnum(p.stage);
                buf.writeVarInt(p.elapsed);
                buf.writeVarInt(p.duration);
                buf.writeVarLong(p.gameTime);
                if (p.stage == Stage.OUTSIDE) {
                    buf.writeBlockPos(p.centre);
                    buf.writeBlockPos(p.focus);
                    buf.writeBlockPos(p.companion);
                    buf.writeBlockPos(p.guard);
                    buf.writeBlockPos(p.performer);
                }
            },
            buf -> {
                var session = buf.readUUID();
                long revision = buf.readVarLong();
                Stage stage = buf.readEnum(Stage.class);
                int age = buf.readVarInt();
                int duration = buf.readVarInt();
                long tick = buf.readVarLong();
                return stage == Stage.OUTSIDE
                        ? new TurningPointPayload(session, revision, stage, age, duration, tick, buf.readBlockPos(),
                                buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos())
                        : new TurningPointPayload(session, revision, stage, age, duration, tick,
                                BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO);
            });

    public TurningPointPayload {
        Objects.requireNonNull(session);
        Objects.requireNonNull(stage);
        if (revision <= 0 || gameTime < 0 || duration != TurningPointScript.duration(stage)
                || elapsed < 0 || elapsed >= Math.max(1, duration))
            throw new IllegalArgumentException("Invalid scene time");
        if (stage == Stage.OUTSIDE) {
            centre = centre.immutable();
            focus = focus.immutable();
            companion = companion.immutable();
            guard = guard.immutable();
            performer = performer.immutable();
            if (centre.distSqr(focus) > 192 * 192 || centre.equals(focus)
                    || centre.distSqr(companion) > 64 || centre.distSqr(guard) > 64 || centre.distSqr(performer) > 64)
                throw new IllegalArgumentException("Invalid scene bounds");
        } else {
            centre = focus = companion = guard = performer = BlockPos.ZERO;
        }
    }

    public static TurningPointPayload personal(UUID session, long revision, Stage stage, int elapsed, long gameTime) {
        if (stage == Stage.OUTSIDE) throw new IllegalArgumentException("Missing outdoor marks");
        return new TurningPointPayload(session, revision, stage, elapsed, TurningPointScript.duration(stage),
                gameTime, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO);
    }

    @Override public Type<TurningPointPayload> type() { return TYPE; }
}
