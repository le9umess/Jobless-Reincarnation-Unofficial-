package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Expected feet along the first story trail. Prepare once per admitted atlas on a worker.
 * No level, registry, resource, chunk or player reads. The owner verifies live navigation and arrival.
 */
public final class FirstFireRoad {
    private static final int[][] EDGES = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    private static final int MAX_COLUMNS = 16_384;
    private static final int BLOCKED = Integer.MIN_VALUE;
    private static final Plan UNAVAILABLE = new Plan(List.of(), -1, -1);

    /** Village index is the approach cue. The final point is the meeting square. Neither proves a visit. */
    public record Plan(List<BlockPos> path, int warningIndex, int villageIndex) {
        public Plan {
            path = path.stream().map(BlockPos::immutable).toList();
            if (path.isEmpty() ? warningIndex != -1 || villageIndex != -1
                    : warningIndex <= 0 || warningIndex >= villageIndex || villageIndex >= path.size() - 1)
                throw new IllegalArgumentException("Invalid first-fire milestones");
        }

        /** Nearest expected feet in 3D; a negative index means the plan is unavailable. Not a progress grant. */
        public int nearest(Vec3 position) {
            int index = -1;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < path.size(); i++) {
                double distance = path.get(i).getBottomCenter().distanceToSqr(position);
                if (distance < best) {
                    index = i;
                    best = distance;
                }
            }
            return index;
        }
    }

    private static final class Step {
        final BlockPos feet;
        final int depth;
        final boolean wide;
        Step previous;
        int wideCount;

        Step(BlockPos feet, Step previous, boolean wide) {
            this.feet = feet;
            this.previous = previous;
            this.wide = wide;
            depth = previous == null ? 0 : previous.depth + 1;
            wideCount = (previous == null ? 0 : previous.wideCount) + (wide ? 1 : 0);
        }
    }

    private final IslandTerrain terrain;
    private final DemonAtlas.Point start, end;
    private final double length, east, south;
    private final Map<Long, Integer> heights = new HashMap<>();
    private boolean exhausted;

    private FirstFireRoad(DemonAtlas atlas) {
        terrain = new IslandTerrain(atlas, atlas.main());
        start = atlas.marks().get(0);
        end = atlas.marks().get(1);
        length = Math.hypot(end.x() - start.x(), end.z() - start.z());
        east = (end.x() - start.x()) / length;
        south = (end.z() - start.z()) / length;
    }

    /** No partial route on a truncated atlas, missing wide stop, or exhausted search. */
    public static Plan plan(DemonAtlas atlas) {
        try {
            if (!atlas.hasRoom()) return UNAVAILABLE;
            var result = new FirstFireRoad(atlas).search();
            if (result.path().isEmpty()) dev.joblessreincarnation.JoblessReincarnation.LOGGER.warn(
                    "No traversable first-fire road for story island {}. No escort or arrival awarded.", atlas.main());
            return result;
        } catch (RuntimeException problem) {
            dev.joblessreincarnation.JoblessReincarnation.LOGGER.error(
                    "Cannot compute the first-fire road. Keeping the camp accessible.", problem);
            return UNAVAILABLE;
        }
    }

    private double along(int dx, int dz) { return dx * east + dz * south; }

    private int feet(int x, int z) {
        long key = ((long)x << 32) ^ (z & 0xffffffffL);
        Integer prior = heights.get(key);
        if (prior != null) return prior;
        if (heights.size() >= MAX_COLUMNS) {
            exhausted = true;
            return BLOCKED;
        }
        int dx = x - start.x(), dz = z - start.z();
        double distance = along(dx, dz);
        int y = BLOCKED;
        // The first leg bows by at most 29+38 blocks. Do not follow the onward road past the village.
        if (distance >= -16 && distance <= length + 16 && Math.abs(dz * east - dx * south) <= 80
                && !campFixture(dx, dz)) {
            var c = terrain.sample(x, z);
            if (c.trail() && c.blend() == 1 && !c.sea() && !c.salt()) y = c.ground() + 1;
        }
        heights.put(key, y);
        return y;
    }

    private static boolean campFixture(int dx, int dz) {
        int side = Math.abs(dx);
        // Fire, companion flanks, rack and cache. Include the entire length of both seats.
        return dz == -3 && (side == 0 || side == 2 || side == 5) || side == 5 && dz >= -2 && dz <= 0;
    }

    /** The halt must stay on the approach, away from camp and the village's 221 by 193 plot. */
    private boolean wide(BlockPos at) {
        int x = at.getX(), z = at.getZ();
        double distance = along(x - start.x(), z - start.z());
        if (distance < 50 || length - distance < 145
                || Math.abs(x - end.x()) <= 111 && Math.abs(z - end.z()) <= 97) return false;
        for (int u = -1; u <= 1; u++) for (int v = -1; v <= 1; v++)
            if (feet(x + u, z + v) != at.getY()) return false;
        return true;
    }

    private Plan search() {
        int y = feet(start.x(), start.z());
        if (y == BLOCKED || feet(end.x(), end.z()) == BLOCKED) return UNAVAILABLE;
        var first = new Step(new BlockPos(start.x(), y, start.z()), null, false);
        var queue = new ArrayDeque<Step>();
        var seen = new HashMap<BlockPos, Step>();
        queue.add(first);
        seen.put(first.feet, first);
        while (!exhausted && !queue.isEmpty()) {
            Step from = queue.removeFirst();
            var p = from.feet;
            if (p.getX() == end.x() && p.getZ() == end.z()) return finish(from);
            for (var edge : EDGES) {
                int x = p.getX() + edge[0], z = p.getZ() + edge[1];
                int next = feet(x, z);
                if (next == BLOCKED || Math.abs(next - p.getY()) > 1) continue;
                var at = new BlockPos(x, next, z);
                var prior = seen.get(at);
                if (prior == null) {
                    var step = new Step(at, from, wide(at));
                    seen.put(at, step);
                    queue.addLast(step);
                } else if (prior.depth == from.depth + 1 && from.wideCount > prior.previous.wideCount) {
                    // FIFO completes the entire previous depth before this node can be expanded.
                    prior.previous = from;
                    prior.wideCount = from.wideCount + (prior.wide ? 1 : 0);
                }
            }
        }
        return UNAVAILABLE;
    }

    private Plan finish(Step last) {
        var path = new ArrayList<BlockPos>(last.depth + 1);
        double best = Double.POSITIVE_INFINITY;
        int halt = -1, approach = -1;
        for (Step at = last; at != null; at = at.previous) {
            var p = at.feet;
            path.add(p);
            if (p.distSqr(last.feet) <= 18 * 18) approach = at.depth;
            if (at.wide) {
                double score = Math.abs(along(p.getX() - start.x(), p.getZ() - start.z()) - .4 * length);
                if (score < best) {
                    halt = at.depth;
                    best = score;
                }
            }
        }
        if (halt <= 0 || approach <= halt || approach >= last.depth) return UNAVAILABLE;
        Collections.reverse(path);
        return new Plan(path, halt, approach);
    }
}
