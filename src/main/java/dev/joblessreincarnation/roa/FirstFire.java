package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstArrival;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** The story island has one pair of companions. Readers and their persisted checkpoints stay individual. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class FirstFire {
    static final String MSG = "message.jobless_reincarnation.camp_ruijerd.";
    static final String LINE = "dialogue.jobless_reincarnation.camp_ruijerd.";
    static final String SPEAKER = "speaker.jobless_reincarnation.camp_ruijerd.";
    private static final Map<ServerLevel, FirstFireParty> CAST = new IdentityHashMap<>();
    private static final Map<ServerLevel, FireConversation> ACTIVE = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Reader> READERS = new IdentityHashMap<>();
    private static final Map<ServerLevel, Long> RETRY = new IdentityHashMap<>();
    private record Reader(FirstFireProgress progress, boolean visiting, @Nullable CampReturn resume) {
        Reader(FirstFireProgress progress, boolean visiting) {
            this(progress, visiting, visiting && progress.step() == Step.VILLAGE ? new CampReturn() : null);
        }
        void clear() { if (resume != null) resume.reset(); }
    }

    /** Retire any old marker on completion. A later visit reads the personal result. */
    static void returned(ServerPlayer p) {
        var current = READERS.get(p);
        if (current != null) current.clear();
    }
    private FirstFire() {}

    /** Only for projection in the diary. Never authorize an action from this cache. */
    public static @Nullable FirstFireProgress known(ServerPlayer player) {
        var level = player.serverLevel();
        if (!level.getServer().isSameThread()) return null;
        var reader = READERS.get(player);
        if (reader == null || !reader.progress.player().equals(player.getUUID())
                || !reader.progress.belongsTo(player)) return null;
        return DemonWorlds.identity(level.getServer().overworld()).filter(reader.progress.world()::equals).isPresent()
                ? reader.progress : null;
    }

    static void remember(ServerPlayer p, FirstFireProgress progress) {
        var old = READERS.put(p, new Reader(progress, true));
        if (old != null) old.clear();
        PlayerDiary.sync(p);
    }

    static boolean witnessed(ServerPlayer p) {
        FirstArrival previous = VoyageService.firstArrivalForDiary(p);
        return previous != null && previous.arrivedFor(p);
    }

    private static Reader load(ServerPlayer p) throws IOException {
        var value = FirstFireProgress.read(p);
        boolean visiting = FirstFireProgress.visiting(p);
        var old = READERS.get(p);
        if (old != null && old.visiting == visiting && old.progress.equals(value)) return old;
        var reader = new Reader(value, visiting);
        READERS.put(p, reader);
        if (old != null) old.clear();
        return reader;
    }

    /** Only an explicit book open or a companion interaction requests a destination marker. */
    public static @Nullable String campHint(ServerPlayer p, boolean request) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread() || !VoyageEstate.departed(level) || p.isFakePlayer()
                || !p.isAlive() || p.isRemoved() || p.isSpectator() || p.isChangingDimension()
                || p.connection == null || p.connection.player != p || p.hasDisconnected()
                || !p.connection.isAcceptingMessages() || VoyageService.hasTrip(p)) return null;
        var reader = READERS.get(p);
        if (reader == null || reader.resume == null || !canVisitVillage(p) || !nearCamp(p)
                || MigurdVisit.guiding(p) || IslandJourney.guiding(p) || guiding(p)) return null;
        return reader.resume.hint(p, reader.progress, request);
    }

    /** A journal can be opened before the first periodic reader refresh on login. */
    public static @Nullable FirstFireProgress forBook(ServerPlayer p) {
        var level = p.serverLevel();
        if (level.getServer().isSameThread() && (!READERS.containsKey(p) || !READERS.get(p).visiting)
                && VoyageEstate.departed(level)
                && !p.isFakePlayer() && !p.isSpectator() && p.isAlive() && !p.isRemoved()
                && !p.isChangingDimension() && !VoyageService.hasTrip(p) && nearCamp(p)) {
            try { load(p); }
            catch (IOException failure) { problem(p, failure); }
        }
        return known(p);
    }

    static void problem(ServerPlayer p, Exception error) {
        JoblessReincarnation.LOGGER.warn("Could not continue first fire for {}", p.getUUID(), error);
        if (!p.hasDisconnected()) p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.voyage.record_invalid"));
    }

    private static @Nullable FirstFireParty party(ServerPlayer p) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread() || level != level.getServer().overworld()
                || !VoyageEstate.departed(level)) return null;
        var cast = CAST.get(level);
        if (cast != null) return cast.current() ? cast : null;
        if (level.getGameTime() < RETRY.getOrDefault(level, 0L)) return null;
        try {
            cast = new FirstFireParty(p);
            CAST.put(level, cast);
            RETRY.remove(level);
            return cast;
        } catch (IOException | RuntimeException problem) {
            RETRY.put(level, level.getGameTime() + 600);
            problem(p, problem);
            return null;
        }
    }

    /** A chart from a visit is visible at home too. Only a current stay may start the village. */
    static boolean canVisitVillage(ServerPlayer player) {
        var reader = READERS.get(player);
        return reader != null && reader.visiting && reader.progress.step() == Step.VILLAGE
                && known(player) == reader.progress;
    }

    static boolean yieldToVillage(ServerLevel level) {
        if (ACTIVE.containsKey(level) || CampCompanion.teaching(level)) return false;
        IslandJourney.yieldReturn(level);
        var pair = CAST.get(level);
        if (pair != null) {
            if (pair.live() && (NpcDialogues.hasReader(pair.guard()) || NpcDialogues.hasReader(pair.eris()))) return false;
            cleanup(level);
        }
        return true;
    }

    public static void left(ServerPlayer p) {
        MigurdVisit.depart(p);
        IslandJourney.depart(p);
        var old = READERS.get(p);
        if (old != null) {
            old.clear();
            READERS.put(p, new Reader(old.progress, false));
        }
    }

    /** Called after a real saved camp receipt. A blocked companion must not obstruct the arrival. */
    public static void arrived(ServerPlayer p) {
        if (p.isSpectator() || !p.isAlive() || !p.serverLevel().getServer().isSameThread()) return;
        try {
            var reader = load(p);
            if (reader.visiting && nearCamp(p)) {
                prepare(p);
                // A return or a later arrival may find the original pair already there.
                var pair = CAST.get(p.serverLevel());
                if (pair != null && pair.atCamp()) pair.watch(p);
            }
        } catch (IOException | RuntimeException problem) {
            problem(p, problem);
        }
    }

    /** Presentation only. A loan, another scene or a failed placement never blocks a landing. */
    static boolean awaitingPair(ServerPlayer p) {
        var level = p.serverLevel();
        var pair = CAST.get(level);
        return pair != null && !ACTIVE.containsKey(level) && !CampCompanion.teaching(level)
                && pair.awaiting(p, level.getGameTime());
    }

    static boolean nearCamp(ServerPlayer player) {
        return VoyageEstate.departed(player.serverLevel())
                && CampCompanion.centre(player).closerToCenterThan(player.position(), 24);
    }

    private static @Nullable FirstFireParty prepare(ServerPlayer p) {
        var level = p.serverLevel();
        if (ACTIVE.containsKey(level) || CampCompanion.teaching(level) || MigurdVisit.holdsCompanions(level) || IslandJourney.busy(level)) return null;
        IslandJourney.yieldReturn(level);
        var pair = party(p);
        return pair != null && pair.assemble() ? pair : null;
    }

    /** A wake cut never grants progress. If the people or hearth are missing, do not describe a false scene. */
    static String wakeKey(ServerPlayer p, boolean second, boolean hot) {
        var party = CAST.get(p.serverLevel());
        if (party != null && party.atCamp() && !party.isAwake() && witnessed(p) && party.lit()
                && party.eris().campPose() == CampPose.ASLEEP && party.guard().campPose() == CampPose.SITTING
                && p.hasLineOfSight(party.guard()) && p.hasLineOfSight(party.eris()))
            return second ? "wake.full_2" : "wake.full_1";
        if (second && (party != null && party.isAwake() || ACTIVE.containsKey(p.serverLevel())
                || CampCompanion.teaching(p.serverLevel()))) return "wake.companion_busy";
        return second ? "wake.temp_2" : hot ? "wake.temp_1_lit" : "wake.temp_1_neutral";
    }

    static @Nullable RoaActor borrowForLesson(ServerPlayer p) {
        if (!VoyageService.atCampReady(p) || ACTIVE.containsKey(p.serverLevel())) return null;
        try {
            if (!FirstFireProgress.visiting(p)) return null;
            var group = prepare(p);
            if (group == null || group.changing()) return null;
            var dest = CampCompanion.companionSpot(group.level, group.eris(), group.centre);
            if (dest == null || !group.awaken()) return null;
            return group.eris();
        } catch (IOException | RuntimeException problem) {
            problem(p, problem);
            return null;
        }
    }

    static boolean moveToLesson(ServerPlayer p, RoaActor actor) {
        var level = p.serverLevel();
        var group = CAST.get(level);
        if (group == null || group.eris() != actor || !group.atCamp() || group.changing()
                || !group.isAwake() || !VoyageService.atCampReady(p) || NpcDialogues.reading(p)) return false;
        var at = CampCompanion.companionSpot(level, actor, group.centre);
        if (at == null) return false;
        FirstFireParty.face(actor, at, 145);
        actor.getLookControl().setLookAt(p,45,45);
        return true;
    }

    static void endLesson(ServerLevel level, RoaActor actor) {
        var group = CAST.get(level);
        if (group == null || group.eris() != actor || !group.live() || group.changing()) return;
        group.stopMoving();
        group.touch();
        var at = group.hearth().west(2);
        if (FirstFireParty.clear(level, actor, at, false)) FirstFireParty.face(actor, at, -64);
    }

    /** Preserve the journal checkpoint outside the overworld, never a camp visit or story actor. */
    public static void restoreChartReader(ServerPlayer p) {
        if (p.serverLevel() == p.serverLevel().getServer().overworld() || READERS.containsKey(p)
                || p.isFakePlayer() || p.connection == null || p.isRemoved()
                || dev.joblessreincarnation.worldgen.demon.DemonWorlds.phase(p.serverLevel())
                    != dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase.OPEN) return;
        try {
            READERS.put(p, new Reader(FirstFireProgress.read(p),false));
        } catch (IOException | RuntimeException failure) {
            problem(p,failure);
        }
    }

    /** Only an unfinished first escort locks the island chart. Later route markers are independent. */
    public static boolean guiding(ServerPlayer p) {
        var dialogue = ACTIVE.get(p.serverLevel());
        return dialogue != null && dialogue.owner == p && dialogue.guiding();
    }

    public static boolean engaged(ServerPlayer p) {
        var dialogue = ACTIVE.get(p.serverLevel());
        return dialogue != null && dialogue.owner == p;
    }

    static boolean current(FireConversation dialogue) { return ACTIVE.get(dialogue.cast.level) == dialogue; }

    static void release(FireConversation reader) {
        var cast = reader.cast;
        if (!ACTIVE.remove(cast.level, reader)) return;
        try {
            reader.finish();
        } finally {
            // CLEARED can still be resumed en route. VILLAGE cannot: after a rejected
            // transfer, never strand an unowned pair indefinitely beside the gate.
            if (reader.progress().step() == Step.VILLAGE && CAST.remove(cast.level, cast))
                cast.discard();
        }
    }

    static void use(ServerPlayer p, Entity hit) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread() || !NpcDialogues.validSpeaker(p, hit)
                || NpcDialogues.reading(p) || TurningPointScene.occupied(p) || VoyageService.hasTrip(p)) return;
        var pair = CAST.get(level);
        if (pair == null || !pair.owns(hit)) return;
        var active = ACTIVE.get(level);
        if (active != null || CampCompanion.teaching(level)) {
            if (active != null && active.owner == p) active.contact(hit);
            else companionHint(p);
            return;
        }
        if (!VoyageService.safeActivity(p, false) || !TurningPointGuard.ready(p)) return;
        try {
            var reader = load(p);
            if (!reader.visiting) return;
            if (pair.atCamp()) {
                if (!VoyageService.atCampReady(p)) return;
            } else if (!roadContact(reader.progress.step(), p.distanceToSqr(pair.guard()))) {
                if (onEscortLeg(reader.progress.step())) companionHint(p);
                else backToCamp(p);
                return;
            }
            if (reader.progress.step() == Step.VILLAGE) {
                var hint = campHint(p, true);
                if (hint != null) p.displayClientMessage(Component.translatable(hint), true);
                return;
            }
            TurningPointScene.finishWake(p);
            var dialogue = new FireConversation(p, pair, reader.progress);
            ACTIVE.put(level, dialogue);
            try { dialogue.begin(); }
            catch (IOException | RuntimeException ex) { release(dialogue); throw ex; }
        } catch (IOException | RuntimeException problem) { problem(p, problem); }
    }

    private static boolean onEscortLeg(Step step) {
        return step == Step.TRAVELLING || step == Step.WARNED || step == Step.CLEARED;
    }

    static boolean roadContact(Step step, double distanceSquared) {
        return onEscortLeg(step) && distanceSquared <= 100;
    }

    static void backToCamp(ServerPlayer p) {
        p.displayClientMessage(Component.translatable(MSG + "back_to_camp"), true);
    }

    static void invite(ServerPlayer p) {
        var group = CAST.get(p.serverLevel());
        if (group != null && group.atCamp() && !NpcDialogues.reading(p) && !engaged(p)
                && !CampCompanion.teaching(group.level) && VoyageService.atCampReady(p))
            p.displayClientMessage(Component.translatable(MSG + "approach_companions"), true);
    }

    static void companionHint(ServerPlayer p) {
        var level = p.serverLevel();
        var pair = CAST.get(level);
        String key = "approach_companions";
        if (pair != null && pair.live()) {
            var learner = CampCompanion.learner(level, pair.eris());
            var active = ACTIVE.get(level);
            if (learner == p) key = "companion_lesson";
            else if (learner != null || (active != null && active.cast == pair && active.owner != p && active.present()))
                key = "companion_busy";
        }
        p.displayClientMessage(Component.translatable(MSG + key), true);
    }

    @SubscribeEvent public static void reader(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isFakePlayer() || p.isRemoved() || !p.isAlive()
                || p.tickCount < 20 || p.tickCount % 20 != 0 || p.connection == null || p.hasDisconnected()
                || p.serverLevel().getServer().getPlayerList().getPlayer(p.getUUID()) != p
                || !VoyageEstate.departed(p.serverLevel()) || VoyageService.hasTrip(p)) return;
        var reader = READERS.get(p);
        try {
            if (reader == null) {
                reader = load(p);
                PlayerDiary.sync(p);
            }
            if (p.isSpectator() || !reader.visiting || known(p) == null) {
                reader.clear();
                return;
            }
            boolean camp = nearCamp(p);
            if (reader.resume != null) reader.resume.tick(p, camp);
            if (camp && !engaged(p)) prepare(p);
        } catch (IOException | RuntimeException problem) {
            if (p.tickCount % 600 == 0) problem(p, problem);
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        var level = e.getServer().overworld();
        var party = CAST.get(level);
        if (party == null) return;
        var cur = ACTIVE.get(level);
        long now = level.getGameTime();
        if (!party.current() || cur == null && !CampCompanion.teaching(level) && party.distant(now)) {
            cleanup(level);
            return;
        }
        party.tick(now);
        if (cur == null) return;
        try { cur.tick(); }
        catch (IOException | RuntimeException problem) {
            release(cur);
            problem(cur.owner, problem);
        }
    }

    private static void leave(ServerPlayer p) {
        MigurdVisit.depart(p);
        IslandJourney.depart(p);
        var previous = READERS.remove(p);
        if (previous != null) previous.clear();
        var cur = ACTIVE.get(p.serverLevel().getServer().overworld());
        if (cur != null && cur.owner == p) release(cur);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) leave(p);
    }
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGH)
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var reader = READERS.get(p);
        leave(p);
        if (reader != null && reader.progress.belongsTo(p) && p.serverLevel() != p.serverLevel().getServer().overworld())
            READERS.put(p, new Reader(reader.progress,false));
    }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) {
        if (e.getOriginal() instanceof ServerPlayer p) leave(p);
    }

    private static void cleanup(ServerLevel level) {
        var cur = ACTIVE.get(level);
        if (cur != null) release(cur);
        var party = CAST.remove(level);
        if (party != null) party.discard();
        RETRY.remove(level);
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent e) {
        cleanup(e.getServer().overworld());
        READERS.keySet().removeIf(p -> p.serverLevel().getServer() == e.getServer());
    }
}
