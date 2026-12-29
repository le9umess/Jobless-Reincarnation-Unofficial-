package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercises the transformed 1.21.1 unload callbacks without ever draining the live server queue. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChunkUnloadRetryGameTests {
    @GameTest(template = "empty", batch = "chunkUnloadRetry")
    public static void aReactivatedHolderCannotRequeueItsStaleUnload(GameTestHelper h)
            throws ReflectiveOperationException {
        var process = ChunkMap.class.getDeclaredMethod("processUnloads", BooleanSupplier.class);
        process.setAccessible(true);
        var map = isolatedMap();
        var updating = new Long2ObjectLinkedOpenHashMap<ChunkHolder>();
        var pending = new Long2ObjectLinkedOpenHashMap<ChunkHolder>();
        var visible = new Long2ObjectLinkedOpenHashMap<ChunkHolder>();
        var drops = new LongOpenHashSet();
        var queue = new ConcurrentLinkedQueue<Runnable>();
        bind(map, "updatingChunkMap", updating);
        bind(map, "pendingUnloads", pending);
        bind(map, "visibleChunkMap", visible);
        bind(map, "toDrop", drops);
        bind(map, "unloadQueue", queue);

        var pos = new ChunkPos(0, 0);
        long key = pos.toLong();
        var holder = new ChunkHolder(pos, ChunkLevel.MAX_LEVEL + 1, h.getLevel(), h.getLevel().getLightEngine(),
                (where, previous, next, assign) -> {}, (where, boundary) -> List.of());
        var sync = holder.getSaveSyncFuture();
        try {
            h.assertTrue(holder.isReadyForSaving() && holder.getGenerationRefCount() == 0
                    && sync.isDone() && !sync.isCompletedExceptionally(), "Start with a completed save and no claims");
            updating.put(key, holder);
            drops.add(key);

            // Vanilla processes its minimum drop batch even at zero budget. The queued
            // continuation must remain untouched until after the same holder is reused.
            process.invoke(map, (BooleanSupplier) () -> false);
            h.assertTrue(drops.isEmpty() && updating.isEmpty() && pending.get(key) == holder
                    && queue.size() == 1, "A genuine pending unload must schedule exactly one callback");

            // Only the map transition of updateChunkScheduling, without the global ticket event.
            var reused = pending.remove(key);
            reused.setTicketLevel(ChunkLevel.MAX_LEVEL);
            updating.put(key, reused);
            var claim = map.acquireGeneration(key);
            try {
                h.assertTrue(claim == holder && pending.isEmpty() && holder.getGenerationRefCount() == 1
                        && !holder.isReadyForSaving() && holder.getSaveSyncFuture() == sync && sync.isDone(),
                        "The old callback now targets a claimed, active holder with the same completed future");

                // One queued entry => vanilla's excess-queue allowance is zero. On the unpatched
                // game each poll replaces exactly one entry, so this always returns after eight.
                var budget = new BooleanSupplier() {
                    int remaining = 8;
                    @Override public boolean getAsBoolean() {
                        if (remaining == 0) return false;
                        remaining--;
                        return true;
                    }
                };
                process.invoke(map, budget);
                h.assertTrue(updating.get(key) == holder && pending.isEmpty() && drops.isEmpty()
                        && holder.getGenerationRefCount() == 1 && holder.getSaveSyncFuture() == sync,
                        "The retry must not unload the active holder, alter its save or release its claim");
                h.assertTrue(queue.isEmpty(), "Stale unload requeued after a bounded drain: remaining=" + queue.size());
            } finally {
                map.releaseGeneration(claim);
            }
            h.assertTrue(holder.isReadyForSaving() && holder.getGenerationRefCount() == 0,
                    "Only the generation owner releases the claim");
        } finally {
            // An unpatched failure may leave a self-rescheduling continuation. Never execute it.
            queue.clear();
            drops.clear();
            pending.clear();
            updating.clear();
            visible.clear();
        }
        h.succeed();
    }

    private static ChunkMap isolatedMap() throws ReflectiveOperationException {
        // The regular constructor opens region/POI storage and starts workers. Allocate only
        // a private receiver for the actual processUnloads and scheduleUnload implementations.
        var type = Class.forName("sun.misc.Unsafe");
        var field = type.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (ChunkMap) type.getMethod("allocateInstance", Class.class).invoke(field.get(null), ChunkMap.class);
    }

    private static void bind(ChunkMap receiver, String name, Object value) throws ReflectiveOperationException {
        var field = ChunkMap.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(receiver, value);
    }
}
