package dev.joblessreincarnation.npc;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/** Short-lived return-only tickets. No persistent forced chunks and no synchronous reads of absent terrain. */
final class ExcursionReturnTickets {
    private static final TicketType<UUID> TYPE = TicketType.create("jr_excursion_return", UUID::compareTo, 100);
    // A level-30 centre runs its 3x3 neighbourhood, including the side cells of a diagonal crossing.
    private static final int DISTANCE = 3;
    private record Centre(ResourceKey<Level> dimension, ChunkPos chunk) {}
    private final Set<Centre> held = new HashSet<>();
    private final Centre[] footGuards = new Centre[2];
    private final UUID owner;
    private long lastRefresh = Long.MIN_VALUE;

    ExcursionReturnTickets(UUID owner) { this.owner = owner; }
    int count() { return held.size(); }

    /** Two actor slots keep their previous proven support while a replacement centre is loading.
     * At capacity only speculative lookahead may be evicted to make room for a new foot lease. */
    void refresh(ServerLevel overworld, @Nullable GlobalPos teacher, @Nullable GlobalPos horse, List<GlobalPos> next) {
        long now = overworld.getGameTime();
        if (lastRefresh != Long.MIN_VALUE && (now < lastRefresh || now-lastRefresh >= 100)) {
            close(overworld);
        }
        lastRefresh = now;
        GlobalPos[] actors = {teacher,horse};
        Set<Centre> protectedFeet = new HashSet<>();
        for (int i=0;i<actors.length;i++) {
            if (actors[i] == null) footGuards[i] = null;
            else protectedFeet.add(centre(actors[i]));
            if (footGuards[i] != null) protectedFeet.add(footGuards[i]);
        }
        for (int i=0;i<actors.length;i++) {
            if (actors[i] == null) continue;
            Centre requested = centre(actors[i]);
            var level = overworld.getServer().getLevel(requested.dimension);
            if (level == null || !acquire(overworld,level,requested,protectedFeet)) continue;
            if (footGuards[i] == null || entityTicking(level,actors[i])) footGuards[i] = requested;
        }
        Set<Centre> desired = new LinkedHashSet<>();
        for (Centre guard : footGuards) if (guard != null) desired.add(guard);
        for (GlobalPos at : actors) if (at != null) desired.add(centre(at));
        for (GlobalPos point : next) {
            if (desired.size() >= 4) break;
            if (point != null) desired.add(centre(point));
        }
        held.removeIf(at -> {
            if (desired.contains(at)) return false;
            remove(overworld,at);
            return true;
        });
        for (Centre at : desired) {
            var level = overworld.getServer().getLevel(at.dimension);
            if (level != null && acquire(overworld,level,at,desired))
                level.getChunkSource().addRegionTicket(TYPE,at.chunk,DISTANCE,owner,false); // renew the TTL
        }
    }

    private static Centre centre(GlobalPos at) { return new Centre(at.dimension(),new ChunkPos(at.pos())); }
    static boolean entityTicking(ServerLevel level, GlobalPos at) {
        var holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(new ChunkPos(at.pos()).toLong());
        var ready = holder == null ? null : holder.getEntityTickingChunkFuture().getNow(null);
        return ready != null && ready.isSuccess() && level.isPositionEntityTicking(at.pos());
    }
    private boolean acquire(ServerLevel overworld, ServerLevel level, Centre at, Set<Centre> keep) {
        if (held.contains(at)) return true;
        if (proof(overworld,at) != ExcursionChunkProofs.Status.FULL) return false;
        if (held.size() >= 4) {
            Centre spare = held.stream().filter(c -> !keep.contains(c)).findFirst().orElse(null);
            if (spare == null) return false;
            remove(overworld,spare);
            held.remove(spare);
        }
        level.getChunkSource().addRegionTicket(TYPE,at.chunk,DISTANCE,owner,false);
        held.add(at);
        return true;
    }

    private ExcursionChunkProofs.Status proof(ServerLevel world,Centre at) {
        if (held.contains(at)) return ExcursionChunkProofs.Status.FULL;
        var level = world.getServer().getLevel(at.dimension);
        return level == null ? ExcursionChunkProofs.Status.ABSENT
                : ExcursionChunkProofs.forWorld(world).halo(level,at.chunk,DISTANCE,world.getGameTime());
    }
    void preprove(ServerLevel world, List<GlobalPos> endpoints) {
        for (var point : endpoints) proof(world,centre(point));
    }
    /** Probe leases are all-or-none. Do not wake one half when the other is missing or still being read. */
    ExcursionChunkProofs.Status probe(ServerLevel world, List<GlobalPos> points) {
        Set<Centre> wanted = new LinkedHashSet<>();
        for (var point : points) wanted.add(centre(point));
        if (wanted.isEmpty() || wanted.size() > 4) { close(world); return ExcursionChunkProofs.Status.ABSENT; }
        if (!wanted.containsAll(held)) close(world);
        var status = ExcursionChunkProofs.Status.FULL;
        for (var at : wanted) {
            var result = proof(world,at);
            if (result == ExcursionChunkProofs.Status.ABSENT) { close(world); return result; }
            if (result == ExcursionChunkProofs.Status.PENDING) status = result;
        }
        if (status != ExcursionChunkProofs.Status.FULL) { close(world); return status; }
        for (var at : wanted) {
            if (held.add(at) || world.getGameTime()%20 == 0)
                world.getServer().getLevel(at.dimension).getChunkSource().addRegionTicket(TYPE,at.chunk,DISTANCE,owner,false);
        }
        return status;
    }
    static ExcursionChunkProofs.Counts proofCounts(ServerLevel overworld) { return ExcursionChunkProofs.counts(overworld); }

    private void remove(ServerLevel overworld, Centre centre) {
        var level = overworld.getServer().getLevel(centre.dimension);
        if (level != null) level.getChunkSource().removeRegionTicket(TYPE, centre.chunk, DISTANCE, owner, false);
    }
    /** Drop the departing actor's leases without interrupting the surviving actor's foot or next step. */
    void releaseActor(ServerLevel world, int slot, @Nullable GlobalPos otherFoot, @Nullable GlobalPos otherNext) {
        footGuards[slot] = null;
        Set<Centre> keep = new HashSet<>();
        if (footGuards[1-slot] != null) keep.add(footGuards[1-slot]);
        if (otherFoot != null) keep.add(centre(otherFoot));
        if (otherNext != null) keep.add(centre(otherNext));
        held.removeIf(at -> {
            if (keep.contains(at)) return false;
            remove(world,at);
            return true;
        });
    }
    void close(ServerLevel overworld) {
        for (Centre centre : held) remove(overworld, centre);
        held.clear();
        footGuards[0] = footGuards[1] = null;
        lastRefresh = Long.MIN_VALUE;
    }
}
