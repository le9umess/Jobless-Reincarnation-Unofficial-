package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.client.omen.OmenGestureClient;
import dev.joblessreincarnation.magic.TrainingStaffItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.common.asm.enumextension.EnumProxy;
import net.neoforged.neoforge.client.IArmPoseTransformer;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Presentation only: casting state continues to come from ordinary item use. */
public final class WandClientExtensions implements IClientItemExtensions {
    /** Training staff top clasp ends at model Y17.35; Y18.8 leads +0.051 blocks ahead of the clasp along the wand axis. */
    static final float WAND_TIP_FOCUS_Y = 18.8F;
    @Override
    public boolean applyForgeHandTransform(PoseStack poseStack, LocalPlayer player, HumanoidArm arm,
            ItemStack itemInHand, float partialTick, float equipProcess, float swingProcess) {
        if (arm != player.getMainArm() || !isCastingWand(player, itemInHand)) return false;

        applyRaiseTransform(poseStack, player, arm, partialTick, equipProcess, raiseProgress(player, partialTick));
        return true;
    }

    public static void applyRaiseTransform(PoseStack poseStack, LocalPlayer player, HumanoidArm arm,
                                           float partialTick, float equipProcess, float raise) {
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        float breathing = Mth.sin((player.tickCount + partialTick) * 0.08F) * 0.003F * raise;

        // Start at vanilla's equipped-hand position. The model's display transform
        // places its grip at the origin; only the wrist moves, never the wand's scale.
        poseStack.translate(side * (0.56F - 0.18F * raise),
                -0.52F - 0.6F * equipProcess + 0.13F * raise + breathing,
                -0.72F - 0.22F * raise);
        poseStack.mulPose(Axis.XP.rotationDegrees(-60.0F * raise));
        poseStack.mulPose(Axis.YP.rotationDegrees(side * 8.0F * raise));
        poseStack.mulPose(Axis.ZP.rotationDegrees(side * 24.0F * raise));
    }

    /** Aqua Heartia A, main hand only. Reuse the same raise curve and wrist as the item renderer. */
    @Nullable
    static Vector3f aquaCastTip(LocalPlayer player, float partialTick) {
        if (!isCastingWand(player, player.getMainHandItem()) || OmenGestureClient.isActive(player)) return null;
        HumanoidArm arm = player.getMainArm();
        float side = arm == HumanoidArm.RIGHT ? 1.0F : -1.0F;
        float lift = raiseProgress(player, partialTick);
        PoseStack wrist = new PoseStack();
        applyRaiseTransform(wrist, player, arm, partialTick, 0.0F, lift);
        // Match the two first-person transforms of aqua_heartia.json, including left mirroring.
        wrist.translate(side * 3.98F / 16.0F, .88F / 16.0F, -3.055F / 16.0F);
        wrist.mulPose(Axis.XP.rotationDegrees(-25.0F));
        wrist.mulPose(Axis.YP.rotationDegrees(side * 91.0F));
        wrist.mulPose(Axis.ZP.rotationDegrees(side * 11.0F));
        // Blue stone ends at model Y26.3. Lead a little as the rod points into the screen,
        // so a forming orb clears the foreground stone instead of being buried in it.
        float y = (26.3F + 2.2F * lift - 8.0F) * (.49F / 16.0F);
        return wrist.last().pose().transformPosition(new Vector3f(0.0F, y, 0.0F));
    }

    /**
     * World-space focus at the apprentice wand's visible tip when rendered by vanilla's third-person player model.
     * Mirrors {@code LivingEntityRenderer}, {@code PlayerModel}, {@link ArmPoseParameters#WAND_CAST},
     * {@code ItemInHandLayer}, and {@code training_staff.json}'s third-person display transform for both hands.
     */
    @Nullable
    static Vec3 wandThirdPersonTip(Player player, float partialTick) {
        if (!isCastingWand(player, player.getMainHandItem()) || OmenGestureClient.isActive(player)) return null;
        if (player.isPassenger() || player.isFallFlying() || player.isVisuallySwimming() || player.isSleeping()
                || LivingEntityRenderer.isEntityUpsideDown(player)) return null;
        Pose pose = player.getPose();
        if (pose != Pose.STANDING && pose != Pose.CROUCHING) return null;

        boolean crouching = player.isCrouching();
        boolean slim = player instanceof AbstractClientPlayer clientPlayer
                && clientPlayer.getSkin().model() == PlayerSkin.Model.SLIM;
        HumanoidArm arm = player.getMainArm();
        boolean leftHand = arm == HumanoidArm.LEFT;
        int side = leftHand ? -1 : 1;
        float bodyRot = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        float headRot = Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot);
        float netHeadYaw = Mth.wrapDegrees(headRot - bodyRot);
        float headPitch = Mth.lerp(partialTick, player.xRotO, player.getXRot());
        float raise = raiseProgress(player, partialTick);
        float entityScale = player.getScale();
        float playerScale = 0.9375F * entityScale;

        PoseStack poses = new PoseStack();
        poses.mulPose(Axis.YP.rotationDegrees(180.0F - bodyRot));
        poses.scale(playerScale, playerScale, playerScale);
        poses.scale(-1.0F, -1.0F, 1.0F);
        poses.translate(0.0F, -1.501F, 0.0F);

        float armX = (leftHand ? 5.0F : -5.0F) + (slim ? (leftHand ? -0.5F : 0.5F) : 0.0F);
        // HumanoidModel.setupAnim resets both arms to y = 2.0 (5.2 crouching) for classic and slim models alike.
        float armY = crouching ? 5.2F : 2.0F;
        poses.translate(armX / 16.0F, armY / 16.0F, 0.0F);

        float targetPitch = headPitch * Mth.DEG_TO_RAD - Mth.HALF_PI + 0.08F;
        // HumanoidModel adds +0.4F after WAND_CAST subtracts -0.4F while crouching.
        float xRot = Mth.lerp(raise, crouching ? 0.4F : 0.0F, targetPitch);
        float yRot = Mth.lerp(raise, 0.0F, netHeadYaw * Mth.DEG_TO_RAD - side * 0.08F);
        float zRot = Mth.lerp(raise, 0.0F, -side * 0.04F);
        // Mirror AnimationUtils.bobModelPart (+1 right arm, -1 left arm) applied by HumanoidModel.setupAnim.
        float bobAge = player.tickCount + partialTick;
        zRot += side * (Mth.cos(bobAge * 0.09F) * 0.05F + 0.05F);
        xRot += side * Mth.sin(bobAge * 0.067F) * 0.05F;
        poses.mulPose(new Quaternionf().rotationZYX(zRot, yRot, xRot));

        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
        poses.mulPose(Axis.YP.rotationDegrees(180.0F));
        poses.translate((leftHand ? -1.0F : 1.0F) / 16.0F, 0.125F, -0.625F);

        // Match models/item/training_staff.json thirdperson_righthand / thirdperson_lefthand.
        poses.translate(0.0F, 0.0F, -1.68F / 16.0F);
        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
        poses.scale(0.6F, 0.6F, 0.6F);

        Vector3f local = poses.last().pose().transformPosition(
                new Vector3f(0.0F, (WAND_TIP_FOCUS_Y - 8.0F) / 16.0F, 0.0F));
        Vec3 base = player.getPosition(partialTick);
        double crouchOffset = crouching ? entityScale * -2.0 / 16.0 : 0.0;
        return new Vec3(base.x + local.x, base.y + crouchOffset + local.y, base.z + local.z);
    }

    @Override
    @Nullable
    public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        return hand == InteractionHand.MAIN_HAND && isCastingWand(entity, stack)
                ? ArmPoseParameters.WAND_CAST.getValue() : null;
    }

    private static boolean isCastingWand(LivingEntity entity, ItemStack stack) {
        return entity.isAlive() && entity.isUsingItem() && entity.getUseItemRemainingTicks() > 0
                && entity.getUsedItemHand() == InteractionHand.MAIN_HAND
                && TrainingStaffItem.isWand(stack)
                && ItemStack.isSameItem(stack, entity.getUseItem())
                && ItemStack.isSameItem(stack, entity.getMainHandItem());
    }

    private static float raiseProgress(LivingEntity entity, float partialTick) {
        float progress = Mth.clamp((entity.getTicksUsingItem() - 1.0F + partialTick) / 6.0F, 0.0F, 1.0F);
        return progress * progress * (3.0F - 2.0F * progress);
    }

    /**
     * Loaded only when the client ArmPose enum initializes. Keeping its parameters
     * in a separate class avoids resolving registries or the mod entry point early.
     */
    public static final class ArmPoseParameters {
        public static final EnumProxy<HumanoidModel.ArmPose> WAND_CAST = new EnumProxy<>(
                HumanoidModel.ArmPose.class, false, (IArmPoseTransformer) ArmPoseParameters::poseCastingArm);

        private static void poseCastingArm(HumanoidModel<?> model, LivingEntity entity, HumanoidArm arm) {
            ModelPart castingArm = arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
            int side = arm == HumanoidArm.RIGHT ? 1 : -1;
            float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
            float raise = OmenGestureClient.isActive(entity)
                    ? OmenGestureClient.lift(entity, partialTick) : raiseProgress(entity, partialTick);
            float pitch = model.head.xRot - Mth.HALF_PI + 0.08F;
            // HumanoidModel adds its crouch offset after the custom pose callback.
            if (model.crouching) pitch -= 0.4F;
            castingArm.xRot = Mth.lerp(raise, castingArm.xRot, pitch);
            castingArm.yRot = Mth.lerp(raise, castingArm.yRot, model.head.yRot - side * 0.08F);
            castingArm.zRot = Mth.lerp(raise, castingArm.zRot, -side * 0.04F);
            // The other arm retains vanilla's walking, carrying and idle motion.
        }

        private ArmPoseParameters() {}
    }
}
