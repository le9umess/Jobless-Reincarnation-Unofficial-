package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/** Distant, local weather. This channel carries no exam, tree or actor information. */
public record GraduationSkyPayload(UUID session, long revision, ResourceLocation dimension,
                                   SkyPhase phase, long phaseStart, long sentAt, Vec3 centre, @Nullable SkyCloud cloud)
        implements CustomPacketPayload {
    public static final Type<GraduationSkyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_sky"));
    public static final int VIEW_DISTANCE = 160;
    public static final int CLEARING_TICKS = 12;

    public enum SkyPhase { CHANT, RAIN, CLEARING, END }

    /** Anonymous storm appearance. Actor, location of the shelter and personal progress are not transmitted. */
    public record SkyCloud(StudentField.CloudForm form, long chantStart, long formedAt) {}

    public GraduationSkyPayload(UUID session, long revision, ResourceLocation dimension,
            SkyPhase phase, long phaseStart, long sentAt, Vec3 centre) {
        this(session, revision, dimension, phase, phaseStart, sentAt, centre, null);
    }

    public GraduationSkyPayload {
        Objects.requireNonNull(session);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(phase);
        Objects.requireNonNull(centre);
        if (revision < 0 || phaseStart > sentAt || !Double.isFinite(centre.x)
                || !Double.isFinite(centre.y) || !Double.isFinite(centre.z))
            throw new IllegalArgumentException("Invalid graduation sky snapshot");
    }

    public static SkyPhase skyPhase(GraduationScenePayload.Phase phase, long age) {
        return switch (phase) {
            case CHANT -> SkyPhase.CHANT;
            case RAIN -> SkyPhase.RAIN;
            case RESCUE -> age < CLEARING_TICKS ? SkyPhase.CLEARING : SkyPhase.END;
            default -> SkyPhase.END;
        };
    }

    public static GraduationSkyPayload fromScene(GraduationScenePayload scene) {
        if (scene.studentField() != null) {
            var cloud = scene.studentField().cloud();
            var phase = switch (cloud.form()) {
                case NONE -> SkyPhase.END;
                case CHANTING -> SkyPhase.CHANT;
                case FEEDING, GRACE, SUPERCELL -> SkyPhase.RAIN;
                case CLEARING, DISSIPATING -> SkyPhase.CLEARING;
            };
            if (phase == SkyPhase.END) return end(scene.session(), scene.revision(), scene.dimension(), scene.sentAt());
            return new GraduationSkyPayload(scene.session(), scene.revision(), scene.dimension(), phase,
                    cloud.phaseStart(), scene.sentAt(), scene.centre(), new SkyCloud(cloud.form(), cloud.chantStart(), cloud.formedAt()));
        }
        var phase = skyPhase(scene.phase(), scene.sentAt() - scene.phaseStart());
        return phase == SkyPhase.END
                ? end(scene.session(), scene.revision(), scene.dimension(), scene.sentAt())
                : new GraduationSkyPayload(scene.session(), scene.revision(), scene.dimension(),
                        phase, scene.phaseStart(), scene.sentAt(), scene.centre());
    }

    public static GraduationSkyPayload end(UUID session, long revision, ResourceLocation dimension, long now) {
        return new GraduationSkyPayload(session, revision, dimension, SkyPhase.END, now, now, Vec3.ZERO);
    }

    public int clearingTicks() {
        return cloud == null ? CLEARING_TICKS : cloud.form() == StudentField.CloudForm.CLEARING ? 200 : 20;
    }

    /** Uses the same authoritative chant/rain boundaries as the detailed nearby scene. */
    public float stormTicks(long gameTime, float partial) {
        float age = Math.max(gameTime, sentAt) - phaseStart + partial;
        return timelineTicks(phase, age);
    }

    /** Both levels of detail sample the same storm, including its short decay after the strike. */
    public static float timelineTicks(SkyPhase phase, float age) {
        return switch (phase) {
            case CHANT -> Math.min(age, GraduationScenePayload.CHANT_TICKS);
            case RAIN -> GraduationScenePayload.CHANT_TICKS + Math.min(age, GraduationScenePayload.RAIN_TICKS);
            case CLEARING -> GraduationScenePayload.CHANT_TICKS + GraduationScenePayload.RAIN_TICKS + age;
            case END -> GraduationScenePayload.CHANT_TICKS + GraduationScenePayload.RAIN_TICKS + CLEARING_TICKS;
        };
    }

    public static final StreamCodec<FriendlyByteBuf, GraduationSkyPayload> STREAM_CODEC = StreamCodec.of(
            (b, v) -> {
                b.writeUUID(v.session);
                b.writeVarLong(v.revision);
                b.writeResourceLocation(v.dimension);
                b.writeEnum(v.phase);
                b.writeVarLong(v.sentAt);
                if (v.phase != SkyPhase.END) {
                    b.writeVarLong(v.phaseStart);
                    b.writeVec3(v.centre);
                    b.writeNullable(v.cloud, (buf, cloud) -> {
                        buf.writeEnum(cloud.form);
                        buf.writeVarLong(cloud.chantStart);
                        buf.writeVarLong(cloud.formedAt);
                    });
                }
            },
            b -> {
                UUID session = b.readUUID();
                long revision = b.readVarLong();
                var dimension = b.readResourceLocation();
                var phase = b.readEnum(SkyPhase.class);
                long sentAt = b.readVarLong();
                return phase == SkyPhase.END ? end(session, revision, dimension, sentAt)
                        : new GraduationSkyPayload(session, revision, dimension, phase,
                                b.readVarLong(), sentAt, b.readVec3(),
                                b.readNullable(buf -> new SkyCloud(buf.readEnum(StudentField.CloudForm.class),
                                        buf.readVarLong(), buf.readVarLong())));
            });

    public void applyClient() {
        dev.joblessreincarnation.client.graduation.GraduationSceneClient.receiveSky(this);
    }

    @Override public Type<GraduationSkyPayload> type() { return TYPE; }
}
