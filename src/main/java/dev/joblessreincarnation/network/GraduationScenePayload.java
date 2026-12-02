package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Public, complete presentation snapshot. Private exam progress and dialogue are sent separately.
 */
public record GraduationScenePayload(
        UUID session,
        long revision,
        ResourceLocation dimension,
        Phase phase,
        long phaseStart,
        long sentAt,
        UUID tutorUuid,
        int tutorId,
        UUID horseUuid,
        int horseId,
        Vec3 centre,
        @Nullable Tree tree,
        @Nullable StudentField studentField)
        implements CustomPacketPayload {
    public static final Type<GraduationScenePayload> TYPE =
            new Type<>(
                    ResourceLocation.fromNamespaceAndPath(
                            JoblessReincarnation.MOD_ID, "graduation_scene"));
    public static final int CHANT_TICKS = 400, RAIN_TICKS = 320;
    public static final int CHANT_LINES = 8, VERSE_TICKS = CHANT_TICKS / CHANT_LINES;
    public static final int APPROACH_TICKS = 110, HEAL_TICKS = 110;
    public static final int RESCUE_TICKS = APPROACH_TICKS + HEAL_TICKS;
    public static final int RAIN_RADIUS = 40, VIEW_DISTANCE = 64, LEASE_TICKS = 160;

    public enum Phase {
        LEADING,
        TETHERED,
        CHANT,
        RAIN,
        RESCUE,
        HEALING,
        RETURNING,
        END,
        AWAITING_READY,
        HANDOFF,
        SHELTER,
        STUDENT_TURN,
        GRADUATION;

        public boolean tethered() {
            return this == TETHERED
                    || this == AWAITING_READY
                    || this == CHANT
                    || this == RAIN
                    || this == RESCUE
                    || this == HEALING;
        }
    }

    public record Tree(
            BlockPos strikeBlock, Direction strikeFace, int expectedStateId, Vec3 tiePoint) {
        public Tree {
            strikeBlock = Objects.requireNonNull(strikeBlock).immutable();
            Objects.requireNonNull(strikeFace);
            if (expectedStateId < 0 || !validPoint(tiePoint))
                throw new IllegalArgumentException("Invalid scene tree");
        }

        public Vec3 hitPoint() {
            return Vec3.atCenterOf(strikeBlock).relative(strikeFace, 0.502);
        }
    }

    public GraduationScenePayload(UUID session, long revision, ResourceLocation dimension, Phase phase,
            long phaseStart, long sentAt, UUID tutorUuid, int tutorId, UUID horseUuid, int horseId,
            Vec3 centre, @Nullable Tree tree) {
        this(session, revision, dimension, phase, phaseStart, sentAt, tutorUuid, tutorId, horseUuid,
                horseId, centre, tree, null);
    }

    public GraduationScenePayload {
        Objects.requireNonNull(session);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(phase);
        Objects.requireNonNull(tutorUuid);
        Objects.requireNonNull(horseUuid);
        if (revision < 0
                || phaseStart > sentAt
                || !validPoint(centre)
                || phase.tethered() && tree == null)
            throw new IllegalArgumentException("Invalid graduation scene snapshot");
    }

    private static boolean validPoint(Vec3 pos) {
        return pos != null
                && Double.isFinite(pos.x)
                && Double.isFinite(pos.y)
                && Double.isFinite(pos.z);
    }

    public boolean matchesHorse(int id, UUID uuid) {
        return horseId == id && horseUuid.equals(uuid);
    }

    public boolean matchesTutor(int id, UUID uuid) {
        return tutorId == id && tutorUuid.equals(uuid);
    }

    public boolean coversRainColumn(double worldX, double worldZ) {
        double dx = worldX - centre.x, dz = worldZ - centre.z;
        return dx * dx + dz * dz <= RAIN_RADIUS * RAIN_RADIUS;
    }

    public static final StreamCodec<FriendlyByteBuf, GraduationScenePayload> STREAM_CODEC =
            StreamCodec.of(
                    (b, v) -> {
                        b.writeUUID(v.session);
                        b.writeVarLong(v.revision);
                        b.writeResourceLocation(v.dimension);
                        b.writeEnum(v.phase);
                        b.writeVarLong(v.phaseStart);
                        b.writeVarLong(v.sentAt);
                        b.writeUUID(v.tutorUuid);
                        b.writeVarInt(v.tutorId);
                        b.writeUUID(v.horseUuid);
                        b.writeVarInt(v.horseId);
                        b.writeVec3(v.centre);
                        b.writeNullable(
                                v.tree,
                                (buf, t) -> {
                                    buf.writeBlockPos(t.strikeBlock);
                                    buf.writeEnum(t.strikeFace);
                                    buf.writeVarInt(t.expectedStateId);
                                    buf.writeVec3(t.tiePoint);
                                });
                        b.writeNullable(v.studentField, StudentField::write);
                    },
                    b ->
                            new GraduationScenePayload(
                                    b.readUUID(),
                                    b.readVarLong(),
                                    b.readResourceLocation(),
                                    b.readEnum(Phase.class),
                                    b.readVarLong(),
                                    b.readVarLong(),
                                    b.readUUID(),
                                    b.readVarInt(),
                                    b.readUUID(),
                                    b.readVarInt(),
                                    b.readVec3(),
                                    b.readNullable(
                                            buf ->
                                                    new Tree(
                                                            buf.readBlockPos(),
                                                            buf.readEnum(Direction.class),
                                                            buf.readVarInt(),
                                                            buf.readVec3())),
                                    b.readNullable(StudentField::read)));

    public void applyClient() {
        dev.joblessreincarnation.client.graduation.GraduationSceneClient.receive(this);
    }

    @Override
    public Type<GraduationScenePayload> type() {
        return TYPE;
    }
}
