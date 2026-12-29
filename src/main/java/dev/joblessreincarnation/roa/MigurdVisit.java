package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.MigurdDiary;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.MigurdGroup.Station;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Physical company is shared. A reader, their answers and their rewards never are. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class MigurdVisit {
    private static final Map<ServerLevel, MigurdVisit> VISITS = new IdentityHashMap<>();
    // A failed scene is removed, so its backoff cannot live on the scene itself.
    private static final Map<ServerLevel, Long> RETRY_AFTER = new IdentityHashMap<>();
    private static final long RETRY_TICKS = 200;
    static final long ROAD_TICKS = 100;
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.migurd.";
    private static final String MESSAGE = "message.jobless_reincarnation.migurd.";
    private static final String HINT = "hint.jobless_reincarnation.migurd.";
    private static final long CALL_TICKS = 60;
    private static final long REST_TICKS = 24;
    private static final int GATE_VIEW = 64;
    private static final int GATE_RELEASE = 80;
    private static final int SITE_NOTICE = 20;
    private static final long VIEW_CHECK_TICKS = 100;
    private final ServerLevel level;
    private MigurdMeeting.Plan plan;
    private final MigurdParty actors;
    private final Map<ServerPlayer, Reader> readers = new IdentityHashMap<>();
    private final Map<ServerPlayer, Preview> previews = new IdentityHashMap<>();
    private final MigurdGroup<Reader> group = new MigurdGroup<>();
    private JourneyClock.Rest rest = new JourneyClock.Rest(false, this::beginRest);
    private @Nullable Station deployed;
    private boolean closed, bladePresented;
    private long trouble, retryGirl;
    // Keep only this live group's own completed farewells. A reader also pins the connection.
    private final LinkedHashSet<Reader> departures = new LinkedHashSet<>();
    private long handoffUntil;

    private MigurdVisit(ServerLevel level, MigurdMeeting.Plan plan) {
        this.level = level;
        this.plan = plan;
        actors = new MigurdParty(level, plan);
    }

    private static final class Preview {
        final ServerGamePacketListenerImpl connection;
        boolean validPass;
        long checkAt, nextTip;

        Preview(ServerPlayer player) { connection = player.connection; }
    }

    static boolean borrowed(ServerLevel w) {
        var scene = VISITS.get(w);
        return scene != null && scene.group.first() != null;
    }

    static @Nullable Component escort(ServerLevel level) {
        var scene = VISITS.get(level);
        var owner = scene == null ? null : scene.group.first();
        return owner == null ? null : owner.p.getDisplayName();
    }

    static boolean holdsCompanions(ServerLevel level) {
        var scene = VISITS.get(level);
        return scene != null && (scene.group.first()!=null || scene.handingOff());
    }

    /** Inspect only this queue. A quest marker, a party member and a pending gift are not waiters. */
    static boolean waiting(ServerLevel level) {
        var scene = VISITS.get(level);
        return scene != null && scene.group.hasWaiter(Reader::queuedAndReady);
    }

    /** Accept only the original escort at its arrival milestone. The first-fire director
     * keeps the live pair on every failure and relinquishes it only on success. */
    static boolean takeEscort(ServerPlayer p, RuijerdActor guide, RoaActor eris) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread() || !candidate(p) || !FirstFire.engaged(p)
                || IslandJourney.busy(level) || !p.onGround() || NpcDialogues.reading(p)
                || !level.getWorldBorder().isWithinBounds(p.getBoundingBox())
                || !level.isPositionEntityTicking(p.blockPosition())) return false;
        var scene = VISITS.get(level);
        final Reader reader;
        if (cooling(level, level.getGameTime())) return false;
        try {
            if (!FirstFireProgress.visiting(p)) return false;
            if (scene == null) {
                var plan = MigurdMeeting.resolve(level);
                if (plan == null) return false;
                scene = new MigurdVisit(level, plan);
            }
            if (scene.closed || scene.group.first() != null || scene.handingOff()
                    || !FireEscort.within(p.position(), scene.plan.gate(), 6)
                    || !level.isPositionEntityTicking(scene.plan.gate())) return false;
            var progress = MigurdProgress.read(p);
            if (progress.step() != Step.GATE) return false;
            var current = scene.readers.get(p);
            if (current != null && (!current.present() || current.left || !current.progress.equals(progress)))
                return false;
            reader = current == null ? scene.new Reader(p, progress) : current;
        } catch (IOException | RuntimeException failure) {
            RETRY_AFTER.put(level, level.getGameTime() + RETRY_TICKS);
            FirstFire.problem(p, failure);
            return false;
        }

        if (!scene.actors.takeEscort(guide, eris)) return false;
        scene.readers.put(p, reader);
        scene.group.join(reader);
        scene.deployed = Station.GATE;
        reader.activity.reset();
        VISITS.put(level, scene);
        reader.introduceControls();
        return true;
    }

    static boolean waitingForFarewell(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel());
        if (scene == null || !scene.departures.contains(scene.readers.get(p))) return false;
        var remaining = scene.group.members();
        return !remaining.isEmpty() && remaining.stream().allMatch(r -> r.progress.step() == Step.FAREWELL);
    }

    /** Personal answers are already durable. These references expire with the gate scene. */
    static List<ServerPlayer> roadParty(ServerLevel level) {
        var scene = VISITS.get(level);
        if (scene == null || !scene.transferable(scene.now())) return List.of();
        return scene.departures.stream().filter(scene::departedHere).map(r -> r.p).toList();
    }

    /** Any admitted member of this departure can carry the two original bodies, once. */
    static @Nullable MigurdParty.Outgoing takeForRoad(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel());
        if (scene == null || !scene.level.getServer().isSameThread() || !scene.handingOff()) return null;
        var reader = scene.readers.get(p);
        if (reader == null || !scene.departures.contains(reader) || !scene.departedHere(reader)) return null;
        if (!scene.transferable(scene.now())) {
            scene.releasePair();
            return null;
        }
        var pair = scene.actors.releaseForRoad();
        scene.departures.clear();
        if (pair == null) scene.releasePair();
        return pair;
    }

    static boolean reunion(ServerPlayer p) {
        var scene=VISITS.get(p.serverLevel());
        return scene!=null && !scene.readers.isEmpty() && scene.plan.gate().closerToCenterThan(p.position(),10);
    }

    static boolean justDeparted(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel());
        var r = scene == null ? null : scene.readers.get(p);
        return r != null && r.saidFarewell && r.present() && r.progress.step() == Step.TRAVEL;
    }

    static boolean pending(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel());
        var r = scene == null ? null : scene.readers.get(p);
        return r != null && r.progress.step() != Step.TRAVEL;
    }

    static boolean guiding(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel());
        var reader = scene == null ? null : scene.readers.get(p);
        return reader != null && reader.destination != null;
    }

    static void depart(ServerPlayer p) {
        var scene = VISITS.get(p.serverLevel().getServer().overworld());
        if (scene != null) {
            scene.previews.remove(p);
            scene.withdraw(p);
        }
    }

    static boolean interact(ServerPlayer player, Entity entity) {
        var scene = VISITS.get(player.serverLevel());
        if (scene == null) return false;
        var role = scene.actors.roleOf(entity);
        if (role == null) return false;
        var reader = scene.readers.get(player);
        if (role == Role.GATEKEEPER && (reader == null || FirstFire.engaged(player))) {
            scene.previewReply(player, entity);
        } else if (reader != null && reader.active() && !NpcDialogues.reading(player)
                && !FirstFire.engaged(player)) {
            reader.contact(role, (Mob) entity);
        }
        // Surrogate bodies may never fall through to an estate lesson.
        return true;
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        var old = VISITS.get(event.getServer().overworld());
        RETRY_AFTER.remove(event.getServer().overworld());
        if (old != null) old.close();
    }

    private static boolean cooling(ServerLevel level, long time) {
        var until = RETRY_AFTER.get(level);
        if (until == null) return false;
        if (time < until) return true;
        RETRY_AFTER.remove(level);
        return false;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var level = event.getServer().overworld();
        var scene = VISITS.get(level);
        long now = level.getGameTime();
        if (scene == null && cooling(level, now)) return;
        try {
            if (now % 10 == 0 && DemonWorlds.phase(level) == DemonWorlds.Phase.OPEN) {
                MigurdMeeting.Plan local = null;
                for (var p : level.players()) {
                    if (!possibleVisitor(p) || !nearVillage(p)) continue;
                    if (local == null) local = MigurdMeeting.resolve(level);
                    if (local == null) break;
                    boolean viewing = byGate(local, p, GATE_VIEW)
                            || scene != null && scene.retainedPreview(p);
                    boolean entering = candidate(p) && !FirstFire.engaged(p) && canEnter(local, p);
                    if (!viewing && !entering) continue;
                    if (scene != null && !scene.revise(local)) {
                        scene.close();
                        scene = null;
                    }
                    if (scene == null) {
                        scene = new MigurdVisit(level, local);
                        VISITS.put(level, scene);
                    }
                    if (viewing) scene.preview(p, now);
                    if (entering) scene.welcome(p);
                }
            }
            if (scene != null) scene.update(now);
        } catch (RuntimeException failure) {
            RETRY_AFTER.put(level, now + RETRY_TICKS);
            if (scene != null) scene.close();
            JoblessReincarnation.LOGGER.warn("Village scene interrupted. Keeping individual checkpoints.",failure);
        }
    }

    private boolean revise(MigurdMeeting.Plan local) {
        if (plan.equals(local)) return true;
        if (!plan.meeting().equals(local.meeting()) || !plan.gate().equals(local.gate())) return false;
        plan = local;
        actors.revise(local);
        retryGirl = 0;
        return true;
    }

    private static boolean candidate(ServerPlayer p) {
        return possibleVisitor(p) && FirstFire.canVisitVillage(p);
    }

    private static boolean possibleVisitor(ServerPlayer p) {
        var level = p.serverLevel();
        return level == level.getServer().overworld() && p.connection != null && p.connection.player == p
                && !p.hasDisconnected() && p.connection.isAcceptingMessages()
                && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p && level.getEntity(p.getUUID()) == p
                && RoaStory.eligible(p) && !p.isChangingDimension() && !p.wonGame && !VoyageService.hasTrip(p)
                && !TurningPointScene.occupied(p);
    }

    private static boolean byGate(MigurdMeeting.Plan plan, ServerPlayer p, int radius) {
        return plan.gate().getBottomCenter().distanceToSqr(p.position()) <= radius * radius;
    }

    private static boolean canEnter(MigurdMeeting.Plan plan, ServerPlayer p) {
        return byGate(plan, p, GATE_VIEW) || inRange(plan, p, 30);
    }

    // The outer band only holds a previously admitted connection. Never use it to start a visit.
    private boolean retainedPreview(ServerPlayer p) {
        var view = previews.get(p);
        return view != null && view.connection == p.connection && view.validPass
                && byGate(plan, p, GATE_RELEASE);
    }

    private boolean nearGate(ServerPlayer p) {
        return p.serverLevel() == level && possibleVisitor(p)
                && (byGate(plan, p, GATE_VIEW) || retainedPreview(p));
    }

    /** Read the real visit receipt only when a nearby connection enters or needs refresh.
     * The watcher is never admitted to a scene, even if they already had a diary marker. */
    private void preview(ServerPlayer p, long time) {
        if (closed || !nearGate(p)) return;
        var view = previews.get(p);
        if (view == null || view.connection != p.connection) {
            view = new Preview(p);
            previews.put(p, view);
        }
        if (time < view.checkAt) return;
        view.checkAt = time + VIEW_CHECK_TICKS;
        try { view.validPass = FirstFireProgress.visiting(p); }
        catch (IOException invalid) { view.validPass = false; }
    }

    private void previewReply(ServerPlayer p, Entity rowin) {
        if (!nearGate(p) || NpcDialogues.reading(p) || !NpcDialogues.validSpeaker(p,rowin)) return;
        long time = now();
        preview(p, time);
        var view = previews.get(p);
        if (view != null && view.validPass && time >= view.nextTip) {
            view.nextTip = time + 50;
            p.displayClientMessage(Component.translatable(MESSAGE + "still_walking"), true);
        }
    }

    /** Do not even warm the village plan while reading a diary at camp or back home. */
    private static boolean nearVillage(ServerPlayer p) {
        var atlas = DemonWorlds.active(p.serverLevel().getChunkSource().randomState());
        if (atlas == null || atlas.marks().size() < 2) return false;
        var centre = atlas.marks().get(1);
        return Math.abs(p.getX()-centre.x()) < 224 && Math.abs(p.getZ()-centre.z()) < 224;
    }

    private static boolean inRange(MigurdMeeting.Plan plan, ServerPlayer p, int reach) {
        for (var f : List.of(plan.gate(), plan.meeting(), plan.door(), plan.hearth()))
            if (f.closerToCenterThan(p.position(), reach)) return true;
        return false;
    }

    private void welcome(ServerPlayer p) {
        if (readers.containsKey(p) || FirstFire.engaged(p) || !canEnter(plan, p) || cooling(level, now())) return;
        try {
            if (FirstFireProgress.visiting(p))
                readers.put(p, new Reader(p, MigurdProgress.read(p)));
        } catch (IOException | RuntimeException failure) {
            RETRY_AFTER.put(level, now() + RETRY_TICKS);
            FirstFire.problem(p, failure);
        }
    }

    private long now() { return level.getGameTime(); }

    private void withdraw(ServerPlayer p) {
        Reader old = readers.remove(p);
        if (old != null) {
            old.clear();
            free(old);
        }
        if (readers.isEmpty() && previews.isEmpty()) close();
    }

    private void beginRest(ServerPlayer p) {
        var reader = readers.get(p);
        if (reader == null || reader.connection != p.connection || reader.progress.step() != Step.OVERNIGHT) return;
        reader.guide(null,null);
        reader.sleepUntil = now()+REST_TICKS;
        NpcDialogues.travelNotice(p,Component.empty(),Component.translatable(MESSAGE+"sleep_narration"));
    }

    private void free(Reader r) {
        boolean member = group.contains(r);
        if (member) rest.cancel();
        group.leave(r);
        if (member && group.first() == null) rest = new JourneyClock.Rest(false, this::beginRest);
        r.called = -1;
        r.explanationPending = false;
        r.nextOffer = 0;
        boolean leaving = departures.remove(r);
        if (member && group.first() == null) {
            // The last reader may log out with an unanswered page. Their own answer is
            // never inferred, but someone who already finished may take the same pair.
            holdForRoad();
        } else if (leaving && departures.isEmpty() && group.first() == null) releasePair();
        refreshGatePose();
    }

    private void releasePair() {
        departures.clear();
        deployed = null;
        actors.hide(Role.RUIJERD);
        actors.hide(Role.ERIS);
    }

    private void sendOff(Reader r) {
        rest.cancel();
        departures.add(r);
        group.leave(r);
        if (group.first() == null) {
            rest = new JourneyClock.Rest(false, this::beginRest);
            holdForRoad();
        }
        refreshGatePose();
    }

    private void holdForRoad() {
        deployed = null;
        // Keep the original bodies only for live, confirmed travellers. A waiting
        // gate group keeps its priority, and losing a traveller never extends the hold.
        handoffUntil = now() + ROAD_TICKS;
        if (!transferable(now()) || waiting(level)) releasePair();
    }

    private boolean handingOff() {
        return group.first() == null && !departures.isEmpty();
    }

    private boolean departedHere(Reader r) {
        return readers.get(r.p) == r && r.saidFarewell && !r.left
                && r.progress.step() == Step.TRAVEL && r.present();
    }

    private boolean transferable(long time) {
        return handingOff() && time < handoffUntil && departures.stream().anyMatch(this::departedHere);
    }

    private void close() {
        if (closed) return;
        closed = true;
        rest.cancel();
        VISITS.remove(level, this);
        departures.clear();
        for (var r : readers.values()) r.clear();
        readers.clear();
        previews.clear();
        actors.close();
    }

    private static Component name(Role role) {
        String key = switch (role) {
            case RUIJERD -> "ruijerd_superdia";
            case ERIS -> "eris_boreas";
            case GATEKEEPER -> "rowin_migurdia";
            case MOTHER -> "rokari_migurdia";
            case CHIEF -> "rokus_migurdia";
            case GIRL -> "migurd_villager_girl";
        };
        return Component.translatable("entity.jobless_reincarnation." + key);
    }

    private void update(long now) {
        for (var p : new ArrayList<>(readers.keySet()))
            if (!readers.get(p).present()) withdraw(p);
        previews.entrySet().removeIf(e -> e.getValue().connection != e.getKey().connection || !nearGate(e.getKey()));
        if (closed || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN
                || readers.isEmpty() && previews.isEmpty()) {
            close();
            return;
        }
        if (readers.isEmpty()) {
            for (var role : Role.values()) if (role != Role.GATEKEEPER) actors.hide(role);
            var viewers = previews.entrySet().stream().filter(e -> e.getValue().validPass && now < e.getValue().checkAt)
                    .map(Map.Entry::getKey).toList();
            if (viewers.isEmpty()) actors.hide(Role.GATEKEEPER);
            else if (actors.tick(viewers, List.of())) put(Role.GATEKEEPER, plan.gatekeeper());
            else close();
            return;
        }
        if (handingOff() && (!transferable(now) || IslandJourney.busy(level) || waiting(level))) releasePair();
        // A visitor arriving with the previous escort may still be in the preview list.
        // Include them for facing only, without enrolling them or sharing another reader's marker.
        var visitors = new ArrayList<>(readers.keySet());
        previews.forEach((visitor,view) -> {
            if (!readers.containsKey(visitor) && view.validPass && now < view.checkAt) visitors.add(visitor);
        });
        var participants = group.members().stream().map(r -> r.p).toList();
        if (!actors.tick(visitors, participants, this::speaking)) {
            RETRY_AFTER.put(level, now + RETRY_TICKS);
            close();
            return;
        }
        if (!handingOff() && group.first() == null && !IslandJourney.busy(level)
                && readers.values().stream().anyMatch(r -> r.automatic() || group.waiting(r) && r.queuedAndReady())
                && FirstFire.yieldToVillage(level)) {
            var promoted = group.promote(Reader::queuedAndReady);
            if (promoted != null) promoted.joined(false);
            else for (var p : level.players()) {
                var r = readers.get(p);
                if (r != null && r.automatic() && r.active() && !NpcDialogues.reading(p)) {
                    group.join(r);
                    r.activity.reset();
                    r.introduceControls();
                    break;
                }
            }
        }
        boolean reading = group.members().stream().anyMatch(Reader::inConversation);
        // A personal OVERNIGHT receipt is durable. Fast-forward only on fresh,
        // unanimous choices by this exact group, never from a restored receipt.
        if (rest.pending()) {
            // A reader may walk to the gate independently without withdrawing the vote.
            rest.tick(level, group.members().stream().map(r -> r.p).toList(), now,
                    group.members().stream().allMatch(Reader::present));
        }
        if (!reading) deployed = rest.holding() ? Station.HEARTH
                : group.destination(r -> r.progress.step());
        boolean staging = arrange();
        refreshGatePose();
        if (!staging && now >= trouble) {
            for (var r : group.members()) {
                if (!byGate(plan, r.p, SITE_NOTICE) || !IslandJourney.siteActive(level, r.p.blockPosition())
                        || !IslandJourney.siteActive(level, plan.gate())) continue;
                trouble = now + 200;
                r.tip("site_unavailable");
            }
        }
        boolean contested = group.first() != null && (waiting(level) || IslandJourney.waiting(level));
        for (var r : List.copyOf(readers.values())) r.update(now, contested);
    }

    private boolean put(Role role, BlockPos where) {
        return actors.actor(role) == null ? actors.show(role, where, name(role)) : actors.move(role, where);
    }

    private boolean speaking(Role role, ServerPlayer visitor) {
        var reader = readers.get(visitor);
        if (reader == null || reader.answering == null) return false;
        var anchor = reader.answering;
        // One named scene keeps the clicked anchor, even as the speakers exchange lines.
        // The gate interview includes both Rowin and Rokus; the farewell includes both parents.
        boolean addressed = role == anchor
                || (role == Role.CHIEF && anchor == Role.GATEKEEPER && reader.awaitingChief() && chiefAtPost())
                || (role == Role.GATEKEEPER && anchor == Role.CHIEF && reader.awaitingChief())
                || (role == Role.MOTHER && anchor == Role.GATEKEEPER
                    || role == Role.GATEKEEPER && anchor == Role.MOTHER)
                    && (reader.progress.step() == Step.FAREWELL || reader.progress.step() == Step.TRAVEL);
        var mob = addressed ? actors.actor(anchor) : null;
        return mob != null && NpcDialogues.hasReader(mob) && reader.inConversation();
    }

    private boolean arrange() {
        boolean ok = put(Role.GATEKEEPER, plan.gatekeeper());
        boolean called = chiefCalled();
        boolean family = readers.values().stream().anyMatch(r -> r.progress.step() == Step.FAREWELL
                || r.progress.step() == Step.TRAVEL);
        boolean indoor = readers.values().stream().anyMatch(r -> r.progress.step() != Step.GATE);
        if (family) ok &= put(Role.MOTHER, plan.gateOffset(1, -2));
        if (called) ok &= sendChief();
        else if ((deployed != Station.GATE && indoor) || actors.actor(Role.CHIEF) != null)
            ok &= put(Role.CHIEF, plan.hearth());
        if (deployed != null) {
            BlockPos speaker = deployed == Station.HEARTH ? plan.hearth().west(2).north() : plan.gateOffset(-2, 1);
            BlockPos girl = deployed == Station.HEARTH ? plan.hearth().east(2) : plan.gateOffset(-2, -1);
            ok &= put(Role.RUIJERD, speaker);
            ok &= put(Role.ERIS, girl);
            if (deployed == Station.HEARTH) actors.sit();
        }
        // Keep the doorway and the three principal destinations available even on a resumed visit.
        if (indoor && now() >= retryGirl && !put(Role.GIRL, plan.girl())) retryGirl = now() + 20;
        return ok;
    }

    private BlockPos chiefAtGate() { return plan.gateOffset(1, 2); }

    private boolean chiefCalled() {
        return deployed == Station.GATE && group.members().stream().anyMatch(Reader::awaitingChief);
    }

    private boolean sendChief() {
        var gate = chiefAtGate();
        if (actors.headingFor(Role.CHIEF,gate)) return actors.move(Role.CHIEF,gate);
        // A cold or blocked hearth cannot be substituted with a new actor at the gate.
        // If a previous call sent Rokus away, first finish his actual return to the hearth.
        if (!put(Role.CHIEF,plan.hearth())) return false;
        return !actors.settled(Role.CHIEF,plan.hearth()) || actors.move(Role.CHIEF,gate);
    }

    private boolean chiefAtPost() {
        return deployed == Station.GATE && actors.settled(Role.CHIEF,chiefAtGate());
    }

    private boolean chiefDue(long time) {
        return deployed == Station.GATE && group.members().stream()
                .anyMatch(r -> r.awaitingChief() && time - r.called >= CALL_TICKS);
    }

    private void refreshGatePose() {
        var members = group.members();
        boolean calling = chiefCalled() && (!chiefDue(now()) || !chiefAtPost());
        // One departure never lowers the blade while another member is still at farewell.
        boolean farewell = members.stream().anyMatch(r -> MigurdGroup.station(r.progress.step()) == Station.FAREWELL);
        bladePresented = farewell && (bladePresented || deployed == Station.FAREWELL);
        actors.gatePose(calling, bladePresented);
    }

    @FunctionalInterface private interface Mutation { void apply() throws IOException; }

    private final class Reader {
        final ServerPlayer p;
        final ServerGamePacketListenerImpl connection;
        final RoaGuidance marker;
        MigurdProgress progress;
        @Nullable BlockPos destination;
        @Nullable Role answering;
        boolean left, promised, saidFarewell, explanationPending, controlsShown;
        final RoadTalk smallTalk = new RoadTalk();
        final MigurdGroup.Activity activity = new MigurdGroup.Activity();
        long called = -1, sleepUntil = -1, turn, lastTip = -100, nextOffer;
        @Nullable String prompt;

        Reader(ServerPlayer p, MigurdProgress loaded) {
            this.p = p;
            connection = p.connection;
            marker = RoaGuidance.forPlayer(p, plan.meeting());
            progress = loaded;
            if (progress.step() == Step.OVERNIGHT) sleepUntil = now();
        }

        boolean present() {
            return !closed && level == p.level() && p.connection == connection
                    && candidate(p) && (byGate(plan, p, GATE_RELEASE)
                    || progress.step() != Step.GATE && inRange(plan, p, 48)) && progress.belongsTo(p);
        }

        boolean automatic() {
            return !left && !FirstFire.engaged(p) && progress.step() != Step.TRAVEL && !group.waiting(this)
                    && (byGate(plan, p, GATE_VIEW)
                    || progress.step() != Step.GATE && plan.hearth().closerToCenterThan(p.position(), 14));
        }

        boolean active() {
            return present() && VoyageService.safeActivity(p,false) && TurningPointGuard.ready(p);
        }

        boolean queuedAndReady() {
            return !left && progress.step() != Step.TRAVEL && !NpcDialogues.reading(p) && active();
        }

        boolean inConversation() { return answering != null && NpcDialogues.reading(p); }

        boolean awaitingChief() { return progress.step() == Step.GATE && called >= 0; }

        private void introduceControls() {
            if (controlsShown) return;
            controlsShown = true;
            p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.journey.leave_hint"));
        }

        void joined(boolean reunion) {
            rest.cancel();
            left = false; activity.reset();
            p.sendSystemMessage(Component.translatable(MESSAGE + (reunion ? "party.rejoined" : "party.joined")));
            introduceControls();
        }

        void leave(boolean announce) {
            free(this);
            left = true;
            clear();
            if (announce) p.sendSystemMessage(Component.translatable(MESSAGE + "party.left"));
        }

        void clear() {
            turn++;
            answering = null;
            guide(null,null);
        }

        void tip(String text) {
            if (now()-lastTip < 50) return;
            lastTip = now();
            p.displayClientMessage(Component.translatable(MESSAGE + text), true);
        }

        void guide(@Nullable BlockPos target, @Nullable String key) {
            if (target == null || key == null
                    || dev.joblessreincarnation.encounter.coyote.DenBattles.showingMarker(p)) {
                marker.relinquish();
                destination = null;
                prompt = null;
                return;
            }
            if (!java.util.Objects.equals(prompt,key)) marker.hide();
            destination = target;
            prompt = key;
            marker.route(target, Component.translatable(HINT + key), now());
        }

        void update(long time, boolean contested) {
            if (answering != null && !inConversation()) {
                answering = null;
                turn++;
            }
            boolean talking = inConversation();
            if (group.contains(this) && activity.expired(time,p.position(),contested,talking)) {
                leave(true);
                return;
            }
            if (explanationPending && awaitingChief() && time - called >= CALL_TICKS && group.contains(this)) {
                explanationPending = false;
                notice(Role.RUIJERD,"gate.ruijerd_explain_telepathy");
            }
            if (talking) return;
            if (time % 5 != 0) return;
            if (group.contains(this) && progress.step() == Step.OVERNIGHT && !rest.waiting(p) && time >= sleepUntil)
                write(() -> changed(progress.advance(p,Step.FAREWELL)));
            if (group.contains(this) && progress.step() == Step.GATE && called >= 0 && time >= called+CALL_TICKS
                    && chiefAtPost() && active()
                    && !NpcDialogues.reading(p) && time >= nextOffer) {
                // Make just one unsolicited follow-up to the player's explicit request.
                nextOffer = Long.MAX_VALUE;
                var gate = actors.actor(Role.GATEKEEPER);
                if (gate != null && NpcDialogues.validSpeaker(p,gate)) contact(Role.GATEKEEPER,gate);
            }
            if (time % 10 != 0) return;
            if (left) { guide(null,null); return; }
            if (progress.step() == Step.TRAVEL) {
                if (progress.canClaimBlade()) guide(plan.gate(),"reclaim_blade");
                else guide(null,null);
            } else if (!group.contains(this) || progress.step() == Step.GATE) {
                guide(plan.gate(), group.contains(this) && awaitingChief() && !chiefAtPost() ? "wait_chief" : "enter_gate");
            } else if (progress.step() == Step.HEARTH) guide(plan.hearth(),"chief_hearth");
            else if (progress.step() == Step.OVERNIGHT && rest.waiting(p) && !rest.holding())
                guide(plan.hearth(),"wait_rest");
            else if (progress.step() == Step.FAREWELL) guide(plan.farewell(),"farewell_gate");
            else guide(null,null);
        }

        void changed(MigurdProgress next) {
            if (next.equals(progress)) return;
            if (progress.step() == Step.GATE && next.step() != Step.GATE) {
                called = -1;
                explanationPending = false;
                nextOffer = 0;
            }
            progress = next;
            activity.reset();
            refreshGatePose();
            MigurdDiary.changed(p,next);
        }

        void write(Mutation task) {
            try {
                task.apply();
            } catch (IOException | RuntimeException error) {
                RETRY_AFTER.put(level, now() + RETRY_TICKS);
                FirstFire.problem(p,error);
                withdraw(p);
            }
        }

        void offerSeat(Role role, Mob mob, BooleanSupplier valid) {
            var leader = group.first();
            if (leader == null) {
                var traveller = IslandJourney.escort(level);
                if (traveller != null) {
                    p.displayClientMessage(Component.translatable(MESSAGE+"companion_busy_named",traveller),true);
                    // This click is a fresh request, even after a deliberate earlier departure.
                    left = false;
                    group.waitForNext(this);
                    return;
                }
                if (!FirstFire.yieldToVillage(level)) {
                    FirstFire.companionHint(p);
                    return;
                }
                if (handingOff()) releasePair();
                if (group.join(this)) joined(left);
                return;
            }
            var who = leader.p.getDisplayName();
            BooleanSupplier offer = () -> valid.getAsBoolean() && group.first() == leader && leader.present();
            NpcDialogues.namedScene(p,mob,name(role),offer,
                    List.of(role == Role.ERIS || role == Role.RUIJERD
                            ? Component.translatable("dialogue.jobless_reincarnation.journey.party.invite", who)
                            : line("party.busy_prompt",who)),
                    option(left ? "rejoin" : "join", () -> {
                        if (offer.getAsBoolean() && group.join(this)) joined(left);
                    }),
                    option("wait", () -> {
                        if (offer.getAsBoolean()) {
                            left = false;
                            group.waitForNext(this);
                            p.sendSystemMessage(Component.translatable(MESSAGE+"party.waiting"));
                        }
                    }));
        }

        void contact(Role role, Mob mob) {
            if (role == Role.GIRL) {
                if (NpcDialogues.validSpeaker(p,mob)) actors.nod(p);
                return;
            }
            if (!NpcDialogues.validSpeaker(p,mob)) { tip("move_closer"); return; }
            if (!actors.settled(role)) { tip("still_walking"); return; }
            var snapshot = progress;
            long serial = ++turn;
            answering = role;
            activity.reset();
            boolean member = group.contains(this);
            BooleanSupplier valid = () -> turn == serial && readers.get(p) == this && progress == snapshot
                    && group.contains(this) == member && actors.actor(role) == mob && active()
                    && actors.settled(role) && NpcDialogues.validSpeaker(p,mob);
            if (role == Role.CHIEF && rest.waiting(p)) {
                if (!rest.holding()) p.displayClientMessage(Component.translatable(HINT+"wait_rest"),true);
                return;
            }
            if (role == Role.CHIEF && progress.step() != Step.GATE && progress.step() != Step.HEARTH
                    && plan.hearth().closerToCenterThan(mob.position(),6)) {
                meal(mob);
                return;
            }
            if (role == Role.GATEKEEPER && progress.step() == Step.TRAVEL
                    && progress.introduction() == Introduction.GUARANTOR && progress.bladeClaimed()
                    && actors.settled(Role.MOTHER)
                    && MigurdIntroductions.allowed(p,Introduction.TEACHER) && now() >= nextRecognition) {
                MigurdLines.revisit(p,mob,() -> valid.getAsBoolean() && actors.settled(Role.MOTHER),
                        answer -> write(() -> changed(snapshot.recognizeLater(p,answer))),
                        () -> nextRecognition = now()+200);
                return;
            }
            if (progress.step() == Step.TRAVEL) {
                if (role == Role.GATEKEEPER || role == Role.MOTHER) {
                    if (snapshot.canClaimBlade()) MigurdLines.reclaim(p,mob,valid, () -> write(this::claim));
                    else NpcDialogues.namedScene(p,mob,name(Role.GATEKEEPER),valid,
                            List.of(line("farewell.blade_already_claimed")));
                }
                return;
            }
            if (!member) { offerSeat(role,mob,valid); return; }
            if (role == Role.ERIS || role == Role.RUIJERD) {
                if (!p.isShiftKeyDown()) {
                    smallTalk.open(p,mob,RoadTalk.Leg.IN_VILLAGE,valid);
                    return;
                }
                NpcDialogues.namedScene(p,mob,name(role),valid,
                        List.of(Component.translatable("dialogue.jobless_reincarnation.journey.party.manage")),
                        new Option(Component.translatable("dialogue.jobless_reincarnation.journey.party.choice.stay"),()->{}),
                        option("leave", () -> leave(true)));
                return;
            }
            if (snapshot.step() == Step.HEARTH && role == Role.GATEKEEPER) {
                p.displayClientMessage(Component.translatable(HINT + "chief_hearth"),true);
                return;
            }
            var expected = MigurdGroup.station(snapshot.step());
            if (deployed != expected) {
                // A private page can briefly hold a later station while a new reader joins.
                var other = deployed == null || expected == null || deployed.ordinal() >= expected.ordinal()
                        ? null : group.members().stream().filter(r -> r != this && r.present()
                                && MigurdGroup.station(r.progress.step()) == deployed).findFirst().orElse(null);
                if (other != null) p.displayClientMessage(Component.translatable(
                        "message.jobless_reincarnation.journey.wait_teammate", other.p.getDisplayName()), true);
                else tip("still_walking");
                return;
            }
            if (!actors.settled(Role.RUIJERD) || !actors.settled(Role.ERIS)) { tip("still_walking"); return; }
            var at = deployed;
            BooleanSupplier ready = () -> valid.getAsBoolean() && deployed == at
                    && actors.settled(Role.RUIJERD) && actors.settled(Role.ERIS);
            switch (snapshot.step()) {
                case GATE -> {
                    if (called >= 0 && now() >= called + CALL_TICKS && !chiefAtPost()) {
                        tip("still_walking");
                        return;
                    }
                    if (called < 0 && role == Role.GATEKEEPER) {
                        MigurdLines.halt(p,mob,ready,this::summon);
                    } else if (called >= 0 && now() >= called+CALL_TICKS && chiefAtPost()
                            && (role==Role.CHIEF || role==Role.GATEKEEPER)) {
                        nextOffer = Long.MAX_VALUE;
                        MigurdLines.ask(p,mob,() -> ready.getAsBoolean() && chiefAtPost(),
                                a -> write(() -> changed(snapshot.introduce(p,a))));
                    }
                }
                case HEARTH -> {
                    if (role != Role.CHIEF || !plan.hearth().closerToCenterThan(mob.position(),6)) return;
                    Runnable sleep = () -> write(this::sleep);
                    if (promised) MigurdLines.rest(p,mob,ready,sleep,() -> {});
                    else MigurdLines.hearth(p,mob,ready,sleep,() -> promised = true);
                }
                case FAREWELL -> {
                    if (role != Role.MOTHER && role != Role.GATEKEEPER) return;
                    if (!actors.settled(Role.MOTHER)) { tip("still_walking"); return; }
                    MigurdLines.farewell(p,mob,() -> ready.getAsBoolean() && actors.settled(Role.MOTHER),
                            snapshot.recognized(), () -> write(() -> finish(true)), () -> write(() -> finish(false)));
                }
                default -> { }
            }
        }

        long nextRecognition;

        private void notice(Role source,String key) {
            NpcDialogues.travelNotice(p,name(source),line(key));
        }

        private void summon() {
            called = now();
            nextOffer = called + CALL_TICKS;
            sendChief();
            refreshGatePose();
            explanationPending = true;
            NpcDialogues.travelNotice(p,Component.empty(),line("gate.rowin_telepathy"));
            if (!chiefAtPost()) guide(plan.gate(),"wait_chief");
        }

        private void sleep() throws IOException {
            var food = new ItemStack(DemonSupplies.get("cooked_tortoise_meat")).get(DataComponents.FOOD);
            if (food == null) throw new IOException("No village meal");
            changed(progress.advance(p,Step.OVERNIGHT));
            p.getFoodData().eat(food);
            var members = group.members();
            if (members.stream().allMatch(r -> r == this || r.progress.step() == Step.HEARTH || rest.waiting(r.p))
                    && rest.confirm(level, members.stream().map(r -> r.p).toList(), p, now())) {
                if (!rest.holding()) guide(plan.hearth(),"wait_rest");
            } else {
                beginRest(p);
            }
        }

        private void meal(Mob chief) {
            write(() -> {
                String key;
                if (!progress.canMeal(Math.floorDiv(level.getDayTime(),24_000L))) key = "meal.already";
                else {
                    var result = MigurdGifts.serve(p,progress);
                    if (result.full()) key = "meal.full";
                    else {
                        if (result.progress().equals(progress)) return;
                        changed(result.progress());
                        key = "meal.give";
                    }
                }
                // Serving may have changed the daily receipt. Keep the original anchor, but
                // bind this read-only reply to the receipt that now owns the portion.
                var served = progress;
                long serial = turn;
                NpcDialogues.namedScene(p,chief,name(Role.CHIEF),
                        () -> turn == serial && readers.get(p) == this && progress == served && active()
                                && actors.actor(Role.CHIEF) == chief && actors.settled(Role.CHIEF),
                        List.of(line(key)));
            });
        }

        private void finish(boolean accept) throws IOException {
            changed(progress.advance(p,Step.TRAVEL));
            saidFarewell = true;
            IslandJourney.farewell(p);
            sendOff(this);
            clear();
            if (accept) claim();
        }

        private void claim() throws IOException {
            var result = MigurdGifts.handOverBlade(p,progress);
            changed(result.progress());
            if (result.full()) notice(Role.GATEKEEPER,"farewell.blade_full");
            else if (!progress.canClaimBlade()) guide(null,null);
        }
    }

    private static Component line(String key, Object... args) {
        return Component.translatable(DIALOGUE + key,args);
    }

    private static Option option(String key,Runnable select) {
        return new Option(line("party.choice."+key),select);
    }
}
