package dev.joblessreincarnation.client.monster;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Renders the ground-hugging ochre boundary ring for the local player's active Coyote Guard outpost preview or bout.
 *
 * <p>Rendering contract:
 * <ul>
 *   <li>Single client-side entry point {@link #receive(BlockPos, float, int)} invoked on the client main thread.</li>
 *   <li>Uses a monotonic client-owned tick counter ({@link ClientTickEvent.Post}) for display/expiry so server TPS
 *       dips and {@code SetTime} rollbacks never clear or blink the ring.</li>
 *   <li>Combines a 3-band flat ground ribbon with a 1.20-block tall upward-fading single-sided vertical rim
 *       (ochre base to light-gold mid fading to alpha 0 at the top; on downhill segments the rim base is lifted up to
 *       {@code centreGroundY - 0.20} capped at 5.0 blocks above local ground, tethered to the ground ribbon by a subtle
 *       alpha-90 skirt; {@link RenderType#entityTranslucent(ResourceLocation)} is already double-sided/no-cull, avoiding
 *       coplanar depth fighting) with a minimum block light of 7 on the ground ribbon and 10 on the vertical rim at night.</li>
 *   <li>Each ring segment renders strictly flat at its midpoint block's supporting ground height (never sloped across
 *       stairs/steps) and refreshes cached ground heights every 20 client ticks rather than scanning every frame.</li>
 *   <li>Shader hygiene: skips Iris shadow passes via {@link ShaderPacks#shadowPass()}, and under active shader packs
 *       draws the translucent vertical rim through colour-only {@link EffectGlow} + {@link EffectBuffers#immediate()}
 *       so the upward fade to alpha 0 never punches depth holes in shader fog or water. Unshaded output is unchanged.</li>
 * </ul>
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class DenRingRenderer {
    static final double FADE_IN_TICKS = 6.0;
    static final double FADE_OUT_TICKS = 12.0;
    static final long GROUND_REFRESH_TICKS = 20L;
    static final int MIN_BLOCK_LIGHT = 7;
    static final int MIN_WALL_BLOCK_LIGHT = 10;
    static final float RIM_WALL_HEIGHT = 1.20F;
    static final float RIM_WALL_MID_HEIGHT = 0.34F;
    static final float RIM_WALL_LIFT_DROP = 0.20F;
    static final float RIM_WALL_MAX_LIFT = 5.00F;
    static final int WALL_BOT_ALPHA = 236;
    static final int WALL_MID_ALPHA = 190;
    static final int WALL_SKIRT_ALPHA = 90;
    static final int WALL_FACES_PER_TIER = 1;
    static final double MAX_VISIBLE_DIST = 96.0;
    static final float DEFAULT_RADIUS = 18.0F;

    private static final float WALL_LIFT_EPSILON = 1.0E-4F;

    private static final int MIN_SEGMENTS = 36;
    private static final int MAX_SEGMENTS = 128;
    private static final int SCAN_BELOW = 6;
    private static final int SCAN_ABOVE = 8;
    private static final double BASE_LIFT_Y = 0.036;

    // Ground flat ribbon radial half-widths around radius (in blocks)
    private static final double OUTER_EDGE_HALF = 0.175;
    private static final double BODY_HALF = 0.110;
    private static final double STRIPE_HALF = 0.034;

    // World-lit matte ochre contrast palette (minimum block light 7 at night, zero pulsing)
    private static final int BORDER_R = 0x4B, BORDER_G = 0x30, BORDER_B = 0x18;
    private static final int BODY_R = 0xC8, BODY_G = 0x7A, BODY_B = 0x2A;
    private static final int STRIPE_R = 0xE8, STRIPE_G = 0xC6, STRIPE_B = 0x7D;

    // 1.20-block vertical gradient rim palette (ochre anchor -> light-gold mid #F0C878 -> soft fade to alpha 0;
    // peak channel 244/255 * EffectGlow.COVER_BOOST (1.2F) = 1.15 <= 4/3 Complementary pow1_5 cap)
    private static final int WALL_BOT_R = 0xC4, WALL_BOT_G = 0x75, WALL_BOT_B = 0x28;
    private static final int WALL_MID_R = 0xF0, WALL_MID_G = 0xC8, WALL_MID_B = 0x78;
    private static final int WALL_TOP_R = 0xF4, WALL_TOP_G = 0xD6, WALL_TOP_B = 0x92;

    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final BlockPos.MutableBlockPos SCRATCH_POS = new BlockPos.MutableBlockPos();

    private static final class ActiveRing {
        final BlockPos centre;
        final float radius;
        final ClientLevel level;
        final ResourceKey<Level> dimension;
        final UUID playerUuid;
        final long firstShownTick;
        long expiresAtTick;

        final int segments;
        final float[] cos0;
        final float[] sin0;
        final float[] cos1;
        final float[] sin1;
        final float[] cosMid;
        final float[] sinMid;
        final double[] segGroundY;
        final int[] segLight;
        double centreGroundY = Double.NaN;
        long nextGroundRefreshTick = Long.MIN_VALUE;

        ActiveRing(
                BlockPos centre,
                float radius,
                ClientLevel level,
                UUID playerUuid,
                long nowClientTick,
                int ticks) {
            this.centre = centre;
            this.radius = radius;
            this.level = level;
            this.dimension = level.dimension();
            this.playerUuid = playerUuid;
            this.firstShownTick = nowClientTick;
            this.expiresAtTick = nowClientTick + (long) ticks;

            this.segments = segmentCount(radius);
            this.cos0 = new float[segments];
            this.sin0 = new float[segments];
            this.cos1 = new float[segments];
            this.sin1 = new float[segments];
            this.cosMid = new float[segments];
            this.sinMid = new float[segments];
            this.segGroundY = new double[segments];
            this.segLight = new int[segments];
            Arrays.fill(this.segGroundY, Double.NaN);

            for (int i = 0; i < segments; i++) {
                double a0 = (Math.PI * 2.0 * i) / segments;
                double a1 = (Math.PI * 2.0 * (i + 1)) / segments;
                double am = segmentMidAngleRad(i, segments);
                cos0[i] = (float) Math.cos(a0);
                sin0[i] = (float) Math.sin(a0);
                cos1[i] = (float) Math.cos(a1);
                sin1[i] = (float) Math.sin(a1);
                cosMid[i] = (float) Math.cos(am);
                sinMid[i] = (float) Math.sin(am);
            }
        }
    }

    private static long clientTick;
    private static @Nullable ActiveRing active;

    private DenRingRenderer() {}

    /**
     * Updates or clears the local player's ground boundary ring. Must be called on the client main thread.
     *
     * @param centre den center block; ring center is {@code (centre.x + 0.5, centre.y, centre.z + 0.5)}
     * @param radius arena radius in blocks (e.g. {@code 18.0F})
     * @param ticks  remaining display ticks ({@code <= 0} clears immediately)
     */
    public static void receive(@Nullable BlockPos centre, float radius, int ticks) {
        if (!isValidInput(centre, radius, ticks)) {
            active = null;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            active = null;
            return;
        }
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (!Level.OVERWORLD.equals(level.dimension())) {
            active = null;
            return;
        }
        long now = clientTick;
        BlockPos immutableCentre = centre.immutable();
        ActiveRing current = active;
        if (current != null
                && current.level == level
                && current.playerUuid.equals(player.getUUID())
                && current.centre.equals(immutableCentre)
                && Math.abs(current.radius - radius) < 1e-3F
                && now < current.expiresAtTick) {
            // Preserve firstShownTick and cached terrain across periodic 20-tick renewals (zero blinking).
            current.expiresAtTick = now + (long) ticks;
            return;
        }
        active = new ActiveRing(immutableCentre, radius, level, player.getUUID(), now, ticks);
    }

    static void clear() {
        active = null;
    }

    static boolean isValidInput(@Nullable BlockPos centre, float radius, int ticks) {
        return centre != null && ticks > 0 && Float.isFinite(radius) && radius > 0.0F;
    }

    static int segmentCount(float radius) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return MIN_SEGMENTS;
        }
        int est = (int) Math.ceil(radius * 5.5);
        int clamped = Math.clamp(est, MIN_SEGMENTS, MAX_SEGMENTS);
        return (clamped + 3) & ~3;
    }

    static double segmentMidAngleRad(int index, int segments) {
        return (Math.PI * 2.0 * (index + 0.5)) / segments;
    }

    static double ringPointX(BlockPos centre, double radius, double angleRad) {
        return (centre.getX() + 0.5) + Math.cos(angleRad) * radius;
    }

    static double ringPointZ(BlockPos centre, double radius, double angleRad) {
        return (centre.getZ() + 0.5) + Math.sin(angleRad) * radius;
    }

    /** Enforces a minimum block light of 7 at night while preserving brighter sky or block light. */
    static int applyMinBlockLight(int packedLight) {
        int block = Math.max(MIN_BLOCK_LIGHT, LightTexture.block(packedLight));
        int sky = LightTexture.sky(packedLight);
        return LightTexture.pack(block, sky);
    }

    /** Enforces a minimum block light of 10 on the vertical rim at night without altering the ground ribbon. */
    static int applyMinWallBlockLight(int packedLight) {
        int block = Math.max(MIN_WALL_BLOCK_LIGHT, LightTexture.block(packedLight));
        int sky = LightTexture.sky(packedLight);
        return LightTexture.pack(block, sky);
    }

    /**
     * Computes how far a downhill segment lifts the 1.20-block rim base above {@code segGroundY} so the rim stays
     * visible over a downhill brow: {@code clamp((centreGroundY - 0.20) - segGroundY, 0, 5)}. Flat, uphill, or
     * missing-ground cases return {@code 0}.
     */
    static float wallLift(double segGroundY, double centreGroundY) {
        if (!Double.isFinite(segGroundY) || !Double.isFinite(centreGroundY)) {
            return 0.0F;
        }
        double lift = (centreGroundY - RIM_WALL_LIFT_DROP) - segGroundY;
        if (!Double.isFinite(lift) || lift <= 0.0) {
            return 0.0F;
        }
        if (lift > RIM_WALL_MAX_LIFT) {
            lift = RIM_WALL_MAX_LIFT;
        }
        return (float) lift;
    }

    /** Returns true only when a downhill segment needs a non-degenerate grounded skirt below the lifted rim. */
    static boolean hasWallSkirt(float wallLift) {
        return Float.isFinite(wallLift) && wallLift > WALL_LIFT_EPSILON;
    }

    static boolean needsGroundRefresh(long nextRefreshTick, long nowClientTick) {
        return nowClientTick >= nextRefreshTick;
    }

    /** Smooth fade-in and fade-out on the monotonic client tick counter (zero flashing while active). */
    static float fadeAlpha(long firstShown, long expiresAt, long nowClientTick, float partialTick) {
        double t = (double) nowClientTick + (double) Math.clamp(partialTick, 0.0F, 1.0F);
        double elapsed = t - (double) firstShown;
        double remaining = (double) expiresAt - t;
        if (elapsed < 0.0 || remaining <= 0.0) {
            return 0.0F;
        }
        float fadeIn = (float) Math.clamp(elapsed / FADE_IN_TICKS, 0.0, 1.0);
        float fadeOut = (float) Math.clamp(remaining / FADE_OUT_TICKS, 0.0, 1.0);
        return Math.min(fadeIn, fadeOut);
    }

    static boolean shouldAutoClear(
            boolean isOverworld,
            boolean sameLevel,
            boolean samePlayer,
            long expiresAtClientTick,
            long nowClientTick) {
        if (!isOverworld || !sameLevel || !samePlayer) {
            return true;
        }
        return nowClientTick >= expiresAtClientTick;
    }

    @SubscribeEvent
    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isPaused()) {
            clientTick++;
        }
        ActiveRing ring = active;
        if (ring == null) {
            return;
        }
        if (mc == null || mc.level == null || mc.player == null) {
            active = null;
            return;
        }
        if (shouldAutoClear(
                Level.OVERWORLD.equals(mc.level.dimension()),
                mc.level == ring.level && ring.dimension.equals(mc.level.dimension()),
                mc.player.getUUID().equals(ring.playerUuid),
                ring.expiresAtTick,
                clientTick)) {
            active = null;
        }
    }

    @SubscribeEvent
    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    private static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        clear();
    }

    @SubscribeEvent
    private static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (ShaderPacks.shadowPass()) {
            return;
        }
        ActiveRing ring = active;
        if (ring == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) {
            active = null;
            return;
        }
        long now = clientTick;
        if (shouldAutoClear(
                Level.OVERWORLD.equals(level.dimension()),
                level == ring.level && ring.dimension.equals(level.dimension()),
                player.getUUID().equals(ring.playerUuid),
                ring.expiresAtTick,
                now)) {
            active = null;
            return;
        }

        float partialTick = mc.isPaused() ? 0.0F : event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float alphaScale = fadeAlpha(ring.firstShownTick, ring.expiresAtTick, now, partialTick);
        if (alphaScale <= 0.01F) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        double cx = ring.centre.getX() + 0.5;
        double cy = ring.centre.getY();
        double cz = ring.centre.getZ() + 0.5;
        double distSq = (cx - camera.x) * (cx - camera.x) + (cz - camera.z) * (cz - camera.z);
        double maxDist = MAX_VISIBLE_DIST + ring.radius;
        if (distSq > maxDist * maxDist) {
            return;
        }

        // Rescan per-segment midpoint ground heights & lighting at most once every 20 client ticks
        if (needsGroundRefresh(ring.nextGroundRefreshTick, now)) {
            refreshGroundSamples(level, ring);
            ring.nextGroundRefreshTick = now + GROUND_REFRESH_TICKS;
        }

        PoseStack pose = event.getPoseStack();
        boolean shaded = ShaderPacks.active();
        var groundBuffers = mc.renderBuffers().bufferSource();
        RenderType groundType = RenderType.entityTranslucent(WHITE);
        VertexConsumer groundConsumer = groundBuffers.getBuffer(groundType);

        int borderA = Math.clamp(Math.round(220.0F * alphaScale), 1, 255);
        int bodyA = Math.clamp(Math.round(230.0F * alphaScale), 1, 255);
        int stripeA = Math.clamp(Math.round(225.0F * alphaScale), 1, 255);
        int wallBotA = Math.clamp(Math.round((float) WALL_BOT_ALPHA * alphaScale), 1, 255);
        int wallMidA = Math.clamp(Math.round((float) WALL_MID_ALPHA * alphaScale), 1, 255);
        int wallSkirtA = Math.clamp(Math.round((float) WALL_SKIRT_ALPHA * alphaScale), 1, 255);

        pose.pushPose();
        try {
            pose.translate(cx - camera.x, cy - camera.y, cz - camera.z);
            PoseStack.Pose mat = pose.last();

            int segments = ring.segments;
            for (int i = 0; i < segments; i++) {
                double y = ring.segGroundY[i];
                if (!Double.isFinite(y)) {
                    continue;
                }
                float c0 = ring.cos0[i];
                float s0 = ring.sin0[i];
                float c1 = ring.cos1[i];
                float s1 = ring.sin1[i];
                float cm = ring.cosMid[i];
                float sm = ring.sinMid[i];
                // Strictly flat at midpoint block height so segments never cut diagonally into steps
                float ly = (float) (y + BASE_LIFT_Y - cy);
                int light = ring.segLight[i];

                // 1. Flat ground ribbon: dark umber-ochre edges (white salt) + ochre body + pale sand core (red earth)
                emitFlatBandSegment(mat, groundConsumer, light, c0, s0, c1, s1, ly,
                        ring.radius + BODY_HALF, ring.radius + OUTER_EDGE_HALF,
                        BORDER_R, BORDER_G, BORDER_B, borderA);
                emitFlatBandSegment(mat, groundConsumer, light, c0, s0, c1, s1, ly,
                        ring.radius - OUTER_EDGE_HALF, ring.radius - BODY_HALF,
                        BORDER_R, BORDER_G, BORDER_B, borderA);

                emitFlatBandSegment(mat, groundConsumer, light, c0, s0, c1, s1, ly,
                        ring.radius + STRIPE_HALF, ring.radius + BODY_HALF,
                        BODY_R, BODY_G, BODY_B, bodyA);
                emitFlatBandSegment(mat, groundConsumer, light, c0, s0, c1, s1, ly,
                        ring.radius - BODY_HALF, ring.radius - STRIPE_HALF,
                        BODY_R, BODY_G, BODY_B, bodyA);

                emitFlatBandSegment(mat, groundConsumer, light, c0, s0, c1, s1, ly,
                        ring.radius - STRIPE_HALF, ring.radius + STRIPE_HALF,
                        STRIPE_R, STRIPE_G, STRIPE_B, stripeA);

                // 2. Unshaded path draws the 1.20-block gradient rim (plus grounded skirt on downhill segments)
                //    in the same entityTranslucent batch.
                if (!shaded) {
                    float x0 = c0 * ring.radius;
                    float z0 = s0 * ring.radius;
                    float x1 = c1 * ring.radius;
                    float z1 = s1 * ring.radius;
                    float lift = wallLift(y, ring.centreGroundY);
                    boolean hasSkirt = hasWallSkirt(lift);
                    float wallBase = hasSkirt ? (ly + lift) : ly;
                    float yMid = wallBase + RIM_WALL_MID_HEIGHT;
                    float yTop = wallBase + RIM_WALL_HEIGHT;
                    int wallLight = applyMinWallBlockLight(light);
                    if (hasSkirt) {
                        emitGradientWall(mat, groundConsumer, wallLight, x0, z0, x1, z1, ly, wallBase, cm, sm,
                                WALL_BOT_R, WALL_BOT_G, WALL_BOT_B, wallSkirtA,
                                WALL_BOT_R, WALL_BOT_G, WALL_BOT_B, wallSkirtA);
                    }
                    emitGradientWall(mat, groundConsumer, wallLight, x0, z0, x1, z1, wallBase, yMid, cm, sm,
                            WALL_BOT_R, WALL_BOT_G, WALL_BOT_B, wallBotA,
                            WALL_MID_R, WALL_MID_G, WALL_MID_B, wallMidA);
                    emitGradientWall(mat, groundConsumer, wallLight, x0, z0, x1, z1, yMid, yTop, cm, sm,
                            WALL_MID_R, WALL_MID_G, WALL_MID_B, wallMidA,
                            WALL_TOP_R, WALL_TOP_G, WALL_TOP_B, 0);
                }
            }

            // Subtle inward ground notch ticks at the 8 compass bearings
            int notchStep = Math.max(1, segments / 8);
            for (int i = 0; i < segments; i += notchStep) {
                double y = ring.segGroundY[i];
                if (!Double.isFinite(y)) {
                    continue;
                }
                double ang = segmentMidAngleRad(i, segments);
                double halfAng = 0.008;
                float c0 = (float) Math.cos(ang - halfAng);
                float s0 = (float) Math.sin(ang - halfAng);
                float c1 = (float) Math.cos(ang + halfAng);
                float s1 = (float) Math.sin(ang + halfAng);
                float ly = (float) (y + BASE_LIFT_Y + 0.003 - cy);
                emitFlatBandSegment(mat, groundConsumer, ring.segLight[i], c0, s0, c1, s1, ly,
                        ring.radius - OUTER_EDGE_HALF - 0.30, ring.radius - OUTER_EDGE_HALF,
                        STRIPE_R, STRIPE_G, STRIPE_B, stripeA);
            }

            groundBuffers.endBatch(groundType);

            // Under active shader packs, draw the vertical rim through colour-only EffectGlow so it never writes
            // depth into volumetric fog/water and fades cleanly to 0 at the top.
            if (shaded) {
                var rimBuffers = EffectBuffers.immediate();
                RenderType rimType = EffectGlow.type(groundType, null, true, false, EffectGlow.COVER_BOOST);
                VertexConsumer rimConsumer = rimBuffers.getBuffer(rimType);
                Matrix4f matrix = mat.pose();
                int skirtArgb = argb(wallSkirtA, WALL_BOT_R, WALL_BOT_G, WALL_BOT_B);
                int botArgb = argb(wallBotA, WALL_BOT_R, WALL_BOT_G, WALL_BOT_B);
                int midArgb = argb(wallMidA, WALL_MID_R, WALL_MID_G, WALL_MID_B);
                int topArgb = argb(0, WALL_TOP_R, WALL_TOP_G, WALL_TOP_B);
                for (int i = 0; i < segments; i++) {
                    double y = ring.segGroundY[i];
                    if (!Double.isFinite(y)) {
                        continue;
                    }
                    float ly = (float) (y + BASE_LIFT_Y - cy);
                    float x0 = ring.cos0[i] * ring.radius;
                    float z0 = ring.sin0[i] * ring.radius;
                    float x1 = ring.cos1[i] * ring.radius;
                    float z1 = ring.sin1[i] * ring.radius;
                    float lift = wallLift(y, ring.centreGroundY);
                    boolean hasSkirt = hasWallSkirt(lift);
                    float wallBase = hasSkirt ? (ly + lift) : ly;
                    float yMid = wallBase + RIM_WALL_MID_HEIGHT;
                    float yTop = wallBase + RIM_WALL_HEIGHT;
                    int wallLight = applyMinWallBlockLight(ring.segLight[i]);
                    if (hasSkirt) {
                        emitShadedGradientWall(matrix, rimConsumer, wallLight, x0, z0, x1, z1, ly, wallBase, skirtArgb, skirtArgb);
                    }
                    emitShadedGradientWall(matrix, rimConsumer, wallLight, x0, z0, x1, z1, wallBase, yMid, botArgb, midArgb);
                    emitShadedGradientWall(matrix, rimConsumer, wallLight, x0, z0, x1, z1, yMid, yTop, midArgb, topArgb);
                }
                rimBuffers.endBatch(rimType);
            }
        } finally {
            pose.popPose();
        }
    }

    private static int argb(int a, int r, int g, int b) {
        return (Math.clamp(a, 0, 255) << 24)
                | (Math.clamp(r, 0, 255) << 16)
                | (Math.clamp(g, 0, 255) << 8)
                | Math.clamp(b, 0, 255);
    }

    private static void emitShadedGradientWall(
            Matrix4f mat,
            VertexConsumer consumer,
            int light,
            float x0, float z0, float x1, float z1,
            float yBot, float yTop,
            int botArgb, int topArgb) {
        EffectGlow.lit(consumer, mat, x0, yBot, z0, botArgb, 0.5F, 0.5F, light);
        EffectGlow.lit(consumer, mat, x1, yBot, z1, botArgb, 0.5F, 0.5F, light);
        EffectGlow.lit(consumer, mat, x1, yTop, z1, topArgb, 0.5F, 0.5F, light);
        EffectGlow.lit(consumer, mat, x0, yTop, z0, topArgb, 0.5F, 0.5F, light);
    }

    private static void refreshGroundSamples(ClientLevel level, ActiveRing ring) {
        int refY = ring.centre.getY();
        ring.centreGroundY = findRingGroundY(level, ring.centre.getX(), refY, ring.centre.getZ(), SCRATCH_POS);
        int segments = ring.segments;
        for (int i = 0; i < segments; i++) {
            double mx = (ring.centre.getX() + 0.5) + ring.cosMid[i] * ring.radius;
            double mz = (ring.centre.getZ() + 0.5) + ring.sinMid[i] * ring.radius;
            int bx = Mth.floor(mx);
            int bz = Mth.floor(mz);
            double groundY = findRingGroundY(level, bx, refY, bz, SCRATCH_POS);
            ring.segGroundY[i] = groundY;
            if (Double.isFinite(groundY)) {
                SCRATCH_POS.set(bx, Mth.floor(groundY + 0.1), bz);
                ring.segLight[i] = applyMinBlockLight(LevelRenderer.getLightColor(level, SCRATCH_POS));
            }
        }
    }

    /** Finds the solid non-liquid walkable ground top closest to {@code refY} in column {@code (bx, bz)}. */
    private static double findRingGroundY(
            ClientLevel level,
            int bx,
            int refY,
            int bz,
            BlockPos.MutableBlockPos scratch) {
        double bestY = Double.NaN;
        double bestDelta = Double.POSITIVE_INFINITY;
        for (int dy = -SCAN_BELOW; dy <= SCAN_ABOVE; dy++) {
            int y = refY + dy;
            scratch.set(bx, y, bz);
            BlockState state = level.getBlockState(scratch);
            if (!state.getFluidState().isEmpty()) {
                continue;
            }
            VoxelShape shape = state.getCollisionShape(level, scratch);
            if (shape.isEmpty()) {
                continue;
            }
            scratch.set(bx, y + 1, bz);
            BlockState above = level.getBlockState(scratch);
            if (!above.getFluidState().isEmpty()) {
                continue;
            }
            VoxelShape aboveShape = above.getCollisionShape(level, scratch);
            if (!aboveShape.isEmpty() && aboveShape.min(Direction.Axis.Y) < 0.25) {
                continue;
            }
            double top = y + shape.max(Direction.Axis.Y);
            double delta = Math.abs(top - refY);
            if (delta < bestDelta) {
                bestDelta = delta;
                bestY = top;
            }
        }
        return bestY;
    }

    private static void emitFlatBandSegment(
            PoseStack.Pose mat,
            VertexConsumer consumer,
            int light,
            float c0,
            float s0,
            float c1,
            float s1,
            float y,
            double rInner,
            double rOuter,
            int r,
            int g,
            int b,
            int a) {
        float ri = (float) rInner;
        float ro = (float) rOuter;
        float ix0 = c0 * ri, iz0 = s0 * ri;
        float ox0 = c0 * ro, oz0 = s0 * ro;
        float ox1 = c1 * ro, oz1 = s1 * ro;
        float ix1 = c1 * ri, iz1 = s1 * ri;
        // This way round the corners face up; Iris goes by them, not by the normal written here.
        consumer.addVertex(mat, ix0, y, iz0).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, ix1, y, iz1).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, ox1, y, oz1).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, ox0, y, oz0).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
    }

    private static void emitGradientWall(
            PoseStack.Pose mat,
            VertexConsumer consumer,
            int light,
            float x0,
            float z0,
            float x1,
            float z1,
            float yBot,
            float yTop,
            float nx,
            float nz,
            int br,
            int bg,
            int bb,
            int ba,
            int tr,
            int tg,
            int tb,
            int ta) {
        // Single quad per tier: RenderType.entityTranslucent disables backface culling, so one face avoids Z-fighting
        float nScale = 0.9438F;
        float ny = 0.3304F;
        float onx = nx * nScale;
        float onz = nz * nScale;
        consumer.addVertex(mat, x0, yBot, z0).setColor(br, bg, bb, ba).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, onx, ny, onz);
        consumer.addVertex(mat, x1, yBot, z1).setColor(br, bg, bb, ba).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, onx, ny, onz);
        consumer.addVertex(mat, x1, yTop, z1).setColor(tr, tg, tb, ta).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, onx, ny, onz);
        consumer.addVertex(mat, x0, yTop, z0).setColor(tr, tg, tb, ta).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, onx, ny, onz);
    }
}
