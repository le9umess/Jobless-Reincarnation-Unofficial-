package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** A transient unanimous decision for this server. Only RoaEra writes the world milestone. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaVote {
    private static final String ASK = "dialogue.jobless_reincarnation.roa_timeskip.";
    private static final String NOTICE = "message.jobless_reincarnation.roa_timeskip.";
    private static final Map<MinecraftServer, RoaVote> LIVE = new IdentityHashMap<>();
    static final int TIMEOUT = 1200;

    enum Mode { WAIT, SOLO, VOTE, OFFER_FORCE, CONFIRM_FORCE }

    static Mode mode(int total, int waiting, boolean authorized) {
        if (total < 1 || waiting >= total) return Mode.WAIT;
        if (waiting > 0) return authorized ? Mode.OFFER_FORCE : Mode.WAIT;
        return total == 1 ? Mode.SOLO : Mode.VOTE;
    }

    static boolean privileged(boolean owner, int opLevel) { return owner || opLevel >= 2; }

    /** Opening a LAN world with commands enabled is not an operator grant. */
    public static boolean mayForce(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        if (p.isFakePlayer() || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        var op = server.getPlayerList().getOps().get(p.getGameProfile());
        return privileged(server.isSingleplayerOwner(p.getGameProfile()), op == null ? 0 : op.getLevel());
    }

    /** GameTests supply an isolated roster and a counting commit in the unbound test world. */
    interface Context {
        List<ServerPlayer> online();
        long now();
        boolean available();
        boolean after();
        boolean authorized(ServerPlayer p);
        boolean advance(ServerPlayer p, boolean forced);
    }

    private record Live(MinecraftServer server) implements Context {
        public List<ServerPlayer> online() { return server.getPlayerList().getPlayers(); }
        public long now() { return server.overworld().getGameTime(); }
        public boolean available() { return RoaEra.available(server); }
        public boolean after() { return RoaEra.after(server); }
        public boolean authorized(ServerPlayer p) { return mayForce(p); }
        public boolean advance(ServerPlayer p, boolean forced) { return RoaEra.advance(p, forced); }
    }

    private static final class Seat {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        NpcDialogues.PersonalTurn prompt;
        boolean yes;

        Seat(ServerPlayer player) {
            this.player = player;
            this.connection = player.connection;
        }

        boolean same(ServerPlayer p) { return player == p && connection == p.connection; }
    }

    private final MinecraftServer server;
    private final ServerPlayer initiator;
    private final Component speaker;
    private final Context context;
    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    private final long started;
    private Mode mode;
    private int agreed;
    private int confirmedWaiting = -1;

    private RoaVote(ServerPlayer p, Component speaker, Context context) {
        server = p.serverLevel().getServer();
        initiator = p;
        this.context = context;
        this.speaker = speaker.copy();
        started = context.now();
    }

    /** Called from the authenticated estate menu. No implicit yes, even for the initiator. */
    public static void offer(ServerPlayer p, RoaActor actor) {
        if (RoaStory.world(p.serverLevel()) == null) return;
        begin(p, actor, new Live(p.serverLevel().getServer()));
    }

    static void begin(ServerPlayer p, RoaActor actor, Context context) {
        if (!RoaStory.eligible(p) || p.isPassenger() || p.isSleeping() || actor.inCoach()
                || !NpcDialogues.validSpeaker(p, actor) || RoaLessons.busy(actor)) return;
        request(p, actor.getName(), context, false);
    }

    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("jr_roa")
                .then(Commands.literal("advance")
                        .requires(source -> source.getEntity() instanceof ServerPlayer player && mayForce(player))
                        .executes(command -> {
                            ServerPlayer player = command.getSource().getPlayerOrException();
                            if (!mayForce(player) || !RoaStory.eligible(player)) return 0;
                            request(player, Component.translatable("item.jobless_reincarnation.diary"),
                                    new Live(player.serverLevel().getServer()), true);
                            return LIVE.containsKey(player.serverLevel().getServer()) ? 1 : 0;
                        })));
    }

    static void request(ServerPlayer p, Component speaker, Context context, boolean administrative) {
        if (administrative && !context.authorized(p)) return;
        var vote = new RoaVote(p, speaker, context);
        if (LIVE.containsKey(vote.server)) { vote.notice(p, "busy"); return; }
        if (context.after()) { vote.notice(p, "already"); return; }
        if (!context.available()) { vote.notice(p, "unavailable"); return; }
        // Include spectators and all dimensions. A dead or departing real player cannot disappear from the quorum.
        for (var member : context.online()) {
            if (member.isFakePlayer()) continue;
            if (!vote.connected(member) || vote.seats.putIfAbsent(member.getUUID(), new Seat(member)) != null) {
                vote.notice(p, "roster_changed");
                return;
            }
        }
        if (!vote.matches(p)) return;
        int waiting = vote.waiting();
        if (waiting < 0) { vote.notice(p, "unavailable"); return; }
        if (waiting == vote.seats.size()) { vote.notice(p, "nobody_ready"); return; }
        vote.mode = administrative ? Mode.OFFER_FORCE : mode(vote.seats.size(), waiting, context.authorized(p));
        if (vote.mode == Mode.WAIT) { vote.notice(p, "waiting", waiting); return; }
        // The menu choice that requested this vote closes before the first prompt is sent.
        LIVE.put(vote.server, vote);
    }

    private boolean connected(ServerPlayer p) {
        return p.serverLevel().getServer() == server && p.isAlive() && !p.isRemoved() && !p.hasDisconnected()
                && p.connection != null && p.connection.getConnection().isConnected()
                && p.serverLevel().getEntity(p.getUUID()) == p;
    }

    private boolean matches(ServerPlayer p) {
        var seat = seats.get(p.getUUID());
        return seat != null && seat.same(p);
    }

    private boolean unchanged() {
        var seen = new HashSet<UUID>();
        for (var p : context.online()) {
            if (p.isFakePlayer()) continue;
            if (!seen.add(p.getUUID()) || !matches(p) || !connected(p)) return false;
        }
        return seen.size() == seats.size();
    }

    private int waiting() {
        int count = 0;
        for (var seat : seats.values()) {
            var study = RoaStudy.read(seat.player);
            if (!study.usable(RoaStory.read(seat.player))) return -1;
            if (!study.readyToVote()) count++;
        }
        return count;
    }

    /** Revalidate before every answer and again at commit. A vanished pending question is a veto. */
    private boolean check() {
        if (LIVE.get(server) != this) return false;
        long elapsed = context.now() - started;
        if (elapsed < 0 || elapsed >= TIMEOUT) return cancel("expired");
        if (!unchanged()) return cancel("roster_changed");
        if (context.after()) return cancel(null);
        if (!context.available()) return cancel("unavailable");
        int waiting = waiting();
        if (waiting < 0 || waiting == seats.size()) return cancel("unavailable");
        if (mode == Mode.OFFER_FORCE || mode == Mode.CONFIRM_FORCE) {
            if (!context.authorized(initiator)) return cancel("cancelled");
            if (mode == Mode.CONFIRM_FORCE && confirmedWaiting >= 0 && waiting != confirmedWaiting)
                return cancel("roster_changed");
        } else if (waiting != 0) return cancel("cancelled");
        for (var seat : seats.values())
            if (seat.prompt != null && !seat.prompt.open()) return cancel("cancelled");
        return true;
    }

    private void poll() {
        if (!check()) return;
        for (var seat : seats.values()) {
            if (seat.yes || seat.prompt != null || mode != Mode.VOTE && seat.player != initiator) continue;
            var p = seat.player;
            if (p.containerMenu != p.inventoryMenu || p.isSleeping() || NpcDialogues.reading(p)) continue;
            var no = option(mode == Mode.SOLO ? "no" : mode == Mode.VOTE ? "decline" : "wait",
                    () -> cancel("cancelled"));
            var yes = option(mode == Mode.SOLO ? "yes" : "agree", () -> agree(seat));
            var force = option("force", () -> requestForce(seat));
            seat.prompt = switch (mode) {
                case SOLO -> ask(p, "confirm", yes, no);
                case VOTE -> p == initiator && context.authorized(p)
                        ? ask(p, "vote", yes, no, force) : ask(p, "vote", yes, no);
                case OFFER_FORCE -> {
                    int missing = waiting();
                    yield NpcDialogues.personal(p, speaker, missing == 0
                            ? Component.translatable(ASK + "confirm")
                            : Component.translatable(NOTICE + "waiting", missing), no, force);
                }
                case CONFIRM_FORCE -> {
                    confirmedWaiting = waiting();
                    var warning = Component.translatable(ASK + "force_confirm");
                    if (confirmedWaiting > 0) warning.append("\n")
                            .append(Component.translatable(NOTICE + "force_count", confirmedWaiting));
                    yield NpcDialogues.personal(p, speaker, warning, no, option("force_yes", () -> force(seat)));
                }
                case WAIT -> throw new IllegalStateException("Waiting is not a vote");
            };
        }
    }

    private NpcDialogues.PersonalTurn ask(ServerPlayer p, String key, Option... choices) {
        return NpcDialogues.personal(p, speaker, Component.translatable(ASK + key), choices);
    }

    private static Option option(String key, Runnable action) {
        return new Option(Component.translatable(ASK + key), action);
    }

    private void notice(ServerPlayer p, String suffix, Object... args) {
        NpcDialogues.travelNotice(p, speaker, Component.translatable(NOTICE + suffix, args));
    }

    private void agree(Seat seat) {
        if (!check() || seat.yes || seat.prompt == null || mode != Mode.SOLO && mode != Mode.VOTE) return;
        seat.prompt.dismiss();
        seat.prompt = null;
        seat.yes = true;
        if (++agreed == seats.size()) commit(false);
        else notice(seat.player, "voted", agreed, seats.size());
    }

    private void requestForce(Seat seat) {
        if (!check() || seat.player != initiator || !context.authorized(initiator)
                || mode != Mode.OFFER_FORCE && mode != Mode.VOTE) return;
        dismiss();
        mode = Mode.CONFIRM_FORCE;
    }

    private void force(Seat seat) {
        if (seat.player == initiator && mode == Mode.CONFIRM_FORCE && seat.prompt != null && check())
            commit(true);
    }

    private void commit(boolean forced) {
        if (!check() || forced && !context.authorized(initiator) || !forced && agreed != seats.size()) return;
        if (!LIVE.remove(server, this)) return;
        dismiss();
        boolean success = context.advance(initiator, forced);
        if (!success || forced) for (var seat : seats.values())
            notice(seat.player, success ? "forced" : "write_failed");
    }

    private void dismiss() {
        for (var seat : seats.values()) {
            if (seat.prompt != null) seat.prompt.dismiss();
            seat.prompt = null;
        }
    }

    private boolean cancel(String reason) {
        if (!LIVE.remove(server, this)) return false;
        dismiss();
        if (reason != null) for (var seat : seats.values()) {
            if (mode != Mode.VOTE && seat.player != initiator && !seat.yes) continue;
            if (connected(seat.player)) notice(seat.player, reason);
        }
        return false;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var vote = LIVE.get(event.getServer());
        if (vote != null) vote.poll();
    }

    private static void invalidate(ServerPlayer player, String reason) {
        if (player.isFakePlayer()) return;
        var vote = LIVE.get(player.serverLevel().getServer());
        if (vote != null) vote.cancel(reason);
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) invalidate(p, "roster_changed");
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) invalidate(p, "roster_changed");
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) invalidate(p, "cancelled");
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) invalidate(p, "roster_changed");
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { LIVE.remove(event.getServer()); }
}
