package dev.joblessreincarnation.worldgen.demon.supply;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/** Portable supplies and raw materials. Their sources and recipes are separate data. */
public final class DemonSupplies {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);
    private static final Map<String, DeferredItem<Item>> ENTRIES = new LinkedHashMap<>();

    static {
        add("coarse_salt", Item::new);
        add("travel_knot", Item::new);
        add("ochre_iron_ingot", Item::new);
        add("ochre_fitting", Item::new);
        add("spiral_fragment", Item::new);
        add("carved_fragment", Item::new);
        add("afterglow_flake", Item::new);
        add("salt_dried_meat", p -> new Item(p.food(food(7, .8F))));
        add("asuran_travel_bread", p -> new Item(p.food(food(6, .7F))));
        add("ration_box", Item::new);
        add("packed_rations", p -> new PackedRations(p.stacksTo(1).food(food(7, .8F))));
        add("longburn_bundle", p -> new Kindling(p, 1600));

        add("treant_dry_wood", p -> new Kindling(p, 300));
        add("treant_wet_wood", Item::new);
        add("salt_gray_feather", Item::new);
        add("beetle_molt", Item::new);
        add("lightmoth_dust", Item::new);
        add("tortoise_scute", Item::new);
        add("coyote_pelt", Item::new);
        add("acid_wolf_fang", Item::new);
        add("raw_tortoise_meat", p -> new Item(p.food(food(3, .3F))));
        add("cooked_tortoise_meat", p -> new Item(p.food(food(8, .8F))));
        add("raw_coyote_meat", p -> new Item(p.food(food(2, .3F))));
        add("cooked_coyote_meat", p -> new Item(p.food(food(6, .6F))));
    }

    private static FoodProperties food(int nutrition, float modifier) {
        return new FoodProperties.Builder().nutrition(nutrition).saturationModifier(modifier).build();
    }

    private static void add(String id, Function<Item.Properties, Item> factory) {
        ENTRIES.put(id, ITEMS.register(id, () -> factory.apply(new Item.Properties()
                .component(DataComponents.LORE, lore(Component.translatable("tooltip." + MOD + "." + id))))));
    }

    private static ItemLore lore(MutableComponent label) {
        return new ItemLore(List.of(label.withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(false))));
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static Item get(String id) {
        var item = ENTRIES.get(id);
        if (item == null) throw new IllegalArgumentException("Unknown demon supply " + id);
        return item.get();
    }

    public static void display(CreativeModeTab.Output output) {
        for (var entry : ENTRIES.entrySet()) {
            if (!entry.getKey().equals("lightmoth_dust")) output.accept(entry.getValue().get());
        }
    }

    private static final class Kindling extends Item {
        private final int ticks;

        Kindling(Properties properties, int ticks) {
            super(properties);
            this.ticks = ticks;
        }

        @Override public int getBurnTime(ItemStack stack, @Nullable RecipeType<?> recipe) {
            return ticks;
        }
    }

    private static final class PackedRations extends Item {
        // Per-stack state survives handoff, network sync and save/load without making food repairable.
        private static final String OPENED = MOD + ":ration_opened";

        PackedRations(Properties properties) {
            super(properties);
        }

        private static boolean opened(ItemStack stack) {
            return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBoolean(OPENED);
        }

        @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var held = player.getItemInHand(hand);
            if (held.getCount() != 1) return InteractionResultHolder.fail(held);
            return super.use(level, player, hand);
        }

        @Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity eater) {
            if (stack.getCount() != 1 || !stack.is(this)) return stack;
            if (eater.hasInfiniteMaterials()) return super.finishUsingItem(stack, level, eater);

            // Vanilla eats the single serving and handles food events, stats and hunger. Its caller
            // puts the returned stack back in the same hand, even when the inventory is full.
            boolean last = opened(stack);
            var remaining = last ? ItemStack.EMPTY : stack.copy();
            var result = super.finishUsingItem(stack, level, eater);
            if (!result.isEmpty()) return result;
            if (last) return DemonSupplies.get("ration_box").getDefaultInstance();

            CustomData.update(DataComponents.CUSTOM_DATA, remaining, tag -> tag.putBoolean(OPENED, true));
            if (Objects.equals(components().get(DataComponents.LORE), remaining.get(DataComponents.LORE))) {
                remaining.set(DataComponents.LORE, lore(Component.translatableWithFallback(
                        "tooltip." + MOD + ".packed_rations.remaining", "1 / 2")));
            }
            return remaining;
        }

        @Override public boolean isBarVisible(ItemStack stack) { return opened(stack); }
        @Override public int getBarWidth(ItemStack stack) { return opened(stack) ? 7 : 13; }
        @Override public int getBarColor(ItemStack stack) { return 0xD79A45; }
    }

    private DemonSupplies() {}
}
