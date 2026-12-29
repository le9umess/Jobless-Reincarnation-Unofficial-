package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/** One carried pack and one physical rung per occupied ladder slot, in any order. */
public final class LadderRefillRecipe extends CustomRecipe {
    private static final SimpleCraftingRecipeSerializer<LadderRefillRecipe> SERIALIZER =
            new SimpleCraftingRecipeSerializer<>(LadderRefillRecipe::new);

    public static void register(IEventBus bus) {
        var serializers = DeferredRegister.create(Registries.RECIPE_SERIALIZER, JoblessReincarnation.MOD_ID);
        serializers.register("folding_ladder_refill", () -> SERIALIZER);
        serializers.register(bus);
    }

    private LadderRefillRecipe(CraftingBookCategory category) {
        super(category);
    }

    @Override public RecipeSerializer<?> getSerializer() { return SERIALIZER; }

    @Override public boolean canCraftInDimensions(int width, int height) {
        // CraftingInput trims empty rows and columns, including a single adjacent pair.
        return width > 0 && height > 0 && (width > 1 || height > 1);
    }

    @Override public boolean matches(CraftingInput input, Level level) {
        return !result(input).isEmpty();
    }

    @Override public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        // The vanilla crafter may reuse a recipe lookup. Revalidate this exact input.
        return result(input);
    }

    private static ItemStack result(CraftingInput input) {
        if (input.ingredientCount() < 2 || input.ingredientCount() > 7) return ItemStack.EMPTY;
        ItemStack pack = ItemStack.EMPTY;
        int amount = 0;
        for (int slot = 0; slot < input.size(); slot++) {
            var stack = input.getItem(slot);
            if (stack.isEmpty()) continue;
            if (stack.is(WastelandGear.get("folding_ladder"))) {
                if (!pack.isEmpty() || stack.getCount() != 1) return ItemStack.EMPTY;
                pack = stack;
            } else if (stack.is(DemonBlocks.get("ochre_iron_ladder").asItem())) {
                amount++;
            } else return ItemStack.EMPTY;
        }
        if (pack.isEmpty() || amount == 0) return ItemStack.EMPTY;
        var refilled = FoldingLadderItem.refill(pack, amount);
        // Reject the entire grid on excess. Vanilla consumes one item in each occupied slot.
        return refilled == null ? ItemStack.EMPTY : refilled;
    }
}
