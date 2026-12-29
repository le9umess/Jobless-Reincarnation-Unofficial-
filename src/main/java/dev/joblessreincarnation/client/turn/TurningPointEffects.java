package dev.joblessreincarnation.client.turn;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.SceneMusic;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Client-only visual effects for Turning Point 1 (world sky/light-wave layers and four-stage GUI backdrop).
 *
 * <p>Strictly read-only consumer of {@link TurningPointClient#frame(float)}. Never stores or extrapolates its own
 * scene clock, never loads chunks, never alters blocks/weather/time, never emits audio (avoiding duplicate cues
 * with the coordinator), and never binds or intercepts {@code Esc}. All bright peaks respect {@code frame.dimmed()}.
 *
 * <p>World-space hooks run at {@link EventPriority#LOW} so sky overlays layer cleanly above
 * {@code TurningPointOmenRenderer}'s purple-brown marbled dome and fog base during {@link Stage#OUTSIDE}.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointEffects {
    // --- Timeline landmarks derived once from TurningPointScript (single source of truth; zero triple hardcoding) ---
    public static final int OUTSIDE_TICKS = TurningPointScript.duration(Stage.OUTSIDE);
    public static final int CLASH_TICK = outsideBeatStart("line.1_1_who", 46);
    public static final int AMBUSH_START_TICK = Math.max(0, CLASH_TICK - 30);
    public static final int CLASH_SPARK_DURATION = 16;
    public static final int CORE_ESCALATE_TICK = outsideBeatStart("line.1_7_yield", 339);
    public static final int RUPTURE_TICK = outsideBeatStart("line.2_2_rupture", 457);
    public static final int SHIELD_TICK = outsideBeatStart("line.2_4_shield_eris", 514);
    public static final int RETREAT_START_TICK = RUPTURE_TICK + 3;
    public static final int RETREAT_END_TICK = Math.min(SHIELD_TICK, RUPTURE_TICK + 29);
    public static final int WAVE_START_TICK = RUPTURE_TICK + 19;
    public static final float WAVE_TRAVEL_TICKS = Math.max(24.0F, (OUTSIDE_TICKS - 8) - WAVE_START_TICK);
    /** When the light wave passes over the middle of the scene, as {@link #waveReach} has it. */
    public static final float WAVE_ARRIVAL_TICK = waveArrivalTick();
    public static final int CURTAIN_START_TICK = Math.max(SHIELD_TICK + 18, OUTSIDE_TICKS - 36);
    /** The curtain closes the rest of the way over this many ticks before the wave arrives. */
    private static final float CURTAIN_SHUT_TICKS = 6.0F;
    public static final int CROSSING_DEFAULT_TICKS = Math.max(1, TurningPointScript.duration(Stage.CROSSING));
    public static final int WAKE_FADE_TICKS = SceneMusic.WAKE_FADE_TICKS;

    private static int outsideBeatStart(String keySuffix, int fallback) {
        int total = Math.max(1, TurningPointScript.duration(Stage.OUTSIDE));
        String needle = "." + keySuffix;
        for (int t = 0; t < total; t++) {
            String key = TurningPointScript.lineKey(Stage.OUTSIDE, t);
            if (key != null && key.endsWith(needle)) return t;
        }
        return fallback;
    }

    /**
     * How far the light wave has come at {@code w} of its travel time, as a share of the way from its focus to the middle of
     * the scene. It gathers speed and runs on past the middle.
     */
    private static double waveReach(double w) {
        return 0.08 + 1.04 * (0.35 * w + 0.65 * w * w);
    }

    private static float waveArrivalTick() {
        double early = 0.0, late = 1.0;
        for (int i = 0; i < 40; i++) {
            double middle = (early + late) * 0.5;
            if (waveReach(middle) < 1.0) early = middle;
            else late = middle;
        }
        return (float) (WAVE_START_TICK + WAVE_TRAVEL_TICKS * late);
    }

    private static final float SKY_CORE_RADIUS = 85.0F;
    private static final float SKY_CORE_ELEV_RAD = 0.59341195F; // ~34 degrees above horizon toward Roa
    private static final int RADIAL_SEGMENTS = 36;
    private static final int WAVE_ARC_SEGMENTS = 24;
    private static final int PILLAR_SEGMENTS = 24;
    private static final int CLASH_SPARK_COUNT = 14;

    private TurningPointEffects() {}

    /**
     * Exact blade-clash point shared with the client actor layer (06 INTERFACE.md): horizontal midpoint of
     * {@code guard} and {@code performer} block centers, at the average foot Y plus {@code 1.38}.
     */
    public static Vec3 clashPoint(TurningPointPayload cue) {
        BlockPos g = cue.guard();
        BlockPos p = cue.performer();
        return new Vec3(
                (g.getX() + p.getX() + 1.0) * 0.5,
                (g.getY() + p.getY()) * 0.5 + 1.38,
                (g.getZ() + p.getZ() + 1.0) * 0.5);
    }

    /**
     * Normalized [0..1] opacity of the closing light curtain at the end of {@link Stage#OUTSIDE}. It is shut by the time the
     * light wave arrives: once that has passed over the camera, the land behind it would show again.
     */
    public static float outsideCurtainAlpha(float age, int duration) {
        if (age <= CURTAIN_START_TICK) return 0.0F;
        float end = Math.max(CURTAIN_START_TICK + 10.0F, duration > 0 ? duration - 2.0F : OUTSIDE_TICKS - 2.0F);
        float closing = smoothstep(Mth.clamp((age - CURTAIN_START_TICK) / (end - CURTAIN_START_TICK), 0.0F, 1.0F));
        return Math.max(closing, smoothstep((age - (WAVE_ARRIVAL_TICK - CURTAIN_SHUT_TICKS)) / CURTAIN_SHUT_TICKS));
    }

    /**
     * Normalized [0..1] opacity during {@link Stage#CROSSING}. Always {@code 1.0F} (fully opaque) so the client stays
     * cleanly covered while teleporting, loading camp terrain, or waiting for teammates; dismissal happens only on
     * {@link Stage#WAKE} or {@link Stage#CLEAR}.
     */
    public static float crossingAlpha(float age, int duration) {
        return 1.0F;
    }

    /**
     * Normalized [0..1] color transition progress during {@link Stage#CROSSING} from dream white ({@code 0.0F}) to
     * opaque warm ember-charcoal ({@code 1.0F}). Reaches {@code 1.0F} by {@code duration - 1} (tick 19 of 20) so
     * holding {@code frame.age()} at tick 19 stays steady and matches {@link Stage#WAKE} tick 0 seamlessly.
     */
    public static float crossingWarmth(float age, int duration) {
        float span = Math.max(1.0F, (duration > 0 ? duration : CROSSING_DEFAULT_TICKS) - 1.0F);
        return smoothstep(Mth.clamp(age / span, 0.0F, 1.0F));
    }

    /**
     * Normalized [0..1] opacity during {@link Stage#WAKE}. Starts at {@code 1.0F} (matching the opaque warm
     * ember-charcoal end of {@link Stage#CROSSING} in both normal and dimmed modes) and smoothly unveils the camp to
     * {@code 0.0F} by tick {@value #WAKE_FADE_TICKS}, drawing nothing thereafter.
     */
    public static float wakeAlpha(float age, boolean dimmed) {
        if (age < 0.0F || age >= WAKE_FADE_TICKS) return 0.0F;
        return 1.0F - smoothstep(Mth.clamp(age / WAKE_FADE_TICKS, 0.0F, 1.0F));
    }

    // =========================================================================
    // GUI Backdrop Layer (called by coordinator strictly BEFORE subtitles)
    // =========================================================================

    /**
     * Renders the four-stage Turning Point 1 GUI backdrop ({@code OUTSIDE} closing curtain, {@code DREAM} original
     * white void and articulated figure, {@code CROSSING} guaranteed-visible fade, {@code WAKE} 15-tick
     * clearing mist). Does nothing when {@code frame} is null or {@link Stage#CLEAR}.
     */
    public static void renderBackdrop(GuiGraphics gui, @Nullable TurningPointClient.Frame frame) {
        if (gui == null || frame == null) return;
        TurningPointPayload cue = frame.cue();
        if (cue == null || cue.stage() == Stage.CLEAR) return;
        int w = gui.guiWidth();
        int h = gui.guiHeight();
        if (w <= 0 || h <= 0) return;

        float age = Math.max(0.0F, frame.age());
        boolean dimmed = frame.dimmed();

        if (cue.stage() != Stage.DREAM) {
            TurningPointDreamScene.resetState();
        }
        switch (cue.stage()) {
            case OUTSIDE -> renderOutsideCurtain(gui, w, h, age, cue.duration(), dimmed);
            case DREAM -> TurningPointDreamScene.render(gui, cue.session(), w, h, age, cue.duration(), dimmed);
            case CROSSING -> renderCrossingBackdrop(gui, w, h, age, cue.duration(), dimmed);
            case WAKE -> renderWakeBackdrop(gui, w, h, age, dimmed);
            case CLEAR -> {}
        }
    }

    private static void renderOutsideCurtain(
            GuiGraphics gui, int w, int h, float age, int duration, boolean dimmed) {
        float curtain = outsideCurtainAlpha(age, duration);
        if (curtain <= 0.002F) return;

        // Soft upper-center bloom leading smoothly into a uniform light veil (capped alabaster-gray when dimmed).
        int rTop = dimmed ? 202 : 246;
        int gTop = dimmed ? 198 : 249;
        int bTop = dimmed ? 193 : 254;
        int rBot = dimmed ? 194 : 238;
        int gBot = dimmed ? 190 : 242;
        int bBot = dimmed ? 186 : 250;

        float topAlpha = Mth.clamp(curtain * 1.08F, 0.0F, 1.0F);
        float botAlpha = Mth.clamp(curtain * 0.96F + Math.max(0.0F, curtain - 0.80F) * 0.20F, 0.0F, 1.0F);
        gui.fillGradient(0, 0, w, h, argb(topAlpha, rTop, gTop, bTop), argb(botAlpha, rBot, gBot, bBot));

        if (!dimmed && curtain < 0.96F) {
            float haloA = smoothstep(curtain) * (1.0F - curtain) * 0.45F;
            if (haloA > 0.005F) {
                VertexConsumer vc = gui.bufferSource().getBuffer(RenderType.gui());
                Matrix4f m = gui.pose().last().pose();
                drawGuiRadialEllipse(vc, m, w * 0.5F, h * 0.36F, w * 0.65F, h * 0.52F,
                        255, 255, 255, haloA, 0.0F, 28);
                gui.flush();
            }
        }
    }

    private static void renderCrossingBackdrop(
            GuiGraphics gui, int w, int h, float age, int duration, boolean dimmed) {
        float warmth = crossingWarmth(age, duration);
        // Smooth opaque transition from dream pure-white void (~94-97% normal / ~58-61% dimmed) to warm ember charcoal.
        int startTopR = dimmed ? 156 : 244;
        int startTopG = dimmed ? 160 : 247;
        int startTopB = dimmed ? 166 : 252;
        int startBotR = dimmed ? 144 : 236;
        int startBotG = dimmed ? 148 : 239;
        int startBotB = dimmed ? 154 : 244;

        int rTop = Math.round(Mth.lerp(warmth, startTopR, 29.0F));
        int gTop = Math.round(Mth.lerp(warmth, startTopG, 22.0F));
        int bTop = Math.round(Mth.lerp(warmth, startTopB, 19.0F));
        int rBot = Math.round(Mth.lerp(warmth, startBotR, 38.0F));
        int gBot = Math.round(Mth.lerp(warmth, startBotG, 28.0F));
        int bBot = Math.round(Mth.lerp(warmth, startBotB, 23.0F));
        gui.fillGradient(0, 0, w, h, argb(1.0F, rTop, gTop, bTop), argb(1.0F, rBot, gBot, bBot));

        float emberAlpha = warmth * (dimmed ? 0.11F : 0.18F);
        if (emberAlpha > 0.005F) {
            VertexConsumer vc = gui.bufferSource().getBuffer(RenderType.gui());
            Matrix4f m = gui.pose().last().pose();
            float unit = Math.min(w, h);
            drawGuiRadialEllipse(vc, m, w * 0.5F, h * 0.56F, unit * 0.48F, unit * 0.34F,
                    122, 66, 36, emberAlpha, 0.0F, 28);
            gui.flush();
        }
    }

    private static void renderWakeBackdrop(GuiGraphics gui, int w, int h, float age, boolean dimmed) {
        float alpha = wakeAlpha(age, dimmed);
        if (alpha <= 0.002F) return;

        // Starts from the exact opaque warm charcoal of CROSSING tick 19 and unveils cleanly over 15 ticks.
        gui.fillGradient(0, 0, w, h, argb(alpha, 29, 22, 19), argb(alpha, 38, 28, 23));
        float emberAlpha = alpha * (dimmed ? 0.11F : 0.18F);
        if (emberAlpha > 0.005F) {
            VertexConsumer vc = gui.bufferSource().getBuffer(RenderType.gui());
            Matrix4f m = gui.pose().last().pose();
            float unit = Math.min(w, h);
            drawGuiRadialEllipse(vc, m, w * 0.5F, h * 0.56F, unit * 0.48F, unit * 0.34F,
                    122, 66, 36, emberAlpha, 0.0F, 28);
            gui.flush();
        }
    }

    // =========================================================================
    // World-Space & Atmospheric Layers (OUTSIDE only, layered over OmenRenderer)
    // =========================================================================

    /**
     * Client-only sky color whitening invoked from {@code OmenSkyColorMixin} during {@link Stage#OUTSIDE}
     * once the advancing light wave launches from Roa. Returns {@code sky} untouched when inactive.
     */
    public static Vec3 tintSkyColor(ClientLevel level, float partialTick, Vec3 sky) {
        if (!ShaderPacks.active() || level == null || level.dimension() != Level.OVERWORLD) {
            return sky;
        }
        TurningPointClient.Frame frame = TurningPointClient.frame(partialTick);
        if (frame == null || frame.cue() == null || frame.cue().stage() != Stage.OUTSIDE) {
            return sky;
        }
        float age = frame.age();
        if (age <= WAVE_START_TICK) {
            return sky;
        }
        float waveFrac = smoothstep(Mth.clamp((age - WAVE_START_TICK) / WAVE_TRAVEL_TICKS, 0.0F, 1.0F));
        float mix = waveFrac * (frame.dimmed() ? 0.78F : 0.90F);
        Vec3 target = frame.dimmed() ? new Vec3(0.72, 0.70, 0.78) : new Vec3(0.88, 0.86, 0.96);
        return sky.lerp(target, mix);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    private static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null || level.dimension() != Level.OVERWORLD) return;
        if (event.getCamera().getFluidInCamera() != FogType.NONE) return;

        TurningPointClient.Frame frame = TurningPointClient.frame((float) event.getPartialTick());
        if (frame == null || frame.cue() == null || frame.cue().stage() != Stage.OUTSIDE) return;

        float age = frame.age();
        if (age <= WAVE_START_TICK) return;

        float waveFrac = smoothstep(Mth.clamp((age - WAVE_START_TICK) / WAVE_TRAVEL_TICKS, 0.0F, 1.0F));
        float mix = waveFrac * (frame.dimmed() ? 0.78F : 0.90F);
        float targetR = frame.dimmed() ? 0.76F : 0.94F;
        float targetG = frame.dimmed() ? 0.74F : 0.95F;
        float targetB = frame.dimmed() ? 0.72F : 0.98F;

        event.setRed(Mth.lerp(mix, event.getRed(), targetR));
        event.setGreen(Mth.lerp(mix, event.getGreen(), targetG));
        event.setBlue(Mth.lerp(mix, event.getBlue(), targetB));
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_SKY
                && stage != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (ShaderPacks.shadowPass()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null || level.dimension() != Level.OVERWORLD) return;
        if (event.getCamera().getFluidInCamera() != FogType.NONE) return;

        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        TurningPointClient.Frame frame = TurningPointClient.frame(partial);
        if (frame == null || frame.cue() == null || frame.cue().stage() != Stage.OUTSIDE) return;

        TurningPointPayload cue = frame.cue();
        float age = Math.max(0.0F, frame.age());
        boolean dimmed = frame.dimmed();

        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
            renderSkySingularityAndWash(client, event, cue, age, dimmed);
        } else {
            renderWorldEffects(client, level, event, cue, age, dimmed);
        }
    }

    /**
     * Draws the dark-rimmed overhead bright core, converging filaments, core rupture burst, and advancing upper-sky
     * whitening wash on top of {@code TurningPointOmenRenderer}'s violet-brown sky dome.
     */
    private static void renderSkySingularityAndWash(
            Minecraft client, RenderLevelStageEvent event, TurningPointPayload cue, float age, boolean dimmed) {
        float[] dir = horizontalDir(cue.centre(), cue.focus());
        float dirX = dir[0];
        float dirZ = dir[1];
        float dimScale = dimmed ? 0.58F : 1.0F;

        float cosElev = Mth.cos(SKY_CORE_ELEV_RAD);
        float sinElev = Mth.sin(SKY_CORE_ELEV_RAD);
        Vector3f forward = new Vector3f(dirX * cosElev, sinElev, dirZ * cosElev).normalize();
        Vector3f right = new Vector3f(-dirZ, 0.0F, dirX).normalize();
        Vector3f up = new Vector3f(right).cross(forward).normalize();

        float escalate = smoothstep(Mth.clamp((age - CORE_ESCALATE_TICK) / (float) (RUPTURE_TICK - CORE_ESCALATE_TICK), 0.0F, 1.0F));
        float rupture = smoothstep(Mth.clamp((age - RUPTURE_TICK) / 33.0F, 0.0F, 1.0F));
        float waveWash = smoothstep(Mth.clamp((age - WAVE_START_TICK) / WAVE_TRAVEL_TICKS, 0.0F, 1.0F));

        float pulseFreq = Mth.lerp(escalate, 0.14F, 0.42F);
        float pulse = 0.5F + 0.5F * Mth.sin(age * pulseFreq);

        float rimRadius = Mth.lerp(escalate, 7.2F, 16.2F) + rupture * 7.8F;
        float coreRadius = Mth.lerp(escalate, 1.4F, 4.6F) * (0.90F + 0.18F * pulse) + rupture * 8.4F;
        float rimAlpha = Mth.clamp(Mth.lerp(escalate, 0.48F, 0.88F) * (1.0F - waveWash * 0.45F), 0.0F, 0.92F);
        float coreAlpha = Mth.clamp((Mth.lerp(escalate, 0.46F, 0.92F) + rupture * 0.25F) * dimScale, 0.0F, 1.0F);

        Matrix4f viewMat = new Matrix4f(event.getModelViewMatrix());
        // Always draw AFTER_SKY layers via EffectBuffers.immediate() so Iris never defers them over terrain.
        var buffers = EffectBuffers.immediate();
        RenderType skyTransType = EffectGlow.type(EffectTypes.SKY_TRANSLUCENT, null, false, false, EffectGlow.COVER_BOOST);
        RenderType skyGlowType = EffectGlow.type(EffectTypes.SKY_GLOW, null, false, true, dimmed ? 1.15F : 1.30F);

        // Pass 1: Translucent dark outer rim + advancing upper-sky wash from Roa side.
        VertexConsumer skyTrans = buffers.getBuffer(skyTransType);
        emitSkyDisc(skyTrans, viewMat, forward, right, up, SKY_CORE_RADIUS,
                rimRadius * 0.35F, rimRadius * 1.45F, 0.09F, 0.03F, 0.14F, rimAlpha, 0.0F, false);
        if (waveWash > 0.005F) {
            emitDirectionalSkyWash(skyTrans, viewMat, SKY_CORE_RADIUS - 1.5F, dirX, dirZ, waveWash, dimmed);
        }
        buffers.endBatch(skyTransType);

        // Pass 2: Additive incandescent core, converging filaments, and rupture rays.
        VertexConsumer skyGlow = buffers.getBuffer(skyGlowType);
        // Outer lavender-white halo
        emitSkyDisc(skyGlow, viewMat, forward, right, up, SKY_CORE_RADIUS - 0.5F,
                0.0F, coreRadius * 2.2F, 0.84F, 0.78F, 1.0F, coreAlpha * 0.58F, 0.0F, true);
        // Incandescent bright heart
        emitSkyDisc(skyGlow, viewMat, forward, right, up, SKY_CORE_RADIUS - 0.8F,
                0.0F, coreRadius, 1.0F, 0.98F, 1.0F, coreAlpha, 0.0F, true);

        // Converging radial veins during escalation & rupture
        if (escalate > 0.02F) {
            int filamentCount = 12;
            float spin = age * (0.012F + 0.018F * escalate);
            float outerR = rimRadius * (1.55F + 0.35F * rupture);
            float innerR = coreRadius * 0.55F;
            float filAlpha = escalate * (0.52F + 0.32F * rupture) * dimScale;
            for (int i = 0; i < filamentCount; i++) {
                float a = spin + Mth.TWO_PI * i / filamentCount;
                float halfW = (0.35F + 0.45F * rupture) * (0.8F + 0.25F * Mth.sin(age * 0.25F + i));
                emitSkyRay(skyGlow, viewMat, forward, right, up, SKY_CORE_RADIUS - 0.6F,
                        a, innerR, outerR, halfW, 0.92F, 0.88F, 1.0F, filAlpha);
            }
        }

        // Rupture star-burst rays and downward flare toward Roa horizon
        if (rupture > 0.01F) {
            float rayAlpha = rupture * (1.0F - waveWash * 0.35F) * 0.85F * dimScale;
            for (int i = 0; i < 16; i++) {
                float a = Mth.TWO_PI * i / 16.0F + 0.11F;
                float len = coreRadius * (2.4F + ((i & 1) == 0 ? 1.5F : 0.7F) * rupture);
                emitSkyRay(skyGlow, viewMat, forward, right, up, SKY_CORE_RADIUS - 0.9F,
                        a, coreRadius * 0.4F, len, 0.75F + 0.6F * rupture, 1.0F, 0.99F, 1.0F, rayAlpha);
            }
            // Downward sky breach linking the sky core to the Roa pillar
            emitSkyRay(skyGlow, viewMat, forward, right, up, SKY_CORE_RADIUS - 1.0F,
                    -Mth.HALF_PI, coreRadius * 0.3F, 42.0F * rupture, 2.2F + 3.2F * rupture,
                    1.0F, 0.98F, 1.0F, rupture * 0.82F * dimScale);
        }
        buffers.endBatch(skyGlowType);
    }

    /**
     * Draws depth-tested world-space effects: Arumanfi's diagonal gold ambush streak, exact tick-46 blade-clash
     * sparks, Arumanfi's gold retreat flash/streak, the vertical light pillar at {@code focus}, and the curved white
     * light wave sweeping from {@code focus} toward {@code centre}.
     */
    private static void renderWorldEffects(
            Minecraft client,
            ClientLevel level,
            RenderLevelStageEvent event,
            TurningPointPayload cue,
            float age,
            boolean dimmed) {
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        var buffers = ShaderPacks.active() ? EffectBuffers.immediate() : client.renderBuffers().bufferSource();
        float dimScale = dimmed ? 0.56F : 1.0F;

        float[] dirToFocus = horizontalDir(cue.centre(), cue.focus());
        float fxDir = dirToFocus[0];
        float fzDir = dirToFocus[1];

        pose.pushPose();
        try {
            // 1. Translucent pass: pillar outer sheath + curved white light wave body (depth-tested against hills).
            if (age >= RUPTURE_TICK) {
                RenderType worldTransType = EffectGlow.type(EffectTypes.WORLD_TRANSLUCENT, null, true, false, EffectGlow.COVER_BOOST);
                VertexConsumer trans = buffers.getBuffer(worldTransType);
                renderFocusPillarTranslucent(trans, pose, level, cam, cue, age, dimmed);
                if (age >= WAVE_START_TICK) {
                    renderLightWaveTranslucent(trans, pose, level, cam, cue, age, dimmed);
                }
                buffers.endBatch(worldTransType);
            }

            // 2. Additive glow pass: ambush streak, tick-46 clash sparks, retreat flash, pillar core, wave crest.
            boolean hasGlow = (age >= AMBUSH_START_TICK && age <= CLASH_TICK + CLASH_SPARK_DURATION)
                    || age >= RUPTURE_TICK;
            if (hasGlow) {
                RenderType worldGlowType = EffectGlow.type(EffectTypes.WORLD_GLOW, null, true, true, dimmed ? 1.15F : 1.30F);
                VertexConsumer glow = buffers.getBuffer(worldGlowType);
                if (age >= AMBUSH_START_TICK && age <= CLASH_TICK + 4.0F) {
                    renderGoldAmbushStreak(glow, pose, cam, cue, fxDir, fzDir, age, dimScale);
                }
                if (age >= CLASH_TICK && age <= CLASH_TICK + CLASH_SPARK_DURATION) {
                    renderClashSparks(glow, pose, cam, cue, age - CLASH_TICK, dimScale);
                }
                if (age >= RETREAT_START_TICK && age <= RETREAT_END_TICK) {
                    renderGoldRetreatStreak(glow, pose, cam, cue, fxDir, fzDir, age, dimScale);
                }
                if (age >= RUPTURE_TICK) {
                    renderFocusPillarGlow(glow, pose, level, cam, cue, age, dimScale);
                }
                if (age >= WAVE_START_TICK) {
                    renderLightWaveCrestGlow(glow, pose, level, cam, cue, age, dimScale);
                }
                buffers.endBatch(worldGlowType);
            }
        } finally {
            pose.popPose();
        }
    }

    private static void renderGoldAmbushStreak(
            VertexConsumer vc,
            PoseStack pose,
            Vec3 cam,
            TurningPointPayload cue,
            float fxDir,
            float fzDir,
            float age,
            float dimScale) {
        Vec3 target = clashPoint(cue);
        Vec3 origin = target.add(fxDir * 15.0, 23.0, fzDir * 15.0);

        float headP = Mth.clamp((age - AMBUSH_START_TICK) / (float) (CLASH_TICK - AMBUSH_START_TICK), 0.0F, 1.0F);
        // Accelerate swiftly into the clash point at exact tick 46.
        float headEase = headP * headP;
        float tailEase = Mth.clamp((age - (AMBUSH_START_TICK + 6.0F)) / (float) (CLASH_TICK - AMBUSH_START_TICK), 0.0F, 1.0F);
        tailEase = tailEase * tailEase;
        if (headEase <= tailEase + 0.005F) return;

        float fade = age > CLASH_TICK - 2.0F
                ? Mth.clamp(1.0F - (age - (CLASH_TICK - 2.0F)) / 6.0F, 0.0F, 1.0F)
                : 1.0F;
        Vec3 head = origin.lerp(target, headEase);
        Vec3 tail = origin.lerp(target, tailEase);

        Matrix4f m = pose.last().pose();
        // Sleek golden descent streak: softened peak so tick-46 steel blades remain readable through impact.
        emitWorldBeam(vc, m, cam, tail, head, 0.22F, 0.06F, 1.0F, 0.72F, 0.20F, 0.38F * fade * dimScale, 0.0F);
        emitWorldBeam(vc, m, cam, tail, head, 0.08F, 0.025F, 1.0F, 0.92F, 0.64F, 0.56F * fade * dimScale, 0.0F);
    }

    private static void renderClashSparks(
            VertexConsumer vc, PoseStack pose, Vec3 cam, TurningPointPayload cue, float dt, float dimScale) {
        Vec3 center = clashPoint(cue);
        Matrix4f m = pose.last().pose();

        // Sharp tapered star-glint right at tick 46: no flat white slab over the crossing blades.
        if (dt <= 6.0F) {
            float flash = (1.0F - dt / 6.0F);
            flash = flash * flash;
            float arm = (0.52F + dt * 0.18F);
            Vec3 toCam = cam.subtract(center);
            Vec3 right = toCam.lengthSqr() > 1.0E-4
                    ? new Vec3(-toCam.z, 0.0, toCam.x).normalize()
                    : new Vec3(1.0, 0.0, 0.0);
            Vec3 up = new Vec3(0.0, 1.0, 0.0);
            Vec3 diagA = right.add(up).normalize();
            Vec3 diagB = right.subtract(up).normalize();
            float primaryAlpha = 0.68F * flash * dimScale;
            float diagAlpha = 0.42F * flash * dimScale;
            emitWorldTaperedFlare(vc, m, cam, center, right, arm, 0.055F, 1.0F, 0.93F, 0.68F, primaryAlpha);
            emitWorldTaperedFlare(vc, m, cam, center, up, arm * 0.80F, 0.045F, 1.0F, 0.93F, 0.68F, primaryAlpha);
            emitWorldTaperedFlare(vc, m, cam, center, diagA, arm * 0.55F, 0.028F, 1.0F, 0.86F, 0.48F, diagAlpha);
            emitWorldTaperedFlare(vc, m, cam, center, diagB, arm * 0.55F, 0.028F, 1.0F, 0.86F, 0.48F, diagAlpha);
        }

        // Deterministic radial golden sparks with light gravity arc over 16 ticks.
        float life = 1.0F - Mth.clamp(dt / (float) CLASH_SPARK_DURATION, 0.0F, 1.0F);
        if (life <= 0.01F) return;

        long baseSeed = mixSeed(cue.session());
        for (int i = 0; i < CLASH_SPARK_COUNT; i++) {
            long h = mixLong(baseSeed ^ (i * 0x9E3779B97F4A7C15L));
            float az = ((h & 1023L) / 1024.0F) * Mth.TWO_PI;
            float el = (((h >>> 10) & 1023L) / 1024.0F - 0.35F) * 1.45F;
            float speed = 0.18F + (((h >>> 20) & 255L) / 255.0F) * 0.24F;

            double vx = Math.cos(az) * Math.cos(el) * speed;
            double vy = Math.sin(el) * speed + 0.07;
            double vz = Math.sin(az) * Math.cos(el) * speed;

            float tHead = dt;
            float tTail = Math.max(0.0F, dt - 2.2F);
            Vec3 head = center.add(vx * tHead, vy * tHead - 0.016 * tHead * tHead, vz * tHead);
            Vec3 tail = center.add(vx * tTail, vy * tTail - 0.016 * tTail * tTail, vz * tTail);

            float alpha = life * life * 0.78F * dimScale;
            emitWorldBeam(vc, m, cam, tail, head, 0.032F, 0.010F, 1.0F, 0.86F, 0.42F, alpha, alpha * 0.15F);
        }
    }

    private static void renderGoldRetreatStreak(
            VertexConsumer vc,
            PoseStack pose,
            Vec3 cam,
            TurningPointPayload cue,
            float fxDir,
            float fzDir,
            float age,
            float dimScale) {
        BlockPos perf = cue.performer();
        Vec3 start = new Vec3(perf.getX() + 0.5, perf.getY() + 1.15, perf.getZ() + 0.5);
        // Streak upward and diagonally away from the Roa pillar.
        Vec3 escapeDir = new Vec3(-fxDir * 0.55 - fzDir * 0.35, 1.15, -fzDir * 0.55 + fxDir * 0.35).normalize();

        float dt = age - RETREAT_START_TICK;
        float span = RETREAT_END_TICK - RETREAT_START_TICK;
        float p = Mth.clamp(dt / span, 0.0F, 1.0F);
        Matrix4f m = pose.last().pose();

        // Brief tapered burst as Arumanfi turns into gold light (ticks 496..504).
        if (dt <= 8.0F) {
            float bloom = Mth.sin(Mth.clamp(dt / 8.0F, 0.0F, 1.0F) * Mth.PI);
            float arm = 0.55F + bloom * 0.95F;
            Vec3 upDir = new Vec3(0.0, 1.0, 0.0);
            Vec3 sideDir = new Vec3(-fzDir, 0.0, fxDir).normalize();
            emitWorldTaperedFlare(vc, m, cam, start, upDir, arm, 0.11F, 1.0F, 0.86F, 0.40F, 0.58F * bloom * dimScale);
            emitWorldTaperedFlare(vc, m, cam, start, sideDir, arm * 0.72F, 0.08F, 1.0F, 0.92F, 0.62F, 0.50F * bloom * dimScale);
        }

        // Fast ascending golden lance leaving the scene before tick 526.
        float headDist = (p * p) * 42.0F;
        float tailDist = Math.max(0.0F, headDist - 12.0F * (1.0F - p * 0.5F));
        float alpha = (1.0F - p) * 0.72F * dimScale;
        if (headDist > tailDist + 0.1F && alpha > 0.01F) {
            Vec3 tail = start.add(escapeDir.scale(tailDist));
            Vec3 head = start.add(escapeDir.scale(headDist));
            emitWorldBeam(vc, m, cam, tail, head, 0.22F, 0.07F, 1.0F, 0.76F, 0.22F, alpha * 0.60F, 0.0F);
            emitWorldBeam(vc, m, cam, tail, head, 0.08F, 0.03F, 1.0F, 0.94F, 0.70F, alpha, 0.0F);
        }
    }

    private static void renderFocusPillarTranslucent(
            VertexConsumer vc,
            PoseStack pose,
            ClientLevel level,
            Vec3 cam,
            TurningPointPayload cue,
            float age,
            boolean dimmed) {
        float dt = age - RUPTURE_TICK;
        float dropP = smoothstep(Mth.clamp(dt / 12.0F, 0.0F, 1.0F));
        float widenP = smoothstep(Mth.clamp((dt - 8.0F) / 56.0F, 0.0F, 1.0F));

        BlockPos focus = cue.focus();
        double baseY = safeSurfaceY(level, focus.getX(), focus.getZ(), focus.getY()) - 6.0;
        double topY = baseY + 185.0;
        double currentBotY = Mth.lerp(dropP, topY - 12.0, baseY);

        float radius = Mth.lerp(widenP, 3.8F, 13.5F);
        float alpha = Mth.clamp(0.42F + 0.28F * widenP, 0.0F, 0.70F) * (dimmed ? 0.68F : 1.0F);
        float cR = dimmed ? 0.80F : 0.94F;
        float cG = dimmed ? 0.79F : 0.95F;
        float cB = dimmed ? 0.80F : 1.00F;

        emitCylinderShell(vc, pose.last().pose(), cam,
                focus.getX() + 0.5, focus.getZ() + 0.5, currentBotY, topY,
                radius, radius * 1.12F, cR, cG, cB, alpha, alpha * 0.35F, false);
    }

    private static void renderFocusPillarGlow(
            VertexConsumer vc,
            PoseStack pose,
            ClientLevel level,
            Vec3 cam,
            TurningPointPayload cue,
            float age,
            float dimScale) {
        float dt = age - RUPTURE_TICK;
        float dropP = smoothstep(Mth.clamp(dt / 12.0F, 0.0F, 1.0F));
        float widenP = smoothstep(Mth.clamp((dt - 8.0F) / 56.0F, 0.0F, 1.0F));

        BlockPos focus = cue.focus();
        double surfY = safeSurfaceY(level, focus.getX(), focus.getZ(), focus.getY());
        double baseY = surfY - 6.0;
        double topY = baseY + 185.0;
        double currentBotY = Mth.lerp(dropP, topY - 12.0, baseY);

        float coreRadius = Mth.lerp(widenP, 1.8F, 6.8F);
        float alpha = (0.78F + 0.18F * widenP) * dimScale;

        Matrix4f m = pose.last().pose();
        emitCylinderShell(vc, m, cam,
                focus.getX() + 0.5, focus.getZ() + 0.5, currentBotY, topY,
                coreRadius, coreRadius * 1.05F, 1.0F, 0.99F, 1.0F, alpha, alpha * 0.55F, true);

        // Ground impact shock ring around focus once the beam hits (ticks 504..544).
        if (dt >= 11.0F && dt <= 51.0F) {
            float rp = (dt - 11.0F) / 40.0F;
            float ringR = 5.0F + rp * 34.0F;
            float ringAlpha = (1.0F - rp) * (1.0F - rp) * 0.65F * dimScale;
            emitWorldGroundRing(vc, m, cam, focus.getX() + 0.5, surfY + 0.45, focus.getZ() + 0.5,
                    Math.max(1.0F, ringR - 2.6F), ringR, 0.96F, 0.96F, 1.0F, ringAlpha);
        }
    }

    private static void renderLightWaveTranslucent(
            VertexConsumer vc,
            PoseStack pose,
            ClientLevel level,
            Vec3 cam,
            TurningPointPayload cue,
            float age,
            boolean dimmed) {
        WaveFrame wf = computeWaveFrame(level, cue, age);
        if (wf == null) return;

        float bodyAlpha = Mth.clamp(0.48F + 0.34F * wf.progress, 0.0F, 0.82F) * (dimmed ? 0.72F : 1.0F);
        float cR = dimmed ? 0.80F : 0.95F;
        float cG = dimmed ? 0.79F : 0.96F;
        float cB = dimmed ? 0.78F : 1.00F;

        emitCurvedWaveWall(vc, pose.last().pose(), cam, wf, 0.0F, wf.height, cR, cG, cB, bodyAlpha, 0.0F, false);
    }

    private static void renderLightWaveCrestGlow(
            VertexConsumer vc,
            PoseStack pose,
            ClientLevel level,
            Vec3 cam,
            TurningPointPayload cue,
            float age,
            float dimScale) {
        WaveFrame wf = computeWaveFrame(level, cue, age);
        if (wf == null) return;

        Matrix4f m = pose.last().pose();
        float crestAlpha = (0.62F + 0.28F * wf.progress) * dimScale;
        // Bright leading edge hugging the terrain and arching forward at the upper crest.
        emitCurvedWaveWall(vc, m, cam, wf, 0.65F, wf.height * 0.78F, 1.0F, 0.99F, 1.0F, crestAlpha, 0.0F, true);
        // Low mist lip skimming ahead of the main wall.
        emitCurvedWaveWall(vc, m, cam, wf, 2.2F, wf.height * 0.24F, 0.95F, 0.96F, 1.0F, crestAlpha * 0.55F, 0.0F, true);
    }

    private record WaveFrame(
            double focusX,
            double focusZ,
            float tx,
            float tz,
            float rx,
            float rz,
            double radius,
            double baseY,
            float height,
            float halfAngleRad,
            float progress) {}

    private static @Nullable WaveFrame computeWaveFrame(ClientLevel level, TurningPointPayload cue, float age) {
        float w = Mth.clamp((age - WAVE_START_TICK) / WAVE_TRAVEL_TICKS, 0.0F, 1.18F);
        if (w <= 0.001F) return null;

        double fx = cue.focus().getX() + 0.5;
        double fz = cue.focus().getZ() + 0.5;
        double cx = cue.centre().getX() + 0.5;
        double cz = cue.centre().getZ() + 0.5;
        double dx = cx - fx;
        double dz = cz - fz;
        double dist = Math.hypot(dx, dz);
        if (dist < 1.0) return null;

        float tx = (float) (dx / dist);
        float tz = (float) (dz / dist);
        float rx = -tz;
        float rz = tx;

        // Smooth accelerating tsunami expansion from focus toward centre (sweeps over centre at WAVE_ARRIVAL_TICK).
        double travelFrac = waveReach(w);
        double radius = Math.max(4.0, dist * travelFrac);

        // Sample ground safely at the advancing centerline only if that chunk is already loaded (zero chunk loading).
        double frontX = fx + tx * Math.min(radius, dist);
        double frontZ = fz + tz * Math.min(radius, dist);
        double fallbackY = Mth.lerp(Mth.clamp((float) travelFrac, 0.0F, 1.0F), cue.focus().getY(), cue.centre().getY());
        double baseY = safeSurfaceY(level, Mth.floor(frontX), Mth.floor(frontZ), fallbackY) - 10.0;

        float height = Mth.lerp(Mth.clamp(w, 0.0F, 1.0F), 44.0F, 76.0F);
        float halfAngle = Mth.lerp(Mth.clamp(w, 0.0F, 1.0F), 0.72F, 1.05F);
        return new WaveFrame(fx, fz, tx, tz, rx, rz, radius, baseY, height, halfAngle, Mth.clamp(w, 0.0F, 1.0F));
    }

    private static void emitCurvedWaveWall(
            VertexConsumer vc,
            Matrix4f m,
            Vec3 cam,
            WaveFrame wf,
            float radialLead,
            float wallHeight,
            float r,
            float g,
            float b,
            float baseAlpha,
            float topAlpha,
            boolean additive) {
        double rBase = wf.radius + radialLead;
        double rTop = rBase + wallHeight * 0.14; // Forward-arching tsunami crest
        double y0 = wf.baseY;
        double y1 = wf.baseY + wallHeight;

        for (int i = 0; i < WAVE_ARC_SEGMENTS; i++) {
            float f0 = (float) i / WAVE_ARC_SEGMENTS;
            float f1 = (float) (i + 1) / WAVE_ARC_SEGMENTS;
            float a0 = Mth.lerp(f0, -wf.halfAngleRad, wf.halfAngleRad);
            float a1 = Mth.lerp(f1, -wf.halfAngleRad, wf.halfAngleRad);

            // Soft lateral edge falloff so the wave fades naturally into the horizon on both sides.
            float edge0 = Mth.sin(f0 * Mth.PI);
            float edge1 = Mth.sin(f1 * Mth.PI);
            float ab0 = baseAlpha * edge0;
            float ab1 = baseAlpha * edge1;
            float at0 = topAlpha * edge0;
            float at1 = topAlpha * edge1;

            float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
            float c1 = Mth.cos(a1), s1 = Mth.sin(a1);
            float d0x = wf.tx * c0 + wf.rx * s0;
            float d0z = wf.tz * c0 + wf.rz * s0;
            float d1x = wf.tx * c1 + wf.rx * s1;
            float d1z = wf.tz * c1 + wf.rz * s1;

            float x0b = (float) (wf.focusX + d0x * rBase - cam.x);
            float z0b = (float) (wf.focusZ + d0z * rBase - cam.z);
            float x1b = (float) (wf.focusX + d1x * rBase - cam.x);
            float z1b = (float) (wf.focusZ + d1z * rBase - cam.z);

            float x0t = (float) (wf.focusX + d0x * rTop - cam.x);
            float z0t = (float) (wf.focusZ + d0z * rTop - cam.z);
            float x1t = (float) (wf.focusX + d1x * rTop - cam.x);
            float z1t = (float) (wf.focusZ + d1z * rTop - cam.z);

            float fy0 = (float) (y0 - cam.y);
            float fy1 = (float) (y1 - cam.y);

            putVertex(vc, m, x0b, fy0, z0b, r, g, b, ab0, additive);
            putVertex(vc, m, x1b, fy0, z1b, r, g, b, ab1, additive);
            putVertex(vc, m, x1t, fy1, z1t, r, g, b, at1, additive);
            putVertex(vc, m, x0t, fy1, z0t, r, g, b, at0, additive);
        }
    }

    // =========================================================================
    // Low-Level Geometry Emitters (Sky, World, GUI)
    // =========================================================================

    private static void emitSkyDisc(
            VertexConsumer vc,
            Matrix4f m,
            Vector3f forward,
            Vector3f right,
            Vector3f up,
            float dist,
            float innerR,
            float outerR,
            float r,
            float g,
            float b,
            float innerA,
            float outerA,
            boolean additive) {
        float cx = forward.x * dist;
        float cy = forward.y * dist;
        float cz = forward.z * dist;

        for (int i = 0; i < RADIAL_SEGMENTS; i++) {
            float a0 = Mth.TWO_PI * i / RADIAL_SEGMENTS;
            float a1 = Mth.TWO_PI * (i + 1) / RADIAL_SEGMENTS;
            float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
            float c1 = Mth.cos(a1), s1 = Mth.sin(a1);

            float ox0 = right.x * c0 + up.x * s0;
            float oy0 = right.y * c0 + up.y * s0;
            float oz0 = right.z * c0 + up.z * s0;

            float ox1 = right.x * c1 + up.x * s1;
            float oy1 = right.y * c1 + up.y * s1;
            float oz1 = right.z * c1 + up.z * s1;

            putVertex(vc, m, cx + ox0 * innerR, cy + oy0 * innerR, cz + oz0 * innerR, r, g, b, innerA, additive);
            putVertex(vc, m, cx + ox0 * outerR, cy + oy0 * outerR, cz + oz0 * outerR, r, g, b, outerA, additive);
            putVertex(vc, m, cx + ox1 * outerR, cy + oy1 * outerR, cz + oz1 * outerR, r, g, b, outerA, additive);
            putVertex(vc, m, cx + ox1 * innerR, cy + oy1 * innerR, cz + oz1 * innerR, r, g, b, innerA, additive);
        }
    }

    private static void emitSkyRay(
            VertexConsumer vc,
            Matrix4f m,
            Vector3f forward,
            Vector3f right,
            Vector3f up,
            float dist,
            float angle,
            float innerR,
            float outerR,
            float halfW,
            float r,
            float g,
            float b,
            float alpha) {
        float c = Mth.cos(angle), s = Mth.sin(angle);
        float dx = right.x * c + up.x * s;
        float dy = right.y * c + up.y * s;
        float dz = right.z * c + up.z * s;

        float px = (-right.x * s + up.x * c) * halfW;
        float py = (-right.y * s + up.y * c) * halfW;
        float pz = (-right.z * s + up.z * c) * halfW;

        float cx = forward.x * dist;
        float cy = forward.y * dist;
        float cz = forward.z * dist;

        float ix = cx + dx * innerR;
        float iy = cy + dy * innerR;
        float iz = cz + dz * innerR;
        float ox = cx + dx * outerR;
        float oy = cy + dy * outerR;
        float oz = cz + dz * outerR;

        putVertex(vc, m, ix - px, iy - py, iz - pz, r, g, b, alpha, true);
        putVertex(vc, m, ix + px, iy + py, iz + pz, r, g, b, alpha, true);
        putVertex(vc, m, ox + px * 0.25F, oy + py * 0.25F, oz + pz * 0.25F, r, g, b, 0.0F, true);
        putVertex(vc, m, ox - px * 0.25F, oy - py * 0.25F, oz - pz * 0.25F, r, g, b, 0.0F, true);
    }

    private static void emitDirectionalSkyWash(
            VertexConsumer vc, Matrix4f m, float radius, float dirX, float dirZ, float wash, boolean dimmed) {
        float cR = dimmed ? 0.78F : 0.94F;
        float cG = dimmed ? 0.77F : 0.95F;
        float cB = dimmed ? 0.76F : 1.00F;
        float maxAlpha = (dimmed ? 0.62F : 0.84F) * wash;
        float frontDot = Mth.lerp(wash, 0.95F, -1.15F);

        int rings = 10;
        int segs = 32;
        for (int rIdx = 0; rIdx < rings; rIdx++) {
            float e0 = Mth.lerp((float) rIdx / rings, -0.02F, Mth.HALF_PI);
            float e1 = Mth.lerp((float) (rIdx + 1) / rings, -0.02F, Mth.HALF_PI);
            float y0 = Mth.sin(e0), c0 = Mth.cos(e0);
            float y1 = Mth.sin(e1), c1 = Mth.cos(e1);
            float hMask0 = smoothstep(Mth.clamp((y0 + 0.02F) / 0.22F, 0.0F, 1.0F));
            float hMask1 = smoothstep(Mth.clamp((y1 + 0.02F) / 0.22F, 0.0F, 1.0F));

            for (int s = 0; s < segs; s++) {
                float a0 = Mth.TWO_PI * s / segs;
                float a1 = Mth.TWO_PI * (s + 1) / segs;
                float x00 = c0 * Mth.cos(a0), z00 = c0 * Mth.sin(a0);
                float x10 = c0 * Mth.cos(a1), z10 = c0 * Mth.sin(a1);
                float x11 = c1 * Mth.cos(a1), z11 = c1 * Mth.sin(a1);
                float x01 = c1 * Mth.cos(a0), z01 = c1 * Mth.sin(a0);

                float al00 = maxAlpha * hMask0 * skyWashFactor(x00, y0, z00, dirX, dirZ, frontDot);
                float al10 = maxAlpha * hMask0 * skyWashFactor(x10, y0, z10, dirX, dirZ, frontDot);
                float al11 = maxAlpha * hMask1 * skyWashFactor(x11, y1, z11, dirX, dirZ, frontDot);
                float al01 = maxAlpha * hMask1 * skyWashFactor(x01, y1, z01, dirX, dirZ, frontDot);
                if (al00 <= 0.002F && al10 <= 0.002F && al11 <= 0.002F && al01 <= 0.002F) continue;

                putVertex(vc, m, x00 * radius, y0 * radius, z00 * radius, cR, cG, cB, al00, false);
                putVertex(vc, m, x10 * radius, y0 * radius, z10 * radius, cR, cG, cB, al10, false);
                putVertex(vc, m, x11 * radius, y1 * radius, z11 * radius, cR, cG, cB, al11, false);
                putVertex(vc, m, x01 * radius, y1 * radius, z01 * radius, cR, cG, cB, al01, false);
            }
        }
    }

    private static float skyWashFactor(float nx, float ny, float nz, float dirX, float dirZ, float frontDot) {
        float alignment = nx * dirX + nz * dirZ + ny * 0.22F;
        return smoothstep(Mth.clamp((alignment - frontDot) / 0.55F, 0.0F, 1.0F));
    }

    private static void emitWorldTaperedFlare(
            VertexConsumer vc,
            Matrix4f m,
            Vec3 cam,
            Vec3 center,
            Vec3 unitDir,
            float armLen,
            float halfWidthCenter,
            float r,
            float g,
            float bl,
            float centerAlpha) {
        if (armLen <= 1.0E-4F || centerAlpha <= 0.002F) return;
        Vec3 tipPos = center.add(unitDir.scale(armLen));
        Vec3 tipNeg = center.subtract(unitDir.scale(armLen));
        emitWorldBeam(vc, m, cam, tipPos, center, halfWidthCenter, 0.006F, r, g, bl, centerAlpha, 0.0F);
        emitWorldBeam(vc, m, cam, tipNeg, center, halfWidthCenter, 0.006F, r, g, bl, centerAlpha, 0.0F);
    }

    private static void emitWorldBeam(
            VertexConsumer vc,
            Matrix4f m,
            Vec3 cam,
            Vec3 a,
            Vec3 b,
            float halfWidthHead,
            float halfWidthTail,
            float r,
            float g,
            float bl,
            float alphaHead,
            float alphaTail) {
        Vec3 axis = b.subtract(a);
        if (axis.lengthSqr() < 1.0E-6) return;
        Vec3 mid = a.add(b).scale(0.5);
        Vec3 toCam = cam.subtract(mid);
        Vec3 side = axis.cross(toCam);
        if (side.lengthSqr() < 1.0E-6) {
            side = new Vec3(0.0, 1.0, 0.0).cross(axis);
            if (side.lengthSqr() < 1.0E-6) side = new Vec3(1.0, 0.0, 0.0);
        }
        side = side.normalize();

        Vec3 sTail = side.scale(halfWidthTail);
        Vec3 sHead = side.scale(halfWidthHead);

        float ax = (float) (a.x - cam.x), ay = (float) (a.y - cam.y), az = (float) (a.z - cam.z);
        float bx = (float) (b.x - cam.x), by = (float) (b.y - cam.y), bz = (float) (b.z - cam.z);

        putVertex(vc, m, ax - (float) sTail.x, ay - (float) sTail.y, az - (float) sTail.z, r, g, bl, alphaTail, true);
        putVertex(vc, m, ax + (float) sTail.x, ay + (float) sTail.y, az + (float) sTail.z, r, g, bl, alphaTail, true);
        putVertex(vc, m, bx + (float) sHead.x, by + (float) sHead.y, bz + (float) sHead.z, r, g, bl, alphaHead, true);
        putVertex(vc, m, bx - (float) sHead.x, by - (float) sHead.y, bz - (float) sHead.z, r, g, bl, alphaHead, true);
    }

    private static void emitCylinderShell(
            VertexConsumer vc,
            Matrix4f m,
            Vec3 cam,
            double cx,
            double cz,
            double y0,
            double y1,
            float rBot,
            float rTop,
            float r,
            float g,
            float b,
            float aBot,
            float aTop,
            boolean additive) {
        float fy0 = (float) (y0 - cam.y);
        float fy1 = (float) (y1 - cam.y);
        for (int i = 0; i < PILLAR_SEGMENTS; i++) {
            float ang0 = Mth.TWO_PI * i / PILLAR_SEGMENTS;
            float ang1 = Mth.TWO_PI * (i + 1) / PILLAR_SEGMENTS;
            float c0 = Mth.cos(ang0), s0 = Mth.sin(ang0);
            float c1 = Mth.cos(ang1), s1 = Mth.sin(ang1);

            float x0b = (float) (cx + c0 * rBot - cam.x);
            float z0b = (float) (cz + s0 * rBot - cam.z);
            float x1b = (float) (cx + c1 * rBot - cam.x);
            float z1b = (float) (cz + s1 * rBot - cam.z);

            float x0t = (float) (cx + c0 * rTop - cam.x);
            float z0t = (float) (cz + s0 * rTop - cam.z);
            float x1t = (float) (cx + c1 * rTop - cam.x);
            float z1t = (float) (cz + s1 * rTop - cam.z);

            putVertex(vc, m, x0b, fy0, z0b, r, g, b, aBot, additive);
            putVertex(vc, m, x1b, fy0, z1b, r, g, b, aBot, additive);
            putVertex(vc, m, x1t, fy1, z1t, r, g, b, aTop, additive);
            putVertex(vc, m, x0t, fy1, z0t, r, g, b, aTop, additive);
        }
    }

    private static void emitWorldGroundRing(
            VertexConsumer vc,
            Matrix4f m,
            Vec3 cam,
            double cx,
            double y,
            double cz,
            float innerR,
            float outerR,
            float r,
            float g,
            float b,
            float alpha) {
        float fy = (float) (y - cam.y);
        for (int i = 0; i < RADIAL_SEGMENTS; i++) {
            float a0 = Mth.TWO_PI * i / RADIAL_SEGMENTS;
            float a1 = Mth.TWO_PI * (i + 1) / RADIAL_SEGMENTS;
            float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
            float c1 = Mth.cos(a1), s1 = Mth.sin(a1);

            putVertex(vc, m, (float) (cx + c0 * innerR - cam.x), fy, (float) (cz + s0 * innerR - cam.z), r, g, b, 0.0F, true);
            putVertex(vc, m, (float) (cx + c0 * outerR - cam.x), fy, (float) (cz + s0 * outerR - cam.z), r, g, b, alpha, true);
            putVertex(vc, m, (float) (cx + c1 * outerR - cam.x), fy, (float) (cz + s1 * outerR - cam.z), r, g, b, alpha, true);
            putVertex(vc, m, (float) (cx + c1 * innerR - cam.x), fy, (float) (cz + s1 * innerR - cam.z), r, g, b, 0.0F, true);
        }
    }

    private static void drawGuiRadialEllipse(
            VertexConsumer vc,
            Matrix4f m,
            float cx,
            float cy,
            float rx,
            float ry,
            int r,
            int g,
            int b,
            float centerA,
            float edgeA,
            int segments) {
        int cCenter = argb(centerA, r, g, b);
        int cEdge = argb(edgeA, r, g, b);
        for (int i = 0; i < segments; i++) {
            float a0 = Mth.TWO_PI * i / segments;
            float a1 = Mth.TWO_PI * (i + 1) / segments;
            float x0 = cx + Mth.cos(a0) * rx;
            float y0 = cy + Mth.sin(a0) * ry;
            float x1 = cx + Mth.cos(a1) * rx;
            float y1 = cy + Mth.sin(a1) * ry;
            // Screen-Y-down winding matching GuiGraphics.fillGradient.
            vc.addVertex(m, cx, cy, 0.0F).setColor(cCenter);
            vc.addVertex(m, x1, y1, 0.0F).setColor(cEdge);
            vc.addVertex(m, x0, y0, 0.0F).setColor(cEdge);
            vc.addVertex(m, cx, cy, 0.0F).setColor(cCenter);
        }
    }

    // =========================================================================
    // Helpers & RenderTypes
    // =========================================================================

    private static float[] horizontalDir(BlockPos from, BlockPos to) {
        double dx = (to.getX() + 0.5) - (from.getX() + 0.5);
        double dz = (to.getZ() + 0.5) - (from.getZ() + 0.5);
        double len = Math.hypot(dx, dz);
        if (len < 1.0E-4) return new float[] {0.0F, 1.0F};
        return new float[] {(float) (dx / len), (float) (dz / len)};
    }

    /** Reads surface Y strictly from already-loaded chunks; never loads or generates chunks. */
    private static double safeSurfaceY(ClientLevel level, int x, int z, double fallbackY) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
            return fallbackY;
        }
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return top > level.getMinBuildHeight() ? top : fallbackY;
    }

    private static void putVertex(
            VertexConsumer vc, Matrix4f m, float x, float y, float z,
            float r, float g, float b, float a, boolean additive) {
        float cr = Mth.clamp(r, 0.0F, 1.0F);
        float cg = Mth.clamp(g, 0.0F, 1.0F);
        float cb = Mth.clamp(b, 0.0F, 1.0F);
        float ca = Mth.clamp(a, 0.0F, 1.0F);
        if (additive) {
            EffectGlow.glow(vc, m, x, y, z, cr, cg, cb, ca, 0.5F, 0.5F);
        } else {
            EffectGlow.vertex(vc, m, x, y, z, cr, cg, cb, ca, 0.5F, 0.5F);
        }
    }

    private static int argb(float alpha, int r, int g, int b) {
        int ia = Mth.clamp(Math.round(alpha * 255.0F), 0, 255);
        return (ia << 24) | (Mth.clamp(r, 0, 255) << 16) | (Mth.clamp(g, 0, 255) << 8) | Mth.clamp(b, 0, 255);
    }

    private static float smoothstep(float x) {
        float t = Mth.clamp(x, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private static long mixSeed(UUID id) {
        return mixLong(id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 19));
    }

    private static long mixLong(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static final class EffectTypes extends RenderType {
        static final RenderType SKY_TRANSLUCENT = make("sky_translucent", false, false);
        static final RenderType SKY_GLOW = make("sky_glow", false, true);
        static final RenderType WORLD_TRANSLUCENT = make("world_translucent", true, false);
        static final RenderType WORLD_GLOW = make("world_glow", true, true);

        private static RenderType make(String suffix, boolean depthTest, boolean glow) {
            return create(
                    JoblessReincarnation.MOD_ID + "_turning_point_fx_" + suffix,
                    DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,
                    2048,
                    false,
                    !glow,
                    CompositeState.builder()
                            .setShaderState(POSITION_COLOR_SHADER)
                            .setTransparencyState(glow ? LIGHTNING_TRANSPARENCY : TRANSLUCENT_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setDepthTestState(depthTest ? LEQUAL_DEPTH_TEST : NO_DEPTH_TEST)
                            .setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }

        private EffectTypes() {
            super("", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 0, false, false, () -> {}, () -> {});
        }
    }
}
