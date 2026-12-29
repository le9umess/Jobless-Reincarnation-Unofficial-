package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.SetWorldSpawnCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SetWorldSpawnCommand.class)
abstract class WorldSpawnCommandBoundaryMixin {
    @Unique
    private static final SimpleCommandExceptionType JR$SEALED = new SimpleCommandExceptionType(
            Component.translatable(DemonBoundary.BLOCKED));

    @Inject(method = "setSpawn", at = @At("HEAD"))
    private static void jr$checkSpawnBeforeStartTicket(CommandSourceStack source, BlockPos pos, float angle,
            CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
        if (!DemonBoundary.allowsSpawnChange(source.getLevel(), pos)) throw JR$SEALED.create();
    }
}
