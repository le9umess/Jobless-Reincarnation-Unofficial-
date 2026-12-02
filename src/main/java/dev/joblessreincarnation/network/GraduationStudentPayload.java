package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.CastingData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Complete owner-only state. All times are server level game ticks, independent of the sun. */
public record GraduationStudentPayload(UUID session, long revision, ResourceLocation dimension, long sentAt,
        Phase phase, long phaseStart, int attempt, int heldTicks, int goal, long graceUntil, long deadline,
        int trialSlot, @Nullable ResourceLocation selected, @Nullable ResourceLocation previous,
        long selectionRevision, int openingCost) implements CustomPacketPayload {
    public enum Phase { READY, CHANTING, FEEDING, GRACE, END }
    public static final int CHANT_TICKS = 120, FEED_TICKS = 1000, GRACE_TICKS = 160;
    public static final Type<GraduationStudentPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_student"));

    public GraduationStudentPayload {
        if (revision < 0 || phaseStart > sentAt || attempt < 0 || heldTicks < 0 || heldTicks > goal
                || selectionRevision < 0 || openingCost < 0 || phase != Phase.END && (goal <= 0 || selected == null
                || trialSlot < 0 || trialSlot >= CastingData.SLOT_COUNT))
            throw new IllegalArgumentException("Invalid private graduation progress");
    }

    public static GraduationStudentPayload end(UUID session, long revision, ResourceLocation dimension, long now) {
        return new GraduationStudentPayload(session, revision, dimension, now, Phase.END, now,
                0, 0, 0, 0, 0, -1, null, null, 0, 0);
    }

    public static final StreamCodec<FriendlyByteBuf, GraduationStudentPayload> STREAM_CODEC = StreamCodec.of(
            (b, v) -> {
                b.writeUUID(v.session);
                b.writeVarLong(v.revision);
                b.writeResourceLocation(v.dimension);
                b.writeVarLong(v.sentAt);
                b.writeEnum(v.phase);
                if (v.phase == Phase.END) return;
                b.writeVarLong(v.phaseStart);
                b.writeVarInt(v.attempt);
                b.writeVarInt(v.heldTicks);
                b.writeVarInt(v.goal);
                b.writeVarLong(v.graceUntil);
                b.writeVarLong(v.deadline);
                b.writeVarInt(v.trialSlot);
                b.writeResourceLocation(v.selected);
                b.writeNullable(v.previous, (buf, key) -> buf.writeResourceLocation(key));
                b.writeVarLong(v.selectionRevision);
                b.writeVarInt(v.openingCost);
            }, b -> {
                UUID session = b.readUUID();
                long revision = b.readVarLong();
                var dimension = b.readResourceLocation();
                long sentAt = b.readVarLong();
                var phase = b.readEnum(Phase.class);
                return phase == Phase.END ? end(session, revision, dimension, sentAt)
                        : new GraduationStudentPayload(session, revision, dimension, sentAt, phase,
                                b.readVarLong(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarLong(),
                                b.readVarLong(), b.readVarInt(), b.readResourceLocation(),
                                b.readNullable(FriendlyByteBuf::readResourceLocation), b.readVarLong(), b.readVarInt());
            });

    @Override public Type<GraduationStudentPayload> type() { return TYPE; }
}
