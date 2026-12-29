package dev.joblessreincarnation.worldgen.demon.portal.mixin;

import dev.joblessreincarnation.worldgen.demon.portal.NetherGate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the vanilla purple portal. Lighting, the frame and other forms of travel stay vanilla. */
@Mixin(NetherPortalBlock.class)
abstract class NetherPortalBlockMixin {
    @Inject(method = "entityInside", at = @At("HEAD"), cancellable = true)
    private void jobless$beforeTimer(BlockState state, Level level, BlockPos pos, Entity entity, CallbackInfo ci) {
        if ((Object)this == Blocks.NETHER_PORTAL && level instanceof ServerLevel server
                && NetherGate.blocks(server, entity, pos, true)) ci.cancel();
    }

    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void jobless$beforeSearch(ServerLevel level, Entity entity, BlockPos pos,
                                      CallbackInfoReturnable<DimensionTransition> cir) {
        if ((Object)this == Blocks.NETHER_PORTAL && NetherGate.blocks(level, entity, pos, false)) {
            cir.setReturnValue(null);
        }
    }
}
