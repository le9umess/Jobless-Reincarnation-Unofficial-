package dev.joblessreincarnation.client.epic;

import com.google.gson.JsonElement;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.compat.epic.EpicCastAnimations;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.item.RenderItemBase;
import yesman.epicfight.model.armature.types.ToolHolderArmature;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

/** Epic Fight binds its main slot to the right tool joint even on left-handed players. */
final class AquaHeartiaRenderer extends RenderItemBase {
    AquaHeartiaRenderer(JsonElement skin) {
        super(skin);
    }

    @Override
    public void renderItemInHand(ItemStack stack, LivingEntityPatch<?> patch, InteractionHand hand,
            OpenMatrix4f[] joints, MultiBufferSource buffers, PoseStack poses, int light, float partialTick) {
        InteractionHand display = hand;
        if (patch.getOriginal() instanceof Player player && stack.is(ModContent.AQUA_HEARTIA.get())
                && player.getMainHandItem() == stack) {
            Minecraft client = Minecraft.getInstance();
            boolean firstPerson = client.getCameraEntity() == player && client.options.getCameraType().isFirstPerson();
            display = displayHand(hand, player.getMainArm(), firstPerson,
                    player.getOffhandItem().isEmpty(), standardGrip(patch));
            if (display != hand && casting(player)) {
                int left = patch.getParentJointOfHand(display).getId();
                int right = patch.getParentJointOfHand(hand).getId();
                joints = leftCastPose(joints, left, right);
            }
        }
        // Only this draw call changes socket and item transform. The logical use hand stays MAIN_HAND.
        super.renderItemInHand(stack, patch, display, joints, buffers, poses, light, partialTick);
    }

    private static boolean casting(Player player) {
        if (player.isUsingItem()) {
            return player.getUsedItemHand() == InteractionHand.MAIN_HAND
                    && player.getUseItem().is(ModContent.AQUA_HEARTIA.get());
        }
        return player.hasData(ModAttachments.EPIC_WATER_PHASE)
                && EpicCastAnimations.fromPhase(player.getData(ModAttachments.EPIC_WATER_PHASE)) != null;
    }

    // The casting clip aims the free palm at the orb. Mirror only the staff orientation across
    // the character's sagittal plane (S * R * S), keeping the actual left socket and its scale.
    static OpenMatrix4f[] leftCastPose(OpenMatrix4f[] joints, int left, int right) {
        if (left < 0 || right < 0 || left >= joints.length || right >= joints.length || left == right) return joints;
        OpenMatrix4f l = joints[left], r = joints[right];
        if (l == null || r == null) return joints;
        var scale = r.toScaleVector();
        if (!(scale.x > 1.0e-5F && scale.y > 1.0e-5F && scale.z > 1.0e-5F)) return joints;
        var mirror = OpenMatrix4f.removeScale(r, new OpenMatrix4f()).scale(l.toScaleVector());
        mirror.m01 = -mirror.m01;
        mirror.m02 = -mirror.m02;
        mirror.m10 = -mirror.m10;
        mirror.m20 = -mirror.m20;
        mirror.m30 = l.m30;
        mirror.m31 = l.m31;
        mirror.m32 = l.m32;
        var local = joints.clone();
        local[left] = mirror;
        return local;
    }

    private static boolean standardGrip(LivingEntityPatch<?> patch) {
        return patch.getArmature() instanceof ToolHolderArmature tools
                && tools.leftToolJoint() != null && tools.rightToolJoint() != null
                && patch.getParentJointOfHand(InteractionHand.MAIN_HAND) == tools.rightToolJoint()
                && patch.getParentJointOfHand(InteractionHand.OFF_HAND) == tools.leftToolJoint();
    }

    static InteractionHand displayHand(InteractionHand hand, HumanoidArm arm, boolean firstPerson,
            boolean emptyOffhand, boolean standardGrip) {
        // Leave dual wielding and animations that own other sockets entirely to EF.
        return hand == InteractionHand.MAIN_HAND && arm == HumanoidArm.LEFT
                && !firstPerson && emptyOffhand && standardGrip ? InteractionHand.OFF_HAND : hand;
    }
}
