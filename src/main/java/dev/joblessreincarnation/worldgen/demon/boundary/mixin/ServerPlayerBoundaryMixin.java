package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.core.BlockPos;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerBoundaryMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getSharedSpawnPos()Lnet/minecraft/core/BlockPos;"))
    private static BlockPos jr$readConstructorSpawnSafely(ServerLevel world, Operation<BlockPos> original) {
        return DemonBoundary.spawnWithoutLockRead(world);
    }

    @Inject(method = "adjustSpawnLocation", at = @At("HEAD"), cancellable = true)
    private void jr$checkSpawnSearch(ServerLevel world, BlockPos start, CallbackInfoReturnable<BlockPos> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (DemonBoundary.allowsSpawnSearchFrom(world, player, start)) return;
        cir.setReturnValue(DemonBoundary.loadedHome(world, player).map(BlockPos::containing).orElse(start));
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true)
    private void jr$checkDestinationBeforeTicket(ServerLevel target, double x, double y, double z,
            Set<RelativeMovement> relative, float yaw, float pitch, CallbackInfoReturnable<Boolean> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (DemonBoundary.allowsArrival(target, player, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyPlayer(player);
        cir.setReturnValue(false);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V",
            at = @At("HEAD"), cancellable = true)
    private void jr$checkDirectDestination(ServerLevel target, double x, double y, double z,
            float yaw, float pitch, CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (DemonBoundary.allowsArrival(target, player, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyPlayer(player);
        ci.cancel();
    }

    @Inject(method = "changeDimension", at = @At("HEAD"), cancellable = true)
    private void jr$checkPlayerTransition(DimensionTransition target, CallbackInfoReturnable<Entity> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (DemonBoundary.allowsArrival(target.newLevel(), player, target.pos(), 0)) return;
        DemonBoundary.notifyPlayer(player);
        cir.setReturnValue(null);
    }

    @Inject(method = "changeDimension", at = @At("RETURN"))
    private void jr$clearOldSupport(DimensionTransition target, CallbackInfoReturnable<Entity> cir) {
        // The old support comes from the source level and must not be used for a block read in the new one.
        if (cir.getReturnValue() instanceof ServerPlayer player && DemonBoundary.active(player.level())) {
            player.mainSupportingBlockPos = Optional.empty();
        }
    }

    @Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("HEAD"), cancellable = true)
    private void jr$screenBedBeforeBlockAccess(boolean keepInventory, DimensionTransition.PostDimensionTransition post,
            CallbackInfoReturnable<DimensionTransition> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        ServerLevel overworld = player.serverLevel().getServer().overworld();
        BlockPos bed = player.getRespawnPosition();
        ServerLevel bedLevel = player.serverLevel().getServer().getLevel(player.getRespawnDimension());
        boolean blocked = bed != null && bedLevel != null
                && !DemonBoundary.prepareBedSearch(bedLevel, bed, player);
        if (blocked) {
            // A sealed bed still belongs to the player.
            DemonBoundary.notifyPlayer(player);
            cir.setReturnValue(DemonBoundary.respawnFallback(player, overworld, post, false).orElse(null));
        } else if ((bed == null || bedLevel == null) && !DemonBoundary.allowsSpawnSearch(overworld, player)) {
            cir.setReturnValue(DemonBoundary.respawnFallback(player, overworld, post, false).orElse(null));
        }
    }

    @WrapOperation(method = "findRespawnPositionAndUseSpawnBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/portal/DimensionTransition;missingRespawnBlock(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/portal/DimensionTransition$PostDimensionTransition;)Lnet/minecraft/world/level/portal/DimensionTransition;"))
    private DimensionTransition jr$screenDefaultSpawnSearch(ServerLevel world, Entity player,
            DimensionTransition.PostDimensionTransition post, Operation<DimensionTransition> original) {
        if (DemonBoundary.allowsSpawnSearch(world, player)) return original.call(world, player, post);
        return DemonBoundary.respawnFallback((ServerPlayer) player, world, post, true).orElse(null);
    }

    @Inject(method = "setCamera", at = @At("HEAD"), cancellable = true)
    private void jr$checkCameraTarget(Entity target, CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        while (target instanceof PartEntity<?> part) target = part.getParent();
        if (target == null || target == player || !(target.level() instanceof ServerLevel world)
                || DemonBoundary.allowsArrival(world, player, target.position(), 0)) return;
        DemonBoundary.notifyPlayer(player);
        ci.cancel();
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;getCamera()Lnet/minecraft/world/entity/Entity;",
            ordinal = 0))
    private void jr$releaseCameraBeforeFollowing(CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        Entity camera = player.getCamera();
        if (camera != player && camera.level() instanceof ServerLevel world
                && !DemonBoundary.allowsArrival(world, player, camera.position(), 0)) {
            player.setCamera(player);
            DemonBoundary.notifyPlayer(player);
        }
    }
}
