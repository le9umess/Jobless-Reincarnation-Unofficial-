package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Server-side chart geometry. Selection is per completion; only the bearing changes on opening. */
final class ChartNavigation {
    private static final int SEARCH = 6;

    private ChartNavigation() {}

    static @Nullable Island next(DemonAtlas atlas, Island from, boolean structures,
                                 Predicate<Island> completed, Predicate<Island> withinBorder,
                                 Predicate<Island> hasThree) {
        if (!structures || !from.equals(from.story() ? atlas.main() : atlas.wild(from.col(), from.row()).orElse(null)))
            return null;
        // Use the recorded cell, not column(x): the story island can extend into another cell.
        var candidates = new ArrayList<Island>();
        for (int dc = -SEARCH; dc <= SEARCH; dc++) {
            for (int dr = -SEARCH; dr <= SEARCH; dr++) {
                if (dc == 0 && dr == 0) continue;
                atlas.wild(from.col() + dc, from.row() + dr).ifPresent(candidates::add);
            }
        }
        candidates.sort(Comparator.comparingLong((Island i) -> distanceSquared(from, i))
                .thenComparingInt(Island::col).thenComparingInt(Island::row));
        // Defer the expensive survey until after all cheaper gates; stop at the first usable plan.
        for (var island : candidates) {
            if (withinBorder.test(island) && !completed.test(island) && hasThree.test(island)) return island;
        }
        return null;
    }

    private static long distanceSquared(Island from, Island to) {
        long dx = (long) to.x() - from.x();
        long dz = (long) to.z() - from.z();
        return dx * dx + dz * dz;
    }

    /** North is 0, east is 4. Eight-way directions retain the even sixteen-way indices. */
    static int direction(double dx, double dz, int points) {
        if ((points != 8 && points != 16) || !Double.isFinite(dx) || !Double.isFinite(dz)
                || (dx == 0 && dz == 0)) return -1;
        double sector = StrictMath.atan2(dx, -dz) * points / (2 * Math.PI);
        return Math.floorMod((int) Math.floor(sector + .5), points) * (16 / points);
    }

    static int hint(double dx, double dz) {
        return dx * dx + dz * dz <= 48 * 48 ? -2 : direction(dx, dz, 8);
    }

    static int bearing(ResourceKey<Level> dimension, Vec3 position, Island target) {
        if (target == null || position == null || !Double.isFinite(position.y)) return -1;
        if (Level.OVERWORLD.equals(dimension)) return direction(target.x() - position.x, target.z() - position.z, 16);
        if (Level.NETHER.equals(dimension)) return direction(target.x() - position.x * 8, target.z() - position.z * 8, 16);
        return -1;
    }
}
