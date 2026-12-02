package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import dev.joblessreincarnation.JoblessReincarnation;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

/**
 * One world-space cloud. Rain, the lightning channel and the trunk mark are geometry even on
 * minimal particles. The examinee's own cloud shares the mesh, ground and rain on its own clock.
 */
public final class GraduationStormRenderer {
    private static final int MAX_RAIN = 128;
    private static final int FAR_RAIN = 16;
    private static final int RAIN_TILE = 20;
    private static final int VEIL_BANDS = 4, VEIL_STEPS = 8;
    private static final int MISSING_HEIGHT = Integer.MIN_VALUE;
    private static final float RAIN_START = GraduationScenePayload.CHANT_TICKS;
    private static final float STRIKE_TIME = RAIN_START + GraduationScenePayload.RAIN_TICKS;
    private static final int RESIDUAL_CLOUD_TICKS = GraduationSkyPayload.CLEARING_TICKS;
    private static final GraduationStormGround FIELD = new GraduationStormGround();
    // Actual occupied texels in the 16x64 straight-alpha rain sheet.
    private static final int[] RAIN_COLUMNS = {2, 6, 10, 13};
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
        SHADOW(null),
        CLOUD("storm_cloud"),
        FLASH("storm_flash"),
        VEIL("rain_veil"),
        RAIN("rain_streak"),
        SCORCH("scorch"),
        BOLT("lightning_bolt"),
        BEAM(null);

        final ResourceLocation texture;

        Layer(String name) {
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

        boolean additive() {
            return this == FLASH || this == BOLT;
        }
    }

    // Kept separate from the mesh so it can also be captured without initializing the GPU.
    private static final class StormTypes extends RenderType {
        static final RenderType[] TYPES =
                Arrays.stream(Layer.values()).map(layer -> make(layer, false)).toArray(RenderType[]::new);
        static final RenderType[] FABULOUS_TYPES = TYPES.clone();

        static {
            // Fabulous sorts the particles and vanilla-cloud targets by pixel depth.
            // Store the storm's depth where its shell is visible, rather than the depth of the sky behind it.
            FABULOUS_TYPES[Layer.CLOUD.ordinal()] = make(Layer.CLOUD, true);
        }

        private static RenderType make(Layer layer, boolean depthCloud) {
            // The text shader discards low-alpha fragments before they can write to the depth buffer.
            boolean lit = layer == Layer.SCORCH || depthCloud;
            var state =
                    CompositeState.builder()
                            .setCullState(NO_CULL)
                            .setTransparencyState(
                                    // Sunbeams brighten by their alpha; the flash and bolt textures are premultiplied.
                                    layer == Layer.BEAM
                                            ? LIGHTNING_TRANSPARENCY
                                            : layer.additive()
                                                    ? ADDITIVE_TRANSPARENCY
                                                    : TRANSLUCENT_TRANSPARENCY)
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

    private static final RainColumn[] columns = new RainColumn[MAX_RAIN + FAR_RAIN];
    private static final VeilEdge[] veilEdges = new VeilEdge[VEIL_STEPS + 1];
    private static final float[] veilGround = new float[VEIL_BANDS * VEIL_STEPS];
    private static ClientLevel rainLevel, veilLevel;
    private static Vec3 veilCentre;
    private static long veilTick;
    private static boolean veilDistant, columnsDistant;
    private static int sampledLines;
    private static boolean sampleColumns;
    private static UUID rainSite;

    static {
        Arrays.setAll(veilEdges, i -> new VeilEdge());
        RandomSource r = RandomSource.create(0xb0e0aL);
        for (int i = 0; i < MAX_RAIN; i++) {
            // The first 24, 64 and 128 sites each cover the tile. Jitter breaks up the diagonals.
            double x = RAIN_TILE * ((.5 + i * .754877666) % 1) + r.nextFloat() * .4;
            double z = RAIN_TILE * ((.5 + i * .569840291) % 1) + r.nextFloat() * .4;
            columns[i] = new RainColumn(x, z, r);
        }
        for (int i = 0; i < FAR_RAIN; i++) {
            float angle = i * 2.3999632f;
            float radius = (GraduationScenePayload.RAIN_RADIUS - 1) * Mth.sqrt((i + .5f) / FAR_RAIN);
            columns[MAX_RAIN + i] = new RainColumn(Mth.cos(angle) * radius, Mth.sin(angle) * radius, r);
        }
    }

    static void tickRain(GraduationScenePayload scene) {
        if (!scene.session().equals(rainSite)) {
            FIELD.clear();
            rainSite = scene.session();
        }
        var mc = Minecraft.getInstance();
        rainLevel = mc.level;
        FIELD.sample(rainLevel, scene.centre());
        sampleColumns = true;
    }

    static void forget() {
        rainSite = null;
        rainLevel = veilLevel = null;
        veilCentre = null;
        for (RainColumn column : columns) column.visible = false;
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
        var buffers = mc.renderBuffers().bufferSource();
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(c.x - eye.x, c.y - eye.y, c.z - eye.z);
            var matrix = pose.last().pose();
            var types = fabulous ? StormTypes.FABULOUS_TYPES : StormTypes.TYPES;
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
            rainCurtain(matrix, layers.apply(Layer.VEIL), sampled ? rainLevel : null, centre, eye,
                    RAIN_START + look.rainClock(), curtain, distant);
        if (sampled && look.rain() > 0)
            rain(matrix, layers.apply(Layer.RAIN), scene, look.rainClock(), look.rain(), look.density(), detail,
                    leftX, leftZ, eye, distant);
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
                int tint = rgb(211, 190, 255, gain / 255f);
                float x = place[0] * width, z = place[1] * width, half = place[2] * width;
                float cos = Mth.cos(place[5]) * half, sin = Mth.sin(place[5]) * half;
                tex(texture, m, x - cos + sin, y, z - sin - cos, 0, 0, tint, gain, LightTexture.FULL_BRIGHT);
                tex(texture, m, x + cos + sin, y, z + sin - cos, 1, 0, tint, gain, LightTexture.FULL_BRIGHT);
                tex(texture, m, x + cos - sin, y, z + sin + cos, 1, 1, tint, gain, LightTexture.FULL_BRIGHT);
                tex(texture, m, x - cos - sin, y, z - sin + cos, 0, 1, tint, gain, LightTexture.FULL_BRIGHT);
            }
        }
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
            float topY = rainTop(above[0] / look.width(), above[1] / look.width()) + 1.2f;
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
        int surface = surfaceHeight(level, Mth.floor(centre.x + x), Mth.floor(centre.z + z));
        return surface == MISSING_HEIGHT ? 0 : (float) (surface - centre.y);
    }

    private static double distanceToSegment(Vec3 point, Vec3 from, Vec3 to) {
        Vec3 along = to.subtract(from);
        double t = Mth.clamp(point.subtract(from).dot(along) / Math.max(1e-6, along.lengthSqr()), 0, 1);
        return point.distanceTo(from.add(along.scale(t)));
    }

    private static void glow(VertexConsumer out, Matrix4f m, float x, float y, float z, int tint, float alpha) {
        out.addVertex(m, x, y, z)
                .setColor(tint >> 16 & 255, tint >> 8 & 255, tint & 255, (int) (255 * Mth.clamp(alpha, 0, 1)));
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
            sky(matrix, layers, sampled ? rainLevel : null, s.centre(), s.session(), ticks, eye, 1, distant);
            if (s.phase() == Phase.RAIN && sampled && age < GraduationScenePayload.RAIN_TICKS) {
                float strength = GraduationWeatherTiming.localRainStrength(age);
                if (strength > 0) rain(matrix, layers.apply(Layer.RAIN), s, age, strength, 1, detail,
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
            if (curtain > 0) rainCurtain(matrix, layers.apply(Layer.VEIL), level, centre, eye, ticks, curtain, distant);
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
            int tint = rgb(211, 190, 255, gain / 255f);
            tex(flash, m, x - half, y, z - half, 0, 0, tint, gain, LightTexture.FULL_BRIGHT);
            tex(flash, m, x + half, y + .4, z - half, 1, 0, tint, gain, LightTexture.FULL_BRIGHT);
            tex(flash, m, x + half, y + .4, z + half, 1, 1, tint, gain, LightTexture.FULL_BRIGHT);
            tex(flash, m, x - half, y, z + half, 0, 1, tint, gain, LightTexture.FULL_BRIGHT);
        }
    }

    private static void rainCurtain(Matrix4f m, VertexConsumer out, ClientLevel level, Vec3 centre,
            Vec3 eye, float ticks, float strength, boolean distant) {
        long now = level == null ? 0 : level.getGameTime();
        boolean sample = level != veilLevel || !centre.equals(veilCentre) || now != veilTick || distant != veilDistant;
        veilLevel = level;
        veilCentre = centre;
        veilTick = now;
        veilDistant = distant;
        int steps = distant ? 6 : VEIL_STEPS;
        for (int i = 0; i < VEIL_BANDS; i++) {
            float direction = i == 0 ? .19f : .68f + (i - 1) * Mth.TWO_PI / 3;
            float tangentX = -Mth.sin(direction), tangentZ = Mth.cos(direction);
            float ring = GraduationScenePayload.RAIN_RADIUS * (i == 0 ? .06f : .65f);
            float span = GraduationScenePayload.RAIN_RADIUS * (i == 0 ? .92f : .74f);
            float drift = i * .37f - (ticks - RAIN_START) * .028f;
            int gain = (int) (strength * (i == 0 ? 105 : 90));
            int start = i * VEIL_STEPS;
            for (int j = 0; j <= steps; j++) {
                VeilEdge edge = veilEdges[j];
                edge.u = (float) j / steps;
                float f = 2 * edge.u - 1;
                float cx = tangentZ * ring, cz = -tangentX * ring;
                edge.topX = cx + tangentX * span * f - 1.6f;
                edge.topZ = cz + tangentZ * span * f - .7f;
                edge.footX = cx + tangentX * span * .91f * f + 2.4f;
                edge.footZ = cz + tangentZ * span * .91f * f + 1.2f;
                float clip = GraduationCloudShape.rainEdgeScale(edge.topX, edge.topZ, distant);
                edge.topX *= clip;
                edge.topZ *= clip;
                clip = GraduationCloudShape.rainEdgeScale(edge.footX, edge.footZ, distant);
                edge.footX *= clip;
                edge.footZ *= clip;
                edge.top = rainTop(edge.topX, edge.topZ);
                double dx = centre.x + edge.footX - eye.x, dz = centre.z + edge.footZ - eye.z;
                float background = (float) Mth.clamp((dx * dx + dz * dz - 10 * 10) / (22 * 22 - 10 * 10), 0, 1);
                edge.alpha = (int) (gain * (1 - f * f) * background);
                if (sample && j > 0) veilGround[start + j - 1] = veilFloor(level, centre, veilEdges[j - 1], edge);
            }
            for (int j = 0; j < steps; j++) {
                VeilEdge a = veilEdges[j], b = veilEdges[j + 1];
                if ((a.alpha | b.alpha) == 0) continue;
                float ground = veilGround[start + j];
                float ay = Math.min(a.top, j == 0 ? ground : Math.max(ground, veilGround[start + j - 1]));
                float by = Math.min(b.top, j + 1 == steps ? ground : Math.max(ground, veilGround[start + j + 1]));
                if (ay >= a.top && by >= b.top) continue;
                a.vertex(out, m, 0, ay, drift, a.alpha / 2);
                b.vertex(out, m, 0, by, drift, b.alpha / 2);
                b.vertex(out, m, .67f, by, drift, b.alpha);
                a.vertex(out, m, .67f, ay, drift, a.alpha);
                a.vertex(out, m, .67f, ay, drift, a.alpha);
                b.vertex(out, m, .67f, by, drift, b.alpha);
                b.vertex(out, m, 1, by, drift, 0);
                a.vertex(out, m, 1, ay, drift, 0);
            }
        }
    }

    private static final class VeilEdge {
        float topX, topZ, footX, footZ, top, u;
        int alpha;

        void vertex(VertexConsumer out, Matrix4f m, float down, float ground, float drift, int opacity) {
            tex(out, m, Mth.lerp(down, topX, footX), Mth.lerp(down, top, ground), Mth.lerp(down, topZ, footZ),
                    u, drift + down, 0xA0B0C4, opacity, LightTexture.FULL_BRIGHT);
        }
    }

    private static float veilFloor(ClientLevel level, Vec3 c, VeilEdge a, VeilEdge b) {
        // A broad shaft clears every roof in its strip. Detailed streaks reach individual surfaces.
        // Unstreamed terrain only gets the high, fading shaft seen by distant observers.
        if (level == null) return 10;
        int x0 = Mth.floor(c.x + Math.min(Math.min(a.topX, a.footX), Math.min(b.topX, b.footX)));
        int x1 = Mth.floor(c.x + Math.max(Math.max(a.topX, a.footX), Math.max(b.topX, b.footX)));
        int z0 = Mth.floor(c.z + Math.min(Math.min(a.topZ, a.footZ), Math.min(b.topZ, b.footZ)));
        int z1 = Mth.floor(c.z + Math.max(Math.max(a.topZ, a.footZ), Math.max(b.topZ, b.footZ)));
        float highest = Float.NEGATIVE_INFINITY;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                int h = surfaceHeight(level, x, z);
                highest = Math.max(highest, h == MISSING_HEIGHT ? 10 : (float) (h - c.y + .05));
            }
        }
        return highest;
    }

    static int rainLines(ParticleStatus setting) {
        return switch (setting) {
            case MINIMAL -> 24;
            case DECREASED -> 64;
            case ALL -> MAX_RAIN;
        };
    }

    private static int surfaceHeight(ClientLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk == null ? MISSING_HEIGHT : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    private static float rainTop(double x, double z) {
        // The shelf dips around the middle ring, then rises to the outer lip.
        float radiusSq = (float) (x * x + z * z);
        int outer = GraduationScenePayload.RAIN_RADIUS;
        return GraduationCloudShape.BASE_HEIGHT + Mth.clampedLerp(2f, .3f, radiusSq / (22 * 22))
                + Mth.clampedLerp(0f, 4f, (radiusSq - 22 * 22) / (outer * outer - 22 * 22));
    }

    private static final class RainColumn {
        final double offsetX, offsetZ;
        final float leanX, leanZ, phase;
        double siteX, siteZ, topX, topZ, top, footX, footZ, foot;
        boolean visible;

        RainColumn(double offsetX, double offsetZ, RandomSource random) {
            this.offsetX = offsetX;
            this.offsetZ = offsetZ;
            leanX = 3 + random.nextFloat();
            leanZ = 1.35f + random.nextFloat() * .5f;
            phase = random.nextFloat();
        }

        void sample(ClientLevel level, GraduationScenePayload scene, double eyeX, double eyeZ,
                boolean near, boolean distant) {
            Vec3 c = scene.centre();
            visible = false;
            // Select the nearest repeated site on each axis. Only the individual sites at the
            // fading boundary wrap to their next world position as the camera travels.
            siteX = near ? offsetX + RAIN_TILE * Mth.floor((eyeX - offsetX) / RAIN_TILE + .5) : offsetX;
            siteZ = near ? offsetZ + RAIN_TILE * Mth.floor((eyeZ - offsetZ) / RAIN_TILE + .5) : offsetZ;
            if (!scene.coversRainColumn(c.x + siteX, c.z + siteZ)) return;
            float clip = GraduationCloudShape.rainEdgeScale(siteX - leanX, siteZ - leanZ, distant);
            topX = (siteX - leanX) * clip;
            topZ = (siteZ - leanZ) * clip;
            top = rainTop(topX, topZ);
            int endX = Mth.floor(c.x + siteX), endZ = Mth.floor(c.z + siteZ);
            int h = surfaceHeight(level, endX, endZ);
            if (h == MISSING_HEIGHT) return;
            double ground = h - c.y + .04;
            if (ground >= top) return;

            // Walk the few block columns crossed by the inclined streak, from the cloud down.
            // A roof or a cliff face part-way along the ray intercepts it before the nominal foot.
            double startX = c.x + topX, startZ = c.z + topZ;
            double dx = siteX - topX, dz = siteZ - topZ;
            int x = Mth.floor(startX), z = Mth.floor(startZ);
            int stepX = (int) Math.signum(dx), stepZ = (int) Math.signum(dz);
            double entry = 0;
            while (true) {
                double nextX = stepX == 0 ? Double.POSITIVE_INFINITY : (x + (stepX > 0 ? 1 : 0) - startX) / dx;
                double nextZ = stepZ == 0 ? Double.POSITIVE_INFINITY : (z + (stepZ > 0 ? 1 : 0) - startZ) / dz;
                double exit = Math.min(1, Math.min(nextX, nextZ));
                int surface = x == endX && z == endZ ? h : surfaceHeight(level, x, z);
                if (surface == MISSING_HEIGHT) return;
                double hit = (top - (surface - c.y + .04)) / (top - ground);
                if (hit <= exit || exit >= 1) {
                    double t = Mth.clamp(hit, entry, exit);
                    footX = topX + t * dx;
                    footZ = topZ + t * dz;
                    foot = Mth.lerp(t, top, ground);
                    visible = t > 0;
                    return;
                }
                if (nextX <= nextZ) x += stepX;
                if (nextZ <= nextX) z += stepZ;
                entry = exit;
            }
        }
    }

    private static void rain(
            Matrix4f m,
            VertexConsumer out,
            GraduationScenePayload scene,
            float age,
            float strength,
            float density,
            ParticleStatus setting,
            float leftX,
            float leftZ,
            Vec3 eye,
            boolean distant) {
        int count = rainLines(setting);
        // Thinner rain leaves out later nearby sites, which still cover the tile, and evenly spaced far ones.
        int shown = Math.round(count * density);
        boolean sample = sampleColumns || count != sampledLines || distant != columnsDistant;
        double eyeX = eye.x - scene.centre().x, eyeZ = eye.z - scene.centre().z;
        double horizontal = Math.hypot(leftX, leftZ);
        double rightX = horizontal > 1.0e-5 ? leftX / horizontal : 1;
        double rightZ = horizontal > 1.0e-5 ? leftZ / horizontal : 0;
        for (int i = 0; i < columns.length; i++) {
            boolean near = i < MAX_RAIN;
            if (near && i >= count) continue;
            RainColumn lane = columns[i];
            if (sample) lane.sample(rainLevel, scene, eyeX, eyeZ, near, distant);
            boolean thinned = near ? i >= shown
                    : (int) ((i - MAX_RAIN + 1) * density) == (int) ((i - MAX_RAIN) * density);
            if (!lane.visible || thinned) continue;
            double range = Math.max(Math.abs(lane.siteX - eyeX), Math.abs(lane.siteZ - eyeZ));
            double fade = near ? Mth.clamp((RAIN_TILE * .5 - range) / 1.5, 0, 1) : 1;
            int alpha = (int) (strength * fade * (near ? 235 : 195));
            if (alpha <= 0) continue;
            double halfWidth = Math.min(near ? .034 : .05,
                    GraduationScenePayload.RAIN_RADIUS - Math.hypot(lane.footX, lane.footZ));
            double dx = rightX * halfWidth, dz = rightZ * halfWidth;
            int column = RAIN_COLUMNS[i & 3];
            float u0 = (column + .125f) / 16, u1 = (column + .875f) / 16;
            float vTop = lane.phase - age * .15f, vBottom = vTop + (float) (lane.top - lane.foot) / 6;
            tex(out, m, lane.footX - dx, lane.foot, lane.footZ - dz, u0, vBottom, 0xE2E9FF, alpha, LightTexture.FULL_BRIGHT);
            tex(out, m, lane.footX + dx, lane.foot, lane.footZ + dz, u1, vBottom, 0xE2E9FF, alpha, LightTexture.FULL_BRIGHT);
            tex(out, m, lane.topX + dx, lane.top, lane.topZ + dz, u1, vTop, 0xE2E9FF, alpha, LightTexture.FULL_BRIGHT);
            tex(out, m, lane.topX - dx, lane.top, lane.topZ - dz, u0, vTop, 0xE2E9FF, alpha, LightTexture.FULL_BRIGHT);
        }
        sampledLines = count;
        columnsDistant = distant;
        sampleColumns = false;
    }

    private static void bolt(
            Matrix4f m,
            VertexConsumer out,
            Vec3 hit,
            Vec3 eye,
            float leftX,
            float leftZ,
            float age) {
        Vec3 top = new Vec3(-2.5, GraduationCloudShape.BASE_HEIGHT, -.9);
        Vec3 axis = top.subtract(hit);
        double length = axis.length();
        if (length < 1.0e-5) return;
        Vec3 along = axis.scale(1 / length), fromHit = eye.subtract(hit);
        double distance =
                fromHit.subtract(along.scale(Mth.clamp(fromHit.dot(along), 0, length))).length();
        int gain = (int) (255 * (1 - age / GraduationPlayback.FLASH_TICKS) * Mth.clamp((distance - .5) / 1.5, 0, 1));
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
        strip(out, m, top, hit, side.normalize().scale(1.85), gain * 0x010101, gain, LightTexture.FULL_BRIGHT);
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
        out.addVertex(m, (float) x, (float) y, (float) z)
                .setColor(tint >> 16 & 255, tint >> 8 & 255, tint & 255, alpha)
                .setUv(u, v)
                .setLight(light);
    }

    private static int rgb(int r, int g, int b, float s) {
        return (int) (r * s) << 16 | (int) (g * s) << 8 | (int) (b * s);
    }

    private GraduationStormRenderer() {}
}
