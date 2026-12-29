package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.network.GraduationScenePayload;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Arrays;

/** Outdoor surfaces beneath the demonstration. Sampling is incremental and never requests a chunk. */
final class GraduationStormGround {
    private static final int MISSING = Integer.MIN_VALUE;
    /** The sampled square reaches half blocks each way; the shadow fades out by footprint; surfaces above ceiling are left out. */
    private final int half, size;
    private final float footprint, ceiling;
    private final int[] surface;
    private final BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
    private int cursor;

    /** The exam's ground: its shadow over the 32 blocks around the field's middle, below the cloud floor. */
    GraduationStormGround() {
        this(32, 32, GraduationCloudShape.BASE_HEIGHT);
    }

    GraduationStormGround(int half, float footprint, float ceiling) {
        this.half = half;
        this.size = 2 * half + 1;
        this.footprint = footprint;
        this.ceiling = ceiling;
        this.surface = new int[size * size];
    }

    void clear() {
        Arrays.fill(surface, MISSING);
        cursor = 0;
    }

    void sample(ClientLevel level, Vec3 centre) {
        int ox = Mth.floor(centre.x) - half, oz = Mth.floor(centre.z) - half;
        // Sample adjacent columns together so newly visible slopes appear as strips, not speckles.
        // Start at the upwind edge. The leading shadow reaches the tree later in the chant.
        for (int n = 0; n < 80; n++) {
            int x = ox + cursor / size, z = oz + cursor % size;
            int i = (z - oz) * size + (x - ox);
            int h = level.hasChunkAt(sample.set(x, 0, z))
                    ? level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) : MISSING;
            surface[i] = h > centre.y - 24 && h < centre.y + ceiling ? h : MISSING;
            if (++cursor == surface.length) cursor = 0;
        }
    }

    static float front(float stormTicks) {
        float chant = stormTicks / GraduationScenePayload.CHANT_TICKS;
        return Mth.lerp(smooth((chant - .075f) / .83f), -38, 38);
    }

    void shadow(Matrix4f matrix, VertexConsumer out, Vec3 centre, float stormTicks, float opacity) {
        if (stormTicks <= .075f * GraduationScenePayload.CHANT_TICKS || opacity <= 0) return;
        float leadingEdge = front(stormTicks);
        drawSurface(matrix, out, centre, leadingEdge, opacity, null);
    }

    /** A shadow whose leading edge is given, for a cloud on its own clock. */
    void shadowAt(Matrix4f matrix, VertexConsumer out, Vec3 centre, float front, float opacity) {
        if (opacity > 0) drawSurface(matrix, out, centre, front, opacity, null);
    }

    void strikeLight(Matrix4f matrix, VertexConsumer out, Vec3 centre, Vec3 hit, float age) {
        float light = 1 - smooth(age / GraduationPlayback.FLASH_TICKS);
        if (light > 0) drawSurface(matrix, out, centre, 0, light, hit);
    }

    private void drawSurface(Matrix4f m, VertexConsumer out, Vec3 c, float front, float opacity, Vec3 hit) {
        float dx = (float) (Mth.floor(c.x) - c.x) - half;
        float dz = (float) (Mth.floor(c.z) - c.z) - half;
        int tint = hit == null ? 0x19243A : 0xDBCFF5;
        for (int row = 0; row < size; row++) {
            float z = row + dz;
            if (hit != null && Math.abs(z - hit.z) > 13) continue;
            int start = row * size;
            for (int col = 0; col < size;) {
                int left = col, h = surface[start + col++];
                if (h == MISSING) continue;
                // Identical-height neighbours share geometry; stop at every step in the terrain.
                while (col < size && col - left < 7 && surface[start + col] == h) col++;
                float x1 = left + dx, x2 = col + dx;
                float y = (float) (h - c.y + (hit == null ? .012 : .018));
                int a = alpha(x1, y, z, front, opacity, hit), b = alpha(x2, y, z, front, opacity, hit);
                int d = alpha(x1, y, z + 1, front, opacity, hit), e = alpha(x2, y, z + 1, front, opacity, hit);
                if ((a | b | d | e) == 0) continue;
                point(m, out, x1, y, z, tint, a);
                point(m, out, x2, y, z, tint, b);
                point(m, out, x2, y, z + 1, tint, e);
                point(m, out, x1, y, z + 1, tint, d);
            }
        }
    }

    private int alpha(float x, float y, float z, float front, float opacity, Vec3 hit) {
        if (hit != null) {
            double rx = x - hit.x, rz = z - hit.z, ry = y - hit.y;
            return (int) (168 * opacity * Math.max(0, 1 - (rx * rx + rz * rz + .5 * ry * ry) / 144));
        }
        float within = smooth(1 - (x * x + z * z * 1.25f) / (footprint * footprint));
        float passed = smooth((front - (.89f * x + .45f * z) + 3) / 10);
        return (int) (100 * opacity * within * passed);
    }

    static int leafCount(ParticleStatus detail) {
        return switch (detail) { case MINIMAL -> 0; case DECREASED -> 7; case ALL -> 15; };
    }

    void wind(Matrix4f m, VertexConsumer out, Vec3 centre, float ticks, ParticleStatus detail) {
        int count = leafCount(detail);
        float chant = ticks / GraduationScenePayload.CHANT_TICKS;
        float strength = smooth(chant / .11f) * (1 - smooth((chant - .985f) / .2f));
        if (count == 0 || strength <= 0) return;
        float originX = (float) (Mth.floor(centre.x) - centre.x), originZ = (float) (Mth.floor(centre.z) - centre.z);
        for (int i = 0; i < count; i++) {
            // Swept, open arcs. The lift starts low enough to cross a player's horizontal sightline.
            float flight = (ticks / (56 + (i % 4) * 7) + i * .618034f) % 1;
            float bend = Mth.sin(flight * Mth.PI);
            float x = -14 + 25 * flight + 2.1f * bend + (i % 4) * 1.1f;
            float z = -15 + (i * 13 % 23) + 7 * flight + (i % 2 == 0 ? 3f : -3f) * bend;
            int gx = Mth.floor(x - originX) + half, gz = Mth.floor(z - originZ) + half;
            int h = surface[gz * size + gx];
            if (h == MISSING) continue;
            float y = (float) (h - centre.y) + .18f + bend * (.65f + i % 3 * .30f);
            float twist = Mth.sin(ticks * .16f + i * 2.4f);
            int a = (int) (220 * strength * smooth(flight * 7) * smooth((1 - flight) * 6));
            int color = i % 3 == 0 ? 0xB9985A : 0x798547;
            point(m, out, x - .23f, y + .06f, z - .10f, color, a);
            point(m, out, x - .03f, y + .065f * twist, z - .05f, color, a);
            point(m, out, x + .20f, y - .04f, z + .11f, color, a);
            point(m, out, x + .015f, y - .07f * twist, z + .055f, color, a);
        }
    }

    private static float smooth(float value) {
        float t = Mth.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static void point(Matrix4f m, VertexConsumer out, float x, float y, float z, int tint, int alpha) {
        EffectGlow.vertex(out, m, x, y, z, alpha << 24 | tint, .5f, .5f);
    }
}
