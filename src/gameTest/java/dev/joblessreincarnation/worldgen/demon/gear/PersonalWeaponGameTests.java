package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.training.SchoolForm;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.registry.entries.EpicFightAttributes;
import yesman.epicfight.registry.entries.EpicFightParticles;
import yesman.epicfight.registry.entries.EpicFightSounds;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.item.CapabilityItem.Styles;
import yesman.epicfight.world.capabilities.item.WeaponCapability;
import yesman.epicfight.world.capabilities.item.WeaponTypeReloadListener;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PersonalWeaponGameTests {
    private record Expected(String path, double impact, boolean sword, boolean training) {
        String key() { return JoblessReincarnation.MOD_ID + ":" + path; }

        ItemStack stack() {
            return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(key())).orElseThrow().getDefaultInstance();
        }
    }

    private static final List<Expected> TOOLS = List.of(new Expected("fossil_chisel", 0, false, false),
            new Expected("rowin_curved_blade", .9, true, false),
            new Expected("pauls_gift_sword", .9, true, false), new Expected("practice_wooden_sword", 1, true, true));

    @GameTest(template = "empty", batch = "wastelandGearStats")
    public static void familiarToolsUseIndependentModifierMaps(GameTestHelper h) {
        for (var tool : TOOLS) {
            var stack = tool.stack();
            var original = EpicFightCapabilities.getItemStackCapability(stack);
            var vanilla = EpicFightCapabilities.getItemStackCapability(
                    (tool.sword() ? Items.IRON_SWORD : Items.IRON_PICKAXE).getDefaultInstance());
            var factory = WeaponTypeReloadListener.getOrThrow(tool.key());
            var first = factory.apply(stack.getItem());
            var marker = EpicFightAttributes.getImpactModifier(7.75);
            first.addStyleAttibutes(Styles.COMMON, EpicFightAttributes.IMPACT, marker);
            var next = factory.apply(stack.getItem());
            h.assertTrue(first != next && first.build().getAllAttributeModifiers().containsValue(marker),
                    tool.key() + " must produce a fresh builder");
            for (var other : List.of(original, vanilla, next.build())) {
                h.assertFalse(other.getAllAttributeModifiers().containsValue(marker), tool.key() + " leaked into another preset");
            }
            h.assertTrue(original instanceof WeaponCapability w && vanilla instanceof WeaponCapability parent
                    && w.getWeaponCategory() == parent.getWeaponCategory()
                    && w.getMovesetForStyle(Styles.ONE_HAND).getComboAttackAnimations()
                            .equals(parent.getMovesetForStyle(Styles.ONE_HAND).getComboAttackAnimations()),
                    tool.key() + " lost the expected weapon motions");
            h.assertTrue(SchoolForm.isSword(stack) == tool.sword(), tool.key() + " changed sword form eligibility");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wastelandGearStats")
    public static void oldToolsKeepTheirOwnStatsAndPracticeFeedbackWhenEquipped(GameTestHelper h) {
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
            var patch = EpicFightCapabilities.getPlayerPatch(player);
            h.assertTrue(patch != null, "Real registered player with an Epic Fight patch");
            patch.toEpicFightMode(false);
            for (var tool : TOOLS) {
                player.setItemInHand(InteractionHand.MAIN_HAND, tool.stack());
                var grips = new java.util.ArrayList<>(List.of(ItemStack.EMPTY, Items.SHIELD.getDefaultInstance()));
                if (tool.sword()) grips.add(tool.stack());
                grips.add(ItemStack.EMPTY);
                for (var off : grips) {
                    player.setItemInHand(InteractionHand.OFF_HAND, off);
                    var held = patch.getAdvancedHoldingItemCapability(InteractionHand.MAIN_HAND);
                    var style = SchoolForm.isSword(off) ? Styles.TWO_HAND : Styles.ONE_HAND;
                    String context = tool.key() + " " + style;
                    h.assertTrue(held instanceof WeaponCapability weapon && weapon.getStyle(patch) == style
                            && weapon.getCurrentSet(patch) != null, context + " style");
                    var mods = held.getAttributeModifiers(patch);
                    var impact = mods.get(EpicFightAttributes.IMPACT);
                    var armor = mods.get(EpicFightAttributes.ARMOR_NEGATION);
                    var strikes = mods.get(EpicFightAttributes.MAX_STRIKES);
                    h.assertTrue(impact.size() == 1 && impact.contains(EpicFightAttributes.getImpactModifier(tool.impact())),
                            context + " impact " + impact);
                    h.assertTrue(tool.sword() && !tool.training() ? armor.isEmpty()
                            : armor.size() == 1 && armor.contains(EpicFightAttributes.getArmorNegationModifier(0)),
                            context + " armor negation " + armor);
                    h.assertTrue(tool.sword() ? strikes.size() == 1 && strikes.contains(EpicFightAttributes.getMaxStrikesModifier(1))
                            : strikes.isEmpty(), context + " strikes " + strikes);
                    h.assertTrue(held.getHitSound() == (tool.training() ? EpicFightSounds.BLUNT_HIT.get() : EpicFightSounds.BLADE_HIT.get())
                            && held.getHitParticle() == EpicFightParticles.HIT_BLADE.get(), context + " hit sound or particle");
                }
            }
        });
        h.succeed();
    }
}
