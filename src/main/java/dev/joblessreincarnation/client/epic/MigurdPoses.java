package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.compat.epic.TravelPoses;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.MigurdActor.Person;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.gameasset.Animations;

/** The village's world pass and portrait share a pose, never an armature. The caller applies SCALE once. */
final class MigurdPoses {
    static final float SCALE = TravelPoses.MIGURD_SCALE;

    private static final List<String> LEGS = List.of("Thigh_R", "Leg_R", "Knee_R", "Thigh_L", "Leg_L", "Knee_L");

    private MigurdPoses() {}

    static void draw(MigurdActor actor, Armature rig, SkinnedMesh mesh, ResourceLocation skin,
                     PoseStack stack, MultiBufferSource buffers, int light, float partial, boolean portrait) {
        Person person = actor.person();
        boolean held = person == Person.ROWIN || person == Person.ROKUS;
        boolean blade = person == Person.ROWIN && actor.offering();
        boolean walking = !portrait && actor.walking() && !actor.nodding() && !actor.calling();
        float raise = walking ? actor.walkAnimation.speed(partial) / .26F : 0F;
        float nod = person == Person.GIRL && actor.nodding() ? Mth.lerp(partial, actor.xRotO, actor.getXRot()) : 0F;
        rig.setPose(TravelPoses.migurd(rig, motion(actor, partial, walking, held), held, blade, raise, nod));
        mesh.initialize();
        var layer = portrait ? RenderType.entityTranslucent(skin) : RenderType.entityCutoutNoCull(skin);
        mesh.draw(stack, buffers, layer, light, 1, 1, 1, 1, OverlayTexture.NO_OVERLAY, rig, rig.getPoseMatrices());
        if (held) prop(rig, stack, buffers, light, person == Person.ROKUS, blade);
    }

    private static Pose motion(MigurdActor actor, float partial, boolean walking, boolean held) {
        // The reviewed neutral standing pose also keeps the nod free of idle head rotation.
        // Use the same EF biped cycle and displacement clock as the village residents.
        // Keep the carrying shoulder and root in their reviewed model frame, including in portraits.
        if (!walking) return new Pose();
        var clip = Animations.BIPED_WALK.get();
        if (clip == null || clip.getTotalTime() <= 0) return new Pose();
        float period = clip.getTotalTime();
        float age = actor.walkAnimation.position(partial) * .6662F / Mth.TWO_PI * period;
        Pose sample = clip.getRawPose(Math.max(0, age) % period);
        if (!held) return sample;
        Pose body = new Pose();
        for (String joint : LEGS)
            if (sample.hasTransform(joint)) body.putJointData(joint, sample.get(joint).copy());
        return body;
    }

    private static void prop(Armature rig, PoseStack stack, MultiBufferSource buffers, int light,
                             boolean cane, boolean blade) {
        ModelResourceLocation model = blade ? NpcHeldModels.ROWIN_BLADE
                : cane ? NpcHeldModels.ROKUS_CANE : NpcHeldModels.ROWIN_SPEAR;
        stack.pushPose();
        try {
            stack.mulPose(TravelPoses.held(rig, cane, blade));
            var game = Minecraft.getInstance();
            game.getItemRenderer().renderModelLists(game.getModelManager().getModel(model), ItemStack.EMPTY,
                    light, OverlayTexture.NO_OVERLAY, stack, buffers.getBuffer(Sheets.cutoutBlockSheet()));
        } finally {
            stack.popPose();
        }
    }
}
