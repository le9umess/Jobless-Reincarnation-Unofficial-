package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import java.util.Collection;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.SpreadPlayersCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SpreadPlayersCommand.class)
abstract class SpreadPlayersBoundaryMixin {
    @Unique
    private static final SimpleCommandExceptionType JR$SEALED = new SimpleCommandExceptionType(
            Component.translatable(DemonBoundary.BLOCKED));

    @Inject(method = "spreadPlayers", at = @At("HEAD"))
    private static void jr$checkSpreadArea(CommandSourceStack source, Vec2 center, float spreadDistance,
            float maxRange, int maxHeight, boolean respectTeams, Collection<? extends Entity> targets,
            CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
        ServerLevel level = source.getLevel();
        if (!DemonBoundary.active(level)) return;
        for (Entity entity : targets) {
            // All candidate columns must be legal before vanilla searches for a floor.
            if (!DemonBoundary.allowsArrival(level, entity, new Vec3(center.x, entity.getY(), center.y), maxRange + 1)) {
                throw JR$SEALED.create();
            }
        }
    }

    @WrapOperation(method = "setPlayerPositions", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z"))
    private static boolean jr$checkEventDestination(Entity entity, ServerLevel target, double x, double y, double z,
            Set<RelativeMovement> relative, float yaw, float pitch, Operation<Boolean> original) throws CommandSyntaxException {
        if (!DemonBoundary.allowsArrival(target, entity, new Vec3(x, y, z), 0)) throw JR$SEALED.create();
        return original.call(entity, target, x, y, z, relative, yaw, pitch);
    }
}
