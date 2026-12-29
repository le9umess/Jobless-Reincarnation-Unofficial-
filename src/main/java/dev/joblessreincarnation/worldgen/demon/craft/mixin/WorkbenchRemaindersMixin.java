package dev.joblessreincarnation.worldgen.demon.craft.mixin;

import dev.joblessreincarnation.worldgen.demon.craft.RuinRecipe;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.NonNullList;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ResultSlot.class)
abstract class WorkbenchRemaindersMixin implements RuinWorkbench.Preview {
    @Unique private RuinRecipe jr$approved;

    @Override public RuinRecipe jr$design() { return jr$approved; }
    @Override public void jr$design(RuinRecipe value) { jr$approved = value; }

    // Anonymous matching is deliberately unavailable. Its default no-match fallback returns the
    // inputs unchanged, which would duplicate every item. These two recipes have no remainder.
    @WrapOperation(method = "onTake", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/crafting/RecipeManager;getRemainingItemsFor(Lnet/minecraft/world/item/crafting/RecipeType;Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/world/level/Level;)Lnet/minecraft/core/NonNullList;"))
    private NonNullList<ItemStack> jr$ingredients(RecipeManager manager, RecipeType<?> type, RecipeInput input,
                                                 Level level, Operation<NonNullList<ItemStack>> original) {
        if (type == RecipeType.CRAFTING && jr$approved != null) {
            jr$approved = null;
            return NonNullList.withSize(input.size(), ItemStack.EMPTY);
        }
        return original.call(manager, type, input, level);
    }
}
