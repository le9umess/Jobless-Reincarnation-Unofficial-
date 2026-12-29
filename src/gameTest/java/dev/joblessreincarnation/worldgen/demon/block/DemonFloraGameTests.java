package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonFloraGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template="empty")
    public static void treePlansAreConnectedAbsoluteAndStable(GameTestHelper h) {
        for (boolean wind : List.of(true, false)) {
            String species = wind ? "windbent" : "stonebark";
            Block wood = DemonBlocks.get(species + "_log"), leaf = DemonBlocks.get(species + "_leaves");
            Set<Integer> heights = new HashSet<>();
            int reach = 0;
            for (int i = 0; i < 384; i++) {
                long seed = i == 383 ? Long.MIN_VALUE : i;
                var mutable = new BlockPos.MutableBlockPos(-16, 79, 15);
                BlockPos root = mutable.immutable();
                var tree = DemonTrees.plan(mutable, wind, seed);
                mutable.set(99, 99, 99);
                h.assertTrue(tree.equals(DemonTrees.plan(root, wind, seed)), "Repeatable and detached from a mutable root");
                h.assertTrue(tree.get(root).is(wood) && tree.get(root).getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y,
                        "Upright trunk at origin");
                var logs = new HashSet<BlockPos>();
                var axes = new HashSet<Direction.Axis>();
                int top = 0, feet = 0;
                for (var e : tree.entrySet()) {
                    var pos = e.getKey();
                    int dy = pos.getY() - root.getY();
                    h.assertTrue(dy >= 0, "No underground writes");
                    if (dy == 0) feet++;
                    top = Math.max(top, dy);
                    reach = Math.max(reach, Math.max(Math.abs(pos.getX() - root.getX()), Math.abs(pos.getZ() - root.getZ())));
                    var state = e.getValue();
                    if (state.is(wood)) {
                        logs.add(pos);
                        axes.add(state.getValue(RotatedPillarBlock.AXIS));
                        h.assertTrue(state.is(BlockTags.LOGS), "Native distance updates require the logs tag");
                    } else {
                        h.assertTrue(state.is(leaf) && state.is(BlockTags.LEAVES) && !state.getValue(LeavesBlock.PERSISTENT)
                                && !state.getValue(LeavesBlock.WATERLOGGED), "Natural dry foliage only");
                        int shortest = 7;
                        for (Direction d : Direction.values()) {
                            BlockState other = tree.get(pos.relative(d));
                            if (other == null) continue;
                            shortest = Math.min(shortest, other.is(wood) ? 1 : other.getValue(LeavesBlock.DISTANCE) + 1);
                        }
                        h.assertTrue(shortest < 7 && state.getValue(LeavesBlock.DISTANCE) == shortest, "Leaf distance across seams");
                    }
                }
                heights.add(top + 1);
                h.assertTrue(axes.size() == 3 && feet == (wind ? 1 : 2), "Branch axes and foot count");
                h.assertTrue(tree.size() > logs.size() && tree.size() < logs.size() * 2, "Sparse crowns");
                ArrayDeque<BlockPos> walk = new ArrayDeque<>();
                walk.add(root);
                logs.remove(root);
                while (!walk.isEmpty()) {
                    BlockPos from = walk.removeFirst();
                    for (Direction d : Direction.values()) {
                        var to = from.relative(d);
                        if (logs.remove(to)) walk.add(to);
                    }
                }
                h.assertTrue(logs.isEmpty(), "Every stem must have a face-connected path to the root");
                if (i == 0) {
                    boolean locked = false;
                    try { tree.remove(root); } catch (UnsupportedOperationException expected) { locked = true; }
                    h.assertTrue(locked, "A slice writer must not change later slices");
                }
            }
            h.assertTrue(heights.equals(wind ? Set.of(3, 4, 5) : Set.of(5, 6, 7)), "Species height range");
            h.assertTrue(reach == (wind ? 4 : 3), "Species horizontal envelope");
        }
        h.succeed();
    }

    @GameTest(template="house_h01_empty")
    public static void plantedTreesProtectBlocksAndDoNotFloat(GameTestHelper h) {
        var level = h.getLevel();
        grow(h, level, h.absolutePos(new BlockPos(10, 6, 16)), true);
        grow(h, level, h.absolutePos(new BlockPos(26, 6, 16)), false);
        h.succeed();
    }

    private static void grow(GameTestHelper h, ServerLevel level, BlockPos root, boolean wind) {
        var plant = DemonBlocks.get(wind ? "windbent_sapling" : "stonebark_sapling").defaultBlockState();
        var soil = DemonBlocks.get("dry_red_earth").defaultBlockState();
        Map<BlockPos, BlockState> tree = DemonTrees.plan(root, wind, RandomSupport.mixStafford13(level.getSeed() ^ root.asLong()));
        for (BlockPos pos : tree.keySet()) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
            if (pos.getY() == root.getY()) level.setBlock(pos.below(), soil, QUIET);
        }
        level.setBlock(root.below(), Blocks.DIRT.defaultBlockState(), QUIET);
        level.setBlock(root, plant, QUIET);
        h.assertTrue(!plant.canSurvive(level, root) && !DemonTrees.grow(level, root, plant, wind), "Vanilla soil rejected");
        level.setBlock(root.below(), soil, QUIET);
        if (!wind) {
            var spur = tree.keySet().stream().filter(q -> q.getY() == root.getY() && !q.equals(root)).findFirst().orElseThrow();
            level.setBlock(spur.below(), Blocks.AIR.defaultBlockState(), QUIET);
            h.assertTrue(!DemonTrees.grow(level, root, plant, false), "Unsupported second foot");
            level.setBlock(spur.below(), soil, QUIET);
        }
        var tip = tree.keySet().stream().filter(q -> tree.get(q).getBlock() instanceof LeavesBlock).findFirst().orElseThrow();
        for (Block obstacle : List.of(Blocks.CHEST, Blocks.WATER, Blocks.OAK_PLANKS)) {
            level.setBlock(tip, obstacle.defaultBlockState(), QUIET);
            h.assertTrue(!DemonTrees.grow(level, root, plant, wind), "Crown blocked");
            for (BlockPos pos : tree.keySet()) {
                Block wanted = pos.equals(tip) ? obstacle : pos.equals(root) ? plant.getBlock() : Blocks.AIR;
                h.assertTrue(level.getBlockState(pos).is(wanted), "An obstructed plan must write nothing");
            }
        }
        level.setBlock(tip, Blocks.AIR.defaultBlockState(), QUIET);
        ((BonemealableBlock)plant.getBlock()).performBonemeal(level, RandomSource.create(42), root, plant);
        tree.forEach((pos, expected) -> h.assertTrue(level.getBlockState(pos).equals(expected), "Seedling matches terrain plan"));
        h.assertTrue(!DemonTrees.grow(level, root, plant, wind), "Stale callback never overwrites the tree");
    }

    @GameTest(template="empty")
    public static void groundRulesAndTwoCropStates(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos pos = h.absolutePos(new BlockPos(6, 2, 6));
        level.setBlock(pos.below(), DemonBlocks.get("dry_salt_crust").defaultBlockState(), QUIET);
        h.assertTrue(DemonBlocks.get("salt_whisker").defaultBlockState().canSurvive(level, pos), "Whisker accepts crust");
        h.assertTrue(!DemonBlocks.get("stonebark_sapling").defaultBlockState().canSurvive(level, pos), "No tree on crust");
        level.setBlock(pos.below(), DemonBlocks.get("dry_red_earth").defaultBlockState(), QUIET);
        for (String name : List.of("windbent_sapling", "stonebark_sapling", "withered_tuft", "hookthorn_bush",
                "salt_whisker", "droopleaf_crop"))
            h.assertTrue(DemonBlocks.get(name).defaultBlockState().canSurvive(level, pos), "Red earth supports " + name);
        var crop = DemonBlocks.get("droopleaf_crop").defaultBlockState();
        h.assertTrue(!crop.getValue(DemonFlora.SEEDED) && crop.isRandomlyTicking(), "Dry crop begins unseeded");
        h.assertTrue(crop.setValue(DemonFlora.SEEDED, true).getValue(DemonFlora.SEEDED)
                && !crop.setValue(DemonFlora.SEEDED, true).isRandomlyTicking(), "Ripe crop stops ticking");
        var lichen = DemonBlocks.get("rockfilm_lichen");
        h.assertTrue(lichen instanceof GlowLichenBlock && lichen.getStateDefinition().getPossibleStates().size() == 128,
                "Six faces and waterlogging");
        for (var state : lichen.getStateDefinition().getPossibleStates())
            h.assertTrue(state.getLightEmission(level, pos) == 0, "No light from rockfilm");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void unloadedRootIsRejectedBeforeReadingBlocks(GameTestHelper h) {
        var level = h.getLevel();
        var source = level.getChunkSource();
        int x = h.absolutePos(BlockPos.ZERO).getX() >> 4;
        int z = h.absolutePos(BlockPos.ZERO).getZ() >> 4;
        int outside = x + 64;
        while (outside < x + 128 && source.getChunkNow(outside, z) != null) outside++;
        h.assertTrue(outside < x + 128, "Need an unloaded control chunk");
        var root = new BlockPos(outside * 16 + 15, level.getMinBuildHeight() + 90, z * 16 + 15);
        var state = DemonBlocks.get("windbent_sapling").defaultBlockState();
        h.assertTrue(!DemonTrees.grow(level, root, state, true), "Do not schedule growth into a missing chunk");
        h.assertTrue(source.getChunkNow(outside, z) == null, "Tree check must not generate the chunk");
        h.succeed();
    }

    private DemonFloraGameTests() {}
}
