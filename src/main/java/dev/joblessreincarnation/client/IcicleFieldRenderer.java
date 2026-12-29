package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.magic.IcicleFieldEntity;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * Icicle Field on the ground (OFF7-03 visual study): pale frost stamps laid out by {@link IcicleFieldLook}. They spread
 * from the centre outward while the field forms, linger a moment once it starts to fade, then recede from the edge
 * inward. Each sits on the surface under it as it is now (water, then the frosted ice the server makes of it, then water
 * again) and only where the field can see it, never behind a wall. Lit like the ground beneath, never full-bright, so in
 * the dark the frost stays dark rather than glowing. Display only; the server alone decides what the cold touches.
 *
 * <p>Shader and FPS hygiene: skips Iris shadow passes via {@link ShaderPacks#shadowPass()}, uses static read-only quad
 * corner/UV tables, and emits stamps directly without per-stamp {@link PoseStack} push/pop.
 */
public final class IcicleFieldRenderer extends EntityRenderer<IcicleFieldEntity> {
    private static final ResourceLocation FROST = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
            "textures/entity/icicle_field/frost.png");
    private static RenderType frostLayer;
    /** The frost lingers this long after the field starts fading, then recedes over the rest of the fade. */
    private static final float LINGER = 8.0F;
    private static final float HALF_CARD = IcicleFieldLook.CARD * 0.5F;
    private static final float[] CORNER_X = {-HALF_CARD, -HALF_CARD, HALF_CARD, HALF_CARD};
    private static final float[] CORNER_Z = {-HALF_CARD, HALF_CARD, HALF_CARD, -HALF_CARD};
    private static final float[] UV_U = {0.0F, 0.0F, 1.0F, 1.0F};
    private static final float[] UV_V = {0.0F, 1.0F, 1.0F, 0.0F};
    /** Render thread only: the block a stamp takes its light from. */
    private static final BlockPos.MutableBlockPos SCRATCH_POS = new BlockPos.MutableBlockPos();

    public IcicleFieldRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
    }

    @Override public ResourceLocation getTextureLocation(IcicleFieldEntity field) { return FROST; }

    /** The field's own box is tiny; the frost covers the whole disc, so cull on that. */
    @Override public boolean shouldRender(IcicleFieldEntity field, Frustum frustum, double x, double y, double z) {
        return frustum.isVisible(field.getBoundingBox().inflate(IcicleFieldEntity.RADIUS + 0.5, 1, IcicleFieldEntity.RADIUS + 0.5));
    }

    @Override public void render(IcicleFieldEntity field, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (ShaderPacks.shadowPass()) return;
        float age = field.ageTicks(partial);
        float fadeStart = field.fadeGameTime() - field.startGameTime();
        float grow = Mth.clamp(age / IcicleFieldEntity.FORM_TICKS, 0.0F, 1.0F);
        float recede = Mth.clamp((age - fadeStart - LINGER) / (IcicleFieldEntity.FADE_TICKS - LINGER), 0.0F, 1.0F);
        float reach = Math.min(grow, 1.0F - recede);
        if (reach <= 0.0F) return;

        IcicleFieldLook.Layout layout = IcicleFieldLook.of(field);
        RenderType layer = frostLayer;
        if (layer == null) {
            frostLayer = layer = RenderType.entityTranslucent(FROST);
        }
        VertexConsumer out = buffers.getBuffer(layer);
        PoseStack.Pose entry = pose.last();
        Level level = field.level();
        double fieldX = field.getX();
        double fieldY = field.getY();
        double fieldZ = field.getZ();

        int count = layout.stamps.size();
        for (int i = 0; i < count; i++) {
            IcicleFieldLook.Stamp stamp = layout.stamps.get(i);
            if (!layout.seen[i] || stamp.edge() > reach) continue;
            // Denser near the centre, thinner toward the edge; a soft front where the frost is spreading or receding.
            float alpha = (0.95F - 0.4F * stamp.edge()) * Mth.clamp((reach - stamp.edge()) * 5.0F, 0.0F, 1.0F);
            if (alpha <= 0.01F) continue;
            double y = layout.ground[i];
            int lit = LevelRenderer.getLightColor(level, SCRATCH_POS.set(stamp.x(), y + 0.2, stamp.z()));
            float dx = (float) (stamp.x() - fieldX);
            float dy = (float) (y - fieldY + stamp.lift());
            float dz = (float) (stamp.z() - fieldZ);
            quad(entry, out, dx, dy, dz, stamp.turn() & 3, alpha, lit);
        }
    }

    /** A flat stamp facing up, its texture turned by quarter turns. */
    private static void quad(PoseStack.Pose pose, VertexConsumer out, float dx, float dy, float dz, int turn, float alpha, int light) {
        int a = Math.round(alpha * 255.0F);
        for (int i = 0; i < 4; i++) {
            int uvIdx = (i + turn) & 3;
            out.addVertex(pose, dx + CORNER_X[i], dy, dz + CORNER_Z[i]).setColor(255, 255, 255, a).setUv(UV_U[uvIdx], UV_V[uvIdx])
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0.0F, 1.0F, 0.0F);
        }
    }
}
