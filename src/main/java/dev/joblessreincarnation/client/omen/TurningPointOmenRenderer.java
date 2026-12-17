package dev.joblessreincarnation.client.omen;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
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
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointOmenRenderer {
    public static final int FADE_IN_TICKS = OmenTimeline.IN;
    public static final int FADE_OUT_TICKS = OmenTimeline.OUT;
    private static final int LAT_RINGS = 20;
    private static final int LON_SEGMENTS = 48;
    private static final float BASE_DOME_RADIUS = 96.0F;
    private static final float VEIN_DOME_RADIUS = 92.0F;

    private static final OmenTimeline TIMELINE = new OmenTimeline();
    private static BlockPos focalPos = BlockPos.ZERO;
    private static @Nullable ClientLevel lastLevel;
    private static boolean cuePlayed;

    private TurningPointOmenRenderer() {}

    /** Invoked on the client logical main thread by the S2C payload handler. */
    public static void handlePayload(TurningPointOmenPayload payload) {
        var client = Minecraft.getInstance();
        if (client.level != lastLevel) clear();
        if (client.level == null || client.level.dimension() != net.minecraft.world.level.Level.OVERWORLD) return;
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

    public static float intensity(float partialTick) {
        return TIMELINE.intensity(partialTick);
    }

    /**
     * Client-only cloud color tinting while the personal 028 sky omen is active.
     * Smoothly darkens vanilla clouds into murky purple-brown along the local omen timeline
     * and returns the exact original {@link Vec3} instance when inactive. Never mutates weather.
     */
    public static Vec3 tintCloudColor(ClientLevel level, float partialTick, Vec3 vanilla) {
        if (!TIMELINE.active() || level != lastLevel
                || level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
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

        float clock = (TIMELINE.age() + partial) * 0.0016F;
        // Keep the dome camera-relative using the matrix supplied at AFTER_SKY.
        Matrix4f viewMat = new Matrix4f(event.getModelViewMatrix());
        var buffers = client.renderBuffers().bufferSource();

        emitTexturedDome(buffers.getBuffer(OmenTypes.BASE_DOME), viewMat, BASE_DOME_RADIUS,
                strength, clock, focusDirX, focusDirZ, 1.0F);
        buffers.endBatch(OmenTypes.BASE_DOME);

        emitTexturedDome(buffers.getBuffer(OmenTypes.VEIN_DOME), viewMat, VEIN_DOME_RADIUS,
                strength * 0.85F, -clock * 1.45F + 0.17F, focusDirX, focusDirZ, 1.12F);
        buffers.endBatch(OmenTypes.VEIN_DOME);
    }

    private static void emitTexturedDome(
            VertexConsumer vc,
            Matrix4f mat,
            float radius,
            float strength,
            float uScroll,
            float focusDirX,
            float focusDirZ,
            float tintBoost) {
        float minElev = -0.05F;
        float maxElev = Mth.HALF_PI;

        for (int r = 0; r < LAT_RINGS; r++) {
            float f0 = (float) r / LAT_RINGS;
            float f1 = (float) (r + 1) / LAT_RINGS;
            float e0 = Mth.lerp(f0, minElev, maxElev);
            float e1 = Mth.lerp(f1, minElev, maxElev);

            float y0 = Mth.sin(e0), c0 = Mth.cos(e0);
            float y1 = Mth.sin(e1), c1 = Mth.cos(e1);
            float v0 = 1.0F - f0;
            float v1 = 1.0F - f1;

            for (int s = 0; s < LON_SEGMENTS; s++) {
                float u0 = (float) s / LON_SEGMENTS;
                float u1 = (float) (s + 1) / LON_SEGMENTS;
                float a0 = u0 * Mth.TWO_PI;
                float a1 = u1 * Mth.TWO_PI;

                float x00 = c0 * Mth.cos(a0), z00 = c0 * Mth.sin(a0);
                float x10 = c0 * Mth.cos(a1), z10 = c0 * Mth.sin(a1);
                float x11 = c1 * Mth.cos(a1), z11 = c1 * Mth.sin(a1);
                float x01 = c1 * Mth.cos(a0), z01 = c1 * Mth.sin(a0);

                putDomeVertex(vc, mat, x00, y0, z00, radius, u0 + uScroll, v0, strength, focusDirX, focusDirZ, tintBoost);
                putDomeVertex(vc, mat, x10, y0, z10, radius, u1 + uScroll, v0, strength, focusDirX, focusDirZ, tintBoost);
                putDomeVertex(vc, mat, x11, y1, z11, radius, u1 + uScroll, v1, strength, focusDirX, focusDirZ, tintBoost);
                putDomeVertex(vc, mat, x01, y1, z01, radius, u0 + uScroll, v1, strength, focusDirX, focusDirZ, tintBoost);
            }
        }
    }

    private static void putDomeVertex(
            VertexConsumer vc,
            Matrix4f mat,
            float nx,
            float ny,
            float nz,
            float radius,
            float u,
            float v,
            float strength,
            float focusDirX,
            float focusDirZ,
            float tintBoost) {
        float cityAlign = Mth.clamp(nx * focusDirX + nz * focusDirZ, -1.0F, 1.0F) * 0.5F + 0.5F;
        float elevMask = smoothstep(Mth.clamp((ny + 0.03F) / 0.24F, 0.0F, 1.0F));
        float alpha = Mth.clamp(strength * elevMask * (0.86F + 0.14F * cityAlign), 0.0F, 1.0F);
        float shade = Mth.clamp((0.92F + 0.12F * cityAlign) * tintBoost, 0.0F, 1.0F);

        vc.addVertex(mat, nx * radius, ny * radius, nz * radius)
                .setUv(u, v)
                .setColor(shade, shade * 0.96F, shade, alpha);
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
