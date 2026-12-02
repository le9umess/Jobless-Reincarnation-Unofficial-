package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.pathfinder.Path;

/** The fenced yard in the V01 home template, in the same rotated frame as the structure piece. */
record TutorCourtyard(BlockPos origin, Rotation rotation) {
    // Outdoor waypoints around the actual template, clockwise from northwest. Used only when
    // displaced or when the usual eastern approach cannot be reached.
    private static final int[][] PERIMETER = {{1,1},{16,1},{31,1},{32,14},{31,27},
            {32,35},{16,35},{0,35},{0,26},{0,14}};
    private static final int EAST = 4, SOUTH = 6;
    static TutorCourtyard fromPart(BuenaVillagePlan plan, BuenaVillageLayout.Part part) {
        return new TutorCourtyard(new BlockPos(plan.originX + part.x(), plan.partHeight(part.key()), plan.originZ + part.z())
                .offset(part.offset()), part.rotation());
    }

    /** Older travelling entities already saved the inside and outside approach points. */
    static @Nullable TutorCourtyard fromRoad(BlockPos inside, BlockPos outside) {
        for (Rotation rotation : Rotation.values()) {
            BlockPos origin = inside.subtract(new BlockPos(23, 1, 27).rotate(rotation));
            TutorCourtyard yard = new TutorCourtyard(origin, rotation);
            if (yard.feet(31, 27).equals(outside)) return yard;
        }
        return null;
    }

    BlockPos feet(int localX, int localZ) { return origin.offset(new BlockPos(localX, 1, localZ).rotate(rotation)); }

    private int along(BlockPos at, Direction axis) {
        Direction direction = rotation.rotate(axis);
        return (at.getX() - origin.getX()) * direction.getStepX() + (at.getZ() - origin.getZ()) * direction.getStepZ();
    }

    boolean contains(BlockPos at) {
        int x = along(at, Direction.EAST), z = along(at, Direction.SOUTH);
        // The house's front wall is at z=16. At z=17 the fences run from x=2..6
        // and x=26..30; the flower beds and porch between them are on the yard side.
        return (x >= 3 && x <= 29 && z >= 18 && z <= 32) || (z == 17 && x >= 7 && x <= 25);
    }

    boolean houses(BlockPos anchor) {
        return contains(anchor) && Math.abs(anchor.getY() - origin.getY() - 1) <= 3;
    }

    boolean mouth(BlockPos at) {
        int x = along(at, Direction.EAST), z = along(at, Direction.SOUTH);
        return x == 30 && z >= 26 && z <= 28;
    }

    boolean atEastApproach(BlockPos at) {
        int x = along(at, Direction.EAST), z = along(at, Direction.SOUTH);
        return x >= 30 && x <= 32 && z >= 26 && z <= 28;
    }

    boolean allowsReturnPath(BlockPos from, Path path) {
        var end = path.getEndNode();
        if (end == null) return false;
        // Vanilla has checked the actual blocks. A reachable interior endpoint may use any
        // open door or gap. An exterior transit leg must not cut through and leave the yard.
        if (contains(end.asBlockPos())) return true;
        if (contains(from)) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            if (contains(path.getNodePos(i))) return false;
        }
        return true;
    }

    boolean nearBuilding(BlockPos pos) {
        int x = along(pos, Direction.EAST), z = along(pos, Direction.SOUTH);
        return x >= -20 && x <= 52 && z >= -20 && z <= 50;
    }

    boolean westOrNorth(BlockPos pos) {
        return along(pos, Direction.EAST) <= 2 || along(pos, Direction.SOUTH) <= 17;
    }

    BlockPos nearestInterior(BlockPos from) {
        return feet(Math.clamp(along(from, Direction.EAST), 4, 28), Math.clamp(along(from, Direction.SOUTH), 19, 31));
    }

    List<BlockPos> aroundBuilding(BlockPos from, boolean south) {
        int nearest = 0;
        int x = along(from, Direction.EAST), z = along(from, Direction.SOUTH);
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < PERIMETER.length; i++) {
            double distance = Math.hypot(x - PERIMETER[i][0], z - PERIMETER[i][1]);
            if (distance < best) { nearest = i; best = distance; }
        }
        int gate = south ? SOUTH : EAST;
        int clockwise = Math.floorMod(gate - nearest, PERIMETER.length);
        int direction = clockwise <= PERIMETER.length / 2 ? 1 : -1;
        List<BlockPos> candidates = new ArrayList<>();
        // Farthest along this arc first; vanilla selects a reachable short leg on loaded terrain.
        for (int i = gate;; i = Math.floorMod(i - direction, PERIMETER.length)) {
            candidates.add(feet(PERIMETER[i][0], PERIMETER[i][1]));
            if (i == nearest) return candidates;
        }
    }
}
