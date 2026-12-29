package dev.joblessreincarnation.worldgen.demon.supply;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonWoodStoneRecipeGameTests {
    private static final List<String> WOODS = List.of("windbent", "stonebark");
    private static final List<String> NATURAL_STONE = List.of(
            "halite_stone", "ochre_shale", "chalkstone", "charcoal_basalt", "stagnant_violetstone", "branched_monolith"
    );
    private static final List<String> OTHER_STONE_LIKE_BLOCKS = List.of(
            "gravel_wash_stone", "dry_salt_crust", "coarse_salt_ore", "ochre_iron_ore",
            "spiral_fossil", "afterglow_schist",
            "ochre_rock_bricks", "ochre_rock_brick_slab", "ochre_rock_brick_stairs", "ochre_rock_brick_wall",
            "charrock_bricks", "charrock_brick_slab", "charrock_brick_stairs", "charrock_brick_wall"
    );
    private static final List<Implement> TOOLS = List.of(
            new Implement("pickaxe", "xxx/ s / s ", Items.WOODEN_PICKAXE, Items.STONE_PICKAXE),
            new Implement("axe", "xx/xs/ s", Items.WOODEN_AXE, Items.STONE_AXE),
            new Implement("shovel", "x/s/s", Items.WOODEN_SHOVEL, Items.STONE_SHOVEL),
            new Implement("hoe", "xx/ s/ s", Items.WOODEN_HOE, Items.STONE_HOE),
            new Implement("sword", "x/x/s", Items.WOODEN_SWORD, Items.STONE_SWORD)
    );

    private record Implement(String name, String shape, Item wood, Item stone) {}

    private record Masonry(Block raw, Block bricks, Block slab, Block stairs, Block wall) {}

    @GameTest(template = "empty")
    public static void bothDemonPlanksFeedVanillaTablesSticksAndWoodenTools(GameTestHelper h) {
        for (String family : WOODS) {
            Block planks = block(family + "_planks");
            h.assertTrue(new ItemStack(planks).is(ItemTags.PLANKS), "Item planks tag accepts " + family);
            verifyWoodCrafts(h, List.of(planks));
        }
        verifyWoodCrafts(h, List.of(Blocks.OAK_PLANKS));
        verifyWoodCrafts(h, List.of(block("windbent_planks"), Blocks.OAK_PLANKS, block("stonebark_planks")));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void bothDemonWoodSetsCraftVanillaSizedBuildingBatches(GameTestHelper h) {
        for (String family : WOODS) {
            var planks = block(family + "_planks");
            var slab = block(family + "_slab");
            var stairs = block(family + "_stairs");
            var fence = block(family + "_fence");
            craft(h, grid("xxx", planks), slab, 6);
            craft(h, grid("x  /xx /xxx", planks), stairs, 4);
            craft(h, grid("xsx/xsx", planks), fence, 3);
            vanillaTags(h, slab, "wooden_slabs", "slabs");
            vanillaTags(h, stairs, "wooden_stairs", "stairs");
            vanillaTags(h, fence, "wooden_fences", "fences");

            var different = block(family.equals("windbent") ? "stonebark_planks" : "windbent_planks");
            var mixed = List.of(planks, different);
            rejectOutputs(h, grid("xxx", mixed, Items.STICK), slab);
            rejectOutputs(h, grid("x  /xx /xxx", mixed, Items.STICK), stairs);
            rejectOutputs(h, grid("xsx/xsx", mixed, Items.STICK), fence);
        }
        vanilla(h, "oak_slab", grid("xxx", Blocks.OAK_PLANKS), Blocks.OAK_SLAB, 6);
        vanilla(h, "oak_stairs", grid("x  /xx /xxx", Blocks.OAK_PLANKS), Blocks.OAK_STAIRS, 4);
        vanilla(h, "oak_fence", grid("xsx/xsx", Blocks.OAK_PLANKS), Blocks.OAK_FENCE, 3);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 245)
    public static void unstrippedAndStrippedDemonLogsSmeltInVanillaFurnaces(GameTestHelper h) {
        var level = h.getLevel();
        var recipes = level.getRecipeManager();
        var coal = new ItemStack(Items.CHARCOAL);
        var furnaces = new ArrayList<FurnaceBlockEntity>();
        var fuel = AbstractFurnaceBlockEntity.getFuel();
        int x = 2;
        for (String family : WOODS) {
            var raw = block(family + "_log");
            var stripped = block("stripped_" + family + "_log");
            bothTags(h, stripped, ResourceLocation.fromNamespaceAndPath("c", "stripped_logs"));
            for (Block log : List.of(raw, stripped)) {
                var input = new SingleRecipeInput(new ItemStack(log));
                var match = recipes.getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow(
                        () -> new AssertionError("No smelting recipe for " + log));
                h.assertValueEqual(match.id(), minecraft("charcoal"), "The registered vanilla charcoal recipe");
                h.assertValueEqual(match.value().getCookingTime(), 200, "Vanilla charcoal cooking time");
                output(h, match.value().assemble(input, level.registryAccess()), Items.CHARCOAL, 1, "Charcoal from " + log);
                h.assertValueEqual(fuel.getOrDefault(log.asItem(), 0), 300, "Vanilla log fuel time");

                var pos = h.absolutePos(new BlockPos(x++, 2, 2));
                level.setBlock(pos, Blocks.FURNACE.defaultBlockState(), Block.UPDATE_ALL);
                var entity = level.getBlockEntity(pos);
                h.assertTrue(entity instanceof FurnaceBlockEntity, "Native furnace block entity");
                var furnace = (FurnaceBlockEntity) entity;
                h.assertTrue(furnace.canPlaceItem(1, coal), "Charcoal goes into the native fuel slot");
                furnace.setItem(0, input.item().copy());
                furnace.setItem(1, coal.copy());
                furnaces.add(furnace);
            }
        }
        h.runAfterDelay(215, () -> {
            for (var furnace : furnaces) {
                h.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(1).isEmpty(),
                        "Native furnace consumed one log and one fuel item");
                output(h, furnace.getItem(2), Items.CHARCOAL, 1, "Native furnace result");
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void sixDemonStoneMaterialsAndMixedInputsExtendTheVanillaRecipes(GameTestHelper h) {
        var nativeStones = NATURAL_STONE.stream().map(DemonWoodStoneRecipeGameTests::block).toList();
        var woodenPickaxe = new ItemStack(Items.WOODEN_PICKAXE);
        for (Block rock : nativeStones) {
            var state = rock.defaultBlockState();
            h.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && state.requiresCorrectToolForDrops()
                    && woodenPickaxe.isCorrectToolForDrops(state), "A wooden pickaxe remains the first mining tool for " + rock);
            var stack = new ItemStack(rock);
            h.assertTrue(stack.is(ItemTags.STONE_TOOL_MATERIALS) && stack.is(ItemTags.STONE_CRAFTING_MATERIALS),
                    "Both vanilla material tags admit " + rock);
            verifyStoneCrafts(h, List.of(rock));
            var tome = CraftingInput.of(3, 1, List.of(new ItemStack(Items.BOOK), stack.copy(), new ItemStack(Items.FLINT)));
            craft(h, tome, ModContent.STONE_CANNON_TOME.get(), 1,
                    ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "stone_cannon_tome"));
        }
        for (Block control : List.of(Blocks.COBBLESTONE, Blocks.BLACKSTONE, Blocks.COBBLED_DEEPSLATE)) {
            verifyStoneCrafts(h, List.of(control));
        }
        List<ItemLike> mix = new ArrayList<>();
        mix.add(Blocks.COBBLESTONE);
        mix.addAll(nativeStones);
        mix.add(Blocks.BLACKSTONE);
        verifyStoneCrafts(h, mix);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void gravelCrustOresFossilsAndFinishedMasonryStayOutOfStoneTags(GameTestHelper h) {
        var exclusions = new ArrayList<ItemLike>(OTHER_STONE_LIKE_BLOCKS.stream()
                .map(DemonWoodStoneRecipeGameTests::block).toList());
        exclusions.add(Blocks.STONE);
        var gravel = block("gravel_wash_stone").defaultBlockState();
        h.assertTrue(gravel.is(BlockTags.MINEABLE_WITH_SHOVEL) && !gravel.requiresCorrectToolForDrops(),
                "Wasteland gravel keeps the shovel and bare-hand path");
        for (ItemLike wrong : exclusions) {
            var stack = new ItemStack(wrong);
            h.assertTrue(!stack.is(ItemTags.STONE_TOOL_MATERIALS) && !stack.is(ItemTags.STONE_CRAFTING_MATERIALS),
                    "Stone tags omit " + wrong);
            rejectOutputs(h, grid("xxx/ s / s ", replaceOneStone(wrong, 3), Items.STICK), Items.STONE_PICKAXE);
            rejectOutputs(h, grid("xxx/x x/xxx", replaceOneStone(wrong, 8), Items.STICK), Items.FURNACE);
            rejectOutputs(h, grid(" s /xxx", replaceOneStone(wrong, 3), Items.BLAZE_ROD), Items.BREWING_STAND);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void nativeMasonryRecipesPreserveStonecuttingYieldsAndMaterialFamily(GameTestHelper h) {
        List<Masonry> sets = List.of(masonry("ochre_shale", "ochre_rock_brick"), masonry("charcoal_basalt", "charrock_brick"));
        for (int i = 0; i < sets.size(); i++) {
            var set = sets.get(i);
            var other = sets.get(1 - i);
            craft(h, grid("xx/xx", set.raw()), set.bricks(), 4);
            rejectOutputs(h, grid("xx/xx", List.of(set.raw(), other.raw()), Items.STICK), set.bricks(), other.bricks());
            craft(h, grid("xxx", set.bricks()), set.slab(), 6);
            craft(h, grid("x  /xx /xxx", set.bricks()), set.stairs(), 4);
            craft(h, grid("xxx/xxx", set.bricks()), set.wall(), 6);
            vanillaTags(h, set.slab(), "slabs");
            vanillaTags(h, set.stairs(), "stairs");
            vanillaTags(h, set.wall(), "walls");

            var shapes = Map.of(set.slab().asItem(), 2, set.stairs().asItem(), 1, set.wall().asItem(), 1);
            var rawOutputs = new HashMap<>(shapes);
            rawOutputs.put(set.bricks().asItem(), 1);
            h.assertValueEqual(cuts(h, set.raw()), rawOutputs, "Base rock cuts once into its own brick or one batch of trim");
            h.assertValueEqual(cuts(h, set.bricks()), shapes, "One brick cuts into one wall/stair or two slabs");

            for (Block trim : List.of(set.slab(), set.stairs(), set.wall())) {
                var outputs = cuts(h, trim);
                h.assertTrue(!outputs.containsKey(set.raw().asItem()) && !outputs.containsKey(set.bricks().asItem()),
                        "A finished shape cannot be cut back into full stone: " + trim);
                rejectOutputs(h, grid("x", trim), set.raw(), set.bricks());
            }
            nativeStonecutterTakesOne(h, set.raw(), set.slab());
            nativeStonecutterTakesOne(h, set.bricks(), set.slab());
        }
        vanilla(h, "stone_bricks", grid("xx/xx", Blocks.STONE), Blocks.STONE_BRICKS, 4);
        vanilla(h, "polished_blackstone_bricks", grid("xx/xx", Blocks.POLISHED_BLACKSTONE),
                Blocks.POLISHED_BLACKSTONE_BRICKS, 4);
        h.assertTrue(cuts(h, Blocks.STONE).getOrDefault(Items.STONE_BRICK_WALL, 0) == 1
                && cuts(h, Blocks.BLACKSTONE).getOrDefault(Items.POLISHED_BLACKSTONE_BRICK_WALL, 0) == 1,
                "Both vanilla raw-to-brick-wall routes still resolve");
        h.succeed();
    }

    private static void verifyWoodCrafts(GameTestHelper h, List<? extends ItemLike> planks) {
        vanilla(h, "crafting_table", grid("xx/xx", planks, Items.STICK), Blocks.CRAFTING_TABLE, 1);
        var sticks = vanilla(h, "stick", grid("x/x", planks, Items.STICK), Items.STICK, 4);
        for (var tool : TOOLS) {
            vanilla(h, "wooden_" + tool.name(), grid(tool.shape(), planks, sticks.getItem()), tool.wood(), 1);
        }
    }

    private static void verifyStoneCrafts(GameTestHelper h, List<? extends ItemLike> stone) {
        for (var tool : TOOLS) {
            vanilla(h, "stone_" + tool.name(), grid(tool.shape(), stone, Items.STICK), tool.stone(), 1);
        }
        vanilla(h, "furnace", grid("xxx/x x/xxx", stone, Items.STICK), Blocks.FURNACE, 1);
        vanilla(h, "brewing_stand", grid(" s /xxx", stone, Items.BLAZE_ROD), Blocks.BREWING_STAND, 1);
    }

    private static List<ItemLike> replaceOneStone(ItemLike wrong, int count) {
        var stones = new ArrayList<ItemLike>(Collections.nCopies(count, Blocks.COBBLESTONE));
        stones.set(0, wrong);
        return stones;
    }

    private static Masonry masonry(String raw, String brick) {
        return new Masonry(block(raw), block(brick + "s"), block(brick + "_slab"),
                block(brick + "_stairs"), block(brick + "_wall"));
    }

    private static CraftingInput grid(String shape, ItemLike material) {
        return grid(shape, List.of(material), Items.STICK);
    }

    private static CraftingInput grid(String shape, List<? extends ItemLike> materials, ItemLike secondary) {
        var rows = shape.split("/");
        int width = rows[0].length();
        int next = 0;
        var items = new ArrayList<ItemStack>(width * rows.length);
        for (var row : rows) {
            if (row.length() != width) throw new IllegalArgumentException("Uneven crafting grid: " + shape);
            for (int x = 0; x < width; x++) {
                items.add(switch (row.charAt(x)) {
                    case 'x' -> new ItemStack(materials.get(next++ % materials.size()));
                    case 's' -> new ItemStack(secondary);
                    case ' ' -> ItemStack.EMPTY;
                    default -> throw new IllegalArgumentException("Unknown fixture ingredient in " + shape);
                });
            }
        }
        return CraftingInput.of(width, rows.length, items);
    }

    private static ItemStack vanilla(GameTestHelper h, String recipe, CraftingInput in, ItemLike expected, int count) {
        return craft(h, in, expected, count, minecraft(recipe));
    }

    private static void craft(GameTestHelper h, CraftingInput in, ItemLike expected, int count) {
        craft(h, in, expected, count, null);
    }

    private static ItemStack craft(GameTestHelper h, CraftingInput in, ItemLike expected, int count,
                                   ResourceLocation vanillaId) {
        var level = h.getLevel();
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, in, level).orElseThrow(
                () -> new AssertionError("No workbench recipe for " + in.items() + " -> " + expected.asItem()));
        if (vanillaId != null) {
            h.assertValueEqual(recipe.id(), vanillaId, "Original workbench recipe wins with " + in.items());
        }
        var made = recipe.value().assemble(in, level.registryAccess());
        output(h, made, expected, count, "Workbench input " + in.items());
        h.assertTrue(recipe.value().getRemainingItems(in).stream().allMatch(ItemStack::isEmpty),
                "The workbench must consume the supplied ingredients once");
        return made;
    }

    private static void rejectOutputs(GameTestHelper h, CraftingInput in, ItemLike... rejected) {
        var level = h.getLevel();
        for (var recipe : level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, in, level)) {
            var made = recipe.value().assemble(in, level.registryAccess());
            for (var disallowed : rejected) {
                h.assertFalse(made.is(disallowed.asItem()), "Unexpected workbench result " + made + " from " + in.items());
            }
        }
    }

    private static Map<Item, Integer> cuts(GameTestHelper h, ItemLike input) {
        var level = h.getLevel();
        var recipeInput = new SingleRecipeInput(new ItemStack(input));
        Map<Item, Integer> result = new HashMap<>();
        for (var recipe : level.getRecipeManager().getRecipesFor(RecipeType.STONECUTTING, recipeInput, level)) {
            var made = recipe.value().assemble(recipeInput, level.registryAccess());
            h.assertTrue(!made.isEmpty() && result.putIfAbsent(made.getItem(), made.getCount()) == null,
                    "One cutting yield per output from " + input);
        }
        return result;
    }

    private static void nativeStonecutterTakesOne(GameTestHelper h, Block input, Block slab) {
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(3, 2, 3)));
            var menu = new StonecutterMenu(1, player.getInventory());
            try {
                menu.getSlot(0).set(new ItemStack(input, 2));
                var recipes = menu.getRecipes();
                int chosen = -1;
                for (int i = 0; i < recipes.size(); i++) {
                    if (recipes.get(i).value().getResultItem(h.getLevel().registryAccess()).is(slab.asItem())) {
                        chosen = i;
                        break;
                    }
                }
                h.assertTrue(chosen >= 0 && menu.clickMenuButton(player, chosen), "The native cutter offers the slab");
                var outputSlot = menu.getSlot(1);
                var cut = outputSlot.remove(2);
                output(h, cut, slab, 2, "Native cutter slab batch");
                outputSlot.onTake(player, cut);
                output(h, menu.getSlot(0).getItem(), input, 1, "Exactly one block consumed per cut");
            } finally {
                menu.removed(player);
                // The detached cutter has ContainerLevelAccess.NULL, so close cannot return its input.
                menu.getSlot(0).set(ItemStack.EMPTY);
            }
        });
    }

    private static void vanillaTags(GameTestHelper h, Block block, String... tags) {
        for (String tag : tags) bothTags(h, block, minecraft(tag));
    }

    private static void bothTags(GameTestHelper h, Block block, ResourceLocation tag) {
        h.assertTrue(new ItemStack(block).is(TagKey.create(Registries.ITEM, tag))
                        && block.defaultBlockState().is(TagKey.create(Registries.BLOCK, tag)),
                "Both item and block belong to " + tag + ": " + block);
    }

    private static void output(GameTestHelper h, ItemStack result, ItemLike expected, int count, String context) {
        h.assertTrue(result.is(expected.asItem()) && result.getCount() == count,
                context + " must yield " + count + " " + expected.asItem() + ", got " + result);
    }

    private static Block block(String name) {
        return DemonBlocks.get(name);
    }

    private static ResourceLocation minecraft(String name) {
        return ResourceLocation.withDefaultNamespace(name);
    }

    private DemonWoodStoneRecipeGameTests() {}
}
