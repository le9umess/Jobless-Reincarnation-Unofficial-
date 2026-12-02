package dev.joblessreincarnation.npc;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * A disposable 7x7 region, independently observable through the storage worker and real distance
 * manager.
 */
final class ExcursionColdHalo {
    static final TicketType<UUID> PREPARE = TicketType.create("jr_cold_setup", UUID::compareTo);
    private static final Field TICKETS = ticketTable();

    final ServerLevel level;
    final ChunkPos centre;
    final BlockPos feet;
    final List<ChunkPos> columns = new ArrayList<>(49);
    final boolean incomplete;
    final UUID owner = UUID.randomUUID();
    boolean preparing;
    private CompletableFuture<Integer> diskCount;
    long firstRead = -1;
    int firstLoaded = -1, firstPrep = -1;

    ExcursionColdHalo(ServerLevel level, ChunkPos centre, boolean incomplete) {
        this.level = level;
        this.centre = centre;
        this.incomplete = incomplete;
        feet = centre.getMiddleBlockPosition(222);
        for (int x = -3; x <= 3; x++)
            for (int z = -3; z <= 3; z++) columns.add(new ChunkPos(centre.x + x, centre.z + z));
    }

    void prepare() {
        preparing = true;
        level.getChunkSource().addRegionTicket(PREPARE, centre, incomplete ? 2 : 3, owner);
        if (incomplete)
            for (var pos : columns.subList(0, 48))
                level.getChunkSource().addRegionTicket(PREPARE, pos, 0, owner);
    }

    void release() {
        if (!preparing) return;
        level.getChunkSource().removeRegionTicket(PREPARE, centre, incomplete ? 2 : 3, owner);
        if (incomplete)
            for (var pos : columns.subList(0, 48))
                level.getChunkSource().removeRegionTicket(PREPARE, pos, 0, owner);
        preparing = false;
    }

    int loaded() {
        int full = 0;
        for (var pos : columns) {
            var holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(pos.toLong());
            if (holder != null && holder.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk)
                full++;
        }
        return full;
    }

    boolean ready() {
        return loaded() == (incomplete ? 48 : 49)
                && level.isPositionEntityTicking(feet)
                && level.areEntitiesLoaded(centre.toLong());
    }

    boolean cold() {
        return loaded() == 0
                && !level.areEntitiesLoaded(centre.toLong())
                && !level.isPositionEntityTicking(feet);
    }

    boolean sectionReady() {
        var holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(centre.toLong());
        var ticking = holder == null ? null : holder.getEntityTickingChunkFuture().getNow(null);
        return ticking != null
                && ticking.isSuccess()
                && level.isPositionEntityTicking(feet)
                && level.areEntitiesLoaded(centre.toLong());
    }

    // Reading only Status through the region worker cannot request a ChunkHolder or a ticket.
    void readDisk() {
        List<CompletableFuture<Boolean>> reads = new ArrayList<>(49);
        for (var pos : columns) {
            var status = new CollectFields(new FieldSelector(StringTag.TYPE, "Status"));
            reads.add(
                    level.getChunkSource()
                            .chunkScanner()
                            .scanChunk(pos, status)
                            .thenApply(
                                    ignored ->
                                            status.getResult() instanceof CompoundTag nbt
                                                    && (nbt.getString("Status")
                                                                    .equals("minecraft:full")
                                                            || nbt.getString("Status")
                                                                    .equals("full"))));
        }
        diskCount =
                CompletableFuture.allOf(reads.toArray(CompletableFuture[]::new))
                        .thenApply(
                                ignored ->
                                        Math.toIntExact(
                                                reads.stream()
                                                        .filter(CompletableFuture::join)
                                                        .count()));
    }

    int diskFull() {
        return diskCount.getNow(-1);
    }

    private static Field ticketTable() {
        try {
            var field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    // Observe the engine-owned tickets rather than the gameplay service's accounting.
    @SuppressWarnings("unchecked")
    static int tickets(ServerLevel level, boolean preparation) {
        try {
            var manager = level.getChunkSource().chunkMap.getDistanceManager();
            var table = (Long2ObjectMap<? extends Iterable<Ticket<?>>>) TICKETS.get(manager);
            int count = 0;
            for (var set : table.values())
                for (var ticket : set) {
                    if (preparation
                            ? ticket.getType() == PREPARE
                            : ticket.getType().toString().startsWith("jr_excursion_")) count++;
                }
            return count;
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    static int allTickets(ServerLevel world, boolean preparation) {
        int count = 0;
        for (var level : world.getServer().getAllLevels()) count += tickets(level, preparation);
        return count;
    }
}
