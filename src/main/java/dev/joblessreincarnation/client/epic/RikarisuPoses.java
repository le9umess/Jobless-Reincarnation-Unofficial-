package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.compat.epic.TravelPoses;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;

/** R3 guardview.py:watch. The caller has already applied the one body scale.
 * Both soles start at Y=0 in the bind pose. Leave Root and both legs untouched. */
final class RikarisuPoses {
    private RikarisuPoses() {}

    static void draw(boolean snake, Armature rig, SkinnedMesh mesh, ResourceLocation skin, float scale,
                     PoseStack poses, MultiBufferSource buffers, int light) {
        rig.setPose(TravelPoses.guard(rig, snake));
        mesh.initialize();
        mesh.draw(poses, buffers, RenderType.entityCutoutNoCull(skin), light, 1, 1, 1, 1,
                OverlayTexture.NO_OVERLAY, rig, rig.getPoseMatrices());
        if (snake) scabbard(poses, buffers, light, scale);
    }

    private static void scabbard(PoseStack stack, MultiBufferSource buffers, int light, float scale) {
        stack.pushPose();
        try {
            stack.mulPose(TravelPoses.scabbard(scale));
            var game = Minecraft.getInstance();
            game.getItemRenderer().renderModelLists(game.getModelManager().getModel(NpcHeldModels.PASS_SCABBARD),
                    ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY, stack, buffers.getBuffer(Sheets.cutoutBlockSheet()));
        } finally {
            stack.popPose();
        }
    }
}
