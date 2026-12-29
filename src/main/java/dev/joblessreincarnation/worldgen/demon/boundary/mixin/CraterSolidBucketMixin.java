package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.CraterRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.SolidBucketItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Powder snow replaces the hand with a different item before NeoForge rolls back a placement.
 * Check the effective placement context after vanilla validation but before even that first write. */
@Mixin(BlockItem.class)
abstract class CraterSolidBucketMixin {
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/BlockItem;placeBlock(Lnet/minecraft/world/item/context/BlockPlaceContext;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private boolean jr$solidPour(BlockItem item, BlockPlaceContext context, BlockState state, Operation<Boolean> original) {
        if (item instanceof SolidBucketItem && context.getPlayer() instanceof ServerPlayer p
                && context.getLevel()==p.serverLevel() && CraterRules.denied(p,context.getClickedPos())) return false;
        return original.call(item,context,state);
    }
}
