package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ChorusFruitItem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChorusFruitItem.class)
abstract class ChorusFruitBoundaryMixin {
    @WrapOperation(method = "finishUsingItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;stopRiding()V"))
    private void jr$deferDismount(LivingEntity eater, Operation<Void> original) {
        if (!DemonBoundary.active(eater.level())) original.call(eater);
    }

    @WrapOperation(method = "finishUsingItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;randomTeleport(DDDZ)Z"))
    private boolean jr$checkChorusCandidate(LivingEntity eater, double x, double y, double z, boolean broadcast,
            Operation<Boolean> original) {
        if (!DemonBoundary.active(eater.level())) return original.call(eater, x, y, z, broadcast);
        if (!DemonBoundary.allowsArrival((ServerLevel) eater.level(), eater, new Vec3(x, y, z), 0)) {
            DemonBoundary.notifyTraveler(eater);
            return false;
        }
        if (eater.isPassenger()) eater.stopRiding();
        return original.call(eater, x, y, z, broadcast);
    }
}
