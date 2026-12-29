package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import dev.joblessreincarnation.compat.epic.FriendlyNpcEpicPatch;
import dev.joblessreincarnation.compat.epic.NpcEpicAnimations;
import dev.joblessreincarnation.compat.epic.NpcEpicAnimations.BoreasPose;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import dev.joblessreincarnation.roa.BoreasHost;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.RikarisuGuard;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RuijerdActor;
import dev.joblessreincarnation.roa.CampPose;
import java.util.List;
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
import yesman.epicfight.api.animation.JointTransform;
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
    private static final MeshAccessor<SkinnedMesh> SEATED = MeshAccessor.create(JoblessReincarnation.MOD_ID,
            "entity/ghislaine_roa_seated_epic", loader -> loader.loadSkinnedMesh(SkinnedMesh::new));
    private static final V02NpcRenderer<FamilyResidentEntity> PAUL_PORTRAIT = new V02NpcRenderer<>("paul_epic", "paul", 1.1F, true);
    private static final V02NpcRenderer<FamilyResidentEntity> ZENITH_PORTRAIT = new V02NpcRenderer<>("zenith_epic", "zenith", 1.0F, false);
    private static final V02NpcRenderer<FamilyResidentEntity> LILIA_PORTRAIT = new V02NpcRenderer<>("lilia_epic", "lilia", 1.0F, false);
    private static final V02NpcRenderer<SylphietteEntity> SYLPHIE_PORTRAIT = new V02NpcRenderer<>("sylphiette_epic", "sylphie", 0.53F, false);

    // World and portrait use the same mesh, skin and net scale. Only portraits use privateRig().
    static final V02NpcRenderer<RoaActor> ERIS =
            new V02NpcRenderer<>("eris_roa_epic", "zenith", .609375F, false);
    private static final V02NpcRenderer<RoaActor> ERIS_12 =
            new V02NpcRenderer<>("eris_roa_12_epic", "zenith", .796875F, false);
    private static final V02NpcRenderer<RoaActor> TRAVEL =
            new V02NpcRenderer<>("eris_travel_epic", "zenith", .796875F, false);
    private static final V02NpcRenderer<RoaActor> INNER =
            new V02NpcRenderer<>("eris_travel_inner_epic", "eris_travel_epic", "zenith", .796875F, false);
    static final V02NpcRenderer<MigurdActor> ROWIN_MIGURDIA =
            new V02NpcRenderer<>("rowin_epic", "roxy", MigurdPoses.SCALE, false);
    static final V02NpcRenderer<MigurdActor> ROKUS_MIGURDIA =
            new V02NpcRenderer<>("rokus_epic", "roxy", MigurdPoses.SCALE, false);
    static final V02NpcRenderer<MigurdActor> ROKARI_MIGURDIA =
            new V02NpcRenderer<>("rokari_epic", "roxy", MigurdPoses.SCALE, false);
    static final V02NpcRenderer<MigurdActor> MIGURD_VILLAGER_GIRL =
            new V02NpcRenderer<>("migurd_girl_epic", "roxy", MigurdPoses.SCALE, false);
    static final V02NpcRenderer<RikarisuGuard> RIKARISU_GUARD_SNAKE =
            new V02NpcRenderer<>("pass_serpent_epic", "paul", 1.015F, false);
    static final V02NpcRenderer<RikarisuGuard> RIKARISU_GUARD_BOAR =
            new V02NpcRenderer<>("pass_boar_epic", "paul", 1.035F, false);
    static final V02NpcRenderer<RuijerdActor> RUIJERD =
            new V02NpcRenderer<>("ruijerd_epic", "paul", 1.059375F, false);
    static final V02NpcRenderer<RoaActor> GHISLAINE =
            new V02NpcRenderer<>("ghislaine_roa_epic", "paul", 1.05F, false);
    static final V02NpcRenderer<BoreasHost> PHILIP =
            new V02NpcRenderer<>("philip_roa_epic", "paul", 1.003125F, false);
    static final V02NpcRenderer<BoreasHost> SAUROS =
            new V02NpcRenderer<>("sauros_roa_epic", "paul", 1.059375F, false);

    private static V02NpcRenderer<RoaActor> appearance(RoaActor actor) {
        if (!actor.isEris()) return GHISLAINE;
        if (actor.olderEris() && actor.campTraveller()) {
            return actor.travelCloak() && actor.campPose() != CampPose.ASLEEP && actor.campPose() != CampPose.WAKING
                    ? TRAVEL : INNER;
        }
        return actor.olderEris() ? ERIS_12 : ERIS;
    }

    private static V02NpcRenderer<BoreasHost> appearance(BoreasHost host) {
        return host.philip() ? PHILIP : SAUROS;
    }

    private ResourceLocation migurdSkin(MigurdActor actor) {
        return eyes == null ? texture : eyes.skin(actor);
    }

    static V02NpcRenderer<MigurdActor> migurd(MigurdActor actor) {
        return switch (actor.person()) {
            case ROWIN -> ROWIN_MIGURDIA;
            case ROKUS -> ROKUS_MIGURDIA;
            case ROKARI -> ROKARI_MIGURDIA;
            case GIRL -> MIGURD_VILLAGER_GIRL;
        };
    }

    public static void drawMigurdPortrait(MigurdActor actor, PoseStack poses, MultiBufferSource buffers) {
        migurd(actor).drawPortrait(actor, poses, buffers, false);
    }

    public static void drawGuardPortrait(RikarisuGuard guard, PoseStack poses, MultiBufferSource buffers) {
        var appearance = guard.snake() ? RIKARISU_GUARD_SNAKE : RIKARISU_GUARD_BOAR;
        appearance.drawPortrait(guard, poses, buffers, false);
    }

    static ResourceLocation roaTexture(RoaActor actor) { return appearance(actor).texture; }

    ResourceLocation texture() { return texture; }

    static ResourceLocation hostTexture(BoreasHost host) { return appearance(host).texture; }

    public static void drawRoaPortrait(RoaActor actor, PoseStack poses, MultiBufferSource buffers) {
        appearance(actor).drawPortrait(actor, poses, buffers, false);
    }

    public static void drawRuijerdPortrait(RuijerdActor actor, PoseStack poses, MultiBufferSource buffers) {
        RUIJERD.drawPortrait(actor, poses, buffers, false);
    }

    public static void drawHostPortrait(BoreasHost host, PoseStack poses, MultiBufferSource buffers) {
        appearance(host).drawPortrait(host, poses, buffers, false);
    }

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
        this(name, name, idleRole, scale, practiceSword);
    }

    private V02NpcRenderer(String name, String atlas, String idleRole, float scale, boolean practiceSword) {
        mesh = MESHES.computeIfAbsent(name, key -> MeshAccessor.create(JoblessReincarnation.MOD_ID, "entity/" + key,
                loader -> loader.loadSkinnedMesh(SkinnedMesh::new)));
        texture = NpcEyes.openSkin(atlas);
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
            if (entity instanceof MigurdActor villager) {
                poses.scale(scale, scale, scale);
                MigurdPoses.draw(villager, rig, mesh.get(), migurdSkin(villager), poses, buffers,
                        LightTexture.FULL_BRIGHT, 1F, true);
                return;
            }
            if (entity instanceof RikarisuGuard guard) {
                poses.scale(scale, scale, scale);
                RikarisuPoses.draw(guard.snake(), rig, mesh.get(), texture, scale, poses, buffers, LightTexture.FULL_BRIGHT);
                return;
            }
            // The borrowed folded-hands idle intersects the older model's forearms.
            if (entity instanceof BoreasHost host) rig.setPose(hostPose(host, false));
            else if (this == ERIS_12 || this == TRAVEL || this == INNER) rig.setPose(sample("eris/roa_first_meeting"));
            else rig.setPose(rawIdlePose());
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
    private static Pose sample(String name) {
        return sample(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa/v002/" + name));
    }

    private static Pose hostPose(BoreasHost host, boolean underLintel) {
        if (host.philip()) return sample((underLintel ? BoreasPose.PHILIP_THRESHOLD : BoreasPose.PHILIP_SALUTE).id);
        return sample((underLintel ? BoreasPose.SAUROS_SIDEPASS : BoreasPose.SAUROS_FOLD).id);
    }

    private static Pose sample(ResourceLocation id) {
        var ref = AnimationManager.<StaticAnimation>byKey(id);
        return ref == null || ref.get() == null ? new Pose() : ref.get().getRawPose(0);
    }

    private static final List<String> COUNTER_JOINTS = List.of("Torso", "Chest", "Head",
            "Shoulder_R", "Arm_R", "Elbow_R", "Hand_R", "Tool_R",
            "Shoulder_L", "Arm_L", "Elbow_L", "Hand_L", "Tool_L");
    private static final ResourceLocation COUNTER_CLIP =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "v02/paul/duel_fast_cut");

    private static final List<String> STEP_JOINTS = List.of("Root",
            "Thigh_R", "Leg_R", "Knee_R", "Thigh_L", "Leg_L", "Knee_L");

    private static Pose practicePose(RoaActor actor, float partialTick) {
        Pose guard = sample(actor.isEris() ? "eris/roa_wooden_sword_guard" : "ghislaine/roa_instructor_guard");
        // The practice poses are full-body stills. Sample the rig's normal stride by real displacement,
        // even while the server moves the actor manually with no navigation path.
        float speed = actor.walkAnimation.speed(partialTick);
        if (speed > .01F) {
            var clips = NpcEpicAnimations.of(actor);
            var walk = clips == null ? null : clips.walk().get();
            if (walk != null && walk.getTotalTime() > 0) {
                float nominal = actor.isEris() ? .749F : .891F;
                float time = actor.walkAnimation.position(partialTick) / (4 * nominal);
                Pose stride = walk.getRawPose(time % walk.getTotalTime());
                blend(guard, stride, STEP_JOINTS, Math.min(1F, speed / .26F));
            }
        }
        float progress = actor.getAttackAnim(partialTick);
        if (progress <= 0 || progress >= 1) return guard;

        // Layer only the upper-body response on the stride. This clip is purely visual.
        var ref = AnimationManager.<StaticAnimation>byKey(COUNTER_CLIP);
        var clip = ref == null ? null : ref.get();
        if (clip == null || clip.getTotalTime() <= 0) return guard;
        Pose cut = clip.getRawPose(progress * clip.getTotalTime());
        float mix = Math.min(1F, Math.min(progress * 5F, (1F - progress) * 3F));
        // The taller model's arms intersect its face at full reach. Preserve the timing of the cut.
        if (!actor.isEris() || actor.olderEris()) mix *= .5F;
        blend(guard, cut, COUNTER_JOINTS, mix);
        return guard;
    }

    private static void blend(Pose pose, Pose sample, List<String> joints, float weight) {
        for (String joint : joints) {
            if (pose.hasTransform(joint) && sample.hasTransform(joint))
                pose.putJointData(joint, JointTransform.interpolate(pose.get(joint), sample.get(joint), weight));
        }
    }

    @Override public AssetAccessor<SkinnedMesh> getDefaultMesh() { return mesh; }
    @Override public AssetAccessor<SkinnedMesh> getMeshProvider(FriendlyNpcEpicPatch<T> patch) {
        return patch != null && patch.getOriginal() instanceof RoaActor actor ? appearance(actor).mesh : mesh;
    }

    @Override public void render(T entity, FriendlyNpcEpicPatch<T> patch, EntityRenderer<T> original,
            MultiBufferSource buffers, PoseStack poses, int light, float partialTick) {
        if (entity.isInvisible()) return;
        poses.pushPose();
        Armature armature = patch.getArmature();
        mulPoseStack(poses, armature, entity, patch, partialTick);
        var look = entity instanceof RoaActor actor ? appearance(actor) : this;
        poses.scale(look.scale, look.scale, look.scale);
        if (entity instanceof MigurdActor villager) {
            try {
                MigurdPoses.draw(villager, armature, look.mesh.get(), look.migurdSkin(villager), poses, buffers,
                        light, partialTick, false);
            } finally {
                poses.popPose();
            }
            return;
        }
        if (entity instanceof RikarisuGuard guard) {
            try {
                RikarisuPoses.draw(guard.snake(), armature, look.mesh.get(), look.texture, look.scale, poses, buffers, light);
            } finally {
                poses.popPose();
            }
            return;
        }
        if (entity instanceof RuijerdActor traveler) {
            try {
                FirstFirePoses.ruijerd(traveler, patch.getAnimator().getPose(partialTick), armature,
                        look.mesh.get(), look.texture, poses, buffers, light, partialTick);
            } finally {
                poses.popPose();
            }
            return;
        }
        if (look == INNER && entity instanceof RoaActor girl && !girl.demonstrating()
                && (girl.campPose() == CampPose.ASLEEP || girl.campPose() == CampPose.WAKING)) {
            try {
                FirstFirePoses.wake(girl, sample("eris/roa_first_meeting"), armature,
                        look.mesh.get(), look.texture, poses, buffers, light, partialTick);
            } finally {
                poses.popPose();
            }
            return;
        }
        boolean passenger = entity instanceof RoaActor a && !a.isEris() && a.isPassenger();
        if (passenger) {
            float mix = ((RoaActor) entity).offerBlend(partialTick);
            var rest = sample("ghislaine/roa_coach_rest");
            armature.setPose(mix > 0 ? Pose.interpolatePose(rest, sample("ghislaine/roa_coach_offer"), mix) : rest);
        } else if (entity instanceof BoreasHost host) {
            var above = host.blockPosition().above(2);
            if (host.level().getBlockState(above).isCollisionShapeFullBlock(host.level(), above)) {
                armature.setPose(hostPose(host, true));
            } else if (!host.walkAnimation.isMoving() && !host.swinging && !host.philip()) {
                armature.setPose(hostPose(host, false));
            } else {
                setArmaturePose(patch, armature, partialTick);
            }
        } else if (entity instanceof RoaActor a && a.demonstrating()) {
            armature.setPose(practicePose(a, partialTick));
        } else if (entity instanceof RoaActor a && !a.isEris() && a.level().getBlockState(a.blockPosition().above(2))
                .isCollisionShapeFullBlock(a.level(), a.blockPosition().above(2))) {
            armature.setPose(sample("ghislaine/roa_doorway_fit"));
        } else if (entity instanceof RoaActor a && a.isEris() && !a.walkAnimation.isMoving() && !a.swinging) {
            armature.setPose(sample("eris/roa_first_meeting"));
        } else setArmaturePose(patch, armature, partialTick);
        SkinnedMesh model = (passenger ? SEATED : look.mesh).get();
        model.initialize();
        // This moment's eyes: open, part of a blink, or an expression. Only the eye pixels differ between the skins.
        RenderType skin = RenderType.entityCutoutNoCull(look.eyes != null ? look.eyes.skin(entity) : look.texture);
        if (entity instanceof dev.joblessreincarnation.npc.SylphietteEntity child && model.hasPart("rightEar") && model.hasPart("leftEar") && model.hasPart("ahoge")) {
            SylphietteSecondaryMotion.draw(child, model, armature, poses, buffers, skin, light, partialTick);
        } else {
            model.draw(poses, buffers, skin, light, 1, 1, 1, 1,
                    OverlayTexture.NO_OVERLAY, armature, armature.getPoseMatrices());
        }
        if (passenger && ((RoaActor) entity).offerBlend(partialTick) > .15F)
            RoaLetter.draw(poses, armature, buffers, light, look.scale);
        if (practiceSword || entity instanceof RoaActor actor && actor.demonstrating())
            look.renderPracticeSword(armature, poses, buffers, light);
        poses.popPose();
    }
    private void renderPracticeSword(Armature armature, PoseStack poses, MultiBufferSource buffers, int light) {
        poses.pushPose();
        // The authored palm centre is narrower than the standard EF Tool_R socket.
        float x = practiceSword ? 4.8F : scale < 1F ? 4.5F : 4.68F;
        float y = practiceSword ? 13.15F : scale < 1F ? 13.3F : 13.35F;
        if (!NpcHeldPropPose.apply(poses, armature, x, y, 0.0F)) { poses.popPose(); return; }
        // motion-v2 was calibrated against the blade axis Tool_R local -Z.
        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
        poses.mulPose(Axis.YP.rotationDegrees(180.0F));
        // Keep the held training sword the same physical size as the player item despite Paul’s mesh scale.
        float propScale = (scale < 1F ? .85F : 1.12F) / scale;
        poses.scale(propScale, propScale, propScale);
        poses.translate(-0.5F, -3.05F / 16.0F, -0.5F);
        var client = Minecraft.getInstance();
        client.getItemRenderer().renderModelLists(client.getModelManager().getModel(NpcHeldModels.PAUL_PRACTICE_SWORD),
                ItemStack.EMPTY, light, OverlayTexture.NO_OVERLAY, poses, buffers.getBuffer(Sheets.cutoutBlockSheet()));
        poses.popPose();
    }
}
