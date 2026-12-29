package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.registry.ModContent;
import java.lang.reflect.Method;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import yesman.epicfight.api.utils.math.MathUtils;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.player.PlayerPatch;

/**
 * Places a chant's gathering focus at the visible staff tip on this client. First-person views keep the calibrated hand
 * screen offsets; observer and detached third-person views (including combat over-the-shoulder view) align the
 * apprentice wand's focus with its live third-person rendered tip across both vanilla and Epic Fight models. Looks
 * only, on this client only: gameplay, shot origin, sound and protocol stay unchanged.
 */
final class StaffTipView {
    /** The hand is always drawn at a field of view of 70, whatever the player's setting. */
    private static final double HAND_TAN = Math.tan(Math.toRadians(35.0));
    /** Right of and below the view's centre per block of depth, at the hand's field of view. Read off real shots: Punchy points the staff forward, while the vanilla hand holds it level. */
    private static final double RIGHT_POINTED = 0.364, DOWN_POINTED = 0.187, RIGHT_HELD = 0.18, DOWN_HELD = 0.06;

    /** @param caster the public entity id the server sent with the effect */
    static Vec3 focus(Vec3 world, int caster) {
        Minecraft minecraft = Minecraft.getInstance();
        var player = minecraft.player;
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (player == null) return world;
        if (player.getId() != caster || camera.isDetached() || camera.getEntity() != player) {
            return thirdPersonFocus(minecraft, world, caster);
        }
        double scale = Math.tan(Math.toRadians(minecraft.options.fov().get() / 2.0)) / HAND_TAN;
        double right, down;
        if (player.getMainHandItem().is(ModContent.AQUA_HEARTIA.get())) {
            // A is exempt from Punchy's hand and EF's first-person pass. Use its real cast hand.
            float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(true);
            Vector3f tip = WandClientExtensions.aquaCastTip(player, partial);
            if (tip == null || tip.z >= -0.01F) return world;
            right = -scale * tip.x / tip.z;
            down = scale * tip.y / tip.z;
        } else {
            boolean pointed = pointsForward();
            double side = player.getMainArm() == HumanoidArm.RIGHT ? 1.0 : -1.0;
            right = side * scale * (pointed ? RIGHT_POINTED : RIGHT_HELD);
            down = scale * (pointed ? DOWN_POINTED : DOWN_HELD);
        }
        Vector3f look = camera.getLookVector(), left = camera.getLeftVector(), up = camera.getUpVector();
        Vec3 eye = camera.getPosition();
        return new Vec3(eye.x + look.x - left.x * right - up.x * down, eye.y + look.y - left.y * right - up.y * down, eye.z + look.z - left.z * right - up.z * down);
    }

    /** Aligns only the apprentice wand in observer / detached third-person views; Aqua Heartia keeps the server focus. */
    private static Vec3 thirdPersonFocus(Minecraft minecraft, Vec3 world, int caster) {
        ClientLevel level = minecraft.level;
        if (level == null || !(level.getEntity(caster) instanceof Player target)) return world;
        ItemStack mainHand = target.getMainHandItem();
        if (!target.isAlive() || target.isSpectator()
                || !mainHand.is(ModContent.TRAINING_STAFF.get())
                || WandHeldModel.heldAtRest(target, mainHand)) {
            return world;
        }
        float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(true);
        var patch = EpicFightCapabilities.getPlayerPatch(target);
        Vec3 tip = (patch != null && patch.overrideRender())
                ? epicFightWandTip(target, patch, partial)
                : WandClientExtensions.wandThirdPersonTip(target, partial);
        return tip != null && clearFocus(level, target, partial, tip) ? tip : world;
    }

    /**
     * World-space focus at the apprentice wand's tip when drawn by Epic Fight's patched player model.
     * Mirrors {@code PatchedLivingEntityRenderer#mulPoseStack}, {@code PatchedItemInHandLayer},
     * {@code item_skins/training_staff.json} ({@code [0, 0, -0.13]}), and {@code models/item/training_staff.json}.
     */
    @Nullable
    private static Vec3 epicFightWandTip(Player target, PlayerPatch<?> patch, float partial) {
        if (LivingEntityRenderer.isEntityUpsideDown(target)) return null;
        var armature = patch.getArmature();
        if (armature == null) return null;
        var tool = patch.getParentJointOfHand(InteractionHand.MAIN_HAND);
        if (tool == null || tool.getName() == null || !armature.hasJoint(tool.getName())) return null;
        var animator = patch.getAnimator();
        if (animator == null) return null;
        var pose = animator.getPose(partial);
        if (pose == null) return null;
        OpenMatrix4f bound = armature.getBoundTransformFor(pose, tool);
        OpenMatrix4f model = patch.getModelMatrix(partial);
        if (bound == null || model == null) return null;

        PoseStack poses = new PoseStack();
        poses.mulPose(Axis.YP.rotationDegrees(180.0F));
        MathUtils.mulStack(poses, model);
        if (target.isCrouching()) poses.translate(0.0, 0.15, 0.0);
        MathUtils.mulStack(poses, bound);
        // Match item_skins/training_staff.json Tool_R / Tool_L offset and training_staff.json thirdperson_righthand.
        poses.translate(0.0F, 0.0F, -0.13F - 1.68F / 16.0F);
        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
        poses.scale(0.6F, 0.6F, 0.6F);

        Vector3f local = poses.last().pose().transformPosition(
                new Vector3f(0.0F, (WandClientExtensions.WAND_TIP_FOCUS_Y - 8.0F) / 16.0F, 0.0F));
        Vec3 base = target.getPosition(partial);
        double crouchOffset = target.isCrouching() ? target.getScale() * -2.0 / 16.0 : 0.0;
        return new Vec3(base.x + local.x, base.y + crouchOffset + local.y, base.z + local.z);
    }

    private static boolean clearFocus(ClientLevel level, Player target, float partial, Vec3 tip) {
        if (!Double.isFinite(tip.x) || !Double.isFinite(tip.y) || !Double.isFinite(tip.z)) return false;
        Vec3 eye = target.getEyePosition(partial);
        if (!Double.isFinite(eye.x) || !Double.isFinite(eye.y) || !Double.isFinite(eye.z)) return false;
        BlockPos at = BlockPos.containing(tip);
        if (!level.hasChunkAt(at) || inWater(level, tip)) return false;
        HitResult hit = level.clip(new ClipContext(eye, tip, ClipContext.Block.COLLIDER, ClipContext.Fluid.WATER, target));
        return hit.getType() == HitResult.Type.MISS;
    }

    private static boolean inWater(ClientLevel level, Vec3 point) {
        BlockPos pos = BlockPos.containing(point);
        var fluid = level.getFluidState(pos);
        if (!fluid.is(FluidTags.WATER)) return false;
        Vec3 local = point.subtract(Vec3.atLowerCornerOf(pos));
        return fluid.getShape(level, pos).toAabbs().stream().anyMatch(box -> box.contains(local));
    }

    // Cache only the public entry point. Switching combat mode can change ownership mid-session.
    private static boolean pointsForward() {
        if (!ModList.get().isLoaded("punchy")) return false;
        Method query = Punchy.HAND_OWNER;
        if (query == null) return true;
        try {
            // true means logical main hand, including left-handed players.
            return "punchy".equals(String.valueOf(query.invoke(null, true)));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return true; // Keep the installed-mod offset when the API cannot be called.
        }
    }

    private static final class Punchy {
        static final Method HAND_OWNER = findHandOwner();

        private static Method findHandOwner() {
            try {
                return Class.forName("punchy.api.PunchyApi", false, StaffTipView.class.getClassLoader())
                        .getMethod("handOwner", boolean.class);
            } catch (ReflectiveOperationException | SecurityException | LinkageError unavailable) {
                return null;
            }
        }
    }

    private StaffTipView() {}
}
