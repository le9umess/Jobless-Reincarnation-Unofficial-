package dev.joblessreincarnation.client.graduation;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the sun comes through the clearing cloud: shafts only through actual holes of the dissolve mask, picked
 * once when they appear and then carried round with the cloud. The first comes through the biggest hole that
 * lights ground near the field; two more join for nearby viewers.
 */
final class GraduationSunbeams {
    /** The sun slants the shafts, but never more than this from straight down. */
    private static final double STEEPEST = Math.toRadians(35);
    private static final float FIRST_REACH = 20, LATER_REACH = 24, APART = 8, ROOMY = 2;
    private static final float FIRST_ALONE = .18f, EACH_OF_THREE = .15f;

    /** A shaft through the hole at these cloud coordinates. */
    record Beam(float x, float z, float radius) {}

    private static final class Candidates {
        // Only holes roomy enough for a shaft that shows.
        static final List<GraduationCloudDissolve.Hole> EARLY = roomy(.42f, 5);
        static final List<GraduationCloudDissolve.Hole> LATE = roomy(.65f, 7);

        private static List<GraduationCloudDissolve.Hole> roomy(float progress, float apart) {
            return GraduationCloudDissolve.holes(GraduationCloudDissolve.threshold(progress), 30, apart).stream()
                    .filter(hole -> hole.radius() >= ROOMY).toList();
        }
    }

    /**
     * Bakes the mask and finds the roomy holes. It takes a few hundredths of a second, so the client does it in the
     * background as a cloud forms rather than in the frame where the first shaft appears.
     */
    static void prepare() {
        java.util.Objects.requireNonNull(Candidates.EARLY);
    }

    /** Blocks sideways per block fallen, from the sun's angle (0 at noon); it sets toward the west. */
    static float slant(float sunAngle) {
        double angle = Math.IEEEremainder(sunAngle, Math.PI * 2);
        return (float) Math.tan(Math.clamp(angle, -STEEPEST, STEEPEST));
    }

    /** Full by day, gone by the time the sun is below the horizon. */
    static float daylight(float sunAngle) {
        return (float) Math.clamp((Math.cos(sunAngle) + .1) / .4, 0, 1);
    }

    /** Where a hole's shaft meets the ground below: its place at this turn, moved by the sun's slant. */
    static float[] landing(Beam beam, float turn, float width, float slant, float fall) {
        float[] top = above(beam, turn, width);
        return new float[] {top[0] + slant * fall, top[1]};
    }

    /** The hole's position at this turn, relative to the cloud's middle. */
    static float[] above(Beam beam, float turn, float width) {
        float cos = (float) Math.cos(turn), sin = (float) Math.sin(turn);
        return new float[] {(beam.x * cos - beam.z * sin) * width, (beam.x * sin + beam.z * cos) * width};
    }

    /** Up to three shafts for a cloud at this turn, the first one the one a lone shaft uses. */
    static List<Beam> choose(float turn, float width, float slant, float fall) {
        var chosen = new ArrayList<Beam>();
        pick(chosen, Candidates.EARLY, FIRST_REACH, 1, turn, width, slant, fall);
        pick(chosen, Candidates.LATE, LATER_REACH, 3, turn, width, slant, fall);
        return chosen;
    }

    private static void pick(List<Beam> chosen, List<GraduationCloudDissolve.Hole> holes, float reach, int upTo,
            float turn, float width, float slant, float fall) {
        // Holes whose light lands within reach first; if too few do, the nearest of the rest.
        var sorted = new ArrayList<>(holes);
        sorted.sort((a, b) -> {
            double first = distance(a, turn, width, slant, fall), second = distance(b, turn, width, slant, fall);
            boolean near = first <= reach, other = second <= reach;
            if (near != other) return near ? -1 : 1;
            return near ? Float.compare(b.radius(), a.radius()) : Double.compare(first, second);
        });
        for (var hole : sorted) {
            if (chosen.size() >= upTo) return;
            if (chosen.stream().allMatch(b -> Math.hypot(b.x - hole.x(), b.z - hole.z()) >= APART))
                chosen.add(new Beam(hole.x(), hole.z(), Math.min(2.8f, hole.radius() * .8f)));
        }
    }

    private static double distance(GraduationCloudDissolve.Hole hole, float turn, float width, float slant, float fall) {
        float[] land = landing(new Beam(hole.x(), hole.z(), 0), turn, width, slant, fall);
        return Math.hypot(land[0], land[1]);
    }

    /** The first shaft's brightness, easing down to match the others as they join. */
    static float brightness(int index, float first, float later) {
        return index == 0 ? first * (FIRST_ALONE + (EACH_OF_THREE - FIRST_ALONE) * later)
                : later * EACH_OF_THREE;
    }

    private GraduationSunbeams() {}
}
