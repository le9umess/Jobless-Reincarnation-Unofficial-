package dev.joblessreincarnation.client.roa.coach;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/** One vehicle. The horse and driver are part of the model, the two passengers are real entities. */
public final class RoaCoachRenderer extends EntityRenderer<RoaCoachEntity> {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "textures/entity/roa_coach/coach.png");
    private final RoaCoachModel model;
    private final Map<RoaCoachEntity, Travel> odometers = new WeakHashMap<>();

    public RoaCoachRenderer(EntityRendererProvider.Context context) {
        super(context);
        model = RoaCoachModel.read(context.getResourceManager());
        shadowRadius = 1.12F;
        shadowStrength = 0.68F;
    }

    @Override
    public ResourceLocation getTextureLocation(RoaCoachEntity coach) {
        return TEXTURE;
    }

    @Override
    public boolean shouldRender(RoaCoachEntity coach, Frustum frustum, double x, double y, double z) {
        if (!coach.shouldRender(x, y, z)) return false;
        // The shafts and horse reach 4.9 blocks ahead of the chassis centre.
        AABB bounds = coach.getBoundingBoxForCulling().inflate(4.1, 0.55, 4.1);
        return coach.noCulling || frustum.isVisible(bounds);
    }

    @Override
    public void render(RoaCoachEntity coach, float yaw, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light) {
        Travel motion = odometers.computeIfAbsent(coach, key -> new Travel());
        motion.update(coach, partialTick);
        model.pose(motion.distance, motion.stride);
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-Mth.rotLerp(partialTick, coach.yRotO, coach.getYRot())));
        VertexConsumer buffer = buffers.getBuffer(RenderType.entityCutout(TEXTURE));
        model.body.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
        model.lanterns.render(pose, buffer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        pose.popPose();
        super.render(coach, yaw, partialTick, pose, buffers, light);
    }

    /** Integrate actual rendered displacement once, even if the same frame is drawn in two passes.
     * A skip, a new tracker or a long gap must not fling the wheels around. */
    private static final class Travel {
        private double x;
        private double z;
        private double sampledAt = Double.NaN;
        private float distance;
        private float stride;

        void update(RoaCoachEntity coach, float partialTick) {
            double time = coach.tickCount + (double) partialTick;
            double dt = time - sampledAt;
            if (dt == 0) return;
            double px = Mth.lerp(partialTick, coach.xOld, coach.getX());
            double pz = Mth.lerp(partialTick, coach.zOld, coach.getZ());
            double delta = Math.hypot(px - x, pz - z);
            if (dt > 0 && dt <= 4.0 && delta <= 2.0) {
                distance += (float) delta;
                float amount = (float) Math.min(1.0, delta / dt * 10.0);
                stride = Mth.lerp((float) (1.0 - Math.exp(-dt)), stride, amount);
            } else {
                stride = 0;
            }
            sampledAt = time;
            x = px;
            z = pz;
        }
    }
}
