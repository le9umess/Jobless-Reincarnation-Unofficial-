package dev.joblessreincarnation.client.graduation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How the cloud breaks up after the pass. A fixed low-resolution noise mask turns with the cloud, smaller toward
 * its rim; as the threshold rises, whole cells below it vanish, so holes open from the same places with stepped
 * edges, a later moment always keeping the earlier holes. The underside, the top and the distant mesh all test
 * the same horizontal position, so they share the holes. The noise is the one the previews used.
 *
 * <p>Cloud coordinates here are blocks from the cloud's middle, before its swelling, at no turn.</p>
 */
final class GraduationCloudDissolve {
    /** One mask cell, about a texel of the cloud sheet. */
    static final float CELL = .45f;
    /** The mask's grid sits at an angle, so its steps do not line up with the world's axes. */
    private static final float TILT = .35f;
    private static final int HALF = 128;

    /** A roomy spot inside a hole: its place and the radius of the circle that fits in it. */
    record Hole(float x, float z, float radius) {}

    private static final class Mask {
        static final float[] VALUES = bake();

        private static float[] bake() {
            var values = new float[4 * HALF * HALF];
            for (int a = -HALF; a < HALF; a++) {
                for (int b = -HALF; b < HALF; b++) values[(a + HALF) * 2 * HALF + b + HALF] = (float) cell(a, b);
            }
            return values;
        }
    }

    /** Where a cell of the mask grid is below the threshold, the cloud has gone. */
    static float value(int a, int b) {
        return a >= -HALF && a < HALF && b >= -HALF && b < HALF
                ? Mask.VALUES[(a + HALF) * 2 * HALF + b + HALF] : (float) cell(a, b);
    }

    /** The mask turned with the cloud, tested at positions relative to its middle. */
    static final class Frame {
        private final float cos, sin, perBlock, threshold;

        Frame(float turn, float width, float threshold) {
            cos = (float) Math.cos(turn + TILT);
            sin = (float) Math.sin(turn + TILT);
            perBlock = 1 / (width * CELL);
            this.threshold = threshold;
        }

        boolean eaten(float x, float z) {
            return value((int) Math.floor((x * cos + z * sin) * perBlock),
                    (int) Math.floor((z * cos - x * sin) * perBlock)) < threshold;
        }
    }

    /**
     * The threshold through the two hundred ticks of clearing, progress 0 to 1: a few bites at the rim first,
     * then holes that grow and join until only patches are left for the final fade.
     */
    static float threshold(float progress) {
        float[] at = {.06f, .22f, .42f, .65f, 1};
        float[] to = {0, .13f, .30f, .50f, .66f};
        if (progress <= at[0]) return 0;
        for (int i = 1; i < at.length; i++) {
            if (progress < at[i]) return to[i - 1] + (to[i] - to[i - 1]) * (progress - at[i - 1]) / (at[i] - at[i - 1]);
        }
        return to[to.length - 1];
    }

    /**
     * The roomiest spots of the holes at a threshold within limit blocks of the middle, the largest first and each
     * at least apart from the ones before it, in cloud coordinates.
     */
    static List<Hole> holes(float threshold, float limit, float apart) {
        int n = (int) Math.ceil(limit / CELL) + 1, size = 2 * n + 1, reach = (int) Math.ceil(6 / CELL);
        var open = new boolean[size * size];
        for (int b = -n; b <= n; b++) {
            for (int a = -n; a <= n; a++) {
                open[(b + n) * size + a + n] = Math.hypot((a + .5) * CELL, (b + .5) * CELL) < limit
                        && value(a, b) < threshold;
            }
        }
        int[] toSolid = distances(open, size);
        var found = new ArrayList<Hole>();
        for (int cb = 0; cb < size; cb++) {
            for (int ca = 0; ca < size; ca++) {
                if (!open[cb * size + ca]) continue;
                float radius = (float) Math.sqrt(Math.min(toSolid[cb * size + ca], reach * reach)) * CELL;
                if (radius < 1.2f) continue;
                // Back from the tilted grid to cloud coordinates.
                double x = (ca - n + .5) * CELL, z = (cb - n + .5) * CELL;
                found.add(new Hole((float) (x * Math.cos(TILT) - z * Math.sin(TILT)),
                        (float) (x * Math.sin(TILT) + z * Math.cos(TILT)), radius));
            }
        }
        found.sort(Comparator.comparingDouble((Hole h) -> h.radius).reversed());
        var kept = new ArrayList<Hole>();
        for (Hole hole : found) {
            if (kept.stream().allMatch(other -> Math.hypot(other.x - hole.x, other.z - hole.z) >= apart)) kept.add(hole);
        }
        return kept;
    }

    /**
     * The squared distance, in cells, from each cell to the nearest one still solid, everything outside the grid
     * counting as solid: down the columns first, then across the rows along the lowest parabolas.
     */
    private static int[] distances(boolean[] open, int size) {
        int padded = size + 2;
        var column = new int[padded * padded];
        for (int a = 0; a < padded; a++) {
            for (int b = 0, gap = 0; b < padded; b++) {
                gap = solid(open, size, a - 1, b - 1) ? 0 : gap + 1;
                column[b * padded + a] = gap;
            }
            for (int b = padded - 1, gap = 0; b >= 0; b--) {
                gap = solid(open, size, a - 1, b - 1) ? 0 : gap + 1;
                column[b * padded + a] = Math.min(column[b * padded + a], gap);
            }
        }
        var result = new int[size * size];
        var nearest = new int[padded];
        var from = new double[padded + 1];
        for (int b = 1; b <= size; b++) {
            int k = 0;
            nearest[0] = 0;
            from[0] = Double.NEGATIVE_INFINITY;
            from[1] = Double.POSITIVE_INFINITY;
            for (int q = 1; q < padded; q++) {
                double meet = meeting(column, b * padded, nearest[k], q);
                while (meet <= from[k]) meet = meeting(column, b * padded, nearest[--k], q);
                nearest[++k] = q;
                from[k] = meet;
                from[k + 1] = Double.POSITIVE_INFINITY;
            }
            k = 0;
            for (int a = 1; a <= size; a++) {
                while (from[k + 1] < a) k++;
                int p = nearest[k], rise = column[b * padded + p];
                result[(b - 1) * size + a - 1] = (a - p) * (a - p) + rise * rise;
            }
        }
        return result;
    }

    private static boolean solid(boolean[] open, int size, int a, int b) {
        return a < 0 || b < 0 || a >= size || b >= size || !open[b * size + a];
    }

    /** Where the parabola from column q drops below the one from column p, in one row. */
    private static double meeting(int[] column, int row, int p, int q) {
        double atP = (double) column[row + p] * column[row + p] + (double) p * p;
        double atQ = (double) column[row + q] * column[row + q] + (double) q * q;
        return (atQ - atP) / (2.0 * (q - p));
    }

    private static double cell(int a, int b) {
        double x = (a + .5) * CELL, z = (b + .5) * CELL;
        double noise = .55 * noise(21, x / 11, z / 11) + .3 * noise(22, x / 4.5, z / 4.5) + .15 * noise(23, x / 1.6, z / 1.6);
        return noise - .2 * smooth((Math.hypot(x, z) - 8) / 30);
    }

    /** Smooth value noise from 0 to 1. */
    private static double noise(int seed, double x, double y) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        double fx = smooth(x - xi), fy = smooth(y - yi);
        return (hash(seed, xi, yi) * (1 - fx) + hash(seed, xi + 1, yi) * fx) * (1 - fy)
                + (hash(seed, xi, yi + 1) * (1 - fx) + hash(seed, xi + 1, yi + 1) * fx) * fy;
    }

    private static double hash(int seed, int x, int y) {
        int n = x * 374761393 + y * 668265263 + seed * 1442695041;
        n = (n ^ (n >>> 13)) * 1274126177;
        return Integer.toUnsignedLong(n ^ (n >>> 16)) / 4294967296.0;
    }

    private static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private GraduationCloudDissolve() {}
}
