package dev.joblessreincarnation.client.aura;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.training.AuraVisual;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import yesman.epicfight.api.client.event.EpicFightClientEventHooks;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.client.mesh.HumanoidMesh;
import yesman.epicfight.client.renderer.FirstPersonRenderer;
import yesman.epicfight.client.renderer.patched.entity.PPlayerRenderer;
import yesman.epicfight.client.renderer.patched.layer.PatchedLayer;
import yesman.epicfight.client.world.capabilites.entitypatch.player.AbstractClientPlayerPatch;
import yesman.epicfight.client.world.capabilites.entitypatch.player.LocalPlayerPatch;

/**
 * Battle aura as a glow around the body. Each shell is the body pushed out along its smoothed surface direction and drawn
 * from the inside, so only what stands outside the silhouette shows and the skin stays clean.
 */
public final class AuraLayer<E extends AbstractClientPlayer, T extends AbstractClientPlayerPatch<E>>
        extends PatchedLayer<E, T, PlayerModel<E>, RenderLayer<E, PlayerModel<E>>> {
    private static final ResourceLocation HULL = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "textures/entity/aura_hull.png");
    private static final float RED = 1.0F, GREEN = 0.82F, BLUE = 0.46F;
    private static final float[] THICKNESS = {0.026F, 0.058F, 0.1F};
    private static final float[] WEIGHTS = {1.0F, 0.7F, 0.42F};
    /** The everyday strength the user chose from the captures: “常驻中档”. */
    private static final float IDLE = 0.6F;
    private static final float GATHER_BEAT_TICKS = 16.0F;
    /** Complementary dulls what a glow adds. This gives back most of it, and is as far as the aura's red goes there. */
    private static final float COMPLEMENTARY_BOOST = 1.3F;
    /** Armour stands out from the body, so each worn piece carries its own shell. */
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Map<SkinnedMesh, float[]> SMOOTH_NORMALS = new WeakHashMap<>();
    // Filled again for every body, on the render thread.
    private static final Vector4f AT = new Vector4f();
    private static OpenMatrix4f[] skin = {};

    private final Function<T, HumanoidMesh> meshOf;
    private final boolean firstPerson;

    private AuraLayer(Function<T, HumanoidMesh> meshOf, boolean firstPerson) {
        this.meshOf = meshOf;
        this.firstPerson = firstPerson;
    }

    public static void install() {
        EpicFightClientEventHooks.Registry.MODIFY_PATCHED_ENTITY.registerEvent(event -> {
            if (event.get(net.minecraft.world.entity.EntityType.PLAYER) instanceof PPlayerRenderer player) {
                player.addCustomLayer(new AuraLayer<AbstractClientPlayer, AbstractClientPlayerPatch<AbstractClientPlayer>>(patch -> player.getMeshProvider(patch).get(), false));
            }
        });
        // The first-person renderer is rebuilt with the others, just before this event fires.
        EpicFightClientEventHooks.Registry.ADD_PATCHED_ENTITY.registerEvent(event -> {
            FirstPersonRenderer view = RenderEngine.getInstance().getFirstPersonRenderer();
            if (view != null) view.addCustomLayer(new AuraLayer<LocalPlayer, LocalPlayerPatch>(patch -> view.getMeshProvider(patch).get(), true));
        });
    }

    @Override
    protected void renderLayer(T patch, E player, RenderLayer<E, PlayerModel<E>> layer, PoseStack pose, MultiBufferSource buffers, int light,
            OpenMatrix4f[] joints, float bob, float yawRot, float pitch, float partialTick) {
        // A glow casts no shadow, and a hand drawn twice in a frame must not glow twice.
        if (ShaderPacks.shadowPass() || firstPerson && FirstPersonHand.repeated()) return;
        AuraVisual cue = AuraVisual.of(player);
        boolean gathering = cue.phase() == AuraVisual.Phase.GATHER;
        if (player.isInvisible() || (cue.phase() == AuraVisual.Phase.OFF && !gathering)) return;
        HumanoidMesh mesh = meshOf.apply(patch);
        float time = player.tickCount + partialTick;
        if (!firstPerson) sword(patch, player, cue, pose, buffers, light, joints, time, partialTick);
        OpenMatrix4f[] skin = skin(joints, patch.getArmature());
        if (gathering) {
            // From the feet up through the body to the sword arm, as the force travels in 227 P140.
            float age = player.level().getGameTime() - cue.startedAt() + partialTick;
            float beat = (age % GATHER_BEAT_TICKS) / GATHER_BEAT_TICKS;
            if (!firstPerson) {
                shells(mesh, player, pose, buffers, skin, time, List.of(mesh.leftLeg, mesh.rightLeg), 0.25F + 0.9F * pulse(beat, 0.18F), 0.0F, false);
                shells(mesh, player, pose, buffers, skin, time, List.of(mesh.torso, mesh.head, mesh.leftArm), 0.25F + 0.9F * pulse(beat, 0.46F), 0.0F, false);
            }
            // Each tier reached lights the sword arm once more, and the whole body carries a little more as it fills.
            float tier = AuraCues.gatherTier(player), flash = AuraCues.tierFlash(player, partialTick);
            shells(mesh, player, pose, buffers, skin, time, List.of(mesh.rightArm), 0.25F + 0.12F * tier + 1.1F * pulse(beat, 0.74F) + 0.9F * flash, 0.03F * flash, false);
            return;
        }
        float flash = cue.flash(player.level().getGameTime(), partialTick);
        float strength;
        float swell;
        if (cue.phase() == AuraVisual.Phase.BREAK) {
            // Bursts outward and goes out; nothing is left until the server says it can gather again.
            if (flash <= 0.0F) return;
            strength = flash * 1.5F;
            swell = (1.0F - flash) * 0.16F;
        } else {
            strength = IDLE + flash * 1.2F;
            swell = flash * 0.05F;
        }
        // In first person only the arms carry it: the torso shell would wrap the camera.
        List<SkinnedMesh.SkinnedMeshPart> parts = firstPerson
                ? List.of(mesh.leftArm, mesh.rightArm)
                : List.of(mesh.head, mesh.torso, mesh.leftArm, mesh.rightArm, mesh.leftLeg, mesh.rightLeg);
        shells(mesh, player, pose, buffers, skin, time, parts, strength, swell, !firstPerson);
    }

    private static <E extends AbstractClientPlayer, T extends AbstractClientPlayerPatch<E>> void sword(T patch, E player, AuraVisual cue, PoseStack pose, MultiBufferSource buffers, int light,
            OpenMatrix4f[] joints, float time, float partialTick) {
        float level = AuraBlade.level(cue, player.level().getGameTime(), partialTick);
        if (cue.phase() == AuraVisual.Phase.GATHER) level += 0.2F * AuraCues.gatherTier(player) + 0.9F * AuraCues.tierFlash(player, partialTick);
        ItemStack held = player.getMainHandItem();
        if (level <= 0.0F || held.isEmpty()) return;
        AuraBlade.Shape shape = AuraBlade.Shape.start();
        RenderEngine.getInstance().getItemRenderer(held).renderItemInHand(held, patch, InteractionHand.MAIN_HAND, joints, shape.collector(), pose, light, partialTick);
        shape.draw(buffers, held, time, level);
    }

    private static OpenMatrix4f[] skin(OpenMatrix4f[] joints, Armature armature) {
        if (skin.length < joints.length) {
            skin = new OpenMatrix4f[joints.length];
            Arrays.setAll(skin, i -> new OpenMatrix4f());
        }
        for (int i = 0; i < joints.length; i++) OpenMatrix4f.mul(joints[i], armature.searchJointById(i).getToOrigin(), skin[i]);
        return skin;
    }

    /** What each shell of the body is drawn with this frame. */
    static RenderType bodyType(int shell) {
        return type(Types.BODY[shell], true);
    }

    static RenderType bladeType(int shell) {
        return type(Types.BLADE[shell], true);
    }

    static RenderType ribbonType() {
        return type(Types.RIBBON, false);
    }

    private static RenderType type(RenderType vanilla, boolean cull) {
        return EffectGlow.type(vanilla, HULL, true, EffectGlow.Blend.GLOW, cull, COMPLEMENTARY_BOOST);
    }

    static int colour(float strength) {
        return 0xFF000000 | (int) (RED * strength * 255.0F) << 16 | (int) (GREEN * strength * 255.0F) << 8 | (int) (BLUE * strength * 255.0F);
    }

    /** One complete vertex for any of the types above. It is always written fully bright: the vanilla program never looks at the light, a pack's does. */
    static void vertex(VertexConsumer out, float x, float y, float z, int colour, float u, float v) {
        out.addVertex(x, y, z, colour, u, v, OverlayTexture.NO_OVERLAY, LightTexture.FULL_BRIGHT, 0.0F, 1.0F, 0.0F);
    }

    private static float pulse(float beat, float centre) {
        return Math.max(0.0F, 1.0F - Math.abs(beat - centre) / 0.2F);
    }

    static void shells(HumanoidMesh mesh, AbstractClientPlayer player, PoseStack pose, MultiBufferSource buffers, OpenMatrix4f[] joints, float time,
            List<SkinnedMesh.SkinnedMeshPart> parts, float strength, float swell, boolean armor) {
        Matrix4f matrix = pose.last().pose();
        for (int shell = 0; shell < THICKNESS.length; shell++) {
            VertexConsumer out = buffers.getBuffer(bodyType(shell));
            int colour = colour(Math.min(1.0F, strength * WEIGHTS[shell]));
            float thickness = THICKNESS[shell] + swell;
            float u = (time * 0.0011F + shell * 0.37F) % 1.0F, v = (time * (0.012F + 0.005F * shell) + shell * 0.21F) % 1.0F;
            for (SkinnedMesh.SkinnedMeshPart part : parts) {
                draw(mesh, part, out, matrix, joints, thickness, time, colour, u, v);
            }
            if (!armor) continue;
            for (EquipmentSlot slot : ARMOR) {
                if (!(player.getItemBySlot(slot).getItem() instanceof ArmorItem)) continue;
                SkinnedMesh worn = mesh.getHumanoidArmorModel(slot).get();
                for (SkinnedMesh.SkinnedMeshPart part : worn.getAllParts()) {
                    draw(worn, part, out, matrix, joints, thickness, time, colour, u, v);
                }
            }
        }
    }

    /**
     * One part's triangles, pushed out. Each is sent the other way round (its second and third corner swapped), so the culling
     * that leaves out the faces turned away leaves out the near side instead, and the shell is seen from the inside. {@code u}
     * and {@code v} are how far the texture has moved.
     */
    static void draw(SkinnedMesh mesh, SkinnedMesh.SkinnedMeshPart part, VertexConsumer out, Matrix4f pose, OpenMatrix4f[] joints, float thickness, float time, int colour, float u, float v) {
        float[] positions = mesh.positions(), uvs = mesh.uvs(), weights = mesh.weights();
        float[] smooth = SMOOTH_NORMALS.computeIfAbsent(mesh, AuraLayer::smoothNormals);
        int[] counts = mesh.affectingJointCounts();
        int[][] jointIndices = mesh.affectingJointIndices(), weightIndices = mesh.affectingWeightIndices();
        List<VertexBuilder> vertices = part.getVertices();
        for (int corner = 0, end = vertices.size() / 3 * 3; corner < end; corner++) {
            VertexBuilder vertex = vertices.get(switch (corner % 3) {
                case 1 -> corner + 1;
                case 2 -> corner - 1;
                default -> corner;
            });
            int index = vertex.position;
            float px = positions[index * 3], py = positions[index * 3 + 1], pz = positions[index * 3 + 2];
            float nx = smooth[index * 3], ny = smooth[index * 3 + 1], nz = smooth[index * 3 + 2];
            // The outer edge wavers and tops lean upward, which is what makes it read as rising rather than as a hard outline.
            float waver = 1.0F + 0.3F * (float) Math.sin(time * 0.31F + (px * 7.0F + py * 11.0F + pz * 5.0F));
            float push = thickness * waver;
            float x = px + nx * push, y = py + ny * push + Math.max(0.0F, ny) * thickness * 1.4F * waver, z = pz + nz * push;
            float sx = 0.0F, sy = 0.0F, sz = 0.0F;
            for (int i = 0; i < counts[index]; i++) {
                OpenMatrix4f joint = joints[jointIndices[index][i]];
                float weight = weights[weightIndices[index][i]];
                sx += weight * (joint.m00 * x + joint.m10 * y + joint.m20 * z + joint.m30);
                sy += weight * (joint.m01 * x + joint.m11 * y + joint.m21 * z + joint.m31);
                sz += weight * (joint.m02 * x + joint.m12 * y + joint.m22 * z + joint.m32);
            }
            pose.transform(sx, sy, sz, 1.0F, AT);
            vertex(out, AT.x, AT.y, AT.z, colour, uvs[vertex.uv * 2] + u, uvs[vertex.uv * 2 + 1] + v);
        }
    }

    /** A box's faces each have their own normal; averaging them where the corners meet gives one direction per point, so the pushed-out shell stays closed. */
    private static float[] smoothNormals(SkinnedMesh mesh) {
        float[] positions = mesh.positions(), normals = mesh.normals();
        Map<Long, float[]> sums = new HashMap<>();
        for (SkinnedMesh.SkinnedMeshPart part : mesh.getAllParts()) {
            for (VertexBuilder vertex : part.getVertices()) {
                float[] sum = sums.computeIfAbsent(cornerKey(positions, vertex.position), key -> new float[3]);
                sum[0] += normals[vertex.normal * 3];
                sum[1] += normals[vertex.normal * 3 + 1];
                sum[2] += normals[vertex.normal * 3 + 2];
            }
        }
        float[] result = new float[positions.length];
        for (int index = 0; index < positions.length / 3; index++) {
            float[] sum = sums.get(cornerKey(positions, index));
            if (sum == null) continue;
            float length = (float) Math.sqrt(sum[0] * sum[0] + sum[1] * sum[1] + sum[2] * sum[2]);
            if (length < 1.0E-4F) continue;
            result[index * 3] = sum[0] / length;
            result[index * 3 + 1] = sum[1] / length;
            result[index * 3 + 2] = sum[2] / length;
        }
        return result;
    }

    private static long cornerKey(float[] positions, int index) {
        long x = Math.round(positions[index * 3] * 2000.0F) & 0x1FFFFF;
        long y = Math.round(positions[index * 3 + 1] * 2000.0F) & 0x1FFFFF;
        long z = Math.round(positions[index * 3 + 2] * 2000.0F) & 0x1FFFFF;
        return x << 42 | y << 21 | z;
    }

    /** The same types every frame; what moves is in the vertices. */
    private static final class Types extends RenderType {
        /** The vanilla shard for this takes for granted that culling is on. */
        private static final CullStateShard CULLED = new CullStateShard(true) {
            @Override
            public void setupRenderState() {
                RenderSystem.enableCull();
            }
        };
        // One for each shell although they are alike: every shell then stays a batch of its own, sent off before the next.
        static final RenderType[] BODY = shells(VertexFormat.Mode.TRIANGLES), BLADE = shells(VertexFormat.Mode.QUADS);
        static final RenderType RIBBON = glow("jobless_aura_ribbon", VertexFormat.Mode.QUADS, NO_CULL);

        private static RenderType[] shells(VertexFormat.Mode mode) {
            RenderType[] types = new RenderType[THICKNESS.length];
            Arrays.setAll(types, shell -> glow("jobless_aura_shell", mode, CULLED));
            return types;
        }

        private static RenderType glow(String name, VertexFormat.Mode mode, CullStateShard cull) {
            // Adding up without writing depth comes out the same in any order, so nothing is sorted.
            return create(name, DefaultVertexFormat.NEW_ENTITY, mode, 1536, false, false,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENERGY_SWIRL_SHADER)
                            .setTextureState(new TextureStateShard(HULL, false, false))
                            .setTransparencyState(ADDITIVE_TRANSPARENCY)
                            .setCullState(cull)
                            .setWriteMaskState(COLOR_WRITE)
                            .setLightmapState(LIGHTMAP)
                            .setOverlayState(OVERLAY)
                            .createCompositeState(false));
        }

        private Types() {
            super("jobless_aura", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES, 256, false, false, () -> {}, () -> {});
        }
    }
}
