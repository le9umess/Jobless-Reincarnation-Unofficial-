package dev.joblessreincarnation.client.monster;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.encounter.acid.AcidVisuals;
import dev.joblessreincarnation.encounter.acid.AcidVisuals.Flight;
import dev.joblessreincarnation.encounter.acid.AcidVisuals.Patch;
import dev.joblessreincarnation.encounter.acid.AcidWolfEntity;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

/**
 * World-stage renderer for {@link AcidWolfEntity} spit blobs and ground acid puddles using {@link AcidVisuals}.
 *
 * <p>Renders independently of entity frustum culling in {@link RenderLevelStageEvent.Stage#AFTER_TRANSLUCENT_BLOCKS}
 * so puddles and incoming spit remain visible even when the wolf is behind the camera (up to 48 blocks away).
 *
 * <p>Visual contrast contract:
 * <ul>
 *   <li>Uses world-lit {@link RenderType#entityTranslucent(ResourceLocation)} with zero emissive glow or flashing.</li>
 *   <li>Puddles layer a dark charcoal-olive outer rim ({@code #3A4322}, unmistakable on pale white salt), an inner
 *       pale froth reaction band ({@code #B6BE6A}, unmistakable on dark terracotta red earth), and a matte acid-olive
 *       pool ({@code #7B8B34}) with slow non-flashing surface flecks.</li>
 *   <li>Clips puddles strictly onto supporting solid non-water block tops in 0.25-block sub-cells so they conform to
 *       steps and slabs without floating off ledges or stretching down cliffs.</li>
 * </ul>
 *
 * <p>Performance and shader hygiene:
 * <ul>
 *   <li>Skips Iris shadow passes via {@link ShaderPacks#shadowPass()} so puddles never double-render or cast artifacts.</li>
 *   <li>Caches per-patch invariant sub-cell geometry (radial distances, scalloped base radii, mottle flags) once per
 *       patch lifetime, and refreshes column support heights and packed light at most every {@link #SUPPORT_REFRESH_TICKS}
 *       ticks (staggered per patch), eliminating ~130-200 world/light queries and 256+ trig evaluations per puddle every frame.</li>
 * </ul>
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class AcidVisualsRenderer {
    static final double PATCH_RADIUS = 1.5;
    static final double PATCH_LIFETIME_TICKS = 100.0;
    static final double PATCH_FADE_IN_TICKS = 3.0;
    static final double PATCH_FADE_OUT_TICKS = 8.0;
    static final double MAX_RENDER_DIST = 48.0;
    static final double MAX_RENDER_DIST_SQ = MAX_RENDER_DIST * MAX_RENDER_DIST;
    static final double MAX_WOLF_SCAN_DIST_SQ = 72.0 * 72.0;
    /** Maximum ticks between terrain support & light refreshes per puddle (<= 5 ticks so broken blocks vanish <= 0.25s). */
    static final int SUPPORT_REFRESH_TICKS = 5;
    private static final int MAX_CACHED_PATCHES = 64;

    private static final int SUB_CELLS = 4;
    private static final double CELL_STEP = 1.0 / SUB_CELLS;
    private static final double BASE_LIFT_Y = 0.024;
    private static final double MIN_GROUND_DELTA = -0.85;
    private static final double MAX_GROUND_DELTA = 0.65;
    private static final int[] SUPPORT_DY = {0, -1, 1};

    // World-lit matte palette: high-contrast dark rim for white salt + pale reaction ring for red earth
    private static final int RIM_R = 0x3A, RIM_G = 0x43, RIM_B = 0x22;
    private static final int RING_R = 0xB6, RING_G = 0xBE, RING_B = 0x6A;
    private static final int CORE_R = 0x7B, CORE_G = 0x8B, CORE_B = 0x34;
    private static final int MOTTLE_R = 0x69, MOTTLE_G = 0x78, MOTTLE_B = 0x2C;
    private static final int FLECK_R = 0xC6, FLECK_G = 0xCC, FLECK_B = 0x7C;

    private static final int BLOB_SHELL_R = 0x4C, BLOB_SHELL_G = 0x58, BLOB_SHELL_B = 0x24;
    private static final int BLOB_CORE_R = 0xB6, BLOB_CORE_G = 0xBE, BLOB_CORE_B = 0x6A;

    // 1.5x enlarged spit globule with short muzzle-exit scale-in
    static final float BLOB_SHELL_HW = 0.1725F;
    static final float BLOB_SHELL_HH = 0.1575F;
    static final float BLOB_SHELL_HL = 0.2625F;
    static final float BLOB_CORE_HW = 0.1125F;
    static final float BLOB_CORE_HH = 0.1875F;
    static final float BLOB_CORE_HL = 0.1800F;
    static final float BLOB_MUZZLE_MIN_SCALE = 0.42F;
    static final double BLOB_EXPAND_DISTANCE = 0.28;

    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final BlockPos.MutableBlockPos SCRATCH_POS = new BlockPos.MutableBlockPos();
    private static final Map<Long, CachedPatch> PATCH_CACHE = new LinkedHashMap<>(MAX_CACHED_PATCHES + 1, 0.75F, true);
    private static @Nullable ClientLevel cachedLevel;
    private static long lastPruneTick = Long.MIN_VALUE;

    private AcidVisualsRenderer() {}

    static void clearCache() {
        PATCH_CACHE.clear();
        cachedLevel = null;
        lastPruneTick = Long.MIN_VALUE;
    }

    @SubscribeEvent
    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearCache();
    }

    @SubscribeEvent
    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide() && event.getLevel() == cachedLevel) {
            clearCache();
        }
    }

    @SubscribeEvent
    private static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (ShaderPacks.shadowPass()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (level != cachedLevel) {
            clearCache();
            cachedLevel = level;
        }

        Vec3 camera = event.getCamera().getPosition();
        long gameTime = level.getGameTime();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        RenderType renderType = null;
        VertexConsumer consumer = null;

        if (!PATCH_CACHE.isEmpty() && (lastPruneTick == Long.MIN_VALUE || gameTime - lastPruneTick >= 20L || gameTime < lastPruneTick)) {
            pruneExpiredCache(gameTime);
            lastPruneTick = gameTime;
        }

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof AcidWolfEntity wolf) || wolf.isRemoved()) {
                continue;
            }
            if (wolf.distanceToSqr(camera.x, camera.y, camera.z) > MAX_WOLF_SCAN_DIST_SQ) {
                continue;
            }

            Flight flight = AcidVisuals.flight(wolf);
            if (flight != null) {
                double progress = flightProgress(flight, gameTime, partialTick);
                if (progress >= 0.0 && progress <= 1.0) {
                    Vec3 pos = flightPosition(flight, progress);
                    if (pos.distanceToSqr(camera) <= MAX_RENDER_DIST_SQ) {
                        if (consumer == null) {
                            renderType = RenderType.entityTranslucent(WHITE);
                            consumer = buffers.getBuffer(renderType);
                        }
                        renderFlightBlob(level, pose, consumer, camera, flight, pos, progress, SCRATCH_POS);
                    }
                }
            }

            List<Patch> patches = AcidVisuals.patches(wolf);
            if (patches != null && !patches.isEmpty()) {
                for (int i = 0; i < patches.size(); i++) {
                    Patch patch = patches.get(i);
                    if (patch == null) {
                        continue;
                    }
                    float alphaScale = patchAlphaScale(patch, gameTime, partialTick);
                    if (alphaScale <= 0.01F) {
                        continue;
                    }
                    Vec3 centre = patch.centre();
                    if (centre.distanceToSqr(camera) > MAX_RENDER_DIST_SQ) {
                        continue;
                    }
                    if (consumer == null) {
                        renderType = RenderType.entityTranslucent(WHITE);
                        consumer = buffers.getBuffer(renderType);
                    }
                    renderGroundPatch(level, pose, consumer, camera, patch, alphaScale, gameTime, partialTick, SCRATCH_POS);
                }
            }
        }

        if (consumer != null && renderType != null) {
            buffers.endBatch(renderType);
        }
    }

    private static void pruneExpiredCache(long gameTime) {
        Iterator<Map.Entry<Long, CachedPatch>> it = PATCH_CACHE.entrySet().iterator();
        while (it.hasNext()) {
            CachedPatch entry = it.next().getValue();
            long age = gameTime - entry.born;
            if (age < -2L || age >= (long) PATCH_LIFETIME_TICKS + 4L) {
                it.remove();
            }
        }
    }

    /** Returns normalized linear flight progress in [0, 1], or -1 if outside the active flight window. */
    static double flightProgress(Flight flight, long gameTime, float partialTick) {
        if (flight == null || flight.ticks() <= 0) {
            return -1.0;
        }
        double age = (double) (gameTime - flight.born()) + (double) partialTick;
        if (age < 0.0 || age > (double) flight.ticks() + 0.5) {
            return -1.0;
        }
        return Math.clamp(age / (double) flight.ticks(), 0.0, 1.0);
    }

    static Vec3 flightPosition(Flight flight, double progress) {
        return flight.from().lerp(flight.to(), Math.clamp(progress, 0.0, 1.0));
    }

    /**
     * Scales the visible spit globule up from {@link #BLOB_MUZZLE_MIN_SCALE} at jaw exit to full size
     * over {@link #BLOB_EXPAND_DISTANCE} blocks so the enlarged globule clears the wolf's lips at T0.
     */
    static float flightBlobScale(double traveledBlocks) {
        if (!Double.isFinite(traveledBlocks) || traveledBlocks <= 0.0) {
            return BLOB_MUZZLE_MIN_SCALE;
        }
        double t = Math.clamp(traveledBlocks / BLOB_EXPAND_DISTANCE, 0.0, 1.0);
        return (float) (BLOB_MUZZLE_MIN_SCALE + (1.0 - BLOB_MUZZLE_MIN_SCALE) * t);
    }

    /** Smooth fade-in (3t) and fade-out (last 8t) over the 100-tick patch lifetime. */
    static float patchAlphaScale(Patch patch, long gameTime, float partialTick) {
        double age = (double) (gameTime - patch.born()) + (double) partialTick;
        if (age < 0.0 || age >= PATCH_LIFETIME_TICKS) {
            return 0.0F;
        }
        float fadeIn = (float) Math.clamp(age / PATCH_FADE_IN_TICKS, 0.0, 1.0);
        double remaining = PATCH_LIFETIME_TICKS - age;
        float fadeOut = (float) Math.clamp(remaining / PATCH_FADE_OUT_TICKS, 0.0, 1.0);
        return Math.min(fadeIn, fadeOut);
    }

    /** Deterministic scalloped outer radius around PATCH_RADIUS (1.5 blocks), staying close to the hazard edge. */
    static double scallopedRadius(long seed, double angleRad, float scaleFactor) {
        double p1 = ((seed & 255L) / 255.0) * (Math.PI * 2.0);
        double p2 = (((seed >>> 8) & 255L) / 255.0) * (Math.PI * 2.0);
        double p3 = (((seed >>> 16) & 255L) / 255.0) * (Math.PI * 2.0);
        double wave = 0.945
                + 0.040 * Math.cos(3.0 * angleRad + p1)
                + 0.028 * Math.sin(5.0 * angleRad + p2)
                + 0.018 * Math.cos(7.0 * angleRad + p3);
        return PATCH_RADIUS * wave * scaleFactor;
    }

    static long patchSeed(Patch patch) {
        long h = patch.born() * 0x9E3779B97F4A7C15L;
        h ^= Double.doubleToLongBits(Math.floor(patch.centre().x * 4.0)) * 0xBF58476D1CE4E5B9L;
        h ^= Double.doubleToLongBits(Math.floor(patch.centre().z * 4.0)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /** Classifies normalized radial position: 2 = dark outer rim, 1 = pale reaction ring, 0 = olive pool core. */
    static int puddleBand(double normalizedRadius) {
        if (normalizedRadius >= 0.80) {
            return 2;
        }
        if (normalizedRadius >= 0.67) {
            return 1;
        }
        return 0;
    }

    private static void renderFlightBlob(
            ClientLevel level,
            PoseStack pose,
            VertexConsumer consumer,
            Vec3 camera,
            Flight flight,
            Vec3 pos,
            double progress,
            BlockPos.MutableBlockPos scratchPos) {
        Vec3 delta = flight.to().subtract(flight.from());
        double len = delta.length();
        Vec3 dir = len > 1e-4 ? delta.scale(1.0 / len) : new Vec3(0.0, 0.0, 1.0);

        // Build orthonormal basis (right, up, forward=dir)
        Vec3 refUp = Math.abs(dir.y) > 0.92 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 1.0, 0.0);
        Vec3 right = dir.cross(refUp).normalize();
        Vec3 up = right.cross(dir).normalize();

        double traveled = len * progress;
        float blobScale = flightBlobScale(traveled);

        scratchPos.set(Mth.floor(pos.x), Mth.floor(pos.y), Mth.floor(pos.z));
        int light = LevelRenderer.getLightColor(level, scratchPos);

        pose.pushPose();
        try {
            pose.translate(pos.x - camera.x, pos.y - camera.y, pos.z - camera.z);
            PoseStack.Pose mat = pose.last();

            // Main matte acid globule: dark-olive outer casing (clear on salt) + pale matte core cap (clear on red earth)
            emitOrientedBox(mat, consumer, light, 0.0, 0.0, 0.0, right, up, dir,
                    BLOB_SHELL_HW * blobScale, BLOB_SHELL_HH * blobScale, BLOB_SHELL_HL * blobScale,
                    BLOB_SHELL_R, BLOB_SHELL_G, BLOB_SHELL_B, 238);
            emitOrientedBox(mat, consumer, light, 0.0, 0.0, 0.0, right, up, dir,
                    BLOB_CORE_HW * blobScale, BLOB_CORE_HH * blobScale, BLOB_CORE_HL * blobScale,
                    BLOB_CORE_R, BLOB_CORE_G, BLOB_CORE_B, 242);

            // Two small matte trailing droplets behind the main globule once safely clear of the jaw
            if (traveled >= 0.36) {
                emitOrientedBox(mat, consumer, light,
                        -dir.x * 0.36 + up.x * 0.03, -dir.y * 0.36 + up.y * 0.03, -dir.z * 0.36 + up.z * 0.03,
                        right, up, dir, 0.0825F, 0.075F, 0.1125F, BLOB_CORE_R, BLOB_CORE_G, BLOB_CORE_B, 220);
            }
            if (traveled >= 0.64) {
                emitOrientedBox(mat, consumer, light,
                        -dir.x * 0.64 - right.x * 0.045, -dir.y * 0.64 - right.y * 0.045, -dir.z * 0.64 - right.z * 0.045,
                        right, up, dir, 0.057F, 0.054F, 0.072F, BLOB_SHELL_R, BLOB_SHELL_G, BLOB_SHELL_B, 190);
            }
        } finally {
            pose.popPose();
        }
    }

    private static CachedPatch resolveCache(ClientLevel level, Patch patch, long seed, long gameTime, BlockPos.MutableBlockPos scratch) {
        Vec3 centre = patch.centre();
        CachedPatch cached = PATCH_CACHE.get(seed);
        if (cached == null || !cached.matches(patch.born(), centre)) {
            cached = new CachedPatch(patch.born(), centre, seed);
            if (PATCH_CACHE.size() >= MAX_CACHED_PATCHES) {
                Iterator<Long> oldest = PATCH_CACHE.keySet().iterator();
                if (oldest.hasNext()) {
                    oldest.next();
                    oldest.remove();
                }
            }
            PATCH_CACHE.put(seed, cached);
        }
        if (cached.needsRefresh(gameTime)) {
            cached.refreshTerrain(level, gameTime, scratch);
        }
        return cached;
    }

    private static void renderGroundPatch(
            ClientLevel level,
            PoseStack pose,
            VertexConsumer consumer,
            Vec3 camera,
            Patch patch,
            float alphaScale,
            long gameTime,
            float partialTick,
            BlockPos.MutableBlockPos scratchPos) {
        Vec3 centre = patch.centre();
        long seed = patchSeed(patch);
        CachedPatch cached = resolveCache(level, patch, seed, gameTime, scratchPos);
        double age = (double) (gameTime - patch.born()) + (double) partialTick;
        // Gentle expansion during first 3 ticks, slight shrinkage in final 6 ticks
        float radiusScale = 1.0F;
        if (age < PATCH_FADE_IN_TICKS) {
            radiusScale = 0.72F + 0.28F * (float) (age / PATCH_FADE_IN_TICKS);
        } else if (PATCH_LIFETIME_TICKS - age < 6.0) {
            radiusScale = 0.85F + 0.15F * (float) Math.clamp((PATCH_LIFETIME_TICKS - age) / 6.0, 0.0, 1.0);
        }

        pose.pushPose();
        try {
            pose.translate(centre.x - camera.x, centre.y - camera.y, centre.z - camera.z);
            PoseStack.Pose mat = pose.last();

            int rimA = Math.clamp(Math.round(232.0F * alphaScale), 1, 255);
            int ringA = Math.clamp(Math.round(222.0F * alphaScale), 1, 255);
            int coreA = Math.clamp(Math.round(212.0F * alphaScale), 1, 255);

            int cellCount = cached.cellCount;
            for (int i = 0; i < cellCount; i++) {
                int colIdx = cached.cellColIdx[i];
                double supportY = cached.colSupportY[colIdx];
                if (Double.isNaN(supportY)) {
                    continue;
                }
                double edgeR = cached.cellBaseEdgeR[i] * radiusScale;
                double dist = cached.cellDist[i];
                if (dist > edgeR) {
                    continue;
                }
                int band = puddleBand(dist / edgeR);
                int r, g, b, a;
                if (band == 2) {
                    r = RIM_R;
                    g = RIM_G;
                    b = RIM_B;
                    a = rimA;
                } else if (band == 1) {
                    r = RING_R;
                    g = RING_G;
                    b = RING_B;
                    a = ringA;
                } else {
                    boolean mottle = cached.cellMottle[i];
                    r = mottle ? MOTTLE_R : CORE_R;
                    g = mottle ? MOTTLE_G : CORE_G;
                    b = mottle ? MOTTLE_B : CORE_B;
                    a = coreA;
                }
                emitHorizontalQuad(
                        mat, consumer, cached.colLight[colIdx],
                        cached.cellX0[i], cached.cellX1[i],
                        cached.colLocalY[colIdx],
                        cached.cellZ0[i], cached.cellZ1[i],
                        r, g, b, a);
            }

            // 5 slow matte froth flecks inside the pool (reuses cached support/light grid -> zero world queries)
            for (int k = 0; k < 5; k++) {
                double cycle = ((age * 0.035) + cached.fleckPhase[k]) % 1.0;
                double rad = cached.fleckBaseRad[k] * radiusScale;
                double lx = cached.fleckCos[k] * rad;
                double lz = cached.fleckSin[k] * rad;
                int fbx = Mth.floor(centre.x + lx);
                int fbz = Mth.floor(centre.z + lz);
                int colIdx = cached.columnIndex(fbx, fbz);
                if (colIdx < 0) {
                    continue;
                }
                double fSupport = cached.colSupportY[colIdx];
                if (Double.isNaN(fSupport)) {
                    continue;
                }
                float lift = (float) (cached.colLocalY[colIdx] + 0.008 + cycle * 0.032);
                float half = (float) (0.048 * (1.0 - 0.35 * cycle));
                float fade = (float) Math.sin(cycle * Math.PI) * alphaScale;
                int fa = Math.clamp(Math.round(190.0F * fade), 0, 255);
                if (fa <= 6) {
                    continue;
                }
                float flx = (float) lx;
                float flz = (float) lz;
                emitHorizontalQuad(mat, consumer, cached.colLight[colIdx],
                        flx - half, flx + half, lift, flz - half, flz + half,
                        FLECK_R, FLECK_G, FLECK_B, fa);
            }
        } finally {
            pose.popPose();
        }
    }

    /** Finds a solid non-water supporting surface near {@code centreY} for column (bx, bz), or NaN if none. */
    private static double findSupportTopY(
            ClientLevel level,
            int bx,
            int baseBy,
            int bz,
            double centreY,
            BlockPos.MutableBlockPos scratch) {
        for (int dy : SUPPORT_DY) {
            int y = baseBy + dy;
            scratch.set(bx, y, bz);
            BlockState state = level.getBlockState(scratch);
            if (!state.getFluidState().isEmpty()) {
                continue;
            }
            VoxelShape shape = state.getCollisionShape(level, scratch);
            if (shape.isEmpty()) {
                continue;
            }
            double top = y + shape.max(Direction.Axis.Y);
            double delta = top - centreY;
            if (delta < MIN_GROUND_DELTA || delta > MAX_GROUND_DELTA) {
                continue;
            }
            scratch.set(bx, y + 1, bz);
            BlockState above = level.getBlockState(scratch);
            if (!above.getFluidState().isEmpty()) {
                continue;
            }
            VoxelShape aboveShape = above.getCollisionShape(level, scratch);
            if (!aboveShape.isEmpty() && aboveShape.min(Direction.Axis.Y) < 0.15) {
                continue;
            }
            return top;
        }
        return Double.NaN;
    }

    /**
     * Per-puddle invariant sub-cell geometry + staggered 5-tick terrain/light cache.
     * Eliminates per-frame getBlockState/getCollisionShape/getLightColor and 256+ trig calls while keeping
     * identical vertices and responding to broken blocks within <= 0.25s.
     */
    private static final class CachedPatch {
        final long born;
        final double cx, cy, cz;
        final double zBias;
        final int minBx, maxBx, minBz, maxBz, baseBy, colsX, colsZ;
        final int refreshSlot;
        final double[] colSupportY;
        final float[] colLocalY;
        final int[] colLight;
        final int cellCount;
        final int[] cellColIdx;
        final float[] cellX0, cellX1, cellZ0, cellZ1;
        final double[] cellDist, cellBaseEdgeR;
        final boolean[] cellMottle;
        final double[] fleckPhase = new double[5];
        final double[] fleckBaseRad = new double[5];
        final double[] fleckCos = new double[5];
        final double[] fleckSin = new double[5];
        long lastRefreshTick = Long.MIN_VALUE;

        CachedPatch(long born, Vec3 centre, long seed) {
            this.born = born;
            this.cx = centre.x;
            this.cy = centre.y;
            this.cz = centre.z;
            this.zBias = BASE_LIFT_Y + ((seed & 7L) * 0.0005);
            this.minBx = Mth.floor(cx - PATCH_RADIUS - 0.15);
            this.maxBx = Mth.floor(cx + PATCH_RADIUS + 0.15);
            this.minBz = Mth.floor(cz - PATCH_RADIUS - 0.15);
            this.maxBz = Mth.floor(cz + PATCH_RADIUS + 0.15);
            this.baseBy = Mth.floor(cy);
            this.colsX = maxBx - minBx + 1;
            this.colsZ = maxBz - minBz + 1;
            this.refreshSlot = Math.floorMod((int) (seed ^ (seed >>> 32)), SUPPORT_REFRESH_TICKS);

            int colCount = colsX * colsZ;
            this.colSupportY = new double[colCount];
            this.colLocalY = new float[colCount];
            this.colLight = new int[colCount];

            int maxCells = colCount * SUB_CELLS * SUB_CELLS;
            int[] tmpColIdx = new int[maxCells];
            float[] tmpX0 = new float[maxCells];
            float[] tmpX1 = new float[maxCells];
            float[] tmpZ0 = new float[maxCells];
            float[] tmpZ1 = new float[maxCells];
            double[] tmpDist = new double[maxCells];
            double[] tmpEdge = new double[maxCells];
            boolean[] tmpMottle = new boolean[maxCells];
            int count = 0;
            double maxDist = PATCH_RADIUS * 1.12;

            for (int bx = minBx; bx <= maxBx; bx++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    int colIdx = (bx - minBx) * colsZ + (bz - minBz);
                    for (int sx = 0; sx < SUB_CELLS; sx++) {
                        double x0 = bx + sx * CELL_STEP;
                        double x1 = x0 + CELL_STEP;
                        double dx = (x0 + x1) * 0.5 - cx;
                        for (int sz = 0; sz < SUB_CELLS; sz++) {
                            double z0 = bz + sz * CELL_STEP;
                            double z1 = z0 + CELL_STEP;
                            double dz = (z0 + z1) * 0.5 - cz;
                            double dist = Math.hypot(dx, dz);
                            if (dist > maxDist) {
                                continue;
                            }
                            double angle = Math.atan2(dz, dx);
                            double baseEdge = scallopedRadius(seed, angle, 1.0F);
                            if (dist > baseEdge) {
                                continue;
                            }
                            tmpColIdx[count] = colIdx;
                            tmpX0[count] = (float) (x0 - cx);
                            tmpX1[count] = (float) (x1 - cx);
                            tmpZ0[count] = (float) (z0 - cz);
                            tmpZ1[count] = (float) (z1 - cz);
                            tmpDist[count] = dist;
                            tmpEdge[count] = baseEdge;
                            tmpMottle[count] = (((bx * 7 + sx) ^ (bz * 13 + sz) ^ (int) seed) & 3) == 0;
                            count++;
                        }
                    }
                }
            }

            this.cellCount = count;
            this.cellColIdx = java.util.Arrays.copyOf(tmpColIdx, count);
            this.cellX0 = java.util.Arrays.copyOf(tmpX0, count);
            this.cellX1 = java.util.Arrays.copyOf(tmpX1, count);
            this.cellZ0 = java.util.Arrays.copyOf(tmpZ0, count);
            this.cellZ1 = java.util.Arrays.copyOf(tmpZ1, count);
            this.cellDist = java.util.Arrays.copyOf(tmpDist, count);
            this.cellBaseEdgeR = java.util.Arrays.copyOf(tmpEdge, count);
            this.cellMottle = java.util.Arrays.copyOf(tmpMottle, count);

            for (int k = 0; k < 5; k++) {
                long fSeed = seed ^ (k * 0x517CC1B727220A95L);
                fleckPhase[k] = (fSeed & 255L) / 255.0;
                double ang = (((fSeed >>> 8) & 1023L) / 1024.0) * (Math.PI * 2.0);
                fleckBaseRad[k] = 0.18 + (((fSeed >>> 18) & 255L) / 255.0) * 0.68;
                fleckCos[k] = Math.cos(ang);
                fleckSin[k] = Math.sin(ang);
            }
        }

        boolean matches(long otherBorn, Vec3 otherCentre) {
            return born == otherBorn
                    && Double.compare(cx, otherCentre.x) == 0
                    && Double.compare(cy, otherCentre.y) == 0
                    && Double.compare(cz, otherCentre.z) == 0;
        }

        boolean needsRefresh(long gameTime) {
            if (lastRefreshTick == Long.MIN_VALUE || gameTime < lastRefreshTick) {
                return true;
            }
            long elapsed = gameTime - lastRefreshTick;
            if (elapsed >= SUPPORT_REFRESH_TICKS) {
                return true;
            }
            return elapsed > 0L && Math.floorMod(gameTime, SUPPORT_REFRESH_TICKS) == refreshSlot && elapsed >= SUPPORT_REFRESH_TICKS - 1L;
        }

        void refreshTerrain(ClientLevel level, long gameTime, BlockPos.MutableBlockPos scratch) {
            for (int bx = minBx; bx <= maxBx; bx++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    int idx = (bx - minBx) * colsZ + (bz - minBz);
                    double top = findSupportTopY(level, bx, baseBy, bz, cy, scratch);
                    colSupportY[idx] = top;
                    if (!Double.isNaN(top)) {
                        colLocalY[idx] = (float) (top + zBias - cy);
                        scratch.set(bx, Mth.floor(top + 0.05), bz);
                        colLight[idx] = LevelRenderer.getLightColor(level, scratch);
                    }
                }
            }
            lastRefreshTick = gameTime;
        }

        int columnIndex(int bx, int bz) {
            if (bx < minBx || bx > maxBx || bz < minBz || bz > maxBz) {
                return -1;
            }
            return (bx - minBx) * colsZ + (bz - minBz);
        }
    }

    private static void emitHorizontalQuad(
            PoseStack.Pose mat,
            VertexConsumer consumer,
            int light,
            float x0,
            float x1,
            float y,
            float z0,
            float z1,
            int r,
            int g,
            int b,
            int a) {
        consumer.addVertex(mat, x0, y, z0).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, x0, y, z1).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, x1, y, z1).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
        consumer.addVertex(mat, x1, y, z0).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, 0.0F, 1.0F, 0.0F);
    }

    private static void emitOrientedBox(
            PoseStack.Pose mat,
            VertexConsumer consumer,
            int light,
            double cx,
            double cy,
            double cz,
            Vec3 right,
            Vec3 up,
            Vec3 fwd,
            float hw,
            float hh,
            float hl,
            int r,
            int g,
            int b,
            int a) {
        float rx = (float) (right.x * hw), ry = (float) (right.y * hw), rz = (float) (right.z * hw);
        float ux = (float) (up.x * hh), uy = (float) (up.y * hh), uz = (float) (up.z * hh);
        float fx = (float) (fwd.x * hl), fy = (float) (fwd.y * hl), fz = (float) (fwd.z * hl);
        float ox = (float) cx, oy = (float) cy, oz = (float) cz;

        // 8 corners of the oriented box
        float x000 = ox - rx - ux - fx, y000 = oy - ry - uy - fy, z000 = oz - rz - uz - fz;
        float x100 = ox + rx - ux - fx, y100 = oy + ry - uy - fy, z100 = oz + rz - uz - fz;
        float x110 = ox + rx + ux - fx, y110 = oy + ry + uy - fy, z110 = oz + rz + uz - fz;
        float x010 = ox - rx + ux - fx, y010 = oy - ry + uy - fy, z010 = oz - rz + uz - fz;
        float x001 = ox - rx - ux + fx, y001 = oy - ry - uy + fy, z001 = oz - rz - uz + fz;
        float x101 = ox + rx - ux + fx, y101 = oy + ry - uy + fy, z101 = oz + rz - uz + fz;
        float x111 = ox + rx + ux + fx, y111 = oy + ry + uy + fy, z111 = oz + rz + uz + fz;
        float x011 = ox - rx + ux + fx, y011 = oy - ry + uy + fy, z011 = oz - rz + uz + fz;

        // +up (top)
        emitQuad(mat, consumer, light, x010, y010, z010, x011, y011, z011, x111, y111, z111, x110, y110, z110,
                (float) up.x, (float) up.y, (float) up.z, r, g, b, a);
        // -up (bottom)
        emitQuad(mat, consumer, light, x001, y001, z001, x000, y000, z000, x100, y100, z100, x101, y101, z101,
                (float) -up.x, (float) -up.y, (float) -up.z, r, g, b, a);
        // +fwd (front)
        emitQuad(mat, consumer, light, x011, y011, z011, x001, y001, z001, x101, y101, z101, x111, y111, z111,
                (float) fwd.x, (float) fwd.y, (float) fwd.z, r, g, b, a);
        // -fwd (back)
        emitQuad(mat, consumer, light, x110, y110, z110, x100, y100, z100, x000, y000, z000, x010, y010, z010,
                (float) -fwd.x, (float) -fwd.y, (float) -fwd.z, r, g, b, a);
        // +right
        emitQuad(mat, consumer, light, x111, y111, z111, x101, y101, z101, x100, y100, z100, x110, y110, z110,
                (float) right.x, (float) right.y, (float) right.z, r, g, b, a);
        // -right
        emitQuad(mat, consumer, light, x010, y010, z010, x000, y000, z000, x001, y001, z001, x011, y011, z011,
                (float) -right.x, (float) -right.y, (float) -right.z, r, g, b, a);
    }

    private static void emitQuad(
            PoseStack.Pose mat,
            VertexConsumer consumer,
            int light,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float nx, float ny, float nz,
            int r, int g, int b, int a) {
        // The drops' right hand is a left one, so the corners as given go round the wrong way. Iris takes the normal from them.
        consumer.addVertex(mat, x0, y0, z0).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, nx, ny, nz);
        consumer.addVertex(mat, x3, y3, z3).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, nx, ny, nz);
        consumer.addVertex(mat, x2, y2, z2).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, nx, ny, nz);
        consumer.addVertex(mat, x1, y1, z1).setColor(r, g, b, a).setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(mat, nx, ny, nz);
    }
}
