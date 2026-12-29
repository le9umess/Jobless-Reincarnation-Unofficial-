package dev.joblessreincarnation.worldgen.demon.supply;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonSuppliesGameTests {
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    private static final InteractionHand OFF = InteractionHand.OFF_HAND;
    private static final String FULL = "packed_rations", EMPTY = "ration_box";
    private static final List<String> ORDER = List.of(
            "coarse_salt", "travel_knot", "ochre_iron_ingot", "ochre_fitting", "spiral_fragment", "carved_fragment",
            "afterglow_flake", "salt_dried_meat", "asuran_travel_bread", EMPTY, FULL, "longburn_bundle",
            "treant_dry_wood", "treant_wet_wood", "salt_gray_feather", "beetle_molt", "lightmoth_dust", "tortoise_scute",
            "coyote_pelt", "acid_wolf_fang", "raw_tortoise_meat", "cooked_tortoise_meat", "raw_coyote_meat", "cooked_coyote_meat");

    /** No real login. Use the same hand swap and food completion hooks as a server player. */
    private static final class Traveler extends FakePlayer {
        Traveler(GameTestHelper h, boolean creative) {
            super(h.getLevel(), new GameProfile(UUID.randomUUID(), "RationTest"));
            setPos(h.absolutePos(net.minecraft.core.BlockPos.ZERO).getBottomCenter());
            getAbilities().instabuild = creative;
            getAbilities().invulnerable = creative;
            getFoodData().setFoodLevel(3);
            getFoodData().setSaturation(0);
            setData(ModAttachments.MANA, new ManaData(13, 100, 0, 0));
        }

        void start(GameTestHelper h, InteractionHand hand) {
            var stack = getItemInHand(hand);
            h.assertTrue(stack.use(level(), this, hand).getResult().consumesAction() && isUsingItem(),
                    "Food must start in the selected hand");
            h.assertValueEqual(getUseItemRemainingTicks(), 32, "Native eating time");
        }

        void chew(int ticks) {
            for (int i = 0; i < ticks && isUsingItem(); i++) updateUsingItem(getUseItem());
        }

        void eatServing(GameTestHelper h, InteractionHand hand) {
            start(h, hand);
            chew(32);
            h.assertFalse(isUsingItem(), "Each completed bite releases the active hand");
            h.assertValueEqual(getData(ModAttachments.MANA).mana(), 13, "No mana from provisions");
        }
    }

    private static ItemStack stack(String id) {
        return DemonSupplies.get(id).getDefaultInstance();
    }

    private static void lore(GameTestHelper h, ItemStack stack, String id) {
        var lines = stack.get(DataComponents.LORE);
        h.assertTrue(lines != null && lines.lines().size() == 1
                && lines.lines().getFirst().getContents() instanceof TranslatableContents t
                && t.getKey().equals("tooltip." + JoblessReincarnation.MOD_ID + "." + id), "Localized lore for " + id);
        var style = lines.styledLines().getFirst().getStyle();
        h.assertTrue(style.getColor() != null && style.getColor().getValue() == ChatFormatting.GRAY.getColor()
                && !style.isItalic(), "No fallback purple italics on supply lore: " + id);
    }

    @GameTest(template = "empty")
    public static void explicitFalseDoesNotConsumeTheFirstServing(GameTestHelper h) {
        var p = new Traveler(h, false);
        var stack = new ItemStack(DemonSupplies.get(FULL));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(
                JoblessReincarnation.MOD_ID + ":ration_opened", false));
        p.setItemInHand(MAIN, stack);
        h.assertTrue(!stack.isBarVisible() && stack.getBarWidth() == 13, "False still means two portions");
        p.eatServing(h, MAIN);
        h.assertTrue(p.getMainHandItem().is(DemonSupplies.get(FULL)) && p.getMainHandItem().isBarVisible(),
                "The first portion of a tagged full box still leaves the second");
        lore(h, p.getMainHandItem(), FULL + ".remaining");
        p.eatServing(h, MAIN);
        h.assertTrue(p.getMainHandItem().is(DemonSupplies.get(EMPTY)), "Only the second meal returns the shell");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void suppliesRegisterOnceInTableOrderWithOrdinaryLocalizedLore(GameTestHelper h) {
        var shown = new ArrayList<ItemStack>();
        DemonSupplies.display((item, visibility) -> shown.add(item));
        var expected = ORDER.stream().filter(id -> !id.equals("lightmoth_dust")).toList();
        h.assertValueEqual(shown.stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getPath()).toList(),
                expected, "Creatively listed supplies keep their order with lightmoth dust hidden");
        h.assertTrue(shown.stream().allMatch(s -> s.getCount() == 1), "One item per creative entry");
        for (String id : ORDER) {
            var s = stack(id);
            h.assertTrue(s.getCount() == 1 && s.is(DemonSupplies.get(id))
                    && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(JoblessReincarnation.MOD_ID + ":" + id),
                    "One distinct registered default stack for " + id);
            lore(h, s, id);
            h.assertValueEqual(s.getMaxStackSize(), id.equals(FULL) ? 1 : 64, "Stack limit for " + id);
            h.assertTrue(!s.isDamageableItem() && s.getCraftingRemainingItem().isEmpty(),
                    "Supplies cannot be repaired or refund a crafting ingredient");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void selectedFieldBlockItemsHaveOneLocalizedHint(GameTestHelper h) {
        for (String id : List.of("camp_stone_hearth", "carved_bone_signpost", "windbent_sapling",
                "stonebark_sapling", "drying_rack")) {
            var block = DemonBlocks.get(id);
            var stack = new ItemStack(block);
            h.assertTrue(stack.getItem() instanceof BlockItem item && item.getBlock() == block,
                    "Same placeable block item for " + id);
            lore(h, stack, id);
        }
        var boards = new ItemStack(DemonBlocks.get("stonebark_planks")).get(DataComponents.LORE);
        h.assertTrue(boards == null || boards.lines().isEmpty(), "Ordinary planks have no field hint");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void dryWoodAndBundlesAreFuelsButWetWoodAndFoodAreNot(GameTestHelper h) {
        for (String id : ORDER) {
            int expected = switch (id) {
                case "longburn_bundle" -> 1600;
                case "treant_dry_wood" -> 300;
                default -> 0;
            };
            var s = stack(id);
            h.assertValueEqual(s.getBurnTime(null), expected, "Generic fuel query for " + id);
            h.assertValueEqual(s.getBurnTime(RecipeType.SMELTING), expected, "Furnace fuel for " + id);
            h.assertValueEqual(s.getBurnTime(RecipeType.SMOKING), expected, "Smoker fuel for " + id);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void foodValuesAndStackConsumptionUseNativeHungerOnly(GameTestHelper h) {
        record Food(String id, int hunger, float saturation) {}
        var foods = List.of(new Food("raw_tortoise_meat", 3, 1.8F), new Food("cooked_tortoise_meat", 8, 12.8F),
                new Food("raw_coyote_meat", 2, 1.2F), new Food("cooked_coyote_meat", 6, 7.2F),
                new Food("salt_dried_meat", 7, 11.2F), new Food("asuran_travel_bread", 6, 8.4F),
                new Food(FULL, 7, 11.2F));
        var p = new Traveler(h, false);
        for (String id : ORDER) {
            var s = stack(id);
            var spec = foods.stream().filter(f -> f.id().equals(id)).findFirst();
            var food = s.getFoodProperties(p);
            if (spec.isEmpty()) {
                h.assertTrue(food == null, "Material must not be edible: " + id);
                continue;
            }
            var f = spec.orElseThrow();
            h.assertTrue(food != null && !food.canAlwaysEat() && food.effects().isEmpty() && food.usingConvertsTo().isEmpty()
                    && food.nutrition() == f.hunger() && Math.abs(food.saturation() - f.saturation()) < .001F,
                    "Food definition: " + id);
            if (id.equals(FULL)) continue;
            p.getFoodData().setFoodLevel(10);
            p.getFoodData().setSaturation(0);
            p.setItemInHand(MAIN, s.copyWithCount(3));
            p.eatServing(h, MAIN);
            h.assertValueEqual(p.getFoodData().getFoodLevel(), 10 + f.hunger(), id);
            h.assertTrue(Math.abs(p.getFoodData().getSaturationLevel() - f.saturation()) < .001F, "Saturation: " + id);
            h.assertTrue(p.getMainHandItem().getCount() == 2 && p.getMainHandItem().is(s.getItem()), "Consume exactly one: " + id);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fullInventoryOffhandReturnsOneBoxOnlyAfterSecondServing(GameTestHelper h) {
        var p = new Traveler(h, false);
        for (int i = 0; i < 36; i++) p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        p.setItemInHand(OFF, stack(FULL));
        h.assertValueEqual(p.getInventory().getFreeSlot(), -1, "Full pack");
        p.eatServing(h, OFF);
        var second = p.getOffhandItem();
        h.assertTrue(second.is(DemonSupplies.get(FULL)) && second.getCount() == 1 && second.isBarVisible()
                && second.getBarWidth() == 7, "First meal stays in the offhand with one ration left");
        lore(h, second, FULL + ".remaining");
        h.assertValueEqual(p.getInventory().countItem(DemonSupplies.get(EMPTY)), 0, "No early box");
        h.assertValueEqual(p.getFoodData().getFoodLevel(), 10, "One portion");
        p.eatServing(h, OFF);
        h.assertTrue(ItemStack.matches(p.getOffhandItem(), stack(EMPTY)), "Exactly one clean box in the same hand");
        h.assertValueEqual(p.getInventory().countItem(DemonSupplies.get(EMPTY)), 1, "No extra box elsewhere");
        h.assertValueEqual(p.getFoodData().getFoodLevel(), 17, "Two portions");
        h.assertTrue(!p.getOffhandItem().use(p.level(), p, OFF).getResult().consumesAction() && !p.isUsingItem(),
                "The returned box cannot be eaten");
        h.assertTrue(second.isEmpty(), "The consumed reference cannot pay twice");
        for (int i = 0; i < 36; i++) {
            var item = p.getInventory().getItem(i);
            h.assertTrue(item.is(Items.STONE) && item.getCount() == 64, "Original inventory preserved at " + i);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void interruptedUseFullHungerAndOversizedStacksCannotOpenTheBox(GameTestHelper h) {
        var p = new Traveler(h, false);
        var full = stack(FULL);
        p.setItemInHand(MAIN, full);
        p.start(h, MAIN);
        p.chew(31);
        p.stopUsingItem();
        h.assertTrue(ItemStack.matches(p.getMainHandItem(), stack(FULL)) && !full.isBarVisible(),
                "Cancelling before the last tick leaves the sealed box intact");
        h.assertValueEqual(p.getFoodData().getFoodLevel(), 3, "No food before completion");
        p.getFoodData().setFoodLevel(20);
        h.assertFalse(full.use(p.level(), p, MAIN).getResult().consumesAction() || p.isUsingItem(), "Cannot start when full");
        p.getFoodData().setFoodLevel(3);
        var oversized = full.copyWithCount(2);
        p.setItemInHand(MAIN, oversized);
        h.assertFalse(oversized.use(p.level(), p, MAIN).getResult().consumesAction(), "Reject stacked meal boxes");
        h.assertTrue(oversized.finishUsingItem(p.level(), p) == oversized && oversized.getCount() == 2
                && !oversized.isBarVisible() && p.getFoodData().getFoodLevel() == 3,
                "Even a direct finish cannot duplicate a meal or empty box");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void remainingServingSurvivesSaveNetworkAndTransferBetweenPlayers(GameTestHelper h) {
        var a = new Traveler(h, false);
        var b = new Traveler(h, false);
        var full = stack(FULL);
        full.set(DataComponents.CUSTOM_NAME, Component.literal("Camp lunch"));
        a.setItemInHand(MAIN, full);
        b.setItemInHand(MAIN, stack(FULL));
        a.eatServing(h, MAIN);
        var half = a.getMainHandItem();
        h.assertTrue(half.isBarVisible() && !b.getMainHandItem().isBarVisible() && !stack(FULL).isBarVisible(),
                "Opening a ration does not change another player's box or the item default");
        var lookup = h.getLevel().registryAccess();
        var restored = ItemStack.parse(lookup, half.save(lookup)).orElseThrow();
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), lookup, ConnectionType.NEOFORGE);
        ItemStack received;
        try {
            ItemStack.STREAM_CODEC.encode(buf, restored);
            received = ItemStack.STREAM_CODEC.decode(buf);
            h.assertValueEqual(buf.readableBytes(), 0, "Single full item packet");
        } finally {
            buf.release();
        }
        h.assertTrue(ItemStack.matches(received, half) && received.isBarVisible()
                && received.getHoverName().getString().equals("Camp lunch"), "Saved and transmitted meal preserves state");
        a.setItemInHand(MAIN, ItemStack.EMPTY);
        b.setItemInHand(OFF, received);
        b.eatServing(h, OFF);
        h.assertTrue(ItemStack.matches(b.getOffhandItem(), stack(EMPTY)) && !b.getMainHandItem().isBarVisible(),
                "Transferred meal returns the box to its final consumer only");
        h.assertTrue(a.getInventory().countItem(DemonSupplies.get(EMPTY)) == 0
                && b.getInventory().countItem(DemonSupplies.get(EMPTY)) == 1, "No extra payout to the first player");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void creativeConsumptionNeverMintsEmptyBoxesOrResetsAUsedBox(GameTestHelper h) {
        var creative = new Traveler(h, true);
        creative.setItemInHand(MAIN, stack(FULL));
        creative.eatServing(h, MAIN);
        h.assertTrue(ItemStack.matches(creative.getMainHandItem(), stack(FULL)), "Creative retains a full stack unchanged");
        var survival = new Traveler(h, false);
        survival.setItemInHand(MAIN, stack(FULL));
        survival.eatServing(h, MAIN);
        var opened = survival.getMainHandItem();
        survival.setItemInHand(MAIN, ItemStack.EMPTY);
        creative.setItemInHand(OFF, opened);
        creative.eatServing(h, OFF);
        h.assertTrue(ItemStack.matches(creative.getOffhandItem(), opened) && opened.isBarVisible(),
                "Creative retains the partially eaten box unchanged");
        h.assertValueEqual(creative.getInventory().countItem(DemonSupplies.get(EMPTY)), 0, "No return from creative use");
        h.succeed();
    }

    private DemonSuppliesGameTests() {}
}
