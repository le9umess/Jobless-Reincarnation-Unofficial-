package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonTreeHarvestGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final List<String> SPECIES = List.of("windbent", "stonebark");
    private static final float[] OAK_SAPLING_CHANCE = {0.05F, 0.0625F, 0.083333336F, 0.1F};

    @GameTest(template = "empty")
    public static void demonLeavesUseTheRegisteredOakFortuneCurve(GameTestHelper h) {
        var registry = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        var fortune = registry.getHolderOrThrow(Enchantments.FORTUNE);
        var silk = new ItemStack(Items.DIAMOND_HOE);
        silk.enchant(registry.getHolderOrThrow(Enchantments.SILK_TOUCH), 1);

        for (int tier = 0; tier < OAK_SAPLING_CHANCE.length; tier++) {
            var tool = new ItemStack(Items.DIAMOND_HOE);
            if (tier > 0) tool.enchant(fortune, tier);
            float boundary = OAK_SAPLING_CHANCE[tier];
            var vanilla = loot(h, Blocks.OAK_LEAVES.defaultBlockState(), tool);
            h.assertTrue(has(vanilla.roll(Math.nextDown(boundary)), Items.OAK_SAPLING)
                    && !has(vanilla.roll(boundary), Items.OAK_SAPLING), "The runtime oak oracle uses the expected boundary at tier " + tier);

            for (String species : SPECIES) {
                BlockState leaves = naturalLeaf(species);
                Block sapling = DemonBlocks.get(species + "_sapling");
                var custom = loot(h, leaves, tool);
                String label = species + " at Fortune " + tier;
                drop(h, custom.roll(Math.nextDown(boundary)), sapling, true, label);
                drop(h, custom.roll(boundary), sapling, false, label);

                // Explicit, nonzero seeds keep both loaded tables on the same RNG stream.
                var seeds = RandomSource.create(0x5361706c696e674cL);
                for (int sample = 0; sample < 96; sample++) {
                    long seed = seeds.nextLong();
                    if (seed == 0) seed = 1;
                    drop(h, custom.seeded(seed), sapling, has(vanilla.seeded(seed), Items.OAK_SAPLING), label);
                }
            }
        }

        for (String species : SPECIES) {
            BlockState natural = naturalLeaf(species);
            BlockState placed = natural.setValue(LeavesBlock.PERSISTENT, true);
            Block sapling = DemonBlocks.get(species + "_sapling");
            for (BlockState leaves : List.of(natural, placed)) {
                var bare = loot(h, leaves, ItemStack.EMPTY);
                drop(h, bare.roll(Math.nextDown(OAK_SAPLING_CHANCE[0])), sapling, true, species + " with no tool");
                drop(h, bare.roll(OAK_SAPLING_CHANCE[0]), sapling, false, species + " with no tool");
                drop(h, loot(h, leaves, new ItemStack(Items.SHEARS)).roll(0), leaves.getBlock(), true, species + " with shears");
                drop(h, loot(h, leaves, silk).roll(0), leaves.getBlock(), true, species + " with silk touch");
            }
        }
        h.succeed();
    }

    private static boolean has(List<ItemStack> drops, ItemLike item) {
        return drops.stream().anyMatch(stack -> stack.is(item.asItem()));
    }

    private static void drop(GameTestHelper h, List<ItemStack> drops, ItemLike expected, boolean found, String label) {
        h.assertTrue(found ? drops.size() == 1 && drops.getFirst().is(expected.asItem()) && drops.getFirst().getCount() == 1
                : drops.isEmpty(), "Unexpected leaf drop for " + label + ": " + drops);
    }

    private static LootProbe loot(GameTestHelper h, BlockState leaves, ItemStack tool) {
        var world = h.getLevel();
        var params = new LootParams.Builder(world)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(new BlockPos(4, 4, 4))))
                .withParameter(LootContextParams.BLOCK_STATE, leaves)
                .withParameter(LootContextParams.TOOL, tool)
                .create(LootContextParamSets.BLOCK);
        var table = world.getServer().reloadableRegistries().getLootTable(leaves.getBlock().getLootTable());
        return new LootProbe(table, params);
    }

    private record LootProbe(LootTable table, LootParams params) {
        List<ItemStack> seeded(long seed) { return table.getRandomItems(params, seed); }
        List<ItemStack> roll(float value) {
            return table.getRandomItems(params, new LegacyRandomSource(1) {
                @Override public float nextFloat() { return value; }
            });
        }
    }

    private static BlockState naturalLeaf(String species) {
        Block leaves = DemonBlocks.get(species + "_leaves");
        return DemonTrees.plan(BlockPos.ZERO, species.equals("windbent"), 91L).values().stream()
                .filter(state -> state.is(leaves) && state.getValue(LeavesBlock.DISTANCE) == 1)
                .findFirst().orElseThrow();
    }

    @GameTest(template = "house_h01_empty")
    public static void naturalFoliageDecaysAndPlayerPlacedLeavesPersist(GameTestHelper h) {
        checkDecay(h, 8, Blocks.OAK_LOG, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        for (int i = 0; i < SPECIES.size(); i++) {
            String species = SPECIES.get(i);
            checkDecay(h, 16 + i * 8, DemonBlocks.get(species + "_log"), naturalLeaf(species));
        }
        h.succeed();
    }

    private static void checkDecay(GameTestHelper h, int x, Block log, BlockState leaf) {
        var level = h.getLevel();
        var grown = h.absolutePos(new BlockPos(x, 6, 12));
        var placed = grown.south(4);
        var random = RandomSource.create(12);
        for (Direction direction : Direction.values()) quiet(level, grown.relative(direction), Blocks.AIR);
        quiet(level, grown.west(), log);
        level.setBlock(grown, leaf, QUIET);
        level.getBlockState(grown).tick(level, grown, random);
        h.assertValueEqual(level.getBlockState(grown).getValue(LeavesBlock.DISTANCE), 1, "Matching logs support native leaf distance");

        quiet(level, placed, Blocks.AIR);
        for (Direction direction : Direction.values()) quiet(level, placed.relative(direction), Blocks.AIR);
        quiet(level, placed.below(), Blocks.STONE);
        InteractionTestPlayers.run(h, actors -> {
            Player player = actors.at(placed.south(2));
            actors.collectDropsAt(grown);
            hold(player, new ItemStack(leaf.getBlock()));
            click(player, placed.below(), Direction.UP);
            h.assertTrue(level.getBlockState(placed).is(leaf.getBlock()) && player.getMainHandItem().isEmpty(), "A held leaf was placed");
            h.assertTrue(level.getBlockState(placed).getValue(LeavesBlock.PERSISTENT), "The normal block item sets persistent foliage");

            level.removeBlock(grown.west(), false);
            level.getBlockState(grown).tick(level, grown, random);
            h.assertValueEqual(level.getBlockState(grown).getValue(LeavesBlock.DISTANCE), LeavesBlock.DECAY_DISTANCE,
                    "After removing its log, the native scheduled tick finds no support");
            level.getBlockState(grown).randomTick(level, grown, random);
            h.assertTrue(level.getBlockState(grown).isAir(), "Natural foliage falls through the native decay path");
            level.getBlockState(placed).tick(level, placed, random);
            h.assertValueEqual(level.getBlockState(placed).getValue(LeavesBlock.DISTANCE), LeavesBlock.DECAY_DISTANCE,
                    "The player-placed leaf has no supporting log either");
            level.getBlockState(placed).randomTick(level, placed, random);
            h.assertTrue(level.getBlockState(placed).is(leaf.getBlock()), "The unsupported player-placed leaf does not decay");
        });
    }

    @GameTest(template = "house_h01_empty")
    public static void actualSaplingItemsAndBoneMealGrowBothFamiliesWithoutReplacingObstructions(GameTestHelper h) {
        for (int i = 0; i < SPECIES.size(); i++) {
            String species = SPECIES.get(i);
            var plot = prepare(h, species, 10 + i * 16);
            var level = h.getLevel();
            InteractionTestPlayers.run(h, actors -> {
                Player player = actors.at(plot.root().south(2));
                var sapling = DemonBlocks.get(species + "_sapling");
                hold(player, new ItemStack(sapling));

                quiet(level, plot.root().below(), Blocks.DIRT);
                click(player, plot.root().below(), Direction.UP);
                h.assertTrue(player.getMainHandItem().is(sapling.asItem()) && level.getBlockState(plot.root()).isAir(),
                        "The actual sapling item refuses ordinary dirt");
                quiet(level, plot.root().below(), DemonBlocks.get("dry_red_earth"));
                click(player, plot.root().below(), Direction.UP);
                h.assertTrue(player.getMainHandItem().isEmpty() && level.getBlockState(plot.root()).is(sapling),
                        "The normal planting item consumes one sapling on brought soil");

                quiet(level, plot.obstruction(), Blocks.GLASS);
                hold(player, new ItemStack(Items.BONE_MEAL, 64));
                click(player, plot.obstruction(), Direction.UP);
                h.assertTrue(player.getMainHandItem().getCount() == 64 && level.getBlockState(plot.obstruction()).is(Blocks.GLASS),
                        "Bone meal cannot change a non-target block");
                click(player, plot.root(), Direction.UP);
                h.assertTrue(player.getMainHandItem().getCount() == 63, "The real bone meal item has invoked the sapling");
                checkBlocked(h, plot, sapling);

                quiet(level, plot.obstruction(), Blocks.AIR);
                for (int attempts = 0; attempts < 63 && level.getBlockState(plot.root()).is(sapling); attempts++) {
                    click(player, plot.root(), Direction.UP);
                }
                verifyTree(h, plot, species);
            });
        }
        h.succeed();
    }

    @GameTest(template = "house_h01_empty", timeoutTicks = 100)
    public static void nativeSaplingRandomTicksGrowBothFamiliesOnSuitableSoil(GameTestHelper h) {
        var level = h.getLevel();
        var wind = prepare(h, "windbent", 10);
        var stone = prepare(h, "stonebark", 26);
        for (var plot : List.of(wind, stone)) {
            for (int x = 1; x < 5; x++) quiet(level, plot.root().above().east(x), Blocks.AIR);
            level.setBlock(plot.root().above().east(5), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_ALL);
        }
        h.startSequence().thenWaitUntil(() -> {
            for (var plot : List.of(wind, stone)) {
                h.assertTrue(level.getMaxLocalRawBrightness(plot.root().above()) >= 9, "The normal light engine has lit the planting site");
            }
        }).thenExecute(() -> {
            growByRandomTick(h, wind, "windbent");
            growByRandomTick(h, stone, "stonebark");
        }).thenSucceed();
    }

    private static void growByRandomTick(GameTestHelper h, Plot plot, String species) {
        var world = h.getLevel();
        var sapling = DemonBlocks.get(species + "_sapling");
        InteractionTestPlayers.run(h, actors -> {
            Player player = actors.at(plot.root().south(2));
            hold(player, new ItemStack(sapling));
            click(player, plot.root().below(), Direction.UP);
            BlockState state = world.getBlockState(plot.root());
            h.assertTrue(state.is(sapling) && state.isRandomlyTicking() && player.getMainHandItem().isEmpty(), "Planted sapling ticks normally");
            long seed = 1L;
            while (seed < 64 && RandomSource.create(seed).nextInt(7) != 0) seed++;
            h.assertTrue(seed < 64, "Find a repeatable successful roll without changing the level RNG");
            quiet(world, plot.obstruction(), Blocks.GLASS);
            state.randomTick(world, plot.root(), RandomSource.create(seed));
            checkBlocked(h, plot, sapling);
            quiet(world, plot.obstruction(), Blocks.AIR);
            state.randomTick(world, plot.root(), RandomSource.create(seed));
            verifyTree(h, plot, species);
        });
    }

    private static Plot prepare(GameTestHelper h, String species, int x) {
        var world = h.getLevel();
        var root = h.absolutePos(new BlockPos(x, 6, 16));
        var tree = DemonTrees.plan(root, species.equals("windbent"), RandomSupport.mixStafford13(world.getSeed() ^ root.asLong()));
        for (BlockPos pos : tree.keySet()) {
            quiet(world, pos, Blocks.AIR);
            if (pos.getY() == root.getY()) quiet(world, pos.below(), DemonBlocks.get("dry_red_earth"));
        }
        var obstruction = tree.entrySet().stream().filter(entry -> entry.getValue().getBlock() instanceof LeavesBlock)
                .findFirst().orElseThrow().getKey();
        return new Plot(root, tree, obstruction);
    }

    private static void checkBlocked(GameTestHelper h, Plot plot, Block sapling) {
        for (BlockPos pos : plot.expected().keySet()) {
            Block expected = pos.equals(plot.root()) ? sapling : pos.equals(plot.obstruction()) ? Blocks.GLASS : Blocks.AIR;
            h.assertTrue(h.getLevel().getBlockState(pos).is(expected), "Blocked growth preserves the planted sapling and every target at " + pos);
        }
    }

    private static void verifyTree(GameTestHelper h, Plot plot, String species) {
        h.assertTrue(h.getLevel().getBlockState(plot.root()).is(DemonBlocks.get(species + "_log")), "The root became the expected species");
        plot.expected().forEach((pos, state) -> h.assertValueEqual(h.getLevel().getBlockState(pos), state, "The tree matches its natural form at " + pos));
    }

    private static void hold(Player player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
    }

    private static void click(Player player, BlockPos target, Direction side) {
        var hit = new BlockHitResult(Vec3.atCenterOf(target), side, target, false);
        player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
    }

    private static void quiet(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), QUIET);
    }

    private record Plot(BlockPos root, Map<BlockPos, BlockState> expected, BlockPos obstruction) {}
}
