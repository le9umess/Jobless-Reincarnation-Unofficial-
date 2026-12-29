package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.compat.epic.TravelPoses;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.CampPose;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RuijerdActor;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector4f;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.client.model.Meshes.MeshAccessor;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.gameasset.Armatures;

/** Body-local poses in the normal EF actor pass. The server owns the role, phase, epoch and heading. */
final class FirstFirePoses {
    private static final MeshAccessor<SkinnedMesh> SPEAR = MeshAccessor.create(JoblessReincarnation.MOD_ID,
            "entity/ruijerd_spear_epic", loader -> loader.loadSkinnedMesh(SkinnedMesh::new));
    private static Armature source, propRig;

    private FirstFirePoses() {}

    /** The bottom vertex changes from hip/arm to boot during a rise. Never bake a seat-height offset. */
    private static float lift(Armature rig, SkinnedMesh mesh, TravelPoses.Frame frame) {
        if (frame.floorWeight() == 0) return 0;
        var skin = rig.getPoseAsTransformMatrix(frame.pose(), true);
        var point = new Vector4f();
        float bottom = Float.POSITIVE_INFINITY;
        int count = mesh.affectingJointCounts().length;
        for (int i = 0; i < count; i++) {
            mesh.getVertexPosition(i, point, skin);
            bottom = Math.min(bottom, point.y);
        }
        return frame.lift(bottom);
    }

    static void wake(RoaActor girl, Pose standing, Armature rig, SkinnedMesh mesh, ResourceLocation atlas,
                     PoseStack stack, MultiBufferSource buffers, int light, float partial) {
        float t = girl.campPose() == CampPose.ASLEEP ? 0 :
                (girl.level().getGameTime() - girl.campPoseSince() + partial) / CampPose.BLEND_TICKS;
        var frame = TravelPoses.wake(rig, standing, t);
        stack.translate(frame.x(), lift(rig, mesh, frame), 0);
        rig.setPose(frame.pose());
        draw(mesh, rig, atlas, stack, buffers, light);
    }

    static void ruijerd(RuijerdActor actor, Pose motion, Armature rig, SkinnedMesh mesh, ResourceLocation atlas,
                        PoseStack stack, MultiBufferSource buffers, int light, float partial) {
        float t = switch (actor.campPose()) {
            case SITTING -> 0;
            case RISING -> (actor.level().getGameTime() - actor.campPoseSince() + partial) / CampPose.BLEND_TICKS;
            default -> 1;
        };
        float progress = actor.campPose() == CampPose.STAND ? actor.getAttackAnim(partial) : 0;
        var frame = TravelPoses.ruijerd(rig, motion, t, progress);
        float lift = lift(rig, mesh, frame);
        rig.setPose(frame.pose());
        stack.pushPose();
        try {
            stack.translate(frame.x(), lift, 0);
            draw(mesh, rig, atlas, stack, buffers, light);
        } finally {
            stack.popPose();
        }
        stack.mulPose(TravelPoses.spear(rig, frame, lift));
        var template = Armatures.BIPED.get();
        if (template != source) {
            propRig = template.deepCopy();
            propRig.setPose(new Pose());
            source = template;
        }
        draw(SPEAR.get(), propRig, atlas, stack, buffers, light);
    }

    private static void draw(SkinnedMesh mesh, Armature rig, ResourceLocation atlas, PoseStack stack,
                             MultiBufferSource buffers, int light) {
        mesh.initialize();
        mesh.draw(stack, buffers, RenderType.entityCutoutNoCull(atlas), light, 1, 1, 1, 1,
                OverlayTexture.NO_OVERLAY, rig, rig.getPoseMatrices());
    }
}
