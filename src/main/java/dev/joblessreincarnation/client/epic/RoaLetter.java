package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;

/** The sealed envelope is a visual prop. Only finishing the letter gives a readable inventory item. */
final class RoaLetter {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");

    static void draw(PoseStack poses, Armature rig, MultiBufferSource buffers, int light, float scale) {
        var joint = rig.searchJointByName("Hand_R");
        if (joint == null) return;
        Vec3f local = OpenMatrix4f.transform3v(joint.getToOrigin(), new Vec3f(4.68F/16, 13.35F/16, 0), null);
        Vec3f hand = OpenMatrix4f.transform3v(rig.getPoseMatrices()[joint.getId()], local, null);
        var v = buffers.getBuffer(RenderType.entityCutoutNoCull(WHITE));
        poses.pushPose();
        try {
            poses.translate(hand.x - .093 / scale, hand.y + .097 / scale, hand.z - .113 / scale);
            poses.mulPose(Axis.XP.rotationDegrees(14));
            poses.mulPose(Axis.ZP.rotationDegrees(-7));
            float unit = .3125F / (scale * 32);
            poses.scale(unit, unit, unit);
            var pose = poses.last();
            rect(v, pose, light, 0x704623, -16, -10.5F, 16, 10.5F, 0);
            rect(v, pose, light, 0xC39C64, -15, -9.5F, 15, 9.5F, -.06F);
            for (int x=0; x<8; x++) {
                float y = 9.5F - (x + 1);
                rect(v, pose, light, 0x84502B, -15+x*2, y-1, 15-x*2, y, -.15F-x*.02F);
                rect(v, pose, light, 0xE6C48B, -15+x*2, y, 15-x*2, y+1, -.35F);
            }
            rect(v, pose, light, 0x6A170E, -2.5F, -1.5F, 2.5F, 3.5F, -.48F);
            rect(v, pose, light, 0xB6371B, -1.5F, -.5F, 1.5F, 2.5F, -.57F);
            rect(v, pose, light, 0xE57437, -.5F, 1.5F, 1.5F, 2.5F, -.66F);
        } finally {
            poses.popPose();
        }
    }
    private static void rect(VertexConsumer v, PoseStack.Pose pose, int light, int rgb,
                             float left, float low, float right, float high, float z) {
        vertex(v,pose,light,rgb,left,low,z);
        vertex(v,pose,light,rgb,left,high,z);
        vertex(v,pose,light,rgb,right,high,z);
        vertex(v,pose,light,rgb,right,low,z);
    }
    private static void vertex(VertexConsumer v, PoseStack.Pose pose, int light, int rgb, float x, float y, float z) {
        v.addVertex(pose,x,y,z).setColor(rgb | 0xFF000000).setUv(.5F,.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,0,0,-1);
    }
    private RoaLetter() {}
}
