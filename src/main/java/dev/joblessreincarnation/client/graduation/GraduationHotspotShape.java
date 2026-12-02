package dev.joblessreincarnation.client.graduation;

import java.util.Random;

/**
 * The ground a fireball left hot: a burn, a dull orange light, a broken ring at the reach that counts, and a few
 * wisps of heat twisting upward. All of it fades toward the end of its six seconds.
 */
final class GraduationHotspotShape {
    /** Half-widths of the burn and the light, in blocks. */
    static final float SCORCH_HALF = .8f, GLOW_HALF = 1.9f;
    /** The ring texture draws its line 13.5 texels from its middle (16 to the edge); the line lies at three blocks. */
    static final float RING_HALF = 3f * 16 / 13.5f;
    static final int WISPS = 4;
    private static final int WISP_STEPS = 14;
    private static final float WISP_HALF_WIDTH = .08f;
    private static final float APPEAR_TICKS = 5, FADE_TICKS = 60;

    /** Receives the wisp quads, coloured and unlit, relative to the middle of the hot surface. */
    interface WispSink {
        void vertex(float x, float y, float z, int red, int green, int blue, float alpha);
    }

    record Wisp(float x, float z, float phase, float sway, float height, float turns, float speed) {}

    /** Full from just after the strike, fading over its last three seconds. */
    static float strength(float age, float remaining) {
        return Math.clamp(age / APPEAR_TICKS, 0, 1) * Math.clamp(remaining / FADE_TICKS, 0, 1);
    }

    /** The same hot spot keeps the same wisps from frame to frame. */
    static Wisp[] wisps(long seed) {
        var random = new Random(seed);
        double heading = random.nextDouble() * Math.PI * 2;
        float acrossX = (float) Math.cos(heading), acrossZ = (float) Math.sin(heading);
        var wisps = new Wisp[WISPS];
        for (int n = 0; n < WISPS; n++) {
            float across = (n - 1.5f) * .42f + (random.nextFloat() - .5f) * .2f;
            float along = (random.nextFloat() - .5f) * .9f;
            wisps[n] = new Wisp(acrossX * across - acrossZ * along, acrossZ * across + acrossX * along,
                    random.nextFloat() * 6.28f, .1f + random.nextFloat() * .07f, 2 + random.nextFloat() * .9f,
                    1.2f + random.nextFloat() * .7f, .16f + random.nextFloat() * .08f);
        }
        return wisps;
    }

    /** Ribbons turned toward the viewer, swaying wider and thinning out as they rise. */
    static void drawWisps(Wisp[] wisps, float time, float strength, double eyeX, double eyeZ, WispSink out) {
        var x = new float[WISP_STEPS + 1];
        var y = new float[x.length];
        var z = new float[x.length];
        var sideX = new float[x.length];
        var sideZ = new float[x.length];
        for (Wisp wisp : wisps) {
            for (int i = 0; i <= WISP_STEPS; i++) {
                float s = (float) i / WISP_STEPS;
                float phase = wisp.phase + s * wisp.turns * 6.28f - time * wisp.speed;
                float reach = wisp.sway * (.35f + s);
                x[i] = wisp.x + (float) Math.sin(phase) * reach;
                z[i] = wisp.z + (float) Math.cos(phase * .8f) * reach;
                y[i] = .05f + s * wisp.height;
                double toEyeX = eyeX - x[i], toEyeZ = eyeZ - z[i], length = Math.hypot(toEyeX, toEyeZ);
                float half = WISP_HALF_WIDTH * (1 - .4f * s);
                sideX[i] = length < 1e-4 ? half : (float) (-toEyeZ / length) * half;
                sideZ[i] = length < 1e-4 ? 0 : (float) (toEyeX / length) * half;
            }
            for (int i = 0; i < WISP_STEPS; i++) {
                for (int edge = -1; edge < 1; edge++) {
                    wispVertex(out, x, y, z, sideX, sideZ, i, edge, strength);
                    wispVertex(out, x, y, z, sideX, sideZ, i, edge + 1, strength);
                    wispVertex(out, x, y, z, sideX, sideZ, i + 1, edge + 1, strength);
                    wispVertex(out, x, y, z, sideX, sideZ, i + 1, edge, strength);
                }
            }
        }
    }

    private static void wispVertex(WispSink out, float[] x, float[] y, float[] z, float[] sideX, float[] sideZ,
            int i, int edge, float strength) {
        float s = (float) i / WISP_STEPS;
        float alpha = edge != 0 ? 0 : .6f * strength * (float) (Math.sin(Math.min(1, s * 6) * Math.PI / 2)
                * Math.pow(1 - s, 1.1));
        out.vertex(x[i] + edge * sideX[i], y[i], z[i] + edge * sideZ[i],
                255, Math.round(150 + 70 * s), Math.round(72 + 100 * s), alpha);
    }

    private GraduationHotspotShape() {}
}
