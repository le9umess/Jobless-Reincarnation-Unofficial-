package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndPortalBlock.class)
abstract class EndPortalBoundaryMixin {
    @Inject(method = "entityInside", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;showEndCredits()V"), cancellable = true)
    private void jr$checkReturnBeforeCredits(BlockState state, Level level, BlockPos pos, Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer player && !DemonBoundary.hasRespawnFallback(player)) {
            DemonBoundary.notifyPlayer(player);
            ci.cancel();
        }
    }

    @WrapOperation(method = "getPortalDestination", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getSharedSpawnPos()Lnet/minecraft/core/BlockPos;"))
    private BlockPos jr$readReturnSpawnSafely(ServerLevel world, Operation<BlockPos> original) {
        return DemonBoundary.spawnWithoutLockRead(world);
    }

    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void jr$checkEndReturn(ServerLevel level, Entity entity, BlockPos portal,
            CallbackInfoReturnable<DimensionTransition> cir) {
        if (level.dimension() != Level.END) return;
        ServerLevel overworld = level.getServer().overworld();
        boolean safe = entity instanceof ServerPlayer player
                ? DemonBoundary.hasRespawnFallback(player) : DemonBoundary.allowsSpawnSearch(overworld, entity);
        if (safe) return;
        DemonBoundary.notifyTraveler(entity);
        cir.setReturnValue(null);
    }
}
