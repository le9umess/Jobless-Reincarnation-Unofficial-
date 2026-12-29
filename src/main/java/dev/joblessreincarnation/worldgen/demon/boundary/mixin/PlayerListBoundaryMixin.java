package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
abstract class PlayerListBoundaryMixin {
    @Inject(method = "placeNewPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;setServerLevel(Lnet/minecraft/server/level/ServerLevel;)V"),
            cancellable = true)
    private void jr$checkSavedArrival(Connection connection, ServerPlayer player, CommonListenerCookie cookie,
            CallbackInfo ci, @Local(index = 7) Optional<CompoundTag> saved, @Local(index = 10) ServerLevel world) {
        if (!DemonBoundary.active(world)) return;
        CompoundTag vehicle = saved.filter(tag -> tag.contains("RootVehicle", Tag.TAG_COMPOUND))
                .map(tag -> tag.getCompound("RootVehicle").getCompound("Entity")).orElse(null);
        boolean hasSavedPosition = saved.filter(tag -> tag.getList("Pos", Tag.TAG_DOUBLE).size() == 3).isPresent();
        if (!hasSavedPosition && !DemonBoundary.allowsSpawnSearch(world, player)) {
            Optional<DimensionTransition> rescue = DemonBoundary.respawnFallback(player, world, DimensionTransition.DO_NOTHING, false);
            if (rescue.isEmpty()) {
                connection.disconnect(Component.translatable(DemonBoundary.BLOCKED));
                ci.cancel();
                return;
            }
            Vec3 pos = rescue.get().pos();
            player.setPos(pos.x(), pos.y(), pos.z());
        }
        if (!DemonBoundary.allowsArrival(world, player, player.position(), 0)
                || vehicle != null && !jr$allowsSavedVehicle(world, vehicle)) {
            // Login has not added the player or deserialized the vehicle into the world yet.
            connection.disconnect(Component.translatable(DemonBoundary.BLOCKED));
            ci.cancel();
        }
    }

    @Unique
    private static boolean jr$allowsSavedVehicle(ServerLevel level, CompoundTag tag) {
        Optional<EntityType<?>> type = EntityType.by(tag);
        ListTag position = tag.getList("Pos", Tag.TAG_DOUBLE);
        if (type.isEmpty() || position.size() != 3) return false;
        Vec3 at = new Vec3(position.getDouble(0), position.getDouble(1), position.getDouble(2));
        if (!Double.isFinite(at.x()) || !Double.isFinite(at.y()) || !Double.isFinite(at.z())) return false;
        var dimensions = type.get().getDimensions();
        // A serialized scale modifier can make the restored body larger than its entity type.
        for (Tag attribute : tag.getList("attributes", Tag.TAG_COMPOUND)) {
            if (attribute instanceof CompoundTag value && value.getString("id").endsWith("generic.scale")) {
                dimensions = dimensions.scale(16);
                break;
            }
        }
        if (!DemonWorlds.permits(level, dimensions.makeBoundingBox(at).inflate(2, 0, 2))) return false;
        for (Tag passenger : tag.getList("Passengers", Tag.TAG_COMPOUND)) {
            if (!(passenger instanceof CompoundTag child) || !jr$allowsSavedVehicle(level, child)) return false;
        }
        return true;
    }

    @WrapOperation(method = {"respawn", "sendLevelInfo"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getSharedSpawnPos()Lnet/minecraft/core/BlockPos;"))
    private BlockPos jr$readAdvertisedSpawnSafely(ServerLevel world, Operation<BlockPos> original) {
        return DemonBoundary.spawnWithoutLockRead(world);
    }

    @Inject(method = "respawn", at = @At("HEAD"), cancellable = true)
    private void jr$checkRespawnBeforeRemovingPlayer(ServerPlayer player, boolean keepInventory,
            Entity.RemovalReason reason, CallbackInfoReturnable<ServerPlayer> cir) {
        if (DemonBoundary.hasRespawnFallback(player)) return;
        DemonBoundary.notifyPlayer(player);
        cir.setReturnValue(player);
    }

    @WrapOperation(method = "respawn", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/event/entity/player/PlayerRespawnPositionEvent;getDimensionTransition()Lnet/minecraft/world/level/portal/DimensionTransition;"))
    private DimensionTransition jr$checkRewrittenRespawn(PlayerRespawnPositionEvent event,
            Operation<DimensionTransition> original, @Local(argsOnly = true) ServerPlayer player) {
        DimensionTransition requested = original.call(event);
        if (DemonBoundary.allowsArrival(requested.newLevel(), player, requested.pos(), 0)) return requested;
        DemonBoundary.notifyPlayer(player);
        DimensionTransition fallback = event.getOriginalDimensionTransition();
        event.setCopyOriginalSpawnPosition(!fallback.missingRespawnBlock());
        return fallback;
    }
}
