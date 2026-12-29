package dev.joblessreincarnation.client.aura;

import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

/** Draw the local player's skin arm once, alongside the vanilla practice sword. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class PracticeSwordArm {
    private static final PracticeArmPose.Frame FRAME = new PracticeArmPose.Frame();

    private PracticeSwordArm() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void begin(RenderFrameEvent.Pre event) {
        FRAME.reset();
    }

    // Already cancelled hands (including a successful GATHER render) never enter this listener.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void ordinary(RenderHandEvent event) {
        draw(event, 0F);
    }

    /** Called by AuraBlade after its real item pass, inside the raised pose, before cancellation. */
    static void drawRaised(RenderHandEvent event, float raise) {
        draw(event, raise);
    }

    private static void draw(RenderHandEvent event, float raise) {
        if (ShaderPacks.shadowPass() || FirstPersonHand.repeated()) return;
        if (event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND
                || PunchyFirstPerson.practiceModelActive()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.level != player.level()
                || mc.getCameraEntity() != player || !mc.options.getCameraType().isFirstPerson()
                || mc.gameRenderer.getMainCamera().isDetached() || mc.options.hideGui
                || !player.isAlive() || player.isSleeping() || player.isSpectator() || player.isInvisible()
                || player.isScoping() || player.isAutoSpinAttack()) return;
        if (!PracticeArmPose.matches(event.getHand() == InteractionHand.MAIN_HAND,
                event.getItemStack(), player.getMainHandItem())) return;
        var patch = EpicFightCapabilities.getCachedLocalPlayerPatch();
        if (patch == null || patch.getOriginal() != player || !patch.isEpicFightMode()) return;
        if (!(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        if (!FRAME.enter()) return;
        try {
            boolean right = player.getMainArm() == HumanoidArm.RIGHT;
            boolean usingMain = player.isUsingItem() && player.getUseItemRemainingTicks() > 0
                    && player.getUsedItemHand() == InteractionHand.MAIN_HAND;
            float swing = usingMain ? 0F : event.getSwingProgress();
            var arm = PracticeArmPose.sample(right, event.getEquipProgress(), swing, raise);
            if (arm == null || !FRAME.claim(PunchyFirstPerson.drawPracticeArm(player))) return;
            float side = right ? 1F : -1F;
            boolean slim = player.getSkin().model() == PlayerSkin.Model.SLIM;
            var pose = event.getPoseStack();
            pose.pushPose();
            try {
                // Preserve the event's camera, walking bob and any existing GATHER lift.
                pose.translate(arm.x(), arm.y(), arm.z());
                pose.mulPose(Axis.ZP.rotationDegrees(arm.roll()));
                pose.mulPose(Axis.XP.rotationDegrees(arm.pitch()));
                pose.scale(PracticeArmPose.WIDTH, arm.length(), PracticeArmPose.WIDTH);
                pose.translate(side * (slim ? 5.5F : 6F) / 16F, -(slim ? 11.5F : 11F) / 16F, 0F);
                if (right) renderer.renderRightHand(pose, event.getMultiBufferSource(), event.getPackedLight(), player);
                else renderer.renderLeftHand(pose, event.getMultiBufferSource(), event.getPackedLight(), player);
            } finally {
                pose.popPose();
            }
        } finally {
            FRAME.leave();
        }
    }
}
