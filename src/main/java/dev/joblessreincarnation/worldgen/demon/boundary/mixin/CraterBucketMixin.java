package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import dev.joblessreincarnation.worldgen.demon.boundary.CraterRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NeoForge 21.1.251 excludes liquid buckets from item placement snapshots. */
@Mixin(BucketItem.class)
abstract class CraterBucketMixin {
    // The four-argument bridge delegates here. Only the selected frame reaches the evaporation
    // check; an unsuitable container recurses to the adjacent cell and returns before this call.
    private static final String JR_EMPTY = "emptyContents(Lnet/minecraft/world/entity/player/Player;"
            + "Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/item/ItemStack;)Z";

    @Inject(method = JR_EMPTY, at = @At(value = "INVOKE", target = "Ljava/util/Optional;isPresent()Z",
            remap = false), cancellable = true, require = 1, allow = 1)
    private void jr$checkPour(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack container,
                              CallbackInfoReturnable<Boolean> result, @Share("jr$pour") LocalBooleanRef chosen) {
        if (!(player instanceof ServerPlayer p) || level != p.serverLevel()) return;
        if (CraterRules.denied(p,pos)) {
            result.setReturnValue(false);
            return;
        }
        chosen.set(p.isCreative());
    }

    @Inject(method = JR_EMPTY, at = @At("RETURN"))
    private void jr$placedPour(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack container,
                               CallbackInfoReturnable<Boolean> result, @Share("jr$pour") LocalBooleanRef chosen) {
        if (result.getReturnValueZ() && chosen.get() && player instanceof ServerPlayer p && level == p.serverLevel())
            CraterRules.placed(p,pos);
    }
}
