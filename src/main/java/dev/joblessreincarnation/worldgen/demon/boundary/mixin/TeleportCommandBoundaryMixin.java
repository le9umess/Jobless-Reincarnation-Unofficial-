package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import java.util.Collection;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.TeleportCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TeleportCommand.class)
abstract class TeleportCommandBoundaryMixin {
    @Unique
    private static final SimpleCommandExceptionType JR$SEALED = new SimpleCommandExceptionType(
            Component.translatable(DemonBoundary.BLOCKED));

    @Inject(method = "teleportToPos", at = @At("HEAD"))
    private static void jr$checkCoordinateBatch(CommandSourceStack source, Collection<? extends Entity> players,
            ServerLevel target, Coordinates coordinates, Coordinates rotation, @Coerce Object facing,
            CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
        if (!DemonBoundary.active(target)) return;
        jr$checkAll(target, coordinates.getPosition(source), players);
    }

    @Inject(method = "teleportToEntity", at = @At("HEAD"))
    private static void jr$checkEntityBatch(CommandSourceStack source, Collection<? extends Entity> players,
            Entity target, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
        ServerLevel world = (ServerLevel) target.level();
        if (DemonBoundary.active(world)) jr$checkAll(world, target.position(), players);
    }

    @WrapOperation(method = "performTeleport", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z"))
    private static boolean jr$checkEventDestination(Entity entity, ServerLevel target, double x, double y, double z,
            Set<RelativeMovement> relative, float yaw, float pitch, Operation<Boolean> original) throws CommandSyntaxException {
        if (!DemonBoundary.allowsArrival(target, entity, new Vec3(x, y, z), 0)) throw JR$SEALED.create();
        return original.call(entity, target, x, y, z, relative, yaw, pitch);
    }

    @Unique
    private static void jr$checkAll(ServerLevel world, Vec3 target, Collection<? extends Entity> entities)
            throws CommandSyntaxException {
        for (Entity entity : entities) {
            if (!DemonBoundary.allowsArrival(world, entity, target, 0)) throw JR$SEALED.create();
        }
    }
}
