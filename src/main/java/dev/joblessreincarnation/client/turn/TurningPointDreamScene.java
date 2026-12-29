package dev.joblessreincarnation.client.turn;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

/**
 * Pure GUI-layer real-time 3D renderer for the Turning Point 1 white-void dream sequence.
 *
 * <p>Implements the shared R1 rigid-bone skeleton/animation contract
 * ({@code assets/jobless_reincarnation/dream/turn_dream.json} and {@code dream/turn_dream.animation.json}) and the
 * 5-shot shared camera/lighting specification ({@code dream_camera_spec.json}). Renders strictly in the GUI pass
 * using a {@code POSITION_COLOR} depth pass and {@code GL_EQUAL} composite to hide overlapping limbs.
 * Ground ripples, horizon mist, hover shadow and floating motes share the same camera.
 */
public final class TurningPointDreamScene {
    public static final ResourceLocation MODEL_LOCATION =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dream/turn_dream.json");
    public static final ResourceLocation ANIMATION_LOCATION =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dream/turn_dream.animation.json");

    public static final int DEFAULT_DURATION = 420;
    public static final float FOV_Y_DEG = 34.0F;
    private static final float NEAR_PLANE = 1.0F;
    private static final float FAR_PLANE = 400.0F;
    private static final float TRANSITION_TICKS = 14.0F;
    private static final float FADE_IN_TICKS = 20.0F;
    private static final float FADE_OUT_TICKS = 24.0F;
    private static final float FLOAT_PERIOD_TICKS = 80.0F;
    private static final float GROUND_Y = -2.0F;
    private static final float RIPPLE_BURST_TICK = 207.0F;
    private static final float RIPPLE_BURST_DURATION = 56.0F;
    private static final int MAX_BONES = 512;
    // Limit resource-pack overrides before allocating geometry and before submitting triangles every frame.
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_VERTICES = 65536, MAX_TRIANGLES = 131072, MAX_KEYS = 32768;
    private static final float QUAT_EPS_SQ = 1.0E-6F;

    private static final int[] SCRIPT_CUTS = deriveScriptCuts();

    // Symmetric overhead-front key light (x = 0) so the shallow brow/nose relief casts symmetric shading.
    private static final Vector3f KEY_LIGHT = new Vector3f(0.0F, 0.78F, 0.62F).normalize();

    private static @Nullable DreamAsset cachedAsset;
    private static boolean assetAttempted;

    // Live playback continuity state (reset on session change, logout, level unload, or stage exit).
    private static @Nullable UUID activeSession;
    private static float lastAge = -1.0F;
    private static int lastShot = -1;
    private static float floatClock = 0.0F;
    private static long lastNanos = 0L;
    private static float blendElapsed = TRANSITION_TICKS;
    private static @Nullable CameraFrame blendFromCam;
    private static float @Nullable [] blendFromPose;
    private static @Nullable CameraFrame lastAppliedCam;
    private static float @Nullable [] lastAppliedPose;

    /** Pure immutable 3D camera frame shared with offline previews. */
    public record CameraFrame(
            float eyeX, float eyeY, float eyeZ,
            float targetX, float targetY, float targetZ,
            float fovDeg) {
        public static CameraFrame lerp(CameraFrame a, CameraFrame b, float t) {
            return new CameraFrame(
                    Mth.lerp(t, a.eyeX, b.eyeX),
                    Mth.lerp(t, a.eyeY, b.eyeY),
                    Mth.lerp(t, a.eyeZ, b.eyeZ),
                    Mth.lerp(t, a.targetX, b.targetX),
                    Mth.lerp(t, a.targetY, b.targetY),
                    Mth.lerp(t, a.targetZ, b.targetZ),
                    Mth.lerp(t, a.fovDeg, b.fovDeg));
        }
    }

    /** Clears transient transition state when leaving {@code Stage.DREAM} or disconnecting. */
    public static void resetState() {
        activeSession = null;
        lastAge = -1.0F;
        lastShot = -1;
        floatClock = 0.0F;
        lastNanos = 0L;
        blendElapsed = TRANSITION_TICKS;
        blendFromCam = null;
        blendFromPose = null;
        lastAppliedCam = null;
        lastAppliedPose = null;
    }

    static void invalidateAsset() {
        cachedAsset = null;
        assetAttempted = false;
    }

    /** Derives the dream beat schedule directly from {@link TurningPointScript} (single source of truth). */
    static int[] deriveScriptCuts() {
        int[] cuts = new int[6];
        for (int i = 0; i < cuts.length - 1; i++) cuts[i] = TurningPointScript.dreamStart(i);
        cuts[cuts.length - 1] = TurningPointScript.duration(Stage.DREAM);
        return cuts;
    }

    /** Pure shot index [0..count-1] for the given tick under the provided beat cuts. */
    public static int shotIndex(float tick, int[] cuts) {
        int count = Math.max(1, cuts.length - 1);
        for (int i = 0; i < count; i++) {
            if (tick >= cuts[i] && tick < cuts[i + 1]) {
                return i;
            }
        }
        return tick < cuts[0] ? 0 : count - 1;
    }

    /** The validated asset and server share one clock. Never stretch an obsolete animation to fit. */
    static float mapToChoreographyTick(float age, int duration, int[] targetCuts) {
        return Mth.clamp(age, 0F, Math.min(duration, targetCuts[targetCuts.length - 1]));
    }

    /**
     * Pure deterministic 5-shot camera curve matching {@code dream_camera_spec.json} (420-tick reference timeline).
     * Shared 1:1 between offline 21-second previews and in-game GUI rendering.
     */
    public static CameraFrame sampleCamera(float timelineTick) {
        float t = Mth.clamp(timelineTick, 0.0F, DEFAULT_DURATION);
        if (t < 84.0F) {
            float u = smoothstep(t / 84.0F);
            return new CameraFrame(
                    0.0F, Mth.lerp(u, 8.5F, 9.2F), Mth.lerp(u, 146.0F, 95.0F),
                    0.0F, Mth.lerp(u, 5.2F, 8.6F), 0.0F,
                    FOV_Y_DEG);
        }
        if (t < 164.0F) {
            float u = smoothstep((t - 84.0F) / 80.0F);
            float yawRad = (float) Math.toRadians(Mth.lerp(u, 6.0F, -9.0F));
            float radius = 58.0F;
            return new CameraFrame(
                    Mth.sin(yawRad) * radius, 17.5F, Mth.cos(yawRad) * radius,
                    Mth.lerp(u, 0.0F, -1.0F), Mth.lerp(u, 19.8F, 20.0F), 0.0F,
                    FOV_Y_DEG);
        }
        if (t < 248.0F) {
            float u = smoothstep((t - 164.0F) / 84.0F);
            return new CameraFrame(
                    Mth.lerp(u, 2.0F, -6.5F), 9.2F, 95.0F,
                    Mth.lerp(u, 0.0F, -4.2F), 8.6F, 0.0F,
                    FOV_Y_DEG);
        }
        if (t < 328.0F) {
            float u = smoothstep((t - 248.0F) / 80.0F);
            return new CameraFrame(
                    0.0F, Mth.lerp(u, 22.4F, 22.8F), Mth.lerp(u, 39.0F, 33.0F),
                    0.0F, Mth.lerp(u, 23.6F, 24.0F), Mth.lerp(u, 2.0F, 3.0F),
                    FOV_Y_DEG);
        }
        float u = smoothstep(Mth.clamp((t - 328.0F) / 92.0F, 0.0F, 1.0F));
        return new CameraFrame(
                0.0F, Mth.lerp(u, 22.8F, 27.5F), Mth.lerp(u, 33.0F, 98.0F),
                0.0F, Mth.lerp(u, 24.0F, 12.2F), Mth.lerp(u, 3.0F, 0.0F),
                FOV_Y_DEG);
    }

    /** Whole-figure smooth emergence from white void (0..20t) and final dissolve (last 24t). */
    public static float figureVisibility(float timelineTick, float totalDuration) {
        float dur = Math.max(FADE_IN_TICKS + FADE_OUT_TICKS, totalDuration);
        float fadeIn = smoothstep(Mth.clamp(timelineTick / FADE_IN_TICKS, 0.0F, 1.0F));
        float fadeOut = environmentExitVisibility(timelineTick, dur);
        return Mth.clamp(fadeIn * fadeOut, 0.0F, 1.0F);
    }

    /** Environment exit multiplier: 1.0 until final 24 ticks, then smoothly fades to 0.0 so the last frame is pure backdrop. */
    public static float environmentExitVisibility(float timelineTick, float totalDuration) {
        float dur = Math.max(FADE_IN_TICKS + FADE_OUT_TICKS, totalDuration);
        // pictureAge is capped at duration - 1. That last actual frame must already be empty.
        return timelineTick >= dur - 1F ? 0F : 1F - smoothstep((timelineTick - (dur - FADE_OUT_TICKS)) / FADE_OUT_TICKS);
    }

    /** The close-up veil lightens the entire figure using the current palette. */
    public static float closeupMistFactor(float timelineTick) {
        if (timelineTick <= 244.0F || timelineTick >= 344.0F) return 0.0F;
        float in = smoothstep(Mth.clamp((timelineTick - 244.0F) / 18.0F, 0.0F, 1.0F));
        float out = 1.0F - smoothstep(Mth.clamp((timelineTick - 324.0F) / 20.0F, 0.0F, 1.0F));
        return Mth.clamp(in * out, 0.0F, 1.0F);
    }

    /**
     * Pure playback continuity step separated from OpenGL for deterministic low-FPS, click-advance, and pause tests.
     *
     * <p>Triggers a 14-tick smoothstep transition only on an actual shot change ({@code currentShot != lastShot}),
     * never on large same-shot frame deltas (so low FPS advances smoothly without pinning camera or gesture), and
     * freezes both floating clock and transition blend while single-player is paused.
     */
    static float advancePlayback(
            @Nullable UUID session,
            float timelineTick,
            int currentShot,
            float realDtTicks,
            boolean paused) {
        boolean newSession = activeSession == null || session == null
                ? (activeSession != session || lastAge < 0.0F)
                : !activeSession.equals(session);
        if (newSession || timelineTick < lastAge - 2.0F) {
            resetState();
            activeSession = session;
            floatClock = timelineTick;
            lastAge = timelineTick;
            lastShot = currentShot;
            blendElapsed = TRANSITION_TICKS;
            return 1.0F;
        }
        if (paused) {
            return blendElapsed < TRANSITION_TICKS ? smoothstep(blendElapsed / TRANSITION_TICKS) : 1.0F;
        }

        float deltaTimeline = Math.max(0.0F, timelineTick - lastAge);
        boolean shotChanged = currentShot != lastShot;
        if (shotChanged) {
            // Keep continuous floating wave phase unbroken on click-advance jumps while still progressing on cuts.
            float floatStep = realDtTicks > 0.0F
                    ? Math.min(deltaTimeline, realDtTicks)
                    : Math.min(deltaTimeline, 1.0F);
            floatClock += floatStep;
            if (lastAppliedCam != null) {
                blendFromCam = lastAppliedCam;
                blendFromPose = lastAppliedPose != null ? lastAppliedPose.clone() : null;
                blendElapsed = 0.0F;
            }
        } else {
            // Same shot: advance naturally at any frame rate (even <5 FPS) without ever resetting the blend.
            floatClock += deltaTimeline;
            if (blendElapsed < TRANSITION_TICKS) {
                blendElapsed = Math.min(TRANSITION_TICKS, blendElapsed + deltaTimeline);
            }
        }
        lastAge = timelineTick;
        lastShot = currentShot;
        return blendElapsed < TRANSITION_TICKS ? smoothstep(blendElapsed / TRANSITION_TICKS) : 1.0F;
    }

    static float currentFloatClock() {
        return floatClock;
    }

    static float currentBlendElapsed() {
        return blendElapsed;
    }

    static void recordAppliedFrame(CameraFrame cam, float @Nullable [] pose) {
        lastAppliedCam = cam;
        lastAppliedPose = pose;
    }

    /** Renders the full white-void 3D dream backdrop, environment parallax, and real-time 3D Man-God figure. */
    public static void render(
            GuiGraphics gui,
            @Nullable UUID session,
            int w,
            int h,
            float age,
            int duration,
            boolean dimmed) {
        DreamAsset asset = getOrLoadAsset();
        if (asset == null || duration != asset.animDuration) {
            // Keep the opaque curtain and the caller's dialogue. Never reuse the last pose on bad data.
            resetState();
            renderVoidGradient(gui, null, w, h, h / 2F, .5F, age, 0F, dimmed);
            return;
        }
        int[] targetCuts = asset.cuts;
        float timelineTick = mapToChoreographyTick(age, duration, targetCuts);
        int currentShot = shotIndex(timelineTick, targetCuts);

        Minecraft mc = Minecraft.getInstance();
        boolean paused = mc != null && mc.isPaused();
        long nowNanos = System.nanoTime();
        float realDtTicks = (!paused && lastNanos > 0L)
                ? Mth.clamp((nowNanos - lastNanos) * 1.0E-9F * 20.0F, 0.0F, 1.5F)
                : 0.0F;
        lastNanos = nowNanos;

        float blendT = advancePlayback(session, timelineTick, currentShot, realDtTicks, paused);

        CameraFrame targetCam = sampleCamera(timelineTick);
        CameraFrame cam = (blendFromCam != null && blendT < 1.0F)
                ? CameraFrame.lerp(blendFromCam, targetCam, blendT)
                : targetCam;

        // 1. Pure-white luminous outer void (~93.6-96.7% normal / ~58-61% dimmed) with zero hue banding.
        float aspect = Math.max(0.25F, (float) w / (float) h);
        Matrix4f projMat = new Matrix4f().perspective((float) Math.toRadians(cam.fovDeg), aspect, NEAR_PLANE, FAR_PLANE);
        Matrix4f viewMat = new Matrix4f().lookAt(
                cam.eyeX, cam.eyeY, cam.eyeZ,
                cam.targetX, cam.targetY, cam.targetZ,
                0.0F, 1.0F, 0.0F);
        Matrix4f vpMat = new Matrix4f(projMat).mul(viewMat);

        float horizonY = projectHorizonScreenY(vpMat, h);
        float breath = 0.5F + 0.5F * Mth.sin(floatClock * 0.045F);
        float totalDur = asset.animDuration;
        float vis = figureVisibility(timelineTick, totalDur);
        renderVoidGradient(gui, vpMat, w, h, horizonY, breath, timelineTick, vis, dimmed);

        // 2. All overlays follow the same 20-tick entrance and 24-tick exit as the figure.
        // The first and last frames have only the adjoining curtain gradients.
        float floatWave = Mth.sin(Mth.TWO_PI * floatClock / FLOAT_PERIOD_TICKS);
        renderWorldSpaceEnvironment(gui, vpMat, w, h, floatClock, timelineTick, vis, floatWave, dimmed);
        gui.flush();

        // 3. Real-time rigid-bone 3D Man-God figure (depth-prepass + GL_EQUAL composite alpha).
        float[] targetPose = asset.samplePose(timelineTick);
        float[] blendedPose = blendFromPose != null && blendFromPose.length == targetPose.length && blendT < 1.0F
                ? blendPoses(blendFromPose, targetPose, blendT, asset.bones.length) : targetPose;

        // Blend the underlying pose before adding continuous breathing, even on successive quick skips.
        float[] finalPose = blendedPose.clone();
        applyFloatingAndBreathing(finalPose, asset, floatClock);
        WorldBone[] worldBones = computeWorldBones(asset, finalPose);
        if (vis > 0.003F) {
            float mist = closeupMistFactor(timelineTick) * (dimmed ? 0.10F : 0.14F);
            renderFigure3D(asset, worldBones, projMat, viewMat, cam, vis, mist, dimmed);
        }
        recordAppliedFrame(cam, blendedPose);
    }

    private static void renderVoidGradient(
            GuiGraphics gui, @Nullable Matrix4f vpMat, int w, int h, float horizonY, float breath,
            float timelineTick, float vis, boolean dimmed) {
        int shift = Math.round((breath - 0.5F) * (dimmed ? 2.0F : 3.0F) * vis);
        // Normal steady: bg_top [244,247,252] (~96.7%), bg_mid [241,244,249] (~95.6%), bg_bot [236,239,244] (~93.6%).
        // R/G/B share identical channel deltas (-3,-3,-3 then -5,-5,-5) so 8-bit quantization never introduces tint bands.
        // Dimmed palette remains unchanged at [156,160,166] -> [150,154,160] -> [144,148,154].
        float settle = smoothstep(Mth.clamp(timelineTick / 16.0F, 0.0F, 1.0F));
        int topR = Math.round(Mth.lerp(settle, dimmed ? 202.0F : 246.0F, dimmed ? 156.0F : 244.0F));
        int topG = Math.round(Mth.lerp(settle, dimmed ? 198.0F : 249.0F, dimmed ? 160.0F : 247.0F));
        int topB = Math.round(Mth.lerp(settle, dimmed ? 193.0F : 254.0F, dimmed ? 166.0F : 252.0F));
        int midR = Math.round(Mth.lerp(settle, dimmed ? 198.0F : 243.0F, dimmed ? 150.0F : 241.0F));
        int midG = Math.round(Mth.lerp(settle, dimmed ? 194.0F : 246.0F, dimmed ? 154.0F : 244.0F));
        int midB = Math.round(Mth.lerp(settle, dimmed ? 190.0F : 251.0F, dimmed ? 160.0F : 249.0F));
        int botR = Math.round(Mth.lerp(settle, dimmed ? 194.0F : 238.0F, dimmed ? 144.0F : 236.0F));
        int botG = Math.round(Mth.lerp(settle, dimmed ? 190.0F : 242.0F, dimmed ? 148.0F : 239.0F));
        int botB = Math.round(Mth.lerp(settle, dimmed ? 186.0F : 250.0F, dimmed ? 154.0F : 244.0F));

        int splitY = Mth.clamp(Math.round(horizonY), Math.round(h * 0.28F), Math.round(h * 0.82F));
        int cTop = argb(1.0F, topR + shift, topG + shift, topB + shift);
        int cMid = argb(1.0F, midR + shift, midG + shift, midB + shift);
        int cBot = argb(1.0F, botR + shift, botG + shift, botB + shift);
        if (vis <= 0F) {
            gui.fillGradient(0, 0, w, h, cTop, cBot);
            return;
        }
        Vector3f body = vpMat == null ? null : projectPoint(vpMat, w, h, 0F, 16F, 1F);
        Vector3f head = vpMat == null ? null : projectPoint(vpMat, w, h, 0F, 26.4F, 1F);
        if (body == null || head == null || splitY <= 0 || splitY >= h) {
            gui.fillGradient(0, 0, w, h, cTop, cBot);
            return;
        }
        gui.fillGradient(0, 0, w, splitY, cTop, cMid);
        gui.fillGradient(0, splitY, w, h, cMid, cBot);
        VertexConsumer vc = gui.bufferSource().getBuffer(RenderType.gui());
        Matrix4f gm = gui.pose().last().pose();
        drawMistLayer(vc, gm, w, h, body, 0.47F * h, 0.83F * h,
                dimmed ? 140 : 210, dimmed ? 144 : 214, dimmed ? 150 : 222, 0.56F * vis);
        drawMistLayer(vc, gm, w, h, head, 0.38F * h, 0.49F * h,
                dimmed ? 132 : 204, dimmed ? 136 : 208, dimmed ? 142 : 216, (dimmed ? 0.63F : 0.43F) * vis);
    }

    // Interpolate opacity at a constant tint. Rounding the final RGB per vertex produces vertical bands.
    private static void drawMistLayer(VertexConsumer vc, Matrix4f gm, int w, int h,
            Vector3f center, float rx, float ry, int r, int g, int b, float strength) {
        final int cols = 48, rows = 27;
        int[] last = new int[cols + 1], next = new int[cols + 1];
        float[] horizontal = new float[cols + 1];
        for (int ix = 0; ix <= cols; ix++) {
            float dx = ((float) (ix * w) / cols - center.x) / rx;
            horizontal[ix] = (float) Math.exp(-dx * dx);
        }
        for (int iy = 0; iy <= rows; iy++) {
            float y = (float) (iy * h) / rows;
            float dy = (y - center.y) / ry;
            float rowAlpha = strength * (float) Math.exp(-dy * dy);
            for (int ix = 0; ix <= cols; ix++) {
                // A static sub-step bias keeps rounding boundaries from lining up across neighboring rows.
                float bias = (iy & 1) == 0 ? -0.5F : 0.5F;
                next[ix] = argb(rowAlpha * horizontal[ix] + bias / 255F, r, g, b);
            }
            if (iy > 0) {
                float above = (float) ((iy - 1) * h) / rows;
                for (int x = 0; x < cols; x++) {
                    float left = (float) (x * w) / cols, right = (float) ((x + 1) * w) / cols;
                    vc.addVertex(gm, left, above, 0F).setColor(last[x]);
                    vc.addVertex(gm, left, y, 0F).setColor(next[x]);
                    vc.addVertex(gm, right, y, 0F).setColor(next[x + 1]);
                    vc.addVertex(gm, right, above, 0F).setColor(last[x + 1]);
                }
            }
            int[] swap = last;
            last = next;
            next = swap;
        }
    }

    private static void renderWorldSpaceEnvironment(
            GuiGraphics gui,
            Matrix4f vpMat,
            int w,
            int h,
            float floatClock,
            float timelineTick,
            float vis,
            float floatWave,
            boolean dimmed) {
        if (vis <= 0.003F) return;
        VertexConsumer vc = gui.bufferSource().getBuffer(RenderType.gui());
        Matrix4f gm = gui.pose().last().pose();

        // 1. Soft atmospheric horizon band locked to the far edge of the ground plane.
        float horizonY = projectHorizonScreenY(vpMat, h);
        float bandHalf = Math.max(8.0F, h * 0.09F);
        int hr = dimmed ? 128 : 204;
        int hg = dimmed ? 132 : 212;
        int hb = dimmed ? 140 : 224;
        float horizonAlpha = vis * (dimmed ? 0.16F : 0.18F);
        drawGuiHorizontalFadeBand(vc, gm, 0.0F, w, horizonY - bandHalf, horizonY, hr, hg, hb, 0.0F, horizonAlpha);
        drawGuiHorizontalFadeBand(vc, gm, 0.0F, w, horizonY, horizonY + bandHalf * 1.4F, hr, hg, hb, horizonAlpha, 0.0F);

        // 2. Subtle floating ground shadow directly beneath Man-God's toes (fades in/out with `vis`).
        if (vis > 0.004F) drawGroundShadow(vc, gm, vpMat, w, h, vis, floatWave, dimmed);

        // 3. Concentric ambient 3D ground water ripples on Y = GROUND_Y (fade out over final 24t into pure white light).
        int troughR = dimmed ? 116 : 196;
        int troughG = dimmed ? 120 : 204;
        int troughB = dimmed ? 128 : 218;
        int crestR = dimmed ? 186 : 255;
        int crestG = dimmed ? 190 : 255;
        int crestB = dimmed ? 196 : 255;
        for (int i = 0; i < 3; i++) {
            float phase = ((floatClock / 160.0F) + i / 3.0F) % 1.0F;
            float outerR = Mth.lerp(phase, 10.0F, 58.0F);
            float thickness = Mth.lerp(phase, 0.75F, 1.55F);
            float waveA = Mth.sin(phase * Mth.PI) * vis;
            drawProjectedGroundRing(vc, gm, vpMat, w, h, 0.0F, GROUND_Y, 0.0F,
                    Math.max(1.0F, outerR - thickness), outerR,
                    troughR, troughG, troughB, waveA * (dimmed ? 0.22F : 0.28F), 48);
            drawProjectedGroundRing(vc, gm, vpMat, w, h, 0.0F, GROUND_Y, 0.0F,
                    Math.max(0.8F, outerR - thickness * 1.45F), Math.max(1.0F, outerR - thickness * 0.75F),
                    crestR, crestG, crestB, waveA * (dimmed ? 0.20F : 0.42F), 48);
        }

        // 4. Shot 3 gesture-triggered expanding water ripple at T = 207 (as Man-God sweeps arm outward).
        if (timelineTick >= RIPPLE_BURST_TICK && timelineTick < RIPPLE_BURST_TICK + RIPPLE_BURST_DURATION) {
            float p = (timelineTick - RIPPLE_BURST_TICK) / RIPPLE_BURST_DURATION;
            float eased = 1.0F - (1.0F - p) * (1.0F - p);
            float outerR = Mth.lerp(eased, 8.0F, 72.0F);
            float thickness = Mth.lerp(p, 1.1F, 2.2F);
            float waveA = Mth.sin(p * Mth.PI) * vis;
            drawProjectedGroundRing(vc, gm, vpMat, w, h, 0.0F, GROUND_Y, 0.0F,
                    Math.max(1.0F, outerR - thickness), outerR,
                    troughR, troughG, troughB, waveA * (dimmed ? 0.30F : 0.38F), 56);
            drawProjectedGroundRing(vc, gm, vpMat, w, h, 0.0F, GROUND_Y, 0.0F,
                    Math.max(0.8F, outerR - thickness * 1.5F), Math.max(1.0F, outerR - thickness * 0.75F),
                    crestR, crestG, crestB, waveA * (dimmed ? 0.26F : 0.55F), 56);
        }

        // 5. 18 true-3D drifting vertical light motes surrounding the figure (fade out over final 24t).
        int moteR = dimmed ? 226 : 255;
        int moteG = dimmed ? 225 : 255;
        int moteB = dimmed ? 222 : 255;
        for (int i = 0; i < 18; i++) {
            float angle = i * 2.3999632F; // golden angle spread around cylinder
            float radius = 20.0F + (i % 5) * 11.5F;
            float wx = Mth.cos(angle) * radius;
            float wz = Mth.sin(angle) * radius - 8.0F;
            float speed = 0.0038F + (i % 4) * 0.0011F;
            float cycle = ((floatClock * speed) + i * 0.173F) % 1.0F;
            float wy0 = GROUND_Y + 2.0F + cycle * 44.0F;
            float moteHeight3D = 2.6F + (i % 3) * 1.1F;
            Vector3f pBot = projectPoint(vpMat, w, h, wx, wy0, wz);
            Vector3f pTop = projectPoint(vpMat, w, h, wx, wy0 + moteHeight3D, wz);
            if (pBot == null || pTop == null) continue;
            float halfW = Mth.clamp(Math.abs(pBot.y - pTop.y) * 0.08F, 0.6F, 2.2F);
            float alpha = Mth.sin(cycle * Mth.PI) * vis * (dimmed ? 0.24F : 0.50F);
            int cEnd = argb(0.0F, moteR, moteG, moteB);
            int cMid = argb(alpha, moteR, moteG, moteB);
            float midY = 0.5F * (pBot.y + pTop.y);
            float cx = 0.5F * (pBot.x + pTop.x);
            // Taper the transparent tips so a long mote does not end in a vertical cut through the mist.
            float tip = halfW * 0.5F;
            emitFrontQuad(vc, gm,
                    cx - tip, pTop.y, cx - halfW, midY, cx + halfW, midY, cx + tip, pTop.y,
                    cEnd, cMid, cMid, cEnd);
            emitFrontQuad(vc, gm,
                    cx - halfW, midY, cx - tip, pBot.y, cx + tip, pBot.y, cx + halfW, midY,
                    cMid, cEnd, cEnd, cMid);
        }
    }

    private static void renderFigure3D(
            DreamAsset asset,
            WorldBone[] worldBones,
            Matrix4f projMat,
            Matrix4f viewMat,
            CameraFrame cam,
            float vis,
            float mist,
            boolean dimmed) {
        float[] px = asset.px, py = asset.py, pz = asset.pz;
        int[] argbCol = asset.colors;

        // Match the two approved palettes. Grazing lobes darken toward the outline.
        float litR = dimmed ? 227.0F : 254.0F;
        float litG = dimmed ? 228.0F : 254.0F;
        float litB = dimmed ? 231.0F : 255.0F;
        float shdR = dimmed ? 202.0F : 218.0F;
        float shdG = dimmed ? 205.0F : 222.0F;
        float shdB = dimmed ? 212.0F : 230.0F;
        float rimStr = dimmed ? 0.16F : 0.22F;
        int alphaByte = Mth.clamp(Math.round(vis * 255.0F), 0, 255);

        Vector3f tmpPos = new Vector3f();
        Vector3f tmpNrm = new Vector3f();
        double sumX = 0.0, sumY = 0.0, sumZ = 0.0;
        int cursor = 0;

        for (int bi = 0; bi < asset.bones.length; bi++) {
            BoneMesh bone = asset.bones[bi];
            WorldBone wb = worldBones[bi];
            float[] verts = bone.vertices;
            int vCount = verts.length / 7;
            for (int v = 0; v < vCount; v++) {
                int o = v * 7;
                tmpPos.set(verts[o], verts[o + 1], verts[o + 2]);
                wb.rot.transform(tmpPos);
                float wx = wb.tx + tmpPos.x;
                float wy = wb.ty + tmpPos.y;
                float wz = wb.tz + tmpPos.z;
                px[cursor] = wx;
                py[cursor] = wy;
                pz[cursor] = wz;
                sumX += wx;
                sumY += wy;
                sumZ += wz;
                cursor++;
            }
        }

        // The sample uses a single centre-to-eye direction shared by every limb.
        Vector3f view = new Vector3f(cam.eyeX - (float) (sumX / cursor),
                cam.eyeY - (float) (sumY / cursor), cam.eyeZ - (float) (sumZ / cursor));
        if (view.lengthSquared() > QUAT_EPS_SQ) view.normalize();
        cursor = 0;
        for (int bi = 0; bi < asset.bones.length; bi++) {
            float[] verts = asset.bones[bi].vertices;
            WorldBone wb = worldBones[bi];
            for (int o = 0; o < verts.length; o += 7) {
                tmpNrm.set(verts[o + 3], verts[o + 4], verts[o + 5]);
                wb.rot.transform(tmpNrm);
                if (tmpNrm.lengthSquared() > QUAT_EPS_SQ) tmpNrm.normalize();
                else tmpNrm.set(0.0F, 1.0F, 0.0F);
                argbCol[cursor] = shadePorcelainVertex(tmpNrm, verts[o + 6], bi == asset.headBoneIndex, view,
                        rimStr, mist, litR, litG, litB, shdR, shdG, shdB, alphaByte);
                cursor++;
            }
        }

        // Save all OpenGL / Blaze3D GUI state and render strictly in isolated depth-prepass + GL_EQUAL composite.
        Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting savedSort = RenderSystem.getVertexSorting();
        Matrix4fStack mvStack = RenderSystem.getModelViewStack();
        mvStack.pushMatrix();
        try {
            mvStack.identity();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(projMat, VertexSorting.DISTANCE_TO_ORIGIN);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.clearDepth(1.0D);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableCull();

            // Pass 1: Depth-only prepass writes exact front-most surface of the articulated 3D figure.
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.colorMask(false, false, false, false);
            RenderSystem.disableBlend();
            drawMeshPass(asset, viewMat, px, py, pz, argbCol, true);

            // Pass 2: Shaded color pass matches front-most depth bit-for-bit (GL_EQUAL) -> zero limb double-blend!
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(false);
            RenderSystem.depthFunc(GL11.GL_EQUAL);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            drawMeshPass(asset, viewMat, px, py, pz, argbCol, false);
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.clearDepth(1.0D);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            mvStack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProj, savedSort);
        }
    }

    private static void drawMeshPass(
            DreamAsset asset,
            Matrix4f viewMat,
            float[] px,
            float[] py,
            float[] pz,
            int[] argbCol,
            boolean depthOnly) {
        BufferBuilder builder = Tesselator.getInstance()
                .begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        int base = 0;
        for (BoneMesh bone : asset.bones) {
            int[] tris = bone.triangles;
            for (int i = 0; i < tris.length; i++) {
                int vi = base + tris[i];
                int col = depthOnly ? 0xFFFFFFFF : argbCol[vi];
                builder.addVertex(viewMat, px[vi], py[vi], pz[vi]).setColor(col);
            }
            base += bone.vertices.length / 7;
        }
        MeshData mesh = builder.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
        }
    }

    private static int shadePorcelainVertex(
            Vector3f n, float rawAo, boolean head, Vector3f view, float rimStrength, float mist,
            float litR, float litG, float litB, float shdR, float shdG, float shdB, int alphaByte) {
        float cosine = Mth.clamp(n.dot(KEY_LIGHT), 0F, 1F);
        float light;
        if (head) {
            light = 0.468F + 0.615F * cosine;
        } else {
            float facing = 1F - Mth.clamp(n.dot(view), 0F, 1F);
            float ao = Mth.clamp(rawAo, 0F, 1F);
            light = (0.183F + 0.902F * (float) Math.pow(cosine, 0.82)
                    - (0.345F - rimStrength) * facing * facing) * ao - (1F - ao) * 3.75F;
        }
        float tint = Mth.lerp(mist, Mth.clamp(light, 0F, 1F), 1F);
        return alphaByte << 24
                | Math.round(Mth.lerp(tint, shdR, litR)) << 16
                | Math.round(Mth.lerp(tint, shdG, litG)) << 8
                | Math.round(Mth.lerp(tint, shdB, litB));
    }

    static void applyFloatingAndBreathing(float[] pose, DreamAsset asset, float clock) {
        float p = Mth.TWO_PI * clock / FLOAT_PERIOD_TICKS;
        if (asset.rootBoneIndex >= 0) {
            pose[asset.rootBoneIndex * 7 + 1] += 0.50F * Mth.sin(p);
        }
        if (asset.chestBoneIndex >= 0) {
            int cOff = asset.chestBoneIndex * 7;
            float breathe = Mth.sin(p + 0.4F);
            pose[cOff + 1] += 0.070F * breathe;
            float halfRad = (float) Math.toRadians(0.45F * breathe) * 0.5F;
            Quaternionf q = new Quaternionf(pose[cOff + 3], pose[cOff + 4], pose[cOff + 5], pose[cOff + 6]);
            Quaternionf qRx = new Quaternionf(Mth.sin(halfRad), 0.0F, 0.0F, Mth.cos(halfRad));
            q.mul(qRx).normalize();
            pose[cOff + 3] = q.x;
            pose[cOff + 4] = q.y;
            pose[cOff + 5] = q.z;
            pose[cOff + 6] = q.w;
        }
    }

    private static float[] blendPoses(float[] from, float[] to, float t, int boneCount) {
        float[] out = new float[boneCount * 7];
        Quaternionf qa = new Quaternionf();
        Quaternionf qb = new Quaternionf();
        for (int i = 0; i < boneCount; i++) {
            int o = i * 7;
            out[o] = Mth.lerp(t, from[o], to[o]);
            out[o + 1] = Mth.lerp(t, from[o + 1], to[o + 1]);
            out[o + 2] = Mth.lerp(t, from[o + 2], to[o + 2]);
            qa.set(from[o + 3], from[o + 4], from[o + 5], from[o + 6]).normalize();
            qb.set(to[o + 3], to[o + 4], to[o + 5], to[o + 6]).normalize();
            qa.slerp(qb, t);
            out[o + 3] = qa.x;
            out[o + 4] = qa.y;
            out[o + 5] = qa.z;
            out[o + 6] = qa.w;
        }
        return out;
    }

    record WorldBone(float tx, float ty, float tz, Quaternionf rot) {}

    static WorldBone[] computeWorldBones(DreamAsset asset, float[] localPose) {
        int n = asset.bones.length;
        WorldBone[] world = new WorldBone[n];
        Vector3f tmp = new Vector3f();
        for (int i = 0; i < n; i++) {
            int o = i * 7;
            float tx = localPose[o];
            float ty = localPose[o + 1];
            float tz = localPose[o + 2];
            Quaternionf lq = new Quaternionf(localPose[o + 3], localPose[o + 4], localPose[o + 5], localPose[o + 6]).normalize();
            int parent = asset.bones[i].parent;
            if (parent < 0) {
                world[i] = new WorldBone(tx, ty, tz, lq);
            } else {
                WorldBone pw = world[parent];
                tmp.set(tx, ty, tz);
                pw.rot.transform(tmp);
                Quaternionf wq = new Quaternionf(pw.rot).mul(lq).normalize();
                world[i] = new WorldBone(pw.tx + tmp.x, pw.ty + tmp.y, pw.tz + tmp.z, wq);
            }
        }
        return world;
    }

    // =========================================================================
    // 3D-to-GUI Projection Helpers
    // =========================================================================

    private static @Nullable Vector3f projectPoint(Matrix4f vpMat, int w, int h, float x, float y, float z) {
        Vector4f clip = new Vector4f(x, y, z, 1.0F).mul(vpMat);
        if (clip.w <= 0.25F) return null;
        float invW = 1.0F / clip.w;
        float sx = (0.5F + 0.5F * clip.x * invW) * w;
        float sy = (0.5F - 0.5F * clip.y * invW) * h;
        return new Vector3f(sx, sy, clip.z * invW);
    }

    private static float projectHorizonScreenY(Matrix4f vpMat, int h) {
        Vector3f far = projectPoint(vpMat, 100, h, 0.0F, GROUND_Y, -220.0F);
        return far != null ? far.y : h * 0.56F;
    }

    // Rings share their projected boundaries. The shadow is a Gaussian on the ground
    // plane, not a screen-space ellipse. At the centre it subtracts about 31/26/18
    // levels in the regular palette, and about 31/31/29 from the dim palette.
    private static void drawGroundShadow(VertexConsumer vc, Matrix4f gm, Matrix4f vp,
            int w, int h, float visibility, float floatWave, boolean dimmed) {
        final int segments = 36, bands = 12;
        float strength = visibility * (31F - 3F * floatWave) / 128F;
        int r = dimmed ? 22 : 107, g = dimmed ? 27 : 131, b = dimmed ? 38 : 168;
        Vector3f centre = projectPoint(vp, w, h, 0F, GROUND_Y, 0F);
        if (centre == null) return;
        Vector3f[] inner = new Vector3f[segments];
        java.util.Arrays.fill(inner, centre);
        Vector3f[] outer = new Vector3f[segments];
        int nearColor = argb(strength, r, g, b);
        for (int band = 1; band <= bands; band++) {
            float radius = band * (15F / bands);
            float u = radius / 7.5F;
            int farColor = argb(strength * (float) Math.exp(-2.25F * u * u), r, g, b);
            for (int j = 0; j < segments; j++) {
                float angle = Mth.TWO_PI * j / segments;
                Vector3f outside = projectPoint(vp, w, h, Mth.cos(angle) * radius, GROUND_Y, Mth.sin(angle) * radius);
                if (outside == null) return;
                outer[j] = outside;
            }
            for (int j = 0; j < segments; j++) {
                int k = (j + 1) % segments;
                emitFrontQuad(vc, gm, inner[j].x, inner[j].y, outer[j].x, outer[j].y,
                        outer[k].x, outer[k].y, inner[k].x, inner[k].y,
                        nearColor, farColor, farColor, nearColor);
            }
            Vector3f[] swap = inner;
            inner = outer;
            outer = swap;
            nearColor = farColor;
        }
    }

    private static void drawProjectedGroundRing(
            VertexConsumer vc, Matrix4f gm, Matrix4f vpMat, int w, int h,
            float cx, float y, float cz, float innerR, float outerR,
            int r, int g, int b, float alpha, int segments) {
        if (alpha <= 0.002F) return;
        int col = argb(alpha, r, g, b);
        for (int i = 0; i < segments; i++) {
            float a0 = Mth.TWO_PI * i / segments;
            float a1 = Mth.TWO_PI * (i + 1) / segments;
            float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
            float c1 = Mth.cos(a1), s1 = Mth.sin(a1);
            Vector3f in0 = projectPoint(vpMat, w, h, cx + c0 * innerR, y, cz + s0 * innerR);
            Vector3f in1 = projectPoint(vpMat, w, h, cx + c1 * innerR, y, cz + s1 * innerR);
            Vector3f out1 = projectPoint(vpMat, w, h, cx + c1 * outerR, y, cz + s1 * outerR);
            Vector3f out0 = projectPoint(vpMat, w, h, cx + c0 * outerR, y, cz + s0 * outerR);
            if (in0 == null || in1 == null || out1 == null || out0 == null) continue;
            emitFrontQuad(vc, gm,
                    in0.x, in0.y, in1.x, in1.y, out1.x, out1.y, out0.x, out0.y,
                    col, col, col, col);
        }
    }

    /** Emits a GUI quad guaranteed front-facing under screen-Y-down {@link RenderType#gui()} culling. */
    private static void emitFrontQuad(
            VertexConsumer vc, Matrix4f gm,
            float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
            int ca, int cb, int cc, int cd) {
        float cross = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (cross <= 0.0F) {
            vc.addVertex(gm, ax, ay, 0.0F).setColor(ca);
            vc.addVertex(gm, bx, by, 0.0F).setColor(cb);
            vc.addVertex(gm, cx, cy, 0.0F).setColor(cc);
            vc.addVertex(gm, dx, dy, 0.0F).setColor(cd);
        } else {
            vc.addVertex(gm, ax, ay, 0.0F).setColor(ca);
            vc.addVertex(gm, dx, dy, 0.0F).setColor(cd);
            vc.addVertex(gm, cx, cy, 0.0F).setColor(cc);
            vc.addVertex(gm, bx, by, 0.0F).setColor(cb);
        }
    }

    private static void drawGuiHorizontalFadeBand(
            VertexConsumer vc, Matrix4f gm, float x0, float x1, float y0, float y1,
            int r, int g, int b, float aTop, float aBot) {
        int cTop = argb(aTop, r, g, b);
        int cBot = argb(aBot, r, g, b);
        vc.addVertex(gm, x0, y0, 0.0F).setColor(cTop);
        vc.addVertex(gm, x0, y1, 0.0F).setColor(cBot);
        vc.addVertex(gm, x1, y1, 0.0F).setColor(cBot);
        vc.addVertex(gm, x1, y0, 0.0F).setColor(cTop);
    }

    private static int argb(float alpha, int r, int g, int b) {
        int ia = Mth.clamp(Math.round(alpha * 255.0F), 0, 255);
        return (ia << 24) | (Mth.clamp(r, 0, 255) << 16) | (Mth.clamp(g, 0, 255) << 8) | Mth.clamp(b, 0, 255);
    }

    private static float smoothstep(float x) {
        float t = Mth.clamp(x, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    // =========================================================================
    // Strict Resource-Pack-Safe Asset Loader (contract.md R1, rigid per-bone)
    // =========================================================================

    private static @Nullable DreamAsset getOrLoadAsset() {
        if (assetAttempted) return cachedAsset;
        assetAttempted = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return null;
        ResourceManager rm = mc.getResourceManager();
        if (rm == null) return null;
        cachedAsset = loadFromResources(rm);
        return cachedAsset;
    }

    private static JsonElement readResource(Resource resource) throws IOException {
        try (var stream = resource.open()) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Dream resource exceeds the byte limit");
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            return JsonParser.parseString(text.toString());
        }
    }

    static @Nullable DreamAsset loadFromResources(ResourceManager rm) {
        try {
            var modelRes = rm.getResource(MODEL_LOCATION);
            var animRes = rm.getResource(ANIMATION_LOCATION);
            if (modelRes.isEmpty() || animRes.isEmpty()) {
                return null;
            }
            return tryParseAsset(readResource(modelRes.get()), readResource(animRes.get()));
        } catch (Exception e) {
            JoblessReincarnation.LOGGER.warn("Failed to load dream figure asset, falling back to backdrop and subtitles: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Parses and strictly validates resource-pack-overridable dream model and animation JSON.
     * Returns {@code null} on any malformed, inconsistent, or out-of-bounds input so rendering degrades safely
     * to the opaque backdrop and subtitles without ever throwing inside the per-frame render loop.
     */
    static @Nullable DreamAsset tryParseAsset(@Nullable JsonElement modelEl, @Nullable JsonElement animEl) {
        try {
            if (modelEl == null || !modelEl.isJsonObject() || animEl == null || !animEl.isJsonObject()) {
                throw new IllegalArgumentException("model and animation JSON roots must be objects");
            }
            return parseAsset(modelEl.getAsJsonObject(), animEl.getAsJsonObject());
        } catch (Exception e) {
            JoblessReincarnation.LOGGER.warn("Invalid dream figure asset, falling back to backdrop and subtitles: {}", e.getMessage());
            return null;
        }
    }

    static DreamAsset parseAsset(JsonObject modelJson, JsonObject animJson) {
        int modelVersion = requireInt(modelJson, "version");
        int animVersion = requireInt(animJson, "version");
        if (modelVersion != 1 || animVersion != 1) {
            throw new IllegalArgumentException("unsupported contract version: model=" + modelVersion + ", anim=" + animVersion);
        }
        String modelPose = requireNonBlankString(modelJson, "pose");
        String animPose = requireNonBlankString(animJson, "pose");
        if (requireInt(modelJson, "unitsPerBlock") != 16 || requireInt(animJson, "tps") != 20) {
            throw new IllegalArgumentException("Wrong dream scale or clock");
        }
        if (!modelPose.equals(animPose) || !("a".equals(modelPose) || "b".equals(modelPose))) {
            throw new IllegalArgumentException("model/animation pose mismatch: " + modelPose + " vs " + animPose);
        }

        JsonArray bonesArr = requireArray(modelJson, "bones");
        if (bonesArr.isEmpty() || bonesArr.size() > MAX_BONES) {
            throw new IllegalArgumentException("invalid bone count: " + bonesArr.size());
        }
        BoneMesh[] bones = new BoneMesh[bonesArr.size()];
        int totalVerts = 0;
        int totalTris = 0;
        var names = new HashSet<String>();
        int rootIdx = -1, chestIdx = -1, headIdx = -1;

        for (int i = 0; i < bonesArr.size(); i++) {
            JsonElement boneEl = bonesArr.get(i);
            if (boneEl == null || !boneEl.isJsonObject()) {
                throw new IllegalArgumentException("bone[" + i + "] must be an object");
            }
            JsonObject bo = boneEl.getAsJsonObject();
            String name = requireNonBlankString(bo, "name");
            if (!names.add(name)) throw new IllegalArgumentException("Duplicate bone " + name);
            int parent = requireInt(bo, "parent");
            if (i == 0) {
                if (parent != -1) {
                    throw new IllegalArgumentException("root bone[0] must have parent -1, got " + parent);
                }
            } else if (parent < 0 || parent >= i) {
                throw new IllegalArgumentException("bone[" + i + "] (" + name + ") has non-topological parent " + parent);
            }

            float[] bind = readFiniteFloatArray(requireArray(bo, "bind"), "bone[" + i + "].bind");
            if (bind.length != 7) {
                throw new IllegalArgumentException("bone[" + i + "].bind must have 7 floats, got " + bind.length);
            }
            normalizeQuaternionInPlace(bind, 3, "bone[" + i + "].bind");

            float[] verts = readFiniteFloatArray(requireArray(bo, "vertices"), "bone[" + i + "].vertices");
            if (verts.length % 7 != 0) {
                throw new IllegalArgumentException("bone[" + i + "].vertices length must be multiple of 7, got " + verts.length);
            }
            int vCount = verts.length / 7;
            if (vCount > MAX_VERTICES - totalVerts) {
                throw new IllegalArgumentException("bone[" + i + "] vertex count too large: " + vCount);
            }

            int[] tris = readIntArray(requireArray(bo, "triangles"), "bone[" + i + "].triangles");
            if ((tris.length == 0) != (vCount == 0) || tris.length / 3 > MAX_TRIANGLES - totalTris) {
                throw new IllegalArgumentException("Invalid mesh size for " + name);
            }
            for (int v = 0; v < verts.length; v += 7) {
                float x = verts[v + 3], y = verts[v + 4], z = verts[v + 5];
                float n = x * x + y * y + z * z;
                if (Math.abs(n - 1F) > 0.01F || verts[v + 6] < 0 || verts[v + 6] > 1) {
                    throw new IllegalArgumentException("Invalid normal or occlusion for " + name);
                }
            }
            if (tris.length % 3 != 0) {
                throw new IllegalArgumentException("bone[" + i + "].triangles length must be multiple of 3, got " + tris.length);
            }
            for (int t = 0; t < tris.length; t++) {
                int idx = tris[t];
                if (idx < 0 || idx >= vCount) {
                    throw new IllegalArgumentException("bone[" + i + "].triangles[" + t + "] out of range: " + idx + " / " + vCount);
                }
            }

            bones[i] = new BoneMesh(name, parent, bind, verts, tris);
            totalVerts += vCount;
            totalTris += tris.length / 3;
            if ("root".equals(name)) rootIdx = i;
            else if ("chest".equals(name)) chestIdx = i;
            else if ("head".equals(name)) headIdx = i;
        }
        if (rootIdx != 0 || chestIdx < 0 || headIdx < 0 || bones[headIdx].triangles.length == 0) {
            throw new IllegalArgumentException("Missing root, chest or head geometry");
        }
        if (totalVerts <= 0 || totalTris <= 0) {
            throw new IllegalArgumentException("dream model contains no geometry");
        }

        int duration = requireInt(animJson, "duration");
        int[] cuts = readIntArray(requireArray(animJson, "cuts"), "animation.cuts");
        if (duration != TurningPointScript.duration(Stage.DREAM) || !Arrays.equals(cuts, SCRIPT_CUTS)) {
            throw new IllegalArgumentException("Animation is out of sync with the dream script");
        }

        int keyBudget = MAX_KEYS;
        JsonArray tracksArr = requireArray(animJson, "tracks");
        if (tracksArr.isEmpty() || tracksArr.size() > bones.length) {
            throw new IllegalArgumentException("Invalid track count");
        }
        TrackData[] tracksByBone = new TrackData[bones.length];
        for (int ti = 0; ti < tracksArr.size(); ti++) {
            JsonElement el = tracksArr.get(ti);
            if (el == null || !el.isJsonObject()) {
                throw new IllegalArgumentException("track[" + ti + "] must be an object");
            }
            JsonObject to = el.getAsJsonObject();
            int boneIdx = requireInt(to, "bone");
            if (boneIdx < 0 || boneIdx >= bones.length) {
                throw new IllegalArgumentException("track[" + ti + "].bone out of range: " + boneIdx);
            }
            if (tracksByBone[boneIdx] != null) {
                throw new IllegalArgumentException("duplicate animation track for bone " + boneIdx);
            }
            JsonArray keysArr = requireArray(to, "keys");
            if (keysArr.isEmpty()) {
                throw new IllegalArgumentException("track[" + ti + "] (bone " + boneIdx + ") has empty keys");
            }
            int kCount = keysArr.size();
            if (kCount > keyBudget) throw new IllegalArgumentException("Too many dream keys");
            keyBudget -= kCount;
            float[] times = new float[kCount];
            float[] values = new float[kCount * 7];
            float prevTime = Float.NEGATIVE_INFINITY;
            for (int k = 0; k < kCount; k++) {
                JsonElement ke = keysArr.get(k);
                if (ke == null || !ke.isJsonArray()) {
                    throw new IllegalArgumentException("track[" + ti + "].keys[" + k + "] must be an array");
                }
                float[] kv = readFiniteFloatArray(ke.getAsJsonArray(), "track[" + ti + "].keys[" + k + "]");
                if (kv.length != 8) {
                    throw new IllegalArgumentException("track[" + ti + "].keys[" + k + "] must have 8 floats, got " + kv.length);
                }
                float time = kv[0];
                if (time < 0.0F || time > duration || time <= prevTime) {
                    throw new IllegalArgumentException("track[" + ti + "].keys[" + k + "] non-increasing or out-of-range time: " + time);
                }
                prevTime = time;
                times[k] = time;
                System.arraycopy(kv, 1, values, k * 7, 7);
                normalizeQuaternionInPlace(values, k * 7 + 3, "track[" + ti + "].keys[" + k + "]");
            }
            if (times[0] != 0 || times[kCount - 1] != duration) {
                throw new IllegalArgumentException("Incomplete animation for bone " + boneIdx);
            }
            tracksByBone[boneIdx] = new TrackData(times, values);
        }

        return new DreamAsset(modelPose, bones, totalVerts, rootIdx, chestIdx, headIdx, duration, cuts, tracksByBone);
    }

    private static JsonArray requireArray(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonArray()) {
            throw new IllegalArgumentException("missing or non-array field: " + key);
        }
        return el.getAsJsonArray();
    }

    private static String requireNonBlankString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("missing or non-string field: " + key);
        }
        String s = el.getAsString();
        if (s.isBlank()) {
            throw new IllegalArgumentException("blank string field: " + key);
        }
        return s;
    }

    private static int requireInt(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("missing or non-numeric field: " + key);
        }
        double d = el.getAsDouble();
        if (!Double.isFinite(d) || Math.rint(d) != d || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("non-integer field " + key + ": " + d);
        }
        return (int) d;
    }

    private static float[] readFiniteFloatArray(JsonArray arr, String label) {
        int n = arr.size();
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            JsonElement el = arr.get(i);
            if (el == null || !el.isJsonPrimitive()) {
                throw new IllegalArgumentException(label + "[" + i + "] is not a primitive number");
            }
            JsonPrimitive prim = el.getAsJsonPrimitive();
            if (!prim.isNumber()) {
                throw new IllegalArgumentException(label + "[" + i + "] is not a number");
            }
            float f = prim.getAsFloat();
            if (!Float.isFinite(f) || Math.abs(f) > 65536.0F) {
                throw new IllegalArgumentException(label + "[" + i + "] is outside the model range");
            }
            out[i] = f;
        }
        return out;
    }

    private static int[] readIntArray(JsonArray arr, String label) {
        int n = arr.size();
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            JsonElement el = arr.get(i);
            if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException(label + "[" + i + "] is not a number");
            }
            double d = el.getAsDouble();
            if (!Double.isFinite(d) || Math.rint(d) != d || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(label + "[" + i + "] is not an integer: " + d);
            }
            out[i] = (int) d;
        }
        return out;
    }

    private static void normalizeQuaternionInPlace(float[] arr, int offset, String label) {
        float x = arr[offset], y = arr[offset + 1], z = arr[offset + 2], w = arr[offset + 3];
        float lenSq = x * x + y * y + z * z + w * w;
        if (!Float.isFinite(lenSq) || Math.abs(lenSq - 1F) > 0.01F) {
            throw new IllegalArgumentException(label + " has degenerate quaternion");
        }
        float inv = 1.0F / Mth.sqrt(lenSq);
        arr[offset] = x * inv;
        arr[offset + 1] = y * inv;
        arr[offset + 2] = z * inv;
        arr[offset + 3] = w * inv;
    }

    private record BoneMesh(String name, int parent, float[] bind, float[] vertices, int[] triangles) {}

    private record TrackData(float[] times, float[] values) {
        void sample(float tick, float[] dst, int dstOffset) {
            int n = times.length;
            if (n == 0) return;
            if (n == 1 || tick <= times[0]) {
                System.arraycopy(values, 0, dst, dstOffset, 7);
                return;
            }
            if (tick >= times[n - 1]) {
                System.arraycopy(values, (n - 1) * 7, dst, dstOffset, 7);
                return;
            }
            int lo = 0, hi = n - 1;
            while (lo + 1 < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] <= tick) lo = mid;
                else hi = mid;
            }
            float span = times[hi] - times[lo];
            float f = span > 1.0E-5F ? Mth.clamp((tick - times[lo]) / span, 0.0F, 1.0F) : 0.0F;
            int a = lo * 7;
            int b = hi * 7;
            dst[dstOffset] = Mth.lerp(f, values[a], values[b]);
            dst[dstOffset + 1] = Mth.lerp(f, values[a + 1], values[b + 1]);
            dst[dstOffset + 2] = Mth.lerp(f, values[a + 2], values[b + 2]);
            Quaternionf qa = new Quaternionf(values[a + 3], values[a + 4], values[a + 5], values[a + 6]).normalize();
            Quaternionf qb = new Quaternionf(values[b + 3], values[b + 4], values[b + 5], values[b + 6]).normalize();
            qa.slerp(qb, f);
            dst[dstOffset + 3] = qa.x;
            dst[dstOffset + 4] = qa.y;
            dst[dstOffset + 5] = qa.z;
            dst[dstOffset + 6] = qa.w;
        }
    }

    static final class DreamAsset {
        final String pose;
        final BoneMesh[] bones;
        final int totalVertices;
        // Render-thread scratch buffers. Managed with the rig, released together on resource reload.
        private final float[] px, py, pz;
        private final int[] colors;
        final int rootBoneIndex;
        final int chestBoneIndex;
        final int headBoneIndex;
        final int animDuration;
        final int[] cuts;
        final TrackData[] tracksByBone;

        DreamAsset(
                String pose,
                BoneMesh[] bones,
                int totalVertices,
                int rootBoneIndex,
                int chestBoneIndex,
                int headBoneIndex,
                int animDuration,
                int[] cuts,
                TrackData[] tracksByBone) {
            this.pose = pose;
            this.bones = bones;
            this.totalVertices = totalVertices;
            px = new float[totalVertices];
            py = new float[totalVertices];
            pz = new float[totalVertices];
            colors = new int[totalVertices];
            this.rootBoneIndex = rootBoneIndex;
            this.chestBoneIndex = chestBoneIndex;
            this.headBoneIndex = headBoneIndex;
            this.animDuration = animDuration;
            this.cuts = cuts;
            this.tracksByBone = tracksByBone;
        }

        float[] samplePose(float tick) {
            float[] poseArr = new float[bones.length * 7];
            for (int i = 0; i < bones.length; i++) {
                TrackData track = tracksByBone[i];
                if (track != null && track.times.length > 0) {
                    track.sample(tick, poseArr, i * 7);
                } else {
                    System.arraycopy(bones[i].bind, 0, poseArr, i * 7, 7);
                }
            }
            return poseArr;
        }
    }

    @EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
    static final class Lifecycle {
        @SubscribeEvent
        private static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> {
                invalidateAsset();
                resetState();
            });
        }

        @SubscribeEvent
        private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            resetState();
        }

        @SubscribeEvent
        private static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel().isClientSide()) {
                resetState();
            }
        }
    }

    private TurningPointDreamScene() {}
}
