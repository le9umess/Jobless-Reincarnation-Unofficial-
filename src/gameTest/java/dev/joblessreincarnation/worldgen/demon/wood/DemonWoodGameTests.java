package dev.joblessreincarnation.worldgen.demon.wood;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonWoodGameTests {
    private DemonWoodGameTests() {}

    @GameTest(template = "empty", batch = "demonWood")
    public static void demonWoodFitsTheVanillaCraftingPatternsAndTags(GameTestHelper h) {
        for (DemonWood.Family wood : DemonWood.FAMILIES) {
            var other = wood == DemonWood.STONEBARK ? DemonWood.WINDBENT : DemonWood.STONEBARK;
            checkRecipe(h, wood, other, "door", wood.door().get().asItem(), 3, "WW", "WW", "WW");
            checkRecipe(h, wood, other, "trapdoor", wood.trapdoor().get().asItem(), 2, "WWW", "WWW");
            checkRecipe(h, wood, other, "fence_gate", wood.fenceGate().get().asItem(), 1, "SWS", "SWS");
            checkRecipe(h, wood, other, "pressure_plate", wood.pressurePlate().get().asItem(), 1, "WW");
            checkRecipe(h, wood, other, "boat", wood.boat().get(), 1, "W W", "WWW");

            checkTags(h, wood.door().get(), BlockTags.WOODEN_DOORS, ItemTags.WOODEN_DOORS);
            checkTags(h, wood.trapdoor().get(), BlockTags.WOODEN_TRAPDOORS, ItemTags.WOODEN_TRAPDOORS);
            checkTags(h, wood.fenceGate().get(), BlockTags.FENCE_GATES, ItemTags.FENCE_GATES);
            checkTags(h, wood.button().get(), BlockTags.WOODEN_BUTTONS, ItemTags.WOODEN_BUTTONS);
            checkTags(h, wood.pressurePlate().get(), BlockTags.WOODEN_PRESSURE_PLATES, ItemTags.WOODEN_PRESSURE_PLATES);
            h.assertTrue(new ItemStack(wood.boat().get()).is(ItemTags.BOATS), wood.name() + " is a regular boat");
        }
        for (DemonWood.Family wood : DemonWood.FAMILIES) {
            var other = wood == DemonWood.STONEBARK ? DemonWood.WINDBENT : DemonWood.STONEBARK;
            checkRecipe(h, wood, other, "button", wood.button().get().asItem(), 1, "W");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "demonWood")
    public static void stonebarkDoorAndControlsKeepWoodenBehavior(GameTestHelper h) {
        checkControls(h, DemonWood.STONEBARK);
    }

    @GameTest(template = "empty", batch = "demonWood")
    public static void windbentDoorAndControlsKeepWoodenBehavior(GameTestHelper h) {
        checkControls(h, DemonWood.WINDBENT);
    }

    private static void checkRecipe(GameTestHelper h, DemonWood.Family wood, DemonWood.Family other,
                                    String product, Item expected, int count, String... pattern) {
        var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, wood.name() + "_" + product);
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        CraftingInput matching = input(wood.name(), pattern);
        var selected = manager.getRecipeFor(RecipeType.CRAFTING, matching, level);
        var matches = manager.getRecipesFor(RecipeType.CRAFTING, matching, level).stream().map(RecipeHolder::id).toList();
        h.assertTrue(selected.map(RecipeHolder::id).filter(id::equals).isPresent() && matches.equals(List.of(id)),
                "Workbench should select only " + id + ", selected " + selected.map(RecipeHolder::id)
                        + ", all matches " + matches);
        var recipe = selected.orElseThrow().value();
        h.assertFalse(recipe.matches(input(other.name(), pattern), level), id + " rejects the other species");
        h.assertFalse(recipe.matches(input("oak", pattern), level), id + " rejects oak");
        ItemStack result = recipe.assemble(matching, level.registryAccess());
        h.assertTrue(result.is(expected) && result.getCount() == count, id + " produces " + count + " of the correct item");
    }

    private static CraftingInput input(String wood, String[] pattern) {
        Item plank = wood.equals("oak") ? Items.OAK_PLANKS : DemonBlocks.get(wood + "_planks").asItem();
        var slots = new ArrayList<ItemStack>(Collections.nCopies(9, ItemStack.EMPTY));
        for (int row = 0; row < pattern.length; row++) {
            for (int column = 0; column < pattern[row].length(); column++) {
                slots.set(row * 3 + column, switch (pattern[row].charAt(column)) {
                    case 'W' -> new ItemStack(plank);
                    case 'S' -> new ItemStack(Items.STICK);
                    default -> ItemStack.EMPTY;
                });
            }
        }
        return CraftingInput.of(3, 3, slots);
    }

    private static void checkTags(GameTestHelper h, Block block, TagKey<Block> blockTag, TagKey<Item> itemTag) {
        h.assertTrue(block.defaultBlockState().is(blockTag), block + " belongs to its wooden block tag");
        h.assertTrue(block.defaultBlockState().is(BlockTags.MINEABLE_WITH_AXE), block + " is mined faster with an axe");
        h.assertTrue(new ItemStack(block).is(itemTag), block + " belongs to its wooden item tag");
    }

    private static void checkControls(GameTestHelper h, DemonWood.Family wood) {
        BlockPos door = new BlockPos(2, 1, 2);
        BlockPos trapdoor = new BlockPos(2, 1, 6);
        BlockPos gate = new BlockPos(6, 1, 2);
        BlockPos button = new BlockPos(6, 1, 6);
        BlockPos plate = new BlockPos(10, 1, 6);
        for (BlockPos pos : List.of(door, trapdoor, gate, button, plate)) {
            // The flat test world can leave the lower two cells filled after template staging.
            h.setBlock(pos.below(), Blocks.STONE);
            h.setBlock(pos, Blocks.AIR);
            h.setBlock(pos.above(), Blocks.AIR);
        }

        try (var player = new DemonWoodTestPlayer(h.getLevel())) {
            player.moveTo(Vec3.atBottomCenterOf(h.absolutePos(door.south(2))));
            checkDoor(h, wood, player, door);

            for (Direction side : Direction.Plane.HORIZONTAL) {
                h.setBlock(trapdoor.relative(side), Blocks.STONE);
            }
            h.setBlock(trapdoor, wood.trapdoor().get().defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
            h.useBlock(trapdoor, player);
            h.assertTrue(h.getBlockState(trapdoor).getValue(BlockStateProperties.OPEN)
                    && h.getBlockState(trapdoor).getValue(BlockStateProperties.WATERLOGGED), "Trapdoor opens by hand and keeps water");

            h.setBlock(gate, wood.fenceGate().get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
            h.setBlock(gate.east(), Blocks.COBBLESTONE_WALL);
            h.assertTrue(h.getBlockState(gate).getValue(BlockStateProperties.IN_WALL), "Gate recognizes a neighboring wall");
            h.useBlock(gate, player);
            h.assertTrue(h.getBlockState(gate).getValue(BlockStateProperties.OPEN), "Gate opens by hand");

            h.setBlock(button, wood.button().get().defaultBlockState()
                    .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR));
            h.useBlock(button, player);
            h.assertTrue(h.getBlockState(button).getValue(BlockStateProperties.POWERED), "Button powers on use");
        }

        h.setBlock(plate, wood.pressurePlate().get());
        Vec3 centre = Vec3.atBottomCenterOf(h.absolutePos(plate));
        var weight = new ItemEntity(h.getLevel(), centre.x, centre.y + 0.04, centre.z, new ItemStack(Items.STICK));
        weight.setDeltaMovement(Vec3.ZERO);
        h.assertTrue(h.getLevel().addFreshEntity(weight), "Test weight enters the plate area");

        h.startSequence().thenExecuteAfter(4, () -> {
            h.assertTrue(h.getBlockState(plate).getValue(BlockStateProperties.POWERED), "Wooden plate senses a dropped item");
            weight.discard();
        }).thenExecuteAfter(31, () -> {
            h.assertFalse(h.getBlockState(button).getValue(BlockStateProperties.POWERED), "Button releases on its normal timer");
            h.assertFalse(h.getBlockState(plate).getValue(BlockStateProperties.POWERED), "Plate releases after the item is removed");
        }).thenSucceed();
    }

    private static void checkDoor(GameTestHelper h, DemonWood.Family wood, DemonWoodTestPlayer player, BlockPos door) {
        var block = wood.door().get();
        var doorItem = new ItemStack(block, 2);
        h.assertTrue(doorItem.getItem() instanceof DoubleHighBlockItem, "A wooden door uses the vanilla double-height item");
        h.assertFalse(player.hasInfiniteMaterials(), "Door cost is checked in survival");
        player.setItemInHand(InteractionHand.MAIN_HAND, doorItem);
        BlockPos support = h.absolutePos(door.below());
        var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0.0, 0.5, 0.0), Direction.UP, support, false);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
        h.assertTrue(new BlockPlaceContext(context).getClickedPos().equals(h.absolutePos(door)),
                "Clicking the support targets the empty lower cell");
        var attempt = new BlockPlaceContext(context);
        var level = h.getLevel();
        var feet = attempt.getClickedPos();
        h.assertTrue(attempt.getItemInHand().is(block.asItem()), "Placement requires the actual held door");
        h.assertTrue(attempt.canPlace(), "Door base obstructed by " + level.getBlockState(feet));
        var preview = block.getStateForPlacement(attempt);
        h.assertTrue(preview != null, "Door top obstructed by " + level.getBlockState(feet.above()));
        h.assertTrue(preview.canSurvive(level,feet), "Door unsupported on " + level.getBlockState(feet.below()));
        h.assertTrue(level.isUnobstructed(preview, feet, net.minecraft.world.phys.shapes.CollisionContext.of(player)),
                "Door is blocked by " + level.getEntities(null, new net.minecraft.world.phys.AABB(feet)));
        var placement = doorItem.useOn(context);
        h.assertTrue(placement.consumesAction(), "Door item use must succeed: " + placement
                + ", block=" + level.getBlockState(feet) + ", inWorld=" + level.isInWorldBounds(feet));
        var lower = h.getBlockState(door);
        var upper = h.getBlockState(door.above());
        h.assertTrue(lower.is(block) && upper.is(block)
                && lower.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                && upper.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER,
                "Both cells contain the requested door with their respective halves");
        h.assertTrue(player.getMainHandItem().is(block.asItem()) && player.getMainHandItem().getCount() == 1,
                "A successful placement consumes exactly one of the two doors");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        h.useBlock(door, player);
        h.assertTrue(h.getBlockState(door).getValue(BlockStateProperties.OPEN)
                && h.getBlockState(door.above()).getValue(BlockStateProperties.OPEN), "Hand use opens both door halves");

        List<ItemStack> drops = Block.getDrops(h.getBlockState(door), h.getLevel(), h.absolutePos(door), null);
        h.assertTrue(drops.size() == 1 && drops.getFirst().is(block.asItem()) && drops.getFirst().getCount() == 1,
                "The lower half drops exactly one matching door");
        h.assertTrue(Block.getDrops(h.getBlockState(door.above()), h.getLevel(), h.absolutePos(door.above()), null).isEmpty(),
                "The upper half does not duplicate the door");
    }

}
