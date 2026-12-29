package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.CampCompanion;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaEstate;
import dev.joblessreincarnation.roa.RoaEvent;
import dev.joblessreincarnation.roa.RoaEra;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One live class owns both estate actors. Permanent, individual results live in RoaStory. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaLessons {
    public static final int READING = 1, ARITHMETIC = 2, MAGIC = 4, FOOTWORK = 8, SPARRING = 16;
    private static final Map<ServerPlayer, Lesson> ACTIVE = new IdentityHashMap<>();
    private static final String PREFIX = "dialogue.jobless_reincarnation.roa.lesson.";

    static Component text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }

    static NpcDialogues.Option choice(String key, Runnable selection) {
        return new NpcDialogues.Option(text(key), selection);
    }

    public static boolean busy(RoaActor actor) {
        return RoaEvent.busy(actor) || ACTIVE.values().stream().anyMatch(lesson -> lesson.includes(actor));
    }

    static boolean eligible(ServerPlayer player) {
        var story = RoaStory.read(player);
        return story.tutor() && story.ride().isEmpty() && !player.isFakePlayer() && !player.isSpectator()
                && !player.isSleeping() && !player.isPassenger() && player.isAlive() && !player.isRemoved()
                && PaulDuel.forPlayer(player) == null && GraduationExcursion.viewStage(player) == null;
    }

    public static boolean missingAtCamp(RoaProgress history, RoaStudy study) {
        return CampStudy.missing(history, study) != 0;
    }

    public static boolean campEligible(ServerPlayer p) {
        return p.serverLevel().getServer().isSameThread() && !ACTIVE.containsKey(p)
                && missingAtCamp(RoaStory.read(p), RoaStudy.read(p))
                && eligible(p) && RoaEra.consistent(p) && VoyageService.atCampReady(p);
    }

    public static boolean offerCamp(ServerPlayer p) {
        return p.serverLevel().getServer().isSameThread() && !NpcDialogues.reading(p) && new CampStudy(p).menu();
    }

    static void startCamp(ServerPlayer player, RoaActor actor, CampStudy.Seat seat,
                          int course, boolean advanced, IntPredicate credit) {
        if (!actor.isEris() || !eligible(player) || !seat.held().getAsBoolean()
                || ACTIVE.containsKey(player) || busy(actor)
                || Integer.bitCount(course) != 1 || (CampStudy.missing(RoaStory.read(player), RoaStudy.read(player)) & course) == 0
                || advanced != ((RoaStory.lessons(player) & course) != 0)) {
            seat.release().run();
            return;
        }
        var lesson = new Lesson(player, actor, seat, course, credit, advanced);
        ACTIVE.put(player, lesson);
        lesson.welcome(actor);
    }

    public static void talk(ServerPlayer player, RoaActor actor) {
        if (!NpcDialogues.validSpeaker(player, actor) || actor.inCoach() || !eligible(player)
                || RoaStory.world(player.serverLevel()) == null) return;
        var current = ACTIVE.get(player);
        if (CampCompanion.held(player, actor)) {
            if (current != null && current.includes(actor) && !NpcDialogues.reading(player)) current.remind(actor);
            return;
        }
        if (current != null) {
            if (current.includes(actor)) current.remind(actor);
            return;
        }
        if (busy(actor)) {
            NpcDialogues.say(player, actor, text("busy"));
            return;
        }
        new LessonMenu(player, actor, RoaEvent.invitation(player, actor)).top();
    }

    static void start(ServerPlayer player, RoaActor actor, BlockPos origin, int course, IntPredicate credit) {
        start(player, actor, origin, course, credit, false, (RoaStory.lessons(player) & course) != 0, false);
    }

    /** Accept a request against the pair in this estate, with the player's own completion receipt. */
    static void start(ServerPlayer player, RoaActor actor, BlockPos origin, int course, IntPredicate credit,
                      boolean advanced, boolean review, boolean flashback) {
        if (!NpcDialogues.validSpeaker(player, actor) || !eligible(player) || actor.inCoach()
                || Integer.bitCount(course) != 1 || (course & RoaStudy.COURSES) == 0
                || advanced && (RoaStory.lessons(player) & course) == 0) return;
        ServerLevel world = player.serverLevel();
        AABB estate = new AABB(Vec3.atLowerCornerOf(origin.offset(46, 2, 36)),
                Vec3.atLowerCornerOf(origin.offset(108, 10, 71)));
        if (!estate.contains(actor.position())) return;
        var partners = world.getEntitiesOfClass(RoaActor.class, estate,
                a -> a.isAlive() && !a.inCoach() && a.isEris() != actor.isEris());
        if (RoaEstate.leading(world) || partners.size() != 1 || busy(actor) || busy(partners.getFirst()) || ACTIVE.containsKey(player)) {
            NpcDialogues.say(player, actor, text("busy"));
            return;
        }
        var other = partners.getFirst();
        var lesson = new Lesson(player, actor.isEris() ? actor : other, actor.isEris() ? other : actor,
                origin, course, credit, advanced, review, flashback);
        ACTIVE.put(player, lesson);
        lesson.welcome(actor);
    }

    public static void interruptWorld(ServerLevel level) {
        for (var lesson : List.copyOf(ACTIVE.values())) if (lesson.world == level) stop(lesson);
    }

    static boolean current(Lesson lesson) {
        return ACTIVE.get(lesson.player) == lesson;
    }

    static void stop(Lesson lesson) {
        if (ACTIVE.remove(lesson.player, lesson)) {
            PracticeContact.forget(lesson.player);
            lesson.release();
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (ACTIVE.isEmpty()) return;
        for (var lesson : List.copyOf(ACTIVE.values())) {
            if (lesson.player.getServer() == event.getServer() && current(lesson)) lesson.tick();
        }
    }

    // EF 21.17 ticks its attack animator at NORMAL inside this very Pre event.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforePractice(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var lesson = ACTIVE.get(p);
        if (lesson != null && lesson.course == SPARRING) PracticeContact.begin(lesson, event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void afterPractice(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer p) PracticeContact.finish(p, event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void attack(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !(event.getTarget() instanceof RoaActor actor)) return;
        var lesson = ACTIVE.get(p);
        if (lesson == null || !lesson.includes(actor)) return;
        // Contact here is a practice signal. It must not dispatch a normal melee hit or a sweeping attack.
        event.setCanceled(true);
        if (lesson.course == SPARRING && PracticeContact.defer(lesson, actor)) return;
        lesson.contact(actor);
    }

    /** Called by the staff's server release path after a successful cast. */
    public static void cast(ServerPlayer p, SpellCatalog spell) {
        var lesson = ACTIVE.get(p);
        if (lesson != null && spell.knows(p)) lesson.demonstrate();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void interrupted(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getAmount() > 0) {
            var lesson = ACTIVE.get(player);
            if (lesson != null) lesson.interrupt();
        }
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        Entity actor = event.getEntity();
        if (actor instanceof ServerPlayer player) clear(player);
        if (actor instanceof RoaActor resident && !event.getLevel().isClientSide()) {
            for (var lesson : List.copyOf(ACTIVE.values())) if (lesson.includes(resident)) stop(lesson);
        }
    }

    private static void clear(ServerPlayer player) {
        var session = ACTIVE.get(player);
        if (session != null) stop(session);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent public static void shutdown(ServerStoppedEvent event) {
        for (var lesson : List.copyOf(ACTIVE.values()))
            if (lesson.world.getServer() == event.getServer()) stop(lesson);
    }

    private RoaLessons() {}
}
