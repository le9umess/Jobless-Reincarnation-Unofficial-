package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointCountdownPayload.Stage;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.ChapterBallot.Phase;
import dev.joblessreincarnation.roa.ChapterBallot.Vote;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService;
import dev.joblessreincarnation.worldgen.demon.ChapterTransit;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Owns the private ballots and gathering countdown until the journey accepts the batch. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ChapterVote {
    private static final Map<MinecraftServer, ChapterVote> LIVE = new IdentityHashMap<>();
    private static final String UI = "screen.jobless_reincarnation.tp1.";
    private static final String ASK = "dialogue.jobless_reincarnation.tp1.";
    private static final String MSG = "message.jobless_reincarnation.tp1.";
    private static final String CLOSED = "message.jobless_reincarnation.voyage_open.vote_cancelled";
    private static final int TICKS_PER_SECOND = 20;

    interface Context {
        List<ServerPlayer> online();
        long now();
        boolean eligible(ServerPlayer caller, TurningPointSite site);
        boolean atMeadow(ServerPlayer caller, TurningPointSite site);
        boolean siteReady(ServerPlayer caller, TurningPointSite site);
        boolean mayForce(ServerPlayer caller);
        boolean ready(ServerPlayer player);
        boolean journeyActive();
        boolean begin(ServerPlayer caller, TurningPointSite site, UUID session, ChapterBallot ballot);
    }

    private static final class Live implements Context {
        private final MinecraftServer server;
        private @Nullable ChapterTransit camp;
        private long lastSurvey = Long.MIN_VALUE;
        private Set<UUID> reserved = Set.of();

        private Live(MinecraftServer server) { this.server = server; }

        // Load the camp during the warning, never during voting. Test actual capacity on the
        // first possible gathering tick, at the deadline and on short intervals while waiting.
        private void prepare(UUID session, TurningPointSite site, ChapterBallot ballot,
                             Map<UUID, Seat> seats, Set<UUID> ready) {
            if (camp == null) camp = ChapterTransit.prepare(server.overworld(), session, false);
            if (camp == null || !camp.maintain()) { ready.clear(); return; }
            if (ballot.countdownTicksLeft(ballot.initiator()) > 1) return;
            if (now() != lastSurvey && (lastSurvey == Long.MIN_VALUE || now() - lastSurvey >= 10
                    || ballot.safeWaitTicksLeft() <= 1)) {
                lastSurvey = now();
                var candidates = new ArrayList<ServerPlayer>();
                var ids = new ArrayList<>(ballot.attendees());
                ids.remove(ballot.initiator());
                ids.addFirst(ballot.initiator());
                for (UUID id : ids) {
                    if (!ready.contains(id) || ballot.countdownTicksLeft(id) > 1) continue;
                    var p = seats.get(id).player;
                    if (!ChapterReturnService.blocked(p) && ChapterOrigin.safeSource(p) != null) candidates.add(p);
                }
                if (candidates.isEmpty() || !candidates.getFirst().getUUID().equals(ballot.initiator())) {
                    reserved = Set.of();
                } else {
                    var available = ChapterSeats.meadow(server.overworld(), site, candidates);
                    candidates.removeIf(p -> !available.containsKey(p.getUUID()));
                    reserved = Set.copyOf(camp.capacity(candidates));
                }
            }
            ready.retainAll(reserved);
        }

        private void close() {
            if (camp != null) camp.close();
            camp = null;
        }

        @Override public List<ServerPlayer> online() { return server.getPlayerList().getPlayers(); }
        @Override public long now() { return server.overworld().getGameTime(); }
        @Override public boolean eligible(ServerPlayer p, TurningPointSite site) {
            var world = server.overworld();
            var env = RoaStory.world(world);
            return DemonWorlds.portalSealed(world) && env != null
                    && env.landmarks().at("city_origin").equals(site.city())
                    && RoaEra.after(server) && RoaEra.consistent(p)
                    && LegacyOmenNotice.completed(RoaStory.read(p), RoaStudy.read(p));
        }
        @Override public boolean atMeadow(ServerPlayer p, TurningPointSite site) {
            return p.serverLevel() == server.overworld() && site.field().near(site.city(), p.position(), 6);
        }
        @Override public boolean siteReady(ServerPlayer p, TurningPointSite site) { return site.valid(p); }
        @Override public boolean mayForce(ServerPlayer p) { return RoaVote.mayForce(p); }
        @Override public boolean ready(ServerPlayer p) { return ChapterJourney.ready(p); }
        @Override public boolean journeyActive() { return ChapterJourney.active(server); }
        @Override public boolean begin(ServerPlayer p, TurningPointSite site, UUID session, ChapterBallot ballot) {
            if (camp == null || !ChapterJourney.begin(p, site, session, ballot, camp)) return false;
            camp = null; // ownership moved to the journey
            return true;
        }
    }

    private record Banner(Stage stage, int seconds, int waiting) {}

    private static final class Seat {
        final ServerGamePacketListenerImpl connection;
        ServerPlayer player;
        @Nullable NpcDialogues.PersonalTurn turn;
        @Nullable Banner banner;
        boolean resyncBanner;
        boolean agreed;
        boolean announced;
        boolean lateNotified;

        Seat(ServerPlayer player) {
            this.player = player;
            connection = player.connection;
        }

        void dismiss() {
            if (turn != null) turn.dismiss();
            turn = null;
        }
    }

    private final Context context;
    private final MinecraftServer server;
    private final UUID initiator;
    private final ServerGamePacketListenerImpl ownerConnection;
    private final Component callerName;
    private final TurningPointSite site;
    private final UUID session = UUID.randomUUID();
    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    /** Logout can be posted before PlayerList removes the player. */
    private final Set<ServerGamePacketListenerImpl> departed = new HashSet<>();
    private @Nullable ChapterBallot ballot;
    private @Nullable Map<UUID, ServerGamePacketListenerImpl> forceRoster;
    private long proposalAt;
    private long revision;

    private ChapterVote(ServerPlayer caller, TurningPointSite site, Context context) {
        this.context = context;
        this.site = site;
        server = caller.serverLevel().getServer();
        initiator = caller.getUUID();
        ownerConnection = caller.connection;
        callerName = Component.literal(caller.getDisplayName().getString(24));
    }

    public static boolean active(MinecraftServer server) {
        return LIVE.containsKey(server);
    }

    static boolean offer(ServerPlayer caller, TurningPointSite site, boolean forceShortcut) {
        return offer(caller, site, forceShortcut, new Live(caller.serverLevel().getServer()));
    }

    static boolean offer(ServerPlayer caller, TurningPointSite site, boolean forceShortcut, Context context) {
        var server = caller.serverLevel().getServer();
        if (!server.isSameThread() || !connected(caller) || !canRead(caller) || NpcDialogues.reading(caller)
                || active(server) || context.journeyActive() || !context.eligible(caller, site)
                || !context.siteReady(caller, site) || forceShortcut && !context.mayForce(caller)) return false;

        var vote = new ChapterVote(caller, site, context);
        vote.refreshRoster();
        if (vote.owner() != caller) return false;
        LIVE.put(server, vote);
        var options = new ArrayList<NpcDialogues.Option>(3);
        if (!forceShortcut) options.add(option("vote.start_choice", () -> vote.propose(false)));
        if (context.mayForce(caller)) options.add(option("force.choice", () -> vote.propose(true)));
        options.add(option("force.confirm_cancel", vote::release));
        return vote.showProposal(caller, Component.translatable("dialogue.jobless_reincarnation.voyage_open.choice"), options);
    }

    private static NpcDialogues.Option option(String key, Runnable action) {
        return new NpcDialogues.Option(Component.translatable(ASK + key), action);
    }

    private static Component title() { return Component.translatable(UI + "title"); }

    private boolean showProposal(ServerPlayer caller, Component question, List<NpcDialogues.Option> options) {
        var seat = seats.get(initiator);
        seat.dismiss();
        proposalAt = context.now();
        seat.turn = NpcDialogues.personal(caller, title(), question, options.toArray(NpcDialogues.Option[]::new));
        if (seat.turn != null) return true;
        release();
        return false;
    }

    private void propose(boolean force) {
        refreshRoster();
        var caller = owner();
        if (!proposalValid(caller) || force && !context.mayForce(caller)) {
            release();
            return;
        }
        if (force) showForceConfirmation(caller);
        else startBallot(false);
    }

    private void showForceConfirmation(ServerPlayer caller) {
        forceRoster = connections();
        showProposal(caller, Component.translatable(ASK + "force.confirm_body"), List.of(
                option("force.confirm_yes", this::confirmForce),
                option("force.confirm_cancel", this::release)));
    }

    private void confirmForce() {
        refreshRoster();
        var caller = owner();
        if (!proposalValid(caller) || !context.mayForce(caller) || forceRoster == null) {
            release();
            return;
        }
        if (!forceRoster.equals(connections())) {
            showForceConfirmation(caller);
            return;
        }
        startBallot(true);
    }

    private void startBallot(boolean force) {
        seats.get(initiator).dismiss();
        long now = context.now();
        ballot = force ? ChapterBallot.forced(initiator, seats.keySet(), now)
                : ChapterBallot.normal(initiator, seats.keySet(), now);
        forceRoster = null;
        if (!force) broadcast(Component.translatable(MSG + "vote.started", callerName));
        tick();
    }

    private Map<UUID, ServerGamePacketListenerImpl> connections() {
        var snapshot = new LinkedHashMap<UUID, ServerGamePacketListenerImpl>();
        seats.forEach((id, seat) -> snapshot.put(id, seat.connection));
        return snapshot;
    }

    private @Nullable ServerPlayer owner() {
        var seat = seats.get(initiator);
        return seat != null && seat.connection == ownerConnection ? seat.player : null;
    }

    private boolean proposalValid(@Nullable ServerPlayer caller) {
        if (LIVE.get(server) != this || ballot != null || caller == null || !canRead(caller)
                || !context.eligible(caller, site) || !context.atMeadow(caller, site) || context.journeyActive()) return false;
        var turn = seats.get(initiator).turn;
        long elapsed = context.now() - proposalAt;
        return turn != null && turn.open() && elapsed >= 0 && elapsed < ChapterBallot.VOTE_TICKS;
    }

    private static boolean connected(ServerPlayer p) {
        return !p.isFakePlayer() && p.connection != null && p.connection.isAcceptingMessages()
                && !p.hasDisconnected();
    }

    private static boolean canRead(ServerPlayer p) {
        return connected(p) && p.isAlive() && !p.isRemoved() && !p.isChangingDimension() && !p.wonGame
                && p.serverLevel().getEntity(p.getUUID()) == p && p.containerMenu == p.inventoryMenu
                && p.inventoryMenu.getCarried().isEmpty() && p.hasData(ModAttachments.NAMING)
                && p.getData(ModAttachments.NAMING).settled();
    }

    private void refreshRoster() {
        var online = new LinkedHashMap<UUID, ServerPlayer>();
        for (var p : context.online()) {
            if (p.serverLevel().getServer() == server && connected(p) && !departed.contains(p.connection)) {
                online.put(p.getUUID(), p);
            }
        }
        for (UUID id : List.copyOf(seats.keySet())) {
            var p = online.get(id);
            var seat = seats.get(id);
            if (p == null || p.connection != seat.connection) leave(id, seat);
        }
        for (var p : online.values()) register(p);
    }

    private void register(ServerPlayer p) {
        var id = p.getUUID();
        var seat = seats.get(id);
        if (seat != null && seat.connection != p.connection) {
            leave(id, seat);
            seat = null;
        }
        if (seat == null) {
            seats.put(id, new Seat(p));
            if (ballot != null) ballot.connected(id, context.now());
        } else if (seat.player != p) {
            seat.dismiss();
            seat.player = p;
            // The viewer may have reset presentation state with their old player object.
            seat.resyncBanner = true;
        }
    }

    private void leave(UUID id, Seat seat) {
        if (!seats.remove(id, seat)) return;
        seat.dismiss();
        if (ballot != null) ballot.disconnected(id, context.now());
    }

    private void updateBallot(Set<UUID> ready) {
        var caller = owner();
        boolean eligible = caller != null && context.eligible(caller, site) && !context.journeyActive()
                && (ballot.mode() != ChapterBallot.Mode.FORCED || context.mayForce(caller))
                && (ballot.phase() != Phase.VOTING || !caller.isAlive() || context.atMeadow(caller, site));
        ballot.update(context.now(), seats.keySet(), ready, eligible);
    }

    private void tick() {
        refreshRoster();
        if (ballot == null) {
            if (!proposalValid(owner())) release();
            return;
        }
        var ready = new HashSet<UUID>();
        if (ballot.phase() == Phase.COUNTDOWN || ballot.phase() == Phase.WAITING) {
            for (var id : ballot.attendees()) {
                var p = seats.get(id).player;
                if (context.ready(p) && (!id.equals(initiator) || context.siteReady(p, site))) ready.add(id);
            }
            if (context instanceof Live live) live.prepare(session, site, ballot, seats, ready);
        }
        updateBallot(ready);
        switch (ballot.phase()) {
            case VOTING -> pollQuestions();
            case COUNTDOWN, WAITING -> publishCountdown(ready);
            case READY -> {
                hintLateJoiners();
                handoff();
            }
            case CANCELLED -> cancelBallot();
            case COMMITTED -> release();
        }
    }

    private void pollQuestions() {
        for (var seat : seats.values()) {
            if (seat.agreed) continue;
            var p = seat.player;
            if (!canRead(p)) {
                seat.dismiss();
                continue;
            }
            if (seat.turn != null) {
                if (!seat.turn.open()) {
                    ballot.vote(p.getUUID(), Vote.CLOSE, context.now());
                    cancelBallot();
                    return;
                }
                continue;
            }
            if (NpcDialogues.reading(p)) continue;
            seat.turn = NpcDialogues.personal(p, title(), Component.translatable(ASK + "vote.prompt_body", callerName),
                    option("vote.agree", () -> respond(p, seat, Vote.YES)),
                    option("vote.disagree", () -> respond(p, seat, Vote.NO)));
        }
    }

    private void respond(ServerPlayer p, Seat seat, Vote response) {
        if (LIVE.get(server) != this || ballot == null || ballot.phase() != Phase.VOTING) return;
        refreshRoster();
        updateBallot(Set.of());
        if (ballot.phase() == Phase.CANCELLED) { cancelBallot(); return; }
        if (seats.get(p.getUUID()) != seat || seat.player != p || seat.turn == null) return;
        if (!canRead(p)) {
            seat.dismiss();
            return;
        }
        if (!seat.turn.open() || !ballot.vote(p.getUUID(), response, context.now())) return;

        seat.dismiss();
        seat.agreed = response == Vote.YES;
        if (ballot.phase() == Phase.CANCELLED) cancelBallot();
        else if (ballot.phase() == Phase.COUNTDOWN) publishCountdown(Set.of());
        else p.sendSystemMessage(Component.translatable(MSG + "vote.progress", ballot.agreedCount(), ballot.voters().size()));
    }

    private void publishCountdown(Set<UUID> ready) {
        var attendees = ballot.attendees();
        int waiting = (int) attendees.stream().filter(id -> !ready.contains(id) || ballot.countdownTicksLeft(id) > 0).count();
        hintLateJoiners();
        for (UUID id : attendees) {
            var seat = seats.get(id);
            int notice = ballot.countdownTicksLeft(id);
            if (notice > 0) publishNotice(seat, notice);
            else sendBanner(seat, Stage.WAITING, ballot.safeWaitTicksLeft(), waiting);
        }
    }

    private void publishNotice(Seat seat, int remaining) {
        if (!seat.announced) {
            seat.announced = true;
            seat.player.sendSystemMessage(ballot.mode() == ChapterBallot.Mode.NORMAL
                    ? Component.translatable(MSG + "countdown.vote_passed", seconds(remaining))
                    : Component.translatable(MSG + "countdown.forced_start", callerName, seconds(remaining)));
        }
        sendBanner(seat, Stage.COUNTDOWN, remaining, 0);
    }

    private static int seconds(int ticks) { return Math.ceilDiv(ticks, TICKS_PER_SECOND); }

    private void sendBanner(Seat seat, Stage stage, int remaining, int waiting) {
        var display = new Banner(stage, seconds(remaining), waiting);
        if (display.equals(seat.banner) && !seat.resyncBanner) return;
        seat.banner = display;
        seat.resyncBanner = false;
        PacketDistributor.sendToPlayer(seat.player,
                new TurningPointCountdownPayload(session, ++revision, stage, remaining, waiting, callerName));
    }

    private void hintLateJoiners() {
        if (ballot.mode() != ChapterBallot.Mode.NORMAL) return;
        for (UUID id : ballot.lateArrivals()) {
            var seat = seats.get(id);
            if (seat != null && !seat.lateNotified) {
                seat.lateNotified = true;
                seat.player.sendSystemMessage(Component.translatable(MSG + "sync_late_joined"));
            }
        }
    }

    private void handoff() {
        var caller = owner();
        var travellers = ballot.travellers();
        // Close the countdown before the journey takes responsibility for the gathering.
        if (!release(true)) return;
        try {
            if (caller != null && context.begin(caller, site, session, ballot)) {
                for (UUID id : travellers) seats.get(id).player.sendSystemMessage(Component.translatable(MSG + "countdown.pulling"));
                return;
            }
        } catch (RuntimeException failure) {
            JoblessReincarnation.LOGGER.warn("Turning Point 1 gathering failed to start", failure);
        } finally {
            if (context instanceof Live live) live.close();
        }
        ballot.cancel();
        broadcast(Component.translatable(MSG + "gather.cancelled_site"));
    }

    private void cancelBallot() {
        if (!release()) return;
        String key = switch (ballot.cancellation().orElseThrow()) {
            case TIMED_OUT -> MSG + "vote.expired";
            case DECLINED -> MSG + "vote.disagreed";
            case CLOSED -> CLOSED;
            case ROSTER_CHANGED -> MSG + "vote.roster_changed";
            case UNSAFE -> MSG + "gather.cancelled_unsafe";
            default -> MSG + "gather.cancelled_site";
        };
        broadcast(Component.translatable(key));
    }

    private void broadcast(Component message) {
        for (var seat : seats.values()) if (connected(seat.player)) seat.player.sendSystemMessage(message);
    }

    private boolean release() { return release(false); }

    private boolean release(boolean transferring) {
        if (!LIVE.remove(server, this)) return false;
        if (!transferring && context instanceof Live live) live.close();
        for (var seat : seats.values()) {
            seat.dismiss();
            if (seat.banner != null && connected(seat.player)) sendBanner(seat, Stage.CLEAR, 0, 0);
        }
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var active = LIVE.get(event.getServer());
        if (active == null) return;
        try { active.tick(); }
        catch (RuntimeException e) {
            JoblessReincarnation.LOGGER.warn("Cannot reserve chapter field or camp", e);
            if (active.release()) active.broadcast(Component.translatable(MSG + "gather.cancelled_site"));
        }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !connected(p)) return;
        var vote = LIVE.get(p.serverLevel().getServer());
        if (vote == null) return;
        vote.register(p);
        if (vote.ballot != null && (vote.ballot.phase() == Phase.COUNTDOWN || vote.ballot.phase() == Phase.WAITING)) {
            int notice = vote.ballot.countdownTicksLeft(p.getUUID());
            // The personal window starts on this tick, so deliver its first frame on this tick too.
            if (notice > 0) vote.publishNotice(vote.seats.get(p.getUUID()), notice);
            else vote.hintLateJoiners();
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.isFakePlayer()) return;
        var vote = LIVE.get(p.serverLevel().getServer());
        if (vote == null) return;
        vote.departed.add(p.connection);
        var seat = vote.seats.get(p.getUUID());
        if (seat != null && seat.connection == p.connection) vote.leave(p.getUUID(), seat);
    }

    private static void suspend(ServerPlayer player) {
        var vote = LIVE.get(player.serverLevel().getServer());
        if (vote == null) return;
        var seat = vote.seats.get(player.getUUID());
        if (seat != null && seat.connection == player.connection) {
            seat.dismiss();
            seat.resyncBanner = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) suspend(p);
    }

    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) suspend(p);
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) suspend(p);
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        var vote = LIVE.get(event.getServer());
        if (vote != null) vote.release();
    }
}
