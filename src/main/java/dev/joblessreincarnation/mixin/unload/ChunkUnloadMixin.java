package dev.joblessreincarnation.mixin.unload;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** An unload queued before a ticket was refreshed no longer owns the active holder. */
@Mixin(ChunkMap.class)
abstract class ChunkUnloadMixin {
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;

    // Both the initial request and the queued retry run on the server thread. Vanilla
    // removes (pos, holder) before saving. Check that same identity before retrying:
    // a completed save future and a new generation claim can otherwise keep adding
    // the stale callback to a queue that shutdown drains without a time budget.
    @Inject(method = "scheduleUnload(JLnet/minecraft/server/level/ChunkHolder;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void jobless$dropStaleUnload(long pos, ChunkHolder holder, CallbackInfo ci) {
        if (pendingUnloads.get(pos) != holder) ci.cancel();
    }
}
