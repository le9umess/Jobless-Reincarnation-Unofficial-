package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import dev.joblessreincarnation.compat.epic.FriendlyNpcEpicPatch;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.item.ItemStack;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.model.Meshes.MeshAccessor;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer;
import yesman.epicfight.gameasset.Armatures;

/** The original Gecko renderer retains name/shadow handling; the approved mesh owns the body pass. */
public final class V02NpcRenderer<T extends PathfinderMob> extends PatchedEntityRenderer<T, FriendlyNpcEpicPatch<T>,
        EntityRenderer<T>, SkinnedMesh> {
    private static final Map<String, MeshAccessor<SkinnedMesh>> MESHES = new ConcurrentHashMap<>();
    private static final V02NpcRenderer<FamilyResidentEntity> PAUL_PORTRAIT = new V02NpcRenderer<>("paul_epic", "paul", 1.1F, true);
    private static final V02NpcRenderer<FamilyResidentEntity> ZENITH_PORTRAIT = new V02NpcRenderer<>("zenith_epic", "zenith", 1.0F, false);
    private static final V02NpcRenderer<FamilyResidentEntity> LILIA_PORTRAIT = new V02NpcRenderer<>("lilia_epic", "lilia", 1.0F, false);
    private static final V02NpcRenderer<SylphietteEntity> SYLPHIE_PORTRAIT = new V02NpcRenderer<>("sylphiette_epic", "sylphie", 0.53F, false);

    private final MeshAccessor<SkinnedMesh> mesh;
    private final ResourceLocation texture;
    private final ResourceLocation idleClip;
    /** The eye shapes swapped in for blinks and expressions, or null to keep the painted eyes. */
    @org.jetbrains.annotations.Nullable private final NpcEyes eyes;
    private final float scale;
    private final boolean practiceSword;
    private Armature sourceRig, portraitRig;

    public V02NpcRenderer(String name, float scale, boolean practiceSword) {
        this(name, defaultIdleRole(name), scale, practiceSword);
    }

    private V02NpcRenderer(String name, String idleRole, float scale, boolean practiceSword) {
        mesh = MESHES.computeIfAbsent(name, key -> MeshAccessor.create(JoblessReincarnation.MOD_ID, "entity/" + key,
                loader -> loader.loadSkinnedMesh(SkinnedMesh::new)));
        texture = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "textures/entity/" + name + ".png");
        idleClip = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "v02/" + idleRole + "/idle");
        eyes = NpcEyes.forSkin(name);
        this.scale = scale;
        this.practiceSword = practiceSword;
    }

    private static String defaultIdleRole(String skinName) {
        if ("sylphiette_epic".equals(skinName)) return "sylphie";
        return skinName.endsWith("_epic") ? skinName.substring(0, skinName.length() - 5) : skinName;
    }

    /** Draw a GUI dialogue portrait on a private rig so the live NPC's Epic Fight patch is never disturbed. */
    public static void drawFamilyPortrait(FamilyResidentEntity resident, PoseStack poses, MultiBufferSource buffers, boolean heldProp) {
        V02NpcRenderer<FamilyResidentEntity> portrait = switch (resident.member()) {
            case PAUL -> PAUL_PORTRAIT;
            case ZENITH -> ZENITH_PORTRAIT;
            case LILIA -> LILIA_PORTRAIT;
        };
        portrait.drawPortrait(resident, poses, buffers, heldProp);
    }

    /** Draw Sylphie's GUI dialogue portrait on a private rig with her separate ears and ahoge. */
    public static void drawSylphiePortrait(SylphietteEntity child, PoseStack poses, MultiBufferSource buffers) {
        SYLPHIE_PORTRAIT.drawPortrait(child, poses, buffers, false);
    }

    private void drawPortrait(LivingEntity entity, PoseStack poses, MultiBufferSource buffers, boolean heldProp) {
        poses.pushPose();
        try {
            Armature rig = privateRig();
            rig.setPose(rawIdlePose());
            poses.scale(scale, scale, scale);
            SkinnedMesh model = mesh.get();
            model.initialize();
            RenderType skin = RenderType.entityTranslucent(eyes != null ? eyes.skin(entity) : texture);
            if (entity instanceof SylphietteEntity child && model.hasPart("rightEar") && model.hasPart("leftEar") && model.hasPart("ahoge")) {
                SylphietteSecondaryMotion.draw(child, model, rig, poses, buffers, skin, LightTexture.FULL_BRIGHT, 0);
            } else {
                model.draw(poses, buffers, skin, LightTexture.FULL_BRIGHT, 1, 1, 1, 1,
                        OverlayTexture.NO_OVERLAY, rig, rig.getPoseMatrices());
            }
            if (heldProp && practiceSword) renderPracticeSword(rig, poses, buffers, LightTexture.FULL_BRIGHT);
        } finally {
            poses.popPose();
        }
    }

    private Armature privateRig() {
        var source = Armatures.BIPED.get();
        if (source != sourceRig) {
            sourceRig = source;
            portraitRig = source.deepCopy();
        }
        return portraitRig;
    }

    private Pose rawIdlePose() {
        var ref = AnimationManager.<StaticAnimation>byKey(idleClip);
        if (ref == null) return new Pose();
        var clip = ref.get();
        return clip == null || clip.getTotalTime() <= 0 ? new Pose() : clip.getRawPose(0);
    }
    @Override public AssetAccessor<SkinnedMesh> getDefaultMesh() { return mesh; }
    @Override public void render(T entity, FriendlyNpcEpicPatch<T> patch, EntityRenderer<T> original,
            MultiBufferSource buffers, PoseStack poses, int light, float partialTick) {
        if (entity.isInvisible()) return;
        poses.pushPose();
        Armature armature = patch.getArmature();
        mulPoseStack(poses, armature, entity, patch, partialTick);
        poses.scale(scale, scale, scale);
        setArmaturePose(patch, armature, partialTick);
        SkinnedMesh model = mesh.get();
        model.initialize();
        // This moment's eyes: open, part of a blink, or an expression. Only the eye pixels differ between the skins.
        RenderType skin = RenderType.entityCutoutNoCull(eyes != null ? eyes.skin(entity) : texture);
        if (entity instanceof dev.joblessreincarnation.npc.SylphietteEntity child && model.hasPart("rightEar") && model.hasPart("leftEar") && model.hasPart("ahoge")) {
            SylphietteSecondaryMotion.draw(child, model, armature, poses, buffers, skin, light, partialTick);
        } else {
            model.draw(poses, buffers, skin, light, 1, 1, 1, 1,
                    OverlayTexture.NO_OVERLAY, armature, armature.getPoseMatrices());
        }
        if (practiceSword) renderPracticeSword(armature, poses, buffers, light);
        poses.popPose();
    }
    private void renderPracticeSword(Armature armature, PoseStack poses, MultiBufferSource buffers, int light) {
        poses.pushPose();
        // The authored palm centre is narrower than the standard EF Tool_R socket.
        if (!NpcHeldPropPose.apply(poses, armature, 4.8F, 13.15F, 0.0F)) { poses.popPose(); return; }
        // motion-v2 was calibrated against the blade axis Tool_R local -Z.
        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
        poses.mulPose(Axis.YP.rotationDegrees(180.0F));
        // Keep the held training sword the same physical size as the player item despite Paul’s mesh scale.
        float propScale = 1.12F / scale;
        poses.scale(propScale, propScale, propScale);
        poses.translate(-0.5F, -3.05F / 16.0F, -0.5F);
        var client = Minecraft.getInstance();
        client.getItemRenderer().renderModelLists(client.getModelManager().getModel(NpcHeldModels.PAUL_PRACTICE_SWORD),
                ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY, poses, buffers.getBuffer(Sheets.cutoutBlockSheet()));
        poses.popPose();
    }
}
