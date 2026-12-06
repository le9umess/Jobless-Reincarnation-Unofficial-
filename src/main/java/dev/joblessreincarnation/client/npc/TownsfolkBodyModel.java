package dev.joblessreincarnation.client.npc;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.client.mesh.HumanoidMesh;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.gameasset.Armatures;

/** Uncancelled vanilla body pass, including the interval before a client entity has an EF patch. */
final class TownsfolkBodyModel extends PlayerModel<TownsfolkEntity> {
    private TownsfolkEntity.Role role = TownsfolkEntity.Role.MAN;
    private @Nullable AssetAccessor<? extends StaticAnimation> motion;
    private float clock;
    private @Nullable Armature sourceRig, privateRig;

    TownsfolkBodyModel(ModelPart root) { super(root, false); }

    @Override public void setupAnim(TownsfolkEntity entity, float stride, float speed, float age, float yaw, float pitch) {
        super.setupAnim(entity, stride, speed, age, yaw, pitch);
        role = entity.role();
        motion = entity.isPassenger() ? Animations.BIPED_MOUNT
                : entity.getDeltaMovement().y < -0.55 ? Animations.BIPED_FALL
                : speed > 0.05F ? Animations.BIPED_WALK : Animations.BIPED_IDLE;
        // Vanilla's biped walk uses cos(stride * 0.6662). Sample one EF walk clip per full stride cycle.
        clock = motion == Animations.BIPED_WALK ? stride * 0.6662F / Mth.TWO_PI : age / 20.0F;
    }

    @Override public void renderToBuffer(PoseStack poses, VertexConsumer vertices, int light, int overlay, int color) {
        var mesh = TownsfolkLook.mesh(role).get();
        var source = Armatures.BIPED.get();
        if (source != sourceRig) {
            sourceRig = source;
            privateRig = source == null ? null : source.deepCopy();
        }
        if (privateRig != null) privateRig.setPose(samplePose(privateRig));
        drawAtFeet(poses, vertices, light, overlay, color, mesh, privateRig);
    }

    static void drawAtFeet(PoseStack poses, VertexConsumer vertices, int light, int overlay, int color,
                           HumanoidMesh mesh, @Nullable Armature rig) {
        poses.pushPose();
        try {
            // LivingEntityRenderer has already rotated/scaled the entity. Undo only the player figure's
            // final feet offset and inverted model axes; the approved mesh starts at the sole.
            poses.translate(0, 1.501F, 0);
            poses.scale(-1, -1, 1);
            mesh.initialize();
            float r=FastColor.ARGB32.red(color)/255F, g=FastColor.ARGB32.green(color)/255F;
            float b=FastColor.ARGB32.blue(color)/255F, a=FastColor.ARGB32.alpha(color)/255F;
            if (rig == null) {
                mesh.draw(poses, vertices, Mesh.DrawingFunction.NEW_ENTITY, light, r, g, b, a, overlay);
            } else {
                mesh.drawPosed(poses, vertices, Mesh.DrawingFunction.NEW_ENTITY, light, r, g, b, a, overlay, rig, rig.getPoseMatrices());
            }
        } finally {
            poses.popPose();
        }
    }

    private Pose samplePose(Armature rig) {
        var clip = motion == null ? null : motion.get();
        float duration = clip == null ? 0 : clip.getTotalTime();
        float seconds = motion == Animations.BIPED_WALK ? clock * duration : clock;
        var pose = duration > 0 ? clip.getRawPose(seconds % duration) : new Pose();
        if (head.yRot != 0 || head.xRot != 0) {
            var inverse = new OpenMatrix4f(rig.getBoundTransformFor(pose, rig.searchJointByName("Head")))
                    .removeScale().removeTranslation().invert();
            var look = OpenMatrix4f.createRotatorDeg(-head.yRot * Mth.RAD_TO_DEG, OpenMatrix4f.transform3v(inverse, Vec3f.Y_AXIS, null))
                    .rotateDeg(-head.xRot * Mth.RAD_TO_DEG, OpenMatrix4f.transform3v(inverse, Vec3f.X_AXIS, null));
            var transform = pose.orElseEmpty("Head");
            transform.frontResult(JointTransform.fromMatrix(look), OpenMatrix4f::mul);
            pose.putJointData("Head", transform);
        }
        return pose;
    }
}
