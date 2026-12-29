package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityBoundaryMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vec3 jr$checkProposedMotion(Vec3 motion) {
        return DemonBoundary.limitMove((Entity) (Object) this, motion);
    }

    // A collision can change the direction of travel. Check the final delta before setPosRaw can load a chunk.
    @ModifyExpressionValue(method = "move", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 jr$checkResolvedMotion(Vec3 motion) {
        return DemonBoundary.limitMove((Entity) (Object) this, motion);
    }

    @WrapOperation(method = "positionRider(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V"))
    private void jr$checkSeatMotion(Entity mount, Entity passenger, Entity.MoveFunction position, Operation<Void> original) {
        if (!DemonBoundary.active(mount.level()) || !DemonBoundary.carriesPlayer(mount)) {
            original.call(mount, passenger, position);
            return;
        }
        original.call(mount, passenger, (Entity.MoveFunction) (rider, x, y, z) -> {
            if (DemonBoundary.allowsMove(rider, new Vec3(x, y, z).subtract(rider.position()), rider.getYRot())) {
                position.accept(rider, x, y, z);
            } else {
                DemonBoundary.notifyTraveler(mount);
            }
        });
    }

    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;Z)Z", at = @At("HEAD"), cancellable = true)
    private void jr$checkMountingSeat(Entity mount, boolean force, CallbackInfoReturnable<Boolean> cir) {
        Entity passenger = (Entity) (Object) this;
        if (!(mount.level() instanceof ServerLevel world) || !DemonBoundary.active(world)
                || !DemonBoundary.carriesPlayer(passenger) && !DemonBoundary.carriesPlayer(mount)) return;
        // Preview the seat and leave room for vanilla to re-index occupied seats.
        Vec3 seat = mount.getPassengerRidingPosition(passenger);
        if (DemonBoundary.allowsArrival(world, passenger, seat, 1)) return;
        DemonBoundary.notifyTraveler(passenger);
        cir.setReturnValue(false);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true)
    private void jr$checkWorldTeleport(ServerLevel target, double x, double y, double z, Set<RelativeMovement> relative,
            float yaw, float pitch, CallbackInfoReturnable<Boolean> cir) {
        Entity entity = (Entity) (Object) this;
        if (DemonBoundary.allowsArrival(target, entity, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyTraveler(entity);
        cir.setReturnValue(false);
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void jr$checkLocalTeleport(double x, double y, double z, CallbackInfo ci) {
        Entity entity = (Entity) (Object) this;
        if (!(entity.level() instanceof ServerLevel world)
                || DemonBoundary.allowsArrival(world, entity, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyTraveler(entity);
        ci.cancel();
    }

    @Inject(method = "changeDimension", at = @At("HEAD"), cancellable = true)
    private void jr$checkTransition(DimensionTransition transition, CallbackInfoReturnable<Entity> cir) {
        Entity entity = (Entity) (Object) this;
        if (DemonBoundary.allowsArrival(transition.newLevel(), entity, transition.pos(), 0)) return;
        DemonBoundary.notifyTraveler(entity);
        cir.setReturnValue(null);
    }
}
