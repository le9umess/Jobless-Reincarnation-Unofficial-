package dev.joblessreincarnation.client.shader;

import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL14C;

/**
 * How a glow, haze or shade is drawn while a shader pack is on. A pack swaps the program behind each vanilla type, and most
 * of them light and fog what they draw. With no pack the vanilla type comes back untouched.
 */
public final class EffectGlow {
    /** How the colour meets what is already drawn. */
    public enum Blend {
        /** Covers it, by the alpha. */
        COVER,
        /** Adds to it, by the alpha. */
        GLOW,
        /** Adds to it as it is, for textures whose colours already carry their alpha. */
        ADD
    }

    /**
     * The boost for what covers. Complementary shows colours darker than the game does: greys from 100 to 200 need 1.13 to 1.28
     * to come out as bright as they are without it. Other packs take this as 1.
     */
    public static final float COVER_BOOST = 1.2F;

    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    /** Boosts are rounded to twentieths, so a value that changes every frame cannot keep making new types. */
    private static final int BOOST_STEPS = 20;
    private static final float MAX_BOOST = 8.0F;
    private static final Map<Key, RenderType> TYPES = new HashMap<>();

    private record Key(Profile profile, ResourceLocation texture, VertexFormat.Mode mode, boolean depthTest, Blend blend, boolean cull,
            boolean smooth, boolean sort, int boost) {}

    /**
     * The type to draw with this frame. Both pack versions write colour only, never depth, and draw both faces.
     *
     * <p>Without {@code additive}, draw through {@link EffectBuffers#immediate()}: Iris makes Complementary's program add
     * whatever the type says, and only {@link RenderType#draw}, which the game's own buffer skips, can undo that.
     *
     * @param vanilla   what is drawn with no pack on; its mode and sorting carry over
     * @param texture   null for a plain colour
     * @param depthTest false draws over everything already there
     * @param additive  adds the colour, by its alpha, instead of covering what is behind; write its vertices with {@link #glow}
     * @param boost     colour multiplier, to make up for what a pack does to colours. Complementary takes x²(2 − x) of each part
     *                  before its tone mapping: past 4/3 that turns back down, and at 2 it is black. So the brightest part of
     *                  what is drawn, texture times vertex colour, times this has to stay under 4/3: 1.3 at most for white,
     *                  more for a dark texture. {@link #COVER_BOOST} suits most of what covers. Other packs take no more than 1.
     *                  Animate the vertex colours, not this.
     */
    public static RenderType type(RenderType vanilla, @Nullable ResourceLocation texture, boolean depthTest, boolean additive, float boost) {
        return type(vanilla, texture, depthTest, additive ? Blend.GLOW : Blend.COVER, false, boost);
    }

    /** The same with the blend spelled out; {@code cull} leaves out the faces turned away from the viewer. */
    public static RenderType type(RenderType vanilla, @Nullable ResourceLocation texture, boolean depthTest, Blend blend, boolean cull, float boost) {
        return type(vanilla, texture, depthTest, blend, cull, false, boost);
    }

    /** Every choice spelled out; {@code smooth} runs the texture's pixels into each other, for a vanilla type whose texture state has blur on. */
    public static RenderType type(RenderType vanilla, @Nullable ResourceLocation texture, boolean depthTest, Blend blend, boolean cull, boolean smooth, float boost) {
        return type(ShaderPacks.profile(), vanilla, texture, depthTest, blend, cull, smooth, boost);
    }

    static RenderType type(Profile profile, RenderType vanilla, @Nullable ResourceLocation texture, boolean depthTest, Blend blend, boolean cull,
            boolean smooth, float boost) {
        if (profile == Profile.NONE) return vanilla;
        float most = profile == Profile.COMPLEMENTARY ? MAX_BOOST : 1.0F;
        int steps = Math.round(Math.clamp(boost, 0.0F, most) * BOOST_STEPS);
        // Adding up does not depend on the order, so only covering types need sorting.
        boolean sort = blend == Blend.COVER && vanilla.sortOnUpload();
        return TYPES.computeIfAbsent(new Key(profile, texture == null ? WHITE : texture, vanilla.mode(), depthTest, blend, cull, smooth, sort, steps), Types::make);
    }

    /**
     * One complete vertex at full brightness, for a face that covers. Elements the format lacks are ignored, so the same call
     * serves the vanilla type and both pack versions. Colours run from 0 to 1.
     */
    public static void vertex(VertexConsumer out, Matrix4f pose, float x, float y, float z, float red, float green, float blue, float alpha, float u, float v) {
        vertex(out, pose, x, y, z, (int) (red * 255.0F), (int) (green * 255.0F), (int) (blue * 255.0F), (int) (alpha * 255.0F), u, v, LightTexture.FULL_BRIGHT);
    }

    /** The same for a plain colour, from 0 to 255. */
    public static void vertex(VertexConsumer out, Matrix4f pose, float x, float y, float z, int red, int green, int blue, int alpha) {
        vertex(out, pose, x, y, z, red, green, blue, alpha, 0.5F, 0.5F, LightTexture.FULL_BRIGHT);
    }

    /** The same from a packed colour. */
    public static void vertex(VertexConsumer out, Matrix4f pose, float x, float y, float z, int argb, float u, float v) {
        lit(out, pose, x, y, z, argb, u, v, LightTexture.FULL_BRIGHT);
    }

    /** The same in the light of its place, which only programs that light what they draw look at. */
    public static void lit(VertexConsumer out, Matrix4f pose, float x, float y, float z, int argb, float u, float v, int light) {
        vertex(out, pose, x, y, z, argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >>> 24, u, v, light);
    }

    /**
     * One complete vertex for a face that adds. The program other packs draw it with throws away what is under a tenth of its
     * alpha, so there the alpha goes into the colour, and a soft edge stays soft.
     */
    public static void glow(VertexConsumer out, Matrix4f pose, float x, float y, float z, float red, float green, float blue, float alpha, float u, float v) {
        if (ShaderPacks.profile() == Profile.OTHER) vertex(out, pose, x, y, z, red * alpha, green * alpha, blue * alpha, 1.0F, u, v);
        else vertex(out, pose, x, y, z, red, green, blue, alpha, u, v);
    }

    /** The same for a plain colour, from 0 to 255. */
    public static void glow(VertexConsumer out, Matrix4f pose, float x, float y, float z, int red, int green, int blue, int alpha) {
        if (ShaderPacks.profile() == Profile.OTHER) vertex(out, pose, x, y, z, red * alpha / 255, green * alpha / 255, blue * alpha / 255, 255);
        else vertex(out, pose, x, y, z, red, green, blue, alpha);
    }

    /** The same from a packed colour. */
    public static void glow(VertexConsumer out, Matrix4f pose, float x, float y, float z, int argb, float u, float v) {
        if (ShaderPacks.profile() == Profile.OTHER) {
            int alpha = argb >>> 24;
            argb = 0xFF000000 | (argb >> 16 & 255) * alpha / 255 << 16 | (argb >> 8 & 255) * alpha / 255 << 8 | (argb & 255) * alpha / 255;
        }
        vertex(out, pose, x, y, z, argb, u, v);
    }

    private static void vertex(VertexConsumer out, Matrix4f pose, float x, float y, float z, int red, int green, int blue, int alpha, float u, float v, int light) {
        out.addVertex(pose, x, y, z).setColor(red, green, blue, alpha).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(0.0F, 1.0F, 0.0F);
    }

    private static final class Types extends RenderType {
        /** The vanilla shard for this leaves the depth test as it finds it, which after a pack's own drawing may be on. */
        private static final DepthTestStateShard THROUGH_EVERYTHING = new DepthTestStateShard("always", 519) {
            @Override public void setupRenderState() {
                RenderSystem.disableDepthTest();
            }
        };

        static RenderType make(Key key) {
            boolean eyes = key.profile == Profile.COMPLEMENTARY;
            var state = CompositeState.builder()
                    .setShaderState(eyes ? RENDERTYPE_EYES_SHADER : new ShaderStateShard(GameRenderer::getParticleShader))
                    .setTextureState(new TextureStateShard(key.texture, key.smooth, false))
                    .setTransparencyState(switch (key.blend) {
                        case COVER -> TRANSLUCENT_TRANSPARENCY;
                        case GLOW -> LIGHTNING_TRANSPARENCY;
                        case ADD -> ADDITIVE_TRANSPARENCY;
                    })
                    .setDepthTestState(key.depthTest ? LEQUAL_DEPTH_TEST : THROUGH_EVERYTHING)
                    .setCullState(key.cull ? CULL : NO_CULL)
                    .setLightmapState(eyes ? NO_LIGHTMAP : LIGHTMAP)
                    .setTexturingState(boost(key.boost))
                    .setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false);
            // The formats Iris builds these two programs for.
            RenderType type = create(eyes ? "jobless_glow_eyes" : "jobless_glow_particle",
                    eyes ? DefaultVertexFormat.NEW_ENTITY : DefaultVertexFormat.PARTICLE, key.mode, 1536, false, key.sort, state);
            return eyes && key.blend != Blend.GLOW ? new OwnBlend(type, key.blend) : type;
        }

        private static TexturingStateShard boost(int steps) {
            if (steps == BOOST_STEPS) return DEFAULT_TEXTURING;
            float boost = steps / (float) BOOST_STEPS;
            return new TexturingStateShard("jobless_glow_boost[" + boost + "]",
                    () -> RenderSystem.setShaderColor(boost, boost, boost, 1.0F), () -> RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F));
        }

        private Types() {
            super("", DefaultVertexFormat.PARTICLE, VertexFormat.Mode.QUADS, 0, false, false, () -> {}, () -> {});
        }
    }

    /**
     * Any blend but {@link Blend#GLOW} on the eyes program. Iris forces that one on the program as it is applied
     * ({@code ProgramId.SpiderEyes}), which would turn a shadow into nothing and a dark cloud into a pale one. So the blend is
     * set once more between applying the program and drawing; clearing the program restores Iris's own bookkeeping.
     */
    private static final class OwnBlend extends RenderType {
        private final RenderType type;
        private final Blend blend;

        OwnBlend(RenderType type, Blend blend) {
            super("jobless_glow_own_blend", type.format(), type.mode(), type.bufferSize(), false, type.sortOnUpload(), type::setupRenderState, type::clearRenderState);
            this.type = type;
            this.blend = blend;
        }

        @Override public void draw(MeshData mesh) {
            setupRenderState();
            var shader = RenderSystem.getShader();
            shader.setDefaultUniforms(mode(), RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow());
            shader.apply();
            // Past GlStateManager on purpose: Iris holds its blend calls back until the program is cleared.
            if (blend == Blend.ADD) GL14C.glBlendFuncSeparate(SourceFactor.ONE.value, DestFactor.ONE.value, SourceFactor.ONE.value, DestFactor.ONE.value);
            else GL14C.glBlendFuncSeparate(SourceFactor.SRC_ALPHA.value, DestFactor.ONE_MINUS_SRC_ALPHA.value, SourceFactor.ONE.value, DestFactor.ONE_MINUS_SRC_ALPHA.value);
            BufferUploader.draw(mesh);
            shader.clear();
            clearRenderState();
        }

        @Override public String toString() {
            return "OwnBlend[" + blend + ", " + type + "]";
        }
    }

    private EffectGlow() {}
}
