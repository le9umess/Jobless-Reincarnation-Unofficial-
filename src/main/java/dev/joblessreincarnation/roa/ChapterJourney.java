package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.ChapterNotice;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.TeleportState;
import dev.joblessreincarnation.worldgen.demon.ChapterTransit;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * One authority for the reversible gathering and the irreversible world transition.
 * A ballot grants no travel receipt. A scene cue, skip or client reveal grants none either.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ChapterJourney {
    private static final Map<MinecraftServer, ChapterJourney> LIVE = new IdentityHashMap<>();
    private static final int GATHER_ACK = 100;
    private static final String MSG = "message.jobless_reincarnation.tp1.";
    private enum Phase { CAMP, GATHER, OUTSIDE, DREAM, SENDING, LANDING }

    private static final class Member {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        Vec3 start;
        @Nullable Spot field;
        int teleportId;
        boolean prepared;
        boolean acknowledged;

        Member(ServerPlayer player) {
            this.player = player;
            connection = player.connection;
            start = player.position();
        }

        boolean online() {
            return connection == player.connection && connection.player == player && !player.hasDisconnected()
                    && connection.isAcceptingMessages() && !player.isRemoved()
                    && player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) == player;
        }
    }

    private final MinecraftServer server;
    private final ServerLevel world;
    private final ServerPlayer owner;
    private final UUID session;
    private @Nullable UUID audioHandoff;
    private final @Nullable ChapterBallot ballot;
    private final @Nullable TurningPointSite site;
    private final Map<UUID, Member> seats = new LinkedHashMap<>();
    private final ChapterTransit camp;
    private Phase phase = Phase.CAMP;
    private long since;
    private boolean opened;
    private boolean failed;

    private ChapterJourney(ServerPlayer owner, UUID session, @Nullable TurningPointSite site, ChapterTransit camp,
                           @Nullable ChapterBallot ballot, List<ServerPlayer> party, boolean resume) {
        this.owner = owner;
        server = owner.serverLevel().getServer();
        world = server.overworld();
        this.session = session;
        this.site = site;
        this.ballot = ballot;
        this.camp = camp;
        opened = resume;
        for (var p : party) seats.put(p.getUUID(), new Member(p));
        since = now();
    }

    private long now() { return world.getGameTime(); }
    private long age() { return now() - since; }
    private void phase(Phase next) { phase = next; since = now(); }
    private boolean forced() { return ballot != null && ballot.mode() == ChapterBallot.Mode.FORCED; }
    private List<ServerPlayer> players() { return seats.values().stream().map(m -> m.player).toList(); }
    public static boolean active(MinecraftServer server) { return LIVE.containsKey(server); }

    private static @Nullable ChapterJourney find(ServerPlayer p) {
        var j = LIVE.get(p.serverLevel().getServer());
        if (j == null) return null;
        var m = j.seats.get(p.getUUID());
        return m != null && m.player == p && m.connection == p.connection ? j : null;
    }

    static boolean owns(ServerPlayer p, UUID session) {
        var j = find(p);
        return j != null && j.session.equals(session);
    }

    static boolean moving(ServerPlayer p) {
        var j = find(p);
        return j != null && (j.phase == Phase.CAMP || j.phase == Phase.GATHER || j.phase == Phase.SENDING
                || j.phase == Phase.LANDING && ChapterTransit.inFlight(p));
    }

    static boolean authorizedDeparture(ServerPlayer p, UUID session) {
        var j = find(p);
        return j != null && j.session.equals(session) && j.opened && j.phase == Phase.SENDING
                && p.serverLevel() == j.world && j.openAtField(j.seats.get(p.getUUID()));
    }

    /** Activity only. No NBT reads, no dismount, respawn or menu dismissal in the countdown. */
    static boolean ready(ServerPlayer p) {
        return p.serverLevel().getServer().isSameThread() && VoyageService.safeActivity(p, true)
                && !VoyageService.hasTrip(p) && !NpcDialogues.reading(p) && TurningPointGuard.ready(p)
                && p.connection.player == p && p.connection instanceof TeleportState t && !t.jr$chapterPending();
    }

    static boolean begin(ServerPlayer owner, TurningPointSite site, UUID session, ChapterBallot ballot,
                         ChapterTransit camp) {
        var server = owner.serverLevel().getServer();
        if (!server.isSameThread() || active(server) || ChapterVote.active(server)
                || ballot.phase() != ChapterBallot.Phase.READY || !owner.getUUID().equals(ballot.initiator())
                || !ballot.travellers().contains(owner.getUUID()) || TurningPointScene.solo(owner)
                || !site.valid(owner) || !TurningPointScene.eligible(owner)
                || ballot.mode() == ChapterBallot.Mode.FORCED && !RoaVote.mayForce(owner)) return false;
        var party = new ArrayList<ServerPlayer>();
        party.add(owner);
        for (UUID id : ballot.travellers()) {
            var p = server.getPlayerList().getPlayer(id);
            if (p == null || !ready(p) || TurningPointScene.occupied(p) || ChapterReturnService.blocked(p)) return false;
            if (p != owner) party.add(p);
        }
        if (!camp.check(party)) return false;
        var journey = new ChapterJourney(owner, session, site, camp, ballot, party, false);
        LIVE.put(server, journey);
        // The ballot's terminal CLEAR has already closed its id. Never reopen it or change the vote.
        journey.audioHandoff = UUID.randomUUID();
        for (var m : journey.seats.values()) journey.handoff(m, true);
        return true;
    }

    static boolean beginPersonal(ServerPlayer p, @Nullable TurningPointSite site, UUID session, boolean resume) {
        var server = p.serverLevel().getServer();
        if (!server.isSameThread() || active(server) || ChapterVote.active(server) || p.serverLevel() != server.overworld()
                || !TurningPointScene.holds(p, session) || !ready(p)) return false;
        if (!resume && (!TurningPointScene.solo(p) || site == null || !site.valid(p)
                || !TurningPointScene.eligible(p) || ChapterReturnService.blocked(p))) return false;
        var camp = ChapterTransit.prepare(server.overworld(), session, resume);
        if (camp == null) return false;
        LIVE.put(server, new ChapterJourney(p, session, site, camp, null, List.of(p), resume));
        return true;
    }

    private void start() throws IOException {
        if (ballot == null) {
            var member = seats.get(owner.getUUID());
            if (!TurningPointScene.holds(owner, session) || !ready(owner)
                    || member.start.distanceToSqr(owner.position()) > .25) { failed = true; return; }
            switch (camp.poll(List.of(owner))) {
                case WAITING -> { return; }
                case FAILED -> { failed = true; return; }
                case READY -> {
                    if (opened) {
                        phase(Phase.DREAM);
                        TurningPointScene.dream(owner, session);
                    } else {
                        if (!eligibleAtSite()) { failed = true; return; }
                        // Solo stays exactly where the choice was made, looking at the clash.
                        owner.lookAt(EntityAnchorArgument.Anchor.EYES, contact());
                        outside();
                    }
                }
            }
            return;
        }

        var party = players();
        if (!eligibleAtSite() || !camp.check(party)) { failed = true; return; }
        var positions = ChapterSeats.meadow(world, site, party);
        if (positions.size() != party.size()) { failed = true; return; }

        // The whole batch gets durable source addresses before any participant can move.
        for (var m : seats.values()) {
            var p = m.player;
            if (!ready(p)) { failed = true; return; }
            // Countdown movement up to this instant is legitimate. Use the exact source
            // recorded at preparation, not the previous tick's handoff position.
            m.start = p.position();
            var feet = positions.get(p.getUUID());
            var direction = contact().subtract(feet);
            float yaw = (float) Math.toDegrees(Math.atan2(direction.z, direction.x)) - 90;
            m.field = new Spot(Level.OVERWORLD, feet, yaw, 0F);
            if (!ChapterOrigin.prepare(p, session, m.field)) { failed = true; return; }
            m.prepared = true;
        }
        phase(Phase.GATHER);
        for (var m : seats.values()) {
            if (!sendToMeadow(m)) { failed = true; return; }
        }
    }

    private Vec3 contact() {
        return site.guard().getBottomCenter().lerp(site.performer().getBottomCenter(), .5).add(0, 1.38, 0);
    }

    private boolean sendToMeadow(Member m) {
        var p = m.player;
        if (!m.online() || !ready(p) || p.position().distanceToSqr(m.start) > 1e-6) return false;
        var ack = (TeleportState) m.connection;
        int prior = ack.jr$chapterTeleportId();
        var t = m.field;
        var feet = t.feet();
        if (p.serverLevel() == world) {
            VoyageService.moveInLevel(p, feet, t.yaw(), t.pitch());
        } else {
            if (!p.canChangeDimensions(p.serverLevel(), world)
                    || p.changeDimension(new DimensionTransition(world, feet, Vec3.ZERO,
                            t.yaw(), t.pitch(), DimensionTransition.DO_NOTHING)) != p) return false;
        }
        m.teleportId = ack.jr$chapterTeleportId();
        if (!m.online() || m.teleportId == prior || !ack.jr$chapterPending() || !t.matches(p)) return false;
        p.setDeltaMovement(Vec3.ZERO);
        p.setYHeadRot(t.yaw());
        p.resetFallDistance();
        p.setOnGround(!p.getAbilities().flying);
        return true;
    }

    /** Called by vanilla's successful position acknowledgement, never a custom payload. */
    public static boolean acknowledged(ServerPlayer p) {
        var j = find(p);
        if (j == null || j.phase != Phase.GATHER) return false;
        var m = j.seats.get(p.getUUID());
        if (m.acknowledged) return false;
        if (!m.online() || !m.prepared || j.age() < 0 || j.age() >= GATHER_ACK
                || !(p.connection instanceof TeleportState t) || t.jr$chapterPending()
                || t.jr$chapterTeleportId() != m.teleportId || !m.field.matches(p)) {
            j.failed = true;
            return true;
        }
        try {
            m.acknowledged = ChapterOrigin.confirmGathered(p, j.session);
            if (!m.acknowledged) j.failed = true;
        } catch (IOException | RuntimeException problem) {
            j.failed = true;
            JoblessReincarnation.LOGGER.warn("Cannot verify meadow arrival for {}", p.getUUID(), problem);
        }
        return true;
    }

    private boolean eligibleAtSite() {
        return !opened && site != null && DemonWorlds.portalSealed(world)
                && (ballot == null ? TurningPointScene.solo(owner) : ballot.phase() == ChapterBallot.Phase.READY)
                && (!forced() || RoaVote.mayForce(owner)) && TurningPointScene.eligible(owner) && site.valid(owner);
    }

    private void gathered() {
        if (age() >= GATHER_ACK) { failed = true; return; }
        for (var m : seats.values()) {
            if (!m.player.isAlive() || !m.field.matches(m.player)
                    || ((TeleportState) m.connection).jr$chapterTeleportId() != m.teleportId) {
                failed = true;
                return;
            }
            if (!m.acknowledged) return;
        }
        if (!eligibleAtSite() || !camp.check(players())) { failed = true; return; }
        for (var m : seats.values()) {
            if (!ready(m.player)) return;
        }
        for (var m : seats.values()) TurningPointScene.hold(m.player, session);
        outside();
    }

    private void handoff(Member m, boolean start) {
        if (audioHandoff == null || !m.online()) return;
        try {
            PacketDistributor.sendToPlayer(m.player, TurningPointCountdownPayload.handoff(audioHandoff, start, false));
        } catch (RuntimeException ex) {
            JoblessReincarnation.LOGGER.debug("Missing party chapter audio prefetch", ex);
        }
    }

    private void outside() {
        phase(Phase.OUTSIDE);
        for (var m : seats.values()) {
            TurningPointScene.outside(m.player, session, site);
            handoff(m, false);
        }
        audioHandoff = null;
    }

    private boolean audience() {
        for (var m : seats.values()) {
            if (!m.online() || !TurningPointScene.presenting(m.player, session)
                    || ballot != null && (!m.acknowledged || !m.field.matches(m.player))
                    || !ready(m.player)) return false;
        }
        return !seats.isEmpty();
    }

    public static boolean approved(ServerPlayer owner, UUID session, List<UUID> ids, boolean forced) {
        var j = find(owner);
        return j != null && j.server.isSameThread() && !j.failed && j.owner == owner && j.session.equals(session)
                && j.phase == Phase.OUTSIDE && j.age() >= TurningPointScript.duration(Stage.OUTSIDE)
                && j.forced() == forced && ids.equals(List.copyOf(j.seats.keySet()))
                && (j.ballot == null || j.seats.keySet().equals(Set.copyOf(j.ballot.travellers())))
                && j.eligibleAtSite() && j.audience();
    }

    /** Only ChapterTransit, after the ledger is read back. No subsequent error may roll this back. */
    public static void committed(ServerPlayer owner, UUID session) {
        var j = find(owner);
        if (j == null || !j.server.isSameThread() || j.owner != owner || !j.session.equals(session)
                || j.phase != Phase.OUTSIDE || DemonWorlds.phase(j.world) != DemonWorlds.Phase.OPEN)
            throw new IllegalStateException("Unexpected world opening");
        j.opened = true;
        j.phase(Phase.DREAM);
        if (j.ballot != null && !j.ballot.markCommitted()) throw new IllegalStateException("Lost chapter ballot");
    }

    private void show() throws IOException {
        int duration = TurningPointScript.duration(Stage.OUTSIDE);
        if (!audience()) { failed = true; return; }
        if (age() % 20 != 0 && age() < duration) return;
        var party = players();
        if (!eligibleAtSite() || !camp.check(party) && !camp.reassign(party)) { failed = true; return; }
        if (age() < duration) return;
        if (!camp.commit(owner, party, forced())) { failed = true; return; }
        for (var p : party) {
            try {
                TurningPointScene.dream(p, session);
            } catch (IOException | RuntimeException problem) {
                JoblessReincarnation.LOGGER.warn("Cannot start private chapter for {}", p.getUUID(), problem);
                TurningPointScene.transferFailed(p, session);
            }
        }
        if (ballot != null) {
            for (var p : server.getPlayerList().getPlayers()) {
                if (!p.isFakePlayer() && !seats.containsKey(p.getUUID()))
                    ChapterNotice.late(p, forced());
            }
        }
    }

    private boolean openAtField(Member m) {
        return opened && m.online() && m.player.serverLevel() == world && ready(m.player)
                && (m.field == null ? m.start.distanceToSqr(m.player.position()) <= .25 : m.field.matches(m.player))
                && TurningPointScene.holds(m.player, session);
    }

    private void dreams() {
        if (age() > 500 || age() % 60 == 0 && !camp.keepAlive()) { failed = true; return; }
        for (var m : List.copyOf(seats.values())) {
            if (!openAtField(m)) {
                TurningPointScene.transferFailed(m.player, session);
                seats.remove(m.player.getUUID());
            }
        }
        if (seats.isEmpty()) { close(false); return; }
        if (!seats.values().stream().allMatch(m -> TurningPointScene.crossing(m.player, session))) return;
        var party = players();
        if (!camp.check(party) && !camp.reassign(party)) { failed = true; return; }
        phase(Phase.SENDING);
        try {
            camp.depart(party);
        } catch (IOException | RuntimeException problem) {
            JoblessReincarnation.LOGGER.warn("Interrupted chapter departure {}", session, problem);
        } finally {
            // Individual sends can fail after another traveller's movement has been issued.
            // Keep the camp and that traveller's pending ACK until it completes or times out.
            phase(Phase.LANDING);
            for (var p : party) {
                if (session.equals(ChapterTransit.operation(p))) TurningPointScene.sent(p, session);
                else TurningPointScene.transferFailed(p, session);
            }
        }
    }

    private void detach(Member m) {
        handoff(m, false);
        UUID id = m.player.getUUID();
        if (!opened && m.prepared && !ChapterReturnService.cancel(world, session, id)) {
            failed = true;
            return;
        }
        seats.remove(id);
        if (!opened && ballot != null) ballot.disconnected(id, now());
        if (!opened && owner == m.player) failed = true;
        TurningPointScene.release(m.player, session);
    }

    private void advance() throws IOException {
        if (phase != Phase.LANDING) {
            for (var m : List.copyOf(seats.values())) if (!m.online()) detach(m);
        }
        if (age() < 0 || seats.isEmpty() || !opened && !DemonWorlds.portalSealed(world)
                || opened && DemonWorlds.phase(world) != DemonWorlds.Phase.OPEN) failed = true;
        if (failed) { close(true); return; }
        switch (phase) {
            case CAMP -> start();
            case GATHER -> gathered();
            case OUTSIDE -> show();
            case DREAM -> dreams();
            case SENDING -> throw new IllegalStateException("Unfinished synchronous departure");
            case LANDING -> {
                camp.checkTransfers();
                if (seats.values().stream().noneMatch(m -> session.equals(ChapterTransit.operation(m.player)))) close(false);
            }
        }
        if (failed) close(true);
    }

    private void close(boolean warn) {
        if (!LIVE.remove(server, this)) return;
        for (var m : seats.values()) handoff(m, false);
        boolean reversible = !opened && DemonWorlds.portalSealed(world);
        try {
            if (reversible && ballot != null) ballot.cancel();
            for (var m : seats.values()) {
                var p = m.player;
                if (reversible && m.prepared && !ChapterReturnService.cancel(world, session, p.getUUID()))
                    JoblessReincarnation.LOGGER.error("Recovery required for gathering {} / {}", session, p.getUUID());
                try {
                    TurningPointScene.release(p, session);
                    if (warn && m.online()) p.sendSystemMessage(Component.translatable(MSG
                            + (reversible ? "gather.cancelled_site" : "retry")));
                } catch (RuntimeException problem) {
                    JoblessReincarnation.LOGGER.warn("Cannot notify interrupted chapter to {}", p.getUUID(), problem);
                }
            }
        } finally {
            camp.close();
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        var j = LIVE.get(e.getServer());
        if (j == null) return;
        try { j.advance(); }
        catch (IOException | RuntimeException problem) {
            JoblessReincarnation.LOGGER.warn("Interrupted chapter journey {}", j.session, problem);
            j.close(true);
        }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isFakePlayer()) return;
        var j = LIVE.get(p.serverLevel().getServer());
        if (j != null && !j.opened && j.ballot != null && find(p) == null)
            p.sendSystemMessage(Component.translatable(MSG + "sync_late_joined"));
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var j = find(p);
        if (j != null && j.phase != Phase.LANDING) j.detach(j.seats.get(p.getUUID()));
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent e) {
        var j = LIVE.get(e.getServer());
        if (j != null) j.close(false);
    }
}
