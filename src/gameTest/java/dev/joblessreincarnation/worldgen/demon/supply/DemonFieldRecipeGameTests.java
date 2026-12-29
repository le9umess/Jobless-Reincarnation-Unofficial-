package dev.joblessreincarnation.worldgen.demon.supply;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.advancements.critereon.InventoryChangeTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonFieldRecipeGameTests {
    private static final String RACK = "drying_rack", HEARTH = "camp_stone_hearth", SIGN = "carved_bone_signpost",
            LADDER = "ochre_iron_ladder", LAMP = "directional_mine_lamp", PANEL = "spiral_wall_panel";

    @GameTest(template = "empty")
    public static void rackAcceptsAllLocalBoardCombinationsOnly(GameTestHelper h) {
        var wind = DemonBlocks.get("windbent_planks");
        var stone = DemonBlocks.get("stonebark_planks");
        var knot = DemonSupplies.get("travel_knot");
        for (int mask = 0; mask < 8; mask++) {
            craft(h, RACK, 1, (mask & 1) == 0 ? wind : stone, knot, (mask & 2) == 0 ? wind : stone,
                    knot, (mask & 4) == 0 ? wind : stone);
        }
        reject(h, RACK, wind, stone, Items.OAK_PLANKS, knot, knot);
        reject(h, RACK, wind, stone, wind, knot, Items.STRING);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void hearthNeedsFourOchreBricksCharcoalAndOneDryFuel(GameTestHelper h) {
        var brick = DemonBlocks.get("ochre_rock_bricks");
        var dry = DemonSupplies.get("treant_dry_wood");
        for (ItemLike fuel : List.<ItemLike>of(dry, Items.OAK_LOG, DemonBlocks.get("windbent_log"),
                DemonBlocks.get("stonebark_log"), DemonBlocks.get("stripped_windbent_log"),
                DemonBlocks.get("stripped_stonebark_log"))) {
            craft(h, HEARTH, 1, brick, Items.CHARCOAL, brick, brick, fuel, brick);
        }
        reject(h, HEARTH, brick, brick, brick, brick, Items.CHARCOAL, DemonSupplies.get("treant_wet_wood"));
        reject(h, HEARTH, brick, brick, brick, brick, Items.CHARCOAL, Items.CRIMSON_STEM);
        reject(h, HEARTH, brick, brick, brick, brick, Items.COAL, dry);
        reject(h, HEARTH, brick, brick, brick, DemonBlocks.get("charrock_bricks"), Items.CHARCOAL, dry);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void twoSignsAndSixLaddersRequireStonebark(GameTestHelper h) {
        var plank = DemonBlocks.get("stonebark_planks");
        var wind = DemonBlocks.get("windbent_planks");
        var knot = DemonSupplies.get("travel_knot");
        var fitting = DemonSupplies.get("ochre_fitting");
        var feather = DemonSupplies.get("salt_gray_feather");
        var carving = DemonSupplies.get("carved_fragment");
        craft(h, SIGN, 2, feather, knot, carving, plank);
        craft(h, SIGN, 2, Items.FEATHER, knot, carving, plank);
        reject(h, SIGN, Items.PAPER, knot, carving, plank);
        reject(h, SIGN, feather, knot, carving, wind);
        craft(h, LADDER, 6, fitting, plank, plank, plank, fitting);
        reject(h, LADDER, fitting, plank, plank, wind, fitting);
        reject(h, LADDER, fitting, plank, plank, plank, Items.IRON_NUGGET);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void ordinaryMineLampNeedsNoTrimOrSurvey(GameTestHelper h) {
        var flake = DemonSupplies.get("afterglow_flake");
        var fitting = DemonSupplies.get("ochre_fitting");
        var carving = DemonSupplies.get("carved_fragment");
        craft(h, LAMP, 1, fitting, carving, flake);
        reject(h, LAMP, flake, fitting, DemonSupplies.get("spiral_fragment"));
        reject(h, LAMP, flake, fitting, carving, DemonSupplies.get("lightmoth_dust"));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void eachFieldRecipeUnlocksFromItsMaterialWithoutOtherRewards(GameTestHelper h) {
        unlock(h, RACK, DemonSupplies.get("travel_knot"));
        unlock(h, HEARTH, DemonBlocks.get("ochre_rock_bricks"));
        unlock(h, SIGN, DemonSupplies.get("salt_gray_feather"));
        unlock(h, SIGN, Items.FEATHER);
        unlock(h, PANEL, DemonSupplies.get("carved_fragment"));
        unlock(h, LADDER, DemonSupplies.get("ochre_fitting"));
        unlock(h, LAMP, DemonSupplies.get("afterglow_flake"));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void freshWorkbenchCanTakeFieldRecipesWithoutIslandProgress(GameTestHelper h) {
        var level = h.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "FieldCraftQA"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                player, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        var pos = new BlockPos(4, 2, 5);
        h.setBlock(pos, Blocks.CRAFTING_TABLE);
        player.moveTo(Vec3.atBottomCenterOf(h.absolutePos(pos.south())));
        h.useBlock(pos, player);
        try {
            h.assertTrue(player.containerMenu instanceof CraftingMenu && player.containerMenu.stillValid(player),
                    "Fresh player opens a real workbench");
            var plank = DemonBlocks.get("stonebark_planks");
            var brick = DemonBlocks.get("ochre_rock_bricks");
            var knot = DemonSupplies.get("travel_knot");
            var fitting = DemonSupplies.get("ochre_fitting");
            var carving = DemonSupplies.get("carved_fragment");
            take(h, player, RACK, 1, plank, DemonBlocks.get("windbent_planks"), plank, knot, knot);
            take(h, player, HEARTH, 1, brick, brick, brick, brick, Items.CHARCOAL, DemonSupplies.get("treant_dry_wood"));
            take(h, player, SIGN, 2, carving, plank, DemonSupplies.get("salt_gray_feather"), knot);
            take(h, player, SIGN, 2, carving, plank, Items.FEATHER, knot);
            take(h, player, PANEL, 1, carving, brick);
            take(h, player, LADDER, 6, plank, plank, plank, fitting, fitting);
            take(h, player, LAMP, 1, DemonSupplies.get("afterglow_flake"), fitting, carving);
        } finally {
            player.closeContainer();
        }
        h.succeed();
    }

    private static void take(GameTestHelper h, ServerPlayer player, String key, int count, ItemLike... items) {
        var menu = (CraftingMenu) player.containerMenu;
        for (int i = 0; i < items.length; i++) menu.getSlot(i + 1).set(new ItemStack(items[i]));
        var expected = new ItemStack(DemonBlocks.get(key), count);
        h.assertTrue(ItemStack.matches(expected, menu.getSlot(0).getItem()), "Plain workbench preview for " + key);
        menu.clicked(0, 0, ClickType.PICKUP, player);
        h.assertTrue(ItemStack.matches(expected, menu.getCarried()), "Take exact output of " + key);
        for (int i = 0; i <= 9; i++) h.assertTrue(menu.getSlot(i).getItem().isEmpty(), "Empty slot " + i + " after " + key);
        menu.setCarried(ItemStack.EMPTY);
    }

    private static void craft(GameTestHelper h, String key, int count, ItemLike... items) {
        var level = h.getLevel();
        var input = grid(items);
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertTrue(recipe.id().equals(id(key)) && recipe.value() instanceof ShapelessRecipe
                        && level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level).size() == 1,
                "Unique public recipe for " + key);
        h.assertTrue(ItemStack.matches(new ItemStack(DemonBlocks.get(key), count),
                        recipe.value().assemble(input, level.registryAccess()))
                        && recipe.value().getRemainingItems(input).stream().allMatch(ItemStack::isEmpty),
                "Plain block result and no remainders for " + key);
        for (int i = 0; i < items.length; i++) {
            var missing = items.clone();
            missing[i] = Items.AIR;
            reject(h, key, missing);
        }
    }

    private static CraftingInput grid(ItemLike... items) {
        int side = items.length <= 4 ? 2 : 3;
        var stacks = new ArrayList<>(Collections.nCopies(side * side, ItemStack.EMPTY));
        for (int i = 0; i < items.length; i++) stacks.set(i, new ItemStack(items[i]));
        return CraftingInput.of(side, side, stacks);
    }

    private static void reject(GameTestHelper h, String key, ItemLike... items) {
        var level = h.getLevel();
        var input = grid(items);
        h.assertTrue(level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level).stream()
                        .noneMatch(r -> r.value().assemble(input, level.registryAccess()).is(DemonBlocks.get(key).asItem())),
                "Must not yield " + key + " for " + input.items());
    }

    private static void unlock(GameTestHelper h, String key, ItemLike material) {
        var holder = h.getLevel().getServer().getAdvancements().get(id("recipes/decorations/" + key));
        h.assertTrue(holder != null, "Loaded recipe book entry for " + key);
        var a = holder.value();
        h.assertTrue(a.rewards().recipes().equals(List.of(id(key))) && a.rewards().experience() == 0
                && !a.requirements().test(k -> false) && a.requirements().test("has_the_recipe"::equals)
                && a.requirements().test(k -> a.criteria().get(k).triggerInstance()
                        instanceof InventoryChangeTrigger.TriggerInstance t && t.items().size() == 1
                        && t.items().getFirst().test(new ItemStack(material))
                        && !t.items().getFirst().test(new ItemStack(Items.DIRT))), "Material unlock for " + key);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private DemonFieldRecipeGameTests() {}
}
