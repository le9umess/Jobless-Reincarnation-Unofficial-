package dev.joblessreincarnation.worldgen.demon.craft.mixin;

import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerMenu.class)
abstract class WorkbenchTakeMixin {
    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true)
    private void jr$onResult(int index, int button, ClickType action, Player player, CallbackInfo ci) {
        if (RuinWorkbench.refuse((AbstractContainerMenu)(Object)this, player, index)) ci.cancel();
    }
}
