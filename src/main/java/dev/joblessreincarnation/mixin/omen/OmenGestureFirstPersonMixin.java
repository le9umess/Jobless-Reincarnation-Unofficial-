package dev.joblessreincarnation.mixin.omen;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.client.WandClientExtensions;
import dev.joblessreincarnation.client.omen.OmenGestureClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Override just the participating camera's hands, before Punchy can replace the native hand pass. */
@Mixin(value = ItemInHandRenderer.class, priority = 1100)
abstract class OmenGestureFirstPersonMixin {
    @Shadow private float offHandHeight;
    @Shadow private float oOffHandHeight;

    @Shadow
    private void renderArmWithItem(AbstractClientPlayer player, float partialTick, float pitch, InteractionHand hand,
                                   float swing, ItemStack stack, float equip, PoseStack pose,
                                   MultiBufferSource buffers, int light) {
        throw new AssertionError();
    }

    @Shadow
    private void renderPlayerArm(PoseStack pose, MultiBufferSource buffers, int light, float equip, float swing,
                                 HumanoidArm arm) {
        throw new AssertionError();
    }

    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true, order = 900)
    private void jobless$poseOwnerStaff(float partialTick, PoseStack pose, MultiBufferSource.BufferSource buffers,
                                      LocalPlayer player, int light, CallbackInfo callback) {
        if (Minecraft.getInstance().getCameraEntity() != player || !OmenGestureClient.isActive(player)) return;
        ItemStack wand = OmenGestureClient.renderedMainHand(player, player.getMainHandItem());
        ItemInHandRenderer renderer = (ItemInHandRenderer) (Object) this;
        HumanoidArm arm = player.getMainArm();
        boolean left = arm == HumanoidArm.LEFT;
        pose.pushPose();
        try {
            float pitchBob = Mth.lerp(partialTick, player.xBobO, player.xBob);
            float yawBob = Mth.lerp(partialTick, player.yBobO, player.yBob);
            pose.mulPose(Axis.XP.rotationDegrees((player.getViewXRot(partialTick) - pitchBob) * 0.1F));
            pose.mulPose(Axis.YP.rotationDegrees((player.getViewYRot(partialTick) - yawBob) * 0.1F));
            pose.pushPose();
            try {
                float lift = OmenGestureClient.lift(player, partialTick);
                // Keep the long head away from the center in either main-arm setting.
                pose.translate((left ? -0.10F : 0.10F) * lift, 0.0F, 0.0F);
                WandClientExtensions.applyRaiseTransform(pose, player, arm, partialTick, 0.0F, lift);
                if (!player.isInvisible()) {
                    pose.pushPose();
                    try {
                        // Rebase the stock, still forearm at the shared grip instead of its empty-hand position.
                        pose.translate(left ? 0.64F : -0.64F, 0.60F, 0.72F);
                        renderPlayerArm(pose, buffers, light, 0.0F, 0.0F, arm);
                    } finally {
                        pose.popPose();
                    }
                }
                renderer.renderItem(player, wand,
                        left ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                        left, pose, buffers, light);
            } finally {
                pose.popPose();
            }
            if (!player.getOffhandItem().isEmpty()) {
                float pitch = Mth.lerp(partialTick, player.xRotO, player.getXRot());
                float equip = 1.0F - Mth.lerp(partialTick, oOffHandHeight, offHandHeight);
                renderArmWithItem(player, partialTick, pitch, InteractionHand.OFF_HAND, 0.0F,
                        player.getOffhandItem(), equip, pose, buffers, light);
            }
        } finally {
            pose.popPose();
        }
        buffers.endBatch();
        callback.cancel();
    }
}
