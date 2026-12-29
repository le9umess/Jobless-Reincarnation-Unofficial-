package dev.joblessreincarnation.worldgen.demon.supply;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.advancements.critereon.InventoryChangeTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonRecipeBookGameTests {
    private static final List<String> WOODS = List.of("windbent", "stonebark");

    @GameTest(template = "empty")
    public static void eachInventoryCornerTurnsOneLogIntoFourMatchingPlanks(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(pos.south(2));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WOODEN_AXE));
            for (String family : WOODS) {
                var bark = DemonBlocks.get(family + "_log");
                var peeled = DemonBlocks.get("stripped_" + family + "_log");
                for (var axis : Direction.Axis.values()) {
                    level.setBlock(pos, bark.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis), Block.UPDATE_ALL);
                    var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
                    var use = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
                    h.assertTrue(player.getMainHandItem().useOn(use).consumesAction()
                            && level.getBlockState(pos) == peeled.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis),
                            "The vanilla axe keeps the log orientation: " + family + " " + axis);
                }
                for (var log : List.of(bark, peeled)) {
                    for (int slot = 0; slot < 4; slot++) {
                        var items = new ArrayList<>(Collections.nCopies(4, ItemStack.EMPTY));
                        items.set(slot, new ItemStack(log));
                        var grid = CraftingInput.ofPositioned(2, 2, items);
                        h.assertTrue(grid.left() == slot % 2 && grid.top() == slot / 2,
                                "The inventory input must preserve its corner offset");
                        var r = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid.input(), level).orElseThrow();
                        var result = r.value().assemble(grid.input(), level.registryAccess());
                        h.assertTrue(r.id().equals(id(family + "_planks"))
                                && result.is(DemonBlocks.get(family + "_planks").asItem()) && result.getCount() == 4
                                && r.value().getRemainingItems(grid.input()).stream().allMatch(ItemStack::isEmpty),
                                "One log must make four planks from inventory slot " + slot + ": " + log);
                    }
                }
            }
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void materialDiscoveryOnlyAwardsTheMatchingRecipe(GameTestHelper h) {
        for (var family : WOODS) {
            var plank = family + "_planks";
            for (var prefix : List.of("", "stripped_")) {
                unlock(h, "building_blocks/", plank, prefix + family + "_log");
            }
            for (String kind : List.of("slab", "stairs", "fence")) {
                unlock(h, kind.equals("fence") ? "decorations/" : "building_blocks/", family + "_" + kind, plank);
            }
        }
        for (String rock : List.of("ochre_shale", "charcoal_basalt")) {
            String brick = rock.equals("ochre_shale") ? "ochre_rock_brick" : "charrock_brick";
            String bricks = brick + "s";
            unlock(h, "", bricks, rock);
            unlock(h, "", bricks + "_from_" + rock + "_stonecutting", rock);
            for (String kind : List.of("slab", "stairs", "wall")) {
                String shape = brick + "_" + kind;
                unlock(h, "", shape, bricks);
                for (String in : List.of(rock, bricks)) unlock(h, "", shape + "_from_" + in + "_stonecutting", in);
            }
        }
        h.succeed();
    }

    private static void unlock(GameTestHelper h, String path, String output, String material) {
        var server = h.getLevel().getServer();
        var holder = server.getAdvancements().get(id("recipes/" + path + output));
        h.assertTrue(holder != null && server.getRecipeManager().byKey(id(output)).isPresent(),
                "Loaded recipe and advancement for " + output);
        var a = holder.value();
        h.assertTrue(a.rewards().recipes().equals(List.of(id(output))) && a.rewards().experience() == 0,
                "No extra rewards when learning " + output);
        h.assertTrue(a.requirements().test("has_the_recipe"::equals) && !a.requirements().test(key -> false)
                && a.requirements().test(key -> a.criteria().get(key).triggerInstance()
                        instanceof InventoryChangeTrigger.TriggerInstance trigger && trigger.items().size() == 1
                        && trigger.items().getFirst().test(new ItemStack(DemonBlocks.get(material)))
                        && !trigger.items().getFirst().test(new ItemStack(Items.DIRT))),
                "Either the correct material or the known recipe is sufficient: " + output + " / " + material);
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, key);
    }

    private DemonRecipeBookGameTests() {}
}
