package dev.joblessreincarnation.worldgen.demon.craft;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.training.SchoolForm;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.registry.entries.EpicFightAttributes;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.item.ArmorCapability;
import yesman.epicfight.world.capabilities.item.CapabilityItem;
import yesman.epicfight.world.capabilities.item.WeaponCapability;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RuinToolsGameTests {
    private static ItemStack tool(String id) {
        return RuinTools.get(id).getDefaultInstance();
    }

    @GameTest(template = "empty")
    public static void ruinGearUsesTheMiningTierAndLeatherFootSlot(GameTestHelper h) {
        var chisel = tool("fossil_chisel");
        var boots = tool("trail_boots");
        for (var item : List.of(chisel, boots)) {
            h.assertTrue(item.getMaxStackSize() == 1 && !item.isEnchanted()
                    && item.get(DataComponents.LORE).lines().size() == 1, "One tool with one translated hint");
        }
        h.assertTrue(chisel.getItem() instanceof PickaxeItem pick && pick.getTier() == Tiers.IRON
                && chisel.is(ItemTags.PICKAXES) && chisel.is(Tags.Items.MINING_TOOL_TOOLS)
                && !SchoolForm.isSword(chisel) && chisel.getMaxDamage() == 250
                && chisel.get(DataComponents.TOOL).equals(Items.IRON_PICKAXE.getDefaultInstance().get(DataComponents.TOOL)),
                "Same tool rules as an iron pickaxe, never a sword");
        h.assertTrue(chisel.get(DataComponents.ATTRIBUTE_MODIFIERS).modifiers().stream().noneMatch(
                entry -> entry.attribute().equals(Attributes.ATTACK_DAMAGE) && entry.modifier().amount() > 0),
                "Sampling does not add attack damage");
        var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "trail_boots");
        h.assertTrue(boots.is(ItemTags.FOOT_ARMOR) && boots.getItem() instanceof ArmorItem pair
                && pair.getEquipmentSlot() == EquipmentSlot.FEET && pair.getDefense() == 1 && pair.getToughness() == 0
                && pair.getMaterial().value().knockbackResistance() == 0 && boots.getMaxDamage() == 65
                && id.equals(BuiltInRegistries.ARMOR_MATERIAL.getKey(pair.getMaterial().value()))
                && pair.getMaterial().value().layers().getFirst().texture(false)
                        .equals(id.withPath("textures/models/armor/trail_boots_layer_1.png")),
                "Leather-level boots with their own armor material and outer texture");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void epicFightKeepsTheChiselAndBootsInTheirEquipmentClasses(GameTestHelper h) {
        var pick = EpicFightCapabilities.getItemStackCapability(tool("fossil_chisel"));
        // EF 21.17 inherits the axe motion. Compare the resolved preset with the real iron pick.
        var iron = EpicFightCapabilities.getItemStackCapability(Items.IRON_PICKAXE.getDefaultInstance());
        var hand = CapabilityItem.Styles.ONE_HAND;
        h.assertTrue(pick instanceof WeaponCapability tool && iron instanceof WeaponCapability ref
                && tool.getWeaponCategory() == ref.getWeaponCategory() && tool.getTags().equals(ref.getTags())
                && tool.getMovesetForStyle(hand) != null && ref.getMovesetForStyle(hand) != null
                && tool.getMovesetForStyle(hand).getComboAttackAnimations()
                        .equals(ref.getMovesetForStyle(hand).getComboAttackAnimations()), "Epic Fight pickaxe preset");
        var modifiers = pick.getAllAttributeModifiers();
        for (var key : List.of(EpicFightAttributes.IMPACT, EpicFightAttributes.ARMOR_NEGATION)) {
            h.assertTrue(!modifiers.get(key).isEmpty() && modifiers.get(key).stream().allMatch(mod -> mod.amount() == 0),
                    "Explicitly zero " + key);
        }
        var boots = EpicFightCapabilities.getItemStackCapability(tool("trail_boots"));
        var leather = EpicFightCapabilities.getItemStackCapability(Items.LEATHER_BOOTS.getDefaultInstance());
        h.assertTrue(boots instanceof ArmorCapability custom && leather instanceof ArmorCapability reference
                && custom.getAttributeModifiersForArmor().equals(reference.getAttributeModifiersForArmor()),
                "No weight or stun advantage over the original leather boots");
        h.succeed();
    }

    private static void drops(GameTestHelper h, String rock, ItemStack tool, ItemLike result, int count) {
        var state = DemonBlocks.get(rock).defaultBlockState();
        h.assertTrue(state.requiresCorrectToolForDrops() && tool.isCorrectToolForDrops(state), "Valid tool for " + rock);
        var output = Block.getDrops(state, h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)), null, null, tool);
        h.assertTrue(output.size() == 1 && output.getFirst().is(result.asItem()) && output.getFirst().getCount() == count,
                "Exclusive drop for " + rock + " with " + tool + ": " + output);
    }

    @GameTest(template = "empty")
    public static void samplingIsExclusiveAndLimitedToSpiralFossils(GameTestHelper h) {
        var fossil = DemonBlocks.get("spiral_fossil");
        var ore = DemonBlocks.get("ochre_iron_ore");
        var chisel = tool("fossil_chisel");
        var pick = Items.IRON_PICKAXE.getDefaultInstance();
        var enchantments = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        var silk = enchantments.getHolderOrThrow(Enchantments.SILK_TOUCH);
        var fortune = enchantments.getHolderOrThrow(Enchantments.FORTUNE);
        var luckyChisel = chisel.copy();
        luckyChisel.enchant(fortune, 3);
        var silkChisel = chisel.copy();
        silkChisel.enchant(silk, 1);
        var luckyPick = pick.copy();
        luckyPick.enchant(fortune, 3);
        var silkPick = pick.copy();
        silkPick.enchant(silk, 1);
        for (var tool : List.of(chisel, luckyChisel, silkChisel, silkPick))
            drops(h, "spiral_fossil", tool, fossil, 1);
        for (var tool : List.of(pick, luckyPick))
            drops(h, "spiral_fossil", tool, DemonSupplies.get("spiral_fragment"), 2);
        for (var tool : List.of(chisel, luckyChisel)) {
            drops(h, "afterglow_schist", tool, DemonSupplies.get("afterglow_flake"), 2);
            drops(h, "coarse_salt_ore", tool, DemonSupplies.get("coarse_salt"), 2);
            drops(h, "ochre_iron_ore", tool, ore, 1);
        }
        var state = fossil.defaultBlockState();
        h.assertTrue(!tool("trail_boots").isCorrectToolForDrops(state) && !ItemStack.EMPTY.isCorrectToolForDrops(state),
                "Boots and bare hands cannot harvest the sample");
        // Explosions use an empty tool. Radius one guarantees survival without a probabilistic assertion.
        var output = state.getDrops(new LootParams.Builder(h.getLevel())
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(new BlockPos(2, 2, 2))))
                .withParameter(LootContextParams.TOOL, ItemStack.EMPTY)
                .withParameter(LootContextParams.EXPLOSION_RADIUS, 1.0F));
        h.assertTrue(output.size() == 1 && output.getFirst().is(DemonSupplies.get("spiral_fragment"))
                && output.getFirst().getCount() == 2, "A surviving explosion drop is still only two fragments");
        h.succeed();
    }

    private RuinToolsGameTests() {}
}
