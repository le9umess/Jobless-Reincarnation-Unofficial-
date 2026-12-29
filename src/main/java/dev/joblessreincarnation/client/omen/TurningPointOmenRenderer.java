package dev.joblessreincarnation.client.omen;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import dev.joblessreincarnation.network.TurningPointOmenPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Client-only renderer for the 028 Turning Point sky omen: dual counter-rotating purple-and-brown
 * marbled dome layers overhead (faithful to 028 P299) plus subtle directional mana density toward
 * Roa (028 P310) and horizon fog blending. Purely personal to the client receiving
 * {@link TurningPointOmenPayload}; touches no world blocks, weather, or time, never loads chunks,
 * and always restores vanilla sky on completion, logout, respawn, or level change.
 *
 * <p>Shader and FPS hygiene:
 * <ul>
 *   <li>Always draws {@code AFTER_SKY} domes through {@link EffectBuffers#immediate()} (even when no shader pack is
 *       enabled), preventing Iris's {@code FullyBufferedMultiBufferSource} from deferring {@code NO_DEPTH_TEST}
 *       sky domes past solid terrain into {@code WATER_MASK} where they would cover buildings and walls.</li>
 *   <li>Uses {@link EffectGlow#type(RenderType, ResourceLocation, boolean, EffectGlow.Blend, boolean, boolean, float)}
 *       with {@code smooth = true} so marbled sky dome textures stay bilinearly filtered under shader packs.</li>
 *   <li>Precomputes unit dome direction, elevation, UV, and horizon fade tables once at class load and shades each
 *       shared grid vertex once per dome pass, eliminating per-frame trig and redundant corner evaluation while
 *       producing identical geometry and shading.</li>
 *   <li>Skips Iris shadow passes via {@link ShaderPacks#shadowPass()}. Unshaded vanilla visuals stay unchanged.</li>
 * </ul>
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointOmenRenderer {
    public static final int FADE_IN_TICKS = OmenTimeline.IN;
    public static final int FADE_OUT_TICKS = OmenTimeline.OUT;
    private static final int LAT_RINGS = 20;
    private static final int LON_SEGMENTS = 48;
    private static final int RING_COUNT = LAT_RINGS + 1;
    private static final int COL_COUNT = LON_SEGMENTS + 1;
    private static final int GRID_COUNT = RING_COUNT * COL_COUNT;
    private static final float MIN_ELEV = -0.05F;
    private static final float MAX_ELEV = Mth.HALF_PI;
    private static final float BASE_DOME_RADIUS = 96.0F;
    private static final float VEIN_DOME_RADIUS = 92.0F;

    // Precomputed static unit-sphere dome tables (identical to original per-frame sin/cos formulas).
    private static final float[] DOME_Y = new float[RING_COUNT];
    private static final float[] DOME_V = new float[RING_COUNT];
    private static final float[] DOME_ELEV_MASK = new float[RING_COUNT];
    private static final float[] DOME_U = new float[COL_COUNT];
    private static final float[] DOME_NX = new float[GRID_COUNT];
    private static final float[] DOME_NZ = new float[GRID_COUNT];

    static {
        float[] cosA = new float[COL_COUNT];
        float[] sinA = new float[COL_COUNT];
        for (int s = 0; s < COL_COUNT; s++) {
            float u = (float) s / LON_SEGMENTS;
            float a = u * Mth.TWO_PI;
            DOME_U[s] = u;
            cosA[s] = Mth.cos(a);
            sinA[s] = Mth.sin(a);
        }
        for (int r = 0; r < RING_COUNT; r++) {
            float f = (float) r / LAT_RINGS;
            float e = Mth.lerp(f, MIN_ELEV, MAX_ELEV);
            float y = Mth.sin(e);
            float c = Mth.cos(e);
            DOME_Y[r] = y;
            DOME_V[r] = 1.0F - f;
            DOME_ELEV_MASK[r] = smoothstep(Mth.clamp((y + 0.03F) / 0.24F, 0.0F, 1.0F));
            int rowBase = r * COL_COUNT;
            for (int s = 0; s < COL_COUNT; s++) {
                DOME_NX[rowBase + s] = c * cosA[s];
                DOME_NZ[rowBase + s] = c * sinA[s];
            }
        }
    }

    // Render-thread reusable scratch buffers (zero per-frame heap allocations).
    private static final Matrix4f SCRATCH_VIEW_MAT = new Matrix4f();
    private static final float[] SCRATCH_COL_U = new float[COL_COUNT];
    private static final float[] SCRATCH_RING_Y = new float[RING_COUNT];
    private static final float[] SCRATCH_X = new float[GRID_COUNT];
    private static final float[] SCRATCH_Z = new float[GRID_COUNT];
    private static final float[] SCRATCH_R = new float[GRID_COUNT];
    private static final float[] SCRATCH_G = new float[GRID_COUNT];
    private static final float[] SCRATCH_B = new float[GRID_COUNT];
    private static final float[] SCRATCH_A = new float[GRID_COUNT];

    private static final OmenTimeline TIMELINE = new OmenTimeline();
    private static BlockPos focalPos = BlockPos.ZERO;
    private static @Nullable ClientLevel lastLevel;
    private static boolean cuePlayed;

    private TurningPointOmenRenderer() {}

    /** Invoked on the client logical main thread by the S2C payload handler. */
    public static void handlePayload(TurningPointOmenPayload payload) {
        var client = Minecraft.getInstance();
        if (client.level != lastLevel) clear();
        if (client.level == null || client.level.dimension() != Level.OVERWORLD) return;
        TIMELINE.accept(payload);
        if (!TIMELINE.active()) {
            clear();
            return;
        }
        lastLevel = client.level;
        if (payload.active()) focalPos = payload.focalPos();
    }

    public static void clear() {
        TIMELINE.clear();
        focalPos = BlockPos.ZERO;
        lastLevel = null;
        cuePlayed = false;
    }

    public static boolean active() {
        return lastLevel != null && lastLevel == Minecraft.getInstance().level && TIMELINE.active();
    }

    public static float intensity(float partialTick) {
        return TIMELINE.intensity(partialTick);
    }

    /**
     * Client-only sky color tinting invoked from {@code OmenSkyColorMixin} while any shader pack is active.
     * Smoothly blends vanilla sky color toward the day/night purple omen target (continuously interpolated across
     * dawn/dusk with zero hard jumps) and returns the exact original {@link Vec3} instance when inactive.
     */
    public static Vec3 tintSkyColor(ClientLevel level, float partialTick, Vec3 vanilla) {
        if (!ShaderPacks.active() || !TIMELINE.active() || level != lastLevel
                || level.dimension() != Level.OVERWORLD) {
            return vanilla;
        }
        float strength = intensity(partialTick);
        if (strength <= 0.001F) {
            return vanilla;
        }
        float daylight = daylight(level.getTimeOfDay(partialTick));
        return blendSkyColor(vanilla, strength, daylight);
    }

    static Vec3 blendSkyColor(Vec3 vanilla, float strength, float daylight) {
        float clampedStrength = Mth.clamp(strength, 0.0F, 1.0F);
        if (clampedStrength <= 0.001F) {
            return vanilla;
        }
        float day = Mth.clamp(daylight, 0.0F, 1.0F);
        Vec3 target = OmenShaderTuning.NIGHT_SKY.lerp(OmenShaderTuning.DAY_SKY, day);
        float maxMix = Mth.lerp(day, OmenShaderTuning.NIGHT_SKY_MIX, OmenShaderTuning.DAY_SKY_MIX);
        return vanilla.lerp(target, clampedStrength * maxMix);
    }

    /** Vanilla daylight curve from {@code Level.getTimeOfDay}, 1 by day and 0 by night. */
    static float daylight(float timeOfDay) {
        return Mth.clamp(Mth.cos(timeOfDay * Mth.TWO_PI) * 2.0F + 0.5F, 0.0F, 1.0F);
    }

    /**
     * Client-only cloud color tinting while the personal 028 sky omen is active.
     * Smoothly darkens vanilla clouds into murky purple-brown along the local omen timeline
     * and returns the exact original {@link Vec3} instance when inactive. Never mutates weather.
     */
    public static Vec3 tintCloudColor(ClientLevel level, float partialTick, Vec3 vanilla) {
        if (!TIMELINE.active() || level != lastLevel
                || level.dimension() != Level.OVERWORLD) {
            return vanilla;
        }
        float strength = intensity(partialTick);
        if (strength <= 0.001F) {
            return vanilla;
        }
        return blendCloudColor(vanilla, strength);
    }

    public static Vec3 blendCloudColor(Vec3 vanilla, float strength) {
        double mix = Mth.clamp(strength, 0.0F, 1.0F);
        if (mix <= 0.001) {
            return vanilla;
        }
        double luma = vanilla.x * 0.299 + vanilla.y * 0.587 + vanilla.z * 0.114;
        double dayScale = Mth.clamp(luma, 0.45, 1.0);
        double targetR = 0.25 * dayScale;
        double targetG = 0.13 * dayScale;
        double targetB = 0.17 * dayScale;
        return new Vec3(
                Mth.lerp(mix, vanilla.x, targetR),
                Mth.lerp(mix, vanilla.y, targetG),
                Mth.lerp(mix, vanilla.z, targetB));
    }

    @SubscribeEvent
    private static void onClientTick(ClientTickEvent.Post event) {
        if (!TIMELINE.active()) return;
        var client = Minecraft.getInstance();
        if (client.level == null || client.level != lastLevel || client.player == null
                || client.player.level() != lastLevel || !client.player.isAlive() || client.player.isSpectator()) {
            clear();
            return;
        }
        if (client.isPaused()) return;
        if (!TIMELINE.tick()) {
            clear();
            return;
        }
        if (!cuePlayed) {
            cuePlayed = true;
            client.getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.BEACON_AMBIENT, 0.55F, 0.28F));
        }
        float strength = intensity(0.0F);
        if (strength > 0.25F
                && client.player != null
                && client.options.particles().get() != ParticleStatus.MINIMAL
                && (TIMELINE.age() & 1) == 0) {
            var rng = client.level.random;
            int count = client.options.particles().get() == ParticleStatus.ALL ? 2 : 1;
            for (int i = 0; i < count; i++) {
                double angle = rng.nextDouble() * Mth.TWO_PI;
                double dist = 8.0 + rng.nextDouble() * 24.0;
                double px = client.player.getX() + Math.cos(angle) * dist;
                double py = client.player.getY() + 10.0 + rng.nextDouble() * 14.0;
                double pz = client.player.getZ() + Math.sin(angle) * dist;
                client.level.addParticle(ParticleTypes.WITCH, px, py, pz, 0.0, 0.03, 0.0);
            }
        }
    }

    @SubscribeEvent
    private static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        if (!TIMELINE.active() || Minecraft.getInstance().level != lastLevel) {
            return;
        }
        if (event.getCamera().getFluidInCamera() != FogType.NONE) {
            return;
        }
        float strength = intensity((float) event.getPartialTick());
        if (strength <= 0.001F) {
            return;
        }
        float mix = strength * 0.78F;
        event.setRed(Mth.lerp(mix, event.getRed(), 0.22F));
        event.setGreen(Mth.lerp(mix, event.getGreen(), 0.12F));
        event.setBlue(Mth.lerp(mix, event.getBlue(), 0.15F));
    }

    @SubscribeEvent
    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) {
            return;
        }
        if (ShaderPacks.shadowPass()) {
            return;
        }
        var client = Minecraft.getInstance();
        if (!TIMELINE.active() || client.level == null || client.level != lastLevel) {
            return;
        }
        if (event.getCamera().getFluidInCamera() != FogType.NONE) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float strength = intensity(partial);
        if (strength <= 0.002F) {
            return;
        }

        // Pure arithmetic direction toward Roa focalPos; never accesses or loads chunks.
        Vec3 camPos = event.getCamera().getPosition();
        double dx = focalPos.getX() + 0.5 - camPos.x;
        double dz = focalPos.getZ() + 0.5 - camPos.z;
        double hLen = Math.hypot(dx, dz);
        float focusDirX = hLen > 1.0 ? (float) (dx / hLen) : 0.0F;
        float focusDirZ = hLen > 1.0 ? (float) (dz / hLen) : 1.0F;

        float ageTicks = TIMELINE.age() + partial;
        Profile profile = ShaderPacks.profile();
        float clock = ageTicks * 0.0016F;
        // Keep the dome camera-relative using the matrix supplied at AFTER_SKY.
        Matrix4f viewMat = SCRATCH_VIEW_MAT.set(event.getModelViewMatrix());
        // Always use EffectBuffers.immediate() at AFTER_SKY so Iris never defers the sky dome past terrain.
        var buffers = EffectBuffers.immediate();

        if (profile == Profile.NONE) {
            emitTexturedDome(buffers.getBuffer(OmenTypes.BASE_DOME), viewMat, BASE_DOME_RADIUS,
                    strength, clock, focusDirX, focusDirZ, 1.0F, 1.0F, 0.96F, 1.0F, false, false);
            buffers.endBatch(OmenTypes.BASE_DOME);

            emitTexturedDome(buffers.getBuffer(OmenTypes.VEIN_DOME), viewMat, VEIN_DOME_RADIUS,
                    strength * 0.85F, -clock * 1.45F + 0.17F, focusDirX, focusDirZ, 1.12F, 1.0F, 0.96F, 1.0F, false, false);
            buffers.endBatch(OmenTypes.VEIN_DOME);
            return;
        }

        boolean complementary = profile == Profile.COMPLEMENTARY;
        float baseScale = complementary ? OmenShaderTuning.COMPLEMENTARY_BASE_ALPHA : 1.0F;
        float baseBoost = complementary ? OmenShaderTuning.COMPLEMENTARY_BASE_BOOST : 1.0F;
        RenderType baseType = EffectGlow.type(
                OmenTypes.BASE_DOME, OmenTypes.BASE_TEX, false, EffectGlow.Blend.COVER, false, true, baseBoost);
        emitTexturedDome(buffers.getBuffer(baseType), viewMat, BASE_DOME_RADIUS,
                strength * baseScale, clock, focusDirX, focusDirZ, 1.0F, 1.0F, 0.96F, 1.0F, false, false);
        buffers.endBatch(baseType);

        if (complementary) {
            // Subtle +/-10% ~4-second breathing (period 80 ticks), directional Roa focus without full-screen glare.
            float breath = 1.0F + 0.10F * Mth.sin(ageTicks * (Mth.TWO_PI / 80.0F));
            RenderType veinType = EffectGlow.type(
                    OmenTypes.VEIN_DOME, OmenTypes.VEIN_TEX, false, EffectGlow.Blend.GLOW, false, true,
                    OmenShaderTuning.COMPLEMENTARY_VEIN_BOOST);
            emitTexturedDome(buffers.getBuffer(veinType), viewMat, VEIN_DOME_RADIUS,
                    strength * 0.88F * breath, -clock * 1.45F + 0.17F, focusDirX, focusDirZ, 1.0F,
                    OmenShaderTuning.COMPLEMENTARY_VEIN_R, OmenShaderTuning.COMPLEMENTARY_VEIN_G,
                    OmenShaderTuning.COMPLEMENTARY_VEIN_B, true, true);
            buffers.endBatch(veinType);
        } else {
            RenderType veinType = EffectGlow.type(
                    OmenTypes.VEIN_DOME, OmenTypes.VEIN_TEX, false, EffectGlow.Blend.COVER, false, true, 1.0F);
            emitTexturedDome(buffers.getBuffer(veinType), viewMat, VEIN_DOME_RADIUS,
                    strength * OmenShaderTuning.OTHER_VEIN_ALPHA, -clock * 1.45F + 0.17F, focusDirX, focusDirZ,
                    1.12F, 1.0F, 0.96F, 1.0F, false, false);
            buffers.endBatch(veinType);
        }
    }

    private static void emitTexturedDome(
            VertexConsumer vc,
            Matrix4f mat,
            float radius,
            float strength,
            float uScroll,
            float focusDirX,
            float focusDirZ,
            float tintBoost,
            float tintR,
            float tintG,
            float tintB,
            boolean directionalContrast,
            boolean additive) {
        for (int s = 0; s < COL_COUNT; s++) {
            SCRATCH_COL_U[s] = DOME_U[s] + uScroll;
        }
        for (int r = 0; r < RING_COUNT; r++) {
            SCRATCH_RING_Y[r] = DOME_Y[r] * radius;
            float ringStrength = strength * DOME_ELEV_MASK[r];
            int rowBase = r * COL_COUNT;
            for (int s = 0; s < COL_COUNT; s++) {
                int idx = rowBase + s;
                float nx = DOME_NX[idx];
                float nz = DOME_NZ[idx];
                float cityAlign = Mth.clamp(nx * focusDirX + nz * focusDirZ, -1.0F, 1.0F) * 0.5F + 0.5F;
                float focusWeight = directionalContrast ? Mth.lerp(cityAlign, 0.65F, 1.25F) : (0.86F + 0.14F * cityAlign);
                float alpha = Mth.clamp(ringStrength * focusWeight, 0.0F, 1.0F);
                float shade = directionalContrast
                        ? Mth.clamp(Mth.lerp(cityAlign, 0.72F, 1.15F) * tintBoost, 0.0F, 1.0F)
                        : Mth.clamp((0.92F + 0.12F * cityAlign) * tintBoost, 0.0F, 1.0F);
                SCRATCH_X[idx] = nx * radius;
                SCRATCH_Z[idx] = nz * radius;
                SCRATCH_R[idx] = Mth.clamp(shade * tintR, 0.0F, 1.0F);
                SCRATCH_G[idx] = Mth.clamp(shade * tintG, 0.0F, 1.0F);
                SCRATCH_B[idx] = Mth.clamp(shade * tintB, 0.0F, 1.0F);
                SCRATCH_A[idx] = alpha;
            }
        }

        for (int r = 0; r < LAT_RINGS; r++) {
            int row0 = r * COL_COUNT;
            int row1 = row0 + COL_COUNT;
            float y0 = SCRATCH_RING_Y[r];
            float y1 = SCRATCH_RING_Y[r + 1];
            float v0 = DOME_V[r];
            float v1 = DOME_V[r + 1];

            for (int s = 0; s < LON_SEGMENTS; s++) {
                int i00 = row0 + s;
                int i10 = i00 + 1;
                int i01 = row1 + s;
                int i11 = i01 + 1;
                float u0 = SCRATCH_COL_U[s];
                float u1 = SCRATCH_COL_U[s + 1];

                if (additive) {
                    EffectGlow.glow(vc, mat, SCRATCH_X[i00], y0, SCRATCH_Z[i00], SCRATCH_R[i00], SCRATCH_G[i00], SCRATCH_B[i00], SCRATCH_A[i00], u0, v0);
                    EffectGlow.glow(vc, mat, SCRATCH_X[i10], y0, SCRATCH_Z[i10], SCRATCH_R[i10], SCRATCH_G[i10], SCRATCH_B[i10], SCRATCH_A[i10], u1, v0);
                    EffectGlow.glow(vc, mat, SCRATCH_X[i11], y1, SCRATCH_Z[i11], SCRATCH_R[i11], SCRATCH_G[i11], SCRATCH_B[i11], SCRATCH_A[i11], u1, v1);
                    EffectGlow.glow(vc, mat, SCRATCH_X[i01], y1, SCRATCH_Z[i01], SCRATCH_R[i01], SCRATCH_G[i01], SCRATCH_B[i01], SCRATCH_A[i01], u0, v1);
                } else {
                    EffectGlow.vertex(vc, mat, SCRATCH_X[i00], y0, SCRATCH_Z[i00], SCRATCH_R[i00], SCRATCH_G[i00], SCRATCH_B[i00], SCRATCH_A[i00], u0, v0);
                    EffectGlow.vertex(vc, mat, SCRATCH_X[i10], y0, SCRATCH_Z[i10], SCRATCH_R[i10], SCRATCH_G[i10], SCRATCH_B[i10], SCRATCH_A[i10], u1, v0);
                    EffectGlow.vertex(vc, mat, SCRATCH_X[i11], y1, SCRATCH_Z[i11], SCRATCH_R[i11], SCRATCH_G[i11], SCRATCH_B[i11], SCRATCH_A[i11], u1, v1);
                    EffectGlow.vertex(vc, mat, SCRATCH_X[i01], y1, SCRATCH_Z[i01], SCRATCH_R[i01], SCRATCH_G[i01], SCRATCH_B[i01], SCRATCH_A[i01], u0, v1);
                }
            }
        }
    }

    private static float smoothstep(float x) {
        return x * x * (3.0F - 2.0F * x);
    }

    @SubscribeEvent
    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    private static void onClone(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    @SubscribeEvent
    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide() && event.getLevel() == lastLevel) {
            clear();
        }
    }

    private static final class OmenTypes extends RenderType {
        private static final ResourceLocation BASE_TEX = ResourceLocation.fromNamespaceAndPath(
                JoblessReincarnation.MOD_ID, "textures/effect/omen/turning_point_sky_base.png");
        private static final ResourceLocation VEIN_TEX = ResourceLocation.fromNamespaceAndPath(
                JoblessReincarnation.MOD_ID, "textures/effect/omen/turning_point_sky_veins.png");

        static final RenderType BASE_DOME = make("base", BASE_TEX);
        static final RenderType VEIN_DOME = make("veins", VEIN_TEX);

        private static RenderType make(String suffix, ResourceLocation tex) {
            return create(
                    JoblessReincarnation.MOD_ID + "_turning_point_omen_" + suffix,
                    DefaultVertexFormat.POSITION_TEX_COLOR,
                    VertexFormat.Mode.QUADS,
                    2048,
                    false,
                    true,
                    CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionTexColorShader))
                            .setTextureState(new TextureStateShard(tex, true, false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setDepthTestState(NO_DEPTH_TEST)
                            .setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }

        private OmenTypes() {
            super("", DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 0, false, false, () -> {}, () -> {});
        }
    }
}
