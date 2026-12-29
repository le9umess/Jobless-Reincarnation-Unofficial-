package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.EffectGlow.Blend;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.GraduationSkyPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * One world-space cloud. Rain, the lightning channel and the trunk mark are geometry even on
 * minimal particles. The examinee's own cloud shares the mesh, ground and rain on its own clock.
 */
public final class GraduationStormRenderer {
    private static final float RAIN_START = GraduationScenePayload.CHANT_TICKS;
    private static final float STRIKE_TIME = RAIN_START + GraduationScenePayload.RAIN_TICKS;
    private static final int RESIDUAL_CLOUD_TICKS = GraduationSkyPayload.CLEARING_TICKS;
    private static final GraduationStormGround FIELD = new GraduationStormGround();
    /** The exam's rain: the whole field, under the cloud's own floor, with the demonstration's own sites. */
    private static final StormRain RAIN = new StormRain(GraduationScenePayload.RAIN_RADIUS,
            GraduationCloudShape.BASE_HEIGHT, GraduationScenePayload.CHANT_TICKS, 0xb0e0aL);
    /** The supercell flashes twice, each time one bright place with dimmer ones staggered around it. */
    static final int[] SUPER_FLASH_TICKS = {2, 22};
    // Per flash and place: x and z from the cloud's middle before it swells, half-width, brightness, delay, turn.
    private static final float[][][] SUPER_FLASH = {
            {{-9, 6, 9.5f, 1, 0, .4f}, {11, 14, 7, .26f, 3, 2.3f}, {-3, -19, 8.5f, .32f, 5, 3.9f},
                    {18, -4, 6, .2f, 6, 5.2f}},
            {{8, -8, 9, 1, 0, 1.7f}, {-17, -6, 7.5f, .28f, 4, .8f}, {2, 20, 8, .3f, 2, 4.4f}}};
    private static UUID beamSession;
    private static long beamChant;
    private static List<GraduationSunbeams.Beam> beamChoice = List.of();

    enum Layer {
        SHADOW(null, Blend.COVER, EffectGlow.COVER_BOOST),
        CLOUD("storm_cloud", Blend.COVER, 1.3f),
        FLASH("storm_flash", Blend.ADD, 1.3f),
        VEIL("rain_veil", Blend.COVER, EffectGlow.COVER_BOOST),
        RAIN("rain_streak", Blend.COVER, 1.25f),
        SCORCH("scorch", Blend.COVER, 1),
        BOLT("lightning_bolt", Blend.ADD, 1.3f),
        BEAM(null, Blend.GLOW, 1);

        final ResourceLocation texture;
        /** Sunbeams brighten by their alpha; the flash and bolt textures are premultiplied. */
        final Blend blend;
        /** For Complementary, which shows colours darker than the game does; 1.3 is as far as white goes. */
        final float boost;

        Layer(String name, Blend blend, float boost) {
            this.blend = blend;
            this.boost = boost;
            texture =
                    name == null
                            ? null
                            : ResourceLocation.fromNamespaceAndPath(
                                    JoblessReincarnation.MOD_ID,
                                    "textures/effect/graduation/" + name + ".png");
        }

        VertexFormat format() {
            return texture == null
                    ? DefaultVertexFormat.POSITION_COLOR
                    : DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP;
        }
    }

    /**
     * Packs other than Complementary light what they draw, and take full brightness for torchlight, which turns the grey cloud
     * and rain the colour of sand at night. There these are written in the open sky's light alone.
     */
    private static final int OPEN_SKY = LightTexture.pack(0, 15);

    /** The light to write the cloud, its curtain and the rain in. */
    static int weatherLight() {
        return ShaderPacks.profile() == Profile.OTHER ? OPEN_SKY : LightTexture.FULL_BRIGHT;
    }

    // Kept separate from the mesh so it can also be captured without initializing the GPU.
    static final class StormTypes extends RenderType {
        static final RenderType[] TYPES =
                Arrays.stream(Layer.values()).map(layer -> make(layer, false)).toArray(RenderType[]::new);
        static final RenderType[] FABULOUS_TYPES = TYPES.clone();
        private static final Map<Profile, RenderType[]> PACK_TYPES = new EnumMap<>(Profile.class);

        static {
            // Fabulous sorts the particles and vanilla-cloud targets by pixel depth.
            // Store the storm's depth where its shell is visible, rather than the depth of the sky behind it.
            FABULOUS_TYPES[Layer.CLOUD.ordinal()] = make(Layer.CLOUD, true);
        }

        /** What each layer is drawn with this frame. */
        static RenderType[] current(boolean fabulous) {
            var profile = ShaderPacks.profile();
            if (profile == Profile.NONE) return fabulous ? FABULOUS_TYPES : TYPES;
            return PACK_TYPES.computeIfAbsent(profile, StormTypes::inPack);
        }

        private static RenderType[] inPack(Profile profile) {
            boolean complementary = profile == Profile.COMPLEMENTARY;
            var types = TYPES.clone();
            for (var layer : Layer.values()) {
                // The burn keeps its lit type there: the unlit program would make it glow at night.
                if (complementary && layer == Layer.SCORCH) continue;
                types[layer.ordinal()] = EffectGlow.type(types[layer.ordinal()], layer.texture, true, layer.blend,
                        false, layer.boost);
            }
            return types;
        }

        private static RenderType make(Layer layer, boolean depthCloud) {
            // The text shader discards low-alpha fragments before they can write to the depth buffer.
            boolean lit = layer == Layer.SCORCH || depthCloud;
            var state =
                    CompositeState.builder()
                            .setCullState(NO_CULL)
                            .setTransparencyState(
                                    switch (layer.blend) {
                                        case COVER -> TRANSLUCENT_TRANSPARENCY;
                                        case GLOW -> LIGHTNING_TRANSPARENCY;
                                        case ADD -> ADDITIVE_TRANSPARENCY;
                                    })
                            .setDepthTestState(LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(depthCloud ? COLOR_DEPTH_WRITE : COLOR_WRITE)
                            .setOutputState(PARTICLES_TARGET);
            state.setShaderState(POSITION_COLOR_SHADER);
            if (layer.texture != null) {
                // Both shaders read Position, Color and UV0. The bark uses local light; the cloud is full bright.
                state.setTextureState(new TextureStateShard(layer.texture, false, false));
                state.setShaderState(lit ? RENDERTYPE_TEXT_SHADER : RENDERTYPE_EYES_SHADER);
                if (lit) state.setLightmapState(LIGHTMAP);
            }
            return create(
                    "jobless_graduation_" + layer.name().toLowerCase(Locale.ROOT) + (depthCloud ? "_depth" : ""),
                    layer.format(),
                    VertexFormat.Mode.QUADS,
                    4096,
                    false,
                    layer == Layer.CLOUD,
                    state.createCompositeState(false));
        }

        private StormTypes() {
            super(
                    "jobless_graduation",
                    DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,
                    4096,
                    false,
                    false,
                    () -> {},
                    () -> {});
        }
    }

    private static UUID rainSite;

    static void tickRain(GraduationScenePayload scene) {
        if (!scene.session().equals(rainSite)) {
            FIELD.clear();
            rainSite = scene.session();
        }
        var mc = Minecraft.getInstance();
        FIELD.sample(mc.level, scene.centre());
        RAIN.sample(mc.level);
    }

    static void forget() {
        rainSite = null;
        RAIN.forget();
    }

    public static void render(RenderLevelStageEvent event) {
        // In Fast/Fancy, vanilla clouds draw *after* particles and would otherwise paint white holes
        // through our nearer translucent storm. Fabulous instead composites separate depth-aware targets.
        boolean fabulous = Minecraft.useShaderTransparency();
        if (event.getStage() != (fabulous ? RenderLevelStageEvent.Stage.AFTER_PARTICLES
                                          : RenderLevelStageEvent.Stage.AFTER_WEATHER)) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        var sky = GraduationSceneClient.distantStorm();
        var s = sky == null ? GraduationSceneClient.current() : null;
        var examCloud = sky != null ? GraduationStudentWeather.distant(sky)
                : s != null && GraduationSceneClient.nearby(s, mc)
                        ? GraduationStudentWeather.inScene(s, mc.level.getGameTime()) : null;
        if (examCloud == null && sky == null
                && (s == null || !weatherPhase(s.phase()) || !GraduationSceneClient.nearby(s, mc))) return;
        Vec3 c = sky != null ? sky.centre() : s.centre();
        Vec3 eye = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var examLook = examCloud == null ? null
                : GraduationStudentWeather.STORM.look(examCloud, mc.level.getGameTime(), partial);
        // Nearby rain and sunbeams reach the ground; from afar only the sky is drawn.
        double bottom = examCloud != null && examLook.sunbeam() > 0
                || sky == null && (examCloud != null || s.phase() == Phase.RAIN)
                ? mc.level.getMinBuildHeight() : c.y - 24;
        // A supercell is wider and its crown higher than the ordinary cloud.
        float radius = GraduationCloudShape.RADIUS * (examLook == null ? 1 : examLook.width());
        float top = GraduationCloudShape.TOP_HEIGHT + (examLook == null ? 0 : 28 * (examLook.thickness() - 1));
        var bounds = new AABB(c.x - radius, bottom, c.z - radius, c.x + radius, c.y + top, c.z + radius);
        if (!event.getFrustum().isVisible(bounds)) return;
        var buffers = EffectBuffers.immediate();
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(c.x - eye.x, c.y - eye.y, c.z - eye.z);
            var matrix = pose.last().pose();
            var types = StormTypes.current(fabulous);
            Function<Layer, VertexConsumer> layers = layer -> buffers.getBuffer(types[layer.ordinal()]);
            if (examCloud != null) {
                var left = event.getCamera().getLeftVector();
                examinee(examLook, examCloud, s, c, eye, mc.options.particles().get(), left.x(), left.z(),
                        mc.level, mc.level.getSunAngle(partial), matrix, layers);
            } else if (sky != null) {
                float ticks = sky.stormTicks(mc.level.getGameTime(), partial);
                float opacity = (float) Mth.clamp((160 - eye.distanceTo(c)) / 12.0, 0, 1);
                sky(matrix, layers, null, c, sky.session(), ticks, eye, opacity, true);
            } else {
                float age = GraduationSceneClient.stormAge(s, partial);
                boolean intact = (s.phase() == Phase.RESCUE || s.phase() == Phase.HEALING)
                        && GraduationSceneClient.treeVisible(s);
                int light = 0;
                float shade = 1;
                if (intact) {
                    Direction face = s.tree().strikeFace();
                    light = LevelRenderer.getLightColor(mc.level, s.tree().strikeBlock().relative(face));
                    shade = mc.level.getShade(face, true);
                }
                var left = event.getCamera().getLeftVector();
                draw(s, age, mc.options.particles().get(), eye, left.x(), left.z(), intact,
                        GraduationSceneClient.showBolt(), light, shade, matrix, layers);
            }
            for (var type : types) buffers.endBatch(type);
        } finally {
            pose.popPose();
            // Restore the Fast/Fancy weather pass's incoming mask for the world border.
            if (!fabulous) RenderSystem.depthMask(false);
        }
    }

    /**
     * The examinee's cloud. Within the nearby scene it has the ground shadow, gusts and rain streaks; from
     * afar, like the demonstration, only the sky. Lightning flickers inside it and never strikes.
     */
    private static void examinee(GraduationStudentStorm.Look look, GraduationStudentStorm.Source source,
            GraduationScenePayload scene, Vec3 centre, Vec3 eye, ParticleStatus detail, float leftX, float leftZ,
            ClientLevel level, float sunAngle, Matrix4f matrix, Function<Layer, VertexConsumer> layers) {
        UUID session = source.session();
        boolean sampled = scene != null && session.equals(rainSite);
        if (sampled) {
            // The demonstration's clock at the same stage of formation, running on once formed so gusts die down.
            float groundTicks = look.chant() * GraduationScenePayload.CHANT_TICKS
                    + (look.chant() >= 1 ? Math.max(0, look.rainClock() - 10) : 0);
            VertexConsumer ground = layers.apply(Layer.SHADOW);
            // As holes open, daylight comes back to the ground well before the last patches go.
            float opened = Mth.clamp((look.holes() - .15f) / .45f, 0, 1);
            FIELD.shadow(matrix, ground, centre, groundTicks, look.cloud() * (1 - .75f * opened));
            if (look.ending() >= 1 && centre.distanceToSqr(eye) < 40 * 40)
                FIELD.wind(matrix, ground, centre, groundTicks, detail);
        }
        float reach = scene != null ? 1 : (float) Mth.clamp((160 - eye.distanceTo(centre)) / 12.0, 0, 1);
        boolean distant = scene == null || centre.distanceToSqr(eye) > 58 * 58;
        GraduationCloudShape.drawOnClock(matrix, layers.apply(Layer.CLOUD), centre, look.chant(), look.spin(),
                look.cloud() * reach, distant, new GraduationCloudShape.Shape(look.width(), look.thickness(),
                        look.tighten(), look.loosen(), look.holes()));
        if (look.flash() >= 0)
            cloudLightning(matrix, layers, session.hashCode() + 3 * look.flashIndex(),
                    GraduationScenePayload.RAIN_TICKS * .405f + look.flash(), eye.y - centre.y, look.cloud() * reach);
        if (look.superAge() >= 0)
            superFlash(matrix, layers, look.superAge(), look.width(), eye.y - centre.y, look.cloud() * reach,
                    detail == ParticleStatus.MINIMAL);
        float curtain = look.curtain() * reach;
        if (curtain > 0)
            RAIN.curtain(matrix, layers.apply(Layer.VEIL), sampled ? RAIN.level() : null, centre, eye,
                    RAIN_START + look.rainClock(), curtain, distant);
        if (sampled && look.rain() > 0)
            RAIN.streaks(matrix, layers.apply(Layer.RAIN), scene.centre(), look.rainClock(), look.rain(), look.density(),
                    detail, leftX, leftZ, eye, distant);
        if (look.sunbeam() > 0) {
            if (!session.equals(beamSession) || source.chantStart() != beamChant) {
                beamSession = session;
                beamChant = source.chantStart();
                beamChoice = GraduationSunbeams.choose(GraduationCloudShape.turn(look.chant(), look.spin()),
                        look.width(), GraduationSunbeams.slant(sunAngle), GraduationCloudShape.BASE_HEIGHT + 2);
            }
            // Far away and at minimal particles a single shaft stands for them all.
            int shafts = distant || detail == ParticleStatus.MINIMAL ? 1 : beamChoice.size();
            sunbeams(matrix, layers.apply(Layer.BEAM), level, centre, eye, look, beamChoice, shafts, sunAngle, reach);
        }
    }

    /** The supercell's two flashes, in the cloud only. At minimal particles each keeps just its bright place. */
    static void superFlash(Matrix4f m, Function<Layer, VertexConsumer> layers, float age, float width,
            double eyeHeight, float opacity, boolean minimal) {
        float y = GraduationCloudShape.BASE_HEIGHT - 1.3f;
        double nearFade = Mth.clamp((y - eyeHeight - .5) / 2, 0, 1);
        if (nearFade <= 0 || opacity <= 0) return;
        for (int flash = 0; flash < SUPER_FLASH_TICKS.length; flash++) {
            float elapsed = age - SUPER_FLASH_TICKS[flash];
            if (elapsed <= 0 || elapsed >= 15) continue;
            float[][] places = SUPER_FLASH[flash];
            int shown = minimal ? 1 : places.length;
            // The bright place lights a wide patch of the cloud floor around it.
            float lit = envelope(elapsed / 12) * opacity * (float) nearFade;
            if (lit > 0) {
                VertexConsumer glow = layers.apply(Layer.BEAM);
                float x = places[0][0] * width, z = places[0][1] * width, size = places[0][2] * width;
                radialGlow(glow, m, x, y + .2f, z, size * 3.4f, 0xC8BAF5, .3f * lit);
                radialGlow(glow, m, x, y + .1f, z, size * 1.7f, 0xD3BEFF, .38f * lit);
            }
            VertexConsumer texture = layers.apply(Layer.FLASH);
            for (int i = 0; i < shown; i++) {
                float[] place = places[i];
                float ramp = i == 0 ? elapsed / 12 : (elapsed - place[4]) / 9;
                float brightness = envelope(ramp) * place[3] * (i == 0 ? .9f : .7f) * opacity * (float) nearFade;
                int gain = (int) (255 * brightness);
                if (gain <= 0) continue;
                int tint = rgb(211, 190, 255, gain / 255f), alpha = flashAlpha(gain);
                float x = place[0] * width, z = place[1] * width, half = place[2] * width;
                float cos = Mth.cos(place[5]) * half, sin = Mth.sin(place[5]) * half;
                tex(texture, m, x - cos + sin, y, z - sin - cos, 0, 0, tint, alpha, LightTexture.FULL_BRIGHT);
                tex(texture, m, x + cos + sin, y, z + sin - cos, 1, 0, tint, alpha, LightTexture.FULL_BRIGHT);
                tex(texture, m, x + cos - sin, y, z + sin + cos, 1, 1, tint, alpha, LightTexture.FULL_BRIGHT);
                tex(texture, m, x - cos - sin, y, z - sin + cos, 0, 1, tint, alpha, LightTexture.FULL_BRIGHT);
            }
        }
    }

    /** A patch of cloud floor lit from inside, as under a field storm's strike: a soft glow and one flash. */
    static void cloudFlash(Matrix4f m, Function<Layer, VertexConsumer> layers, float x, float y, float z, float half,
            float turn, float brightness) {
        int gain = (int) (255 * Mth.clamp(brightness, 0, 1));
        if (gain <= 0) return;
        VertexConsumer glow = layers.apply(Layer.BEAM);
        radialGlow(glow, m, x, y + .2f, z, half * 2.8f, 0xC8BAF5, .3f * gain / 255f);
        radialGlow(glow, m, x, y + .1f, z, half * 1.4f, 0xD3BEFF, .38f * gain / 255f);
        VertexConsumer flash = layers.apply(Layer.FLASH);
        int tint = rgb(211, 190, 255, gain / 255f), alpha = flashAlpha(gain);
        float cos = Mth.cos(turn) * half, sin = Mth.sin(turn) * half;
        tex(flash, m, x - cos + sin, y, z - sin - cos, 0, 0, tint, alpha, LightTexture.FULL_BRIGHT);
        tex(flash, m, x + cos + sin, y, z + sin - cos, 1, 0, tint, alpha, LightTexture.FULL_BRIGHT);
        tex(flash, m, x + cos - sin, y, z + sin + cos, 1, 1, tint, alpha, LightTexture.FULL_BRIGHT);
        tex(flash, m, x - cos - sin, y, z - sin + cos, 0, 1, tint, alpha, LightTexture.FULL_BRIGHT);
    }

    private static float envelope(float ramp) {
        return ramp <= 0 || ramp >= 1 ? 0 : Mth.sin(ramp * Mth.PI);
    }

    /** A flat soft disc, brightest in the middle and gone at its edge. */
    private static void radialGlow(VertexConsumer out, Matrix4f m, float x, float y, float z, float radius,
            int tint, float alpha) {
        for (int ring = 0; ring < 3; ring++) {
            float inner = ring / 3f, outer = (ring + 1) / 3f;
            float in = alpha * (1 - inner) * (1 - inner), ex = alpha * (1 - outer) * (1 - outer);
            for (int k = 0; k < 12; k++) {
                float a = k * Mth.TWO_PI / 12, b = (k + 1) * Mth.TWO_PI / 12;
                glow(out, m, x + radius * inner * Mth.cos(a), y, z + radius * inner * Mth.sin(a), tint, in);
                glow(out, m, x + radius * inner * Mth.cos(b), y, z + radius * inner * Mth.sin(b), tint, in);
                glow(out, m, x + radius * outer * Mth.cos(b), y, z + radius * outer * Mth.sin(b), tint, ex);
                glow(out, m, x + radius * outer * Mth.cos(a), y, z + radius * outer * Mth.sin(a), tint, ex);
            }
        }
    }

    /**
     * Shafts of sunlight through holes in the clearing cloud, each two crossed soft planes with a warm patch
     * where it meets the ground. Coordinates are relative to the field's middle.
     */
    static void sunbeams(Matrix4f m, VertexConsumer out, ClientLevel level, Vec3 centre, Vec3 eye,
            GraduationStudentStorm.Look look, List<GraduationSunbeams.Beam> beams, int shafts, float sunAngle,
            float opacity) {
        float day = GraduationSunbeams.daylight(sunAngle) * opacity;
        if (day <= 0) return;
        float turn = GraduationCloudShape.turn(look.chant(), look.spin()), slant = GraduationSunbeams.slant(sunAngle);
        for (int i = 0; i < Math.min(shafts, beams.size()); i++) {
            var beam = beams.get(i);
            float strength = GraduationSunbeams.brightness(i, look.sunbeam(), shafts == 1 ? 0 : look.sunbeams()) * day;
            if (strength <= .005f) continue;
            float[] above = GraduationSunbeams.above(beam, turn, look.width());
            float topY = RAIN.top(above[0] / look.width(), above[1] / look.width()) + 1.2f;
            // The ground under the slanted shaft, found where it actually comes down.
            float footY = groundUnder(level, centre, above[0] + slant * topY, above[1]);
            footY = groundUnder(level, centre, above[0] + slant * (topY - footY), above[1]);
            float footX = above[0] + slant * (topY - footY), footZ = above[1];
            // Standing in a shaft, its planes would read as walls; they fade there.
            Vec3 top = new Vec3(above[0], topY, above[1]), foot = new Vec3(footX, footY, footZ);
            float near = (float) Mth.clamp(distanceToSegment(eye.subtract(centre), top, foot) / beam.radius(), .3, 1);
            // One plane lies along the sun's slant, the other across it; together they carry the full brightness.
            shaft(out, m, top, foot, beam.radius(), 1, 0, .6f * strength * near);
            shaft(out, m, top, foot, beam.radius(), 0, 1, .6f * strength * near);
            patch(out, m, level, centre, footX, footY, footZ, beam.radius() * 1.3f, 1.35f * strength);
        }
    }

    private static final float[] SHAFT_ALONG = {0, .07f, .15f, .55f, 1};
    private static final float[] SHAFT_ACROSS = {-1, -.5f, 0, .5f, 1};

    private static void shaft(VertexConsumer out, Matrix4f m, Vec3 top, Vec3 foot, float radius, float wideX,
            float wideZ, float alpha) {
        for (int i = 0; i + 1 < SHAFT_ALONG.length; i++) {
            for (int j = 0; j + 1 < SHAFT_ACROSS.length; j++) {
                shaftVertex(out, m, top, foot, radius, wideX, wideZ, alpha, SHAFT_ALONG[i], SHAFT_ACROSS[j]);
                shaftVertex(out, m, top, foot, radius, wideX, wideZ, alpha, SHAFT_ALONG[i], SHAFT_ACROSS[j + 1]);
                shaftVertex(out, m, top, foot, radius, wideX, wideZ, alpha, SHAFT_ALONG[i + 1], SHAFT_ACROSS[j + 1]);
                shaftVertex(out, m, top, foot, radius, wideX, wideZ, alpha, SHAFT_ALONG[i + 1], SHAFT_ACROSS[j]);
            }
        }
    }

    private static void shaftVertex(VertexConsumer out, Matrix4f m, Vec3 top, Vec3 foot, float radius, float wideX,
            float wideZ, float alpha, float t, float e) {
        // A soft edge across; it fades in below the hole and thins toward the ground.
        float across = (1 - e * e) * (1 - e * e);
        float along = Mth.clamp(t * 7, 0, 1);
        along = along * along * (3 - 2 * along) * (1 - .45f * t);
        glow(out, m, (float) Mth.lerp(t, top.x, foot.x) + e * radius * wideX, (float) Mth.lerp(t, top.y, foot.y),
                (float) Mth.lerp(t, top.z, foot.z) + e * radius * wideZ, 0xFFECAA, alpha * across * along);
    }

    /** The warm light on the ground, a piece on the top of each column it reaches. */
    private static void patch(VertexConsumer out, Matrix4f m, ClientLevel level, Vec3 centre, float x, float y,
            float z, float radius, float alpha) {
        int west = Mth.floor(centre.x + x - radius), east = Mth.floor(centre.x + x + radius);
        int north = Mth.floor(centre.z + z - radius), south = Mth.floor(centre.z + z + radius);
        for (int bx = west; bx <= east; bx++) {
            for (int bz = north; bz <= south; bz++) {
                float x0 = (float) (bx - centre.x), z0 = (float) (bz - centre.z);
                // A column wholly outside the circle would only draw invisible corners.
                if (Math.hypot(x0 + .5f - x, z0 + .5f - z) > radius + .71f) continue;
                float surface = level == null ? y : groundUnder(level, centre, x0 + .5f, z0 + .5f);
                if (Math.abs(surface - y) > 3) continue;
                float lift = surface + .03f;
                patchCorner(out, m, x0, lift, z0, x, z, radius, alpha);
                patchCorner(out, m, x0, lift, z0 + 1, x, z, radius, alpha);
                patchCorner(out, m, x0 + 1, lift, z0 + 1, x, z, radius, alpha);
                patchCorner(out, m, x0 + 1, lift, z0, x, z, radius, alpha);
            }
        }
    }

    private static void patchCorner(VertexConsumer out, Matrix4f m, float x, float y, float z, float middleX,
            float middleZ, float radius, float alpha) {
        float t = Mth.clamp(1 - (float) Math.hypot(x - middleX, z - middleZ) / radius, 0, 1);
        glow(out, m, x, y, z, 0xFFE15A, alpha * t * t * (3 - 2 * t));
    }

    /** The surface of the column under a point, relative to the field; the field's own height where unloaded. */
    private static float groundUnder(ClientLevel level, Vec3 centre, float x, float z) {
        if (level == null) return 0;
        int surface = StormRain.surfaceHeight(level, Mth.floor(centre.x + x), Mth.floor(centre.z + z));
        return surface == StormRain.MISSING_HEIGHT ? 0 : (float) (surface - centre.y);
    }

    private static double distanceToSegment(Vec3 point, Vec3 from, Vec3 to) {
        Vec3 along = to.subtract(from);
        double t = Mth.clamp(point.subtract(from).dot(along) / Math.max(1e-6, along.lengthSqr()), 0, 1);
        return point.distanceTo(from.add(along.scale(t)));
    }

    private static void glow(VertexConsumer out, Matrix4f m, float x, float y, float z, int tint, float alpha) {
        EffectGlow.glow(out, m, x, y, z, (int) (255 * Mth.clamp(alpha, 0, 1)) << 24 | tint, .5f, .5f);
    }

    private static boolean weatherPhase(Phase phase) {
        return phase == Phase.CHANT || phase == Phase.RAIN || phase == Phase.RESCUE || phase == Phase.HEALING;
    }

    static void draw(
            GraduationScenePayload s,
            float age,
            ParticleStatus detail,
            Vec3 eye,
            float leftX,
            float leftZ,
            boolean intactTree,
            boolean strike,
            int barkLight,
            float barkShade,
            Matrix4f matrix,
            Function<Layer, VertexConsumer> layers) {
        float ticks = GraduationSkyPayload.timelineTicks(GraduationSkyPayload.skyPhase(s.phase(), (long) age), age);
        if (ticks < STRIKE_TIME + RESIDUAL_CLOUD_TICKS && weatherPhase(s.phase())) {
            boolean sampled = s.session().equals(rainSite);
            float opacity = Mth.clamp((STRIKE_TIME + RESIDUAL_CLOUD_TICKS - ticks) / RESIDUAL_CLOUD_TICKS, 0, 1);
            if (sampled) {
                VertexConsumer groundLayer = layers.apply(Layer.SHADOW);
                FIELD.shadow(matrix, groundLayer, s.centre(), ticks, opacity);
                if (s.centre().distanceToSqr(eye) < 40 * 40) FIELD.wind(matrix, groundLayer, s.centre(), ticks, detail);
            }
            boolean distant = s.centre().distanceToSqr(eye) > 58 * 58;
            sky(matrix, layers, sampled ? RAIN.level() : null, s.centre(), s.session(), ticks, eye, 1, distant);
            if (s.phase() == Phase.RAIN && sampled && age < GraduationScenePayload.RAIN_TICKS) {
                float strength = GraduationWeatherTiming.localRainStrength(age);
                if (strength > 0) RAIN.streaks(matrix, layers.apply(Layer.RAIN), s.centre(), age, strength, 1, detail,
                        leftX, leftZ, eye, distant);
            }
        }
        if ((s.phase() == Phase.HEALING || s.phase() == Phase.RESCUE) && intactTree) {
            Vec3 hit = s.tree().hitPoint().subtract(s.centre());
            scar(
                    matrix,
                    layers.apply(Layer.SCORCH),
                    hit,
                    s.tree().strikeFace(),
                    barkLight,
                    barkShade);
            if (s.phase() == Phase.RESCUE && age < GraduationPlayback.FLASH_TICKS && strike) {
                if (s.session().equals(rainSite)) FIELD.strikeLight(matrix, layers.apply(Layer.SHADOW), s.centre(), hit, age);
                bolt(
                        matrix,
                        layers.apply(Layer.BOLT),
                        hit,
                        eye.subtract(s.centre()),
                        leftX,
                        leftZ,
                        age);
            }
        }
    }

    private static void sky(Matrix4f matrix, Function<Layer, VertexConsumer> layers, ClientLevel level,
            Vec3 centre, UUID session, float ticks, Vec3 eye, float opacity, boolean distant) {
        if (ticks < 0 || ticks >= STRIKE_TIME + RESIDUAL_CLOUD_TICKS || opacity <= 0) return;
        GraduationCloudShape.draw(matrix, layers.apply(Layer.CLOUD), centre, ticks, opacity, distant);
        if (ticks < STRIKE_TIME) {
            float rainAge = ticks - RAIN_START;
            cloudLightning(matrix, layers, session.hashCode(), rainAge, eye.y - centre.y, opacity);
            // High rain shafts appear under the shelf just before rain reaches the viewer.
            float curtain = GraduationWeatherTiming.curtainStrength(rainAge) * opacity;
            if (curtain > 0) RAIN.curtain(matrix, layers.apply(Layer.VEIL), level, centre, eye, ticks, curtain, distant);
        }
    }

    private static void cloudLightning(Matrix4f m, Function<Layer, VertexConsumer> layers,
            int seed, float rainAge, double eyeHeight, float opacity) {
        float pulseStart = GraduationScenePayload.RAIN_TICKS * (rainAge < GraduationScenePayload.RAIN_TICKS * .65f ? .405f : .79f);
        float elapsed = rainAge - pulseStart;
        if (elapsed <= 0 || elapsed >= 15 || eyeHeight >= GraduationCloudShape.BASE_HEIGHT - 1) return;
        VertexConsumer flash = layers.apply(Layer.FLASH);
        float shift = ((seed & 7) - 3) * .45f;
        for (int i = 0; i < 3; i++) {
            // A single travelling illumination: overlapping the lobes avoids a string of strobe flashes.
            float ramp = (elapsed - 3 * i) / 9;
            if (ramp <= 0 || ramp >= 1) continue;
            int brightness = (int) (220 * Mth.sin(ramp * Mth.PI) * opacity);
            float x = -17 + i * 8 + shift, z = -5 + i * 3 - shift;
            float y = GraduationCloudShape.BASE_HEIGHT - 1.3f + i * .15f;
            float half = 7.6f - i;
            double nearFade = Mth.clamp((y - eyeHeight - .5) / 2, 0, 1);
            int gain = (int) (brightness * nearFade);
            int tint = rgb(211, 190, 255, gain / 255f), alpha = flashAlpha(gain);
            tex(flash, m, x - half, y, z - half, 0, 0, tint, alpha, LightTexture.FULL_BRIGHT);
            tex(flash, m, x + half, y + .4, z - half, 1, 0, tint, alpha, LightTexture.FULL_BRIGHT);
            tex(flash, m, x + half, y + .4, z + half, 1, 1, tint, alpha, LightTexture.FULL_BRIGHT);
            tex(flash, m, x - half, y, z + half, 0, 1, tint, alpha, LightTexture.FULL_BRIGHT);
        }
    }

    private static void bolt(
            Matrix4f m,
            VertexConsumer out,
            Vec3 hit,
            Vec3 eye,
            float leftX,
            float leftZ,
            float age) {
        bolt(m, out, new Vec3(-2.5, GraduationCloudShape.BASE_HEIGHT, -.9), hit, eye, leftX, leftZ, age, 1);
    }

    /** One lightning channel from top down to hit, all relative to the storm's centre; brightness scales it. */
    static void bolt(Matrix4f m, VertexConsumer out, Vec3 top, Vec3 hit, Vec3 eye, float leftX, float leftZ,
            float age, float brightness) {
        Vec3 axis = top.subtract(hit);
        double length = axis.length();
        if (length < 1.0e-5) return;
        Vec3 along = axis.scale(1 / length), fromHit = eye.subtract(hit);
        double distance =
                fromHit.subtract(along.scale(Mth.clamp(fromHit.dot(along), 0, length))).length();
        int gain = (int) (255 * (1 - age / GraduationPlayback.FLASH_TICKS) * Mth.clamp((distance - .5) / 1.5, 0, 1)
                * brightness);
        if (gain == 0) return;
        Vec3 side = along.cross(fromHit);
        if (side.lengthSqr() < 1.0e-8) {
            // Looking along the channel from beyond its ends: project camera-left onto its normal
            // plane.
            Vec3 left = new Vec3(leftX, 0, leftZ);
            side = left.subtract(along.scale(left.dot(along)));
            if (side.lengthSqr() < 1.0e-8)
                side = along.cross(Math.abs(along.y) < .9 ? new Vec3(0, 1, 0) : new Vec3(0, 0, 1));
        }
        // Texture is premultiplied. ONE, ONE fades with RGB, as well as alpha on offscreen targets.
        strip(out, m, top, hit, side.normalize().scale(1.85), gain * 0x010101, flashAlpha(gain), LightTexture.FULL_BRIGHT);
    }

    private static void scar(
            Matrix4f m, VertexConsumer out, Vec3 at, Direction face, int light, float shade) {
        // Tree.hitPoint() is already 0.002 blocks outside the struck face.
        Vec3 up = face.getAxis().isVertical() ? new Vec3(0, 0, -1) : new Vec3(0, 1, 0);
        Vec3 halfRight = up.cross(Vec3.atLowerCornerOf(face.getNormal())).scale(.42);
        strip(
                out,
                m,
                at.add(up.scale(.42)),
                at.add(up.scale(-.42)),
                halfRight,
                rgb(255, 255, 255, shade),
                255,
                light);
    }

    private static void strip(
            VertexConsumer out,
            Matrix4f m,
            Vec3 top,
            Vec3 bottom,
            Vec3 halfRight,
            int tint,
            int alpha,
            int light) {
        tex(
                out,
                m,
                top.x - halfRight.x,
                top.y - halfRight.y,
                top.z - halfRight.z,
                0,
                0,
                tint,
                alpha,
                light);
        tex(
                out,
                m,
                top.x + halfRight.x,
                top.y + halfRight.y,
                top.z + halfRight.z,
                1,
                0,
                tint,
                alpha,
                light);
        tex(
                out,
                m,
                bottom.x + halfRight.x,
                bottom.y + halfRight.y,
                bottom.z + halfRight.z,
                1,
                1,
                tint,
                alpha,
                light);
        tex(
                out,
                m,
                bottom.x - halfRight.x,
                bottom.y - halfRight.y,
                bottom.z - halfRight.z,
                0,
                1,
                tint,
                alpha,
                light);
    }

    private static void tex(
            VertexConsumer out,
            Matrix4f m,
            double x,
            double y,
            double z,
            float u,
            float v,
            int tint,
            int alpha,
            int light) {
        EffectGlow.lit(out, m, (float) x, (float) y, (float) z, alpha << 24 | tint, u, v, light);
    }

    /**
     * The alpha to write with a flash or bolt. Their colours already carry the brightness and add up as they are, so it only
     * counts on offscreen targets; but the program other packs draw with drops what is under a tenth of it, and the end of
     * every fade with it.
     */
    private static int flashAlpha(int gain) {
        return ShaderPacks.profile() == Profile.OTHER ? 255 : gain;
    }

    private static int rgb(int r, int g, int b, float s) {
        return (int) (r * s) << 16 | (int) (g * s) << 8 | (int) (b * s);
    }

    private GraduationStormRenderer() {}
}
