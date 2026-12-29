package dev.joblessreincarnation.worldgen.demon.craft.mixin;

import dev.joblessreincarnation.worldgen.demon.craft.RuinRecipe;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CraftingMenu.class)
abstract class WorkbenchMixin {
    @Shadow @Final private Player player;
    @Shadow @Final private CraftingContainer craftSlots;

    @Inject(method = "recipeMatches", at = @At("HEAD"), cancellable = true)
    private void jr$bookMatches(RecipeHolder<CraftingRecipe> recipe, CallbackInfoReturnable<Boolean> cir) {
        if (recipe.value() instanceof RuinRecipe)
            cir.setReturnValue(RuinWorkbench.bookMatches((CraftingMenu)(Object)this, player, craftSlots, recipe));
    }

    @Inject(method = "slotChangedCraftingGrid", at = @At("HEAD"), cancellable = true)
    private static void jr$preview(AbstractContainerMenu menu, Level world, Player player, CraftingContainer inputs,
                                   ResultContainer output, RecipeHolder<CraftingRecipe> previous, CallbackInfo ci) {
        if (!world.isClientSide && RuinWorkbench.preview(menu, player, inputs, output)) ci.cancel();
    }

    @Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
    private void jr$eachTransfer(Player player, int index, CallbackInfoReturnable<ItemStack> cir) {
        if (RuinWorkbench.refuse((CraftingMenu)(Object)this, player, index)) cir.setReturnValue(ItemStack.EMPTY);
    }
}
