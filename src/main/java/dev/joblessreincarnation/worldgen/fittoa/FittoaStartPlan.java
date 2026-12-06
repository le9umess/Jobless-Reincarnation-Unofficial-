package dev.joblessreincarnation.worldgen.fittoa;

import dev.joblessreincarnation.worldgen.region.RegionSeed;
import net.minecraft.core.BlockPos;

import java.util.Random;

/** Local columns of the version-4 starting area. All candidates can be evaluated without a world or chunk. */
record FittoaStartPlan(int spawnX, int spawnZ, int bendX, int bendZ, int meadowX, int meadowZ,
                       int rise, int roadTail, int attempts, boolean fallback) {
    static final int MAX_ATTEMPTS = 32;
    static final int STRAIGHT_END = 271;
    static final int TEACHER_TURN = 263;
    static final int RESERVE_STEP = 32;
    static final int PLATEAU = 12;
    static final double OUTER_SLOPE = 36;

    static FittoaStartPlan choose(RegionSeed seed, int budget) {
        Random rng = seed.stream("draft3/landmarks");
        int limit = Math.clamp(budget, 0, MAX_ATTEMPTS);
        for (int attempt = 1; attempt <= limit; attempt++) {
            int bend = 88 + (rng.nextBoolean() ? 1 : -1) * rng.nextInt(5, 12);
            int x = 88 + (rng.nextBoolean() ? 1 : -1) * 8 * rng.nextInt(4, 7);
            var candidate = new FittoaStartPlan(bend + rng.nextInt(-3, 4), rng.nextInt(340, 354),
                    bend, rng.nextInt(310, 321), x, 175 + 8 * rng.nextInt(12, 17),
                    rng.nextInt(2, 5), rng.nextInt(24, 31), attempt, false);
            if (candidate.fits()) return candidate;
        }
        // West meadow, east bend, two clear reserves; the fallback consumes no more seed values.
        return new FittoaStartPlan(96, 351, 96, 315, 48, 287, 3, 26, limit, true);
    }

    private boolean fits() {
        int dx = Math.abs(meadowX - 88), dz = meadowZ - 175;
        double travel = Math.hypot(dx, dz);
        if (travel < 96 || travel > 136 || dx > dz * Math.tan(Math.PI / 8)) return false;
        var junction = junction(meadowX, meadowZ);
        double fromRoad = Math.hypot(junction.getX() - meadowX, junction.getZ() - meadowZ);
        if (fromRoad < 32 || fromRoad > 48) return false;
        for (int i = 0; i < 3; i++) {
            double fromSpawn = Math.hypot(spawnX - meadowX, spawnZ - meadowZ - i * RESERVE_STEP);
            if (fromSpawn < (i == 0 ? 40 : 27)) return false;
        }
        return true;
    }

    int roadX(int z) {
        if (z <= STRAIGHT_END) return 88;
        if (z <= bendZ) return blend(88, bendX, (z - STRAIGHT_END) / (double)(bendZ - STRAIGHT_END));
        return blend(bendX, spawnX, (z - bendZ) / (double)(spawnZ - bendZ));
    }

    /** Nearest actual centreline column; retain the northernmost tied column on replay. */
    BlockPos junction(int x, int z) {
        long best = Long.MAX_VALUE;
        int chosen = 175;
        for (int at = 175; at <= spawnZ + roadTail; at++) {
            long dx = (long)roadX(at) - x, dz = (long)at - z;
            long distance = dx * dx + dz * dz;
            if (distance < best) {
                best = distance;
                chosen = at;
            }
        }
        return new BlockPos(roadX(chosen), 0, chosen);
    }

    static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static int blend(int from, int to, double t) {
        return (int)Math.round(from + (to - from) * smooth(t));
    }
}
