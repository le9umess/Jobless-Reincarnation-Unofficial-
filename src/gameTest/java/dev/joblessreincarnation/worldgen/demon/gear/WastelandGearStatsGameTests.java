package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.training.SchoolForm;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.registry.entries.EpicFightAttributes;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.item.CapabilityItem.Styles;
import yesman.epicfight.world.capabilities.item.WeaponCapability;
import yesman.epicfight.world.capabilities.item.WeaponTypeReloadListener;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WastelandGearStatsGameTests {
    private static final List<String> MELEE = List.of("stonebark_spear", "wolf_fang_dagger", "tortoise_maul");

    private static ItemStack stack(String name) {
        return WastelandGear.get(name).getDefaultInstance();
    }

    @GameTest(template = "empty", batch = "wastelandGearStats")
    public static void equippedWeaponsResolveStyleSpecificModifiers(GameTestHelper h) {
        record Row(String id, ItemStack offhand, Styles style, double impact, double armorNegation, Integer extra) {}
        var rows = List.of(
                new Row("stonebark_spear", ItemStack.EMPTY, Styles.TWO_HAND, 1.3, 0, 3),
                new Row("stonebark_spear", stack("tortoise_shield"), Styles.ONE_HAND, 1.9, 8, 1),
                new Row("stonebark_spear", new ItemStack(Items.SHIELD), Styles.ONE_HAND, 1.9, 8, 1),
                new Row("wolf_fang_dagger", ItemStack.EMPTY, Styles.ONE_HAND, 0.7, 10, 0),
                new Row("wolf_fang_dagger", stack("wolf_fang_dagger"), Styles.TWO_HAND, 0.7, 10, 1),
                new Row("tortoise_maul", ItemStack.EMPTY, Styles.ONE_HAND, 2.2, 20, null),
                new Row("ochre_pickaxe", ItemStack.EMPTY, Styles.ONE_HAND, 0.6, 12, null));
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
            var patch = EpicFightCapabilities.getPlayerPatch(player);
            h.assertTrue(patch != null && patch.getOriginal() == player, "Expected the equipped server player's EF patch");
            patch.toEpicFightMode(false);
            var differences = new ArrayList<String>();
            for (var row : rows) {
                player.setItemInHand(InteractionHand.MAIN_HAND, stack(row.id()));
                player.setItemInHand(InteractionHand.OFF_HAND, row.offhand());
                var item = patch.getAdvancedHoldingItemCapability(InteractionHand.MAIN_HAND);
                String context = row.id() + " with " + row.offhand() + " expected " + row.style();
                h.assertTrue(item instanceof WeaponCapability, context);
                var weapon = (WeaponCapability) item;
                h.assertTrue(weapon.getStyle(patch) == row.style() && weapon.getCurrentSet(patch) != null
                        && weapon.getCurrentSet(patch) == weapon.getMovesetForStyle(row.style()), context);
                // These are EF's additive modifiers, not final player totals (base max strikes is one).
                var mods = weapon.getAttributeModifiers(patch);
                var impact = mods.get(EpicFightAttributes.IMPACT);
                var armor = mods.get(EpicFightAttributes.ARMOR_NEGATION);
                var strikes = mods.get(EpicFightAttributes.MAX_STRIKES);
                if (impact.size() != 1 || !impact.contains(EpicFightAttributes.getImpactModifier(row.impact()))) {
                    differences.add(context + " impact " + row.impact() + ", got " + impact);
                }
                if (armor.size() != 1 || !armor.contains(EpicFightAttributes.getArmorNegationModifier(row.armorNegation()))) {
                    differences.add(context + " armor negation " + row.armorNegation() + ", got " + armor);
                }
                boolean matches = row.extra() == null ? strikes.isEmpty()
                        : strikes.size() == 1 && strikes.contains(EpicFightAttributes.getMaxStrikesModifier(row.extra()));
                if (!matches) differences.add(context + " extra targets " + row.extra() + ", got " + strikes);
            }
            h.assertTrue(differences.isEmpty(), String.join(" | ", differences));
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wastelandGearStats")
    public static void reloadingAnIsolatedWeaponDoesNotMutateOtherItemsOrStyles(GameTestHelper h) {
        var mod = JoblessReincarnation.MOD_ID;
        for (String key : List.of("stonebark_spear","wolf_fang_dagger","tortoise_maul","ochre_pickaxe","ochre_sabre")) {
            var actual = stack(key);
            var base = EpicFightCapabilities.getItemStackCapability(actual);
            var factory = WeaponTypeReloadListener.getOrThrow(mod+":"+key);
            var sample = factory.apply(actual.getItem());
            var tag = EpicFightAttributes.getImpactModifier(7.125);
            sample.addStyleAttibutes(Styles.COMMON, EpicFightAttributes.IMPACT, tag);
            sample.addStyleAttibutes(Styles.ONE_HAND, EpicFightAttributes.IMPACT, tag);
            // Exercise a second factory call and a different style. Never modify a live capability.
            var second = factory.apply(actual.getItem());
            h.assertTrue(sample != second, "No singleton per-item builders");
            var other = second.build();
            h.assertTrue(!other.getAllAttributeModifiers().containsValue(tag)
                            && !base.getAllAttributeModifiers().containsValue(tag)
                            && sample.build().getAllAttributeModifiers().containsValue(tag), "Isolated style maps " + key);
            h.assertTrue(other instanceof WeaponCapability w && base instanceof WeaponCapability installed
                    && w.getWeaponCategory() == installed.getWeaponCategory() && w.getTags().equals(installed.getTags()),
                    "Rebuilt preset identity " + key);
        }
        var sabre = EpicFightCapabilities.getItemStackCapability(stack("ochre_sabre"));
        for (var style:List.of(Styles.ONE_HAND,Styles.TWO_HAND)) {
            var values=sabre.getDamageAttributesInCondition(style);
            h.assertTrue(EpicFightAttributes.getImpactModifier(.9).equals(values.get(EpicFightAttributes.IMPACT))
                            && !values.containsKey(EpicFightAttributes.ARMOR_NEGATION)
                            && EpicFightAttributes.getMaxStrikesModifier(1).equals(values.get(EpicFightAttributes.MAX_STRIKES)),
                    "The sabre must not inherit another sword's damage modifiers: " + values);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wastelandGearBooks")
    public static void tableAndSurvivalAnvilAcceptMeleeWithoutSwordForms(GameTestHelper h) {
        var registry = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        var pool = registry.getTag(EnchantmentTags.IN_ENCHANTING_TABLE).orElseThrow();
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
            h.assertFalse(player.getAbilities().instabuild, "Do not bypass the survival anvil rules");
            for (var id : MELEE) {
                var weapon = stack(id);
                h.assertTrue(weapon.is(ItemTags.SWORD_ENCHANTABLE) && !weapon.is(ItemTags.SWORDS)
                        && !SchoolForm.isSword(weapon) && weapon.isEnchantable(), id + " must only qualify for sword enchantments");
                // Real enchanting table pool, before random choice. All five admit power 15.
                var options = EnchantmentHelper.getAvailableEnchantmentResults(15, weapon, pool.stream());
                for (var key : List.of(Enchantments.SHARPNESS, Enchantments.KNOCKBACK, Enchantments.LOOTING,
                        Enchantments.FIRE_ASPECT, Enchantments.SMITE)) {
                    var enchantment = registry.getHolderOrThrow(key);
                    String context = id + " / " + key.location();
                    h.assertTrue(weapon.isPrimaryItemFor(enchantment)
                            && options.stream().anyMatch(e -> e.enchantment.is(key) && e.level > 0),
                            context + " missing from table candidates");
                    var book = EnchantedBookItem.createForEnchantment(new EnchantmentInstance(enchantment, 1));
                    h.assertTrue(weapon.supportsEnchantment(enchantment) && weapon.isBookEnchantable(book),
                            context + " does not accept a book");
                    // Separate, clean input for each book. Smite and Sharpness are mutually exclusive.
                    var anvil = new AnvilMenu(1, player.getInventory());
                    anvil.getSlot(0).set(weapon.copy());
                    anvil.getSlot(1).set(book);
                    anvil.createResult();
                    var output = anvil.getSlot(2).getItem();
                    h.assertTrue(output.is(weapon.getItem()) && anvil.getCost() > 0 && anvil.getCost() < 40
                            && EnchantmentHelper.getEnchantmentsForCrafting(output).getLevel(enchantment) == 1,
                            context + " anvil output");
                }
            }
            h.assertTrue(SchoolForm.isSword(stack("ochre_sabre")), "Sabre retains sword forms");
            h.assertFalse(stack("ochre_pickaxe").is(ItemTags.SWORD_ENCHANTABLE), "Pickaxe is not a sword enchantment target");
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wastelandGearBreak")
    public static void creativeSwingsLeaveBlocksIntactOnlyForMelee(GameTestHelper h) {
        var pos = new BlockPos(3, 2, 2);
        var target = h.absolutePos(pos);
        var level = h.getLevel();
        h.setBlock(pos, Blocks.GLASS);
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
            var state = level.getBlockState(target);
            for (var id : MELEE) {
                var weapon = stack(id);
                player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
                h.assertTrue(!player.isCreative() && weapon.getItem().canAttackBlock(state, level, target, player),
                        id + " survival attack must remain permitted");
            }
            player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            h.assertTrue(player.isCreative(), "Expected creative actor");
            for (var id : MELEE) {
                var weapon = stack(id);
                player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
                h.assertFalse(weapon.getItem().canAttackBlock(state, level, target, player), id + " creative predicate");
                h.assertFalse(player.gameMode.destroyBlock(target), id + " creative break succeeded");
                h.assertBlockPresent(Blocks.GLASS, pos);
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, stack("ochre_pickaxe"));
            h.assertTrue(player.gameMode.destroyBlock(target) && level.getBlockState(target).isAir(),
                    "Creative pickaxe must still break the control block");
        });
        h.succeed();
    }
}