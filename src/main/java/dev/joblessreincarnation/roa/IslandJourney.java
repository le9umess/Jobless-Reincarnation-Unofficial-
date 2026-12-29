package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.JourneyDiary;
import dev.joblessreincarnation.encounter.JourneyTreant;
import dev.joblessreincarnation.encounter.StoneTreantEntity;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Opening;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** The lead is a physical rendezvous, never a proxy for somebody else's answer or saved progress. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class IslandJourney {
    private static final Map<ServerLevel, IslandJourney> TRIPS = new IdentityHashMap<>();
    private static final Map<ServerLevel, Long> RETRY = new IdentityHashMap<>();
    private static final int RETRY_TICKS = 200;
    private static final int BLOCKED_TICKS = 200;
    private static final int APPEAR = 48, RETAIN = 80;
    private static final int MEAL_RANGE = 24;
    private static final String SAY = "dialogue.jobless_reincarnation.journey.";
    private static final String HINT = "hint.jobless_reincarnation.journey.";
    private static final String INFO = "message.jobless_reincarnation.journey.";
    private static final String PARTY = "dialogue.jobless_reincarnation.migurd.party.choice.";
    private static final Component GUIDE = Component.translatable("entity.jobless_reincarnation.ruijerd_superdia");
    private static final Component GIRL = Component.translatable("entity.jobless_reincarnation.eris_boreas");
    private final ServerLevel level;
    private final JourneyRoute route;
    private final Map<ServerPlayer, Traveller> reading = new IdentityHashMap<>();
    private final Map<ServerPlayer,Long> failedReads = new IdentityHashMap<>();
    private final LinkedHashSet<Traveller> members = new LinkedHashSet<>();
    private final LinkedHashSet<Traveller> queue = new LinkedHashSet<>();
    // A genuine group member can still be landing, using an item, or closing the last page.
    // Keep the original live reader (not just the UUID) for the short departure window.
    private final LinkedHashSet<Traveller> continuing = new LinkedHashSet<>();
    private long continueUntil;
    private @Nullable JourneyParty pair;
    private @Nullable JourneyReturn walkBack;
    private @Nullable ServerPlayer departing;
    private @Nullable StoneTreantEntity opponent;
    private @Nullable BlockPos stove;
    private @Nullable JourneyCamp.FireSeats fireside;
    private @Nullable CampHearthEntity cooking;
    private JourneyClock.Dusk dusk = new JourneyClock.Dusk();
    private JourneyClock.Rest overnight = new JourneyClock.Rest(true, this::beginRest);
    private @Nullable BlockPos bladeMark;
    private @Nullable BlockPos guideMark;
    private @Nullable BlockPos erisMark;
    private boolean atStop, swung, struck;
    private long nextAttempt, swingAt = -1, noticeAfter;
    private long blockedSince = -1, lastBlocked = -1, fallingUntil;
    private boolean peaceful;
    private @Nullable Stop movingTo;

    private enum Stop { SCOUT, NIGHT, PASS, END }

    private IslandJourney(ServerLevel level,JourneyRoute route) {
        this.level = level;
        this.route = route;
        peaceful = level.getDifficulty() == Difficulty.PEACEFUL;
    }

    private static Stop destination(Step step) {
        return switch (step) {
            case SCOUT -> Stop.SCOUT;
            case CAMP, MEAL, SPEAR -> Stop.NIGHT;
            case CLIMB, VIEWED -> Stop.PASS;
            case COMPLETE -> Stop.END;
        };
    }

    static void farewell(ServerPlayer p) {
        var trip=TRIPS.get(p.serverLevel());
        if (trip!=null) trip.failedReads.remove(p);
    }

    static boolean busy(ServerLevel level) {
        var live = TRIPS.get(level);
        return live != null && !live.members.isEmpty();
    }

    /** A traveller can explicitly queue at an occupied road party. While the village
     * still holds BOTH speakers there is no such interaction: the person who just
     * said farewell, or reached their next stop, can already be ready to leave. */
    static boolean waiting(ServerLevel level) {
        var live = TRIPS.get(level);
        if (live == null) return false;
        if (live.queue.stream().anyMatch(t -> !t.left && !live.members.contains(t)
                && t.progress.step() != Step.COMPLETE && t.available())) return true;
        if (!live.members.isEmpty() || !MigurdVisit.borrowed(level)) return false;
        return live.reading.values().stream().anyMatch(t -> t.canStart() && t.available()
                && (MigurdVisit.justDeparted(t.p) || t.closeTo(live.destination(destination(t.progress.step())),14)));
    }

    static @Nullable Component escort(ServerLevel level) {
        var live = TRIPS.get(level);
        return live != null && !live.members.isEmpty() ? live.members.getFirst().p.getDisplayName() : null;
    }

    static boolean guiding(ServerPlayer p) {
        var live = TRIPS.get(p.serverLevel());
        var t = live == null ? null : live.reading.get(p);
        return t != null && t.hint != null;
    }

    static void depart(ServerPlayer p) {
        var live = TRIPS.get(p.serverLevel().getServer().overworld());
        if (live != null) live.remove(p);
    }

    /** A closing shot never reserves the pair against another actual journey or camp request. */
    static void yieldReturn(ServerLevel level) {
        var live = TRIPS.get(level);
        if (live != null) live.stopReturn();
    }

    private void stopReturn() {
        var scene = walkBack;
        walkBack = null;
        departing = null;
        if (scene != null) scene.close();
    }

    private void finishPass(Traveller traveller) {
        if (pair != null && movingTo == Stop.PASS && members.size()==1 && members.contains(traveller)) {
            // Keep the two real bodies, detach all old interactions and release this lease now.
            var cast = pair;
            pair = null;
            try {
                walkBack = JourneyReturn.start(cast, route);
                if (walkBack != null) departing = traveller.p;
            } finally {
                cast.close();
            }
        }
        withdraw(traveller);
    }

    static boolean cookingHere(ServerLevel level,BlockPos pos) {
        var live = TRIPS.get(level);
        return live != null && live.members.stream().anyMatch(t -> t.present()
                && t.progress.step()==Step.CAMP && pos.closerToCenterThan(t.p.position(),MEAL_RANGE));
    }

    private List<ServerPlayer> travellers() {
        return members.stream().map(t -> t.p).toList();
    }

    private boolean hereForDinner(BlockPos pos) {
        return movingTo == Stop.NIGHT && !members.isEmpty() && members.stream().allMatch(
                t -> t.present() && t.closeTo(pos,MEAL_RANGE) && destination(t.progress.step()) == Stop.NIGHT);
    }

    static void beginDusk(ServerLevel level, CampHearthEntity fire, ServerPlayer cook) {
        var scene = TRIPS.get(level);
        if (scene == null || scene.dusk.active() || cook.isFakePlayer()) return;
        var seat = scene.reading.get(cook);
        var pos = fire.getBlockPos();
        if (seat == null || !scene.members.contains(seat) || seat.progress.step() != Step.CAMP
                || !JourneyCamp.alternate(scene.route,pos) || !scene.hereForDinner(pos)
                || !level.isPositionEntityTicking(pos) || level.getBlockEntity(pos) != fire) return;
        if (scene.dusk.start(level,scene.travellers(),cook,pos,level.getGameTime())) scene.cooking=fire;
    }

    private void beginRest(ServerPlayer p) {
        var traveller = reading.get(p);
        if (traveller == null || traveller.connection != p.connection || traveller.progress.step()!=Step.CLIMB) return;
        if ("wait_rest".equals(traveller.hint)) {
            traveller.marker.hide();
            traveller.hint=null;
        }
        NpcDialogues.travelNotice(p,Component.empty(),Component.translatable(INFO+"camp_sleep_narration"));
    }

    private void cancelNight() {
        dusk.cancel();
        cooking = null;
        overnight.cancel();
    }

    private void tickNight(long now) {
        var fire = cooking;
        if (fire != null) {
            var pos = fire.getBlockPos();
            boolean valid = !fire.isRemoved() && hereForDinner(pos) && level.isPositionEntityTicking(pos)
                    && level.getBlockEntity(pos) == fire && DemonFixtures.hearthBurning(fire.getBlockState());
            dusk.tick(level,travellers(),now,valid);
            if (!dusk.active()) cooking = null;
        }
        if (overnight.pending()) {
            overnight.tick(level,travellers(),now,members.stream().allMatch(Traveller::present));
        }
    }

    static void served(ServerLevel level,BlockPos pos) {
        var live = TRIPS.get(level);
        if (live==null || live.movingTo!=Stop.NIGHT || !JourneyCamp.alternate(live.route,pos)) return;
        if (live.cooking != null && pos.equals(live.cooking.getBlockPos()) && !live.cooking.isRemoved()
                && level.isPositionEntityTicking(pos) && level.getBlockEntity(pos)==live.cooking)
            live.dusk.cooked(pos,level.getGameTime());
        for (var t : List.copyOf(live.members)) {
            if (t.progress.step()!=Step.CAMP || !t.present() || !pos.closerToCenterThan(t.p.position(),MEAL_RANGE)) continue;
            t.apply(() -> t.advance(Step.MEAL));
        }
    }

    /** A concurrent journey elsewhere does not prevent a personal revisit to the family. */
    static boolean interact(ServerPlayer p,Entity hit) {
        var live = TRIPS.get(p.serverLevel());
        if (live != null && live.walkBack != null && live.walkBack.owns(hit)) {
            if (NpcDialogues.validSpeaker(p, hit)) FirstFire.backToCamp(p);
            return true;
        }
        if (live == null || live.pair == null || !live.pair.owns(hit)) return false;
        var reader = live.reading.get(p);
        if (reader != null && reader.ready() && !NpcDialogues.reading(p)) reader.contact((Mob)hit);
        return true;
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent e) {
        RETRY.remove(e.getServer().overworld());
        var job = TRIPS.remove(e.getServer().overworld());
        if (job != null) job.close();
    }

    static boolean retryPending(ServerLevel level, long now) {
        var retry = RETRY.get(level);
        if (retry == null) return false;
        if (now < retry) return true;
        RETRY.remove(level);
        return false;
    }

    private static void backOff(ServerLevel level, @Nullable IslandJourney scene, long now) {
        RETRY.put(level, now + RETRY_TICKS);
        if (scene != null) scene.close();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        var level = e.getServer().overworld();
        long now = level.getGameTime();
        if (retryPending(level, now)) return;
        var scene = TRIPS.get(level);
        try {
            if (now%20 == 0 && DemonWorlds.phase(level) == DemonWorlds.Phase.OPEN) {
                for (var p: level.players()) {
                    if (!eligible(p) || !onRoad(p)) continue;
                    var route = JourneyRoute.resolve(level);
                    if (route == null) continue;
                    if (scene == null) { scene = new IslandJourney(level,route); TRIPS.put(level,scene); }
                    scene.admit(p);
                }
            }
            if (scene!=null) scene.update(now);
        } catch (RuntimeException failure) {
            backOff(level,scene,now);
            JoblessReincarnation.LOGGER.warn("Stopping the island journey at the last recorded stop",failure);
        }
    }

    private static boolean eligible(ServerPlayer p) {
        return p.connection != null && p.connection.player==p && !p.hasDisconnected()
                && RoaStory.eligible(p) && !p.isChangingDimension() && !p.wonGame
                && FirstFire.canVisitVillage(p) && !VoyageService.hasTrip(p) && !TurningPointScene.occupied(p);
    }

    private static boolean onRoad(ServerPlayer p) {
        var atlas = DemonWorlds.active(p.serverLevel().getChunkSource().randomState());
        if (atlas == null || !atlas.hasRoom()) return false;
        // Stay near one of the three travel legs. Do not summon anyone by merely reading the chart.
        var marks = atlas.marks();
        for (int i=1;i<4;i++) {
            var a = marks.get(i); var b = marks.get(i+1);
            double dx = b.x()-a.x(), dz=b.z()-a.z();
            double px = p.getX()-a.x()-.5, pz = p.getZ()-a.z()-.5;
            double t = Math.clamp((px*dx+pz*dz)/(dx*dx+dz*dz),0,1);
            if (Math.hypot(px-t*dx,pz-t*dz)<=110) return true;
        }
        return false;
    }

    private void admit(ServerPlayer p) {
        if (reading.containsKey(p) || MigurdVisit.pending(p)
                || level.getGameTime()<failedReads.getOrDefault(p,0L)) return;
        try {
            if (!FirstFireProgress.visiting(p) || MigurdProgress.read(p).step()!=MigurdProgress.Step.TRAVEL) {
                failedReads.put(p,level.getGameTime()+200);
                return;
            }
            failedReads.remove(p);
            var checkpoint = JourneyProgress.read(p);
            if (checkpoint.step()==Step.COMPLETE) FirstFire.returned(p);
            var reader = new Traveller(p,checkpoint);
            reading.put(p,reader);
        } catch (IOException error) {
            failedReads.put(p,level.getGameTime()+600);
            FirstFire.problem(p,error);
        }
    }

    private void remove(ServerPlayer p) {
        failedReads.remove(p);
        releaseReader(p);
    }

    private void failed(ServerPlayer p, Exception error) {
        failedReads.put(p,level.getGameTime()+RETRY_TICKS);
        releaseReader(p);
        FirstFire.problem(p,error);
    }

    private void releaseReader(ServerPlayer p) {
        if (departing==p) stopReturn();
        var traveller = reading.remove(p);
        if (traveller==null) return;
        traveller.clear();
        withdraw(traveller);
        if (reading.isEmpty() && failedReads.isEmpty()) close();
    }

    private void withdraw(Traveller t) {
        continuing.remove(t);
        queue.remove(t);
        boolean leaving = members.remove(t);
        if (leaving) cancelNight();
        boolean accepted = leaving && t.engaged;
        t.engaged=false;
        t.opening = Opening.NONE;
        if (!members.isEmpty()) {
            // Someone may disconnect between wind-up and contact. Never let an unanswered
            // observer inherit their enemy, an armed companion, damaged health or a drop.
            if (accepted && movingTo==Stop.SCOUT
                    && members.stream().noneMatch(other -> other.engaged))
                resetEncounter();
            return;
        }
        continuing.clear();
        // An unanswered observer can keep the same dormant stone across a party hand-off.
        // Never transfer a wound or an armed swing from a departing attacker.
        if (accepted || !nearScout(RETAIN,t)) resetEncounter();
        else leaveStop();
        if (pair!=null) pair.close();
        pair = null;
        movingTo=null; atStop=false; stove=guideMark=erisMark=null; fireside=null;
    }

    private void close() {
        cancelNight();
        TRIPS.remove(level,this);
        stopReturn();
        resetEncounter();
        if (pair!=null) pair.close();
        pair=null;
        for (var t:reading.values()) t.clear();
        reading.clear(); members.clear(); queue.clear(); continuing.clear(); failedReads.clear();
    }

    private void cancelSwing() {
        if (pair!=null && pair.eris()!=null) pair.eris().setDemonstrating(false);
        bladeMark=null;
        swingAt=-1;
    }

    private void dismissOpponent() {
        if (opponent != null && !opponent.isRemoved()) opponent.discard();
        cancelSwing();
        opponent=null; swung=struck=false;
    }

    private void leaveStop() {
        cancelSwing();
        swung=struck;
        blockedSince=lastBlocked=-1;
        for (var t:members) t.opening=Opening.NONE;
    }

    private void resetEncounter() {
        dismissOpponent();
        blockedSince=lastBlocked=-1;
        for (var t:members) {
            t.opening=Opening.NONE;
            t.engaged=false;
        }
    }

    /** The quarry is scenery for any current SCOUT reader, including someone waiting for the
     * pair. Its visibility never grants party membership, an answer, or the right to hit. */
    private boolean nearScout(int radius, @Nullable Traveller leaving) {
        var feet=route.quarry().getBottomCenter();
        for (var t:reading.values()) {
            if (t!=leaving && !t.left && t.progress.step()==Step.SCOUT
                    && t.p.distanceToSqr(feet)<=radius*radius && t.present()) return true;
        }
        return false;
    }

    private boolean previewDue(long now) {
        if (opponent!=null && opponent.isRemoved()) {
            resetEncounter();
            nextAttempt=now;
        }
        // Preserve the death source until defeat() can validate the actual participants.
        if (opponent!=null && opponent.isDeadOrDying()) return false;
        boolean calm=level.getDifficulty()==Difficulty.PEACEFUL;
        if (calm!=peaceful) {
            // An earlier choice for a demonstration cannot silently authorize live combat.
            peaceful=calm;
            resetEncounter();
            nextAttempt=now;
        }
        if (peaceful || now<fallingUntil) return false;
        if (!nearScout(opponent==null ? APPEAR : RETAIN,null)) {
            if (opponent!=null || blockedSince>=0) resetEncounter();
            nextAttempt=now;
            return false;
        }
        // Do not hand a wounded tree to unanswered bystanders when its last fighter
        // is still on the road but has walked outside the retention radius.
        if (opponent!=null && members.stream().anyMatch(t -> t.engaged)
                && members.stream().noneMatch(t -> t.engaged
                        && t.p.distanceToSqr(route.quarry().getBottomCenter())<=RETAIN*RETAIN)) {
            resetEncounter();
            nextAttempt=now;
            return false;
        }
        // Only the station can start the fallback clock or notify the party.
        if (movingTo==Stop.SCOUT && (atStop || bladeMark!=null || blockedSince>=0)) return false;
        if (opponent==null && now<nextAttempt) return false;
        if (obstructed()) {
            if (opponent!=null) resetEncounter();
            nextAttempt=now+10;
            return false;
        }
        if (opponent!=null) return false;
        nextAttempt=now+10;
        return true;
    }

    private boolean obstructed() {
        // A new wall on the approach invalidates a preview just as it would a fresh
        // placement. Once combat has begun the player can still circle to any side.
        return JourneyTreant.obstructed(level,route,opponent,
                opponent!=null && members.stream().noneMatch(t -> t.engaged));
    }

    private BlockPos destination(Stop stop) {
        return switch (stop) {
            case SCOUT -> route.scout();
            case NIGHT -> route.camp();
            case PASS, END -> route.pass();
        };
    }

    private void startParty(long now) {
        // A final answer can land between the 20-tick reader scan and the 10-tick party scan.
        // Load each person's own receipt before the original speakers leave the village.
        var together = MigurdVisit.roadParty(level);
        for (var p : together) if (eligible(p) && onRoad(p)) admit(p);
        var next = queue.stream().filter(Traveller::available).findFirst().orElse(null);
        if (next == null && !together.isEmpty()) {
            var group = together.stream().map(reading::get)
                    .filter(t -> t != null && t.canStart() && t.present()).toList();
            if (!group.isEmpty()) {
                if (group.stream().noneMatch(Traveller::available) || !FirstFire.yieldToVillage(level)) return;
                continueUntil = now + MigurdVisit.ROAD_TICKS;
                for (var member : group) {
                    if (member.available()) member.join(true);
                    else continuing.add(member);
                }
                return;
            }
        }
        if (next == null) for (var p : level.players()) {
            var t = reading.get(p);
            if (t != null && t.canStart() && t.available()) { next=t; break; }
        }
        if (next != null && FirstFire.yieldToVillage(level)) next.join();
    }

    private void update(long now) {
        for (var p : new ArrayList<>(reading.keySet())) {
            var t = reading.get(p);
            if (!t.present()) {
                // A disconnect, a voyage or an observer leaving range is not an out-of-route departure.
                if (members.contains(t) && p.level()==level && p.connection==t.connection && eligible(p)
                        && t.progress.belongsTo(p) && !onRoad(p))
                    p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.migurd.party.left"));
                remove(p);
            }
        }
        failedReads.keySet().removeIf(p -> p.level()!=level || !eligible(p) || !onRoad(p));
        if (reading.isEmpty() && failedReads.isEmpty()) { close(); return; }
        if (walkBack!=null && !walkBack.tickAt(now)) stopReturn();
        tickNight(now);
        if (now%10==0) {
            if (members.isEmpty() && !MigurdVisit.borrowed(level)) startParty(now);
            else if (!continuing.isEmpty()) {
                if (now >= continueUntil) continuing.clear();
                for (var t : List.copyOf(continuing)) {
                    if (!t.canStart() || !MigurdVisit.justDeparted(t.p)) continuing.remove(t);
                    else if (t.available()) t.join(true);
                }
            }
            boolean contested = !members.isEmpty() && (waiting(level) || MigurdVisit.waiting(level));
            for (var t : List.copyOf(reading.values())) t.tick(now, contested);
        }
        if (previewDue(now)) opponent=JourneyTreant.spawn(level,route.quarry(),this::participant);
        if (members.isEmpty()) return;
        if (pair==null) {
            pair=new JourneyParty(level);
            var outgoing=MigurdVisit.takeForRoad(members.getFirst().p);
            if (outgoing!=null) pair.take(outgoing.guide(),outgoing.eris());
        }
        if (!pair.tick(members.stream().map(t->t.p).toList())) {
            if (members.stream().anyMatch(t -> t.engaged)) resetEncounter();
            else leaveStop();
            pair=null;atStop=false;
            return;
        }
        if (opponent!=null && !opponent.isRemoved() && opponent.isDeadOrDying()) { defeat(now); return; }
        // Gesture recovery is wall-clock independent. It must still finish if a target or
        // a participant moves away, or if a new obstacle prevents settling again.
        if (swingAt>=0 && now-swingAt>=14) {
            if (pair.eris()!=null) pair.eris().setDemonstrating(false);
            swingAt=-1;
        }
        // A stationary player can drop out of an escort without signing for anyone else.
        // An abandoned stop must not keep the other members or a new visitor waiting.
        if (now%20==0 && !members.isEmpty()) {
            var first=members.getFirst();
            for (var other:List.copyOf(members)) {
                if (other==first || other.p.distanceToSqr(first.p)<72*72) other.separated=-1;
                else if (other.separated<0) other.separated=now;
                else if (now-other.separated>=160) other.leave(true);
            }
        }
        // Never take both actors away because the first reader made a faster choice.
        // A peer still at SCOUT or around the fire has priority at the shared stop.
        var leader = members.getFirst();
        for (var visitor : members) {
            if (destination(visitor.progress.step()).ordinal()<destination(leader.progress.step()).ordinal())
                leader=visitor;
        }
        var target = destination(leader.progress.step());
        if (target==Stop.END) { withdraw(leader);return; }
        if (overnight.holding()) return;
        if (movingTo!=target) {
            if (movingTo==Stop.NIGHT) {
                dusk.cancel();
                cooking=null;
            }
            leaveStop(); atStop=false; movingTo=target; stove=guideMark=erisMark=null; fireside=null;
        }
        if (now%10==0 && members.stream().noneMatch(t -> NpcDialogues.reading(t.p))) position(leader,now);
        if (target==Stop.SCOUT && (atStop || bladeMark!=null || blockedSince>=0)
                && members.stream().anyMatch(t -> t.progress.step()==Step.SCOUT
                        && (t.closeTo(route.scout(),12) || participant(t.p)))) {
            // A credited body is expected to remain on this pad for twenty ticks.
            if (peaceful || opponent!=null || now>=fallingUntil) {
                observeQuarry(now);
                if (atStop) encounter(now);
            }
        }
        // The player can crest the pass and come back while the pair is still walking.
        // A personal visit is independent of the actors. The final talk requires both.
        if (target==Stop.PASS) {
            for (var t:List.copyOf(members))
                if (t.progress.step()==Step.CLIMB && t.present() && atPass(t.p,route.pass())
                        && siteActive(level,t.p.blockPosition()))
                    t.apply(() -> t.advance(Step.VIEWED));
        }
    }

    static boolean atPass(ServerPlayer p,BlockPos pass) {
        return pass.closerToCenterThan(p.position(),4.0) && p.onGround() && !p.isPassenger()
                && Math.abs(p.getY()-pass.getY())<=1.25 && p.getCamera()==p;
    }

    // Teleport arrival can precede entity ticking and loading. Retry without changing the receipt.
    static boolean siteActive(ServerLevel level,BlockPos feet) {
        return level.getServer().isSameThread() && level.isPositionEntityTicking(feet)
                && level.areEntitiesLoaded(ChunkPos.asLong(feet));
    }

    private boolean nightActive(ServerPlayer p) {
        return siteActive(level,p.blockPosition()) && siteActive(level,route.camp()) && siteActive(level,route.hearth());
    }

    // The route starts seating at a different radius from the one used for a finished conversation.
    private static double approachRadius(Stop stop) {
        return stop == Stop.PASS ? 26 : stop == Stop.SCOUT ? 11 : 13;
    }

    private boolean approaching(ServerPlayer player, Stop stop) {
        return destination(stop).closerToCenterThan(player.position(), approachRadius(stop))
                || stop == Stop.PASS && route.cover().closerToCenterThan(player.position(), 14);
    }

    private void position(Traveller leader,long now) {
        var stop=movingTo;
        var aim=destination(stop);
        boolean near = approaching(leader.p,stop);
        // Keep an active fight when someone circles the stone or backs off to cast.
        // The 11-block rendezvous is not a leash. Use the same actual opponent and
        // distance as the server's damage check, including a second active participant.
        if (stop==Stop.SCOUT && !near) near=members.stream().anyMatch(t -> participant(t.p));
        if (!near) {
            if (atStop || bladeMark!=null || blockedSince>=0) leaveStop();
            atStop=false;
            guideMark=erisMark=stove=null; fireside=null;
            pair.follow(leader.p,aim);
            return;
        }
        // Wait at a new stop before treating a still-loading floor as an unusable seat.
        if (!siteActive(level,leader.p.blockPosition()) || !siteActive(level,aim)) return;
        if (stop==Stop.NIGHT) {
            if (!nightActive(leader.p)) return;
            var found=JourneyCamp.find(level,route);
            if (!java.util.Objects.equals(stove,found)) {
                fireside=null;
                guideMark=erisMark=null;
            }
            stove=found;
            if (fireside!=null && !fireside.intact(level,pair.guide(),pair.eris())) {
                fireside=null;
                guideMark=erisMark=null;
                if (now>=noticeAfter && leader.tip("message.jobless_reincarnation.migurd.site_unavailable"))
                    noticeAfter=now+200;
            } else if (guideMark==null || erisMark==null) {
                fireside=JourneyCamp.fireSeats(level,route,stove,pair.guide(),pair.eris(),true);
                if (fireside!=null) {
                    guideMark=fireside.guide();
                    erisMark=fireside.eris();
                }
            }
        }
        if (stop==Stop.PASS) guideMark=route.cover();
        else if (guideMark==null) guideMark=MigurdMeeting.side(level,aim,pair.guide(),-1);
        if (erisMark==null) erisMark=MigurdMeeting.side(level,aim,pair.eris(),1);
        var a = bladeMark!=null ? bladeMark : erisMark;
        boolean fixed = guideMark!=null && a!=null;
        atStop = fixed && pair.settle(guideMark,a,stop==Stop.NIGHT,leader.p,
                stop==Stop.NIGHT ? stove : null);
        if (!atStop && (!fixed || pair.stalled(now))) {
            boolean byFire = stop==Stop.NIGHT && fireside!=null;
            var blocked = fixed ? pair.blockedByOccupant(now,byFire) : null;
            if (now>=noticeAfter && (stop!=Stop.SCOUT || approaching(leader.p,stop))) {
                if (blocked!=null) {
                    if (askForRoom(blocked,leader)) {
                        pair.alertedAt(blocked,now,byFire);
                        noticeAfter=now+200;
                    }
                } else if (byFire && pair.guide()==null &&
                        (JourneyParty.occupiedSeat(level,null,guideMark) || JourneyParty.occupiedSeat(level,null,a))) {
                    // No actors can spawn on top of an occupant, but keep the original seats for the next tick.
                    var name = JourneyParty.occupiedSeat(level,null,guideMark) ? GUIDE : GIRL;
                    if (leader.tip(INFO+"step_aside",name)) noticeAfter=now+200;
                } else if (leader.tip("message.jobless_reincarnation.migurd."
                        + (byFire ? "still_walking" : "site_unavailable"))) {
                    if (fixed) pair.alertedAt(now);
                    noticeAfter=now+200;
                }
            }
            // Fire marks were checked above. Never abandon them solely because someone is standing there.
            if (!byFire && blocked==null && (!fixed || !JourneyParty.safe(level,pair.guide(),guideMark)
                    || !JourneyParty.safe(level,pair.eris(),a))) {
                if (stop!=Stop.PASS) guideMark=null;
                erisMark=null;
                if (!swung) bladeMark=null;
            }
        }
        if (atStop && stop==Stop.NIGHT && stove!=null) {
            for (var t:members) if (t.progress.step()==Step.CAMP && !t.arrival && t.closeTo(stove,11)) {
                t.say(false,"camp.arrive_tip");
                t.arrival=true;
            }
        }
    }

    private boolean askForRoom(Mob blocked,Traveller leader) {
        boolean nearby=false, sent=false;
        for (var traveller : members) {
            if (!traveller.present() || traveller.p.distanceToSqr(blocked)>16*16) continue;
            nearby=true;
            if (traveller.tip(INFO+"step_aside",blocked.getName())) sent=true;
        }
        // A guard stalled below the pass can be just over sixteen blocks from the entire party.
        // Only fall back when the radius is empty, not when a nearby member is on cooldown.
        return nearby ? sent : leader.present() && leader.tip(INFO+"step_aside",blocked.getName());
    }

    private boolean participant(ServerPlayer p) {
        var t=reading.get(p);
        return t!=null && members.contains(t) && t.present() && t.progress.step()==Step.SCOUT
                && t.opening!=Opening.NONE && t.closeTo(route.quarry(),28);
    }

    /** Do not turn a spawn retry interval, an unloaded chunk or a cancelled event into
     * credit. A broken floor can also appear after a choice, including during wind-up. */
    private void observeQuarry(long now) {
        if (peaceful || !obstructed()) {
            if (blockedSince>=0) nextAttempt=now;
            blockedSince=lastBlocked=-1;
            return;
        }
        if (blockedSince<0 || now<lastBlocked || now-lastBlocked>1) {
            blockedSince=now;
            for (var t:members) if (t.progress.step()==Step.SCOUT && t.closeTo(route.scout(),12))
                t.tip("message.jobless_reincarnation.migurd.site_unavailable");
        }
        lastBlocked=now;
        // No credit or loot for scrapping an unhittable tree. Keep each actual answer.
        if (opponent!=null || bladeMark!=null) dismissOpponent();
    }

    private void encounter(long now) {
        var eris = pair.eris();
        var man = pair.guide();
        if (eris==null || man==null) return;
        if (!peaceful && blockedSince<0 && opponent==null && now>=nextAttempt && nearScout(APPEAR,null)) {
            nextAttempt=now+40;
            opponent=JourneyTreant.spawn(level,route.quarry(),this::participant);
        }
        if (peaceful || blockedSince>=0) {
            if (!peaceful && now-blockedSince<BLOCKED_TICKS) return;
            boolean shown=false;
            for (var t:List.copyOf(members)) {
                if (t.progress.step()!=Step.SCOUT || t.opening==Opening.NONE || !t.present()
                        || !t.closeTo(route.scout(),12) || now-t.choiceAt<38) continue;
                // Both the peaceful and the obstructed fallback are personal, loot-free demonstrations.
                if (!shown) {
                    man.getLookControl().setLookAt(route.quarry().getX()+.5,route.quarry().getY()+.6,
                            route.quarry().getZ()+.5,90,90);
                    man.swing(InteractionHand.MAIN_HAND);
                    shown=true;
                }
                t.apply(()->{
                    t.changed(t.progress.clear(t.p,Opening.PEACEFUL));
                    t.opening=Opening.NONE;
                    t.engaged=false;
                    t.say(false,"treant.peaceful_demo");
                });
            }
            return;
        }
        if (opponent==null || opponent.isRemoved() || !opponent.isAlive()) return;
        var participants = members.stream().filter(t->participant(t.p)).toList();
        if (participants.isEmpty()) return;
        if (swingAt>=0) {
            long age=now-swingAt;
            if (age==6 && eris.distanceToSqr(opponent)<16 && eris.hasLineOfSight(opponent)) {
                JourneyTreant.allowStrike(opponent,eris);
                int before=JourneyTreant.hits(opponent);
                opponent.hurt(eris.damageSources().mobAttack(eris),4F);
                struck=JourneyTreant.hits(opponent)>before;
            }
            return;
        }
        if (swung) return;
        if (bladeMark==null) {
            if (JourneyTreant.hits(opponent)>0) return;
            boolean lead=participants.stream().anyMatch(t->t.opening==Opening.ERIS);
            if (participants.stream().noneMatch(t->now-t.choiceAt>=(lead?19:240))) return;
            bladeMark=approach(eris,route.quarry(),route.scout());
            if (bladeMark==null) return;
            for (var t:participants) if (!lead) t.say(true,"treant.eris_step_in");
            atStop=false;
            return;
        }
        if (eris.distanceToSqr(opponent)>16 || !eris.hasLineOfSight(opponent)) {
            bladeMark=null;
            return;
        }
        eris.getLookControl().setLookAt(opponent,90,90);
        float yaw=(float)Math.toDegrees(Math.atan2(eris.getX()-opponent.getX(),opponent.getZ()-eris.getZ()));
        eris.setYRot(yaw); eris.setYBodyRot(yaw); eris.setYHeadRot(yaw);
        eris.setDemonstrating(true);
        eris.swing(InteractionHand.MAIN_HAND);
        swung=true;
        swingAt=now;
    }

    private @Nullable BlockPos approach(RoaActor eris,BlockPos foe,BlockPos start) {
        BlockPos best=null;
        double distance=Double.POSITIVE_INFINITY;
        for (var p:BlockPos.withinManhattan(foe,3,0,3)) {
            double reach=p.distSqr(foe);
            if (reach<4 || reach>10 || p.distSqr(start)>=distance || p.equals(guideMark)) continue;
            if (!p.equals(MigurdMeeting.safe(level,p,eris))) continue;
            distance=p.distSqr(start);
            best=p.immutable();
        }
        return best;
    }

    private void defeat(long now) {
        var tree=opponent;
        if (tree==null) return;
        // Detach first: a failed write can synchronously withdraw the last reader. Their
        // cleanup must not remove another participant's credited body or release loot twice.
        opponent=null;
        var credited=new ArrayList<Traveller>();
        int hits=JourneyTreant.hits(tree);
        boolean one=hits==1 && !struck;
        try {
            if (hits>0 && !tree.isRemoved() && tree.deathTime<20) {
                for (var t:List.copyOf(members)) {
                    if (!participant(t.p)) continue;
                    try {
                        var next=t.progress.clear(t.p,t.opening);
                        credited.add(t);
                        t.changed(next);
                    } catch(IOException ex) { failed(t.p,ex); }
                }
            }
        } finally {
            resetEncounter();
            if (!credited.isEmpty()) {
                fallingUntil=now+20;
                // One shared roll, after the personal commits. A failed release gives no wood.
                if (!JourneyTreant.releaseLoot(tree, wood -> aftermath(credited,one,wood)))
                    aftermath(credited,one,JourneyTreant.Wood.NONE);
                // Vanilla owns deathTime and the final removal at tick 20.
            } else if (!tree.isRemoved()) tree.discard();
        }
    }

    private void aftermath(List<Traveller> credited,boolean one,JourneyTreant.Wood wood) {
        for (var t:credited) {
            if (!members.contains(t) || !t.present() || t.progress.step()!=Step.CAMP) continue;
            t.say(true,one?"treant.eris_upset":"treant.clear_eris");
            t.say(false,JourneyLines.afterTreant(one,wood));
        }
    }

    @FunctionalInterface private interface Advance { void run() throws IOException; }

    private final class Traveller {
        final ServerPlayer p;
        final ServerGamePacketListenerImpl connection;
        final RoaGuidance marker;
        final RoadTalk smallTalk = new RoadTalk();
        JourneyProgress progress;
        Opening opening=Opening.NONE;
        long choiceAt, lastActivity, lastTip=-400, turn, separated=-1;
        boolean arrival, left, introduced, needFireNoticed;
        // Remember who started this encounter across a retreat. Not authority to
        // attack or receive credit: participant() always needs a current answer.
        boolean engaged;
        @Nullable String hint;
        @Nullable BlockPos previous;
        @Nullable net.minecraft.world.phys.Vec3 activity;

        Traveller(ServerPlayer player,JourneyProgress state) {
            p=player;
            connection=p.connection;
            progress=state;
            marker=RoaGuidance.forPlayer(p,route.camp());
            lastActivity=level.getGameTime();
        }

        boolean closeTo(BlockPos pos,double distance) { return pos.closerToCenterThan(p.position(),distance); }

        boolean present() {
            return TRIPS.get(level)==IslandJourney.this && reading.get(p)==this && level==p.level()
                    && p.connection==connection && eligible(p) && progress.belongsTo(p) && onRoad(p);
        }

        boolean ready() {
            return present() && VoyageService.safeActivity(p,false) && TurningPointGuard.ready(p);
        }

        boolean available() {
            return ready() && !NpcDialogues.reading(p) && !MigurdVisit.pending(p);
        }

        boolean canStart() {
            return !left && progress.step()!=Step.COMPLETE && !MigurdVisit.pending(p)
                    && !queue.contains(this) && !FirstFire.nearCamp(p);
        }

        void clear() {
            turn++;
            marker.relinquish();
            hint=null;
        }

        void join() { join(false); }

        private void join(boolean fromVillage) {
            if (!present() || progress.step()==Step.COMPLETE) return;
            boolean first=members.isEmpty();
            if (!members.add(this)) return;
            if (first) {
                dusk = new JourneyClock.Dusk();
                overnight = new JourneyClock.Rest(true, IslandJourney.this::beginRest);
            } else cancelNight();
            stopReturn();
            lastActivity=level.getGameTime();
            activity=null;
            separated=-1;
            queue.remove(this);
            continuing.remove(this);
            if (!fromVillage && (left || !first)) p.sendSystemMessage(Component.translatable(INFO+"resume"));
            left=false;
            if (!introduced) {
                introduced=true;
                p.sendSystemMessage(Component.translatable(INFO+"leave_hint"));
            }
        }

        void leave(boolean notify) {
            previous=p.blockPosition().immutable();
            withdraw(this);
            left=true;
            clear();
            if (notify) p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.migurd.party.left"));
        }

        void apply(Advance advance) {
            try { advance.run(); }
            catch(IOException | RuntimeException error) {
                failed(p,error);
            }
        }

        void advance(Step step) throws IOException { changed(progress.advance(p,step)); }

        void changed(JourneyProgress updated) {
            if (updated.equals(progress)) return;
            progress=updated;
            lastActivity=level.getGameTime();
            clear();
            JourneyDiary.changed(p,updated);
            if (updated.step()==Step.COMPLETE) {
                FirstFire.returned(p);
                finishPass(this);
                p.sendSystemMessage(Component.translatable(HINT+"chapter_complete_070"));
            }
        }

        boolean tip(String key, Object... arguments) {
            long now=level.getGameTime();
            if (now-lastTip<60) return false;
            lastTip=now;
            p.displayClientMessage(Component.translatable(key,arguments),true);
            return true;
        }

        void say(boolean eris,String key) {
            NpcDialogues.travelNotice(p,eris?GIRL:GUIDE,Component.translatable(SAY+key));
        }

        void route(BlockPos goal,String key,long now) {
            if (!key.equals(hint)) marker.hide();
            hint=key;
            marker.route(goal,Component.translatable(HINT+key),now);
        }

        void tick(long now,boolean contested) {
            if (progress.step()==Step.COMPLETE) return;
            if (left) {
                if (previous!=null && previous.distSqr(p.blockPosition())>24*24
                        && (closeTo(destination(destination(progress.step())),14) || MigurdVisit.reunion(p)))
                    left=false;
                return;
            }
            boolean joined=members.contains(this);
            if (joined) {
                if (!contested) activity=null;
                else if (activity==null || activity.distanceToSqr(p.position())>=.01 || NpcDialogues.reading(p)) {
                    activity=p.position();
                    lastActivity=now;
                } else if (now-lastActivity>=3600) { leave(true); return; }
            } else if (continuing.contains(this)) {
                return;
            } else if (!members.isEmpty()) {
                var owner=members.getFirst();
                if (now-lastTip>=200) {
                    lastTip=now;
                    p.displayClientMessage(Component.translatable(INFO+"waiting",owner.p.getDisplayName()),true);
                }
            }
            if (!joined && members.isEmpty() && canStart()) {
                if (MigurdVisit.waitingForFarewell(p)) {
                    if (now-lastTip>=200 && !NpcDialogues.reading(p)) {
                        p.displayClientMessage(Component.translatable(INFO+"wait_farewell"),true);
                        lastTip=now;
                    }
                    marker.relinquish();
                    hint=null;
                    return;
                }
                var owner = MigurdVisit.escort(level);
                if (owner != null && now-lastTip>=200) {
                    p.displayClientMessage(Component.translatable(
                            "message.jobless_reincarnation.migurd.companion_busy_named",owner),true);
                    lastTip=now;
                }
            }
            if (MigurdVisit.guiding(p) || NpcDialogues.reading(p)
                    || dev.joblessreincarnation.encounter.coyote.DenBattles.showingMarker(p)) {
                marker.relinquish();hint=null;return;
            }
            switch(progress.step()) {
                case SCOUT -> route(route.scout(),"treant_ahead",now);
                case CAMP -> {
                    // The first routing tick precedes position(). Don't announce a missing
                    // stove until the loaded site has actually been checked.
                    boolean near = closeTo(route.camp(),10);
                    boolean atCamp = near && joined && movingTo==Stop.NIGHT && nightActive(p);
                    BlockPos destination = atCamp ? JourneyCamp.find(level,route) : stove;
                    if (atCamp && destination!=null && JourneyCamp.roasting(level,destination)) {
                        marker.hide();
                        hint=null;
                        return;
                    }
                    boolean missing = atCamp && destination==null;
                    route(destination!=null ? destination : route.camp(),missing ? "need_fire" : "light_camp",now);
                    if (missing && !needFireNoticed) {
                        needFireNoticed=true;
                        NpcDialogues.travelNotice(p,Component.empty(),Component.translatable(INFO+"need_fire_notice"));
                    }
                }
                case MEAL -> route(route.camp(),"talk_meal",now);
                case SPEAR -> route(route.camp(),"talk_spear",now);
                case CLIMB -> {
                    if (!overnight.waiting(p)) route(route.pass(),"climb_pass",now);
                    else if (!overnight.holding()) route(route.camp(),"wait_rest",now);
                }
                case VIEWED -> route(route.pass(),"talk_pass",now);
                default -> { }
            }
        }

        // The clicked companion remains the physical anchor. The guide speaks, even
        // when the player approached Eris. No choice here can award a second portion.
        private void campReply(Mob npc, String key) {
            var cast = pair;
            var served = progress;
            long revision = turn;
            NpcDialogues.namedScene(p,npc,GUIDE,
                    () -> pair == cast && cast != null && turn == revision && progress == served
                            && members.contains(this) && cast.owns(npc) && ready()
                            && atStop && movingTo == Stop.NIGHT && closeTo(destination(Stop.NIGHT),16),
                    List.of(Component.translatable(SAY + key)));
        }

        void contact(Mob npc) {
            var snapshot=progress;
            var cast=pair;
            if (snapshot.step()==Step.COMPLETE || cast==null) return;
            var name=cast.eris()==npc?GIRL:GUIDE;
            long revision=++turn;
            lastActivity=level.getGameTime();
            BooleanSupplier valid=()->pair==cast && turn==revision && progress==snapshot && ready()
                    && pair.owns(npc) && NpcDialogues.validSpeaker(p,npc);
            if (!members.contains(this)) {
                if (members.isEmpty() || continuing.contains(this)) return;
                var first=members.getFirst();
                BooleanSupplier invite=()->valid.getAsBoolean() && !members.contains(this) && !members.isEmpty()
                        && members.getFirst()==first && first.present();
                NpcDialogues.namedScene(p,npc,name,invite,
                        List.of(Component.translatable(SAY+"party.invite",first.p.getDisplayName())),
                        new Option(Component.translatable(PARTY+(left?"rejoin":"join")),this::join),
                        new Option(Component.translatable(PARTY+"wait"),() -> {
                            left=false;
                            queue.add(this);
                            p.sendSystemMessage(Component.translatable(INFO+"waiting",first.p.getDisplayName()));
                        }));
                return;
            }
            BooleanSupplier same=()->valid.getAsBoolean() && members.contains(this);
            if (p.isShiftKeyDown()) {
                NpcDialogues.namedScene(p,npc,name,same,List.of(Component.translatable(SAY+"party.manage")),
                        new Option(Component.translatable(SAY+"party.choice.stay"),()->{}),
                        new Option(Component.translatable(PARTY+"leave"),()->leave(true)));
                return;
            }
            if (overnight.waiting(p)) {
                p.displayClientMessage(Component.translatable(HINT+"wait_rest"),true);
                return;
            }
            var expected=destination(snapshot.step());
            BooleanSupplier arrived=()->same.getAsBoolean() && atStop && movingTo==expected
                    && closeTo(destination(expected),expected==Stop.PASS?23:16);
            if (!arrived.getAsBoolean()) {
                if (movingTo != null && movingTo.ordinal() < expected.ordinal()) {
                    for (var other : members) {
                        if (other != this && destination(other.progress.step()) == movingTo && other.present()) {
                            p.displayClientMessage(Component.translatable(INFO+"wait_teammate",other.p.getDisplayName()),true);
                            return;
                        }
                    }
                }
                // The player can already reach this speaker. Being far from the next stop
                // is normal while travelling; only ask them to wait during actual staging.
                if (!atStop && movingTo==expected && approaching(p,expected)) {
                    p.displayClientMessage(Component.translatable("message.jobless_reincarnation.migurd.still_walking"),true);
                    return;
                }
                var leg = switch (expected) {
                    case SCOUT -> RoadTalk.Leg.SCOUT;
                    case NIGHT -> RoadTalk.Leg.CAMP;
                    case PASS -> RoadTalk.Leg.PASS;
                    case END -> throw new IllegalStateException("Completed journey has no road");
                };
                smallTalk.open(p,npc,leg,same);
                return;
            }
            switch (snapshot.step()) {
                case SCOUT -> {
                    if (opening!=Opening.NONE) return;
                    var target=opponent;
                    boolean peaceful=level.getDifficulty()==Difficulty.PEACEFUL;
                    long obstruction=blockedSince;
                    if (!peaceful && obstruction<0 && (target==null || !target.isAlive())) {
                        if (level.getGameTime()>=fallingUntil) tip("message.jobless_reincarnation.migurd.site_unavailable");
                        return;
                    }
                    BooleanSupplier turnValid=()->arrived.getAsBoolean() && opening==Opening.NONE
                            && (level.getDifficulty()==Difficulty.PEACEFUL)==peaceful
                            && (peaceful || (obstruction>=0 ? blockedSince==obstruction
                                    : opponent==target && target!=null && target.isAlive() && target.level()==level));
                    JourneyLines.scout(p,npc,turnValid,()->choose(Opening.PLAYER),()->choose(Opening.ERIS));
                }
                case CAMP -> {
                    if (progress.canClaimMeat() && !JourneyCamp.carrying(p)) apply(()->{
                        var next=JourneyCamp.share(p,progress);
                        boolean full = next == progress;
                        changed(next);
                        campReply(npc,full ? "camp.ruijerd_meat_full" : "camp.ruijerd_give_meat");
                    });
                    else campReply(npc,"camp.arrive_tip");
                }
                case MEAL -> JourneyLines.meal(p,npc,arrived,()->apply(()->advance(Step.SPEAR)));
                case SPEAR -> JourneyLines.spear(p,npc,arrived,()->apply(this::sleepAtCamp));
                case CLIMB -> tip(HINT+"climb_pass");
                case VIEWED -> JourneyLines.pass(p,npc,arrived,()->apply(()->advance(Step.COMPLETE)));
                default -> { }
            }
        }

        void sleepAtCamp() throws IOException {
            advance(Step.CLIMB);
            long now = level.getGameTime();
            if (members.stream().allMatch(t -> t == this || overnight.waiting(t.p)
                    || destination(t.progress.step())==Stop.NIGHT) && overnight.confirm(level,travellers(),p,now)) {
                if (overnight.holding()) {
                    dusk.cancel();
                    cooking=null;
                } else route(route.camp(),"wait_rest",now);
            } else {
                beginRest(p);
            }
        }

        void choose(Opening which) {
            opening=which;
            engaged=true;
            choiceAt=level.getGameTime();
            if (blockedSince<0 && level.getDifficulty()!=Difficulty.PEACEFUL)
                say(which==Opening.PLAYER,which==Opening.PLAYER?"treant.after_player_first":"treant.after_eris_first");
        }
    }
}
