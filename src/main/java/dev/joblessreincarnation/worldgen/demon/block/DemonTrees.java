package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.phys.AABB;

/** The same absolute block plan is used by terrain slices and planted saplings. */
public final class DemonTrees {
    public static final int WINDBENT_RADIUS = 4;
    public static final int STONEBARK_RADIUS = 3;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Direction[] ADJACENT = Direction.values();
    private static final Direction[] WIND = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private DemonTrees() {}

    /**
     * Root is the first trunk block, not the supporting soil. The low two bits select
     * the wind direction N/E/S/W. Keep those bits common to neighbouring windbents.
     * Heights include foliage: windbent 3..5, stonebark 5..7. A stonebark also needs
     * ground under its single transverse buttress at root Y.
     */
    public static Map<BlockPos, BlockState> plan(BlockPos root, boolean windbent, long seed) {
        var form = new Form(root.immutable(), WIND[(int) seed & 3], windbent);
        int height = (windbent ? 3 : 5) + (int) ((seed >>> 2) % 3);
        int side = (seed & 16) == 0 ? 1 : -1;
        if (windbent) form.windbent(height, side, (seed & 32) != 0);
        else form.stonebark(height, side, (seed & 64) != 0);
        return form.finish();
    }

    private static final class Form {
        private final BlockPos root;
        private final Direction forward;
        private final Direction right;
        private final BlockState wood;
        private final BlockState leaf;
        private final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        private final Set<BlockPos> tips = new LinkedHashSet<>();

        Form(BlockPos root, Direction forward, boolean windbent) {
            this.root = root;
            this.forward = forward;
            right = forward.getClockWise();
            String species = windbent ? "windbent" : "stonebark";
            wood = DemonBlocks.get(species + "_log").defaultBlockState();
            leaf = DemonBlocks.get(species + "_leaves").defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, false).setValue(LeavesBlock.WATERLOGGED, false);
        }

        private BlockPos at(int along, int y, int across) {
            return root.relative(forward, along).relative(right, across).above(y);
        }

        private void log(int along, int y, int across, Direction.Axis axis) {
            blocks.put(at(along, y, across), wood.setValue(RotatedPillarBlock.AXIS, axis));
        }

        private void fan(int along, int y, int across) {
            tips.add(at(along, y, across));
        }

        private void windbent(int height, int side, boolean fork) {
            int h = height - 1;
            for (int y = 0; y < h; y++) log(0, y, 0, Direction.Axis.Y);
            // Two offset elbows carry the long windward silhouette; a single short spur balances it.
            log(1, h - 1, 0, forward.getAxis());
            log(1, h, 0, Direction.Axis.Y);
            log(2, h, 0, forward.getAxis());
            log(3, h, 0, forward.getAxis());
            log(-1, h - 1, 0, forward.getAxis());
            log(1, h - 1, side, right.getAxis());
            log(2, h - 1, side, forward.getAxis());
            fan(4, h, 0);
            fan(3, h, -side);
            fan(4, h, -side);
            fan(3, h - 1, side);
            fan(2, h - 1, 2 * side);
            fan(-1, h, 0);
            if (fork) {
                log(2, h, -side, right.getAxis());
                fan(2, h, -2 * side);
                fan(3, h, -2 * side);
            } else {
                fan(3, h, side);
            }
        }

        private void stonebark(int height, int side, boolean highFork) {
            int h = height - 1;
            for (int y = 0; y < h; y++) log(0, y, 0, Direction.Axis.Y);
            log(0, 0, side, right.getAxis());
            log(0, 1, side, Direction.Axis.Y);
            int b = highFork ? h - 1 : h - 2;
            log(1, b, 0, forward.getAxis());
            log(2, b, 0, forward.getAxis());
            if (b < h - 1) log(2, h - 1, 0, Direction.Axis.Y);
            log(-1, h - 2, 0, forward.getAxis());
            log(-1, h - 1, 0, Direction.Axis.Y);
            log(-2, h - 1, 0, forward.getAxis());
            log(0, h - 1, -side, right.getAxis());
            log(0, h - 1, -2 * side, right.getAxis());
            log(0, h - 2, side, right.getAxis());
            log(-1, h - 2, side, forward.getAxis());
            log(-1, h - 2, 2 * side, right.getAxis());
            // A broken umbrella of small tufts, leaving the end grain and fork visible.
            fan(2, h, 0);
            fan(2, h, side);
            fan(3, h - 1, 0);
            fan(1, h, 0);
            fan(-2, h, 0);
            fan(-2, h, -side);
            fan(-3, h - 1, 0);
            fan(-1, h - 1, 2 * side);
            fan(0, h - 1, 2 * side);
            fan(0, h, -2 * side);
            fan(1, h, -2 * side);
            fan(0, h, -side);
            if (highFork) fan(-1, h, 0);
        }

        private Map<BlockPos, BlockState> finish() {
            // Compute shortest six-neighbour distances before cutting the plan at any chunk edge.
            tips.removeAll(blocks.keySet());
            var frontier = new ArrayDeque<>(blocks.keySet());
            for (int distance = 1; !tips.isEmpty() && distance < LeavesBlock.DECAY_DISTANCE; distance++) {
                int count = frontier.size();
                while (count-- > 0) {
                    BlockPos from = frontier.removeFirst();
                    for (Direction d : ADJACENT) {
                        BlockPos pos = from.relative(d);
                        if (tips.remove(pos)) {
                            blocks.put(pos, leaf.setValue(LeavesBlock.DISTANCE, distance));
                            frontier.addLast(pos);
                        }
                    }
                }
            }
            if (!tips.isEmpty()) throw new IllegalStateException("Disconnected demon tree foliage");
            return Collections.unmodifiableMap(blocks);
        }
    }

    /** Only for a planted sapling on the server thread. Worldgen must use plan() directly. */
    static boolean grow(ServerLevel level, BlockPos root, BlockState sapling, boolean windbent) {
        if (!sapling.is(DemonBlocks.get(windbent ? "windbent_sapling" : "stonebark_sapling"))) return false;
        long seed = RandomSupport.mixStafford13(level.getSeed() ^ root.asLong());
        Map<BlockPos, BlockState> tree = plan(root, windbent, seed);
        int radius = windbent ? WINDBENT_RADIUS : STONEBARK_RADIUS;
        if (!NpcLoadedChunks.ready(level, new AABB(root).inflate(radius, 0, radius))) return false;
        if (!level.getBlockState(root).equals(sapling) || !sapling.canSurvive(level, root)) return false;

        var before = new LinkedHashMap<BlockPos, BlockState>();
        for (var pos : tree.keySet()) {
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
            var state = level.getBlockState(pos);
            if (!pos.equals(root) && !state.is(Blocks.AIR) && !state.is(Blocks.CAVE_AIR)) return false;
            if (pos.getY() == root.getY()) {
                BlockPos foot = pos.below();
                var below = level.getBlockState(foot);
                if (below.hasBlockEntity() || !below.isFaceSturdy(level, foot, Direction.UP)) return false;
                if (!pos.equals(root) && !DemonFlora.rootSoil(below)
                        && !below.is(DemonBlocks.get("ochre_shale")) && !below.is(DemonBlocks.get("gravel_wash_stone")))
                    return false;
            }
            if (!level.getEntities((Entity) null, new AABB(pos), e -> e.isAlive() && !e.isSpectator()).isEmpty())
                return false;
            before.put(pos, state);
        }
        // All distances and axes are final. Suppress cascading shape updates into unloaded neighbours.
        for (var entry : tree.entrySet()) {
            if (!level.setBlock(entry.getKey(), entry.getValue(), FLAGS)) {
                for (var prior : before.entrySet()) {
                    if (prior.getKey().equals(entry.getKey())) break;
                    level.setBlock(prior.getKey(), prior.getValue(), FLAGS);
                }
                return false;
            }
        }
        return true;
    }
}
