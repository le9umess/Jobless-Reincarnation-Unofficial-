package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** The tutor's storm, all in field-relative coordinates. The lower and upper surfaces share a rim. */
final class GraduationCloudShape {
    static final float BASE_HEIGHT = 24f;
    static final float RADIUS = 50f;
    static final float TOP_HEIGHT = 52f;

    private static final int RAIN_END = GraduationScenePayload.CHANT_TICKS + GraduationScenePayload.RAIN_TICKS;
    private static final int SECTORS = 24;
    private static final int RIM = 4;
    // +X and a little +Z, aligned with the direction in which the rain front crosses the field.
    private static final float WIND_X = .960f, WIND_Z = .280f;

    // From the underside's pale centre to the scalloped rim, then back over the tower and anvil.
    // Offsetting the upper rings downwind lets the crown overhang a narrower column.
    private record Ring(float centreX, float radiusX, float radiusZ, float height,
                        float upperGrowth, float light, float opacity) {}

    private static final Ring[] PROFILE = {
            new Ring(  0,   0,   0, 26.0f, 0,    1.00f, .75f),
            new Ring( -1,   8,   7, 25.4f, 0,     .98f, .90f),
            new Ring( -2,  23,  20, 24.0f, 0,     .94f, 1.00f),
            new Ring(  0,  36,  31, 25.4f, 0,     .89f, 1.00f),
            new Ring(  2,  43,  37, 28.1f, 0,     .99f, .21f),
            new Ring(  1,  36,  31, 31.8f, .18f, .67f, .96f),
            new Ring(-10,  20,  18, 35.5f, .52f, .68f, .98f),
            new Ring( -7,  19,  15, 41.8f, .84f, .78f, .97f),
            new Ring(  9,  32,  19, 46.0f, 1,    .89f, .83f),
            new Ring(  6,  28,  16, 47.9f, 1,    .97f, .97f),
            new Ring( -7,   0,   0, 50.6f, 1,   1.00f, .99f)
    };

    // The render callback is synchronous. Each vertex is computed once and shared by adjacent
    // quads; nothing is retained about a scene between calls.
    private static final int POINTS = PROFILE.length * SECTORS;
    private static final float[] X = new float[POINTS], Y = new float[POINTS], Z = new float[POINTS];
    private static final float[] U = new float[POINTS], V = new float[POINTS];
    private static final int[] TINT = new int[POINTS], ALPHA = new int[POINTS];
    // Heights before any thickening, for the upper surface's texture, and the inverse of the swelling.
    private static final float[] SHEET_Y = new float[POINTS];
    private static float narrowing = 1;
    /** While holes open, quads are cut into pieces about this long, in blocks, and those in a hole left out. */
    private static final float HOLE_PIECE = .9f;
    private static final float[] CX = new float[4], CY = new float[4], CZ = new float[4];
    private static final float[] CU = new float[4], CV = new float[4], CT = new float[4], CA = new float[4];

    /**
     * How an examinee's cloud differs from the tutor's: a supercell is wider and thicker with a tighter spiral,
     * clearing unwinds the spiral (loosen, 0 to 1) and eats holes below the dissolve threshold.
     */
    record Shape(float width, float thickness, float tighten, float loosen, float holes) {
        static final Shape PLAIN = new Shape(1, 1, 0, 0, 0);
    }

    /** How far the mature mesh has turned. */
    static float turn(float chant, float matureAge) {
        return .76f * chant + .0038f * matureAge;
    }

    static void draw(Matrix4f matrix, VertexConsumer out, Vec3 centre, float stormTicks,
                     float opacity, boolean distant) {
        if (stormTicks < 0 || stormTicks >= RAIN_END + GraduationSkyPayload.CLEARING_TICKS || opacity <= 0) return;
        float age = Math.min(stormTicks, RAIN_END);
        float fade = Mth.clamp(opacity, 0f, 1f) * (1 - smooth((stormTicks - RAIN_END) / GraduationSkyPayload.CLEARING_TICKS));
        // The wisps, shelf and crown develop throughout the chant. Once it matures the same
        // cloud keeps rolling at its former speed through the rain without restarting the mesh.
        float chant = GraduationWeatherTiming.chantFraction(age);
        float matureAge = Math.max(0, age - GraduationScenePayload.CHANT_TICKS);
        mesh(matrix, out, chant, matureAge, fade, distant, Shape.PLAIN, pattern(centre));
    }

    /**
     * The examinee's cloud keeps its own time: how far it has formed (0 to 1) and how long the formed mesh has
     * been turning, which may slow while the cloud is let go and has no upper limit.
     */
    static void drawOnClock(Matrix4f matrix, VertexConsumer out, Vec3 centre, float formation, float matureAge,
                            float opacity, boolean distant, Shape shape) {
        drawOnClock(matrix, out, formation, matureAge, opacity, distant, shape, pattern(centre));
    }

    /** The same on a chosen pattern, which turns the billows and wisps: a field storm keeps its own. */
    static void drawOnClock(Matrix4f matrix, VertexConsumer out, float formation, float matureAge, float opacity,
                            boolean distant, Shape shape, float pattern) {
        if (opacity <= 0) return;
        mesh(matrix, out, Mth.clamp(formation, 0f, 1f), Math.max(0, matureAge),
                Mth.clamp(opacity, 0f, 1f), distant, shape, pattern);
    }

    private static float pattern(Vec3 centre) {
        return ((Mth.floor(centre.x) * 31 ^ Mth.floor(centre.z)) & 255) * (Mth.TWO_PI / 256f);
    }

    private static void mesh(Matrix4f matrix, VertexConsumer out, float chant, float matureAge,
                             float fade, boolean distant, Shape shape, float pattern) {
        drawWisps(matrix, out, chant, pattern, fade, distant, shape.width());
        float gathering = smooth((chant - .215f) / .455f);
        if (gathering <= 0) return;
        float width = shape.width(), thickness = shape.thickness();
        narrowing = 1 / width;

        float spread = .38f + .62f * smooth((chant - .205f) / .665f);
        float towering = GraduationWeatherTiming.crownRise(chant);
        float lowerBy = 7 * (1 - smooth((chant - .24f) / .615f));
        float fillCentre = smooth((chant - .37f) / .305f);
        float rotation = turn(chant, matureAge);
        // The inner band gathers faster, but its lead must stay bounded during sustained rain.
        float shear = .96f * (1f - (float) Math.exp(-chant / .63f - matureAge / 126f))
                * (1 - .85f * shape.loosen()) + shape.tighten();
        int stride = distant ? 2 : 1;
        for (int i = 0; i < SECTORS; i += stride) {
            float angle = i * (Mth.TWO_PI / SECTORS);
            float ca = Mth.cos(angle), sa = Mth.sin(angle);
            float lobe = .054f * Mth.sin(3 * angle - .42f * rotation + pattern)
                    + .031f * Mth.cos(5 * angle - .26f * rotation + .8f)
                    + .018f * Mth.sin(7 * angle + .3f * rotation);
            float wave = .77f * Mth.cos(3 * angle + pattern - .8f * rotation)
                    + .44f * Mth.sin(5 * angle + .5f * rotation);
            // Higher billows bunch at the upwind end; the downwind end has a thinner lip.
            float billow = .8f * Mth.sin(3 * angle + .5f) + .45f * Mth.cos(5 * angle + 1.2f) - ca;
            for (int row = 0; row < PROFILE.length; row++) {
                Ring ring = PROFILE[row];
                int v = row * SECTORS + i;
                float outline = (1 + lobe) * spread;
                float along = (ring.centreX * spread + ring.radiusX * outline * ca) * width;
                float across = ring.radiusZ * outline * sa * width;
                X[v] = along * WIND_X - across * WIND_Z;
                Z[v] = along * WIND_Z + across * WIND_X;
                float radial = ring.radiusX / PROFILE[RIM].radiusX;
                float rise = Mth.lerp(towering, .09f, 1f);
                float height = row > RIM ? PROFILE[RIM].height + (ring.height - PROFILE[RIM].height) * rise : ring.height;
                Y[v] = lowerBy + height + radial * (wave + ring.upperGrowth * (billow - wave) * towering);
                SHEET_Y[v] = Y[v];
                // A thicker cloud raises its crown from the same rim, so the underside and the rain stay put.
                if (row > RIM && thickness != 1) Y[v] = Y[RIM * SECTORS + i] + (Y[v] - Y[RIM * SECTORS + i]) * thickness;
                if (row <= RIM) {
                    float uvAngle = angle - rotation - shear * (1f - radial);
                    U[v] = .5f + .481f * radial * Mth.cos(uvAngle);
                    V[v] = .375f + .361f * radial * Mth.sin(uvAngle);
                }
                float daylight = 1f - (ring.radiusX == 0 ? 0 : .08f * (1 - Mth.cos(angle + .57f)));
                int shade = (int) (255 * ring.light * daylight);
                TINT[v] = shade * 0x010101;
                float fill = Mth.lerp(Math.min(1, radial * 2), fillCentre, 1f);
                float upper = ring.upperGrowth == 0 ? 1f : Mth.lerp(ring.upperGrowth, 1f, towering);
                ALPHA[v] = (int) (255 * fade * gathering * ring.opacity * fill * upper);
            }
        }
        var holes = shape.holes() > 0 ? new GraduationCloudDissolve.Frame(rotation, width, shape.holes()) : null;
        for (int row = 0; row < PROFILE.length - 1; row++) {
            boolean underside = row < RIM;
            for (int i = 0; i < SECTORS; i += stride) {
                int first = row * SECTORS + i;
                int next = row * SECTORS + (i + stride) % SECTORS;
                if (holes == null) {
                    vertex(matrix, out, first, underside);
                    vertex(matrix, out, next, underside);
                    vertex(matrix, out, next + SECTORS, underside);
                    vertex(matrix, out, first + SECTORS, underside);
                } else eatenQuad(matrix, out, first, next, underside, holes);
            }
        }
    }

    /**
     * The same quad cut into small pieces, leaving out those whose middle is in a hole. Kept pieces side by side
     * are joined, so the holes' edges are steps and the rest of the surface is unchanged.
     */
    private static void eatenQuad(Matrix4f matrix, VertexConsumer out, int first, int next, boolean underside,
                                  GraduationCloudDissolve.Frame holes) {
        corner(0, first, underside);
        corner(1, next, underside);
        corner(2, next + SECTORS, underside);
        corner(3, first + SECTORS, underside);
        if (CA[0] + CA[1] + CA[2] + CA[3] <= 0) return;
        int across = pieces(Math.max(span(0, 1), span(3, 2))), up = pieces(Math.max(span(0, 3), span(1, 2)));
        for (int j = 0; j < up; j++) {
            float low = (float) j / up, high = (float) (j + 1) / up, middle = (low + high) / 2;
            int start = -1;
            for (int k = 0; k <= across; k++) {
                float s = (k + .5f) / across;
                boolean kept = k < across && !holes.eaten(at(CX, s, middle), at(CZ, s, middle));
                if (kept && start < 0) start = k;
                else if (!kept && start >= 0) {
                    float left = (float) start / across, right = (float) k / across;
                    piece(matrix, out, left, low);
                    piece(matrix, out, right, low);
                    piece(matrix, out, right, high);
                    piece(matrix, out, left, high);
                    start = -1;
                }
            }
        }
    }

    private static void corner(int k, int i, boolean underside) {
        CX[k] = X[i];
        CY[k] = Y[i];
        CZ[k] = Z[i];
        CU[k] = textureU(i, underside);
        CV[k] = textureV(i, underside);
        CT[k] = TINT[i] & 255;
        CA[k] = ALPHA[i];
    }

    private static float span(int a, int b) {
        return (float) Math.hypot(CX[b] - CX[a], CZ[b] - CZ[a]);
    }

    private static int pieces(float length) {
        return Mth.clamp(Mth.ceil(length / HOLE_PIECE), 1, 24);
    }

    private static float at(float[] values, float s, float t) {
        return Mth.lerp(t, Mth.lerp(s, values[0], values[1]), Mth.lerp(s, values[3], values[2]));
    }

    private static void piece(Matrix4f matrix, VertexConsumer out, float s, float t) {
        emit(matrix, out, at(CX, s, t), at(CY, s, t), at(CZ, s, t), at(CU, s, t), at(CV, s, t),
                Math.round(at(CT, s, t)) * 0x010101, Math.round(at(CA, s, t)));
    }

    /** Clip a rain vertex to both the field disk and the scalloped rim just drawn at this LOD. */
    static float rainEdgeScale(double x, double z, boolean distant) {
        return rainEdgeScale(x, z, distant, GraduationScenePayload.RAIN_RADIUS - .12, 30);
    }

    /** The same for a field of another size: its disc, and the middle its mature cloud always covers. */
    static float rainEdgeScale(double x, double z, boolean distant, double radius, double inner) {
        double distanceSq = x * x + z * z;
        // The mature cloud encloses this central disk even at its coarsest LOD.
        if (distanceSq <= Math.min(inner * inner, radius * radius)) return 1;
        double scale = Math.min(1, radius / Math.sqrt(distanceSq));
        int stride = distant ? 2 : 1;
        int a = (RIM + 1) * SECTORS - stride;
        for (int i = 0; i < SECTORS; i += stride) {
            int b = RIM * SECTORS + i;
            double ex = X[b] - X[a], ez = Z[b] - Z[a];
            double cross = x * ez - z * ex;
            if (cross > 0) {
                double alongEdge = (X[a] * z - Z[a] * x) / cross;
                if (alongEdge >= 0 && alongEdge <= 1) {
                    double alongRay = (X[a] * ez - Z[a] * ex) / cross;
                    return (float) Math.min(scale, alongRay * .99);
                }
            }
            a = b;
        }
        return (float) scale;
    }

    private static void vertex(Matrix4f matrix, VertexConsumer out, int i, boolean underside) {
        emit(matrix, out, X[i], Y[i], Z[i], textureU(i, underside), textureV(i, underside), TINT[i], ALPHA[i]);
    }

    // The upper 192 texel rows hold the cloud floor. The last 64 carry sunlit crown billows, mapped as if the
    // cloud had not swollen, so a supercell does not run off the sheet.
    private static float textureU(int i, boolean underside) {
        return underside ? U[i] : .5f + X[i] * narrowing * .0083f;
    }

    private static float textureV(int i, boolean underside) {
        return underside ? V[i] : .844f + Z[i] * narrowing * .00175f + (SHEET_Y[i] - 32f) * .0024f;
    }

    private static final int WISP_STEPS = 12;
    private static final float[] WISP_X = new float[(WISP_STEPS + 1) * 3];
    private static final float[] WISP_Y = new float[WISP_X.length], WISP_Z = new float[WISP_X.length];
    private static final int[] WISP_ALPHA = new int[WISP_X.length];

    private static void drawWisps(Matrix4f matrix, VertexConsumer out, float chant,
                                  float pattern, float opacity, boolean distant, float width) {
        float weight = smooth((chant - .05f) / .14f) * (1 - smooth((chant - .40f) / .26f)) * opacity;
        if (weight <= 0) return;
        float drift = smooth((chant - .07f) / .525f);
        int steps = distant ? WISP_STEPS / 2 : WISP_STEPS;
        for (int arm = 0; arm < 3; arm++) {
            float heading = pattern + arm * 2.17f;
            for (int i = 0; i <= steps; i++) {
                float t = (float) i / steps;
                float angle = heading + .32f * drift + t * (1.03f + .13f * arm) + .39f * t * drift;
                float radius = 45 - 18 * t - drift * (9 + t * 12) - arm;
                float taper = Mth.sin(t * Mth.PI);
                float halfWidth = (.14f + 2.8f * taper) * (.45f + .55f * drift);
                float y = 30.3f + arm * 1.6f + 3 * (1 - t) - 3 * drift + .7f * Mth.sin(angle * 3);
                for (int edge = 0; edge < 3; edge++) {
                    int k = i * 3 + edge;
                    float r = radius + (edge - 1) * halfWidth;
                    WISP_X[k] = r * Mth.cos(angle) * width;
                    WISP_Z[k] = r * Mth.sin(angle) * width;
                    WISP_Y[k] = y + (edge == 1 ? .52f * taper : 0);
                    WISP_ALPHA[k] = edge == 1 ? (int) (178 * taper * weight) : 0;
                }
            }
            for (int i = 0; i < steps; i++) {
                for (int edge = 0; edge < 2; edge++) {
                    int k = i * 3 + edge;
                    wispVertex(matrix, out, k, 1 / width);
                    wispVertex(matrix, out, k + 1, 1 / width);
                    wispVertex(matrix, out, k + 4, 1 / width);
                    wispVertex(matrix, out, k + 3, 1 / width);
                }
            }
        }
    }

    private static void wispVertex(Matrix4f matrix, VertexConsumer out, int k, float unscale) {
        emit(matrix, out, WISP_X[k], WISP_Y[k], WISP_Z[k],
                .5f + WISP_X[k] * unscale * .008f, .875f + WISP_Z[k] * unscale * .002f, 0xCFDAE6, WISP_ALPHA[k]);
    }

    private static void emit(Matrix4f matrix, VertexConsumer out, float x, float y, float z,
                             float u, float v, int tint, int alpha) {
        out.addVertex(matrix, x, y, z)
                .setColor(tint >> 16 & 255, tint >> 8 & 255, tint & 255, alpha)
                .setUv(u, v)
                .setLight(LightTexture.FULL_BRIGHT);
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private GraduationCloudShape() {}
}
