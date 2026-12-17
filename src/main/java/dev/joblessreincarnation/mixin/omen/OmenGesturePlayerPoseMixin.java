package dev.joblessreincarnation.mixin.omen;

import dev.joblessreincarnation.client.WandClientExtensions;
import dev.joblessreincarnation.client.omen.OmenGestureClient;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerRenderer.class)
abstract class OmenGesturePlayerPoseMixin {
    @Inject(method = "getArmPose", at = @At("HEAD"), cancellable = true)
    private static void jobless$poseOwnerStaff(AbstractClientPlayer player, InteractionHand hand,
                                              CallbackInfoReturnable<HumanoidModel.ArmPose> callback) {
        if (hand == InteractionHand.MAIN_HAND && OmenGestureClient.isActive(player)) {
            callback.setReturnValue(WandClientExtensions.ArmPoseParameters.WAND_CAST.getValue());
        }
    }
}
