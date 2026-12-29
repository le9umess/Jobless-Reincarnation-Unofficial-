package dev.joblessreincarnation.worldgen.demon.supply;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonSupplyDataGameTests {
    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static CraftingInput grid(ItemLike... ingredients) {
        ItemStack[] items = new ItemStack[9];
        Arrays.fill(items, ItemStack.EMPTY);
        for (int i = 0; i < ingredients.length; ++i) items[i] = new ItemStack(ingredients[i]);
        return CraftingInput.of(3, 3, Arrays.asList(items));
    }

    private static void craft(GameTestHelper h, String key, ItemLike result, int count, ItemLike... ingredients) {
        var level = h.getLevel();
        var input = grid(ingredients);
        var match = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertValueEqual(match.id(), id(key), "The normal crafting matcher selects " + key);
        var made = match.value().assemble(input, level.registryAccess());
        h.assertTrue(made.is(result.asItem()) && made.getCount() == count, "Exact output for " + key);
        h.assertTrue(match.value().getRemainingItems(input).stream().allMatch(ItemStack::isEmpty),
                "No extra container or raw material returned during crafting for " + key);
    }

    private static void noCraft(GameTestHelper h, ItemLike result, ItemLike... ingredients) {
        var level = h.getLevel();
        var input = grid(ingredients);
        h.assertTrue(level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level).stream().noneMatch(
                r -> r.value().assemble(input, level.registryAccess()).is(result.asItem())),
                "Inputs must not craft " + result.asItem() + ": " + input.items());
    }

    @GameTest(template = "empty")
    public static void demonSupplyCraftsKeepTheDocumentedInputsAndOutputs(GameTestHelper h) {
        var salt = DemonSupplies.get("coarse_salt");
        var knot = DemonSupplies.get("travel_knot");
        var whisker = DemonBlocks.get("salt_whisker");
        craft(h, "travel_knot", knot, 1, whisker, whisker, Items.STRING);
        noCraft(h, knot, whisker, Items.STRING);
        craft(h, "ochre_fitting", DemonSupplies.get("ochre_fitting"), 2, DemonSupplies.get("ochre_iron_ingot"));
        craft(h, "carved_fragment", DemonSupplies.get("carved_fragment"), 2,
                DemonSupplies.get("spiral_fragment"), DemonSupplies.get("beetle_molt"));
        noCraft(h, DemonSupplies.get("carved_fragment"), DemonSupplies.get("spiral_fragment"), Items.BONE_MEAL);

        var tortoise = DemonSupplies.get("cooked_tortoise_meat");
        var coyote = DemonSupplies.get("cooked_coyote_meat");
        var jerky = DemonSupplies.get("salt_dried_meat");
        for (var cooked : List.of(tortoise, coyote)) craft(h, "salt_dried_meat", jerky, 1, salt, cooked);
        noCraft(h, jerky, salt, DemonSupplies.get("raw_tortoise_meat"));
        noCraft(h, jerky, salt, Items.COOKED_BEEF);

        var bread = DemonSupplies.get("asuran_travel_bread");
        craft(h, "asuran_travel_bread_from_wheat", bread, 2, Items.WHEAT, Items.WHEAT, salt, jerky);
        craft(h, "asuran_travel_bread_from_flour", bread, 2, ModContent.ASURAN_FLOUR_SACK.get(), salt, jerky);
        noCraft(h, bread, Items.WHEAT, salt, jerky);

        var box = DemonSupplies.get("ration_box");
        var ration = DemonSupplies.get("packed_rations");
        var wood = DemonBlocks.get("windbent_planks");
        // Leave the one-plank button, horizontal pressure plate and vertical sticks unambiguous.
        craft(h, "ration_box", box, 2, wood, Items.AIR, Items.AIR, Items.AIR, wood);
        craft(h, "ration_box", box, 2, Items.AIR, wood, Items.AIR, wood);
        for (var mirrored : List.of(false,true)) {
            var diagonal = CraftingInput.of(2,2,mirrored
                    ? List.of(ItemStack.EMPTY,new ItemStack(wood),new ItemStack(wood),ItemStack.EMPTY)
                    : List.of(new ItemStack(wood),ItemStack.EMPTY,ItemStack.EMPTY,new ItemStack(wood)));
            var recipes = h.getLevel().getRecipeManager().getRecipesFor(RecipeType.CRAFTING,diagonal,h.getLevel());
            h.assertTrue(recipes.size() == 1 && recipes.getFirst().id().equals(id("ration_box")),
                    "Two diagonal planks must work unambiguously even in the inventory");
        }
        noCraft(h,box,wood);
        noCraft(h,box,wood,wood);
        noCraft(h,box,wood,Items.AIR,Items.AIR,wood);
        noCraft(h, box, DemonBlocks.get("stonebark_planks"));
        craft(h, "packed_rations", ration, 1, box, tortoise, coyote, salt);
        craft(h, "packed_rations", ration, 1, box, Items.COOKED_BEEF, Items.COOKED_MUTTON, salt);
        craft(h, "packed_rations", ration, 1, box, Items.COOKED_CHICKEN, coyote, salt);
        noCraft(h, ration, box, tortoise, salt);
        noCraft(h, ration, box, DemonSupplies.get("raw_coyote_meat"), tortoise, salt);
        noCraft(h, ration, box, tortoise, Items.COOKED_COD, salt);
        noCraft(h, ration, DemonBlocks.get("windbent_planks"), tortoise, coyote, salt);
        noCraft(h, box, ration);

        var dry = DemonSupplies.get("treant_dry_wood");
        var wet = DemonSupplies.get("treant_wet_wood");
        var bundle = DemonSupplies.get("longburn_bundle");
        craft(h, "longburn_bundle", bundle, 1, dry, dry, dry, dry, knot);
        noCraft(h, bundle, dry, dry, dry, wet, knot);
        h.succeed();
    }

    private record Seam(String block, String material, boolean stoneTool) {}

    private static void drops(GameTestHelper h, Block rock, ItemStack tool, ItemLike item, int count) {
        var drops = Block.getDrops(rock.defaultBlockState(), h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)),
                null, null, tool);
        h.assertTrue(drops.size() == 1 && drops.getFirst().is(item.asItem()) && drops.getFirst().getCount() == count,
                "Exclusive block drops for " + rock + " using " + tool + ": " + drops);
    }

    @GameTest(template = "empty")
    public static void silkAndFragmentMiningAreExclusiveAndSaltDecorationsStayInert(GameTestHelper h) {
        var wood = new ItemStack(Items.WOODEN_PICKAXE);
        var stone = new ItemStack(Items.STONE_PICKAXE);
        var plain = new ItemStack(Items.DIAMOND_PICKAXE);
        var silk = plain.copy();
        var fortune = plain.copy();
        var ench = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        silk.enchant(ench.getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
        fortune.enchant(ench.getHolderOrThrow(Enchantments.FORTUNE), 3);
        for (Seam seam : List.of(new Seam("coarse_salt_ore", "coarse_salt", false),
                new Seam("spiral_fossil", "spiral_fragment", false),
                new Seam("afterglow_schist", "afterglow_flake", true))) {
            var rock = DemonBlocks.get(seam.block());
            var state = rock.defaultBlockState();
            var material = DemonSupplies.get(seam.material());
            h.assertTrue(state.requiresCorrectToolForDrops() && stone.isCorrectToolForDrops(state)
                    && (wood.isCorrectToolForDrops(state) == !seam.stoneTool()),
                    "Keep the existing pickaxe tier for " + seam.block());
            drops(h, rock, plain, material, 2);
            drops(h, rock, fortune, material, 2);
            drops(h, rock, silk, rock, 1);
            craft(h, seam.material() + "_from_" + seam.block(), material, 2, rock);
            noCraft(h, rock, material, material);
        }

        for (String name : List.of("dry_salt_crust", "halite_stone", "spiral_wall_panel", "directional_mine_lamp")) {
            var decoration = DemonBlocks.get(name);
            drops(h, decoration, plain, decoration, 1);
            drops(h, decoration, silk, decoration, 1);
            for (String material : List.of("coarse_salt", "spiral_fragment", "afterglow_flake"))
                noCraft(h, DemonSupplies.get(material), decoration);
        }

        var ore = DemonBlocks.get("ochre_iron_ore");
        h.assertTrue(!wood.isCorrectToolForDrops(ore.defaultBlockState()) && stone.isCorrectToolForDrops(ore.defaultBlockState()),
                "Ochre iron still needs a stone pickaxe or better");
        drops(h, ore, plain, ore, 1);
        drops(h, ore, silk, ore, 1);
        h.succeed();
    }

    private static <T extends AbstractCookingRecipe> void cook(GameTestHelper h, RecipeType<T> process, String key,
                                                               ItemLike ingredient, ItemLike output, int ticks) {
        var level = h.getLevel();
        var input = new SingleRecipeInput(new ItemStack(ingredient));
        var match = level.getRecipeManager().getRecipeFor(process, input, level).orElseThrow();
        h.assertValueEqual(match.id(), id(key), "Native cooking selects " + key);
        var made = match.value().assemble(input, level.registryAccess());
        h.assertTrue(made.is(output.asItem()) && made.getCount() == 1 && match.value().getCookingTime() == ticks,
                "One cooked output at the expected station timing");
    }

    @GameTest(template = "empty")
    public static void demonRawMeatsCookAndOchreOreUsesMetalFurnaces(GameTestHelper h) {
        for (String meat : List.of("tortoise", "coyote")) {
            String cooked = "cooked_" + meat + "_meat";
            var raw = DemonSupplies.get("raw_" + meat + "_meat");
            var food = DemonSupplies.get(cooked);
            cook(h, RecipeType.SMELTING, cooked + "_from_smelting", raw, food, 200);
            cook(h, RecipeType.SMOKING, cooked + "_from_smoking", raw, food, 100);
            cook(h, RecipeType.CAMPFIRE_COOKING, cooked + "_from_campfire_cooking", raw, food, 600);
            h.assertTrue(h.getLevel().getRecipeManager().getRecipeFor(RecipeType.BLASTING,
                    new SingleRecipeInput(new ItemStack(raw)), h.getLevel()).isEmpty(), "A blast furnace is not a kitchen");
        }
        var ore = DemonBlocks.get("ochre_iron_ore");
        var ingot = DemonSupplies.get("ochre_iron_ingot");
        cook(h, RecipeType.SMELTING, "ochre_iron_ingot_from_smelting", ore, ingot, 200);
        cook(h, RecipeType.BLASTING, "ochre_iron_ingot_from_blasting", ore, ingot, 100);
        h.assertTrue(h.getLevel().getRecipeManager().getRecipeFor(RecipeType.CAMPFIRE_COOKING,
                new SingleRecipeInput(new ItemStack(ore)), h.getLevel()).isEmpty(), "The campfire cannot refine ore");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void bothWoodFamiliesUseTheirOwnLogsAndVanillaWoodTags(GameTestHelper h) {
        for (String family : List.of("windbent", "stonebark")) {
            var ownItems = TagKey.create(Registries.ITEM, id(family + "_logs"));
            var ownBlocks = TagKey.create(Registries.BLOCK, id(family + "_logs"));
            var plank = DemonBlocks.get(family + "_planks");
            for (String prefix : List.of("", "stripped_")) {
                var log = DemonBlocks.get(prefix + family + "_log");
                var stack = new ItemStack(log);
                h.assertTrue(stack.is(ownItems) && stack.is(ItemTags.LOGS) && stack.is(ItemTags.LOGS_THAT_BURN)
                        && log.defaultBlockState().is(ownBlocks) && log.defaultBlockState().is(BlockTags.LOGS),
                        "Both forms stay logs in item and block tags");
                craft(h, family + "_planks", plank, 4, log);
            }
            h.assertTrue(new ItemStack(plank).is(ItemTags.PLANKS), "Vanilla recipes can consume the matching planks");
            noCraft(h, plank, DemonBlocks.get(family.equals("windbent") ? "stonebark_log" : "windbent_log"));
            noCraft(h, plank, DemonBlocks.get(family + "_leaves"));
        }
        h.succeed();
    }

    private DemonSupplyDataGameTests() {}
}
