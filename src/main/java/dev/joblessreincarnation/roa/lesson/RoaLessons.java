package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaStory;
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
        return ACTIVE.values().stream().anyMatch(lesson -> lesson.includes(actor));
    }

    static boolean eligible(ServerPlayer player) {
        var story = RoaStory.read(player);
        return story.tutor() && story.ride().isEmpty() && !player.isFakePlayer() && !player.isSpectator()
                && !player.isSleeping() && !player.isPassenger() && player.isAlive() && !player.isRemoved()
                && PaulDuel.forPlayer(player) == null && GraduationExcursion.viewStage(player) == null;
    }

    public static void talk(ServerPlayer player, RoaActor actor) {
        if (!NpcDialogues.validSpeaker(player, actor) || actor.inCoach() || !eligible(player)
                || RoaStory.world(player.serverLevel()) == null) return;
        var current = ACTIVE.get(player);
        if (current != null) {
            if (current.includes(actor)) current.remind(actor);
            return;
        }
        if (busy(actor)) {
            NpcDialogues.say(player, actor, text("busy"));
            return;
        }
        NpcDialogues.say(player, actor, text(actor.isEris() ? "eris" : "ghislaine"),
                course(player, actor, READING, "reading"), course(player, actor, ARITHMETIC, "arithmetic"),
                course(player, actor, MAGIC, "magic"), choice("court", () -> courtyard(player, actor)));
    }

    private static void courtyard(ServerPlayer player, RoaActor actor) {
        NpcDialogues.say(player, actor, text("court.intro"), course(player, actor, FOOTWORK, "footwork"),
                course(player, actor, SPARRING, "sparring"), choice("back", () -> talk(player, actor)));
    }

    private static NpcDialogues.Option course(ServerPlayer player, RoaActor actor, int bit, String key) {
        var label = text(key);
        if ((RoaStory.lessons(player) & bit) != 0) label = text("review", label);
        return new NpcDialogues.Option(label, () -> begin(player, actor, bit));
    }

    private static void begin(ServerPlayer player, RoaActor actor, int course) {
        var city = RoaStory.world(player.serverLevel());
        if (city == null) return;
        start(player, actor, city.landmarks().at("city_origin"), course, bit -> RoaStory.complete(player, bit));
    }

    /** Accept a request against the pair in this estate, with the player's own completion receipt. */
    static void start(ServerPlayer player, RoaActor actor, BlockPos origin, int course, IntPredicate credit) {
        if (!NpcDialogues.validSpeaker(player, actor) || !eligible(player) || actor.inCoach()) return;
        ServerLevel world = player.serverLevel();
        AABB estate = new AABB(Vec3.atLowerCornerOf(origin.offset(46, 2, 36)),
                Vec3.atLowerCornerOf(origin.offset(108, 10, 71)));
        if (!estate.contains(actor.position())) return;
        var partners = world.getEntitiesOfClass(RoaActor.class, estate,
                a -> a.isAlive() && !a.inCoach() && a.isEris() != actor.isEris());
        if (partners.size() != 1 || busy(actor) || busy(partners.getFirst()) || ACTIVE.containsKey(player)) {
            NpcDialogues.say(player, actor, text("busy"));
            return;
        }
        var other = partners.getFirst();
        var lesson = new Lesson(player, actor.isEris() ? actor : other, actor.isEris() ? other : actor,
                origin, course, credit);
        ACTIVE.put(player, lesson);
        lesson.welcome(actor);
    }

    static boolean current(Lesson lesson) {
        return ACTIVE.get(lesson.player) == lesson;
    }

    static void stop(Lesson lesson) {
        if (ACTIVE.remove(lesson.player, lesson)) lesson.release();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (ACTIVE.isEmpty()) return;
        for (var lesson : List.copyOf(ACTIVE.values())) {
            if (lesson.player.getServer() == event.getServer() && current(lesson)) lesson.tick();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void attack(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !(event.getTarget() instanceof RoaActor actor)) return;
        var lesson = ACTIVE.get(p);
        if (lesson == null || !lesson.includes(actor)) return;
        // Contact here is a practice signal. It must not dispatch a normal melee hit or a sweeping attack.
        event.setCanceled(true);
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
        ACTIVE.keySet().removeIf(player -> player.getServer() == event.getServer());
    }

    private RoaLessons() {}
}
