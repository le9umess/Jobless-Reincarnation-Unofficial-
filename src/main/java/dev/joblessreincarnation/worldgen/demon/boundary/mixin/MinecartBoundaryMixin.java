package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractMinecart.class)
abstract class MinecartBoundaryMixin {
    @WrapOperation(method = "moveAlongTrack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/vehicle/AbstractMinecart;setPos(DDD)V"))
    private void jr$checkRailAlignment(AbstractMinecart cart, double x, double y, double z, Operation<Void> original) {
        if (!DemonBoundary.carriesPlayer(cart)
                || DemonBoundary.allowsMove(cart, new Vec3(x, y, z).subtract(cart.position()), cart.getYRot())) {
            original.call(cart, x, y, z);
        } else {
            cart.setDeltaMovement(DemonBoundary.limitMove(cart, cart.getDeltaMovement()));
            DemonBoundary.notifyTraveler(cart);
        }
    }
}
