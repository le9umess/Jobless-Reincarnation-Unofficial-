package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import dev.joblessreincarnation.worldgen.demon.boundary.BoundaryPearls;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThrowableProjectile.class)
abstract class PearlFlightBoundaryMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getHitResultOnMoveVector(Lnet/minecraft/world/entity/Entity;Ljava/util/function/Predicate;)Lnet/minecraft/world/phys/HitResult;"),
            cancellable = true)
    private void jr$checkBeforeRay(CallbackInfo ci) {
        jr$checkFlight(ci);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/ThrowableProjectile;checkInsideBlocks()V"),
            cancellable = true)
    private void jr$checkAfterHitOrDeflection(CallbackInfo ci) {
        jr$checkFlight(ci);
    }

    @Unique
    private void jr$checkFlight(CallbackInfo ci) {
        if (!((Object) this instanceof ThrownEnderpearl pearl) || !(pearl.level() instanceof ServerLevel)) return;
        if (pearl.isRemoved()) {
            ci.cancel();
        } else if (BoundaryPearls.pending(pearl)
                || !DemonBoundary.allowsMove(pearl, pearl.getDeltaMovement(), pearl.getYRot())) {
            BoundaryPearls.refuse(pearl);
            ci.cancel();
        }
    }
}
