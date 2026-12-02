package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.graduation.GraduationTutorMotion;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import dev.joblessreincarnation.client.npc.RoxyRendering;
import dev.joblessreincarnation.compat.epic.GraduationEpicClips;
import dev.joblessreincarnation.compat.epic.NpcGestureVisual;
import dev.joblessreincarnation.compat.epic.RoxyEpicPatch;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.registry.ModAttachments;
import java.util.HashMap;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.pipeline.VertexConsumerWrapper;
import org.joml.Vector3f;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.model.Meshes.MeshAccessor;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer;
import yesman.epicfight.gameasset.Armatures;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

/** Both the patched Pre event and the uncancelled base body pass draw this same skinned mesh. */
public final class RoxyEpicRenderer extends PatchedEntityRenderer<RoxyTutorEntity, RoxyEpicPatch,
        EntityRenderer<RoxyTutorEntity>, SkinnedMesh> {
    private static final String MODEL_PATH = "entity/roxy_epic_v01";
    public static final ResourceLocation MESH_FILE = id("animmodels/" + MODEL_PATH + ".json");
    public static final ResourceLocation IDLE_FILE = id("animmodels/animations/v02/roxy/idle.json");
    private static final MeshAccessor<SkinnedMesh> MESH = MeshAccessor.create(JoblessReincarnation.MOD_ID,
            MODEL_PATH, loader -> loader.loadSkinnedMesh(SkinnedMesh::new));
    private static final Set<String> UPPER_JOINTS = Set.of("Torso", "Chest", "Head",
            "Shoulder_R", "Arm_R", "Elbow_R", "Hand_R", "Tool_R",
            "Shoulder_L", "Arm_L", "Elbow_L", "Hand_L", "Tool_L");
    private Armature sourceRig, unpatchedRig;

    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path); }

    @Override public AssetAccessor<SkinnedMesh> getDefaultMesh() { return MESH; }

    @Override public void render(RoxyTutorEntity entity, RoxyEpicPatch patch, EntityRenderer<RoxyTutorEntity> renderer,
            MultiBufferSource buffers, PoseStack poses, int light, float partial) {
        drawBody(entity, patch, null, buffers, poses, light, partial);
    }

    /** Gecko has already applied Roxy's 0.79 scale in preRender on both entrances. */
    public void drawBody(LivingEntity entity, @Nullable RoxyEpicPatch patch, @Nullable String previewClip,
                         MultiBufferSource buffers, PoseStack poses, int light, float partial) {
        var client = Minecraft.getInstance();
        boolean translucent = entity.isInvisible() && client.player != null && !entity.isInvisibleTo(client.player);
        boolean outlineOnly = entity.isInvisible() && !translucent;
        if (outlineOnly && !client.shouldEntityAppearGlowing(entity)) return;
        patch = usablePatch(entity, patch);
        poses.pushPose();
        try {
            Armature rig = positionRig(entity, patch, poses, partial);
            rig.setPose(bodyPose(entity, rig, patch, previewClip, GraduationTutorMotion.sample(entity, partial), partial));

            var skin = NpcEyes.ROXY.skin(entity);
            var renderType = outlineOnly ? RenderType.outline(skin)
                    : translucent ? RenderType.itemEntityTranslucentCull(skin) : RenderType.entityCutoutNoCull(skin);
            int overlay = LivingEntityRenderer.getOverlayCoords(entity, 0);
            drawMesh(rig, poses, buffers, renderType, light, overlay, translucent ? 38f/255f : 1f);
            renderStaff(rig, poses, buffers, light, overlay, translucent, outlineOnly);
        } finally {
            poses.popPose();
        }
    }

    /** The dialogue renderer owns this rig. Sampling idle never sets a pose on the tutor's live Epic Fight patch. */
    public void drawPortrait(RoxyTutorEntity tutor, PoseStack poses, MultiBufferSource buffers, boolean staff) {
        Armature rig = privateRig();
        rig.setPose(rawClip("idle", 0, false));
        drawMesh(rig, poses, buffers, RenderType.entityTranslucent(NpcEyes.ROXY.skin(tutor)),
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1);
        if (staff) renderStaff(rig, poses, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, false, false);
    }

    private static void drawMesh(Armature rig, PoseStack poses, MultiBufferSource buffers, RenderType type,
                                 int light, int overlay, float alpha) {
        SkinnedMesh mesh = MESH.get();
        mesh.initialize();
        mesh.draw(poses, buffers, type, light, 1, 1, 1, alpha, overlay, rig, rig.getPoseMatrices());
    }

    private static @Nullable RoxyEpicPatch usablePatch(LivingEntity entity, @Nullable RoxyEpicPatch patch) {
        return patch != null && patch.getOriginal() == entity && patch.getArmature() != null && patch.getAnimator() != null
                ? patch : null;
    }

    private Armature positionRig(LivingEntity entity, @Nullable RoxyEpicPatch patch, PoseStack poses, float partial) {
        if (patch != null) {
            var rig = patch.getArmature();
            mulPoseStack(poses, rig, patch.getOriginal(), patch, partial);
            return rig;
        }
        unpatchedTransform(entity, poses, partial);
        return privateRig();
    }

    private Armature privateRig() {
        var source = Armatures.BIPED.get();
        if (source != sourceRig) {
            sourceRig = source;
            unpatchedRig = source.deepCopy();
        }
        return unpatchedRig;
    }

    private Pose bodyPose(LivingEntity entity, Armature rig, @Nullable RoxyEpicPatch patch, @Nullable String previewClip,
                          @Nullable GraduationTutorMotion.Sample motion, float partial) {
        Pose base = patch == null ? unpatchedPose(entity, previewClip, partial) : patch.getAnimator().getPose(partial);
        // EF samples look on each input clip. Do the same on the ordinary path so interpolation
        // fades live gaze out with the base pose, including partially raised arms or a cancelled chant.
        if (patch == null) applyUnpatchedHeadLook(entity, rig, base, partial);
        Pose pose = observedPose(base, entity, rig, patch, motion, partial);
        if (patch != null) setJointTransforms(patch, rig, pose, partial);
        return pose;
    }

    private static Pose observedPose(Pose base, LivingEntity entity, Armature rig, @Nullable RoxyEpicPatch patch,
                                     @Nullable GraduationTutorMotion.Sample motion, float partial) {
        if (motion == null || motion.weight() <= 0) return base;
        var ref = switch (motion.clip()) {
            case TETHER -> GraduationEpicClips.tether;
            case CHANT -> GraduationEpicClips.chant;
            case PANIC_RUN -> GraduationEpicClips.panicRun;
            case HEAL -> GraduationEpicClips.heal;
        };
        if (ref == null) return base;
        var clip = ref.get();
        if (clip == null || clip.getTotalTime() <= 0) return base;
        float time = Math.min(clip.getTotalTime(), motion.seconds());
        Pose pose = patch == null ? clip.getRawPose(time) : clip.getPoseByTime(patch, time, partial);
        if (patch == null && clip.doesHeadRotFollowEntityHead()) applyUnpatchedHeadLook(entity, rig, pose, partial);
        if (motion.clip() == GraduationTutorMotion.Clip.TETHER) pose = upperBody(base, pose);
        return motion.weight() < 1 ? Pose.interpolatePose(base, pose, motion.weight()) : pose;
    }

    /** Sample the same palm even if the horse draws before the tutor or the tutor is off camera. */
    public @Nullable Vec3 tetherLeftHand(RoxyTutorEntity tutor, float partial) {
        var motion = GraduationTutorMotion.sample(tutor, partial);
        if (motion == null || motion.clip() != GraduationTutorMotion.Clip.TETHER) return null;
        var patch = usablePatch(tutor, EpicFightCapabilities.getEntityPatch(tutor, RoxyEpicPatch.class));
        var transform = new PoseStack();
        float scale = RoxyRendering.SCALE;
        transform.scale(scale, scale, scale);
        var rig = positionRig(tutor, patch, transform, partial);
        var pose = bodyPose(tutor, rig, patch, null, motion, partial);
        return leftPalmWorld(rig, pose, transform, tutor.getPosition(partial));
    }

    private static @Nullable Vec3 leftPalmWorld(Armature rig, Pose pose, PoseStack transform, Vec3 feet) {
        var hand = rig.searchJointByName("Hand_L");
        if (hand == null) return null;
        var grip = OpenMatrix4f.transform3v(hand.getToOrigin(), new Vec3f(-4.6F / 16F, 13.45F / 16F, 0), null);
        var palm = OpenMatrix4f.transform3v(rig.getBoundTransformFor(pose, hand), grip, null);
        var offset = transform.last().pose().transformPosition(palm.x, palm.y, palm.z, new Vector3f());
        return feet.add(offset.x, offset.y, offset.z);
    }

    private static Pose upperBody(Pose base, Pose gesture) {
        Pose upper = new Pose(new HashMap<>(base.getJointTransformData()));
        for (String joint : UPPER_JOINTS)
            if (gesture.hasTransform(joint)) upper.putJointData(joint, gesture.get(joint));
        return upper;
    }

    private static void unpatchedTransform(LivingEntity entity, PoseStack poses, float partial) {
        LivingEntity facing = entity.getVehicle() instanceof LivingEntity vehicle ? vehicle : entity;
        poses.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partial, facing.yBodyRotO, facing.yBodyRot)));
        if (entity.isBaby()) poses.scale(.5f,.5f,.5f);
        if (LivingEntityRenderer.isEntityUpsideDown(entity)) {
            poses.translate(0, entity.getBbHeight() + .1f, 0);
            poses.mulPose(Axis.ZP.rotationDegrees(180));
        }
    }

    private static Pose unpatchedPose(LivingEntity entity, @Nullable String previewClip, float partial) {
        float clock = (entity.tickCount + partial) / 20f;
        if (previewClip != null) return rawClip(previewClip, clock, true);
        boolean moving = entity.walkAnimation.speed(partial) > .05f;
        Pose base = entity.isPassenger() || entity.getPose() == net.minecraft.world.entity.Pose.SITTING
                ? rawClip("sit", clock, true) : moving ? rawClip("walk", entity.walkAnimation.position(partial)/(4*.744f), true)
                : rawClip("idle", clock, true);
        var state = entity.getExistingDataOrNull(ModAttachments.NPC_GESTURE_VISUAL);
        if (state == null || !state.live()) return base;
        boolean lecture = state.kind() == NpcGestureVisual.Kind.LECTURE;
        if (!lecture && state.kind() != NpcGestureVisual.Kind.GREETING) return base;
        float age = (float) state.age(partial);
        Pose gesture = rawClip(lecture ? "lecture" : "greeting", Math.max(0, age - NpcGestureVisual.ENTRY_TICKS) / 20, false);
        if (lecture) gesture = upperBody(base, gesture);
        return Pose.interpolatePose(base, gesture, Mth.clamp(age / NpcGestureVisual.ENTRY_TICKS, 0f, 1f));
    }

    /** Match LivingEntityPatch.poseTick's look correction while a client has no patch yet. */
    private static void applyUnpatchedHeadLook(LivingEntity entity, Armature rig, Pose pose, float partial) {
        if (!pose.hasTransform("Head")) return;
        float yaw = Mth.rotLerp(partial, Mth.wrapDegrees(entity.yBodyRotO - entity.yHeadRotO),
                Mth.wrapDegrees(entity.yBodyRot - entity.yHeadRot));
        float pitch = Mth.rotLerp(partial, entity.xRotO, entity.getXRot());
        if (yaw == 0f && pitch == 0f) return;
        var inverse = new OpenMatrix4f(rig.getBoundTransformFor(pose, rig.searchJointByName("Head")))
                .removeScale().removeTranslation().invert();
        var look = OpenMatrix4f.createRotatorDeg(yaw, OpenMatrix4f.transform3v(inverse, Vec3f.Y_AXIS, null))
                .rotateDeg(-pitch, OpenMatrix4f.transform3v(inverse, Vec3f.X_AXIS, null));
        pose.orElseEmpty("Head").frontResult(JointTransform.fromMatrix(look), OpenMatrix4f::mul);
    }

    private static Pose rawClip(String name, float seconds, boolean loop) {
        var ref = AnimationManager.<StaticAnimation>byKey(id("v02/roxy/" + name));
        if (ref == null) return new Pose();
        var clip = ref.get();
        if (clip == null || clip.getTotalTime() <= 0) return new Pose();
        float end = clip.getTotalTime();
        return clip.getRawPose(loop ? seconds % end : Math.min(seconds,end));
    }

    private static void renderStaff(Armature armature, PoseStack poses, MultiBufferSource buffers, int light,
                                    int overlay, boolean translucent, boolean outlineOnly) {
        poses.pushPose();
        try {
            if (!NpcHeldPropPose.apply(poses, armature, 4.6F, 13.45F, 0.0F)) return;
            poses.mulPose(Axis.XP.rotationDegrees(5.27F));
            poses.mulPose(Axis.YP.rotationDegrees(180.0F));
            poses.scale(0.96F, 0.96F, 0.96F);
            poses.translate(-0.5F, -14.0F / 16.0F, -0.5F);
            var minecraft = Minecraft.getInstance();
            VertexConsumer vertices = buffers.getBuffer(outlineOnly ? RenderType.outline(TextureAtlas.LOCATION_BLOCKS)
                    : translucent ? Sheets.translucentItemSheet() : Sheets.cutoutBlockSheet());
            if (translucent) vertices = new TranslucentStaff(vertices);
            minecraft.getItemRenderer().renderModelLists(minecraft.getModelManager().getModel(NpcHeldModels.ROXY_STAFF),
                    ItemStack.EMPTY, light, overlay, poses, vertices);
        } finally {
            poses.popPose();
        }
    }

    private static final class TranslucentStaff extends VertexConsumerWrapper {
        TranslucentStaff(VertexConsumer target) { super(target); }
        @Override public VertexConsumer setColor(int red,int green,int blue,int alpha) {
            return super.setColor(red,green,blue,Math.round(alpha * (38f/255f)));
        }
    }
}
