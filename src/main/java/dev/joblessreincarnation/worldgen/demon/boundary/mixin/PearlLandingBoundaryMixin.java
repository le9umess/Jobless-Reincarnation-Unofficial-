package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.BoundaryPearls;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThrownEnderpearl.class)
abstract class PearlLandingBoundaryMixin {
    @Inject(method = "onHit", at = @At("HEAD"), cancellable = true)
    private void jr$checkLandingBeforeDismount(HitResult hit, CallbackInfo ci) {
        ThrownEnderpearl pearl = (ThrownEnderpearl) (Object) this;
        if (pearl.level() instanceof ServerLevel target && pearl.getOwner() instanceof ServerPlayer player
                && !DemonBoundary.allowsArrival(target, player, pearl.position(), 0)) {
            BoundaryPearls.refuse(pearl);
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void jr$finishPendingRefund(CallbackInfo ci) {
        ThrownEnderpearl pearl = (ThrownEnderpearl) (Object) this;
        if (pearl.level() instanceof ServerLevel && BoundaryPearls.pending(pearl)) {
            BoundaryPearls.refuse(pearl);
            ci.cancel();
        }
    }

    @WrapOperation(method = "onHit", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/ThrownEnderpearl;discard()V"))
    private void jr$retainPendingRefund(ThrownEnderpearl pearl, Operation<Void> original) {
        if (!BoundaryPearls.pending(pearl)) original.call(pearl);
    }

    @WrapOperation(method = "onHit", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;unRide()V"))
    private void jr$deferDismount(Entity owner, Operation<Void> original) {
        ThrownEnderpearl pearl = (ThrownEnderpearl) (Object) this;
        if (!(owner instanceof ServerPlayer) || !DemonBoundary.active(pearl.level())) original.call(owner);
    }

    @WrapOperation(method = "onHit", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/event/EventHooks;onEnderPearlLand(Lnet/minecraft/server/level/ServerPlayer;DDDLnet/minecraft/world/entity/projectile/ThrownEnderpearl;FLnet/minecraft/world/phys/HitResult;)Lnet/neoforged/neoforge/event/entity/EntityTeleportEvent$EnderPearl;"))
    private EntityTeleportEvent.EnderPearl jr$checkAdjustedLanding(ServerPlayer player, double x, double y, double z,
            ThrownEnderpearl pearl, float damage, HitResult hit, Operation<EntityTeleportEvent.EnderPearl> original) {
        EntityTeleportEvent.EnderPearl event = original.call(player, x, y, z, pearl, damage, hit);
        if (event.isCanceled() || !(pearl.level() instanceof ServerLevel target) || !DemonBoundary.active(target)) return event;
        if (!DemonBoundary.allowsArrival(target, player, event.getTarget(), 0)) {
            event.setCanceled(true);
            BoundaryPearls.refuse(pearl);
        } else if (player.isPassenger()) {
            player.unRide();
        }
        return event;
    }
}
