package dev.joblessreincarnation.worldgen.demon.craft.mixin;

import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RecipeBookMenu.class)
abstract class WorkbenchBookMixin {
    @Inject(method = "handlePlacement", at = @At("HEAD"), cancellable = true)
    private void jr$autofill(boolean all, RecipeHolder<?> recipe, ServerPlayer player, CallbackInfo ci) {
        if (!RuinWorkbench.allowPlacement((AbstractContainerMenu)(Object)this, player, recipe)) ci.cancel();
    }
}
