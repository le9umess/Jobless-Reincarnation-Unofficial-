package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Arrays;

/**
 * The rain under one storm: its streak sites, where each meets the ground, and the high curtains, with their own
 * caches. The field is a disc of the given radius under a cloud floor at base above the centre. The exam keeps one
 * for its ground; every field storm has its own, with sites seeded by the storm.
 */
final class StormRain {
    static final int MAX_RAIN = 128;
    private static final int FAR_RAIN = 16;
    private static final int RAIN_TILE = 20;
    private static final int VEIL_BANDS = 4, VEIL_STEPS = 8;
    static final int MISSING_HEIGHT = Integer.MIN_VALUE;
    // Actual occupied texels in the 16x64 straight-alpha rain sheet.
    private static final int[] RAIN_COLUMNS = {2, 6, 10, 13};

    private final int radius;
    /** The radius against the exam's 40 blocks, which the cloud floor's curve was drawn for. */
    private final float scale;
    private final float base;
    /** The curtains drift by the clock passed in, measured from here. */
    private final float driftOrigin;
    private final RainColumn[] columns = new RainColumn[MAX_RAIN + FAR_RAIN];
    private final VeilEdge[] veilEdges = new VeilEdge[VEIL_STEPS + 1];
    private final float[] veilGround = new float[VEIL_BANDS * VEIL_STEPS];
    private ClientLevel rainLevel, veilLevel;
    private Vec3 veilCentre;
    private long veilTick;
    private boolean veilDistant, columnsDistant;
    private int sampledLines;
    private boolean sampleColumns;

    StormRain(int radius, float base, float driftOrigin, long seed) {
        this.radius = radius;
        this.scale = radius / 40f;
        this.base = base;
        this.driftOrigin = driftOrigin;
        Arrays.setAll(veilEdges, i -> new VeilEdge());
        RandomSource r = RandomSource.create(seed);
        for (int i = 0; i < MAX_RAIN; i++) {
            // The first 24, 64 and 128 sites each cover the tile. Jitter breaks up the diagonals.
            double x = RAIN_TILE * ((.5 + i * .754877666) % 1) + r.nextFloat() * .4;
            double z = RAIN_TILE * ((.5 + i * .569840291) % 1) + r.nextFloat() * .4;
            columns[i] = new RainColumn(x, z, r);
        }
        for (int i = 0; i < FAR_RAIN; i++) {
            float angle = i * 2.3999632f;
            float ring = (radius - 1) * Mth.sqrt((i + .5f) / FAR_RAIN);
            columns[MAX_RAIN + i] = new RainColumn(Mth.cos(angle) * ring, Mth.sin(angle) * ring, r);
        }
    }

    /** A new ground sample for this tick: the streaks find their surfaces again. */
    void sample(ClientLevel level) {
        rainLevel = level;
        sampleColumns = true;
    }

    /** The level last sampled, or null before the first sample and after forgetting. */
    ClientLevel level() { return rainLevel; }

    void forget() {
        rainLevel = veilLevel = null;
        veilCentre = null;
        for (RainColumn column : columns) column.visible = false;
    }

    boolean covers(double dx, double dz) {
        return dx * dx + dz * dz <= radius * radius;
    }

    static int lines(ParticleStatus setting) {
        return switch (setting) {
            case MINIMAL -> 24;
            case DECREASED -> 64;
            case ALL -> MAX_RAIN;
        };
    }

    static int surfaceHeight(ClientLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk == null ? MISSING_HEIGHT : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    /** Where the rain leaves the cloud floor above a point. */
    float top(double x, double z) {
        // The shelf dips around the middle ring, then rises to the outer lip.
        float radiusSq = (float) (x * x + z * z);
        float inner = 22 * scale, outer = radius;
        return base + Mth.clampedLerp(2f, .3f, radiusSq / (inner * inner))
                + Mth.clampedLerp(0f, 4f, (radiusSq - inner * inner) / (outer * outer - inner * inner));
    }

    private float edge(double x, double z, boolean distant) {
        return GraduationCloudShape.rainEdgeScale(x, z, distant, radius - .12, 30 * scale);
    }

    /** The broad high shafts. With no level, or where terrain is not loaded, they stay high and fade. */
    void curtain(Matrix4f m, VertexConsumer out, ClientLevel level, Vec3 centre,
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
            float ring = radius * (i == 0 ? .06f : .65f);
            float span = radius * (i == 0 ? .92f : .74f);
            float drift = i * .37f - (ticks - driftOrigin) * .028f;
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
                float clip = edge(edge.topX, edge.topZ, distant);
                edge.topX *= clip;
                edge.topZ *= clip;
                clip = edge(edge.footX, edge.footZ, distant);
                edge.footX *= clip;
                edge.footZ *= clip;
                edge.top = top(edge.topX, edge.topZ);
                double dx = centre.x + edge.footX - eye.x, dz = centre.z + edge.footZ - eye.z;
                float background = (float) Mth.clamp((dx * dx + dz * dz - 10 * 10) / (22 * 22 - 10 * 10), 0, 1);
                edge.alpha = (int) (gain * (1 - f * f) * background);
                if (sample && j > 0) veilGround[start + j - 1] = floor(level, centre, veilEdges[j - 1], edge);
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

    private float floor(ClientLevel level, Vec3 c, VeilEdge a, VeilEdge b) {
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

    /** The inclined streaks near the camera and the sparse far ones, thinned by density. Needs a sampled level. */
    void streaks(Matrix4f m, VertexConsumer out, Vec3 centre, float age, float strength, float density,
            ParticleStatus setting, float leftX, float leftZ, Vec3 eye, boolean distant) {
        int count = lines(setting);
        // Thinner rain leaves out later nearby sites, which still cover the tile, and evenly spaced far ones.
        int shown = Math.round(count * density);
        boolean sample = sampleColumns || count != sampledLines || distant != columnsDistant;
        double eyeX = eye.x - centre.x, eyeZ = eye.z - centre.z;
        double horizontal = Math.hypot(leftX, leftZ);
        double rightX = horizontal > 1.0e-5 ? leftX / horizontal : 1;
        double rightZ = horizontal > 1.0e-5 ? leftZ / horizontal : 0;
        for (int i = 0; i < columns.length; i++) {
            boolean near = i < MAX_RAIN;
            if (near && i >= count) continue;
            RainColumn lane = columns[i];
            if (sample) lane.sample(rainLevel, centre, eyeX, eyeZ, near, distant);
            boolean thinned = near ? i >= shown
                    : (int) ((i - MAX_RAIN + 1) * density) == (int) ((i - MAX_RAIN) * density);
            if (!lane.visible || thinned) continue;
            double range = Math.max(Math.abs(lane.siteX - eyeX), Math.abs(lane.siteZ - eyeZ));
            double fade = near ? Mth.clamp((RAIN_TILE * .5 - range) / 1.5, 0, 1) : 1;
            int alpha = (int) (strength * fade * (near ? 235 : 195));
            if (alpha <= 0) continue;
            double halfWidth = Math.min(near ? .034 : .05,
                    radius - Math.hypot(lane.footX, lane.footZ));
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

    private final class RainColumn {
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

        void sample(ClientLevel level, Vec3 c, double eyeX, double eyeZ, boolean near, boolean distant) {
            visible = false;
            // Select the nearest repeated site on each axis. Only the individual sites at the
            // fading boundary wrap to their next world position as the camera travels.
            siteX = near ? offsetX + RAIN_TILE * Mth.floor((eyeX - offsetX) / RAIN_TILE + .5) : offsetX;
            siteZ = near ? offsetZ + RAIN_TILE * Mth.floor((eyeZ - offsetZ) / RAIN_TILE + .5) : offsetZ;
            if (!covers(c.x + siteX - c.x, c.z + siteZ - c.z)) return;
            float clip = edge(siteX - leanX, siteZ - leanZ, distant);
            topX = (siteX - leanX) * clip;
            topZ = (siteZ - leanZ) * clip;
            top = StormRain.this.top(topX, topZ);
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

    private static void tex(VertexConsumer out, Matrix4f m, double x, double y, double z, float u, float v,
            int tint, int alpha, int light) {
        out.addVertex(m, (float) x, (float) y, (float) z)
                .setColor(tint >> 16 & 255, tint >> 8 & 255, tint & 255, alpha)
                .setUv(u, v)
                .setLight(light);
    }
}
