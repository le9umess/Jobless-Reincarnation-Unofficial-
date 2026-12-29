package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class LivingEntityBoundaryMixin {
    @Inject(method = "randomTeleport", at = @At("HEAD"), cancellable = true)
    private void jr$checkRandomDestination(double x, double y, double z, boolean effects,
            CallbackInfoReturnable<Boolean> cir) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!(entity.level() instanceof ServerLevel level)
                || DemonBoundary.allowsArrival(level, entity, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyTraveler(entity);
        cir.setReturnValue(false);
    }

    @WrapOperation(method = "dismountVehicle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getDismountLocationForPassenger(Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 jr$checkDismountSearch(Entity vehicle, LivingEntity passenger, Operation<Vec3> original) {
        if (vehicle.level() instanceof ServerLevel level && DemonBoundary.carriesPlayer(passenger)
                && !DemonBoundary.allowsArrival(level, passenger, vehicle.position(), 3)) return passenger.position();
        return original.call(vehicle, passenger);
    }
}
