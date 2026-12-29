package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TheEndGatewayBlockEntity.class)
abstract class EndGatewayBoundaryMixin {
    @Shadow @Nullable private BlockPos exitPortal;
    @Shadow private boolean exactTeleport;

    @Inject(method = "getPortalPosition", at = @At("HEAD"), cancellable = true)
    private void jr$checkGatewaySearch(ServerLevel level, BlockPos origin, CallbackInfoReturnable<Vec3> cir) {
        if (!DemonBoundary.active(level) || exitPortal == null) return;
        // Non-exact gateways can inspect every column up to five blocks away.
        double radius = exactTeleport ? 0 : 5;
        if (!DemonWorlds.permits(level, new AABB(exitPortal).inflate(radius, 0, radius))) cir.setReturnValue(null);
    }
}
