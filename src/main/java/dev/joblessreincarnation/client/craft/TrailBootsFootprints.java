package dev.joblessreincarnation.client.craft;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.omen.RoaYearsClient;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.client.turn.TurningPointClient;
import dev.joblessreincarnation.worldgen.demon.craft.RuinTools;
import java.util.ArrayDeque;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Pure client-side personal cross-tread footprints for Cross-Tread Trail Boots.
 *
 * <p>Reads only the local player's FEET equipment slot and stamps short-lived, bounded decals on the
 * player's previous safe walkable step. Never mutates blocks, never sends packets, never renders for
 * other players, never introduces keybindings, and stays legible even with particles set to Minimal.
 *
 * <p>Performance and shader hygiene:
 * <ul>
 *   <li>Staggers footprint support re-verification in {@code ClientTickEvent.Post} at most every
 *       {@link #SUPPORT_REFRESH_TICKS} ticks (<= 0.25s), reducing world block/VoxelShape queries from up to
 *       400/frame (~48,000/s at 120 FPS) to 0/frame in {@code onRenderLevel} and <= 80/tick (~1,600/s).</li>
 *   <li>Skips Iris shadow passes via {@link ShaderPacks#shadowPass()} and routes shaded rendering through
 *       {@link EffectGlow} + {@link EffectBuffers#immediate()} so decals write colour only without punching
 *       depth-buffer holes in shader fog or water. Unshaded vanilla rendering stays unchanged.</li>
 * </ul>
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TrailBootsFootprints {
    /** Horizontal walking distance (blocks) between alternating bootprints. */
    static final double STRIDE_BLOCKS = 0.85;
    /** Lateral offset (blocks) from player centerline for left/right foot alternation. */
    static final double FOOT_SIDE_OFFSET = 0.13;
    /** Minimum horizontal distance between two footprints to avoid overlapping stacks. */
    static final double MIN_SPACING_SQ = 0.22 * 0.22;
    /** Single-tick displacement thresholds above which movement is treated as a teleport/spike. */
    static final double MAX_TICK_HORIZ = 1.35;
    static final double MAX_TICK_VERT = 1.25;
    /** Maximum gap in world ticks before resetting the stride anchor (prevents lag/jump streaks). */
    static final long MAX_TICK_GAP = 10L;
    /** Consecutive grounded ticks required before stamping (avoids 1-tick ledge bounces). */
    static final int MIN_GROUNDED_TICKS = 2;
    /** Footprint lifetime and fade timings in client ticks (20 TPS -> 15 seconds total). */
    static final int LIFETIME_TICKS = 300;
    static final float FADE_IN_TICKS = 4.0F;
    static final float FADE_OUT_TICKS = 90.0F;
    /** Hard cap on live footprints kept in memory. */
    static final int MAX_PRINTS = 40;
    /** Maximum ticks between staggered support rechecks per footprint (<= 5 ticks so broken blocks clear <= 0.25s). */
    static final int SUPPORT_REFRESH_TICKS = 5;
    /** Maximum 3D distance from the camera at which footprints are rendered. */
    static final double MAX_RENDER_DIST = 48.0;
    static final double MAX_RENDER_DIST_SQ = MAX_RENDER_DIST * MAX_RENDER_DIST;
    static final double FADE_START_DIST = 32.0;
    static final double FADE_START_DIST_SQ = FADE_START_DIST * FADE_START_DIST;
    /** Tolerance between player foot Y and center support top face on stamp. */
    static final double STAMP_Y_TOLERANCE = 0.14;
    /** Flatness tolerance across the center and four corners of one bootprint. */
    static final double CORNER_Y_TOLERANCE = 0.04;
    /** Half-widths and toe/heel extents enclosing the rendered bootprint geometry. */
    static final double FORE_HALF_WIDTH = 0.072;
    static final double HEEL_HALF_WIDTH = 0.062;
    static final double TOE_EXTENT = 0.168;
    static final double HEEL_EXTENT = -0.152;

    private static final Tracker TRACKER = new Tracker();
    // Single-threaded client scratch objects: zero per-frame BlockPos/List/lambda allocations.
    private static final BlockPos.MutableBlockPos SCRATCH_SUPPORT = new BlockPos.MutableBlockPos();
    private static final BlockPos.MutableBlockPos SCRATCH_ABOVE = new BlockPos.MutableBlockPos();
    private static final BoxProbe BOX_PROBE = new BoxProbe();
    // O(1) collision-free support cache keyed by floorMod(print.sequence(), MAX_PRINTS).
    private static final int[] SUPPORT_SEQ = new int[MAX_PRINTS];
    private static final long[] SUPPORT_TICK = new long[MAX_PRINTS];
    private static final boolean[] SUPPORT_OK = new boolean[MAX_PRINTS];

    static {
        Arrays.fill(SUPPORT_SEQ, -1);
    }

    private static @Nullable ClientLevel boundLevel;
    private static @Nullable ResourceKey<Level> boundDimension;
    private static @Nullable LocalPlayer boundPlayer;
    private static @Nullable ClientPacketListener boundConnection;

    /** Immutable ground footprint stamped on a verified safe surface. */
    public record Print(
            double x,
            double y,
            double z,
            float dirX,
            float dirZ,
            boolean leftFoot,
            long bornTick,
            int sequence) {
        /**
         * Computes smooth fade-in and fade-out opacity in [0, 1] using long tick subtraction first,
         * preserving full sub-tick float precision even on long-running worlds (gameTime > 2^24).
         */
        public float alphaAt(long gameTime, float partialTick) {
            long ageWhole = gameTime - bornTick;
            if (ageWhole < -1L || ageWhole >= LIFETIME_TICKS) return 0.0F;
            return alphaForAge((float) ageWhole + partialTick);
        }

        public static float alphaForAge(float ageTicks) {
            if (ageTicks < 0.0F || ageTicks >= LIFETIME_TICKS) return 0.0F;
            float fadeIn = Mth.clamp((ageTicks + 0.5F) / FADE_IN_TICKS, 0.0F, 1.0F);
            float fadeOut = Mth.clamp((LIFETIME_TICKS - ageTicks) / FADE_OUT_TICKS, 0.0F, 1.0F);
            return Math.min(fadeIn, fadeOut);
        }
    }

    /** Verified flat walkable surface result for a footprint position. */
    public record Surface(double x, double y, double z) {}

    /** Surface validator injected into {@link Tracker} for both live worlds and headless unit tests. */
    @FunctionalInterface
    public interface SurfaceResolver {
        @Nullable Surface resolve(double x, double footY, double z, float dirX, float dirZ);
    }

    /** Single-point support probe used by both live worlds and headless corner-support tests. */
    @FunctionalInterface
    public interface PointSupport {
        boolean supported(double worldX, double expectedY, double worldZ);
    }

    /** Reusable zero-allocation VoxelShape box inspector (client render/tick thread only). */
    private static final class BoxProbe implements Shapes.DoubleLineConsumer {
        private static final double EPS = 1.0E-5;
        private double localX;
        private double localZ;
        private double probeY;
        private double topY;
        private boolean found;
        private boolean obstructMode;

        double topAt(VoxelShape shape, double x, double z) {
            localX = x;
            localZ = z;
            topY = Double.NEGATIVE_INFINITY;
            found = false;
            obstructMode = false;
            shape.forAllBoxes(this);
            return found ? topY : Double.NEGATIVE_INFINITY;
        }

        boolean obstructs(VoxelShape shape, double x, double y, double z) {
            localX = x;
            localZ = z;
            probeY = y;
            found = false;
            obstructMode = true;
            shape.forAllBoxes(this);
            return found;
        }

        @Override
        public void consume(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            if (localX < minX - EPS || localX > maxX + EPS || localZ < minZ - EPS || localZ > maxZ + EPS) {
                return;
            }
            if (obstructMode) {
                if (probeY >= minY - EPS && probeY <= maxY + EPS) {
                    found = true;
                }
                return;
            }
            if (maxY > topY) {
                topY = maxY;
                found = true;
            }
        }
    }

    /**
     * Pure state machine managing stride tracking, teleport/air/water/cutscene rejection,
     * count capping, and expiry. Kept free of {@link Minecraft} references for headless tests.
     */
    public static final class Tracker {
        private final ArrayDeque<Print> prints = new ArrayDeque<>(MAX_PRINTS + 1);
        private boolean hasPrevTick;
        private double prevX;
        private double prevY;
        private double prevZ;
        private long prevGameTime;
        private int groundedTicks;
        private boolean hasAnchor;
        private double anchorX;
        private double anchorY;
        private double anchorZ;
        private double accumulatedDist;
        private boolean nextLeftFoot = true;
        private int sequence;

        public void clear() {
            prints.clear();
            resetStride();
            nextLeftFoot = true;
            sequence = 0;
        }

        public void resetStride() {
            hasPrevTick = false;
            groundedTicks = 0;
            hasAnchor = false;
            accumulatedDist = 0.0;
        }

        public int size() {
            return prints.size();
        }

        public ArrayDeque<Print> prints() {
            return prints;
        }

        /**
         * Advances one client tick. Always expires old prints; stamps at most one print on the
         * previous safe step only when {@code eligible} is true and natural walking stride completes.
         */
        public boolean tick(
                long gameTime,
                boolean eligible,
                double playerX,
                double playerY,
                double playerZ,
                SurfaceResolver resolver) {
            expire(gameTime);
            if (!eligible) {
                resetStride();
                return false;
            }
            if (!hasPrevTick) {
                startTracking(gameTime, playerX, playerY, playerZ);
                return false;
            }
            long dt = gameTime - prevGameTime;
            double dx = playerX - prevX;
            double dy = playerY - prevY;
            double dz = playerZ - prevZ;
            double horiz = Math.hypot(dx, dz);

            // Reject teleports, dimension shifts, lag jumps, or backward gameTime without drawing streaks.
            if (dt <= 0L || dt > MAX_TICK_GAP || horiz > MAX_TICK_HORIZ || Math.abs(dy) > MAX_TICK_VERT) {
                startTracking(gameTime, playerX, playerY, playerZ);
                return false;
            }

            prevX = playerX;
            prevY = playerY;
            prevZ = playerZ;
            prevGameTime = gameTime;
            groundedTicks = Math.min(groundedTicks + 1, MIN_GROUNDED_TICKS + 1);

            if (groundedTicks < MIN_GROUNDED_TICKS || !hasAnchor) {
                anchorX = playerX;
                anchorY = playerY;
                anchorZ = playerZ;
                hasAnchor = true;
                accumulatedDist = 0.0;
                return false;
            }

            accumulatedDist += horiz;
            if (accumulatedDist < STRIDE_BLOCKS) {
                return false;
            }

            double stepDx = playerX - anchorX;
            double stepDz = playerZ - anchorZ;
            double stepLen = Math.hypot(stepDx, stepDz);
            boolean stamped = false;

            // Only stamp if the player genuinely progressed forward from the previous anchor.
            if (stepLen >= 0.30) {
                float dirX = (float) (stepDx / stepLen);
                float dirZ = (float) (stepDz / stepLen);
                // Right-hand perpendicular vector in Minecraft (+X east, +Z south): right = (-dirZ, dirX).
                double sideSign = nextLeftFoot ? -1.0 : 1.0;
                double sideX = -dirZ * FOOT_SIDE_OFFSET * sideSign;
                double sideZ = dirX * FOOT_SIDE_OFFSET * sideSign;

                Surface surface = resolver.resolve(anchorX + sideX, anchorY, anchorZ + sideZ, dirX, dirZ);
                if (surface == null) {
                    // Near a cliff or slab edge, fall back to the centerline of the previous step.
                    surface = resolver.resolve(anchorX, anchorY, anchorZ, dirX, dirZ);
                }
                if (surface != null && !tooCloseToRecent(surface.x(), surface.y(), surface.z())) {
                    addPrint(new Print(
                            surface.x(),
                            surface.y(),
                            surface.z(),
                            dirX,
                            dirZ,
                            nextLeftFoot,
                            gameTime,
                            sequence++));
                    nextLeftFoot = !nextLeftFoot;
                    stamped = true;
                }
            }

            // Always advance the previous-step anchor to current position; never interpolate multi-step chains.
            anchorX = playerX;
            anchorY = playerY;
            anchorZ = playerZ;
            accumulatedDist = 0.0;
            return stamped;
        }

        private void startTracking(long gameTime, double x, double y, double z) {
            hasPrevTick = true;
            prevX = x;
            prevY = y;
            prevZ = z;
            prevGameTime = gameTime;
            groundedTicks = 1;
            anchorX = x;
            anchorY = y;
            anchorZ = z;
            hasAnchor = true;
            accumulatedDist = 0.0;
        }

        private void expire(long gameTime) {
            while (!prints.isEmpty()) {
                Print oldest = prints.peekFirst();
                long age = gameTime - oldest.bornTick();
                if (age < 0L || age >= LIFETIME_TICKS) {
                    prints.removeFirst();
                } else {
                    break;
                }
            }
        }

        private boolean tooCloseToRecent(double x, double y, double z) {
            int checked = 0;
            var it = prints.descendingIterator();
            while (it.hasNext() && checked < 6) {
                Print p = it.next();
                checked++;
                if (Math.abs(p.y() - y) <= 0.25) {
                    double ddx = p.x() - x;
                    double ddz = p.z() - z;
                    if (ddx * ddx + ddz * ddz < MIN_SPACING_SQ) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void addPrint(Print print) {
            while (prints.size() >= MAX_PRINTS) {
                prints.removeFirst();
            }
            prints.addLast(print);
        }
    }

    /**
     * Checks that the footprint center and all four rotated bootprint corners rest on flat
     * coplanar support at {@code surfaceY} (seamless across adjacent flat blocks, rejects cliffs,
     * narrow walls, and side-step stairs).
     */
    public static boolean allCornersSupported(
            double x, double surfaceY, double z, float dirX, float dirZ, PointSupport probe) {
        double rightX = -dirZ;
        double rightZ = dirX;
        if (!probe.supported(x, surfaceY, z)) return false;
        if (!probe.supported(
                x - rightX * FORE_HALF_WIDTH + dirX * TOE_EXTENT,
                surfaceY,
                z - rightZ * FORE_HALF_WIDTH + dirZ * TOE_EXTENT)) {
            return false;
        }
        if (!probe.supported(
                x + rightX * FORE_HALF_WIDTH + dirX * TOE_EXTENT,
                surfaceY,
                z + rightZ * FORE_HALF_WIDTH + dirZ * TOE_EXTENT)) {
            return false;
        }
        if (!probe.supported(
                x - rightX * HEEL_HALF_WIDTH + dirX * HEEL_EXTENT,
                surfaceY,
                z - rightZ * HEEL_HALF_WIDTH + dirZ * HEEL_EXTENT)) {
            return false;
        }
        return probe.supported(
                x + rightX * HEEL_HALF_WIDTH + dirX * HEEL_EXTENT,
                surfaceY,
                z + rightZ * HEEL_HALF_WIDTH + dirZ * HEEL_EXTENT);
    }

    /** Evaluates 3D squared distance against the 48-block render cull radius. */
    public static boolean withinRenderDistance(
            double printX, double printY, double printZ, double camX, double camY, double camZ) {
        double dx = printX - camX;
        double dy = printY - camY;
        double dz = printZ - camZ;
        return dx * dx + dy * dy + dz * dz <= MAX_RENDER_DIST_SQ;
    }

    /** Clears all live footprints and resets stride tracking immediately. */
    public static void clear() {
        TRACKER.clear();
        Arrays.fill(SUPPORT_SEQ, -1);
        boundLevel = null;
        boundDimension = null;
        boundPlayer = null;
        boundConnection = null;
    }

    @SubscribeEvent
    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        ClientPacketListener connection = mc.getConnection();

        if (level == null || player == null || connection == null) {
            if (boundLevel != null || TRACKER.size() > 0) clear();
            return;
        }
        if (level != boundLevel
                || player != boundPlayer
                || connection != boundConnection
                || !level.dimension().equals(boundDimension)) {
            clear();
            boundLevel = level;
            boundDimension = level.dimension();
            boundPlayer = player;
            boundConnection = connection;
        }
        if (mc.isPaused()) {
            return;
        }

        long gameTime = level.getGameTime();
        boolean eligible = isEligibleWalker(mc, player);
        boolean stamped = TRACKER.tick(
                gameTime,
                eligible,
                player.getX(),
                player.getY(),
                player.getZ(),
                (x, footY, z, dirX, dirZ) -> resolveSafeSurface(level, x, footY, z, dirX, dirZ));
        if (stamped) {
            Print newest = TRACKER.prints().peekLast();
            if (newest != null) {
                recordSupport(newest.sequence(), gameTime, true);
            }
        }

        // Stagger support re-verification across SUPPORT_REFRESH_TICKS so broken blocks clear within <= 0.25s
        // while keeping onRenderLevel free of per-frame block/VoxelShape queries.
        int bucket = Math.floorMod(gameTime, SUPPORT_REFRESH_TICKS);
        for (Print p : TRACKER.prints()) {
            int slot = Math.floorMod(p.sequence(), MAX_PRINTS);
            boolean uncached = SUPPORT_SEQ[slot] != p.sequence();
            long elapsed = gameTime - SUPPORT_TICK[slot];
            boolean overdue = elapsed < 0L || elapsed >= SUPPORT_REFRESH_TICKS;
            boolean staggeredDue = Math.floorMod(p.sequence(), SUPPORT_REFRESH_TICKS) == bucket && elapsed >= SUPPORT_REFRESH_TICKS - 1L;
            if (uncached || overdue || staggeredDue) {
                boolean ok = isFootprintSupportedInLevel(level, p.x(), p.y(), p.z(), p.dirX(), p.dirZ());
                recordSupport(p.sequence(), gameTime, ok);
            }
        }
    }

    private static void recordSupport(int sequence, long gameTime, boolean ok) {
        int slot = Math.floorMod(sequence, MAX_PRINTS);
        SUPPORT_SEQ[slot] = sequence;
        SUPPORT_TICK[slot] = gameTime;
        SUPPORT_OK[slot] = ok;
    }

    private static boolean isSupportCachedOrCheck(ClientLevel level, Print p, long gameTime) {
        int slot = Math.floorMod(p.sequence(), MAX_PRINTS);
        if (SUPPORT_SEQ[slot] == p.sequence()) {
            return SUPPORT_OK[slot];
        }
        boolean ok = isFootprintSupportedInLevel(level, p.x(), p.y(), p.z(), p.dirX(), p.dirZ());
        recordSupport(p.sequence(), gameTime, ok);
        return ok;
    }

    @SubscribeEvent
    private static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        if (ShaderPacks.shadowPass()) return;
        if (TRACKER.size() == 0) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null || level != boundLevel || player != boundPlayer) return;
        if (player.isSpectator() || TurningPointClient.busy() || RoaYearsClient.active()) return;
        if (mc.getCameraEntity() != null && mc.getCameraEntity() != player) return;

        Vec3 camera = event.getCamera().getPosition();
        long gameTime = level.getGameTime();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack pose = event.getPoseStack();
        boolean shaded = ShaderPacks.active();
        var buffers = shaded ? EffectBuffers.immediate() : mc.renderBuffers().bufferSource();
        RenderType type = null;
        VertexConsumer quads = null;

        for (Print p : TRACKER.prints()) {
            float alpha = p.alphaAt(gameTime, partialTick);
            if (alpha <= 0.015F) continue;

            double dx = p.x() - camera.x;
            double dy = p.y() - camera.y;
            double dz = p.z() - camera.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > MAX_RENDER_DIST_SQ) continue;
            if (!isSupportCachedOrCheck(level, p, gameTime)) continue;

            // Gentle 3D distance falloff past 32 blocks so prints vanish smoothly in deep shafts.
            float distFade = 1.0F;
            if (distSq > FADE_START_DIST_SQ) {
                float dist = (float) Math.sqrt(distSq);
                distFade = Mth.clamp((float) ((MAX_RENDER_DIST - dist) / (MAX_RENDER_DIST - FADE_START_DIST)), 0.0F, 1.0F);
            }
            float strength = alpha * distFade;
            if (strength <= 0.015F) continue;

            // Acquire the batch lazily, only when at least one print actually draws.
            if (quads == null) {
                type = EffectGlow.type(RenderType.debugQuads(), null, true, false, EffectGlow.COVER_BOOST);
                quads = buffers.getBuffer(type);
            }

            // Tiny deterministic sub-millimeter offset prevents z-fighting between close steps.
            double lift = 0.011 + (p.sequence() & 7) * 0.0003;
            pose.pushPose();
            try {
                // Translate relative to the footprint center so floats stay precise far from world origin.
                pose.translate(dx, dy + lift, dz);
                drawBootprint(pose.last().pose(), quads, p.dirX(), p.dirZ(), p.leftFoot(), strength);
            } finally {
                pose.popPose();
            }
        }

        if (quads != null && type != null) {
            buffers.endBatch(type);
        }
    }

    @SubscribeEvent
    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    private static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        clear();
    }

    @SubscribeEvent
    private static void onClone(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    @SubscribeEvent
    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide() && event.getLevel() == boundLevel) {
            clear();
        }
    }

    private static boolean isEligibleWalker(Minecraft mc, LocalPlayer player) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return false;
        if (!wearingTrailBoots(player)) return false;
        if (!player.onGround() || player.onClimbable()) return false;
        if (player.isInWater() || player.isUnderWater() || player.isInLava() || player.isSwimming()) return false;
        if (player.isPassenger() || player.isSleeping() || player.isFallFlying() || player.getAbilities().flying) {
            return false;
        }
        if (mc.getOverlay() != null || TurningPointClient.busy() || RoaYearsClient.active()) return false;
        if (mc.getCameraEntity() != null && mc.getCameraEntity() != player) return false;
        return true;
    }

    private static boolean wearingTrailBoots(LocalPlayer player) {
        Item boots = RuinTools.get("trail_boots");
        if (boots == null || boots == Items.AIR) return false;
        ItemStack feet = player.getItemBySlot(EquipmentSlot.FEET);
        return !feet.isEmpty() && feet.is(boots);
    }

    private static @Nullable Surface resolveSafeSurface(
            ClientLevel level, double x, double footY, double z, float dirX, float dirZ) {
        int bx = Mth.floor(x);
        int by = Mth.floor(footY - 0.05);
        int bz = Mth.floor(z);
        SCRATCH_SUPPORT.set(bx, by, bz);
        if (!level.isLoaded(SCRATCH_SUPPORT)) return null;

        BlockState support = level.getBlockState(SCRATCH_SUPPORT);
        if (!isSafeSupportBlock(support)) return null;

        VoxelShape shape = support.getCollisionShape(level, SCRATCH_SUPPORT);
        if (shape.isEmpty()) return null;

        double localTop = BOX_PROBE.topAt(shape, x - bx, z - bz);
        if (!Double.isFinite(localTop)) return null;

        double surfaceY = by + localTop;
        if (Math.abs(surfaceY - footY) > STAMP_Y_TOLERANCE) return null;

        if (!isFootprintSupportedInLevel(level, x, surfaceY, z, dirX, dirZ)) return null;
        return new Surface(x, surfaceY, z);
    }

    /** Zero-allocation level-backed check of center + 4 rotated bootprint corners. */
    private static boolean isFootprintSupportedInLevel(
            ClientLevel level, double x, double surfaceY, double z, float dirX, float dirZ) {
        double rightX = -dirZ;
        double rightZ = dirX;
        if (!isPointSupportedInLevel(level, x, surfaceY, z)) return false;
        if (!isPointSupportedInLevel(
                level,
                x - rightX * FORE_HALF_WIDTH + dirX * TOE_EXTENT,
                surfaceY,
                z - rightZ * FORE_HALF_WIDTH + dirZ * TOE_EXTENT)) {
            return false;
        }
        if (!isPointSupportedInLevel(
                level,
                x + rightX * FORE_HALF_WIDTH + dirX * TOE_EXTENT,
                surfaceY,
                z + rightZ * FORE_HALF_WIDTH + dirZ * TOE_EXTENT)) {
            return false;
        }
        if (!isPointSupportedInLevel(
                level,
                x - rightX * HEEL_HALF_WIDTH + dirX * HEEL_EXTENT,
                surfaceY,
                z - rightZ * HEEL_HALF_WIDTH + dirZ * HEEL_EXTENT)) {
            return false;
        }
        return isPointSupportedInLevel(
                level,
                x + rightX * HEEL_HALF_WIDTH + dirX * HEEL_EXTENT,
                surfaceY,
                z + rightZ * HEEL_HALF_WIDTH + dirZ * HEEL_EXTENT);
    }

    private static boolean isPointSupportedInLevel(ClientLevel level, double px, double expectedY, double pz) {
        int bx = Mth.floor(px);
        int by = Mth.floor(expectedY - 0.05);
        int bz = Mth.floor(pz);
        SCRATCH_SUPPORT.set(bx, by, bz);
        if (!level.isLoaded(SCRATCH_SUPPORT)) return false;

        BlockState support = level.getBlockState(SCRATCH_SUPPORT);
        if (!isSafeSupportBlock(support)) return false;

        VoxelShape shape = support.getCollisionShape(level, SCRATCH_SUPPORT);
        if (shape.isEmpty()) return false;

        double localX = px - bx;
        double localZ = pz - bz;
        double localTop = BOX_PROBE.topAt(shape, localX, localZ);
        if (!Double.isFinite(localTop)) return false;
        if (Math.abs((by + localTop) - expectedY) > CORNER_Y_TOLERANCE) return false;

        int ax = bx;
        int ay = Mth.floor(expectedY + 0.05);
        int az = bz;
        SCRATCH_ABOVE.set(ax, ay, az);
        if (!level.isLoaded(SCRATCH_ABOVE)) return false;

        BlockState above = level.getBlockState(SCRATCH_ABOVE);
        if (!above.getFluidState().isEmpty()) return false;
        if (above.is(BlockTags.FIRE)
                || above.is(BlockTags.CAMPFIRES)
                || above.is(Blocks.POWDER_SNOW)
                || above.is(Blocks.COBWEB)
                || above.is(Blocks.SNOW)) {
            return false;
        }
        if (ay != by) {
            VoxelShape aboveShape = above.getCollisionShape(level, SCRATCH_ABOVE);
            if (!aboveShape.isEmpty() && BOX_PROBE.obstructs(aboveShape, localX, expectedY + 0.05 - ay, localZ)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSafeSupportBlock(BlockState state) {
        if (state.isAir() || !state.getFluidState().isEmpty()) return false;
        if (state.is(BlockTags.FIRE)
                || state.is(BlockTags.CAMPFIRES)
                || state.is(BlockTags.CLIMBABLE)
                || state.is(BlockTags.FENCES)
                || state.is(BlockTags.WALLS)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.COBWEB)
                || state.is(Blocks.SCAFFOLDING)) {
            return false;
        }
        return true;
    }

    /**
     * Renders a subtle directional cross-tread bootprint centered at local origin:
     * 1) Soft dark earth sole outline (readable on pale salt/chalk/snow),
     * 2) Translucent dusty ochre sole body with chamfered toe and heel (readable on dark cave rock/red clay),
     * 3) Ochre-iron cross-tread (+) cleat mark on the forefoot and transverse bar on the heel,
     * 4) Faint pale toe chevron reinforcing forward heading without particles or glow.
     */
    private static void drawBootprint(
            Matrix4f m, VertexConsumer out, float dirX, float dirZ, boolean leftFoot, float strength) {
        // Right vector in world XZ: (-dirZ, dirX).
        float rightX = -dirZ;
        float rightZ = dirX;
        // Subtle natural toe-out per foot while keeping forward heading unmistakable.
        float toeBias = leftFoot ? -0.008F : 0.008F;

        int rimAlpha = Math.round(96.0F * strength);
        int fillAlpha = Math.round(112.0F * strength);
        int crossAlpha = Math.round(158.0F * strength);
        int tipAlpha = Math.round(132.0F * strength);

        // Layer 1: soft dark earth outer rim (y = 0.000)
        // Forefoot body + chamfered toe cap
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0F,
                -0.070F, 0.070F, -0.004F,
                -0.068F + toeBias * 0.6F, 0.068F + toeBias * 0.6F, 0.120F,
                34, 24, 18, rimAlpha);
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0F,
                -0.068F + toeBias * 0.6F, 0.068F + toeBias * 0.6F, 0.120F,
                -0.038F + toeBias, 0.038F + toeBias, 0.168F,
                34, 24, 18, rimAlpha);
        // Rounded-back heel pad
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0F,
                -0.044F, 0.044F, -0.152F,
                -0.062F, 0.062F, -0.118F,
                34, 24, 18, rimAlpha);
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0F,
                -0.062F, 0.062F, -0.118F,
                -0.060F, 0.060F, -0.030F,
                34, 24, 18, rimAlpha);

        // Layer 2: warm dusty ochre sole fill (y = 0.0018)
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0018F,
                -0.056F, 0.056F, 0.008F,
                -0.055F + toeBias * 0.6F, 0.055F + toeBias * 0.6F, 0.116F,
                214, 186, 140, fillAlpha);
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0018F,
                -0.055F + toeBias * 0.6F, 0.055F + toeBias * 0.6F, 0.116F,
                -0.030F + toeBias, 0.030F + toeBias, 0.154F,
                214, 186, 140, fillAlpha);
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0018F,
                -0.035F, 0.035F, -0.139F,
                -0.050F, 0.050F, -0.112F,
                214, 186, 140, fillAlpha);
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, 0.0018F,
                -0.050F, 0.050F, -0.112F,
                -0.048F, 0.048F, -0.041F,
                214, 186, 140, fillAlpha);

        // Layer 3: signature ochre-iron cross-tread (+) on forefoot & cleat bar on heel (y = 0.0036)
        float crossCenterU = toeBias * 0.45F;
        rect(m, out, rightX, rightZ, dirX, dirZ, 0.0036F,
                crossCenterU - 0.012F, crossCenterU + 0.012F, 0.024F, 0.122F,
                62, 40, 24, crossAlpha);
        rect(m, out, rightX, rightZ, dirX, dirZ, 0.0036F,
                crossCenterU - 0.044F, crossCenterU + 0.044F, 0.060F, 0.084F,
                62, 40, 24, crossAlpha);
        rect(m, out, rightX, rightZ, dirX, dirZ, 0.0036F,
                -0.034F, 0.034F, -0.098F, -0.075F,
                62, 40, 24, crossAlpha);

        // Faint pale toe-tip direction notch (y = 0.0040)
        rect(m, out, rightX, rightZ, dirX, dirZ, 0.0040F,
                toeBias - 0.015F, toeBias + 0.015F, 0.132F, 0.146F,
                240, 224, 188, tipAlpha);
    }

    private static void rect(
            Matrix4f m,
            VertexConsumer out,
            float rightX,
            float rightZ,
            float dirX,
            float dirZ,
            float y,
            float u0,
            float u1,
            float v0,
            float v1,
            int r,
            int g,
            int b,
            int a) {
        taperedQuad(m, out, rightX, rightZ, dirX, dirZ, y, u0, u1, v0, u0, u1, v1, r, g, b, a);
    }

    private static void taperedQuad(
            Matrix4f m,
            VertexConsumer out,
            float rightX,
            float rightZ,
            float dirX,
            float dirZ,
            float y,
            float backU0,
            float backU1,
            float v0,
            float frontU0,
            float frontU1,
            float v1,
            int r,
            int g,
            int b,
            int a) {
        if (a <= 0) return;
        float x0 = rightX * backU0 + dirX * v0;
        float z0 = rightZ * backU0 + dirZ * v0;
        float x1 = rightX * backU1 + dirX * v0;
        float z1 = rightZ * backU1 + dirZ * v0;
        float x2 = rightX * frontU1 + dirX * v1;
        float z2 = rightZ * frontU1 + dirZ * v1;
        float x3 = rightX * frontU0 + dirX * v1;
        float z3 = rightZ * frontU0 + dirZ * v1;

        int argb = (Math.clamp(a, 0, 255) << 24)
                | (Math.clamp(r, 0, 255) << 16)
                | (Math.clamp(g, 0, 255) << 8)
                | Math.clamp(b, 0, 255);
        EffectGlow.vertex(out, m, x0, y, z0, argb, 0.5F, 0.5F);
        EffectGlow.vertex(out, m, x1, y, z1, argb, 0.5F, 0.5F);
        EffectGlow.vertex(out, m, x2, y, z2, argb, 0.5F, 0.5F);
        EffectGlow.vertex(out, m, x3, y, z3, argb, 0.5F, 0.5F);
    }

    private TrailBootsFootprints() {}
}
