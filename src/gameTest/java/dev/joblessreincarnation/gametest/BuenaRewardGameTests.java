package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.training.SwordTrainingProgress;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.WrittenBookItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.item.CapabilityItem;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuenaRewardGameTests {
    private record Range(int min, int max) {
        boolean includes(int n) { return n >= min && n <= max; }
    }

    private static ResourceKey<LootTable> key(String path) {
        return ResourceKey.create(Registries.LOOT_TABLE, ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "chests/" + path));
    }

    @GameTest(template="empty")
    public static void villageChestTiersRollOnlyApprovedPools(GameTestHelper h) {
        Item copper = ModContent.ASURA_COPPER_COIN.get(), large = ModContent.ASURA_LARGE_COPPER_COIN.get(), silver = ModContent.ASURA_SILVER_COIN.get();
        var local = Set.of(ModContent.DRIED_VATIRUS_BUNDLE.get(), ModContent.ASURAN_FLOUR_SACK.get(), ModContent.PLAIN_LINEN_HANDKERCHIEF.get());
        var dailies = List.of(
                Map.of(Items.BREAD, new Range(1,2), Items.WHEAT_SEEDS, new Range(2,4), Items.PAPER, new Range(1,3), Items.STRING, new Range(1,3), Items.WHITE_WOOL, new Range(1,1)),
                Map.of(Items.BAKED_POTATO, new Range(2,3), Items.CANDLE, new Range(1,2), Items.BOOK, new Range(1,1), Items.WHITE_CARPET, new Range(1,3)),
                Map.of(Items.ARROW, new Range(4,8), Items.COOKED_CHICKEN, new Range(1,2), Items.LEATHER, new Range(1,2), Items.TORCH, new Range(3,6)));
        var params = new LootParams.Builder(h.getLevel()).withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(BlockPos.ZERO))).create(LootContextParamSets.CHEST);
        for (int tier = 1; tier <= 3; tier++) {
            var table = h.getLevel().getServer().reloadableRegistries().getLootTable(key("buena_village/t" + tier));
            Map<Item,Range> daily = dailies.get(tier-1);
            Set<Item> seen = new HashSet<>();
            int localDraws = 0, silverDraws = 0;
            for (long seed = 1; seed <= 256; seed++) {
                int coins = 0, supplies = 0, souvenirs = 0;
                for (ItemStack stack : table.getRandomItems(params, seed)) {
                    Item item = stack.getItem();
                    seen.add(item);
                    if (daily.containsKey(item)) {
                        supplies++;
                        h.assertTrue(daily.get(item).includes(stack.getCount()), "Daily amount for " + item);
                    } else if (local.contains(item)) {
                        souvenirs++;
                        h.assertValueEqual(stack.getCount(), 1, "One souvenir");
                    } else {
                        coins++;
                        boolean valid = switch (tier) {
                            case 1 -> item == copper && new Range(2,4).includes(stack.getCount());
                            case 2 -> item == large && new Range(1,2).includes(stack.getCount());
                            default -> item == large && new Range(1,2).includes(stack.getCount()) || item == silver && stack.getCount() == 1;
                        };
                        h.assertTrue(valid, "Unexpected item/count for tier " + tier + ": " + stack);
                        if (item == silver) silverDraws++;
                    }
                }
                h.assertTrue(coins == 1 && supplies == 1 && souvenirs <= 1, "Exactly one coin and supply draw, at most one souvenir");
                localDraws += souvenirs;
            }
            int expected = switch (tier) { case 1 -> 64; case 2 -> 128; default -> 256; };
            h.assertTrue((tier == 3 ? localDraws == expected : Math.abs(localDraws - expected) < 32)
                    && (tier == 3 ? Math.abs(silverDraws - 64) < 32 : silverDraws == 0)
                    && seen.containsAll(local) && seen.containsAll(daily.keySet()), "Tier " + tier + ": local=" + localDraws + ", silver=" + silverDraws);
        }
        h.succeed();
    }

    private static boolean translates(Component component, String key) {
        return component.getContents() instanceof TranslatableContents text && key.equals(text.getKey());
    }

    @GameTest(template="empty")
    public static void twoHomeChestsAreSharedAndTheLectureSurvivesFirstReading(GameTestHelper h) {
        try (var fixture = new SwordLessonGameTests.Fixture(h)) {
            var first = fixture.actor();
            var second = fixture.actor();
            for (String table : List.of("birthday","household","village")) {
                var rel = new BlockPos(2,2,2);
                fixture.block(rel, Blocks.AIR.defaultBlockState());
                fixture.block(rel, Blocks.CHEST.defaultBlockState());
                var chest = (ChestBlockEntity)h.getLevel().getBlockEntity(h.absolutePos(rel));
                chest.setLootTable(key(table.equals("village") ? "buena_village/t1" : "greyrat_home/" + table), 42);
                chest.unpackLootTable(first);
                Map<Item,Integer> found = new HashMap<>();
                for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                    ItemStack stack = chest.removeItemNoUpdate(slot);
                    if (stack.isEmpty()) continue;
                    found.merge(stack.getItem(), stack.getCount(), Integer::sum);
                    if (stack.is(Items.WRITTEN_BOOK)) {
                        String prefix = "book.jobless_reincarnation.roxy_lecture.";
                        var original = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
                        h.assertTrue(original != null && !original.resolved() && original.pages().size() == 5 && translates(stack.getHoverName(), prefix + "title"), "Native five-page signed book and localized item name");
                        WrittenBookItem.resolveBookComponents(stack, first.createCommandSourceStack(), first);
                        ItemStack copy = ItemStack.parseOptional(h.getLevel().registryAccess(), (net.minecraft.nbt.CompoundTag)stack.save(h.getLevel().registryAccess()));
                        WrittenBookItem.resolveBookComponents(copy, second.createCommandSourceStack(), second);
                        var read = copy.get(DataComponents.WRITTEN_BOOK_CONTENT);
                        h.assertTrue(read.resolved() && read.pages().size() == 5, "First reader resolved the shared book");
                        for (int i = 0; i < 5; i++) h.assertTrue(translates(read.pages().get(i).raw(), prefix + "page" + (i+1)), "Second reader retains page translation " + (i+1));
                    }
                }
                if (table.equals("birthday")) h.assertValueEqual(found, Map.of(ModContent.PAULS_GIFT_SWORD.get(),1, ModContent.PRACTICE_WOODEN_SWORD.get(),1, ModContent.TRAINING_STAFF.get(),1, ModContent.SCORCHED_PRACTICE_BOARD.get(),1), "Four birthday items");
                if (table.equals("household")) h.assertValueEqual(found, Map.of(Items.WRITTEN_BOOK,1, ModContent.GREYRAT_MAP_SCROLL.get(),1), "Map and lecture");
                if (table.equals("village")) h.assertTrue(found.containsKey(ModContent.ASURA_COPPER_COIN.get()), "A sealed dev2/dev3 tier ID resolves on its first access");
                chest.setItem(0, new ItemStack(Items.FLINT, 7));
                var saved = chest.saveWithFullMetadata(h.getLevel().registryAccess());
                h.assertTrue(!saved.contains("LootTable"), "First access consumed loot table");
                var restored = new ChestBlockEntity(chest.getBlockPos(), chest.getBlockState());
                restored.setLevel(h.getLevel());
                restored.loadWithComponents(saved, h.getLevel().registryAccess());
                restored.unpackLootTable(second);
                h.assertTrue(restored.getItem(0).is(Items.FLINT) && restored.getItem(0).getCount() == 7 && restored.countItem(Items.FLINT) == 7, "Second visitor keeps the player's stored stack");
                for (int i=1; i<restored.getContainerSize(); i++) h.assertTrue(restored.getItem(i).isEmpty(), "Removed rewards stay removed");
            }
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void giftSwordMatchesIronWithoutStartingTheWoodenSwordLesson(GameTestHelper h) {
        var sword = ModContent.PAULS_GIFT_SWORD.get().getDefaultInstance();
        var iron = Items.IRON_SWORD.getDefaultInstance();
        var cap = EpicFightCapabilities.getItemStackCapability(sword);
        var ironCap = EpicFightCapabilities.getItemStackCapability(iron);
        h.assertTrue(cap.isWeaponCategory(CapabilityItem.WeaponCategories.SWORD) && cap.getWeaponCategory() == ironCap.getWeaponCategory(), "Loaded Epic Fight sword category");
        h.assertTrue(sword.is(ItemTags.SWORDS) && sword.getMaxDamage() == iron.getMaxDamage() && sword.get(DataComponents.ATTRIBUTE_MODIFIERS).equals(iron.get(DataComponents.ATTRIBUTE_MODIFIERS)), "Vanilla iron sword damage, speed, durability and sword tag");
        try (var f = new SwordLessonGameTests.Fixture(h)) {
            var actor = f.actor();
            var paul = f.paul(new Vec3(5.5, 2, 1));
            actor.setItemInHand(InteractionHand.MAIN_HAND, sword);
            actor.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(paul, false, InteractionHand.MAIN_HAND));
            h.assertTrue(!actor.talks.isEmpty() && actor.getData(ModAttachments.SWORD_TRAINING).phase() == SwordTrainingProgress.Phase.NOT_STARTED, "Gift sword leaves the lesson unstarted");
            var pupil = f.actor();
            pupil.sword();
            pupil.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(paul, false, InteractionHand.MAIN_HAND));
            h.assertTrue(pupil.getData(ModAttachments.SWORD_TRAINING).phase() == SwordTrainingProgress.Phase.PRACTICING, "Same Paul, new pupil holding the practice sword starts the real lesson");
        }
        h.succeed();
    }

    private BuenaRewardGameTests() {}
}
