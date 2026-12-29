package dev.joblessreincarnation.worldgen.demon.craft;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.armortrim.TrimMaterials;
import net.minecraft.world.item.armortrim.TrimPatterns;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RuinWorkbenchGameTests {
    private static final String CHISEL = "fossil_chisel";
    private static final String BOOTS = "trail_boots";
    private static final BlockPos TABLE = new BlockPos(4, 2, 5);
    private static final BlockPos CRAFTER = new BlockPos(5, 2, 7);
    private static final List<ClickType> TAKE_ACTIONS =
            List.of(ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.THROW);

    @GameTest(template = "empty")
    public static void personalRecipesExposeTheirBookPatternButCannotCraftWithoutAnActor(GameTestHelper h) {
        checkActorless(h, CHISEL, chiselGrid(1));
        checkActorless(h, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 0));
        checkActorless(h, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 1));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unqualifiedWorkbenchCannotPreviewOrTakePersonalCrafts(GameTestHelper h) {
        ServerPlayer player = unqualifiedPlayer(h);
        CraftingMenu menu = openWorkbench(h, player);
        try {
            assertNoWorkbenchCraft(h, player, menu, CHISEL, chiselGrid(2));
            assertNoWorkbenchCraft(h, player, menu, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 0));
            assertNoWorkbenchCraft(h, player, menu, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 1));

            var vanillaInput = new ArrayList<>(Collections.nCopies(9, ItemStack.EMPTY));
            vanillaInput.set(0, new ItemStack(Items.OAK_PLANKS));
            fillWorkbench(menu, vanillaInput);
            h.assertTrue(menu.getSlot(0).getItem().is(Items.OAK_BUTTON), "Vanilla workbench control failed to preview");
            menu.clicked(0, 0, ClickType.PICKUP, player);
            h.assertTrue(menu.getCarried().is(Items.OAK_BUTTON) && menu.getCarried().getCount() == 1
                            && menu.getSlot(1).getItem().isEmpty() && menu.getSlot(0).getItem().isEmpty(),
                    "The same workbench and player must take one ordinary result and consume its input");
        } finally {
            player.closeContainer();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unqualifiedWorkbenchCannotDeliverAStalePersonalResult(GameTestHelper h) {
        ServerPlayer player = unqualifiedPlayer(h);
        CraftingMenu menu = openWorkbench(h, player);
        try {
            assertStaleResultDenied(h, player, menu, CHISEL, chiselGrid(2));
            assertStaleResultDenied(h, player, menu, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 1));
        } finally {
            player.closeContainer();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void theRecipeBookAloneCannotAuthorizeAutofill(GameTestHelper h) {
        ServerPlayer player = unqualifiedPlayer(h);
        CraftingMenu menu = openWorkbench(h, player);
        try {
            assertUnauthorizedAutofill(h, player, menu, CHISEL, chiselGrid(2));
            assertUnauthorizedAutofill(h, player, menu, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 0));

            var vanilla = h.getLevel().getRecipeManager().byKey(ResourceLocation.withDefaultNamespace("oak_button")).orElseThrow();
            player.awardRecipes(List.of(vanilla));
            player.getInventory().setItem(9, new ItemStack(Items.OAK_PLANKS));
            menu.handlePlacement(false, vanilla, player);
            h.assertTrue(menu.getSlot(0).getItem().is(Items.OAK_BUTTON) && player.getInventory().getItem(9).isEmpty(),
                    "The same actor's vanilla recipe book must still place one plank");
        } finally {
            player.closeContainer();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void repairingAnExistingPairDoesNotRequireOrTeachItsRecipe(GameTestHelper h) {
        var player = unqualifiedPlayer(h);
        var table = openWorkbench(h, player);
        try {
            for (String id : List.of(CHISEL, BOOTS)) {
                var tool = RuinTools.get(id);
                var repair = new ItemStack(tool);
                repair.setDamageValue(repair.getMaxDamage() * 3 / 4);
                var oldDamage = repair.getDamageValue();
                table.getSlot(1).set(repair.copy());
                table.getSlot(2).set(repair.copy());
                h.assertTrue(table.getSlot(0).getItem().is(tool), "Vanilla repair was not previewed for " + id);
                table.clicked(0, 0, ClickType.PICKUP, player);
                h.assertTrue(table.getCarried().is(tool) && table.getCarried().getDamageValue() < oldDamage
                        && table.getSlot(1).getItem().isEmpty() && table.getSlot(2).getItem().isEmpty()
                        && !IslandDiscovery.knowsRuinCraft(player, id), "Repair two existing items without a grant");
                table.setCarried(ItemStack.EMPTY);
            }
        } finally {
            player.closeContainer();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void theDeclaredBootIngredientRejectsModifiedLeatherBoots(GameTestHelper h) {
        var registries = h.getLevel().registryAccess();
        ItemStack plain = new ItemStack(Items.LEATHER_BOOTS);
        Ingredient bootIngredient = craftingRecipe(h, BOOTS).getIngredients().get(4);
        h.assertTrue(bootIngredient.test(plain), "The middle slot of the second row must accept default leather boots");
        h.assertTrue(!bootIngredient.test(new ItemStack(Items.IRON_BOOTS)), "Other boots must not substitute for leather");

        ItemStack named = plain.copy();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Personal boots"));
        assertRejectedBoot(h, bootIngredient, named, "custom name");

        ItemStack enchanted = plain.copy();
        enchanted.enchant(registries.registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.FEATHER_FALLING), 1);
        assertRejectedBoot(h, bootIngredient, enchanted, "enchantment");

        ItemStack dyed = plain.copy();
        dyed.set(DataComponents.DYED_COLOR, new DyedItemColor(0x176B75, true));
        assertRejectedBoot(h, bootIngredient, dyed, "dye");

        ItemStack damaged = plain.copy();
        damaged.setDamageValue(1);
        assertRejectedBoot(h, bootIngredient, damaged, "damage");

        ItemStack trimmed = plain.copy();
        trimmed.set(DataComponents.TRIM, new ArmorTrim(
                registries.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(TrimMaterials.IRON),
                registries.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.SENTRY), true));
        assertRejectedBoot(h, bootIngredient, trimmed, "armor trim");

        ItemStack worked = plain.copy();
        worked.set(DataComponents.REPAIR_COST, 2);
        assertRejectedBoot(h, bootIngredient, worked, "prior work");

        ItemStack custom = plain.copy();
        var tag = new CompoundTag();
        tag.putBoolean("jobless_crafting_fixture", true);
        custom.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        assertRejectedBoot(h, bootIngredient, custom, "custom data");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void redstoneCrafterDoesNotMakeOrConsumeTheChisel(GameTestHelper h) {
        checkCrafter(h, CHISEL, chiselGrid(2));
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void redstoneCrafterDoesNotMakeOrConsumeTheBoots(GameTestHelper h) {
        checkCrafter(h, BOOTS, bootsGrid(new ItemStack(Items.LEATHER_BOOTS), 1));
    }

    private static void checkActorless(GameTestHelper h, String name, List<ItemStack> matrix) {
        var level = h.getLevel();
        RecipeHolder<?> holder = recipe(h, name);
        CraftingRecipe craft = craftingRecipe(h, name);
        CraftingInput input = CraftingInput.ofPositioned(3, 3, matrix.stream().map(ItemStack::copy).toList()).input();
        var presented = craft.getResultItem(level.registryAccess());
        var output = RuinTools.get(name);
        h.assertTrue(holder.id().equals(BuiltInRegistries.ITEM.getKey(output)) && presented.is(output)
                        && presented.getCount() == 1 && !craft.isSpecial() && !craft.isIncomplete(),
                name + " must have the registered one-item recipe book entry");
        h.assertTrue(craft.canCraftInDimensions(input.width(), input.height()) && !craft.canCraftInDimensions(2, 2)
                        && craft.getIngredients().size() == input.size(),
                name + " must expose its entire 3-wide pattern to the book");
        for (int i = 0; i < input.size(); i++) {
            h.assertTrue(craft.getIngredients().get(i).test(input.getItem(i)), name + " book pattern slot " + i);
        }
        h.assertTrue(!craft.matches(input, level), name + " matched without a workbench owner");
        h.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                        .filter(found -> found.id().equals(holder.id())).isEmpty(),
                name + " was selected by an actorless recipe manager");
        h.assertTrue(craft.assemble(input, level.registryAccess()).isEmpty(),
                name + " assembled directly without a workbench owner");
        CraftingInput original = CraftingInput.ofPositioned(3, 3, matrix).input();
        assertStacks(h, original.items(), input::getItem, name + " actorless input");
    }

    private static void assertNoWorkbenchCraft(GameTestHelper h, ServerPlayer player, CraftingMenu menu,
                                                String name, List<ItemStack> matrix) {
        fillWorkbench(menu, matrix);
        h.assertTrue(menu.getSlot(0).getItem().isEmpty(), name + " was previewed for an unqualified actor");
        for (ClickType action : TAKE_ACTIONS) {
            menu.clicked(0, 0, action, player);
            assertNoDelivery(h, player, menu, name, matrix, action.toString());
        }
    }

    private static void assertStaleResultDenied(GameTestHelper h, ServerPlayer player, CraftingMenu menu,
                                                String name, List<ItemStack> matrix) {
        fillWorkbench(menu, matrix);
        var result = (ResultContainer) menu.getSlot(0).container;
        var holder = recipe(h, name);
        // Seed only a stale result. The actor has no discovery rights or authorized preview.
        for (ClickType action : TAKE_ACTIONS) {
            result.setRecipeUsed(holder);
            result.setItem(0, new ItemStack(RuinTools.get(name)));
            menu.clicked(0, 0, action, player);
            assertNoDelivery(h, player, menu, name, matrix, "stale " + action);
        }
        result.setRecipeUsed(holder);
        result.setItem(0, new ItemStack(RuinTools.get(name)));
        h.assertTrue(menu.quickMoveStack(player, 0).isEmpty(), name + " escaped through a direct quickMoveStack");
        assertNoDelivery(h, player, menu, name, matrix, "direct quickMoveStack");
        result.setItem(0, ItemStack.EMPTY);
        result.setRecipeUsed(null);
    }

    private static void assertUnauthorizedAutofill(GameTestHelper h, ServerPlayer player, CraftingMenu menu,
                                                    String name, List<ItemStack> materials) {
        RecipeHolder<?> holder = recipe(h, name);
        player.awardRecipes(List.of(holder));
        h.assertTrue(player.getRecipeBook().contains(holder) && !IslandDiscovery.knowsRuinCraft(player, name),
                "Fixture requires the vanilla book entry with no ruin discovery rights");
        var inventory = player.getInventory();
        for (int i = 0; i < materials.size(); i++) {
            inventory.setItem(i + 9, materials.get(i).copy());
        }
        var before = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            before.add(inventory.getItem(i).copy());
        }
        for (boolean fillAll : new boolean[]{false, true}) {
            menu.handlePlacement(fillAll, holder, player);
            assertStacks(h, before, inventory::getItem, name + " recipe book autofill " + fillAll);
            assertStacks(h, Collections.nCopies(10, ItemStack.EMPTY), i -> menu.getSlot(i).getItem(),
                    name + " workbench after unauthorized autofill " + fillAll);
        }
        for (int i = 0; i < materials.size(); i++) {
            inventory.setItem(i + 9, ItemStack.EMPTY);
        }
    }

    private static void assertNoDelivery(GameTestHelper h, ServerPlayer player, CraftingMenu menu, String name,
                                          List<ItemStack> matrix, String action) {
        h.assertTrue(menu.getCarried().isEmpty() && player.getInventory().isEmpty(),
                name + " delivered a cursor or inventory stack on " + action);
        assertStacks(h, matrix, i -> menu.getSlot(i + 1).getItem(), name + " after " + action);
        assertNoDroppedResult(h, TABLE, name);
    }

    private static void assertRejectedBoot(GameTestHelper h, Ingredient ingredient, ItemStack stack, String reason) {
        ItemStack before = stack.copy();
        h.assertTrue(!ItemStack.isSameItemSameComponents(new ItemStack(Items.LEATHER_BOOTS), stack),
                "Boot fixture must have a real component change: " + reason);
        h.assertTrue(!ingredient.test(stack), "Modified leather boots accepted: " + reason);
        h.assertTrue(ItemStack.matches(before, stack), "Ingredient check changed the boots: " + reason);
    }

    private static void checkCrafter(GameTestHelper h, String name, List<ItemStack> matrix) {
        recipe(h, name);
        BlockPos receiver = CRAFTER.north();
        BlockPos power = CRAFTER.south();
        h.setBlock(receiver, Blocks.BARREL);
        h.setBlock(CRAFTER, Blocks.CRAFTER);
        CrafterBlockEntity crafter = h.getBlockEntity(CRAFTER);
        Container barrel = h.getBlockEntity(receiver);
        for (int i = 0; i < matrix.size(); i++) {
            crafter.setItem(i, matrix.get(i).copy());
        }

        h.pulseRedstone(power, 7);
        h.assertTrue(h.getBlockState(CRAFTER).getValue(CrafterBlock.TRIGGERED), "Crafter did not receive the rising edge");
        h.runAfterDelay(9, () -> {
            assertStacks(h, matrix, crafter::getItem, "Crafter inputs for " + name);
            h.assertTrue(barrel.isEmpty(), "Crafter sent a result or remainder for " + name);
            assertNoDroppedResult(h, CRAFTER, name);

            // The same block and receiver must process an ordinary recipe after the denied attempt.
            crafter.clearContent();
            crafter.setItem(0, new ItemStack(Items.OAK_PLANKS));
            h.pulseRedstone(power, 7);
            h.runAfterDelay(9, () -> {
                h.assertTrue(crafter.isEmpty() && barrel.getItem(0).is(Items.OAK_BUTTON)
                                && barrel.getItem(0).getCount() == 1,
                        "Crafter control did not consume one plank and deliver one button");
                h.succeed();
            });
        });
    }

    private static void assertNoDroppedResult(GameTestHelper h, BlockPos pos, String name) {
        var drops = h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(h.absolutePos(pos)).inflate(3),
                entity -> entity.getItem().is(RuinTools.get(name)));
        h.assertTrue(drops.isEmpty(), name + " appeared as a dropped result");
    }

    private static void assertStacks(GameTestHelper h, List<ItemStack> expected, IntFunction<ItemStack> actual,
                                     String context) {
        for (int i = 0; i < expected.size(); i++) {
            h.assertTrue(ItemStack.matches(expected.get(i), actual.apply(i)), context + " changed slot " + i);
        }
    }

    private static CraftingMenu openWorkbench(GameTestHelper h, ServerPlayer player) {
        h.setBlock(TABLE, Blocks.CRAFTING_TABLE);
        player.moveTo(Vec3.atBottomCenterOf(h.absolutePos(TABLE.south())));
        h.useBlock(TABLE, player);
        h.assertTrue(player.containerMenu instanceof CraftingMenu && player.containerMenu.stillValid(player),
                "The vanilla crafting table must open a valid 3x3 workbench for the fixture");
        return (CraftingMenu) player.containerMenu;
    }

    private static void fillWorkbench(CraftingMenu menu, List<ItemStack> matrix) {
        for (int i = 0; i < matrix.size(); i++) {
            menu.getSlot(i + 1).set(matrix.get(i).copy());
        }
    }

    private static ServerPlayer unqualifiedPlayer(GameTestHelper h) {
        var level = h.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "RuinCraftQA"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        player.connection = new ServerGamePacketListenerImpl(
                level.getServer(), new Connection(PacketFlow.SERVERBOUND), player, cookie) {
            @Override
            public void send(Packet<?> packet) {}

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        return player;
    }

    private static List<ItemStack> chiselGrid(int count) {
        var fitting = DemonSupplies.get("ochre_fitting");
        var planks = DemonBlocks.get("stonebark_planks");
        return List.of(new ItemStack(fitting, count), new ItemStack(DemonSupplies.get("carved_fragment"), count),
                new ItemStack(fitting, count), ItemStack.EMPTY, new ItemStack(planks, count), ItemStack.EMPTY,
                ItemStack.EMPTY, new ItemStack(planks, count), ItemStack.EMPTY);
    }

    private static List<ItemStack> bootsGrid(ItemStack boot, int topRow) {
        var grid = new ArrayList<>(Collections.nCopies(9, ItemStack.EMPTY));
        var fitting = DemonSupplies.get("ochre_fitting");
        int offset = topRow * 3;
        grid.set(offset, new ItemStack(fitting));
        grid.set(offset + 1, new ItemStack(DemonSupplies.get("travel_knot")));
        grid.set(offset + 2, new ItemStack(fitting));
        grid.set(offset + 4, boot);
        return grid;
    }

    private static RecipeHolder<?> recipe(GameTestHelper h, String name) {
        var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, name);
        return h.getLevel().getRecipeManager().byKey(id)
                .orElseThrow(() -> new IllegalStateException("Missing personal recipe " + id));
    }

    private static CraftingRecipe craftingRecipe(GameTestHelper h, String name) {
        var recipe = recipe(h, name).value();
        h.assertTrue(recipe instanceof CraftingRecipe, name + " must be a crafting recipe");
        return (CraftingRecipe) recipe;
    }

    private RuinWorkbenchGameTests() {}
}
