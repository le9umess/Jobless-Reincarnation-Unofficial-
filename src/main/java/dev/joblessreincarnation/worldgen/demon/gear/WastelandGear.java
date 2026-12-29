package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.SimpleTier;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Equipment only. The four stronghold patterns are authorized by the maker's workbench. */
public final class WastelandGear {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final DeferredRegister<ArmorMaterial> MATERIALS = DeferredRegister.create(Registries.ARMOR_MATERIAL, MOD);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);
    private static final Map<String, DeferredItem<Item>> GEAR = new LinkedHashMap<>();
    private static final Supplier<ItemLike> OCHRE = () -> DemonSupplies.get("ochre_iron_ingot");
    private static final Supplier<ItemLike> SCUTE = () -> DemonSupplies.get("tortoise_scute");
    private static final Supplier<ItemLike> WOOD = () -> DemonBlocks.get("stonebark_planks");
    private static final Supplier<ItemLike> PELT = () -> DemonSupplies.get("coyote_pelt");

    static {
        add("ochre_pickaxe", p -> {
            Tier tier = tier(320, OCHRE);
            return new PickaxeItem(tier, p.attributes(PickaxeItem.createAttributes(tier, 1F, -2.8F)));
        });
        add("stonebark_spear", p -> new Melee(tier(200, WOOD), p, 5F, 1.3F));
        add("ochre_sabre", p -> {
            Tier tier = tier(500, OCHRE);
            return new SwordItem(tier, p.attributes(SwordItem.createAttributes(tier, 3.5F, -2.4F)));
        });
        armor("coyote_gaiters", ArmorItem.Type.LEGGINGS, 3, 0F, 165, SoundEvents.ARMOR_EQUIP_LEATHER, PELT);
        add("folding_ladder", p -> new FoldingLadderItem(p.stacksTo(1)));

        add("wolf_fang_dagger", p -> new Melee(tier(800, OCHRE), p, 5F, 2.2F));
        add("tortoise_maul", p -> new Melee(tier(1000, SCUTE), p, 10F, .8F));
        add("tortoise_shield", p -> new HeavyShield(p.durability(700)));
        armor("tortoise_cuirass", ArmorItem.Type.CHESTPLATE, 7, 1.5F, 420, SoundEvents.ARMOR_EQUIP_IRON, SCUTE);
    }

    private static void add(String path, Function<Item.Properties, Item> make) {
        GEAR.put(path, ITEMS.register(path, () -> {
            var line = Component.translatable("tooltip." + MOD + "." + path)
                    .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false));
            return make.apply(new Item.Properties().component(DataComponents.LORE, new ItemLore(List.of(line))));
        }));
    }

    private static Tier tier(int uses, Supplier<ItemLike> repair) {
        return new SimpleTier(Tiers.IRON.getIncorrectBlocksForDrops(), uses, Tiers.IRON.getSpeed(),
                Tiers.IRON.getAttackDamageBonus(), Tiers.IRON.getEnchantmentValue(), () -> Ingredient.of(repair.get()));
    }

    private static void armor(String path, ArmorItem.Type slot, int defense, float toughness, int durability,
                              Holder<SoundEvent> sound, Supplier<ItemLike> repair) {
        var material = MATERIALS.register(path, () -> new ArmorMaterial(Map.of(slot, defense),
                ArmorMaterials.IRON.value().enchantmentValue(), sound, () -> Ingredient.of(repair.get()),
                List.of(new ArmorMaterial.Layer(ResourceLocation.fromNamespaceAndPath(MOD, path))), toughness, 0F));
        add(path, p -> new ArmorItem(material, slot, p.durability(durability)));
    }

    // A spear, fang and maul are weapons, not mining tools, sweeping swords or log strippers.
    private static final class Melee extends TieredItem {
        Melee(Tier tier, Properties properties, float damage, float speed) {
            super(tier, properties.attributes(SwordItem.createAttributes(tier,
                    damage - 1F - tier.getAttackDamageBonus(), speed - 4F)));
        }

        @Override public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
            return !player.isCreative();
        }

        @Override public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            return true;
        }

        @Override public void postHurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            stack.hurtAndBreak(1, attacker, EquipmentSlot.MAINHAND);
        }
    }

    private static final class HeavyShield extends ShieldItem {
        HeavyShield(Properties properties) { super(properties); }

        @Override public int getEnchantmentValue(ItemStack stack) { return Tiers.IRON.getEnchantmentValue(); }

        @Override public boolean isValidRepairItem(ItemStack stack, ItemStack material) {
            return material.is(SCUTE.get().asItem());
        }
    }

    public static void register(IEventBus bus) {
        WastelandWeaponTypes.register();
        MATERIALS.register(bus);
        ITEMS.register(bus);
    }

    public static void accept(CreativeModeTab.Output output) {
        for (var item : GEAR.values()) output.accept(item.get());
    }

    public static Item get(String path) {
        var item = GEAR.get(path);
        if (item == null) throw new IllegalArgumentException("Unknown wasteland equipment " + path);
        return item.get();
    }

    private WastelandGear() {}
}
