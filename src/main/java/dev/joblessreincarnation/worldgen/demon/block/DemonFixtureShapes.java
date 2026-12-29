package dev.joblessreincarnation.worldgen.demon.block;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One-time collision/selection caches in sixteenths, authored north (toward -Z). */
final class DemonFixtureShapes {
    private DemonFixtureShapes() {}

    static final VoxelShape FLOWER_CLOSED = Block.box(2, 0, 2, 14, 12.5, 14);
    static final VoxelShape FLOWER_OPEN = Block.box(2, 0, .5, 14, 11.5, 15.5);

    static final Turns LAMP_FLOOR = lamp(box(3, 0, 3, 13, 3, 13));
    static final Turns LAMP_WALL = lamp(box(5, 2, 12, 11, 14, 16));
    static final Turns LAMP_CEILING = lamp(box(6, 13, 6, 10, 16, 10));
    static final Turns HEARTH = turns(List.of(
            box(.5, 0, 1, 15.5, 2, 15), box(4, 2, 1, 12, 3, 12),
            box(1, 2, 12, 15, 9, 15), box(1, 2, 2, 4, 7, 12), box(12, 2, 2, 15, 7, 12)));
    static final Turns RACK = rack();
    static final Turns TRESTLE = trestle();
    static final Turns SIGN = turns(List.of(box(6.5, 0, 7.5, 9.5, 8, 11), box(6, 8, 0, 10, 15, 16)));
    static final Turns PANEL = turns(List.of(box(0, 0, 14, 16, 16, 16)));
    static final Turns RIDGE = turns(List.of(
            box(0, 0, 0, 16, 5, 16), box(1, 5, 0, 15, 8, 16), box(3, 8, 0, 13, 11, 16),
            box(5, 11, 0, 11, 13, 16), box(6, 13, 0, 10, 15, 16)));
    private static final Map<StairsShape, Turns> EAVES = eaves();

    static VoxelShape eave(StairsShape shape, Direction lowEdge) {
        return EAVES.get(shape).at(lowEdge);
    }

    record Turns(VoxelShape north, VoxelShape east, VoxelShape south, VoxelShape west) {
        VoxelShape at(Direction facing) {
            return switch (facing) {
                case NORTH -> north;
                case EAST -> east;
                case SOUTH -> south;
                case WEST -> west;
                default -> throw new IllegalArgumentException("Horizontal fixture direction required");
            };
        }
    }

    private record Box(double x, double y, double z, double endX, double endY, double endZ) {
        Box clockwise() { return new Box(16 - endZ, y, x, 16 - z, endY, endX); }
        VoxelShape shape() { return Block.box(x, y, z, endX, endY, endZ); }
    }

    private static Box box(double x, double y, double z, double endX, double endY, double endZ) {
        return new Box(x, y, z, endX, endY, endZ);
    }

    private static Turns turns(List<Box> boxes) {
        VoxelShape[] shapes = {Shapes.empty(), Shapes.empty(), Shapes.empty(), Shapes.empty()};
        for (Box part : boxes) {
            for (int i = 0; i < 4; i++) {
                shapes[i] = Shapes.or(shapes[i], part.shape());
                part = part.clockwise();
            }
        }
        return new Turns(shapes[0], shapes[1], shapes[2], shapes[3]);
    }

    private static Turns lamp(Box mount) {
        return turns(List.of(box(3, 3, 3, 13, 13, 13), box(5, 4, 1, 11, 12, 3), mount));
    }

    private static Turns rack() {
        List<Box> parts = new ArrayList<>();
        parts.add(box(0, 13, 7, 16, 16, 9));
        for (int x : new int[] {1, 13}) {
            parts.add(box(x, 0, 2, x + 2, 5, 5));
            parts.add(box(x, 0, 11, x + 2, 5, 14));
            parts.add(box(x, 5, 4, x + 2, 9, 7));
            parts.add(box(x, 5, 9, x + 2, 9, 12));
            parts.add(box(x, 9, 5, x + 2, 13, 11));
        }
        return turns(parts);
    }

    private static Turns trestle() {
        List<Box> parts = new ArrayList<>();
        parts.add(box(0, 13, .5, 16, 16, 4.5));
        parts.add(box(5, 13, 0, 11, 16, 16));
        parts.add(box(5.5, 0, 12, 10.5, 13, 16));
        for (int i = 0; i < 5; i++) {
            parts.add(box(6, 2 + 2 * i, 10 - 2 * i, 10, 5 + 2 * i, 14 - 2 * i));
        }
        return turns(parts);
    }

    private static Map<StairsShape, Turns> eaves() {
        Map<StairsShape, Turns> out = new EnumMap<>(StairsShape.class);
        for (StairsShape shape : StairsShape.values()) {
            // Viewed toward north the low edge is at Z=0 and the left return is at X=0.
            boolean left = shape == StairsShape.INNER_LEFT || shape == StairsShape.OUTER_LEFT;
            boolean inner = shape == StairsShape.INNER_LEFT || shape == StairsShape.INNER_RIGHT;
            boolean outer = shape == StairsShape.OUTER_LEFT || shape == StairsShape.OUTER_RIGHT;
            List<Box> parts = new ArrayList<>();
            parts.add(box(0, 0, 0, 16, 5, 16));
            for (int z = 4; z <= 12; z += 4) {
                int low = Math.max(z, 5);
                int high = z + 4;
                int x0 = left ? 0 : z;
                int x1 = left ? 16 - z : 16;
                if (inner) parts.add(box(x0, low, 0, x1, high, z));
                parts.add(box(outer ? x0 : 0, low, z, outer ? x1 : 16, high, 16));
            }
            out.put(shape, turns(parts));
        }
        return Map.copyOf(out);
    }
}
