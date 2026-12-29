package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointActionPayload;
import dev.joblessreincarnation.network.TurningPointActionPayload.Action;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstArrival;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Personal prompts, presentation and reveal. The journey is the only authority on group transitions. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class TurningPointScene {
    private static final Map<ServerPlayer, TurningPointScene> SESSIONS = new IdentityHashMap<>();
    private static final String UI = "screen.jobless_reincarnation.tp1.";
    private static final String MSG = "message.jobless_reincarnation.tp1.";
    private static final int WALK_LIMIT = 20 * 60 * 8;
    private static final int PROMPT_LIMIT = 1200;
    private static final int REVEAL_TIMEOUT = 180;
    private enum Step { WALK, ASK, CONFIRMED, HOLD, OUTSIDE, DREAM, CROSSING, LANDING, REVEAL, WAKE }

    private final ServerPlayer player;
    private final ServerGamePacketListenerImpl connection;
    private final ServerLevel level;
    private final UUID id;
    private final @Nullable BlockPos city;
    private final RoaProgress progress;
    private final RoaStudy study;
    private final boolean recovery;
    private final boolean privateWorld;
    private Step step;
    private @Nullable SceneSite preferred;
    private @Nullable RoaGuidance guidance;
    private @Nullable TurningPointSite site;
    private @Nullable NpcDialogues.PersonalTurn prompt;
    private Vec3 origin;
    private long since;
    private long revision;
    private long stageRevision;
    private int lastDreamEnd;
    private boolean hidden;
    private boolean preloading;
    private boolean forceShortcut;
    private boolean waitingForPair;

    private TurningPointScene(ServerPlayer p, UUID id, Step step, boolean recovery, @Nullable BlockPos city) {
        player = p;
        connection = p.connection;
        level = p.serverLevel();
        this.id = id;
        this.city = city;
        this.recovery = recovery;
        privateWorld = solo(player);
        progress = RoaStory.read(player);
        study = RoaStudy.read(player);
        origin = player.position();
        change(step);
    }

    private long now() { return level.getGameTime(); }
    private int age() { return Math.toIntExact(now() - since); }
    private void change(Step next) {
        step = next;
        since = now();
        hidden = false;
        stageRevision = revision + 1;
    }

    public static boolean solo(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        return !server.isDedicatedServer() && !server.isPublished() && server.isSingleplayerOwner(player.getGameProfile())
                && server.getPlayerList().getPlayers().stream().noneMatch(p -> p != player && !p.isFakePlayer());
    }

    public static boolean busy(ServerPlayer player) {
        var scene = SESSIONS.get(player);
        return ChapterJourney.moving(player) || scene != null && switch (scene.step) {
            case HOLD, OUTSIDE, DREAM, CROSSING, LANDING, REVEAL -> true;
            default -> false;
        };
    }

    public static boolean occupied(ServerPlayer player) {
        var scene = SESSIONS.get(player);
        return ChapterJourney.moving(player) || scene != null && scene.step != Step.WAKE && scene.step != Step.WALK;
    }

    private static Component message(String key) { return Component.translatable(MSG + key); }
    private static void info(ServerPlayer player, String key) { player.displayClientMessage(message(key), true); }

    static boolean eligible(ServerPlayer p) {
        return VoyageService.canStage(p) && RoaEra.consistent(p) && RoaEra.after(p.serverLevel().getServer())
                && LegacyOmenNotice.completed(RoaStory.read(p), RoaStudy.read(p)) && TurningPointGuard.ready(p);
    }

    static void afterOmen(ServerPlayer p, SceneSite field) {
        var initial = p.serverLevel();
        var connection = p.connection;
        var server = initial.getServer();
        // The original choice must release its NPCs and its personal turn before this callback.
        server.tell(new TickTask(server.getTickCount(), () -> {
            if (initial == p.serverLevel() && p.connection == connection && !p.hasDisconnected()
                    && server.getPlayerList().getPlayer(p.getUUID()) == p && DemonWorlds.portalSealed(initial)
                    && !request(p, field, false)) LegacyOmenNotice.finish(p, p.getDisplayName());
        }));
    }

    static boolean request(ServerPlayer p, boolean force) { return request(p, null, force); }

    private static boolean request(ServerPlayer p, @Nullable SceneSite field, boolean force) {
        var world = p.serverLevel();
        var server = world.getServer();
        if (!server.isSameThread() || !DemonWorlds.portalSealed(world) || ChapterJourney.active(server)
                || ChapterVote.active(server) || !eligible(p) || NpcDialogues.reading(p) || occupied(p)
                || force && !RoaVote.mayForce(p)) {
            info(p, "stand");
            return false;
        }
        var env = RoaStory.world(world);
        if (env == null) return false;
        var city = env.landmarks().at("city_origin");
        remove(p);
        var scene = new TurningPointScene(p, UUID.randomUUID(), Step.WALK, false, city);
        scene.preferred = field;
        scene.forceShortcut = force;
        scene.guidance = RoaGuidance.forPlayer(p, city);
        SESSIONS.put(p, scene);
        try {
            scene.walk();
            return SESSIONS.get(p) == scene || ChapterVote.active(server);
        } catch (RuntimeException bad) {
            scene.failure(bad);
            return false;
        }
    }

    private void walk() {
        var server = level.getServer();
        if (!DemonWorlds.portalSealed(level) || !sameOwner() || privateWorld != solo(player) || !unchanged()
                || ChapterVote.active(server) || ChapterJourney.active(server) || age() > WALK_LIMIT) {
            close();
            return;
        }
        if (NpcDialogues.reading(player) || !eligible(player)) return;
        site = TurningPointSite.find(player, city, preferred);
        if (site != null) {
            guidance.hide();
            if (privateWorld) ask();
            else {
                close();
                if (!ChapterVote.offer(player, site, forceShortcut)) info(player, "stand");
            }
            return;
        }
        if (SceneSite.NORTH.near(city, player.position(), 6)) preferred = SceneSite.SOUTH;
        else if (SceneSite.SOUTH.near(city, player.position(), 6)) preferred = SceneSite.NORTH;
        if (age() == 0) info(player, "find");
        guidance.route(TurningPointSite.meeting(city, preferred), message("find"), now());
    }

    public static boolean resume(ServerPlayer p) throws IOException {
        if (!VoyageService.canStage(p) || DemonWorlds.identity(p.serverLevel()).isEmpty()
                || NpcDialogues.reading(p) || occupied(p) || !TurningPointGuard.ready(p)) return false;
        var first = FirstArrival.read(p);
        if (first == null || first.stage() != FirstArrival.Stage.DREAM_PENDING) return false;
        remove(p);
        var scene = new TurningPointScene(p, UUID.randomUUID(), Step.ASK, true, null);
        SESSIONS.put(p, scene);
        scene.ask();
        return scene.prompt != null;
    }

    private void ask() {
        origin = player.position();
        change(Step.ASK);
        prompt = NpcDialogues.personal(player, Component.translatable(UI + "title"),
                recovery ? message("resume") : Component.translatable(UI + "single.body"),
                new NpcDialogues.Option(Component.translatable(UI + "single.confirm"), () -> {
                    if (SESSIONS.get(player) != this || step != Step.ASK || prompt == null
                            || !prompt.open() || !safeToStart() || age() >= PROMPT_LIMIT) { close(); return; }
                    prompt.dismiss();
                    prompt = null;
                    change(Step.CONFIRMED);
                }), new NpcDialogues.Option(Component.translatable(UI + "single.cancel"), this::close));
        if (prompt == null) close();
        else if (!recovery) preload(true);
    }

    // The solo question has no vote. Keep the personal preload through confirmation and camp preparation.
    private void preload(boolean start) {
        if (preloading == start) return;
        preloading = start;
        if (player.connection != connection || player.hasDisconnected() || !connection.isAcceptingMessages()) return;
        try {
            PacketDistributor.sendToPlayer(player, TurningPointCountdownPayload.handoff(id, start, true));
        } catch (RuntimeException ex) {
            JoblessReincarnation.LOGGER.debug("Missing solo chapter audio prefetch", ex);
        }
    }

    private boolean sameOwner() {
        return player.serverLevel() == level && connection == player.connection && connection.player == player
                && !player.isRemoved() && player.isAlive() && !player.hasDisconnected()
                && connection.isAcceptingMessages() && level.getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private boolean unchanged() {
        return progress.equals(RoaStory.read(player)) && study.equals(RoaStudy.read(player));
    }

    private boolean safeToStart() {
        if (!sameOwner() || !unchanged() || age() < 0 || origin.distanceToSqr(player.position()) > .25) return false;
        if (recovery) return DemonWorlds.identity(level).isPresent() && VoyageService.canStage(player)
                && TurningPointGuard.ready(player);
        return privateWorld && solo(player) && eligible(player) && site != null && site.valid(player);
    }

    static void hold(ServerPlayer p, UUID session) {
        remove(p);
        SESSIONS.put(p, new TurningPointScene(p, session, Step.HOLD, false, null));
    }

    static void outside(ServerPlayer p, UUID session, TurningPointSite site) {
        var scene = owned(p, session);
        if (scene == null || scene.step != Step.HOLD) throw new IllegalStateException("No stage reservation");
        scene.site = site;
        scene.origin = p.position();
        scene.change(Step.OUTSIDE);
        scene.cue(Stage.OUTSIDE);
        scene.preload(false);
    }

    static void dream(ServerPlayer p, UUID session) throws IOException {
        var scene = owned(p, session);
        if (scene == null || scene.step != Step.OUTSIDE && scene.step != Step.HOLD)
            throw new IOException("Dream without a scene");
        var record = FirstArrival.read(p);
        if (record == null || record.stage() != FirstArrival.Stage.DREAM_PENDING)
            throw new IOException("No first arrival");
        scene.change(Step.DREAM);
        scene.lastDreamEnd = TurningPointScript.nextDream(0);
        scene.cue(Stage.DREAM);
    }

    static boolean presenting(ServerPlayer p, UUID session) {
        var scene = owned(p, session);
        return scene != null && scene.step == Step.OUTSIDE && scene.sameOwner() && scene.stillHere();
    }

    static boolean crossing(ServerPlayer p, UUID session) {
        var scene = owned(p, session);
        return scene != null && scene.step == Step.CROSSING && scene.age() >= TurningPointScript.duration(Stage.CROSSING);
    }

    public static boolean departing(ServerPlayer p, UUID session) {
        var scene = owned(p, session);
        return crossing(p, session) && scene.sameOwner() && scene.origin.distanceToSqr(p.position()) <= .25
                && ChapterJourney.authorizedDeparture(p, session);
    }

    static void sent(ServerPlayer player, UUID session) {
        var scene = owned(player, session);
        if (scene != null && scene.step == Step.CROSSING) scene.change(Step.LANDING);
    }

    public static void transferFailed(ServerPlayer player, UUID session) {
        var scene = owned(player, session);
        if (scene != null) scene.cancel();
    }

    static void release(ServerPlayer player, UUID session) {
        var scene = owned(player, session);
        if (scene != null && scene.step != Step.REVEAL && scene.step != Step.WAKE) scene.close();
    }

    static boolean holds(ServerPlayer p, UUID session) {
        var scene = owned(p, session);
        return scene != null && scene.sameOwner() && scene.step != Step.WAKE && scene.step != Step.REVEAL;
    }

    private static @Nullable TurningPointScene owned(ServerPlayer p, UUID session) {
        var scene = SESSIONS.get(p);
        return scene != null && scene.id.equals(session) ? scene : null;
    }

    private void cue(Stage stage) {
        int elapsed = Math.clamp(age(), 0, Math.max(0, TurningPointScript.duration(stage)-1));
        var packet = stage == Stage.OUTSIDE
                ? new TurningPointPayload(id, ++revision, stage, elapsed, TurningPointScript.duration(stage), now(),
                        site.centre(), site.focus(), site.companion(), site.guard(), site.performer())
                : TurningPointPayload.personal(id, ++revision, stage, elapsed, now());
        PacketDistributor.sendToPlayer(player, packet);
    }

    // NEXT consumes exactly one page. SKIP is idempotent for this stage, even if the
    // next automatic page or an earlier NEXT crossed the input on the wire.
    static boolean accepts(Action action, long received, long first, long current) {
        return received >= first && received <= current && (action == Action.SKIP || received == current);
    }

    public static void answer(ServerPlayer p, TurningPointActionPayload action) {
        if (!p.serverLevel().getServer().isSameThread()) return;
        var scene = owned(p, action.session());
        if (scene == null || !scene.sameOwner()
                || !accepts(action.action(), action.revision(), scene.stageRevision, scene.revision)) return;
        if (scene.step == Step.REVEAL) {
            // Purely presentation. Only a confirmed, persisted arrival can create REVEAL.
            if (action.action() == Action.REVEAL_TIMEOUT) scene.close();
            else if (action.action() == Action.REVEALED) scene.change(Step.WAKE);
            return;
        }
        if (scene.hidden || scene.step != Step.OUTSIDE && scene.step != Step.DREAM) return;
        int age = scene.age();
        if (action.action() == Action.SKIP) {
            scene.hidden = true;
            p.displayClientMessage(Component.translatable("hud.jobless_reincarnation.tp1.skip.done"), true);
            return;
        }
        if (action.action() != Action.NEXT || scene.step != Step.DREAM || !TurningPointScript.canAdvance(age)
                || scene.lastDreamEnd != TurningPointScript.nextDream(age)) return;
        scene.since -= scene.lastDreamEnd - age;
        scene.revision++;
    }

    private void tick() throws IOException {
        if (step == Step.WALK) {
            if (age() % 10 == 0 || !sameOwner()) walk();
            return;
        }
        if (!sameOwner() || age() < 0) { close(); return; }
        switch (step) {
            case ASK -> {
                if (prompt == null || !prompt.open() || !safeToStart() || age() >= PROMPT_LIMIT) close();
            }
            case CONFIRMED -> {
                if (age() == 0) return;
                if (!safeToStart() || NpcDialogues.reading(player)) { cancel(); return; }
                change(Step.HOLD);
                if (!ChapterJourney.beginPersonal(player, site, id, recovery)) cancel();
            }
            case HOLD, OUTSIDE, LANDING -> {
                if (age() > 1200 || !ChapterJourney.owns(player, id)) cancel();
            }
            case DREAM -> {
                if (!ChapterJourney.owns(player, id) || !stillHere()) { cancel(); return; }
                if (hidden || age() >= TurningPointScript.duration(Stage.DREAM)) {
                    var state = FirstArrival.recordDreamComplete(player);
                    if (state.stage() != FirstArrival.Stage.DEPARTURE_PENDING) { cancel(); return; }
                    change(Step.CROSSING);
                    cue(Stage.CROSSING);
                } else if (age() >= lastDreamEnd) {
                    lastDreamEnd = TurningPointScript.nextDream(age());
                    cue(Stage.DREAM);
                }
            }
            case CROSSING -> {
                if (!ChapterJourney.owns(player, id) || !stillHere() || age() > 540) cancel();
            }
            case REVEAL -> {
                if (age() > REVEAL_TIMEOUT || player.hurtTime > 0) close();
                else if (waitingForPair && (age() >= FirstFireParty.WATCH_TICKS || !FirstFire.awaitingPair(player))) {
                    waitingForPair = false;
                    change(Step.REVEAL); // Start the full terrain/REVEALED deadline at the actual cue.
                    cue(Stage.WAKE);
                }
            }
            case WAKE -> {
                if (age() >= TurningPointScript.duration(Stage.WAKE)) {
                    close();
                    FirstFire.invite(player);
                    return;
                }
                if (age() == 15 || age() == 85) announceArrival();
            }
            default -> throw new IllegalStateException("Unknown presentation step");
        }
    }

    private boolean stillHere() {
        return player.hurtTime == 0 && !player.isPassenger() && !player.isUsingItem()
                && origin.distanceToSqr(player.position()) <= .25 && !NpcDialogues.reading(player);
    }

    /** Called after the player's authenticated position acknowledgement or recovery of that same operation. */
    public static void wake(ServerPlayer p) {
        if (!p.serverLevel().getServer().isSameThread() || !p.isAlive() || p.hasDisconnected()) return;
        var previous = SESSIONS.get(p);
        if (previous != null && (previous.step == Step.LANDING || previous.step == Step.CROSSING)) {
            previous.change(Step.REVEAL);
            // The old CROSSING remains opaque. Its revision cannot acknowledge an unsent WAKE.
            previous.waitingForPair = FirstFire.awaitingPair(p);
            if (!previous.waitingForPair) previous.cue(Stage.WAKE);
            return;
        }
        if (!VoyageService.atCampReady(p) || NpcDialogues.reading(p) || occupied(p)) return;
        remove(p);
        var scene = new TurningPointScene(p, UUID.randomUUID(), Step.REVEAL, false, null);
        SESSIONS.put(p, scene);
        scene.cue(Stage.WAKE);
    }

    static void finishWake(ServerPlayer p) {
        var scene = SESSIONS.get(p);
        if (scene != null && scene.step == Step.WAKE) scene.close();
    }

    private void announceArrival() {
        if (NpcDialogues.reading(player) || !VoyageService.atCampReady(player)) { close(); return; }
        var fireplace = CampCompanion.centre(player).north(3);
        var hot = age() == 15 && level.hasChunkAt(fireplace)
                && level.getBlockState(fireplace).is(dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth"))
                && level.getBlockState(fireplace).getValue(BlockStateProperties.LIT)
                && level.getFluidState(fireplace).isEmpty();
        var line = FirstFire.wakeKey(player, age() == 85, hot);
        NpcDialogues.travelNotice(player, Component.translatable(UI + "title"), message(line));
    }


    private void failure(Exception e) {
        JoblessReincarnation.LOGGER.warn("Interrupted personal chapter for {}", player.getUUID(), e);
        cancel();
    }

    private void cancel() {
        close();
        if (sameOwner()) info(player, DemonWorlds.portalSealed(level) ? "gather.cancelled_site" : "retry");
    }

    private void close() {
        if (!SESSIONS.remove(player, this)) return;
        preload(false);
        if (prompt != null) prompt.dismiss();
        if (guidance != null) guidance.hide();
        if (revision != 0 && player.connection == connection && !player.hasDisconnected()
                && connection.isAcceptingMessages()) cue(Stage.CLEAR);
    }

    private static void remove(ServerPlayer p) {
        var active = SESSIONS.get(p);
        if (active != null) active.close();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty()) return;
        for (var s : List.copyOf(SESSIONS.values())) {
            if (s.level.getServer() != e.getServer()) continue;
            try { s.tick(); } catch (IOException | RuntimeException problem) { s.failure(problem); }
        }
    }

    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) remove(p);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) remove(p);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) remove(p);
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        for (var s : List.copyOf(SESSIONS.values())) if (s.level.getServer() == event.getServer()) s.close();
    }
}
