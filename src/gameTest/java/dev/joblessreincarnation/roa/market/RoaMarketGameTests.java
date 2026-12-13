package dev.joblessreincarnation.roa.market;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.market.RoaCoins.Result;
import dev.joblessreincarnation.roa.market.RoaMarket.Product;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaMarketGameTests {
    // Epic Fight expects a ServerPlayer when it attaches capabilities on the logical server.
    private static Inventory inventory(GameTestHelper h, boolean creative) {
        var buyer = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "RoaBuyer"));
        buyer.getAbilities().instabuild = creative;
        h.assertTrue(buyer.hasInfiniteMaterials() == creative, "Use the requested inventory insertion rules");
        return buyer.getInventory();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void residentLinesCoverRealRosterAndOnlyGuardChanges(GameTestHelper h) throws Exception {
        var resource = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa/v1/residents.json");
        try (var reader = h.getLevel().getServer().getResourceManager().openAsReader(resource)) {
            var lines = new HashSet<String>();
            boolean seller = false, guard = false;
            for (var element : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("slots")) {
                var slot = element.getAsJsonObject();
                String name = slot.get("slot").getAsString();
                String full = slot.get("tile").getAsString() + "/" + name;
                String before = RoaMarket.dialogueKey(full, false);
                h.assertTrue(lines.add(before) && before.equals("dialogue.jobless_reincarnation.roa." + name),
                        "One resident line per real slot: " + full);
                h.assertValueEqual(RoaMarket.dialogueKey(full, true),
                        name.equals("mansion_01") ? before + ".tutor" : before, "Personal tutor branch");
                if (RoaMarket.BOOKSELLER.equals(full)) {
                    var feet = slot.getAsJsonArray("feet");
                    seller = slot.get("role").getAsString().equals("man")
                            && feet.get(0).getAsInt() == 137 && feet.get(2).getAsInt() == 68;
                }
                if (RoaMarket.GATEKEEPER.equals(full)) guard = name.equals("mansion_01");
            }
            h.assertTrue(lines.size() == 22 && seller && guard, "Seller at the bookshop and guard at the manor");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void threeNativeLocalizedBooksRoundTripAfterPayment(GameTestHelper h) {
        var inv = inventory(h, false);
        inv.setItem(0, new ItemStack(ModContent.ASURA_SILVER_COIN.get()));
        var registries = h.getLevel().registryAccess();
        for (var product : List.of(Product.ARITHMETIC, Product.PRIMER, Product.TRAVEL)) {
            h.assertValueEqual(RoaCoins.exchange(inv, product.copper, product.stack(), true), Result.PAID, "Purchase");
            String key = "book.jobless_reincarnation.roa." + product.id + ".";
            var book = inv.items.stream().filter(stack -> stack.is(Items.WRITTEN_BOOK)
                    && translates(stack.getHoverName(), key + "title")).findFirst().orElseThrow();
            var restored = ItemStack.parse(registries, book.save(registries)).orElseThrow();
            var content = restored.get(DataComponents.WRITTEN_BOOK_CONTENT);
            h.assertTrue(content != null && content.resolved() && content.pages().size() == 3
                    && translates(restored.getHoverName(), key + "title"), "Signed, static, localized after reload");
            for (int i = 0; i < content.pages().size(); i++) {
                h.assertTrue(translates(content.pages().get(i).raw(), key + (i + 1)), "Distinct page " + i);
            }
        }
        h.assertTrue(inv.countItem(Items.WRITTEN_BOOK) == 3 && balance(inv) == 40 && Product.values().length == 5,
                "Three open-shelf books plus two supplies, no locked dictionary");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void quoteAndFailedChangeNeverTakeCoinsEvenInCreative(GameTestHelper h) {
        var inv = inventory(h, true);
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        var silver = new ItemStack(ModContent.ASURA_SILVER_COIN.get());
        inv.setItem(0, silver);
        int unchanged = inv.getTimesChanged();
        h.assertValueEqual(RoaCoins.exchange(inv, 2, ItemStack.EMPTY, false), Result.FULL, "No room for 9 large and 8 small");
        h.assertValueEqual(RoaCoins.exchange(inv, 2, Product.INK.stack(), true), Result.FULL, "No change lost");
        h.assertTrue(inv.getItem(0) == silver && inv.getTimesChanged() == unchanged && balance(inv) == 100,
                "A failed sale does not touch any live stack or inventory version");
        inv.setItem(1, ItemStack.EMPTY);
        h.assertValueEqual(RoaCoins.exchange(inv, 2, Product.INK.stack(), true), Result.FULL, "Change fits, goods do not");
        h.assertValueEqual(RoaCoins.exchange(inv, 2, ItemStack.EMPTY, false), Result.PAID, "Fare is affordable");
        h.assertTrue(inv.getItem(0) == silver && inv.getItem(1).isEmpty() && balance(inv) == 100, "Quote never charges");
        h.assertValueEqual(RoaCoins.exchange(inv, 2, ItemStack.EMPTY, true), Result.PAID, "Fare");
        h.assertTrue(balance(inv) == 98 && inv.countItem(ModContent.ASURA_LARGE_COPPER_COIN.get()) == 9
                && inv.countItem(ModContent.ASURA_COPPER_COIN.get()) == 8, "One fare, both types of change");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void exactTenderCanMakeRoomAndStackAcrossSlots(GameTestHelper h) {
        var inv = inventory(h, false);
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        inv.setItem(0, new ItemStack(ModContent.ASURA_COPPER_COIN.get(), 40));
        inv.setItem(8, new ItemStack(ModContent.ASURA_COPPER_COIN.get(), 2));
        inv.setItem(9, new ItemStack(Items.PAPER, 62));
        h.assertValueEqual(RoaCoins.exchange(inv, 2, Product.PAPER.stack(), true), Result.PAID, "Small stack frees slot");
        h.assertTrue(inv.getItem(0).getCount() == 40 && inv.getItem(9).getCount() == 64
                && inv.getItem(8).is(Items.PAPER) && inv.getItem(8).getCount() == 2, "Exactly four paper added");
        h.assertValueEqual(RoaCoins.exchange(inv, 2, Product.PAPER.stack(), true), Result.PAID, "Repeat purchase");
        h.assertTrue(balance(inv) == 38 && inv.countItem(Items.PAPER) == 70, "Second sale adds four more, charges two more");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void alternateTenderCanFreeTheLastSlotWithoutDoubleCharging(GameTestHelper h) {
        var inv = inventory(h, false);
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        inv.setItem(1, new ItemStack(ModContent.ASURA_COPPER_COIN.get(), 40));
        inv.setItem(5, new ItemStack(ModContent.ASURA_LARGE_COPPER_COIN.get(), 2));
        var book = Product.ARITHMETIC.stack();
        h.assertValueEqual(RoaCoins.exchange(inv, 20, book, false), Result.PAID, "Second tender can fit");
        h.assertTrue(balance(inv) == 60 && inv.countItem(Items.WRITTEN_BOOK) == 0, "Retry during quote is read-only");
        h.assertValueEqual(RoaCoins.exchange(inv, 20, book, true), Result.PAID, "Use exact large copper stack");
        h.assertTrue(balance(inv) == 40 && inv.getItem(1).getCount() == 40 && ItemStack.matches(inv.getItem(5), book),
                "Only the successful plan is committed, without editing the caller's product");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMarket")
    public static void poorCounterfeitAndOtherPlayerCannotFundPurchase(GameTestHelper h) {
        var buyer = inventory(h, false);
        var peer = inventory(h, false);
        peer.setItem(0, new ItemStack(ModContent.ASURA_SILVER_COIN.get()));
        var named = new ItemStack(ModContent.ASURA_SILVER_COIN.get());
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Souvenir"));
        buyer.setItem(0, named);
        buyer.setItem(1, new ItemStack(ModContent.ASURA_COPPER_COIN.get(), 1));
        buyer.setItem(Inventory.SLOT_OFFHAND, new ItemStack(ModContent.ASURA_LARGE_COPPER_COIN.get()));
        h.assertValueEqual(RoaCoins.exchange(buyer, 2, Product.INK.stack(), true), Result.POOR, "Loose copper is insufficient");
        h.assertValueEqual(RoaCoins.exchange(buyer, -1, Product.INK.stack(), true), Result.INVALID, "Negative prices are rejected");
        h.assertValueEqual(RoaCoins.exchange(buyer, 0, Product.INK.stack(), true), Result.INVALID, "Zero prices are rejected");
        h.assertTrue(buyer.getItem(0) == named && buyer.getItem(1).getCount() == 1 && buyer.countItem(Items.INK_SAC) == 0
                && buyer.getItem(Inventory.SLOT_OFFHAND).getCount() == 1 && balance(peer) == 100, "No side effects");
        h.succeed();
    }

    private static boolean translates(Component c, String key) {
        return c.getContents() instanceof TranslatableContents translatable && key.equals(translatable.getKey());
    }

    private static int balance(Inventory inv) {
        return inv.countItem(ModContent.ASURA_COPPER_COIN.get()) + inv.countItem(ModContent.ASURA_LARGE_COPPER_COIN.get()) * 10
                + inv.countItem(ModContent.ASURA_SILVER_COIN.get()) * 100;
    }
}
