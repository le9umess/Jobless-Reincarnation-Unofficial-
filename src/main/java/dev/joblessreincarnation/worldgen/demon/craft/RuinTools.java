package dev.joblessreincarnation.worldgen.demon.craft;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Finished equipment only. Knowledge belongs to the maker, not to an ItemStack. */
public final class RuinTools {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final String CHISEL = "fossil_chisel";
    private static final String BOOTS = "trail_boots";
    private static final DeferredRegister<ArmorMaterial> MATERIALS =
            DeferredRegister.create(Registries.ARMOR_MATERIAL, MOD);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);

    // Dedicated non-dyeable layer; match the leather boots used in the recipe.
    private static final DeferredHolder<ArmorMaterial, ArmorMaterial> TRAIL_MATERIAL = MATERIALS.register(BOOTS,
            () -> new ArmorMaterial(Map.of(ArmorItem.Type.BOOTS, 1), 15, SoundEvents.ARMOR_EQUIP_LEATHER,
                    () -> Ingredient.of(Items.LEATHER),
                    List.of(new ArmorMaterial.Layer(ResourceLocation.fromNamespaceAndPath(MOD, BOOTS))), 0F, 0F));

    // Iron mining and swing speed, with no attack damage bonus. Sampling is local to the fossil loot table.
    private static final DeferredItem<PickaxeItem> FOSSIL_CHISEL = ITEMS.register(CHISEL,
            () -> new PickaxeItem(Tiers.IRON, properties(CHISEL).attributes(
                    PickaxeItem.createAttributes(Tiers.IRON, -Tiers.IRON.getAttackDamageBonus(), -2.8F))));
    private static final DeferredItem<ArmorItem> TRAIL_BOOTS = ITEMS.register(BOOTS,
            () -> new ArmorItem(TRAIL_MATERIAL, ArmorItem.Type.BOOTS,
                    properties(BOOTS).durability(ArmorItem.Type.BOOTS.getDurability(5))));

    private static Item.Properties properties(String id) {
        var label = Component.translatable("tooltip." + MOD + "." + id)
                .withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(false));
        return new Item.Properties().component(DataComponents.LORE, new ItemLore(List.of(label)));
    }

    public static void register(IEventBus bus) {
        MATERIALS.register(bus);
        ITEMS.register(bus);
    }

    public static Item get(String id) {
        return switch (id) {
            case CHISEL -> FOSSIL_CHISEL.get();
            case BOOTS -> TRAIL_BOOTS.get();
            default -> throw new IllegalArgumentException("Unknown ruin tool " + id);
        };
    }

    public static void accept(CreativeModeTab.Output output) {
        output.accept(FOSSIL_CHISEL.get());
        output.accept(TRAIL_BOOTS.get());
    }

    private RuinTools() {}
}
