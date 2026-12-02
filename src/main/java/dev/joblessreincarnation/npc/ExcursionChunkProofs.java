package dev.joblessreincarnation.npc;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Disk status observations have a different lifetime from region tickets. Only a server tick
 * consumes them; an I/O completion by itself can never request a chunk or add a ticket. */
final class ExcursionChunkProofs {
    enum Status { FULL, PENDING, ABSENT }
    record Counts(int pending, int cached, long started) {}
    private record Cell(ResourceKey<Level> level, ChunkPos pos) {}
    private record Result(boolean full, long expires) {}
    private static final class Scan {
        final CompletableFuture<Boolean> result;
        final long requestedAt;
        boolean valid = true;
        Scan(CompletableFuture<Boolean> result, long requestedAt) {
            this.result = result;
            this.requestedAt = requestedAt;
        }
    }

    static final int MAX_PENDING = 16, MAX_CACHED = 384;
    private static final int FULL_TTL = 12_000, MISS_TTL = 100;
    private static final Map<ServerLevel,ExcursionChunkProofs> WORLDS = new WeakHashMap<>();
    private final Map<Cell,Scan> pending = new HashMap<>();
    private final LinkedHashMap<Cell,Result> cache = new LinkedHashMap<>(128,.75f,true);
    private long lastTick = Long.MIN_VALUE, starts;
    private int issued;

    static ExcursionChunkProofs forWorld(ServerLevel world) {
        return WORLDS.computeIfAbsent(world, unused -> new ExcursionChunkProofs());
    }
    static Counts counts(ServerLevel world) {
        var p = WORLDS.get(world);
        return p == null ? new Counts(0,0,0) : p.counts();
    }
    Counts counts() { return new Counts(pending.size(),cache.size(),starts); }
    static void forget(ServerLevel level) {
        var world = level.getServer().overworld();
        if (level == world) { WORLDS.remove(world); return; }
        var p = WORLDS.get(world);
        if (p != null) {
            p.cache.keySet().removeIf(k -> k.level.equals(level.dimension()));
            p.pending.forEach((key, scan) -> { if (key.level.equals(level.dimension())) scan.valid = false; });
        }
    }

    private void collect(long now) {
        if (now == lastTick) return;
        if (now < lastTick) {
            cache.clear();
            pending.values().forEach(scan -> scan.valid = false);
        }
        lastTick = now;
        issued = 0;
        if (now % MISS_TTL == 0) cache.values().removeIf(value -> value.expires <= now);
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var scan = e.getValue();
            if (!scan.result.isDone()) continue;
            if (scan.valid) {
                boolean full = scan.result.getNow(false);
                // A window may have closed long before this result is consumed.
                if (now - scan.requestedAt < (full ? FULL_TTL : MISS_TTL))
                    remember(e.getKey(),full,scan.requestedAt);
            }
            it.remove();
        }
    }
    private void remember(Cell cell, boolean full, long now) {
        cache.put(cell,new Result(full,now + (full ? FULL_TTL : MISS_TTL)));
        if (cache.size() > MAX_CACHED) cache.pollFirstEntry();
    }

    Status halo(ServerLevel level, ChunkPos centre, int radius, long now) {
        return halo(level.dimension(),centre,radius,now,pos -> {
            var holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(pos.toLong());
            return holder != null && holder.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk;
        },pos -> {
            var status = new CollectFields(new FieldSelector(StringTag.TYPE,"Status"));
            return level.getChunkSource().chunkScanner().scanChunk(pos,status).thenApply(unused -> {
                if (!(status.getResult() instanceof CompoundTag tag)) return false;
                String name = tag.getString("Status");
                return name.equals("minecraft:full") || name.equals("full");
            });
        });
    }

    Status halo(ResourceKey<Level> dimension, ChunkPos centre, int radius, long now,
                Predicate<ChunkPos> loadedFull, Function<ChunkPos,CompletableFuture<Boolean>> scan) {
        collect(now);
        boolean complete = true;
        for (int dx=-radius; dx<=radius; dx++) for (int dz=-radius; dz<=radius; dz++) {
            var pos = new ChunkPos(centre.x+dx,centre.z+dz);
            if (loadedFull.test(pos)) continue;
            var key = new Cell(dimension,pos);
            var known = cache.get(key);
            if (known != null && known.expires > now) {
                if (!known.full) return Status.ABSENT;
                continue;
            }
            complete = false;
            if (pending.size() < MAX_PENDING && issued < MAX_PENDING && !pending.containsKey(key)) {
                issued++;
                starts++;
                try {
                    var future = scan.apply(pos).exceptionally(error -> false);
                    pending.put(key,new Scan(future,now));
                } catch (RuntimeException rejected) {
                    remember(key,false,now);
                    return Status.ABSENT;
                }
            }
        }
        return complete ? Status.FULL : Status.PENDING;
    }
}
