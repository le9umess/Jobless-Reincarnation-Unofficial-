package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import dev.joblessreincarnation.client.epic.RoxyEpicRenderer;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.npc.CaravaggioEntity;
import dev.joblessreincarnation.npc.RoxyTutorEntity;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HorseModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.AbstractHorseRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.HorseMarkingLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * The vanilla horse and saddle, with a render-only fall, recovery and lead for this particular
 * story horse.
 */
public final class CaravaggioRenderer extends AbstractHorseRenderer<Horse, HorseModel<Horse>> {
    private final RoxyEpicRenderer tutorPose = new RoxyEpicRenderer();
    private static final ResourceLocation COAT =
            ResourceLocation.withDefaultNamespace("textures/entity/horse/horse_darkbrown.png");
    private static final double ROLL_PIVOT = .85, LOWERING = .45;
    private static final float ROLL_ANGLE = 78;
    private static final double ROPE_RADIUS = .021, MAX_SAG = .36;
    private static final int SEGMENTS = 12;

    public CaravaggioRenderer(EntityRendererProvider.Context context) {
        super(context, new HorseModel<>(context.bakeLayer(ModelLayers.HORSE)), 1.1f);
        addLayer(new HorseMarkingLayer(this));
    }

    @Override
    public ResourceLocation getTextureLocation(Horse horse) {
        return COAT;
    }

    private static float prone(Horse horse, float partial) {
        var s = GraduationSceneClient.current();
        return s != null && s.matchesHorse(horse.getId(), horse.getUUID())
                ? GraduationSceneClient.horseTilt(s, partial)
                : 0;
    }

    @Override
    protected void setupRotations(
            Horse horse, PoseStack pose, float bob, float yaw, float partial, float scale) {
        super.setupRotations(horse, pose, bob, yaw, partial, scale);
        applyFall(pose, prone(horse, partial));
    }

    static void applyFall(PoseStack pose, float tilt) {
        if (tilt > 0) {
            pose.translate(0, ROLL_PIVOT - LOWERING * tilt, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(ROLL_ANGLE * tilt));
            pose.translate(0, -ROLL_PIVOT, 0);
        }
    }

    @Override
    public boolean shouldRender(Horse horse, Frustum frustum, double x, double y, double z) {
        if (super.shouldRender(horse, frustum, x, y, z)) return true;
        if (!horse.shouldRender(x, y, z)) return false;
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 anchor = anchor(horse, partial);
        return anchor != null
                && frustum.isVisible(
                        leadBounds(
                                horse.getPosition(partial).add(harnessOffset(horse, partial)),
                                anchor));
    }

    static AABB leadBounds(Vec3 harness, Vec3 anchor) {
        return new AABB(harness, anchor).expandTowards(0, -MAX_SAG, 0).inflate(ROPE_RADIUS);
    }

    private @Nullable Vec3 anchor(Horse horse, float partial) {
        if (!(horse instanceof CaravaggioEntity story)) return null;
        var s = GraduationSceneClient.current();
        if (s != null && !s.matchesHorse(horse.getId(), horse.getUUID())) return null;
        Vec3 end;
        if (s != null && s.phase().tethered()) {
            if (!GraduationSceneClient.treeCanHoldLead(s)) return null;
            end = s.tree().tiePoint();
            float age = GraduationSceneClient.age(s, partial);
            if (s.phase() == Phase.TETHERED && age < 5) {
                // The server has already cleared leaderId. The scene still identifies the hand
                // making the knot. Late observers start at the current phase time.
                if (!(GraduationSceneClient.actor(s.tutorId(), s.tutorUuid()) instanceof RoxyTutorEntity tutor)) return null;
                var palm = tutorPose.tetherLeftHand(tutor, partial);
                if (palm == null) return null;
                end = handToKnot(palm, end, age);
            }
        } else if (story.leaderId() >= 0
                && horse.level().getEntity(story.leaderId()) instanceof RoxyTutorEntity tutor) {
            if (s != null && !s.matchesTutor(tutor.getId(), tutor.getUUID())) return null;
            end = tutor.getRopeHoldPosition(partial);
        } else return null;
        return end.distanceToSqr(horse.getPosition(partial)) <= 16 * 16 ? end : null;
    }

    static Vec3 handToKnot(Vec3 palm, Vec3 knot, float age) {
        // Frame 15 of the 60 fps clip is tick 5. Keep the rope in her palm through tick 4,
        // then ease the last few centimetres onto the supported trunk face.
        float t = Mth.clamp(age - 4, 0, 1);
        return palm.lerp(knot, t * t * (3 - 2 * t));
    }

    private static Vec3 harnessOffset(Horse horse, float partial) {
        return harness(
                horse.getLeashOffset(partial),
                horse.getPreciseBodyRotation(partial),
                prone(horse, partial));
    }

    @Override
    public void render(
            Horse horse,
            float yaw,
            float partial,
            PoseStack pose,
            MultiBufferSource buffers,
            int light) {
        super.render(horse, yaw, partial, pose, buffers, light);
        Vec3 anchor = anchor(horse, partial);
        if (anchor == null) return;
        int endLight = LevelRenderer.getLightColor(horse.level(), BlockPos.containing(anchor));
        drawLead(
                buffers.getBuffer(RenderType.leash()),
                pose.last().pose(),
                harnessOffset(horse, partial),
                anchor.subtract(horse.getPosition(partial)),
                light,
                endLight);
    }

    /** Two joined triangle strips, with the vanilla leash shader's lightmap and fog. */
    static void drawLead(
            VertexConsumer out, Matrix4f matrix, Vec3 from, Vec3 end, int fromLight, int toLight) {
        Vec3 direction = end.subtract(from);
        if (direction.lengthSqr() < 1.0e-6) return;
        Vec3 normal = new Vec3(direction.z, 0, -direction.x);
        if (normal.lengthSqr() < 1.0e-6) normal = new Vec3(1, 0, 0);
        normal = normal.normalize().scale(ROPE_RADIUS);
        double sag = Math.min(MAX_SAG, direction.length() * .11);
        for (int strip = 0; strip < 2; strip++) {
            for (int step = 0; step <= SEGMENTS; step++) {
                int i = strip == 0 ? step : SEGMENTS - step;
                float t = (float) i / SEGMENTS;
                Vec3 centre = from.lerp(end, t).add(0, -4 * t * (1 - t) * sag, 0);
                int packed =
                        LightTexture.pack(
                                Math.round(
                                        Mth.lerp(
                                                t,
                                                (float) LightTexture.block(fromLight),
                                                LightTexture.block(toLight))),
                                Math.round(
                                        Mth.lerp(
                                                t,
                                                (float) LightTexture.sky(fromLight),
                                                LightTexture.sky(toLight))));
                int colour = (i & 1) == 0 ? 0xff876438 : 0xff73522d;
                ropeVertex(out, matrix, centre.subtract(normal), colour, packed);
                ropeVertex(out, matrix, centre.add(normal), colour, packed);
            }
            normal = direction.cross(normal).normalize().scale(ROPE_RADIUS);
        }
    }

    private static void ropeVertex(
            VertexConsumer out, Matrix4f matrix, Vec3 p, int colour, int packed) {
        out.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                .setColor(colour)
                .setLight(packed);
    }

    /**
     * Roll the vanilla lead attachment about the same pivot as the horse, then rotate into
     * world-space yaw.
     */
    static Vec3 harness(Vec3 offset, float yaw, float tilt) {
        double body = Math.toRadians(yaw), roll = Math.toRadians(ROLL_ANGLE * tilt);
        double lateral = offset.x * Math.cos(roll) + (offset.y - ROLL_PIVOT) * Math.sin(roll);
        double y =
                ROLL_PIVOT
                        - LOWERING * tilt
                        - offset.x * Math.sin(roll)
                        + (offset.y - ROLL_PIVOT) * Math.cos(roll);
        return new Vec3(
                Math.cos(body) * lateral - Math.sin(body) * offset.z,
                y,
                Math.sin(body) * lateral + Math.cos(body) * offset.z);
    }
}
