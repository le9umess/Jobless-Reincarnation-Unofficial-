package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.music.MusicRegions;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.ChapterJourney;
import dev.joblessreincarnation.roa.ChapterSeats;
import dev.joblessreincarnation.roa.TurningPointScene;
import dev.joblessreincarnation.roa.VoyageEstate;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.TeleportState;
import dev.joblessreincarnation.worldgen.demon.VoyagePass.Place;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One bounded camp lease for a party. Never synthesize an arrival from the client presentation state. */
public final class ChapterTransit implements AutoCloseable {
    private static final TicketType<UUID> TICKET = TicketType.create("jr_chapter_camp", UUID::compareTo, 420);
    private static final int WAIT = 400;
    private static final int ACK = 100;
    private static final Map<ServerPlayer, Leg> PENDING = new IdentityHashMap<>();
    public enum Status { WAITING, READY, FAILED }
    private final ServerLevel level;
    private final UUID session;
    private final UUID ticket = UUID.randomUUID();
    private final BlockPos centre;
    private final ChunkPos region;
    private final long started;
    private long refreshed;
    private DemonLedger.Snapshot snapshot;
    private boolean closed;
    private Map<UUID, Vec3> seats = Map.of();

    private ChapterTransit(ServerLevel level, UUID session, DemonLedger.Snapshot snapshot) {
        this.level = level;
        this.session = session;
        this.snapshot = snapshot;
        centre = BlockPos.containing(VoyageLanding.campSpots(snapshot.atlas()).getFirst().feet());
        region = new ChunkPos(centre);
        started = refreshed = now();
        level.getChunkSource().addRegionTicket(TICKET, region, 3, ticket, false);
    }

    public static @Nullable ChapterTransit prepare(ServerLevel level, UUID session, boolean resume) {
        if (level != level.getServer().overworld() || !level.getServer().isSameThread()) return null;
        var record = DemonWorlds.snapshot(level);
        if (record == null || record.open() != resume || !record.atlas().hasRoom()) return null;
        return new ChapterTransit(level, session, record);
    }

    private long now() { return level.getGameTime(); }

    private boolean loaded() {
        var source = level.getChunkSource();
        for (int x = (centre.getX()-9) >> 4; x <= (centre.getX()+9) >> 4; x++)
            for (int z = (centre.getZ()-9) >> 4; z <= (centre.getZ()+9) >> 4; z++)
                if (source.getChunkNow(x,z) == null || !level.areEntitiesLoaded(ChunkPos.asLong(x,z))
                        || !level.isPositionEntityTicking(new BlockPos(x<<4,centre.getY(),z<<4))) return false;
        return true;
    }

    /** Refresh the chunk ticket even if every attendee is still waiting to respawn.
     * Terrain availability and seats are verified separately before any movement. */
    public boolean maintain() {
        if (closed || now() < started || snapshot != DemonWorlds.snapshot(level)) return false;
        if (now() - refreshed > 180) {
            level.getChunkSource().addRegionTicket(TICKET, region, 3, ticket, false);
            refreshed = now();
        }
        return true;
    }

    /** Survey while the countdown still owns the party. Missing places remain unready until
     * the ballot deadline, when only a forced ballot may retain just the safe subset. */
    public Set<UUID> capacity(List<ServerPlayer> candidates) {
        if (!maintain() || candidates.isEmpty() || !loaded()
                || !VoyageLanding.stamped(level, snapshot, centre.north(3))) return Set.of();
        seats = ChapterSeats.camp(level, centre, candidates);
        return seats.keySet();
    }

    public boolean keepAlive() {
        return maintain() && loaded() && VoyageLanding.stamped(level, snapshot, centre.north(3));
    }

    public Status poll(List<ServerPlayer> party) {
        if (!maintain() || party.isEmpty()) return Status.FAILED;
        if (!loaded()) return now() - started < WAIT ? Status.WAITING : Status.FAILED;
        if (!VoyageLanding.stamped(level, snapshot, centre.north(3))) return Status.FAILED;
        if (seats.isEmpty()) seats = ChapterSeats.camp(level, centre, party);
        return check(party) ? Status.READY : Status.FAILED;
    }

    public boolean check(List<ServerPlayer> party) {
        if (!keepAlive()) return false;
        for (var player : party) {
            var feet = seats.get(player.getUUID());
            if (feet == null || !VoyageLanding.safe(level, player, destination(feet))) return false;
        }
        return !party.isEmpty();
    }

    /** Re-evaluate the entire group after a legal seat became occupied, never just one conflicting slot. */
    public boolean reassign(List<ServerPlayer> party) {
        seats = Map.of();
        return poll(party) == Status.READY;
    }

    private Place destination(Vec3 feet) {
        return arrivalView(centre, feet);
    }

    /** Frame the seated pair on the native arrival packet only. Distant lanes need less tilt. */
    static Place arrivalView(BlockPos centre, Vec3 feet) {
        var fire = centre.north(3).getBottomCenter();
        double dx = fire.x - feet.x, dz = fire.z - feet.z;
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90F;
        // Standing eyes are 1.62 high. Aim between the hearth and the seated faces at about 0.70.
        float pitch = (float) Math.toDegrees(Math.atan2(.92, Math.hypot(dx, dz)));
        return new Place(feet, yaw, pitch);
    }

    /** Write ahead the exact audience. Only the verified OPEN identity makes that journal visible. */
    public boolean commit(ServerPlayer owner, List<ServerPlayer> party, boolean forced) throws IOException {
        if (snapshot.open() || !check(party)) return false;
        var ids = party.stream().map(ServerPlayer::getUUID).toList();
        if (!ChapterJourney.approved(owner, session, ids, forced)) return false;
        var before = snapshot;
        var receipt = new DemonLedger.Departure(session, owner.getUUID(), forced, ids,
                BlockPos.containing(seats.get(owner.getUUID())));
        FirstArrival.stage(level.getServer().getWorldPath(LevelResource.ROOT).resolve("data"), before, receipt);
        if (!ChapterJourney.approved(owner, session, ids, forced) || !check(party)
                || !DemonWorlds.open(level, before, receipt)) return false;
        snapshot = DemonWorlds.snapshot(level);
        // Publish the irreversible transition before sending notifications or writing personal data.
        ChapterJourney.committed(owner, session);
        VoyageEstate.opened(level);
        for (var p : List.copyOf(level.getServer().getPlayerList().getPlayers())) {
            if (p.isFakePlayer()) continue;
            MusicRegions.opened(p);
            PlayerDiary.sync(p);
        }
        return true;
    }

    /** Persist every personal intent before asking vanilla to send anyone to the island. */
    public boolean depart(List<ServerPlayer> party) throws IOException {
        if (!snapshot.open() || !check(party)) return false;
        var prepared = new LinkedHashMap<ServerPlayer, Leg>();
        for (var p : party) {
            if (p.serverLevel() != level || !TurningPointScene.departing(p, session) || VoyageService.hasTrip(p)
                    || NpcDialogues.reading(p) || !(p.connection instanceof TeleportState state)
                    || state.jr$chapterPending()) return false;
            var id = p.getUUID();
            var first = FirstArrival.read(p);
            if (first == null || first.stage() != FirstArrival.Stage.DEPARTURE_PENDING
                    || VoyagePass.read(level, snapshot, id) != null) return false;
            var from = Place.of(p);
            var to = destination(seats.get(id));
            // A resumed opening may start on a remote island before the first pass was ever written.
            var intent = VoyageService.shore(snapshot.atlas(), p.getBoundingBox(), from.feet()) == VoyageService.Shore.REMOTE
                    ? VoyagePass.remote(snapshot, id, null, from, to)
                    : VoyagePass.intent(snapshot, id, null, from, to, true);
            prepared.put(p, new Leg(this, p, p.connection, intent, now() + ACK));
        }
        for (Leg leg : prepared.values()) leg.intent.write(level, snapshot, null);
        for (var leg : prepared.values()) {
            var p = leg.player;
            if (!leg.send()) return false;
            PENDING.put(p, leg);
        }
        return true;
    }

    public static boolean inFlight(ServerPlayer p) { return PENDING.containsKey(p); }

    public static @Nullable UUID operation(ServerPlayer p) {
        var leg = PENDING.get(p);
        return leg == null ? null : leg.transit.session;
    }

    public void checkTransfers() {
        for (var leg : List.copyOf(PENDING.values())) {
            if (leg.transit != this || leg.active() && now() < leg.deadline) continue;
            if (PENDING.remove(leg.player, leg)) TurningPointScene.transferFailed(leg.player, session);
        }
    }

    static boolean acknowledged(ServerPlayer p) {
        var leg = PENDING.get(p);
        if (leg == null) return false;
        if (!leg.active() || !(p.connection instanceof TeleportState ack) || ack.jr$chapterPending()
                || ack.jr$chapterTeleportId() != leg.teleportId) return true;
        PENDING.remove(p);
        try {
            if (leg.finish()) return true;
        } catch (IOException | RuntimeException error) {
            JoblessReincarnation.LOGGER.warn("Interrupted first voyage for {}", p.getUUID(), error);
        }
        TurningPointScene.transferFailed(p, leg.transit.session);
        return true;
    }

    private static final class Leg {
        final ChapterTransit transit;
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        final VoyagePass intent;
        final long deadline;
        int teleportId;

        Leg(ChapterTransit transit, ServerPlayer p, ServerGamePacketListenerImpl connection, VoyagePass intent, long deadline) {
            this.transit = transit;
            player = p;
            this.connection = connection;
            this.intent = intent;
            this.deadline = deadline;
        }

        boolean active() {
            return !transit.closed && player.connection == connection && connection.player == player
                    && player.serverLevel() == transit.level && player.isAlive() && !player.isRemoved()
                    && !player.hasDisconnected() && connection.isAcceptingMessages()
                    && transit.level.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                    && DemonWorlds.snapshot(transit.level) == transit.snapshot;
        }

        boolean send() {
            if (!active() || !intent.from().matches(player.position()) || !VoyageLanding.safe(transit.level, player, intent.to()))
                return false;
            var state = (TeleportState) connection;
            int before = state.jr$chapterTeleportId();
            var t = intent.to();
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
            VoyageService.moveInLevel(player, t.feet(), t.yaw(), t.pitch());
            teleportId = state.jr$chapterTeleportId();
            player.setYHeadRot(t.yaw());
            player.setOnGround(!player.getAbilities().flying);
            return before != teleportId && state.jr$chapterPending() && t.matches(player.position());
        }

        boolean finish() throws IOException {
            if (!active() || transit.now() >= deadline || !intent.to().matches(player.position())
                    || !VoyageLanding.safe(transit.level, player, intent.to())) return false;
            var arrived = intent.arrive();
            arrived.write(transit.level, transit.snapshot, intent);
            VoyageService.settleArrival(player, arrived);
            PlayerDiary.sync(player);
            return true;
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        PENDING.values().removeIf(leg -> leg.transit == this);
        level.getChunkSource().removeRegionTicket(TICKET, region, 3, ticket, false);
    }
}
