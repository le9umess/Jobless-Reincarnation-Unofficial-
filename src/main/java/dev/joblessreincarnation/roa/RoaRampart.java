package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironmentData;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** West gate rev02. Only the saved city origin is needed, even across unloaded chunks. */
record RoaRampart(BlockPos city) {
    private static final int WEST = 4, EAST = 43, NORTH = 72, SOUTH = 134;
    // Lowest forbidden foot height, in half blocks. Zero leaves the whole column open.
    private static final byte[][] FLOOR = new byte[SOUTH - NORTH + 1][EAST - WEST + 1];

    static {
        // Towers and lookout. Leave the avenue underneath open.
        rows(72, 103, 4, 20, 11);
        rows(92, 102, 17, 23, 5);
        rows(93, 93, 21, 22, 4);   // both gates, including when a player leaves either open
        rows(94, 94, 21, 22, 4.5); // lower half of the first stair
        // Curtain, dogleg and southwest tower.
        rows(101, 102, 9, 16, 10);
        rows(103, 108, 9, 19, 10);
        rows(109, 109, 9, 23, 10);
        rows(110, 112, 11, 23, 10);
        rows(113, 113, 11, 24, 10);
        rows(114, 114, 11, 25, 10);
        rows(115, 115, 11, 27, 10);
        rows(116, 116, 11, 28, 10);
        rows(117, 117, 11, 29, 10);
        rows(118, 118, 19, 30, 10);
        rows(119, 119, 21, 32, 10);
        rows(120, 120, 22, 33, 10);
        rows(121, 121, 23, 34, 10);
        rows(122, 122, 25, 43, 10);
        rows(123, 123, 26, 43, 10);
        rows(124, 124, 27, 43, 10);
        rows(125, 125, 28, 43, 10);
        rows(126, 134, 30, 43, 10);
        // Three stone caps reached by a one-block jump from the walk.
        rows(115, 115, 28, 28, 13);
        rows(117, 117, 30, 30, 13);
        rows(120, 120, 34, 34, 15);
    }

    private static void rows(int z1, int z2, int x1, int x2, double feet) {
        for (int z = z1; z <= z2; z++)
            Arrays.fill(FLOOR[z - NORTH], x1 - WEST, x2 + 1 - WEST, (byte)(feet * 2));
    }

    static @Nullable RoaRampart active(Level level) {
        if (!(level instanceof ServerLevel server) || level.dimension() != Level.OVERWORLD) return null;
        return of(RoaEnvironmentData.active(server.getChunkSource().randomState()));
    }

    static @Nullable RoaRampart of(@Nullable RoaEnvironment env) {
        return env != null && env.westGateUpgrade() ? new RoaRampart(env.landmarks().at("city_origin")) : null;
    }

    boolean blocks(AABB body) {
        Vec3 feet = body.getBottomCenter();
        return crosses(feet, feet, body.getXsize());
    }

    /** Sweep the horizontal footprint at foot level. A head reaching Y5 at the street entrance is fine. */
    boolean crosses(Vec3 from, Vec3 to, double width) {
        double y = from.y - city.getY(), endY = to.y - city.getY();
        if (Math.max(y, endY) < 4 || Math.min(y, endY) >= 48) return false;
        double x = from.x - city.getX(), z = from.z - city.getZ();
        double endX = to.x - city.getX(), endZ = to.z - city.getZ(), r = width * .5;
        int left = Math.max(WEST, Mth.floor(Math.min(x, endX) - r));
        int right = Math.min(EAST, Mth.ceil(Math.max(x, endX) + r) - 1);
        int front = Math.max(NORTH, Mth.floor(Math.min(z, endZ) - r));
        int back = Math.min(SOUTH, Mth.ceil(Math.max(z, endZ) + r) - 1);
        if (left > right) return false;
        for (int k = front; k <= back; k++) {
            for (int i = left; i <= right; i++) {
                double low = FLOOR[k - NORTH][i - WEST] * .5;
                if (low == 0 || Math.max(y, endY) < low) continue;
                if (from == to) return true;
                // Clip the centre line to this expanded column, not the whole diagonal's bounding box.
                var column = new AABB(city.getX() + i - r, city.getY() + low, city.getZ() + k - r,
                        city.getX() + i + 1 + r, city.getY() + 48, city.getZ() + k + 1 + r);
                if (column.contains(from) || column.contains(to) || column.clip(from, to).isPresent()) return true;
            }
        }
        return false;
    }
}
