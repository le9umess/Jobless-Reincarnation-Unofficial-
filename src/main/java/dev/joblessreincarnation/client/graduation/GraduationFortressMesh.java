package dev.joblessreincarnation.client.graduation;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The earthen dome the tutor raises, in blocks from the middle of the anchor block's top face: sixteen sides, four
 * courses of earth and a cap, an inner wall, and a ring of heaved soil at its foot. It grows course by course and
 * collapses into one piece per side and course, the cap into eight. The geometry follows the offline previews and
 * uses their five-part 128x64 sheet.
 */
final class GraduationFortressMesh {
    static final int SECTORS = 16, RISE_TICKS = 30, COLLAPSE_TICKS = 20;
    static final float OUTER = 3.0f, INNER = 2.7f;
    static final float INSIDE_SHADE = .62f;
    /** Degrees up from the foot of the four course lines and the foot of the cap. */
    private static final float[] LATITUDE = {0, 20, 40, 58, 74};
    /** Texel rows of each course, its foot then its top, and how many texel columns one side spans. */
    private static final int[][] COURSE_ROWS = {{64, 47}, {47, 30}, {30, 15}, {15, 0}};
    private static final int[] COURSE_COLUMNS = {16, 16, 16, 8};
    private static final float SHEET_WIDTH = 128, SHEET_HEIGHT = 64;
    private static final int CAP = 4;
    private static final float SKIRT_LIFT = .02f, SKIRT_INNER = OUTER - .12f, SKIRT_OUTER = OUTER + .78f;
    /** A point inside the dome; outer faces look away from it and inner faces toward it. */
    private static final float HEART_Y = .6f;

    /** Receives quads one vertex at a time; texture coordinates are fractions of the sheet. */
    interface Sink {
        void vertex(float x, float y, float z, float u, float v, float nx, float ny, float nz, float shade);
    }

    private static final Quads STANDING = standing();
    private static final List<Piece> PIECES = pieces(new Random(7));
    // Reused by the synchronous render callback while the dome rises or falls.
    private static final Quads MOVING = new Quads();

    /** The standing dome: its outer and inner walls and the heaved soil, built once. */
    static int standing(Sink out) {
        return STANDING.emit(out);
    }

    /** The dome growing out of the ground, progress 0 to 1; the open top shows its broken section. */
    static int rising(float progress, Sink out) {
        if (progress >= 1) return standing(out);
        MOVING.clear();
        build(MOVING, Math.max(0, progress));
        return MOVING.emit(out);
    }

    /** The dome breaking apart and sinking, progress 0 to 1; nothing is left at 1. */
    static int collapsing(float progress, Sink out) {
        if (progress >= 1) return 0;
        float t = Math.max(0, progress);
        MOVING.clear();
        float cracking = smooth(t / .18f);
        float gap = .07f * cracking;
        for (Piece piece : PIECES) {
            // The upper pieces fall first. Each one cracks free, drops, leans outward and tumbles.
            float tau = Math.max(0, t - piece.delay);
            float[] centre = piece.centre;
            float radial = (float) Math.hypot(centre[0], centre[2]);
            float outX = radial > 1e-6f ? centre[0] / radial : 0, outZ = radial > 1e-6f ? centre[2] / radial : 0;
            float[] fallen = {
                    centre[0] + outX * 1.1f * tau,
                    centre[1] - 16 * tau * tau - .03f * cracking * (piece.course + 1),
                    centre[2] + outZ * 1.1f * tau};
            double angle = Math.toRadians(piece.spin * tau * 1.6f + piece.wobble * cracking);
            float[] turned = new float[24];
            for (int k = 0; k < 8; k++) {
                float[] p = k < 4 ? piece.outer[k] : piece.inner[k - 4];
                rotate(piece.axis, angle, (p[0] - centre[0]) * (1 - gap), (p[1] - centre[1]) * (1 - gap),
                        (p[2] - centre[2]) * (1 - gap), turned, k * 3);
                for (int c = 0; c < 3; c++) turned[k * 3 + c] += fallen[c];
            }
            float[][] o = new float[4][], n = new float[4][];
            for (int k = 0; k < 4; k++) {
                o[k] = new float[] {turned[k * 3], turned[k * 3 + 1], turned[k * 3 + 2]};
                n[k] = new float[] {turned[k * 3 + 12], turned[k * 3 + 13], turned[k * 3 + 14]};
            }
            MOVING.add(o, piece.outerUv, 1, fallen, true);
            MOVING.add(n, piece.innerUv, INSIDE_SHADE, fallen, true);
            for (int a = 0; a < 4; a++) {
                int b = (a + 1) % 4;
                MOVING.add(new float[][] {o[a], o[b], n[b], n[a]}, sectionUv((piece.side + a) % 4), 1, fallen, true);
            }
        }
        // The heaved ring sinks back into the ground with the last of the pieces.
        skirt(MOVING, 1 - smooth((t - .6f) / .4f));
        return MOVING.emit(out);
    }

    /** How high the open top has grown, in blocks, for the soil it throws up. */
    static float rimHeight(float progress) {
        float height = 0;
        for (int course = 0; course < 4; course++) {
            float grown = grown(progress, course);
            if (grown <= 0) break;
            height = lerp(grown, point(course, 0, OUTER)[1], point(course + 1, 0, OUTER)[1]);
        }
        float cap = grown(progress, CAP);
        return cap > 0 ? lerp(cap, point(CAP, 0, OUTER)[1], OUTER) : height;
    }

    private static float grown(float progress, int course) {
        return smooth((progress * 5.4f - course) / 1.4f);
    }

    private static Quads standing() {
        var quads = new Quads();
        build(quads, 1);
        return quads;
    }

    private static void build(Quads quads, float progress) {
        float[][] topOuter = null, topInner = null;
        for (int course = 0; course < 4; course++) {
            float s = grown(progress, course);
            if (s <= 0) break;
            float[][] footOuter = ring(course, OUTER), footInner = ring(course, INNER);
            topOuter = between(footOuter, ring(course + 1, OUTER), s);
            topInner = between(footInner, ring(course + 1, INNER), s);
            for (int i = 0; i < SECTORS; i++) {
                int j = (i + 1) % SECTORS;
                quads.add(new float[][] {footOuter[i], footOuter[j], topOuter[j], topOuter[i]},
                        courseUv(course, i, s), 1, null, true);
                quads.add(new float[][] {footInner[i], footInner[j], topInner[j], topInner[i]},
                        innerUv(course, i, 0, s), INSIDE_SHADE, null, false);
            }
        }
        float cap = grown(progress, CAP);
        if (cap > 0) {
            float[][] footOuter = capRing(0, OUTER), footInner = capRing(0, INNER);
            topOuter = capRing(cap, OUTER);
            topInner = capRing(cap, INNER);
            for (int i = 0; i < SECTORS; i++) {
                int j = (i + 1) % SECTORS;
                quads.add(new float[][] {footOuter[i], footOuter[j], topOuter[j], topOuter[i]},
                        new float[][] {capUv(i, 0), capUv(i + 1, 0), capUv(i + 1, cap), capUv(i, cap)}, 1, null, true);
                quads.add(new float[][] {footInner[i], footInner[j], topInner[j], topInner[i]},
                        innerUv(3, i, .9f, 1), INSIDE_SHADE, null, false);
            }
        }
        if (topOuter != null && progress < 1) {
            for (int i = 0; i < SECTORS; i++) {
                int j = (i + 1) % SECTORS;
                quads.addUp(new float[][] {topOuter[i], topOuter[j], topInner[j], topInner[i]}, sectionUv(i % 4));
            }
        }
        skirt(quads, smooth(progress * 4));
    }

    /** A ring of turned soil lying on the ground, its outer edge broken by transparent texels. */
    private static void skirt(Quads quads, float spread) {
        if (spread <= 0) return;
        float outer = SKIRT_INNER + (SKIRT_OUTER - SKIRT_INNER) * spread;
        for (int i = 0; i < SECTORS; i++) {
            double a = angle(i), b = angle(i + 1);
            float u = 96 + (i % 4) * 8;
            quads.addUp(new float[][] {
                    {SKIRT_INNER * (float) Math.cos(a), SKIRT_LIFT, SKIRT_INNER * (float) Math.sin(a)},
                    {SKIRT_INNER * (float) Math.cos(b), SKIRT_LIFT, SKIRT_INNER * (float) Math.sin(b)},
                    {outer * (float) Math.cos(b), SKIRT_LIFT, outer * (float) Math.sin(b)},
                    {outer * (float) Math.cos(a), SKIRT_LIFT, outer * (float) Math.sin(a)}},
                    new float[][] {texel(u, 32), texel(u + 8, 32), texel(u + 8, 16), texel(u, 16)});
        }
    }

    private static final class Piece {
        int course, side;
        float[][] outer, inner, outerUv, innerUv;
        float[] centre, axis;
        float delay, spin, wobble;
    }

    private static List<Piece> pieces(Random random) {
        var result = new ArrayList<Piece>();
        for (int course = 0; course < 4; course++) {
            float[][] footOuter = ring(course, OUTER), topOuter = ring(course + 1, OUTER);
            float[][] footInner = ring(course, INNER), topInner = ring(course + 1, INNER);
            for (int i = 0; i < SECTORS; i++) {
                int j = (i + 1) % SECTORS;
                result.add(piece(random, course, i,
                        new float[][] {footOuter[i], footOuter[j], topOuter[j], topOuter[i]},
                        new float[][] {footInner[i], footInner[j], topInner[j], topInner[i]},
                        courseUv(course, i, 1), innerUv(course, i, 0, 1)));
            }
        }
        float[][] capOuter = ring(CAP, OUTER), capInner = ring(CAP, INNER);
        for (int i = 0; i < SECTORS; i += 2) {
            int j = (i + 1) % SECTORS, k = (i + 2) % SECTORS;
            result.add(piece(random, CAP, i,
                    new float[][] {capOuter[i], capOuter[j], capOuter[k], apex(OUTER)},
                    new float[][] {capInner[i], capInner[j], capInner[k], apex(INNER)},
                    new float[][] {capUv(i, 0), capUv(i + 1, 0), capUv(i + 2, 0), capUv(i, 1)},
                    innerUv(3, i, .9f, 1)));
        }
        return result;
    }

    private static Piece piece(Random random, int course, int side, float[][] outer, float[][] inner,
            float[][] outerUv, float[][] innerUv) {
        var piece = new Piece();
        piece.course = course;
        piece.side = side;
        piece.outer = outer;
        piece.inner = inner;
        piece.outerUv = outerUv;
        piece.innerUv = innerUv;
        piece.centre = new float[3];
        for (int k = 0; k < 4; k++) for (int c = 0; c < 3; c++) piece.centre[c] += (outer[k][c] + inner[k][c]) / 8;
        piece.delay = .10f + .07f * (4 - course) + random.nextFloat() * .12f;
        float x = random.nextFloat() * 2 - 1, y = random.nextFloat() * .6f - .3f, z = random.nextFloat() * 2 - 1;
        float length = (float) Math.max(1e-4, Math.sqrt(x * x + y * y + z * z));
        piece.axis = new float[] {x / length, y / length, z / length};
        piece.spin = 40 + random.nextFloat() * 70;
        piece.wobble = random.nextFloat() * 6 - 3;
        return piece;
    }

    /** Each vertex's radius differs a little, like hand-built earth; the foot stays round. */
    private static float lump(int course, int side) {
        if (course == 0) return 1;
        double h = Math.sin((course * 12.9898 + side % SECTORS * 78.233) * 43758.5453);
        return (float) (1 + .05 * (h - Math.floor(h) - .5) * 2);
    }

    private static double angle(int side) {
        return Math.PI * 2 * side / SECTORS;
    }

    private static float[] point(int course, int side, float radius) {
        double latitude = Math.toRadians(LATITUDE[course]), around = angle(side % SECTORS);
        double r = radius * lump(course, side);
        return new float[] {(float) (r * Math.cos(latitude) * Math.cos(around)), (float) (r * Math.sin(latitude)),
                (float) (r * Math.cos(latitude) * Math.sin(around))};
    }

    private static float[][] ring(int course, float radius) {
        var ring = new float[SECTORS][];
        for (int i = 0; i < SECTORS; i++) ring[i] = point(course, i, radius);
        return ring;
    }

    private static float[] apex(float radius) {
        return new float[] {0, 3 * radius / OUTER, 0};
    }

    private static float[][] capRing(float closed, float radius) {
        float[][] foot = ring(CAP, radius);
        float[] apex = apex(radius);
        var ring = new float[SECTORS][];
        for (int i = 0; i < SECTORS; i++) ring[i] = between(foot[i], apex, closed);
        return ring;
    }

    private static float[] between(float[] a, float[] b, float t) {
        return new float[] {lerp(t, a[0], b[0]), lerp(t, a[1], b[1]), lerp(t, a[2], b[2])};
    }

    private static float[][] between(float[][] a, float[][] b, float t) {
        var result = new float[a.length][];
        for (int i = 0; i < a.length; i++) result[i] = between(a[i], b[i], t);
        return result;
    }

    private static float[] texel(float u, float v) {
        return new float[] {u / SHEET_WIDTH, v / SHEET_HEIGHT};
    }

    /** One side of one course of the outer wall, as far up it as has grown. */
    private static float[][] courseUv(int course, int side, float grown) {
        int columns = COURSE_COLUMNS[course];
        float u = (side % (64 / columns)) * columns;
        float foot = COURSE_ROWS[course][0], top = COURSE_ROWS[course][1], v = foot + (top - foot) * grown;
        return new float[][] {texel(u, foot), texel(u + columns, foot), texel(u + columns, v), texel(u, v)};
    }

    private static float[][] innerUv(int course, int side, float from, float to) {
        float u = 64 + (side % 4) * 16, low = 64 - 8 * course - 8 * from, high = 64 - 8 * course - 8 * to;
        return new float[][] {texel(u, low), texel(u + 16, low), texel(u + 16, high), texel(u, high)};
    }

    private static float[] capUv(int side, float closed) {
        float r = 13 * (1 - closed);
        return texel((float) (80 + r * Math.cos(angle(side))), (float) (16 - r * Math.sin(angle(side))));
    }

    private static float[][] sectionUv(int part) {
        float u = 96 + part * 8;
        return new float[][] {texel(u, 6), texel(u + 8, 6), texel(u + 8, 0), texel(u, 0)};
    }

    private static void rotate(float[] axis, double angle, float x, float y, float z, float[] out, int at) {
        float c = (float) Math.cos(angle), s = (float) Math.sin(angle);
        float dot = (axis[0] * x + axis[1] * y + axis[2] * z) * (1 - c);
        out[at] = x * c + (axis[1] * z - axis[2] * y) * s + axis[0] * dot;
        out[at + 1] = y * c + (axis[2] * x - axis[0] * z) * s + axis[1] * dot;
        out[at + 2] = z * c + (axis[0] * y - axis[1] * x) * s + axis[2] * dot;
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static float smooth(float value) {
        float t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Quads with their normals, stored flat so the cached dome is emitted without rebuilding. */
    private static final class Quads {
        private static final int PER_VERTEX = 5, PER_QUAD = 4 * PER_VERTEX + 4;
        private float[] data = new float[PER_QUAD * 512];
        private int size;

        void clear() {
            size = 0;
        }

        /** away: the normal looks away from the reference point (the dome's heart if none), else toward it. */
        void add(float[][] p, float[][] uv, float shade, float[] reference, boolean away) {
            float[] n = normal(p);
            float rx = reference == null ? 0 : reference[0], ry = reference == null ? HEART_Y : reference[1],
                    rz = reference == null ? 0 : reference[2];
            float side = n[0] * ((p[0][0] + p[1][0] + p[2][0] + p[3][0]) / 4 - rx)
                    + n[1] * ((p[0][1] + p[1][1] + p[2][1] + p[3][1]) / 4 - ry)
                    + n[2] * ((p[0][2] + p[1][2] + p[2][2] + p[3][2]) / 4 - rz);
            store(p, uv, n, (side >= 0) == away, shade);
        }

        /** Soil lying open to the sky. */
        void addUp(float[][] p, float[][] uv) {
            float[] n = normal(p);
            store(p, uv, n, n[1] >= 0, 1);
        }

        /** Turned over, a quad also goes round the other way: Iris works its normal out from the corners again and drops this one. */
        private void store(float[][] p, float[][] uv, float[] n, boolean asItIs, float shade) {
            if (size + PER_QUAD > data.length) data = java.util.Arrays.copyOf(data, data.length * 2);
            for (int corner = 0; corner < 4; corner++) {
                int k = asItIs ? corner : (4 - corner) % 4;
                data[size++] = p[k][0];
                data[size++] = p[k][1];
                data[size++] = p[k][2];
                data[size++] = uv[k][0];
                data[size++] = uv[k][1];
            }
            float sign = asItIs ? 1 : -1;
            data[size++] = sign * n[0];
            data[size++] = sign * n[1];
            data[size++] = sign * n[2];
            data[size++] = shade;
        }

        /** The diagonals give a normal even where a cap quad closes to a point. */
        private static float[] normal(float[][] p) {
            float ax = p[2][0] - p[0][0], ay = p[2][1] - p[0][1], az = p[2][2] - p[0][2];
            float bx = p[3][0] - p[1][0], by = p[3][1] - p[1][1], bz = p[3][2] - p[1][2];
            float x = ay * bz - az * by, y = az * bx - ax * bz, z = ax * by - ay * bx;
            float length = (float) Math.sqrt(x * x + y * y + z * z);
            return length < 1e-6f ? new float[] {0, 1, 0} : new float[] {x / length, y / length, z / length};
        }

        int emit(Sink out) {
            for (int q = 0; q < size; q += PER_QUAD) {
                int n = q + 4 * PER_VERTEX;
                for (int k = 0; k < 4; k++) {
                    int i = q + k * PER_VERTEX;
                    out.vertex(data[i], data[i + 1], data[i + 2], data[i + 3], data[i + 4],
                            data[n], data[n + 1], data[n + 2], data[n + 3]);
                }
            }
            return size / PER_QUAD;
        }
    }

    private GraduationFortressMesh() {}
}
